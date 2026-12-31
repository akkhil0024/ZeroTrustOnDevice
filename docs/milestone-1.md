# Milestone 1: real Android inference (device verification pending)

## Version and model choice

Target Redmi Note 13 Android 15, 6 GB RAM, ARM64 (confirm actual OS and ABI with adb). Use CPU XNNPACK, not QNN/NPU. The earlier Qwen2.5 0.5B recommendation is replaced by Qwen3 0.6B because the **tagged v1.0.0 Qwen3 recipe explicitly documents 0.6B XNNPACK 8da4w export and C++ tokenizer use**, whereas the Qwen2.5 example has caveats about its C++ tokenizer. This is a documented combination, not a tested device result.

- ExecuTorch v1.0.0 / Android AAR org.pytorch:executorch-android:1.0.0; PyTorch 2.9.0, TorchAO 0.14.0. API signatures checked against tagged LlmModule.java and LlmCallback.java.
- Qwen/Qwen3-0.6B pinned revision a9c98e602b9d36d2a2f7ba1eb0f5f31e4e8e5143 (upstream example snapshot); Apache-2.0 model card. Retain downloaded LICENSE, attribution, and notices on redistribution. Do not commit weights or tokenizers. Review the model LICENSE before download.
- 8da4w: dynamic 8-bit activation and 4-bit linear weights, not all weights/activations INT4. FP32 comparison available by explicit flag; FP16 not claimed. 512-token model context, 384-token total sequence cap and 160-byte user input cap. No automatic quantization fallback.
- Android AGP 8.7.3, Gradle 8.9, Kotlin 2.0.21, JDK 17, SDK 35, ARM64.

Sources (version-specific):
- https://github.com/pytorch/executorch/blob/v1.0.0/examples/models/qwen3/README.md
- https://github.com/pytorch/executorch/blob/v1.0.0/examples/models/qwen3/config/qwen3_xnnpack_q8da4w.yaml
- https://github.com/pytorch/executorch/blob/v1.0.0/pyproject.toml
- https://github.com/pytorch/executorch/blob/v1.0.0/extension/android/executorch_android/src/main/java/org/pytorch/executorch/extension/llm/LlmModule.java
- https://github.com/pytorch/executorch/blob/v1.0.0/extension/llm/runner/stats.h
- https://docs.pytorch.org/executorch/1.0/using-executorch-android.html
- https://huggingface.co/Qwen/Qwen3-0.6B/tree/a9c98e602b9d36d2a2f7ba1eb0f5f31e4e8e5143
- https://developer.android.com/build/releases/agp-8-7-0-release-notes

## Export on an internet-enabled workstation

Install Python 3.11, C++/CMake build prerequisites, Git, sufficient disk/RAM (conversion/export may need substantially more than 6 GB).
From repository root:

    python3.11 -m venv .venv
    source .venv/bin/activate
    python -m pip install -r model/requirements-export.txt
    git clone --branch v1.0.0 --recurse-submodules https://github.com/pytorch/executorch.git ../executorch-v1.0.0
    python -m pip install -e ../executorch-v1.0.0/extension/llm/tokenizers/
    python model/export_qwen3.py --executorch-source ../executorch-v1.0.0 --out model/out-int4 --download

The explicit --download flag permits acquisition of the pinned model; without it the exporter requires the cached snapshot. The converter invokes trusted upstream code on the pinned safetensors checkpoint and runs the tagged exporter with XNNPACK and 8da4w. The output contains converted.pth, model.pte, tokenizer JSON/config, license, recipe and SHA-256 manifest. Never reuse a partially populated output directory. For FP32 baseline repeat with --quantization fp32 --out model/out-fp32. Pin/record a full resolved dependency lock (pip freeze) from a successful export; only primary package pins are provided here. If tokenizer build or wheel/OS compatibility fails, follow upstream source install instructions; do not bypass version assertions.
Host smoke test (from the tagged source checkout after export, adjust absolute paths):
    python -m examples.models.llama.runner.native --model qwen3_0_6b --pte /absolute/model/out-int4/model.pte -kv --tokenizer /absolute/model/out-int4/tokenizer.json --tokenizer_config /absolute/model/out-int4/tokenizer_config.json --params examples/models/qwen3/config/0_6b_config.json --prompt "Explain why a fictional tool needs authorization." --max_len 128 --temperature 0
