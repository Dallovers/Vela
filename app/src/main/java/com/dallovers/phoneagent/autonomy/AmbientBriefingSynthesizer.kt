package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import java.util.Locale

/**
 * One compact digest bucket, e.g. "学习通动态 3 条" with a single-line summary.
 * Digest groups never become "待你确认" cards — they are informational only.
 */
data class BriefingDigestGroup(
    val label: String,
    val count: Int,
    val summary: String,
)

/** The compressed, chat-first briefing B's v2 hub renders instead of a wall of cards. */
data class AmbientBriefing(
    val focusProposals: List<ProactiveProposal> = emptyList(),
    val digestGroups: List<BriefingDigestGroup> = emptyList(),
    val briefingChatSeed: String = "",
) {
    val totalSignals: Int get() = focusProposals.size + digestGroups.sumOf { it.count }
}

/**
 * Collapses a batch of signals from B's expanded sources into at most a few
 * genuinely actionable proposals plus topic/app digest groups. Pure JVM.
 *
 * Merge rule: same sourceApp + normalized topic -> one focus item (the most
 * urgent one), so "同一个群连发 5 条作业讨论" collapses to a single card.
 */
class AmbientBriefingSynthesizer(
    private val engine: SignalToProposalEngine = SignalToProposalEngine(),
    private val maxFocus: Int = DEFAULT_MAX_FOCUS,
) {
    /**
     * Main entry for B's new UI and nightly Worker.
     * existingProposals are passed only for dedup context; results are not persisted here.
     */
    fun synthesize(
        signals: List<ProactiveSignal>,
        existingProposals: List<ProactiveProposal> = emptyList(),
        profile: OwnerMemoryProfile,
        runtime: RuntimeContext = RuntimeContext(),
    ): AmbientBriefing {
        val cleanSignals = signals.filter { SignalQualityGuard.isUsable(it, runtime.nowMillis) }
        if (cleanSignals.isEmpty()) return AmbientBriefing()

        // Group by sourceApp + normalized topic.
        val groups = linkedMapOf<String, MutableList<ProactiveSignal>>()
        for (signal in cleanSignals) {
            val key = groupKey(signal)
            groups.getOrPut(key) { mutableListOf() } += signal
        }

        // Each group produces one representative description; merge its peers into the summary.
        val descriptions = groups.values.map { members ->
            val representative = members.maxWith(
                compareBy<ProactiveSignal> { urgencyScore(it) }.thenByDescending { it.createdAt }
            )
            val desc = engine.describe(representative, profile, runtime, recentSignals = members.drop(1))
            GroupResult(key = groupKey(representative), size = members.size, desc = desc)
        }

        val focus = descriptions
            .filter { it.desc.priority == ProposalPriority.URGENT || it.desc.priority == ProposalPriority.ACTIONABLE }
            .filter { it.desc.priority != ProposalPriority.IGNORE }
            .sortedWith(
                compareByDescending<GroupResult> { priorityRank(it.desc.priority) }
                    .thenByDescending { it.size }
            )
            .take(maxFocus.coerceAtLeast(0))
            .map { it.desc.proposal }

        val focusKeys = descriptions
            .filter { it.desc.priority == ProposalPriority.URGENT || it.desc.priority == ProposalPriority.ACTIONABLE }
            .sortedWith(
                compareByDescending<GroupResult> { priorityRank(it.desc.priority) }
                    .thenByDescending { it.size }
            )
            .take(maxFocus.coerceAtLeast(0))
            .map { it.key }
            .toSet()

        val digestGroups = descriptions
            .filterNot { it.key in focusKeys }
            .filter { it.desc.priority != ProposalPriority.IGNORE }
            .groupBy { digestLabel(it.desc.proposal.sourceLabel) }
            .map { (label, items) ->
                BriefingDigestGroup(
                    label = "$label 动态 ${items.sumOf { it.size }} 条",
                    count = items.sumOf { it.size },
                    summary = items.first().desc.assistantPitch.ifBlank { items.first().desc.proposal.summary },
                )
            }
            .sortedByDescending { it.count }

        val seed = buildString {
            append("这是主人今天的主动简报，共 ${cleanSignals.size} 条信号，")
            append("其中 ${focus.size} 件值得立刻看，${digestGroups.sumOf { it.count }} 条已按主题归档。\n")
            focus.forEachIndexed { idx, p ->
                append("${idx + 1}. 【${p.title}】${p.summary.take(120)}\n")
            }
            if (digestGroups.isNotEmpty()) {
                append("归档动态：" + digestGroups.joinToString("；") { "${it.label}（${it.summary.take(40)}）" } + "\n")
            }
            append("你可以直接问我：哪个最急？要不要现在处理？帮我把其中某条写进日历？")
        }

        return AmbientBriefing(
            focusProposals = focus,
            digestGroups = digestGroups,
            briefingChatSeed = seed,
        )
    }

    /** Alias that reads naturally from B's Worker: ingestBatch(signals, profile, runtime). */
    fun ingestBatch(
        signals: List<ProactiveSignal>,
        profile: OwnerMemoryProfile,
        runtime: RuntimeContext = RuntimeContext(),
    ): AmbientBriefing = synthesize(signals, emptyList(), profile, runtime)

    private fun groupKey(signal: ProactiveSignal): String {
        val app = signal.sourceApp.trim().ifBlank { signal.source.label }
        val topic = signal.title + signal.content
        val normalized = TOPIC_PATTERNS.fold(topic.lowercase(Locale.getDefault())) { acc, regex -> acc.replace(regex, "") }
            .replace(Regex("""\s+"""), "")
            .take(24)
        return "$app|$normalized"
    }

    private fun urgencyScore(signal: ProactiveSignal): Int {
        val text = signal.title + signal.content
        return URGENT_WORDS.count { text.contains(it) }
    }

    private fun digestLabel(sourceLabel: String): String {
        val clean = sourceLabel.trim().ifBlank { "其他" }
        return if (clean.length <= 12) clean else clean.take(12)
    }

    private fun priorityRank(priority: ProposalPriority): Int = when (priority) {
        ProposalPriority.URGENT -> 3
        ProposalPriority.ACTIONABLE -> 2
        ProposalPriority.DIGEST_ONLY -> 1
        ProposalPriority.IGNORE -> 0
    }

    private data class GroupResult(
        val key: String,
        val size: Int,
        val desc: ProposalDescription,
    )

    private companion object {
        const val DEFAULT_MAX_FOCUS = 3
        val URGENT_WORDS = listOf("今天", "今晚", "立即", "马上", "截止", "倒计时", "1小时内")
        val TOPIC_PATTERNS = listOf(
            Regex("""\d+"""),
            Regex("""[，。！？、：:；;]"""),
        )
    }
}
