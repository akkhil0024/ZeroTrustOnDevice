package com.deducethelogic.zerotrust

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

internal data class ModelBundle(val model: File, val tokenizer: File, val manifest: JSONObject) {
    companion object {
        private const val REVISION = "a9c98e602b9d36d2a2f7ba1eb0f5f31e4e8e5143"
        internal fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        fun load(directory: File): ModelBundle {
            val manifestFile = File(directory, "manifest.json")
            require(manifestFile.isFile && manifestFile.length() in 1L..65536L) { "manifest_missing_or_invalid" }
            val m = JSONObject(manifestFile.readText())
            require(m.getInt("schema") == 1 && m.getString("revision") == REVISION &&
                m.getString("model") == "Qwen/Qwen3-0.6B" && m.getString("executorch") == "1.0.0" &&
                m.getString("torch") == "2.9.0" && m.getString("backend") == "xnnpack" &&
                m.getString("quantization") in setOf("8da4w", "fp32") && m.getInt("context") == 512 &&
                m.getString("license") == "Apache-2.0") { "unsupported_manifest" }
            val model = File(directory, "model.pte")
            val tokenizer = File(directory, "tokenizer.json")
            require(model.isFile && model.length() in 1024L..3_000_000_000L &&
                model.length() == m.getLong("model_bytes") && tokenizer.isFile &&
                tokenizer.length() in 1L..50_000_000L) { "artifact_missing_or_size_invalid" }
            require(sha256(model) == m.getString("model_sha256") &&
                sha256(tokenizer) == m.getString("tokenizer_sha256")) { "artifact_hash_mismatch" }
            return ModelBundle(model, tokenizer, m)
        }
    }
}
