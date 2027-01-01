package com.deducethelogic.zerotrust

import android.os.Debug
import android.os.SystemClock
import org.json.JSONObject
import org.pytorch.executorch.extension.llm.LlmModule
import org.pytorch.executorch.extension.llm.LlmCallback
import java.util.concurrent.atomic.AtomicBoolean

/** JNI generation runs only on caller's single background worker. No simulated fallback. */
internal class EdgeEngine(private val bundle: ModelBundle) : AutoCloseable {
    private val lock = Any()
    private var module: LlmModule? = null
    private val cancelled = AtomicBoolean(false)
    private val generating = AtomicBoolean(false)
    private var loadMs: Long? = null
    fun load() {
        val start = SystemClock.elapsedRealtime()
        val m = LlmModule(bundle.model.absolutePath, bundle.tokenizer.absolutePath, 0f)
        synchronized(lock) { module = m }
        try { check(m.load() == 0) { "native_load_failed" } }
        catch (e: Throwable) { close(); throw e }
        loadMs = SystemClock.elapsedRealtime() - start
    }
    fun cancel() { cancelled.set(true); synchronized(lock) { if (generating.get()) module?.stop() } }
    fun generate(input: String, routing: Boolean = false, evidence: List<String>? = null, onChunk: (String) -> Unit): JSONObject {
        val m = synchronized(lock) { checkNotNull(module) { "model_not_loaded" } }
        val prompt = if (evidence != null) GroundedAnswer.prompt(input,evidence) else if (routing) ModelRouter.prompt(input) else InputLimits.prompt(input)
        check(!cancelled.get()) { "cancelled" }
        val start = SystemClock.elapsedRealtime()
        var first: Long? = null
        var nativeStats: JSONObject? = null
        var chunks = 0
        var peakPss = Debug.getPss()
        generating.set(true)
        val rc = try { m.generate(prompt, InputLimits.SEQUENCE, object : LlmCallback {
            override fun onResult(result: String) {
                if (cancelled.get()) { m.stop(); return }
                if (result.isNotEmpty()) {
                    if (first == null) first = SystemClock.elapsedRealtime() - start
                    chunks++
                    if (chunks % 16 == 0) peakPss = maxOf(peakPss, Debug.getPss())
                    onChunk(result)
                }
            }
            override fun onStats(stats: String) { nativeStats = runCatching { JSONObject(stats) }.getOrNull() }
        }, false) } finally { generating.set(false) }
        val elapsed = SystemClock.elapsedRealtime() - start
        peakPss = maxOf(peakPss, Debug.getPss())
        val ns = nativeStats
        val count = ns?.optLong("generated_tokens", -1)?.takeIf { it >= 0 }
        val prefill = ns?.optLong("prompt_eval_end_ms", -1)?.let { end ->
            val began = ns?.optLong("inference_start_ms", -1) ?: -1L
            (end - began).takeIf { began > 0 && end >= began }
        }
        val decode = ns?.optLong("inference_end_ms", -1)?.let { end ->
            val began = ns?.optLong("prompt_eval_end_ms", -1) ?: -1L
            (end - began).takeIf { began > 0 && end > began }
        }
        return JSONObject().apply {
            put("outcome", if (cancelled.get()) "cancelled" else if (rc == 0 && first != null) "ok" else "failed")
            put("native_status", rc)
            put("load_ms", loadMs ?: JSONObject.NULL)
            put("ttft_ms", first ?: JSONObject.NULL)
            put("total_ms", elapsed)
            put("prefill_ms", prefill ?: JSONObject.NULL)
            put("prompt_tokens", ns?.optLong("prompt_tokens", -1)?.takeIf { it >= 0 } ?: JSONObject.NULL)
            put("generated_tokens", count ?: JSONObject.NULL)
            put("decode_tokens_per_second", if (count != null && decode != null) count * 1000.0 / decode else JSONObject.NULL)
            put("sampled_peak_pss_kib", peakPss)
            put("egress_observed", JSONObject.NULL)
        }
    }
    override fun close() {
        synchronized(lock) { module?.resetNative(); module = null }
    }
}
