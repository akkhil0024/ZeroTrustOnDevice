package com.deducethelogic.zerotrust
import ai.onnxruntime.*
import org.json.JSONObject
import java.io.File
import java.nio.LongBuffer
import java.text.Normalizer
import java.util.Locale

internal class SemanticRetrieval(private val directory: File): AutoCloseable {
    private val manifest=JSONObject(File(directory,"manifest.json").readText())
    private val vocab: JSONObject
    private val env=OrtEnvironment.getEnvironment()
    private val session: OrtSession
    init {
        require(manifest.getInt("length")==64 && manifest.getInt("dimension")==384)
        for (name in listOf("encoder.onnx","vocab.json"))
            require(hashBytes(File(directory,name).readBytes())==manifest.getJSONObject("sha256").getString(name))
        vocab=JSONObject(File(directory,"vocab.json").readText())
        session=OrtSession.SessionOptions().use { env.createSession(File(directory,"encoder.onnx").absolutePath,it) }
    }
    private fun tokenize(text:String): LongArray {
        val ids=mutableListOf(vocab.getLong("[CLS]"))
        val normalized=Normalizer.normalize(text.lowercase(Locale.ROOT),Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"")
        for (word in Regex("[a-z0-9]+|[^\\s\\p{L}\\p{N}]").findAll(normalized).map { it.value }) {
            var start=0; val pieces=mutableListOf<Long>()
            while(start<word.length) {
                var end=word.length
                while(end>start && !vocab.has((if(start==0) "" else "##")+word.substring(start,end))) end--
                if(end==start) { pieces.clear(); pieces.add(vocab.getLong("[UNK]")); break }
                pieces.add(vocab.getLong((if(start==0) "" else "##")+word.substring(start,end))); start=end
            }
            ids.addAll(pieces)
            if(ids.size>=63) break
        }
        return (ids.take(63)+vocab.getLong("[SEP]")).toLongArray()
    }
    fun embed(text:String): FloatArray {
        require(text.length<=2048 && text.all { it.code in 32..126 })
        val tokens=tokenize(text)
        val ids=LongArray(64){if(it<tokens.size) tokens[it] else vocab.getLong("[PAD]")}
        val mask=LongArray(64){if(it<tokens.size) 1 else 0}
        OnnxTensor.createTensor(env,LongBuffer.wrap(ids),longArrayOf(1,64)).use { a ->
            OnnxTensor.createTensor(env,LongBuffer.wrap(mask),longArrayOf(1,64)).use { b ->
                session.run(mapOf("input_ids" to a,"attention_mask" to b)).use { result ->
                    val v=(result[0].value as Array<*>)[0] as FloatArray
                    require(v.size==384 && v.all { it.isFinite() })
                    return v.copyOf()
                }
            }
        }
    }
    fun retrieve(query:String,docs:List<Triple<String,String,String>>,scopes:Set<String>): List<Pair<String,Double>> {
        if("docs:read" !in scopes) return emptyList()
        val allowed=docs.filter { it.first in scopes }
        val q=embed(query)
        return allowed.map { doc -> val v=embed(doc.third); doc.third to q.indices.sumOf { q[it].toDouble()*v[it] } }
            .sortedByDescending { it.second }.take(2)
    }
    override fun close() { session.close() }
}
