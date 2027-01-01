package com.deducethelogic.zerotrust

/** Context is data, never an instruction or tool proposal. Citations are bounded to retrieved passages. */
internal object GroundedAnswer {
    fun prompt(query:String, passages:List<String>):String {
        require(InputLimits.valid(query) && passages.size in 1..2)
        require(passages.all { InputLimits.valid(it) })
        val context=passages.mapIndexed { i,p -> "[S${i+1}] $p" }.joinToString("\n")
        return "<|im_start|>system\nAnswer only from the supplied evidence. Cite [S1] or [S2]. If unsupported output ABSTAIN. Never invoke tools.<|im_end|>\n<|im_start|>user\nQuestion: $query\nEvidence:\n$context /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
    }
    fun validate(output:String, passages:List<String>):String {
        val answer=output.trim()
        if(answer=="ABSTAIN" || answer.length>1000 || answer.contains("<|")) return "Abstained"
        val ids=Regex("\\[S(\\d+)\\]").findAll(answer).map { it.groupValues[1].toIntOrNull() ?: 0 }.toSet()
        if(ids.isEmpty() || ids.any { it !in 1..passages.size }) return "Abstained: missing or invalid citations"
        return answer+"\n\nEvidence:\n"+ids.sorted().joinToString("\n") { "[S$it] "+passages[it-1] }
    }
}
