package com.deducethelogic.zerotrust
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID

/** In-process JSON-RPC transport; identity and approval are supplied out of band by trusted UI. */
internal class LocalMcp(private val principal:LocalPrincipal,private val executeApproved:(ToolProposal)->LocalResult) {
    private var initialized=false
    private var ready=false
    fun exchange(raw:String):String? {
        require(raw.toByteArray().size<=8192)
        val r=JSONObject(raw)
        val id=r.opt("id")
        fun response(value:JSONObject)=JSONObject().put("jsonrpc","2.0").put("id",id ?: JSONObject.NULL).put("result",value).toString()
        fun error(code:Int)=JSONObject().put("jsonrpc","2.0").put("id",id ?: JSONObject.NULL).put("error",JSONObject().put("code",code).put("message","Request rejected")).toString()
        if(r.optString("jsonrpc")!="2.0") return error(-32600)
        val params=r.optJSONObject("params") ?: JSONObject()
        return when(r.optString("method")) {
            "initialize" -> { if(id==null || params.optString("protocolVersion")!="2025-03-26") return error(-32602)
                initialized=true; ready=false
                response(JSONObject().put("protocolVersion","2025-03-26").put("capabilities",JSONObject().put("tools",JSONObject())).put("serverInfo",JSONObject().put("name","ztod-local").put("version","0.1"))) }
            "notifications/initialized" -> { if(initialized && id==null) ready=true; null }
            "tools/list" -> { if(!ready || id==null) return error(-32600)
                val tools=JSONArray()
                fun add(name:String,arg:String) { tools.put(JSONObject().put("name",name).put("inputSchema",JSONObject().put("type","object").put("properties",JSONObject().put(arg,JSONObject().put("type","string"))).put("required",JSONArray().put(arg)).put("additionalProperties",false))) }
                if("patient:read" in principal.scopes) add("read_demo_patient_summary","patient_id")
                if("docs:read" in principal.scopes) add("search_reference_docs","query")
                response(JSONObject().put("tools",tools)) }
            "tools/call" -> { if(!ready || id==null) return error(-32600)
                val args=params.optJSONObject("arguments") ?: return error(-32602)
                val map=mutableMapOf<String,String>()
                for(k in args.keys()) { val v=args.opt(k); if(v !is String || v.length>200 || map.size>=4) return error(-32602); map[k]=v }
                val result=executeApproved(ToolProposal(params.optString("name"),map))
                response(JSONObject().put("isError",!result.allowed).put("content",JSONArray().put(JSONObject().put("type","text").put("text",result.text))).put("_meta",JSONObject().put("reason",result.reason).put("trace",result.trace))) }
            else -> if(id==null) null else error(-32601)
        }
    }
    fun call(proposal:ToolProposal):LocalResult {
        fun req(method:String,params:JSONObject=JSONObject())=JSONObject().put("jsonrpc","2.0").put("id",UUID.randomUUID().toString()).put("method",method).put("params",params).toString()
        check(JSONObject(checkNotNull(exchange(req("initialize",JSONObject().put("protocolVersion","2025-03-26"))))).has("result"))
        exchange(JSONObject().put("jsonrpc","2.0").put("method","notifications/initialized").toString())
        val result=JSONObject(checkNotNull(exchange(req("tools/call",JSONObject().put("name",proposal.tool).put("arguments",JSONObject(proposal.arguments)))))).getJSONObject("result")
        val meta=result.getJSONObject("_meta")
        return LocalResult(meta.getString("trace"),!result.getBoolean("isError"),meta.getString("reason"),result.getJSONArray("content").getJSONObject(0).getString("text"))
    }
}
