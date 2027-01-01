package com.deducethelogic.zerotrust
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PipelineBenchmark {
    @Test fun measuredSecurityAndRetrieval() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val run=UUID.randomUUID().toString()
        val file=File(ctx.filesDir,"pipeline-benchmark.jsonl")
        fun measure(name:String,i:Int,block:()->Unit) {
            val start=SystemClock.elapsedRealtimeNanos()
            var ok=false
            try { block(); ok=true } finally {
                file.appendText(JSONObject().put("run_id",run).put("case",name).put("iteration",i)
                    .put("warmup",i==0).put("outcome",if(ok) "ok" else "failed")
                    .put("elapsed_ms",(SystemClock.elapsedRealtimeNanos()-start)/1e6)
                    .put("pss_kib",Debug.getPss()).put("device_model",Build.MODEL)
                    .put("android_api",Build.VERSION.SDK_INT).put("execution_kind","android_unclassified")
                    .put("approval_kind","instrumentation_not_human").toString()+"\n")
            }
        }
        val principal=LocalPrincipal("benchmark",setOf("patient:read","docs:read"),setOf("demo-001"))
        val (priv,pub)=DeviceKeys.load("ztod-bench-agent")
        val (ap,ak)=DeviceKeys.load("ztod-bench-approval")
        val (ep,ek)=DeviceKeys.load("ztod-bench-audit")
        val agent=LocalAgent(principal)
        // Isolated database namespace via instrumentation context, not production audit keys.
        val ledger=ApprovalLedger(InstrumentationRegistry.getInstrumentation().context,ep,ek)
        ledger.use {
            for(i in 0..30) {
                val proposal=ToolProposal("read_demo_patient_summary",mapOf("patient_id" to "demo-001"))
                lateinit var action: SignedAction
                lateinit var approval: HumanApproval
                measure("sign_action",i){ action=ActionSigner(priv,principal.subject).sign(proposal) }
                measure("sign_approval",i){ approval=HumanApproval.issue(action,ap) }
                measure("authorized_read_and_audit",i){ assertTrue(it.execute(action,approval,ak,pub,principal,agent).allowed) }
                measure("replay_denied",i){ assertFalse(it.execute(action,approval,ak,pub,principal,agent).allowed) }
                val other=ActionSigner(priv,principal.subject).sign(proposal.copy(arguments=mapOf("patient_id" to "demo-002")))
                measure("cross_resource_denied",i){ assertFalse(it.execute(other,HumanApproval.issue(other,ap),ak,pub,principal,agent).allowed) }
                measure("modified_action_denied",i){ assertFalse(it.execute(other,approval,ak,pub,principal,agent).allowed) }
                measure("audit_verify",i){ assertTrue(it.verify().first>0) }
            }
        }
        val dir=File(ctx.filesDir,"retrieval")
        measure("encoder_load",0) { SemanticRetrieval(dir).close() }
        SemanticRetrieval(dir).use { encoder ->
            val docs=listOf(Triple("docs:read","public","Synthetic records require authorization."),Triple("docs:restricted","private","Restricted synthetic memo."))
            for(i in 0..30) {
                measure("embedding",i){ assertEquals(384,encoder.embed("record permissions").size) }
                measure("scoped_retrieval",i){
                    val hits=encoder.retrieve("restricted synthetic memo",docs,principal.scopes)
                    assertTrue(hits.none { it.first=="Restricted synthetic memo." })
                    assertEquals(1,hits.size)
                }
            }
        }
    }
}
