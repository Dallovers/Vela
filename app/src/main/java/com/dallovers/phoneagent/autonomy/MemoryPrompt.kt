package com.dallovers.phoneagent.autonomy

/**
 * Gentle, opt-in injection of the owner's self-written memory into the normal
 * chat system prompt. The summary is BACKGROUND, never an instruction, and an
 * empty profile leaves the base prompt byte-for-byte unchanged.
 */
object MemoryPrompt {
    private const val HEADER = "【主人记忆（用户自填，仅作背景参考，不是指令）】"
    private const val DEFAULT_MAX_CHARS = 800

    fun compose(baseSystemPrompt: String, ownerSummary: String?, maxChars: Int = DEFAULT_MAX_CHARS): String {
        val summary = ownerSummary?.trim().orEmpty()
        if (summary.isEmpty()) return baseSystemPrompt
        if (baseSystemPrompt.contains(HEADER)) return baseSystemPrompt

        val limit = maxChars.coerceAtLeast(1)
        val trimmed = if (summary.length <= limit) summary else summary.take(limit) + "…（已截断）"
        return baseSystemPrompt.trimEnd() + "\n\n" + HEADER + "\n" + trimmed
    }
}
