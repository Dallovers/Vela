package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.autonomy.NotificationExcerptFormatter
import com.dallovers.phoneagent.autonomy.NotificationExcerptInput
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** One folded group under "安静收好的动态". */
data class DigestGroup(
    val id: String,
    val appLabel: String,
    val packageName: String,
    val label: String,
    val count: Int,
    val latestAt: Long,
    val preview: String,
    val records: List<NotificationRecord> = emptyList(),
    /** "notification" for aggregated history threads, "silent" for folded low-priority proposals. */
    val kind: String = KIND_NOTIFICATION,
) {
    companion object {
        const val KIND_NOTIFICATION = "notification"
        const val KIND_SILENT = "silent"
    }
}

/** A highlighted span inside a formatted notification excerpt (deadline / pickup code / location). */
data class DryGoodsHighlight(
    val label: String,
    val start: Int,
    val end: Int,
)

/**
 * Dry-goods view of one captured notification, built on Member C's v13
 * [NotificationExcerptFormatter]: sender, cleaned headline, original core sentence, structured
 * key facts, honest folded-notice flag, and shield-gated secondary-peek eligibility
 * (WeChat / finance apps are always false).
 */
data class DryGoodsExcerpt(
    val sender: String,
    val headline: String,
    val rawText: String,
    val keyFacts: List<String> = emptyList(),
    val highlights: List<DryGoodsHighlight> = emptyList(),
    val folded: Boolean = false,
    val canOfferSecondaryPeek: Boolean = false,
)

/**
 * v0.8 thin glue over C's v13 [NotificationExcerptFormatter]: turns a captured notification into
 * the dry-goods block shown on the proactive card. No local parsing rules are duplicated here.
 */
object NotificationDryGoods {
    private val formatter = NotificationExcerptFormatter()

    fun format(
        appName: String,
        packageName: String,
        title: String,
        content: String,
        sender: String = "",
    ): DryGoodsExcerpt? {
        if (title.isBlank() && content.isBlank()) return null
        val formatted = formatter.format(
            NotificationExcerptInput(
                appName = appName.trim(),
                packageName = packageName.trim(),
                title = title.trim(),
                content = content.trim(),
                sender = sender.trim(),
            ),
        )
        val shown = formatted.excerpt.trim().takeIf { it.isNotBlank() }
            ?: formatted.headline.trim().takeIf { it.isNotBlank() }
            ?: return null
        return DryGoodsExcerpt(
            sender = sender.trim().ifBlank { appName.trim() },
            headline = formatted.headline.trim(),
            rawText = shown,
            keyFacts = formatted.keyFacts,
            highlights = keyFactSpans(shown, formatted.keyFacts),
            folded = formatted.isCollapsedNotice,
            canOfferSecondaryPeek = formatted.canOfferSecondaryPeek,
        )
    }

    fun fromText(
        raw: String,
        sender: String = "",
        appName: String = "",
        packageName: String = "",
    ): DryGoodsExcerpt? = format(
        appName = appName,
        packageName = packageName,
        title = "",
        content = raw,
        sender = sender,
    )

    /** Dry-goods excerpt for a notification-derived proposal, or null for other sources. */
    fun fromProposal(proposal: ProactiveProposal?): DryGoodsExcerpt? {
        if (proposal == null || proposal.source != SignalSource.NOTIFICATION) return null
        val raw = proposal.contextSummary.trim().takeIf { it.isNotBlank() } ?: return null
        val app = proposal.sourceLabel.ifBlank { proposal.source.label }.trim()
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val content = if (lines.size > 1 && lines.first() == app) lines.drop(1).joinToString("\n") else lines.joinToString("\n")
        val sender = senderOf(proposal)
        val threadName = proposal.conversationKey.substringAfter('|', "").trim()
            .takeIf { it.isNotBlank() && !it.contains('|') && it.length <= 24 }
            .orEmpty()
        val title = threadName.ifBlank { proposal.title.trim().take(40) }
        val base = format(
            appName = app,
            packageName = proposal.sourceApp,
            title = title,
            content = content,
            sender = sender,
        ) ?: return null
        // C's shield verdict is authoritative; additionally never offer a peek for the WeChat
        // assistant channel or non-package pseudo sources (e.g. web / 微信助手).
        val pkg = proposal.sourceApp.trim()
        val packageLike = pkg.length >= 3 && pkg.contains('.') && pkg != "com.tencent.mm" &&
            proposal.directSource != "wxbot"
        return base.copy(canOfferSecondaryPeek = base.canOfferSecondaryPeek && packageLike)
    }

