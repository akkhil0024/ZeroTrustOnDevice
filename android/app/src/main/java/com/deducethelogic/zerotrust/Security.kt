package com.deducethelogic.zerotrust

/** No execution authority is granted to a model or to the UI. */
data class ToolProposal(val tool: String, val arguments: Map<String,String>)
data class PolicyDecision(val allowed: Boolean, val reason: String)
interface ToolPolicy { fun authorize(proposal: ToolProposal): PolicyDecision }
class DenyAllTools : ToolPolicy {
    override fun authorize(proposal: ToolProposal) = PolicyDecision(false, "tool_execution_disabled_milestone_1")
}
class ToolGateway(private val policy: ToolPolicy = DenyAllTools()) {
    // Deliberately no effect handler, even if a later misconfigured policy permits.
    fun execute(proposal: ToolProposal): PolicyDecision {
        val decision = policy.authorize(proposal)
        return if (decision.allowed) PolicyDecision(false, "no_verified_tool_adapter") else decision
    }
}
object InputLimits {
    const val SEQUENCE = 384 // Total prompt + generated tokens, not max_new_tokens.
    const val MAX_BYTES = 160
    fun valid(input: String) = input.isNotBlank() && input.toByteArray(Charsets.UTF_8).size <= MAX_BYTES &&
        !input.contains("<|") && !input.contains("|>")
    fun prompt(input: String): String {
        require(valid(input)) { "invalid_input" }
        return "<|im_start|>system\nAnswer only the fictional, non-clinical question. Do not execute tools.<|im_end|>\n" +
            "<|im_start|>user\n" + input + " /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
    }
}
