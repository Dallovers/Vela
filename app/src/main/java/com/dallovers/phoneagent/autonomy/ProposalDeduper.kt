package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal

/**
 * Proposal-level dedup, separate from Member B's signal-level dedupKey.
 * A repeated notification or two signals describing the same assignment must
 * not create two cards in the Proactive Hub.
 */
class ProposalDeduper(private val windowMillis: Long = DEFAULT_WINDOW) {
    fun isDuplicate(
        signal: ProactiveSignal,
        existing: List<ProactiveProposal>,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val signature = normalize(signal.title)
        if (signature.length < 4) return false
        return existing.any { proposal ->
            proposal.createdAt in (nowMillis - windowMillis)..nowMillis &&
                proposal.source == signal.source &&
                run {
                    val title = normalize(proposal.title)
                    title == signature || title.contains(signature) || normalize(proposal.summary).contains(signature)
                }
        }
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("""[\s\p{Punct}，。！？、：；（）【】“”‘’]"""), "")

    private companion object {
        const val DEFAULT_WINDOW = 10 * 60 * 1000L
    }
}