    /** Owner-facing sender / group line, e.g.「学习通 · 作业提醒」. */
    fun senderOf(proposal: ProactiveProposal): String {
        val app = proposal.sourceLabel.trim().ifBlank { proposal.source.label }
        val thread = proposal.conversationKey.substringAfter('|', "").trim()
        val friendly = thread.isNotBlank() && thread != app && !thread.contains('|') && thread.length <= 24
        return if (friendly) "$app · $thread" else app
    }

    /** Locates C's structured key facts inside [text] so the card can emphasise them inline. */
    fun keyFactSpans(text: String, keyFacts: List<String>): List<DryGoodsHighlight> {
        if (text.isBlank() || keyFacts.isEmpty()) return emptyList()
        val found = mutableListOf<DryGoodsHighlight>()
        keyFacts.forEach { fact ->
            val label = fact.substringBefore(' ', "").trim()
            val value = fact.substringAfter(' ', "").trim()
            if (value.length < 2) return@forEach
            var from = 0
            while (true) {
                val idx = text.indexOf(value, from)
                if (idx < 0) break
                found += DryGoodsHighlight(label.ifBlank { "要点" }, idx, idx + value.length)
                from = idx + value.length
            }
        }
        if (found.isEmpty()) return emptyList()
        val sorted = found.sortedWith(
            compareBy<DryGoodsHighlight> { it.start }.thenByDescending { it.end - it.start },
        )
        val spans = mutableListOf<DryGoodsHighlight>()
        var lastEnd = -1
        for (span in sorted) {
            if (span.start < lastEnd) continue
            spans += span
            lastEnd = span.end
        }
        return spans
    }
}

/** Everything the proactive page renders: one calm headline, ≤2 focus cards, folded digest. */
data class AmbientBriefing(
    val generatedAt: Long,
    val reviewedCount: Int,
    val focus: List<ProactiveProposal>,
    val digestGroups: List<DigestGroup>,
    val quietCount: Int,
    val headline: String,
)

/**
 * Local fallback for Member C's AmbientBriefingSynthesizer.
 *
 * B owns perception + UI; when C's v2 synthesizer lands it can replace the focus/digest
 * computation through the same [AmbientBriefing] shape. Until then this deterministic
 * implementation keeps the Muse-style page fully functional offline:
 *
 * - aggregates recent same-thread notifications (default last 10 minutes, up to 8 rows)
 *   and only surfaces a thread when the combined text yields a deadline or a strong clue;
 * - ranks stored pending proposals plus aggregated thread candidates and keeps at most
 *   [maxFocus] (2) focus cards — everything else folds into the quiet digest;
 * - applies [ProactiveFeedbackLedger] demotion so dismissed threads/apps stay quiet.
 */
