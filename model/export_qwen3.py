"""Reproducible local Qwen3 export using the pinned upstream CLI, not a mock."""
import argparse
import hashlib
import importlib.metadata
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

MODEL = "Qwen/Qwen3-0.6B"
REVISION = "a9c98e602b9d36d2a2f7ba1eb0f5f31e4e8e5143"
RUNTIME = "1.0.0"
TORCH = "2.9.0"
CONTEXT = 512

def digest(path):
    h = hashlib.sha256()
    with Path(path).open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

def make_config(checkpoint, params, output, quantization):
    cfg = {
        "base": {"model_class": "qwen3_0_6b", "checkpoint": str(checkpoint),
                 "params": str(params), "metadata": json.dumps({"get_bos_id": 151644, "get_eos_ids": [151645]})},
        "model": {"use_kv_cache": True, "use_sdpa_with_kv_cache": True, "dtype_override": "fp32"},
        "backend": {"xnnpack": {"enabled": True, "extended_ops": True}},
        "export": {"max_seq_length": CONTEXT, "max_context_length": CONTEXT,
                   "output_dir": str(output), "output_name": "model.pte"},
    }
    if quantization == "8da4w":
        cfg["quantization"] = {"qmode": "8da4w"}
    elif quantization != "fp32":
        raise ValueError("unsupported quantization")
    return cfg

def require_version(package, expected):
    actual = importlib.metadata.version(package).split("+")[0]
    if actual != expected:
        raise RuntimeError(f"{package}: expected {expected}, found {actual}")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--executorch-source", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--quantization", choices=["8da4w", "fp32"], default="8da4w")
    parser.add_argument("--download", action="store_true", help="Explicitly allow model snapshot download; otherwise cache only")
    args = parser.parse_args()
    src, out = args.executorch_source.resolve(), args.out.resolve()
    for pkg, ver in (("torch", TORCH), ("executorch", RUNTIME), ("torchao", "0.14.0")):
        require_version(pkg, ver)
    revision = subprocess.check_output(["git", "-C", str(src), "rev-parse", "HEAD"], text=True).strip()
    tag = subprocess.check_output(["git", "-C", str(src), "rev-parse", "v1.0.0^{commit}"], text=True).strip()
    if revision != tag or subprocess.check_output(["git", "-C", str(src), "status", "--porcelain"], text=True).strip():
        raise RuntimeError("Use a clean ExecuTorch v1.0.0 checkout")
    if out.exists() and any(out.iterdir()):
        raise RuntimeError("Output directory must be empty; never reuse stale artifacts")
    out.mkdir(parents=True, exist_ok=True)
    from huggingface_hub import snapshot_download
    snap = Path(snapshot_download(repo_id=MODEL, revision=REVISION, local_files_only=not args.download,
                                  allow_patterns=["*.safetensors", "*.json", "LICENSE", "README.md"]))
    if snap.name != REVISION:
        raise RuntimeError("Unexpected model snapshot revision")
    for name in ("tokenizer.json", "tokenizer_config.json", "LICENSE", "config.json"):
        if not (snap / name).is_file():
            raise RuntimeError(f"Missing model file: {name}")
    params = src / "examples/models/qwen3/config/0_6b_config.json"
    checkpoint = out / "converted.pth"
    cfg = out / "export.yaml"
    cfg.write_text(json.dumps(make_config(checkpoint, params, out, args.quantization), indent=2))
    env = dict(os.environ, HF_HUB_OFFLINE="1", TRANSFORMERS_OFFLINE="1")
    subprocess.run([sys.executable, str(src / "examples/models/qwen3/convert_weights.py"), str(snap), str(checkpoint)], cwd=src, env=env, check=True)
    subprocess.run([sys.executable, "-m", "extension.llm.export.export_llm", "--config", str(cfg)], cwd=src, env=env, check=True)
    pte = out / "model.pte"
    if not pte.is_file() or pte.stat().st_size < 1024:
        raise RuntimeError("Export failed to produce model.pte")
    for name in ("tokenizer.json", "tokenizer_config.json", "LICENSE"):
        shutil.copyfile(snap / name, out / name)
    manifest = {"schema": 1, "model": MODEL, "revision": REVISION, "executorch": RUNTIME,
                "torch": TORCH, "source_commit": revision, "backend": "xnnpack",
                "quantization": args.quantization, "context": CONTEXT, "license": "Apache-2.0",
                "model_sha256": digest(pte), "tokenizer_sha256": digest(out / "tokenizer.json"),
                "model_bytes": pte.stat().st_size, "export_config_sha256": digest(cfg),
                "params_sha256": digest(params), "checkpoint_sha256": digest(checkpoint),
                "device_validated": False}
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print("Export artifact created; runtime smoke test and physical device validation still required.")

if __name__ == "__main__":
    main()
