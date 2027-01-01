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
    private val localAgent = LocalAgent(LocalPrincipal("synthetic-demo", setOf("patient:read","docs:read"), setOf("demo-001")), { query,docs,scopes ->
        val dir=File(filesDir,"retrieval")
        val calibration=JSONObject(File(dir,"calibration.json").readText())
        require(calibration.getString("manifest_sha256")==hashBytes(File(dir,"manifest.json").readBytes()))
        val threshold=calibration.getDouble("threshold")
        require(threshold.isFinite() && threshold in -1.0..1.0)
        SemanticRetrieval(dir).use { it.retrieve(query,docs,scopes).filter { hit -> hit.second >= threshold } }
    })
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
                    reviewProposal(localAgent.propose(input.text.toString()))
                }
            }
        })
        layout.addView(Button(this).apply {
            text = "Run model-driven governed routing"
            setOnClickListener { launchRouting() }
        })
        layout.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(layout)
    }
    private fun reviewProposal(proposal: ToolProposal) {
                    try {
                        val principal = LocalPrincipal("synthetic-demo",setOf("patient:read","docs:read"),setOf("demo-001"))
                        val (privateKey, publicKey) = DeviceKeys.load()
                        val action = ActionSigner(privateKey,principal.subject).sign(proposal)
                        val (approvalPrivate, approvalPublic) = DeviceKeys.load("ztod-human-approval-v1")
                        val (auditPrivate, auditPublic) = DeviceKeys.load("ztod-audit-v1")
                        fun reject() {
                            try { ApprovalLedger(this,auditPrivate,auditPublic).use { it.reject(action) }; status.text="Human rejected; evidence recorded" }
                            catch(e: Exception) { status.text="Rejected; evidence unavailable" }
                        }
                        android.app.AlertDialog.Builder(this)
                            .setTitle("Approve exact synthetic action?")
                            .setMessage(action.proposal.tool + "\n" + action.proposal.arguments.toSortedMap().entries.joinToString("\n") { it.key + ": " + it.value } + "\nExpires in 60 seconds")
                            .setPositiveButton("Approve") { _,_ ->
                                try {
                                    ApprovalLedger(this,auditPrivate,auditPublic).use { ledger ->
                                        val approval=HumanApproval.issue(action,approvalPrivate)
                                        val result=LocalMcp(principal) { received ->
                                            ledger.execute(action.copy(proposal=received),approval,approvalPublic,publicKey,principal,localAgent)
                                        }.call(action.proposal)
                                        val head=ledger.verify()
                                        status.text="Human-reviewed local action"
                                        output.text="Allowed: ${result.allowed}\nReason: ${result.reason}\n${result.text}\nEvidence head: ${head.second}"
                                        if(result.allowed && result.reason=="semantic_retrieval") generateGrounded(action.proposal.arguments.getValue("query"),result.text.lines(),head.second)
                                    }
                                } catch(e: Exception) { status.text="Denied: approval or evidence unavailable"; output.text="" }
                            }
                            .setNegativeButton("Reject") { _,_ -> reject() }
                            .setOnCancelListener { reject() }.show()
                    } catch(e: Exception) { status.text="Denied: identity unavailable"; output.text="" }
    }
    private fun launchRouting() {
        if (active) return
        val query=input.text.toString()
        if (!InputLimits.valid(query)) { status.text="Invalid input"; return }
        active=true; stopRequested.set(false); run.isEnabled=false; bench.isEnabled=false; cancel.isEnabled=true
        output.text=""; status.text="Generating bounded tool proposal locally"
        worker.execute {
            var decision=RouteDecision(null,"native_generation_failed")
            try {
                val local=EdgeEngine(ModelBundle.load(File(filesDir,"model")))
                engine=local
                local.load()
                if (!stopRequested.get()) {
                    val generated=StringBuilder()
                    var overflow=false
                    runOnUiThread { timer.postDelayed(stopTask,90_000) }
                    val sample=local.generate(query,routing=true) { chunk ->
                        if (chunk.length > ModelRouter.MAX_OUTPUT-generated.length) overflow=true
                        else if (!overflow) generated.append(chunk)
                    }
                    if (!overflow && !stopRequested.get() && sample.optString("outcome")=="ok")
                        decision=ModelRouter.decide(query,generated.toString())
                }
            } catch(e: Exception) { decision=RouteDecision(null,"native_generation_failed") }
            finally {
                engine?.close(); engine=null
                runOnUiThread {
                    timer.removeCallbacks(stopTask); active=false
                    run.isEnabled=true; bench.isEnabled=true; cancel.isEnabled=false
                    if (!isFinishing && !isDestroyed && !stopRequested.get()) {
                        status.text=decision.reason
                        decision.proposal?.let { reviewProposal(it) }
                        if(decision.proposal==null && decision.reason=="model_abstained_cloud_disabled" && BuildConfig.FLAVOR=="connected") offerCloud()
                    }
                }
            }
        }
    }
    private fun generateGrounded(query:String, passages:List<String>, evidenceHead:String) {
        if(active) return
        active=true; stopRequested.set(false); cancel.isEnabled=true
        worker.execute {
            var answer="Abstained: generation unavailable"
            try {
                EdgeEngine(ModelBundle.load(File(filesDir,"model"))).use { local ->
                    engine=local; local.load()
                    val generated=StringBuilder()
                    runOnUiThread { timer.postDelayed(stopTask,90000) }
                    val sample=local.generate(query,evidence=passages) { chunk -> if(generated.length<2000) generated.append(chunk) }
                    if(sample.optString("outcome")=="ok" && !stopRequested.get()) answer=GroundedAnswer.validate(generated.toString(),passages)
                }
            } catch(e:Exception) { } finally {
                engine=null
                runOnUiThread { timer.removeCallbacks(stopTask); active=false; cancel.isEnabled=false; output.text=answer+"\nRetrieval evidence head: "+evidenceHead }
            }
        }
    }
    private fun offerCloud() {
        if(BuildConfig.FLAVOR!="connected" || active) return
        val token=EditText(this).apply { hint="API key (not stored)"; inputType=129 }
        android.app.AlertDialog.Builder(this).setTitle("Optional public cloud demo")
            .setMessage("Only this fixed public prompt will be sent to api.openai.com: "+CloudEscalation.PUBLIC_PROMPT+"\nNo original query or retrieved records will be sent.")
            .setView(token).setNegativeButton("Cancel",null).setPositiveButton("Send public prompt") { _,_ ->
                val key=token.text.toString(); token.text.clear(); active=true
                worker.execute {
                    val answer=runCatching { CloudEscalation.request("https://api.openai.com/v1/chat/completions",key,true) }.getOrElse { "Cloud request failed" }
                    runOnUiThread { active=false; output.text="Public cloud demo (not original query): "+answer }
                }
            }.show()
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