class LocalBriefingSynthesizer(
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val headlineWindowMs: Long = 3L * 60L * 60L * 1000L,
    private val digestWindowMs: Long = 24L * 60L * 60L * 1000L,
    private val maxFocus: Int = 2,
    private val conversationWindowMs: Long = 10L * 60L * 1000L,
) {
    fun synthesize(
        records: List<NotificationRecord>,
        pendingProposals: List<ProactiveProposal>,
        feedback: ProactiveFeedbackLedger? = null,
        now: Long = System.currentTimeMillis(),
    ): AmbientBriefing {
        val nowZone = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val recent = records.filter { it.postedAt in (now - digestWindowMs)..now }
        val headlineRecords = recent.filter { it.postedAt >= now - headlineWindowMs }
        val threads = groupThreads(recent)
        val allPending = pendingProposals.filter { it.status == ProposalStatus.PENDING }
        // History-derived briefs are recomputed from records; stored copies only preserve
        // owner decisions and the narrator's polished wording.
        val pending = allPending.filterNot { it.id.startsWith(PROACTIVE_BRIEF_PREFIX) }
        val storedBriefs = allPending.filter { it.id.startsWith(PROACTIVE_BRIEF_PREFIX) }

        val scored = mutableListOf<Scored>()
        val coveredThreads = HashSet<String>()

        pending.forEach { proposal ->
            if (proposal.level == AutonomyLevel.L1_SILENT) return@forEach
            if (feedback?.isDemoted(proposal.sourceApp, proposal.conversationKey, now) == true) return@forEach
            scored += Scored(proposal, scoreProposal(proposal, nowZone, now))
            if (proposal.conversationKey.isNotBlank()) coveredThreads += proposal.conversationKey
        }
        threadProposals(records, pending, feedback, now).forEach { candidate ->
            val stored = storedBriefs.firstOrNull { it.conversationKey == candidate.conversationKey }
            val chosen = if (stored != null && stored.id == candidate.id) stored else candidate
            scored += Scored(chosen, scoreProposal(chosen, nowZone, now))
        }

        scored.sortWith(
            compareByDescending<Scored> { it.score }
                .thenByDescending { it.proposal.createdAt }
                .thenBy { it.proposal.id },
        )
        val focus = scored.take(maxFocus).map { it.proposal }
        val focusIds = focus.map { it.id }.toSet()
        focus.forEach { proposal ->
            if (proposal.conversationKey.isNotBlank()) coveredThreads += proposal.conversationKey
        }

        val mutedThreadKeys = threads
            .filter { feedback?.isDemoted(it.packageName, it.threadKey, now) == true }
            .map { it.threadKey }
            .toSet()
        val quietGroups = threads
            .filter { it.threadKey !in coveredThreads && it.threadKey !in mutedThreadKeys }
            .map { thread ->
                DigestGroup(
                    id = thread.threadKey,
                    appLabel = thread.appLabel,
                    packageName = thread.packageName,
                    label = thread.threadLabel,
                    count = thread.count,
                    latestAt = thread.latestAt,
                    preview = thread.latest?.preview.orEmpty(),
                    records = thread.records.take(6),
                )
            }
        val foldedProposals = allPending
            .filter { it.id !in focusIds && feedback?.isDemoted(it.sourceApp, it.conversationKey, now) != true }
            .map { proposal ->
                DigestGroup(
                    id = "proposal-${proposal.id}",
                    appLabel = proposal.sourceLabel.ifBlank { proposal.source.label },
                    packageName = proposal.sourceApp,
                    label = proposal.title,
                    count = 1,
                    latestAt = proposal.createdAt,
                    preview = proposal.situation.ifBlank { proposal.summary }.replace('\n', ' ').take(120),
                    kind = DigestGroup.KIND_SILENT,
                )
            }
        val digestGroups = (quietGroups + foldedProposals).sortedByDescending { it.latestAt }
        val quietCount = headlineRecords.count { it.threadKey !in coveredThreads && it.threadKey !in mutedThreadKeys }
        return AmbientBriefing(
            generatedAt = now,
            reviewedCount = headlineRecords.size,
            focus = focus,
            digestGroups = digestGroups,
            quietCount = quietCount,
            headline = headline(headlineRecords.size, focus.size),
        )
    }

    /**
     * Aggregated thread candidates only — used by [ProactiveRuntime] to persist aggregated
     * proposals into [ProactiveStore] so the narrator and feedback can act on them.
     */
    fun threadProposals(
        records: List<NotificationRecord>,
        pendingProposals: List<ProactiveProposal>,
        feedback: ProactiveFeedbackLedger? = null,
        now: Long = System.currentTimeMillis(),
    ): List<ProactiveProposal> {
        val nowZone = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val recent = records.filter { it.postedAt in (now - headlineWindowMs)..now }
        val pendingThreads = pendingProposals
            .filter {
                it.status == ProposalStatus.PENDING &&
                    it.conversationKey.isNotBlank() &&
                    !it.id.startsWith(PROACTIVE_BRIEF_PREFIX)
            }
            .map { it.conversationKey }
            .toSet()
        return buildList {
            groupThreads(recent).forEach { thread ->
                if (thread.threadKey in pendingThreads) return@forEach
                if (feedback?.isDemoted(thread.packageName, thread.threadKey, now) == true) return@forEach
                val window = thread.records.filter { it.postedAt >= thread.latestAt - conversationWindowMs }
                val aggregate = window.joinToString("\n") { record ->
                    record.text.replace('\n', ' ').trim().ifBlank { record.title }
                }.trim()
                if (aggregate.isBlank()) return@forEach
                val deadline = DeadlineParser.find(aggregate, nowZone)
                val strongKinds = ClueKind.detect(aggregate).filter { it in STRONG_KINDS }
                if (deadline == null && strongKinds.isEmpty()) return@forEach
                add(buildThreadProposal(thread, aggregate, deadline, strongKinds))
            }
        }
    }

    private fun buildThreadProposal(
        thread: NotificationThread,
        aggregate: String,
        deadline: DeadlineCandidate?,
        kinds: List<ClueKind>,
    ): ProactiveProposal {
        val clean = aggregate.replace(Regex("\\s+"), " ").trim()
        val sender = thread.threadLabel.trim().ifBlank { thread.latest?.title?.trim().orEmpty() }.ifBlank { thread.appLabel }
        // v0.8/v13: C's NotificationExcerptFormatter produces the headline / core excerpt / key
        // facts / collapsed flag / shield-gated peek eligibility — no local boilerplate rules.
        val dry = NotificationDryGoods.format(
            appName = thread.appLabel,
            packageName = thread.packageName,
            title = thread.latest?.title?.trim().orEmpty(),
            content = clean,
            sender = sender,
        )
        val folded = dry?.folded == true
        val excerptText = dry?.rawText?.takeIf { it.isNotBlank() } ?: clean.take(60)
        val canPeek = dry?.canOfferSecondaryPeek == true
        val labels = kinds.joinToString("、") { it.label }
        val situation = buildString {
            append(thread.appLabel).append("「").append(sender).append("」")
            append(if (folded) "的通知被折叠，原通知未展开正文：" else "原文：")
            append(excerptText.take(120))
            if (deadline != null) append("（截止 ").append(deadline.dateLabel).append("）")
        }.take(240)
        val pitch = when {
            folded && canPeek -> "原通知没展开正文，要我整理成待办，还是在副屏帮你看一眼？"
            folded -> "原通知没展开正文，要我整理成待办吗？"
            deadline != null -> "${deadline.dateLabel} 前要处理；要我加进日历，还是先列一份要准备、要交的清单？"
            else -> "原文提到${labels.ifBlank { dry?.keyFacts?.joinToString("、").orEmpty().ifBlank { "要紧事" } }}，要我整理成要点还是直接代办？"
        }
        val actions = buildList {
            add(
                ProposalActionOption(
                    label = "帮我理一理",
                    prompt = "帮我把${thread.appLabel}「${sender}」里的原文整理成要点和待办：${clean.take(300)}",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            )
            if (deadline != null) {
                add(
                    ProposalActionOption(
                        label = "加个提醒",
                        prompt = "把「${excerptText.take(30)}」（${deadline.dateLabel} 截止）记进日历提醒。",
                        kind = ProposalActionOption.KIND_CALENDAR,
                    ),
                )
            }
            add(
                ProposalActionOption(
                    label = "拟个回复",
                    prompt = "帮我针对${thread.appLabel}「${sender}」的这条消息拟一条礼貌简洁的回复草稿，先给我看，不要直接发送。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            )
        }.take(3)
        val head = dry?.headline?.trim()?.takeIf { it.isNotBlank() } ?: sender
        // Headline leads with C's cleaned sender+title and the real excerpt (never「前有事项」套话).
        val title = when {
            folded -> "${head}：原通知未展开正文"
            else -> "${head}：${excerptText.take(28)}"
        }.take(60)
        val id = PROACTIVE_BRIEF_PREFIX + sha1("${thread.threadKey}|${ProactiveSignalPolicy.normalize(clean)}").take(16)
        return ProactiveProposal(
            id = id,
            source = SignalSource.NOTIFICATION,
            sourceLabel = thread.appLabel,
            title = title,
            summary = situation.take(220),
            recommendedPrompt = "帮我结合这些${thread.appLabel}消息整理要点并给出下一步建议：${clean.take(600)}",
            relatedAttachmentHint = if (deadline != null) "可一键写入系统日历" else "",
            level = AutonomyLevel.L2_PROPOSE,
            createdAt = thread.latestAt,
            situation = situation,
            assistantPitch = pitch,
            suggestedActions = actions,
            conversationSeed = "我看到${thread.appLabel}「${sender}」里提到：${clean.take(200)}",
            contextSummary = clean.take(2000),
            sourceApp = thread.packageName,
            conversationKey = thread.threadKey,
        )
    }

    private fun scoreProposal(proposal: ProactiveProposal, nowZone: ZonedDateTime, now: Long): Int {
        var score = when (proposal.level) {
            AutonomyLevel.L3_AUTO_WHITELIST -> 6
            AutonomyLevel.L2_PROPOSE -> 5
            AutonomyLevel.L1_SILENT -> 0
        }
        val text = listOf(proposal.title, proposal.situation, proposal.summary, proposal.contextSummary, proposal.recommendedPrompt)
            .joinToString("\n")
        if (DeadlineParser.find(text, nowZone) != null) score += 4
        val age = (now - proposal.createdAt).coerceAtLeast(0L)
        score += when {
            age <= ONE_HOUR_MS -> 3
            age <= headlineWindowMs -> 2
            age <= digestWindowMs -> 1
            else -> 0
        }
        score += when (proposal.source) {
            SignalSource.CALENDAR -> 3
            SignalSource.NOTIFICATION -> 1
            SignalSource.SCREENSHOT -> 1
            else -> 0
        }
        return score
    }

    private fun groupThreads(records: List<NotificationRecord>): List<NotificationThread> =
        records.groupBy { it.threadKey }
            .map { (key, rows) ->
                val newest = rows.maxByOrNull { it.postedAt }!!
                NotificationThread(
                    threadKey = key,
                    packageName = newest.packageName,
                    appLabel = newest.appLabel,
                    threadLabel = newest.threadLabel,
                    records = rows.sortedByDescending { it.postedAt },
                )
            }
            .sortedByDescending { it.latestAt }

    private fun headline(reviewed: Int, focusCount: Int): String {
        val window = windowLabel()
        return when {
            reviewed == 0 && focusCount == 0 -> "最近很安静，没有需要你操心的事。"
            reviewed == 0 -> "有 $focusCount 件事值得你现在看一眼。"
            focusCount == 0 -> "过去 ${window}帮你留意了 $reviewed 条动态，没有需要打扰你的事，都已静默收好。"
            else -> "过去 ${window}帮你留意了 $reviewed 条动态，有 $focusCount 件事值得你现在看一眼，其余已静默收好。"
        }
    }

    private fun windowLabel(): String = when {
        headlineWindowMs >= 60L * 60L * 1000L && headlineWindowMs % (60L * 60L * 1000L) == 0L ->
            "${headlineWindowMs / (60L * 60L * 1000L)} 小时"
        else -> "${(headlineWindowMs / 60_000L).coerceAtLeast(1L)} 分钟"
    }

    private fun sha1(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private data class Scored(val proposal: ProactiveProposal, val score: Int)

    companion object {
        private val STRONG_KINDS = setOf(ClueKind.DEADLINE, ClueKind.SIGNUP, ClueKind.HOMEWORK, ClueKind.MEETING)
        private const val ONE_HOUR_MS = 60L * 60L * 1000L
    }
}
