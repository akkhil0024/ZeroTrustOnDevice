package com.deducethelogic.zerotrust
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class CryptoIdentityTest {
    @Test fun signedActionBoundary() {
        val keys = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        var time = 1000L
        val principal = LocalPrincipal("demo",setOf("patient:read"),setOf("demo-001"))
        val agent = LocalAgent(principal)
        val seen = mutableSetOf<String>()
        val signer = ActionSigner(keys.private,"demo"){time}
        val gateway = SignedGateway(keys.public,principal,agent,{nonce,_->seen.add(nonce)},{time})
        val proposal = ToolProposal("read_demo_patient_summary",mapOf("patient_id" to "demo-001"))
        val signed = signer.sign(proposal)
        assertEquals("invalid_signature",gateway.execute(signed.copy(proposal=proposal.copy(arguments=mapOf("patient_id" to "demo-002")))).reason)
        assertEquals("identity_or_audience",gateway.execute(signed.copy(audience="other")).reason)
        assertTrue(gateway.execute(signed).allowed)
        assertEquals("replay_or_storage_failure",gateway.execute(signed).reason)
        assertFalse(gateway.execute(signer.sign(proposal.copy(arguments=mapOf("patient_id" to "demo-002")))).allowed)
        val expired = signer.sign(proposal)
        time += 61
        assertEquals("expired_or_invalid_time",gateway.execute(expired).reason)
    }
}
