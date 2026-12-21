package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.ProposalStatus

/**
 * Member C's core engine: ProactiveSignal -> structured ProactiveProposal.
 * Pure JVM by default; callers may inject an LLM-backed interpreter and a real
 * attachment index later. No Android imports and no direct DocumentReader call.
 */
class SignalToProposalEngine(
    private val interpreter: SignalInterpreter = LocalRuleInterpreter,
    private val attachmentMatcher: AttachmentMatcher? = null,
    private val deduper: ProposalDeduper = ProposalDeduper(),
    private val store: ProactiveStore? = null,
) {
    fun propose(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        runtime: RuntimeContext = RuntimeContext(),
    ): ProactiveProposal {
        val interpreted = interpreter.interpret(signal, profile)
        val keywords = buildList {
            if (interpreted.courseHint.isNotBlank()) add(interpreted.courseHint)
            if (signal.title.isNotBlank()) add(signal.title)
            if (signal.content.isNotBlank()) add(signal.content.take(400))
        }
        val match = attachmentMatcher?.match(keywords) ?: AttachmentMatch()
        val level = when {
            SafetyPolicyEvaluator.decideDisturbance(profile, interpreted.urgent, runtime) ==
                DisturbanceDecision.SILENT_ARCHIVE -> AutonomyLevel.L1_SILENT
            else -> interpreted.levelHint
        }
        val summary = buildString {
            append(interpreted.summary)
            if (interpreted.deadlineText.isNotBlank()) append(" 截止时间线索：").append(interpreted.deadlineText)
            if (level == AutonomyLevel.L1_SILENT) append("（免打扰时段已静默归档，不弹窗）")
        }

        return ProactiveProposal(
            source = signal.source,
            sourceLabel = signal.sourceApp.ifBlank { signal.source.label },
            title = interpreted.title,
            summary = summary.take(400),
            recommendedPrompt = interpreted.recommendedPrompt,
            relatedAttachmentHint = match.hint,
            level = level,
            status = ProposalStatus.PENDING,
            preferSecondaryDisplay = profile.preferredChannel.wireName == "secondary",
            createdAt = runtime.nowMillis,
        )
    }

    /**
     * Propose + dedup + persist. Returns null when a duplicate was suppressed.
     * The caller should emit the returned proposal to the Proactive Hub.
     */
    fun proposeAndStore(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        runtime: RuntimeContext = RuntimeContext(),
    ): ProactiveProposal? {
        val target = store ?: error("proposeAndStore 需要 ProactiveStore 实例")
        val existing = target.state.value.proposals
        if (deduper.isDuplicate(signal, existing, runtime.nowMillis)) return null
        val proposal = propose(signal, profile, runtime)
        target.addProposal(proposal)
        return proposal
    }
}
