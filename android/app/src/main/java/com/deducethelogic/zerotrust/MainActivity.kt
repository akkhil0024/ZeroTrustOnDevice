package com.deducethelogic.zerotrust

import android.app.Activity
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.*
import android.view.ViewGroup
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val timer = Handler(Looper.getMainLooper())
    private val stopRequested = AtomicBoolean(false)
    @Volatile private var engine: EdgeEngine? = null
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var run: Button
    private lateinit var bench: Button
    private lateinit var cancel: Button
    private var active = false
    private val localAgent = LocalAgent(LocalPrincipal("synthetic-demo", setOf("patient:read","docs:read"), setOf("demo-001")))
    private val stopTask = Runnable { requestStop(); status.text = "Time limit reached; stopping native generation." }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,48,24,24) }
        status = TextView(this).apply { text = "Offline configuration | Qwen3-0.6B | ExecuTorch 1.0.0"; textSize = 18f }
        input = EditText(this).apply { hint = "Synthetic, non-clinical question"; setText("Explain why a fictional tool needs authorization.") }
        run = Button(this).apply { text = "Run real model"; setOnClickListener { launch(false) } }
        bench = Button(this).apply { text = "Benchmark (1 warmup + 30 runs)"; setOnClickListener { launch(true) } }
        cancel = Button(this).apply { text = "Stop"; isEnabled = false; setOnClickListener { requestStop() } }
        output = TextView(this).apply { textIsSelectable = true }
        val scroll = ScrollView(this).apply { addView(output) }
        layout.addView(status); layout.addView(input); layout.addView(run); layout.addView(bench); layout.addView(cancel)
        layout.addView(Button(this).apply {
            text = "Run governed synthetic tool demo"
            setOnClickListener {
                if (!active) {
                    val result = try {
                        val principal = LocalPrincipal("synthetic-demo",setOf("patient:read","docs:read"),setOf("demo-001"))
                        val (privateKey, publicKey) = DeviceKeys.load()
                        val ledger = getSharedPreferences("signed_action_replay", MODE_PRIVATE)
                        val gateway = SignedGateway(publicKey,principal,localAgent,{ nonce, expiry ->
                            synchronized(DeviceKeys) {
                                val now = System.currentTimeMillis()/1000
                                val edit = ledger.edit()
                                ledger.all.forEach { (k,v) -> if (v is Long && v <= now) edit.remove(k) }
                                if (ledger.contains(nonce) || ledger.all.size >= 4096) false
                                else edit.putLong(nonce,expiry).commit()
                            }
                        })
                        gateway.execute(ActionSigner(privateKey,principal.subject).sign(localAgent.propose(input.text.toString())))
                    } catch (e: Exception) { localAgent.reject("identity_unavailable") }
                    val event = localAgent.evidence().last()
                    status.text = "Signed local tool demo (not model inference)"
                    output.text = "Allowed: ${result.allowed}\nReason: ${result.reason}\n${result.text}\nTrace: ${result.trace}\nEvidence hash: ${event.hash}"
                }
            }
        })
        layout.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(layout)
    }
    private fun requestStop() {
        stopRequested.set(true)
        // stop() is the runtime's cooperative cancellation API; load may not be interruptible.
        engine?.cancel()
    }
    private fun launch(benchmark: Boolean) {
        if (active) return
        val query = input.text.toString()
        if (!InputLimits.valid(query)) { status.text = "Invalid input (160 UTF-8 bytes maximum; reserved tokens rejected)."; return }
        active = true; stopRequested.set(false); run.isEnabled = false; bench.isEnabled = false; cancel.isEnabled = true
        output.text = ""; status.text = "Verifying model bundle and loading native runtime…"
        val trace = UUID.randomUUID().toString()
        worker.execute {
            try {
                val bundle = ModelBundle.load(File(filesDir, "model"))
                if (stopRequested.get()) return@execute
                val local = EdgeEngine(bundle)
                engine = local
                local.load()
                if (stopRequested.get()) return@execute
                val iterations = if (benchmark) 31 else 1
                val file = File(filesDir, "benchmark.jsonl")
                for (i in 0 until iterations) {
                    if (stopRequested.get()) break
                    runOnUiThread {
                        status.text = "Native local generation " + (i+1) + "/" + iterations + " | " + bundle.manifest.getString("quantization")
                        if (!benchmark) output.text = ""
                        timer.postDelayed(stopTask, 90_000)
                    }
                    val started = System.currentTimeMillis()
                    val sample = try {
                        local.generate(query) { chunk ->
                            if (!benchmark && !stopRequested.get()) runOnUiThread { output.append(chunk) }
                        }
                    } catch (e: Exception) {
                        JSONObject().put("outcome", if (stopRequested.get()) "cancelled" else "failed")
                            .put("error", "generation_exception")
                    }
                    runOnUiThread { timer.removeCallbacks(stopTask) }
                    sample.put("run_id", trace).put("iteration", i).put("warmup", benchmark && i == 0)
                        .put("time_unix_ms", started).put("execution_kind", "android_unclassified")
                        .put("device_model", Build.MODEL).put("android_api", Build.VERSION.SDK_INT)
                        .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
                        .put("runtime_version", "1.0.0").put("model_hash", bundle.manifest.getString("model_sha256"))
                        .put("tokenizer_hash", bundle.manifest.getString("tokenizer_sha256"))
                        .put("quantization", bundle.manifest.getString("quantization")).put("backend", "xnnpack")
                        .put("sequence_limit", InputLimits.SEQUENCE).put("temperature", 0).put("network_mode", "permission_removed_not_measured")
                        .put("tool_execution", ToolGateway().execute(ToolProposal("disabled", emptyMap())).reason)
                    file.appendText(sample.toString() + "\n")
                    runOnUiThread { output.append("\n\n" + sample.toString(2)) }
                    if (sample.optString("outcome") != "ok") break
                }
            } catch (e: Throwable) {
                // Do not log native exception text (which may contain private file paths).
                runOnUiThread { status.text = "Model verification/load failed: " + e.javaClass.simpleName }
            } finally {
                engine?.close(); engine = null
                runOnUiThread {
                    timer.removeCallbacks(stopTask); active = false
                    run.isEnabled = true; bench.isEnabled = true; cancel.isEnabled = false
                }
            }
        }
    }
    override fun onDestroy() {
        timer.removeCallbacks(stopTask); requestStop(); worker.shutdown(); super.onDestroy()
    }
}
