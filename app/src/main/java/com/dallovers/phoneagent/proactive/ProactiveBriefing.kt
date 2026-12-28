package com.dallovers.phoneagent.proactive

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

/** A highlighted span inside a raw notification excerpt (deadline / pickup code / location). */
data class DryGoodsHighlight(
    val label: String,
    val start: Int,
    val end: Int,
)

/**
 * Dry-goods view of one captured notification: the sender or group name, the original wording,
 * highlighted key items and whether the system folded the notification body away.
 */
data class DryGoodsExcerpt(
    val sender: String,
    val rawText: String,
    val highlights: List<DryGoodsHighlight>,
    val folded: Boolean,
)

/**
 * v0.8: turns raw captured notifications into the dry-goods lines shown directly on the
 * proactive card — sender / group name, original wording and highlighted deadline / pickup
 * code / location — and honestly flags system-folded notifications whose body never expanded
 * (e.g. `[2条] 有人@你`、`发来一条消息`).
 */
object NotificationDryGoods {
    private const val MAX_RAW_CHARS = 180

    private val WHITESPACE = Regex("\\s+")
    private val COUNT_PREFIX = Regex("^\\[?\\s*\\d+\\s*条\\s*]?\\s*")
    private val TEASER = Regex(
        "有人@你|\\d+人@你|发来\\s*(?:一|\\d+)\\s*条(?:新)?(?:消息|通知|语音|图片|视频|文件)|" +
            "发了一条(?:消息|语音|图片)|\\d+\\s*条新(?:消息|通知)",
    )
    private val TRUNCATED_HINTS = listOf(
        "点击查看", "点击进入", "查看详情", "点击打开", "点击这里", "展开全文", "查看全文", "请点击", "详见",
    )
    private val DEADLINE_REGEX = Regex(
        "(?:\\d{4}年)?\\d{1,2}月\\d{1,2}[日号](?:\\s*[（(]?[周星期][一二三四五六日天][)）]?)?(?:\\s*\\d{1,2}[:：]\\d{2})?" +
            "|\\d{1,2}[:：]\\d{2}\\s*(?:前|之前|截止|开始|集合|出发)" +
            "|(?:今天|明天|后天|今晚|明晚|本周[一二三四五六日天]|周[一二三四五六日天])\\s*\\d{1,2}[:：]\\d{2}",
    )
    private val PICKUP_REGEX = Regex(
        "(?:取件码|取货码|取餐码|取书码|快递码|提货码)\\s*[:：]?\\s*[A-Za-z0-9][A-Za-z0-9\\-]{1,}",
    )
    private val LOCATION_REGEX = Regex(
        "(?:地点|地址)\\s*[:：]\\s*[\\u4e00-\\u9fffA-Za-z0-9\\-]{2,16}" +
            "|(?:教室|考场|会议室|报告厅|讲堂|地点|地址)\\s*[:：]?\\s*(?:[A-Za-z]?\\d{2,5}|[\\u4e00-\\u9fff]{1,3}[A-Za-z]?\\d{2,5})" +
            "|(?:[\\u4e00-\\u9fff]{2,5}(?:楼|馆|厅|教室)\\s*[A-Za-z]?\\d{2,5})",
    )

    /** True when the system notification only shows a folded teaser and never expanded the body. */
    fun isFolded(text: String): Boolean {
        val trimmed = text.replace(WHITESPACE, " ").trim()
        if (trimmed.isEmpty()) return false
        if (COUNT_PREFIX.containsMatchIn(trimmed)) {
            val rest = trimmed.replaceFirst(COUNT_PREFIX, "").trim(' ', '：', ':', '，', ',')
            if (rest.length <= 12 || TEASER.containsMatchIn(rest)) return true
        }
        if (TEASER.containsMatchIn(trimmed)) return true
        if (TRUNCATED_HINTS.any { trimmed.contains(it) }) return true
        return trimmed.endsWith("...") || trimmed.endsWith("…")
    }

