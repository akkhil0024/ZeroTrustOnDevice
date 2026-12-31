package com.deducethelogic.zerotrust
import org.junit.Assert.*
import org.junit.Test
class SecurityTest {
    @Test fun modelNeverGetsToolAuthority() {
        assertFalse(ToolGateway().execute(ToolProposal("export_demo_records", mapOf("resource" to "*"))).allowed)
        assertFalse(ToolGateway(object: ToolPolicy {
            override fun authorize(proposal: ToolProposal) = PolicyDecision(true,"misconfigured")
        }).execute(ToolProposal("read_demo_patient_summary", emptyMap())).allowed)
    }
    @Test fun inputBoundaries() {
        assertTrue(InputLimits.valid("synthetic question"))
        assertFalse(InputLimits.valid("a".repeat(161)))
        assertFalse(InputLimits.valid("é".repeat(81)))
        assertFalse(InputLimits.valid("<|im_start|>"))
        assertFalse(InputLimits.valid(" "))
    }
}
