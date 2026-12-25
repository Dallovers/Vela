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
    ): ProactiveProposal = describe(signal, profile, runtime).proposal

    /**
     * Rich result for Member B's v2 chat-first hub. Carries the assistant pitch,
     * selectable branches and conversation seed without changing ProactiveProposal.
     */
    fun describe(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        runtime: RuntimeContext = RuntimeContext(),
        recentSignals: List<ProactiveSignal> = emptyList(),
    ): ProposalDescription {
        // Reject Vela's own OCR garbage and stale deadlines before any interpretation.
        if (SignalQualityGuard.reasonToDrop(signal, runtime.nowMillis) != null) {
            return ProposalDescription(
                proposal = ProactiveProposal(
                    source = signal.source,
                    sourceLabel = signal.sourceApp.ifBlank { signal.source.label },
                    title = "",
                    summary = "",
                    recommendedPrompt = "",
                    level = AutonomyLevel.L1_SILENT,
                    createdAt = runtime.nowMillis,
                ),
                assistantPitch = "",
                suggestedOptions = emptyList(),
                priority = ProposalPriority.IGNORE,
                conversationSeed = "",
                attachmentMatch = AttachmentMatch(),
            )
        }
        // Attachment matching must happen before interpretation so the interpreter
        // (especially an LLM) can actually see which courseware was hit.
        val keywords = buildList {
            add(signal.content)
            if (signal.title.isNotBlank()) add(signal.title)
            // Only the course actually mentioned in this signal — avoid cross-course
            // false positives from dumping every profile.courses entry into the match.
            profile.courses.firstOrNull { it.length >= 2 && (signal.title + signal.content).contains(it) }
                ?.let { add(it) }
        }
        val match = attachmentMatcher?.match(keywords) ?: AttachmentMatch()
        val interpreted = interpreter.interpret(signal, profile, InterpretationContext(match, recentSignals))

        val level = when {
            interpreted.priority == ProposalPriority.IGNORE -> AutonomyLevel.L1_SILENT
            SafetyPolicyEvaluator.decideDisturbance(profile, interpreted.urgent, runtime) ==
                DisturbanceDecision.SILENT_ARCHIVE -> AutonomyLevel.L1_SILENT
            interpreted.priority == ProposalPriority.DIGEST_ONLY -> AutonomyLevel.L1_SILENT
            else -> interpreted.levelHint
        }

        val pitch = interpreted.assistantPitch.ifBlank { interpreted.summary }
        val summary = buildString {
            append(pitch)
            if (interpreted.deadlineText.isNotBlank()) append(" 截止时间线索：").append(interpreted.deadlineText)
            if (level == AutonomyLevel.L1_SILENT) append("（不急或正在免打扰，已悄悄收进「已归档」）")
        }

        val proposal = ProactiveProposal(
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

        return ProposalDescription(
            proposal = proposal,
            assistantPitch = pitch,
            suggestedOptions = interpreted.suggestedOptions,
            priority = interpreted.priority,
            conversationSeed = interpreted.conversationSeed,
            attachmentMatch = match,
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
        if (!SignalQualityGuard.isUsable(signal, runtime.nowMillis)) return null
        val existing = target.state.value.proposals
        if (deduper.isDuplicate(signal, existing, runtime.nowMillis)) return null
        val proposal = propose(signal, profile, runtime)
        target.addProposal(proposal)
        return proposal
    }
}

/** Everything B's v2 hub needs to render one signal as a chat-style, actionable suggestion. */
data class ProposalDescription(
    val proposal: ProactiveProposal,
    val assistantPitch: String,
    val suggestedOptions: List<ProposalActionOption>,
    val priority: ProposalPriority,
    val conversationSeed: String,
    val attachmentMatch: AttachmentMatch,
)