    /** Non-overlapping spans of deadline / pickup code / location inside [text], in reading order. */
    fun highlights(text: String): List<DryGoodsHighlight> {
        if (text.isBlank()) return emptyList()
        val found = mutableListOf<DryGoodsHighlight>()
        DEADLINE_REGEX.findAll(text).forEach { match ->
            if (match.value.isNotBlank()) found += DryGoodsHighlight("截止", match.range.first, match.range.last + 1)
        }
        PICKUP_REGEX.findAll(text).forEach { match ->
            found += DryGoodsHighlight("取件码", match.range.first, match.range.last + 1)
        }
        LOCATION_REGEX.findAll(text).forEach { match ->
            found += DryGoodsHighlight("地点", match.range.first, match.range.last + 1)
        }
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

    fun fromText(raw: String, sender: String = ""): DryGoodsExcerpt? {
        val clean = raw.replace(Regex("[\\t ]+"), " ").replace(Regex("\\n{2,}"), "\n").trim()
        if (clean.isEmpty()) return null
        val display = if (clean.length > MAX_RAW_CHARS) clean.take(MAX_RAW_CHARS).trimEnd() + "…" else clean
        return DryGoodsExcerpt(
            sender = sender.trim(),
            rawText = display,
            highlights = highlights(display),
            folded = isFolded(clean),
        )
    }

    /** Dry-goods excerpt for a notification-derived proposal, or null for other sources. */
    fun fromProposal(proposal: ProactiveProposal?): DryGoodsExcerpt? {
        if (proposal == null || proposal.source != SignalSource.NOTIFICATION) return null
        val raw = proposal.contextSummary.trim().takeIf { it.isNotBlank() } ?: return null
        val app = proposal.sourceLabel.ifBlank { proposal.source.label }.trim()
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val content = if (lines.size > 1 && lines.first() == app) lines.drop(1).joinToString("\n") else lines.joinToString("\n")
        return fromText(content, senderOf(proposal))
    }

    /** Owner-facing sender / group line, e.g.「学习通 · 作业提醒」. */
    fun senderOf(proposal: ProactiveProposal): String {
        val app = proposal.sourceLabel.trim().ifBlank { proposal.source.label }
        val thread = proposal.conversationKey.substringAfter('|', "").trim()
        val friendly = thread.isNotBlank() && thread != app && !thread.contains('|') && thread.length <= 24
        return if (friendly) "$app · $thread" else app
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
        val folded = NotificationDryGoods.isFolded(clean)
        val rawLines = thread.records
            .sortedByDescending { it.postedAt }
            .map { record ->
                record.text.replace(Regex("\\s+"), " ").trim()
                    .ifBlank { record.title.replace(Regex("\\s+"), " ").trim() }
            }
            .filter { it.isNotBlank() }
        val keyLine = pickKeyLine(rawLines, deadline)
        val excerpt = keyLine.ifBlank { clean }.take(60)
        val labels = kinds.joinToString("、") { it.label }
        val highlightLabels = NotificationDryGoods.highlights(clean).map { it.label }.distinct()
        // Dry-goods situation: sender + original wording + explicit deadline, never an empty blurb.
        val situation = buildString {
            append(thread.appLabel).append("「").append(sender).append("」")
            append(if (folded) "的通知被折叠，原通知未展开正文：" else "原文：")
            append(clean.take(150))
            if (deadline != null) append("（截止 ").append(deadline.dateLabel).append("）")
        }.take(240)
        val pitch = when {
            folded -> "原通知没展开正文，要我整理成待办，还是在副屏帮你看一眼？"
            deadline != null -> "${deadline.dateLabel} 前要处理；要我加进日历，还是先列一份要准备、要交的清单？"
            else -> "原文提到${labels.ifBlank { highlightLabels.joinToString("、").ifBlank { "要紧事" } }}，要我整理成要点还是直接代办？"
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
                        prompt = "把「${excerpt.take(30)}」（${deadline.dateLabel} 截止）记进日历提醒。",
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
        // Headline leads with the sender and the actual captured wording instead of「前有事项」套话.
        val title = when {
            folded -> "${sender}：${excerpt.take(24)} · 原通知未展开正文"
            else -> "${sender}：${excerpt.take(38)}"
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

    /** Prefers the newest line that actually carries the deadline; otherwise the newest line. */
    private fun pickKeyLine(lines: List<String>, deadline: DeadlineCandidate?): String {
        if (lines.isEmpty()) return ""
        if (deadline != null) {
            lines.firstOrNull { it.contains(deadline.raw) }?.let { return it }
            lines.firstOrNull { it.contains(deadline.dateLabel) }?.let { return it }
            val monthDay = Regex("\\d{1,2}月\\d{1,2}[日号]").find(deadline.dateLabel)?.value
            if (monthDay != null) lines.firstOrNull { it.contains(monthDay) }?.let { return it }
            val clock = Regex("\\d{1,2}[:：]\\d{2}").find(deadline.dateLabel)?.value
            if (clock != null) lines.firstOrNull { it.contains(clock) }?.let { return it }
        }
        return lines.first()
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
