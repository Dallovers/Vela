package com.dallovers.phoneagent.proactive

/**
 * One folded update inside a merged proactive bubble (`ProactiveChatMessage.mergedUpdates`).
 * The folded list always keeps the original messages verbatim, oldest first.
 */
data class ProactiveMergedUpdate(
    val id: String = "",
    val text: String = "",
    val sourceLabel: String = "",
    val timestamp: Long = 0L,
    val proposalId: String = "",
)

/**
 * Anti-flood merge policy for the Proactive Chat stream: messages from the same source about
 * the same topic within a 30 minute window are folded into one main bubble instead of
 * stacking new bubbles.
 */
object ProactiveMergePolicy {
    const val MERGE_WINDOW_MS = 30L * 60L * 1000L
    const val MAX_MERGED_UPDATES = 12

    /** Normalises a title into CJK/alphanumeric characters used for topic comparison. */
    fun topicKey(text: String): String {
        val kept = StringBuilder()
        for (ch in text.lowercase()) {
            if (ch.isLetterOrDigit()) kept.append(ch)
        }
        return kept.toString().take(48)
    }

    /**
     * True when two texts talk about the same topic: one contains the other (for keys of
     * at least 3 chars) or their character bigrams overlap by at least 60%.
     */
    fun sameTopic(first: String, second: String): Boolean {
        val a = topicKey(first)
        val b = topicKey(second)
        if (a.length < 2 || b.length < 2) return false
        if (a == b) return true
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        if (shorter.length >= 3 && longer.contains(shorter)) return true
        val bigramsA = bigrams(a)
        val bigramsB = bigrams(b)
        val shared = bigramsA.count { it in bigramsB }
        val minSize = minOf(bigramsA.size, bigramsB.size)
        return minSize > 0 && shared >= 2 && shared * 10 >= minSize * 6
    }

    private fun bigrams(value: String): Set<String> {
        if (value.length < 2) return emptySet()
        val result = HashSet<String>()
        for (i in 0 until value.length - 1) result += value.substring(i, i + 2)
        return result
    }

    /** Same app / thread; messages with blank source metadata fall back to the source label. */
    fun sameSource(existing: ProactiveChatMessage, incoming: ProactiveChatMessage): Boolean {
        val sameApp = existing.sourceApp.isNotBlank() && incoming.sourceApp.isNotBlank() &&
            existing.sourceApp.equals(incoming.sourceApp, ignoreCase = true)
        if (sameApp) {
            val bothKeys = existing.conversationKey.isNotBlank() && incoming.conversationKey.isNotBlank()
            return if (bothKeys) existing.conversationKey == incoming.conversationKey else true
        }
        if (existing.conversationKey.isNotBlank() && incoming.conversationKey.isNotBlank()) {
            if (existing.conversationKey == incoming.conversationKey) return true
        }
        return (existing.sourceApp.isBlank() || incoming.sourceApp.isBlank()) &&
            existing.sourceLabel.isNotBlank() &&
            existing.sourceLabel.trim() == incoming.sourceLabel.trim()
    }

    /** Whether [incoming] should be folded into [existing] rather than shown as a new bubble. */
    fun canMerge(
        existing: ProactiveChatMessage,
        incoming: ProactiveChatMessage,
        windowMs: Long = MERGE_WINDOW_MS,
    ): Boolean {
        if (existing.role != "assistant" || existing.proposalId.isBlank()) return false
        if (incoming.role != "assistant" || incoming.proposalId.isBlank()) return false
        if (existing.proposalId == incoming.proposalId) return false
        val delta = incoming.timestamp - existing.timestamp
        if (delta < 0L || delta > windowMs) return false
        if (!sameSource(existing, incoming)) return false
        val first = existing.themeKey.ifBlank { existing.text }
        val second = incoming.themeKey.ifBlank { incoming.text }
        return sameTopic(first, second)
    }

    /**
     * Folds [incoming] into [existing]: the bubble jumps to the newest text/timestamp while
     * every original message stays verbatim inside `mergedUpdates`.
     */
    fun mergeInto(existing: ProactiveChatMessage, incoming: ProactiveChatMessage): ProactiveChatMessage {
        val history = if (existing.mergedUpdates.isEmpty()) {
            listOf(existing.asMergedUpdate())
        } else {
            existing.mergedUpdates
        }
        val folded = (history + incoming.asMergedUpdate()).takeLast(MAX_MERGED_UPDATES)
        return existing.copy(
            text = incoming.text,
            timestamp = incoming.timestamp,
            sourceLabel = incoming.sourceLabel.ifBlank { existing.sourceLabel },
            sourceApp = incoming.sourceApp.ifBlank { existing.sourceApp },
            conversationKey = incoming.conversationKey.ifBlank { existing.conversationKey },
            attachmentHint = incoming.attachmentHint.ifBlank { existing.attachmentHint },
            mergedUpdates = folded,
            // A newly folded update is news again: surface it as unread.
            read = false,
        )
    }

    fun ProactiveChatMessage.asMergedUpdate(): ProactiveMergedUpdate = ProactiveMergedUpdate(
        id = id,
        text = text,
        sourceLabel = sourceLabel,
        timestamp = timestamp,
        proposalId = proposalId,
    )

    /** Fold bar label, e.g. "已合并 4 条相关动态" (counts every folded update including the first). */
    fun mergedUpdatesLabel(message: ProactiveChatMessage): String =
        "已合并 ${message.mergedUpdates.size} 条相关动态"
}
