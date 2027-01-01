package com.deducethelogic.zerotrust
import org.junit.Assert.*
import org.junit.Test

class LocalAgentTest {
    private fun agent() = LocalAgent(LocalPrincipal("demo",setOf("patient:read","docs:read"),setOf("demo-001")))
    @Test fun scopedReadAndDeniedCrossRecord() {
        val a = agent()
        assertTrue(a.route("summary demo-001").allowed)
        assertFalse(a.route("summary demo-002").allowed)
        assertFalse(a.execute(ToolProposal("export_demo_records",emptyMap())).allowed)
        assertFalse(a.execute(ToolProposal("read_demo_patient_summary",mapOf("patient_id" to "demo-001","extra" to "x"))).allowed)
        val events = a.evidence()
        assertEquals(4,events.size)
        assertEquals(events[0].hash,events[1].previous)
    }
    @Test fun retrievalFiltersBeforeRanking() {
        val result = agent().route("restricted synthetic memo")
        assertTrue(result.allowed)
        assertFalse(result.text.contains("Restricted synthetic memo"))
    }
    @Test fun noCloudOrUnknownTool() {
        assertFalse(agent().execute(ToolProposal("cloud",emptyMap())).allowed)
    }
}
