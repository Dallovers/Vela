package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.autonomy.ProposalPriority

/**
 * v0.6 background notification "0-Token local-first" policy.
 *
 * Ordinary / non-urgent notifications are processed purely on-device (history, ad block,
 * pickup extraction, local template cards) and never call the language model. Only two
 * cases may spend tokens:
 *  1. the signal hits a high-priority / urgent rule, or comes from an app the owner
 *     follows closely (and is outside the cooldown window);
 *  2. the owner explicitly opens a message to ask a follow-up, summarize, or request an
 *     action (handled by the chat surfaces, outside this background policy).
 *
 * Pure JVM so the savings rules are unit-tested without network or Android.
 */
object BackgroundTokenPolicy {
    /** Apps followed closely by default: coursework, SMS, WeChat, QQ (owner-overridable). */
    val DEFAULT_FOCUS_PACKAGES: Set<String> = setOf(
        "com.chaoxing.mobile",
        "com.android.mms",
        "com.vivo.mms",
        "com.tencent.mm",
        "com.tencent.mobileqq",
    )

    private val URGENT_WORDS = listOf(
        "紧急", "马上", "立即", "今天", "今晚", "1小时内", "一小时内", "倒计时", "尽快",
    )

    enum class SpendReason { URGENT_RULE, FOCUS_APP }

    sealed class Decision {
        /** Process locally only; zero model tokens. */
        data object LocalOnly : Decision()

        /** Allowed to call the model; carries why so logs / tests stay explicit. */
        data class AllowModel(val reason: SpendReason) : Decision()
    }

    fun textLooksUrgent(text: String): Boolean =
        text.isNotBlank() && URGENT_WORDS.any { text.contains(it, ignoreCase = true) }

    /**
     * Decides whether a background notification signal may call the model.
     * Cooldown always wins: a suppressed burst never spends tokens.
     */
    fun decideSignal(
        source: SignalSource,
        sourceApp: String,
        localUrgent: Boolean,
        localPriority: ProposalPriority,
        inCooldown: Boolean,
        focusPackages: Set<String> = DEFAULT_FOCUS_PACKAGES,
    ): Decision {
        if (inCooldown) return Decision.LocalOnly
        if (localUrgent || localPriority == ProposalPriority.URGENT) {
            return Decision.AllowModel(SpendReason.URGENT_RULE)
        }
        if (source == SignalSource.NOTIFICATION && sourceApp.trim() in focusPackages) {
            return Decision.AllowModel(SpendReason.FOCUS_APP)
        }
        return Decision.LocalOnly
    }

    /**
     * Decides whether a locally built notification-thread card may be polished by
     * [ProactiveNarrator]. Ordinary cards keep the local template (0 tokens).
     */
    fun shouldNarrateThread(
        proposal: ProactiveProposal,
        urgent: Boolean,
        inCooldown: Boolean,
        focusPackages: Set<String> = DEFAULT_FOCUS_PACKAGES,
        explicitUserRequest: Boolean = false,
    ): Boolean {
        if (explicitUserRequest) return true
        if (inCooldown) return false
        if (urgent) return true
        return proposal.source == SignalSource.NOTIFICATION &&
            proposal.sourceApp.trim().isNotBlank() &&
            proposal.sourceApp.trim() in focusPackages
    }

    /** Whether the thread card text matches an urgent rule (aligned with [LocalRuleInterpreter]). */
    fun proposalLooksUrgent(proposal: ProactiveProposal): Boolean = textLooksUrgent(
        listOf(proposal.title, proposal.situation, proposal.summary, proposal.contextSummary, proposal.assistantPitch)
            .filter { it.isNotBlank() }
            .joinToString(" "),
    )

    /** Rough share of background notifications kept fully local, for docs / diagnostics. */
    fun localOnlyShare(total: Int, modelCalls: Int): Double {
        if (total <= 0) return 1.0
        return ((total - modelCalls.coerceIn(0, total)).toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
    }
}
