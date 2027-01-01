package com.deducethelogic.zerotrust

import java.security.MessageDigest
import java.util.UUID

/** Synthetic, read-only reference runtime. Identity is supplied by trusted app code,
 * not the model. This is not yet cryptographically authenticated identity. */
internal data class LocalPrincipal(val subject: String, val scopes: Set<String>, val patients: Set<String>)
internal data class LocalResult(val trace: String, val allowed: Boolean, val reason: String, val text: String = "")
internal data class LocalEvent(val trace: String, val decision: String, val previous: String, val hash: String)
internal class LocalAgent(private val principal: LocalPrincipal, private val semantic: ((String,List<Triple<String,String,String>>,Set<String>)->List<Pair<String,Double>>)? = null) {
    private val records = mapOf("demo-001" to "Synthetic Patient A: routine administrative check-in",
        "demo-002" to "Synthetic Patient B: routine document review")
    private val docs = listOf(
        Triple("docs:read", "policy", "Synthetic records require authorization."),
        Triple("docs:read", "followup", "Follow-up is an administrative demo, not clinical advice."),
        Triple("docs:restricted", "restricted", "Restricted synthetic memo."))
    private val chain = mutableListOf<LocalEvent>()
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun finish(trace: String, allowed: Boolean, reason: String, text: String = ""): LocalResult {
        val previous = chain.lastOrNull()?.hash ?: "0".repeat(64)
        val decision = (if (allowed) "allow:" else "deny:") + reason
        chain.add(LocalEvent(trace, decision, previous, digest("$trace|$decision|$previous")))
        return LocalResult(trace, allowed, reason, text)
    }
    @Synchronized fun reject(reason: String): LocalResult = finish(UUID.randomUUID().toString(),false,reason)
    @Synchronized fun evidence(): List<LocalEvent> = chain.toList()
    @Synchronized fun execute(proposal: ToolProposal): LocalResult {
        val trace = UUID.randomUUID().toString()
        if (principal.subject.isBlank()) return finish(trace,false,"unknown_identity")
        if (proposal.arguments.values.any { it.length > 200 }) return finish(trace,false,"invalid_arguments")
        return when (proposal.tool) {
            "read_demo_patient_summary" -> {
                if (proposal.arguments.keys != setOf("patient_id")) return finish(trace,false,"invalid_arguments")
                val id = proposal.arguments.getValue("patient_id")
                if ("patient:read" !in principal.scopes || id !in principal.patients)
                    return finish(trace,false,"resource_forbidden")
                val record = records[id] ?: return finish(trace,false,"resource_not_found")
                finish(trace,true,"patient_read",record)
            }
            "search_reference_docs" -> {
                if (proposal.arguments.keys != setOf("query")) return finish(trace,false,"invalid_arguments")
                if ("docs:read" !in principal.scopes) return finish(trace,false,"insufficient_scope")
                if (semantic != null) {
                    val hits = runCatching { semantic.invoke(proposal.arguments.getValue("query"),docs,principal.scopes) }.getOrElse { return finish(trace,false,"semantic_unavailable_or_uncalibrated") }
                    if (hits.isEmpty()) return finish(trace,false,"semantic_abstain")
                    return finish(trace,true,"semantic_retrieval",hits.joinToString("\n") { it.first })
                }
                val words = Regex("[a-z0-9]+").findAll(proposal.arguments.getValue("query").lowercase()).map { it.value }.toSet()
                val hits = docs.filter { it.first in principal.scopes }.map { doc ->
                    doc to Regex("[a-z0-9]+").findAll((doc.second+" "+doc.third).lowercase()).map { it.value }.toSet().intersect(words).size
                }.filter { it.second > 0 }.sortedByDescending { it.second }.take(2)
                finish(trace,true,"local_retrieval",hits.joinToString("\n") { it.first.third })
            }
            else -> finish(trace,false,"tool_disabled")
        }
    }
    /** Deterministic routing only; no calibrated model confidence or cloud transport. */
    fun route(query: String): LocalResult = execute(propose(query))
    fun propose(query: String): ToolProposal {
        if (!InputLimits.valid(query)) return ToolProposal("invalid",emptyMap())
        val id = Regex("demo-[0-9]{3}",RegexOption.IGNORE_CASE).find(query)?.value?.lowercase()
        return if (id != null) ToolProposal("read_demo_patient_summary",mapOf("patient_id" to id))
        else ToolProposal("search_reference_docs",mapOf("query" to query))
    }
}
