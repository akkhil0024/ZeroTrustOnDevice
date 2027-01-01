package com.deducethelogic.zerotrust

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID

internal data class SignedAction(val subject: String, val audience: String, val issued: Long,
    val expires: Long, val nonce: String, val proposal: ToolProposal, val signature: ByteArray) {
    fun payload(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeUTF("ztod-action-v1")
            out.writeUTF(subject); out.writeUTF(audience)
            out.writeLong(issued); out.writeLong(expires); out.writeUTF(nonce)
            out.writeUTF(proposal.tool); out.writeInt(proposal.arguments.size)
            proposal.arguments.toSortedMap().forEach { (k,v) -> out.writeUTF(k); out.writeUTF(v) }
        }
        return bytes.toByteArray()
    }
}
internal class ActionSigner(private val key: PrivateKey, private val subject: String,
    private val now: () -> Long = { System.currentTimeMillis()/1000 }) {
    fun sign(proposal: ToolProposal): SignedAction {
        val time = now()
        val action = SignedAction(subject,"ztod-local-gateway",time,time+60,UUID.randomUUID().toString(),
            proposal.copy(arguments=proposal.arguments.toMap()),byteArrayOf())
        val signature = Signature.getInstance("SHA256withECDSA").apply { initSign(key); update(action.payload()) }.sign()
        return action.copy(signature=signature)
    }
}
internal class SignedGateway(private val key: PublicKey, private val principal: LocalPrincipal,
    private val agent: LocalAgent, private val consume: (String,Long)->Boolean,
    private val now: ()->Long = { System.currentTimeMillis()/1000 }) {
    @Synchronized fun execute(action: SignedAction): LocalResult {
        fun deny(reason: String) = agent.reject(reason)
        val time = now()
        val snapshot = action.copy(proposal=action.proposal.copy(arguments=action.proposal.arguments.toMap()),signature=action.signature.copyOf())
        if (snapshot.subject != principal.subject || snapshot.audience != "ztod-local-gateway") return deny("identity_or_audience")
        if (snapshot.issued < time-60 || snapshot.issued > time || snapshot.expires <= time ||
            snapshot.expires > snapshot.issued+60) return deny("expired_or_invalid_time")
        if (snapshot.nonce.length != 36 || snapshot.proposal.tool.length > 100 ||
            snapshot.proposal.arguments.size > 4 || snapshot.proposal.arguments.any { it.key.length > 100 || it.value.length > 200 }) return deny("invalid_payload")
        val valid = runCatching { Signature.getInstance("SHA256withECDSA").apply {
            initVerify(key); update(snapshot.payload())
        }.verify(snapshot.signature) }.getOrDefault(false)
        if (!valid) return deny("invalid_signature")
        if (!runCatching { consume(snapshot.nonce,snapshot.expires) }.getOrDefault(false)) return deny("replay_or_storage_failure")
        return agent.execute(snapshot.proposal)
    }
}
internal object DeviceKeys {
    @Synchronized fun load(): Pair<PrivateKey,PublicKey> {
        val alias = "ztod-action-signing-v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build())
            }.generateKeyPair()
        }
        return (store.getKey(alias,null) as PrivateKey) to store.getCertificate(alias).publicKey
    }
}
