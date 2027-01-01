package com.deducethelogic.zerotrust
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

/** Only fixed public synthetic prompts may leave the device. No user input, retrieval or identity data. */
internal object CloudEscalation {
    const val PUBLIC_PROMPT="Explain least privilege for a fictional software agent in one sentence."
    fun request(endpoint:String, token:String, consent:Boolean):String {
        require(consent && token.isNotBlank())
        val url=URL(endpoint)
        require(url.protocol=="https" && url.host=="api.openai.com" && url.path=="/v1/chat/completions" && url.port in listOf(-1,443) && url.userInfo==null && url.query==null && url.ref==null)
        val conn=url.openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects=false; conn.connectTimeout=10000; conn.readTimeout=20000
            conn.requestMethod="POST"; conn.doOutput=true
            conn.setRequestProperty("Authorization","Bearer $token")
            conn.setRequestProperty("Content-Type","application/json")
            val body=JSONObject().put("model","gpt-4.1-mini").put("messages",org.json.JSONArray().put(JSONObject().put("role","user").put("content",PUBLIC_PROMPT))).put("max_completion_tokens",100).toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            check(conn.responseCode==200)
            val bytes=conn.inputStream.use { stream -> val out=java.io.ByteArrayOutputStream(); val buf=ByteArray(1024); while(true){ val n=stream.read(buf); if(n<0)break; check(out.size()+n<=32768); out.write(buf,0,n) }; out.toByteArray() }
            return JSONObject(String(bytes,Charsets.UTF_8)).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").take(1000)
        } finally { conn.disconnect() }
    }
}