The host smoke must emit real output; inspect stderr and save command/log, no mock substitute. Tokenizer native compatibility must still be measured on the phone.

## Build and provision Android

Use Android Studio with JDK 17, SDK 35 and installed Gradle 8.9 (no wrapper binary bundled). From repo root:
    gradle -p android :app:assembleDebug :app:testDebugUnitTest
    adb devices
    adb shell getprop ro.product.model
    adb shell getprop ro.build.version.release
    adb shell getprop ro.product.cpu.abi
    adb install -r android/app/build/outputs/apk/debug/app-debug.apk
    adb shell run-as com.deducethelogic.zerotrust mkdir -p files/model
    adb shell -T run-as com.deducethelogic.zerotrust sh -c "'cat > files/model/model.pte'" < model/out-int4/model.pte
    adb shell -T run-as com.deducethelogic.zerotrust sh -c "'cat > files/model/tokenizer.json'" < model/out-int4/tokenizer.json
    adb shell -T run-as com.deducethelogic.zerotrust sh -c "'cat > files/model/manifest.json'" < model/out-int4/manifest.json
    gradle -p android :app:connectedDebugAndroidTest
    adb shell am start -n com.deducethelogic.zerotrust/.MainActivity

Provision only a trusted export bundle over USB to the debug app. The app checks manifest identity, version, file sizes, SHA-256 hashes before JNI. Self-issued checksum manifests detect accidental changes, not malicious replacement of both files and manifest; production needs signed manifests and verified provisioning. No INTERNET permission (merger removal included); verify the final APK using apkanalyzer manifest permissions and instrumentation. Airplane mode alone does not establish zero egress; run controlled app traffic observation and document limits. Use a fixed fictitious non-clinical prompt and press Run real model. Missing or incompatible artifacts fail closed, never simulate results. Stop is cooperative native cancellation; not an OS-level hard deadline, native model loading may be noninterruptible. No logs contain generated text, but native logging behavior needs audit. Android model output is displayed as untrusted text; no model-triggered actions, MCP, retrieval, cloud fallback or Android identity minting yet. Typed gateway denies every tool even if policy is misconfigured. Host security code remains unchanged; no claim it runs on Android.

## Benchmark
Enable airplane mode, record physical device model, chipset, API, available RAM, power/thermal state, commit, model hash and conditions. Use same query and temperature across runs. Press Benchmark for one warmup and 30 requested measured iterations, abort on failure/cancellation. App samples total generation time (excludes load), TTFT from first nonempty callback, native prefill/decode stats when supplied, token count, sampled PSS (not guaranteed true peak), load duration shared by run, and status. Native errors return failure; absent stats are null. Output is under internal files:
    adb exec-out run-as com.deducethelogic.zerotrust cat files/benchmark.jsonl > /tmp/ztod-bench.jsonl
    python benchmarks/device_report.py /tmp/ztod-bench.jsonl --run-id <id shown in output>
Report groups by run id; Android samples remain android_unclassified until separately verified as physical hardware. No device stats exist yet. For E15 capture controlled app traffic/counters independently, including IPv4/IPv6 and capture limitations; no egress result is inferred from permissions. Restore app data and use separate model bundles/runs for comparison.

## Acceptance / blockers (this change)
| Gate | Status |
|---|---|
| Version/licensing upstream review | PASS (source/documentation, not binary compatibility) |
| Model exporter recipe unit tests and Python compilation | PASS locally, three tests |
| Real model acquisition, export and native smoke | NOT RUN: no weights or ExecuTorch/PyTorch environment |
| Android build/JVM and instrumentation tests | NOT RUN: no Gradle, SDK, adb or attached hardware |
| Genuine JNI runtime source | IMPLEMENTED, compile/run unverified |
| Bounded input, disable tools, no INTERNET permission in source | IMPLEMENTED, Kotlin tests authored; merged manifest/device not verified |
| TTFT, prefill, throughput, PSS collection | IMPLEMENTED harness, NOT RUN |
| Packet-level network egress, physical Android latency and FP32 vs INT4 | NOT RUN |
| Existing PR #1 host test suite | Unchanged; NOT RE-RUN in this environment (pytest missing) |
| Local RAG, MCP protocol/tool effects, signed Android identity, provenance chain | Future milestones; no production claim |

Review compile errors and actual runtime behavior before merging. Device memory and native library ABI/page-size compatibility are not assured. Do not present this as a conference-ready system until physical device evidence exists.
