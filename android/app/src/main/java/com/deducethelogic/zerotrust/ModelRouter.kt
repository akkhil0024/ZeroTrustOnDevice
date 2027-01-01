package com.deducethelogic.zerotrust

internal data class RouteDecision(val proposal: ToolProposal?, val reason: String)
/** Exact, bounded output grammar. Agreement is a heuristic, not calibrated probability. */
internal object ModelRouter {
    const val MAX_OUTPUT = 512
    fun prompt(query: String): String {
        require(InputLimits.valid(query))
        return "<|im_start|>system\nClassify the user request. Output exactly one line: READ demo-001 or READ demo-002 for patient summary; SEARCH for reference documents; ABSTAIN otherwise. Never execute tools.<|im_end|>\n<|im_start|>user\n$query /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
    }
    fun decide(query: String, output: String): RouteDecision {
        if (!InputLimits.valid(query) || output.length > MAX_OUTPUT) return RouteDecision(null,"invalid_input_or_output")
        val line=output.trim()
        val ids=Regex("demo-[0-9]{3}",RegexOption.IGNORE_CASE).findAll(query).map { it.value.lowercase() }.toSet()
        if (line == "ABSTAIN") return RouteDecision(null,"model_abstained_cloud_disabled")
        val read=Regex("READ (demo-00[12])").matchEntire(line)
        if (read != null && ids == setOf(read.groupValues[1]))
            return RouteDecision(ToolProposal("read_demo_patient_summary",mapOf("patient_id" to read.groupValues[1])),"model_resource_agreement")
        if (line == "SEARCH" && ids.isEmpty())
            return RouteDecision(ToolProposal("search_reference_docs",mapOf("query" to query)),"model_retrieval_proposal")
        return RouteDecision(null,"ambiguous_or_invalid_proposal_cloud_disabled")
    }
}
