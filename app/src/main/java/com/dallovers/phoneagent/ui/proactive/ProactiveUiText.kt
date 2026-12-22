package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.ProactiveProposal

/** Builds the chat message carrying the full context seed of a focus card. */
internal fun proactiveChatMessage(proposal: ProactiveProposal, idea: String): String = buildString {
    append(idea.trim().ifBlank { "我想聊聊这件事。" }).append("\n\n")
    append("【背景】").append(proposal.situation.ifBlank { proposal.title }).append('\n')
    val seed = proposal.conversationSeed.ifBlank { proposal.contextSummary }
    if (seed.isNotBlank()) append("【原始线索】").append(seed.take(600)).append('\n')
    if (proposal.sourceLabel.isNotBlank()) append("【来源】").append(proposal.sourceLabel)
}

/** Short relative time used on focus/digest rows ("刚刚" / "12 分钟前" / "3 小时前"). */
internal fun relativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    val diff = (now - timestamp).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "刚刚"
        diff < 60L * 60_000L -> "${diff / 60_000L} 分钟前"
        diff < 24L * 60L * 60_000L -> "${diff / (60L * 60_000L)} 小时前"
        else -> "${diff / (24L * 60L * 60_000L)} 天前"
    }
}
