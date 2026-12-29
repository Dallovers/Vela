package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.SignalSource
import java.util.Calendar
import java.util.Locale

/** Which daily rhythm message to compose. */
enum class DigestKind { MORNING, EVENING }

/** Everything the daily digest needs in one snapshot; pure JVM, no Android deps. */
data class DailyDigestContext(
    val todayEvents: List<CalendarSlot> = emptyList(),
    val tomorrowEvents: List<CalendarSlot> = emptyList(),
    val signals: List<ProactiveSignal> = emptyList(),
    val attachments: List<IndexedAttachment> = emptyList(),
    val profile: OwnerMemoryProfile,
    val shortTermMemories: List<ShortTermMemoryItem> = emptyList(),
    val completedTitles: List<String> = emptyList(),
    val pendingTitles: List<String> = emptyList(),
    val nowMillis: Long = System.currentTimeMillis(),
)

/**
 * Morning plan & evening wrap-up in one clean entry point.
 *
 * Deterministic rules decide what deserves to be mentioned; an optional
 * [LlmTextClient] only rewrites the wording. Any timeout, blank output, bad
 * length or stiff official phrasing falls back to the deterministic text.
 * Nothing is fabricated when the owner's day is actually light.
 */
class DailyOwnerDigestEngine(
    private val textClient: LlmTextClient? = null,
    private val timeoutMs: Long = 5_000L,
) {
    /** Single entry point for timed patrols or a demo button. */
    fun buildDigest(kind: DigestKind, context: DailyDigestContext): ProactiveProposal? {
        val text = when (kind) {
            DigestKind.MORNING -> generateMorningPlan(context)
            DigestKind.EVENING -> generateEveningWrapUp(context)
        } ?: return null
        return ProactiveProposal(
            source = SignalSource.MANUAL,
            sourceLabel = "Vela 每日节奏",
            title = if (kind == DigestKind.MORNING) "早安规划" else "晚安收尾",
            summary = text,
            recommendedPrompt = text,
            level = AutonomyLevel.L2_PROPOSE,
            status = ProposalStatus.PENDING,
            createdAt = context.nowMillis,
            situation = if (kind == DigestKind.MORNING) "早安规划" else "晚安收尾",
            assistantPitch = text,
        )
    }

    fun generateMorningPlan(context: DailyDigestContext): String? {
        val tasks = priorityTasks(context)
        if (tasks.isEmpty()) {
            return polish(
                "今天日程比较轻松，暂时没有快截止的事项。",
                context,
            )
        }
        val slots = FreeSlotFinder.find(
            events = context.todayEvents,
            baseMillis = context.nowMillis,
            dayOffsets = 0..0,
            maxSlots = 2,
            includeDayName = false,
        )
        val lines = mutableListOf<String>()
        tasks.forEachIndexed { index, task ->
            val slot = slots.getOrNull(index)
            val detailPart = if (task.detail.isNotBlank()) "：${task.detail}" else ""
            val slotPart = if (slot != null) "，建议安排在 **${slot.label}**" else ""
            val attachmentPart = if (task.attachmentName.isNotBlank()) {
                "，手边有《${task.attachmentName}》"
            } else ""
            val line = if (index == 0) {
                "· **${task.title}**$detailPart$slotPart$attachmentPart"
            } else {
                "· ${task.title}$detailPart$slotPart$attachmentPart"
            }
            lines += shortenLine(line, 96)
        }
        val header = if (tasks.size == 1) {
            "早安，今天 1 件事："
        } else {
            "早安，今天 ${tasks.size} 件事："
        }
        val fallback = listOf(header) + lines.take(2)
        return polish(clamp(fallback, 118), context)
    }

    /** Full-length owner digest for WeChat push; keeps complete dates and closes all brackets. */
    fun generateWeChatDigest(context: DailyDigestContext, maxChars: Int = 260): String? {
        val limit = maxChars.coerceIn(120, 600)
        val tasks = priorityTasks(context)
        if (tasks.isEmpty()) return "今天日程比较轻松，暂时没有快截止的事项。"
        val lines = tasks.mapIndexed { index, task ->
            val detailPart = if (task.detail.isNotBlank()) "：${task.detail}" else ""
            val attachmentPart = if (task.attachmentName.isNotBlank()) "，手边有《${task.attachmentName}》" else ""
            val bold = if (index == 0) "**${task.title}**" else task.title
            shortenAtBoundary("· $bold$detailPart$attachmentPart", (limit * 0.45).toInt().coerceAtLeast(80))
        }
        val header = "早安，今天 ${tasks.size} 件事："
        return clamp(listOf(header) + lines, limit)
    }

    fun generateEveningWrapUp(context: DailyDigestContext): String? {
        val done = context.completedTitles.map { it.trim() }.toSet()
        val pending = buildList {
            addAll(
                context.pendingTitles.map { it.trim() }
                    .filter { it.isNotBlank() && it !in done && !isNoiseTask(it) },
            )
            priorityTasks(context).forEach { task ->
                val alreadyDone = done.any {
                    it == task.title || it.contains(task.title.take(6)) || task.title.contains(it.take(6))
                }
                if (!alreadyDone && none { it.contains(task.title.take(6)) || task.title.contains(it.take(6)) }) {
                    add(task.title)
                }
            }
        }.take(2)
        val firstTomorrow = context.tomorrowEvents.minByOrNull { it.startMillis }

        val fallback = buildString {
            if (pending.isNotEmpty()) {
                append("今晚还剩 **").append(pending.joinToString("、")).append("** 没收尾")
            } else {
                append("今晚的事都收尾好了")
            }
            if (firstTomorrow != null) {
                append("，明天最早一件事是 **")
                    .append(formatClock(firstTomorrow.startMillis))
                    .append("《").append(firstTomorrow.title).append("》**")
            } else if (pending.isEmpty()) {
                append("，早点休息，晚安")
            } else {
                append("，早点休息")
            }
            append("。")
        }
        return polish(clamp(listOf(fallback), 118), context)
    }

    private fun priorityTasks(ctx: DailyDigestContext): List<DigestTask> {
        val vocabulary = ctx.profile.courses +
            ctx.shortTermMemories.mapNotNull { it.topic.takeIf(String::isNotBlank) }
        val fused = CrossSourceSignalFusion.mergeDuplicates(ctx.signals, ctx.nowMillis, vocabulary)
        val memoryLines = ctx.shortTermMemories
            .filter { !it.isExpired(ctx.nowMillis) }
            .map { cleanSourceNoise(it.content) }
            .filter { it.isNotBlank() && !isNoiseTask(it) }
        val out = mutableListOf<DigestTask>()
        for (item in fused) {
            val signal = item.primary
            // Vela's own scheduled-patrol briefs are operational logs, never the owner's to-dos.
            if (signal.source == SignalSource.SCHEDULE) continue
            if (isNoiseTask(signal.title)) continue
            val cleanSignalTitle = cleanSourceNoise(signal.title)
            val text = cleanSignalTitle + " " + cleanSourceNoise(signal.content)
            val deadline = DEADLINE_WORDS.any { text.contains(it, ignoreCase = true) }
            val nearMemory = memoryLines.any { text.contains(it.take(6)) || it.contains(signal.title.take(6)) }
            if (!deadline && !nearMemory) continue
            val score = when {
                listOf("今天", "今晚", "立即", "马上").any { text.contains(it) } -> 3
                listOf("明天", "截止", "前交", "回执", "到期", "发车", "航班").any { text.contains(it) } -> 2
                else -> 1
            }
            val attachment = ctx.attachments.firstOrNull { a ->
                val core = a.name.substringBefore('.')
                    .split('-', '–', '—', '_', ' ', '（', '(', '第')
                    .firstOrNull { part -> part.length >= 2 && part.any { c -> c in '\u4e00'..'\u9fff' } }
                    .orEmpty()
                core.isNotBlank() && text.contains(core)
            }?.name.orEmpty()
            val baseTitle = cleanTitle(cleanSignalTitle)
            val title = baseTitle.let { base ->
                if (item.isMultiSource) shortenAtBoundary("$base（${item.sourceSummary()}）", 26) else base
            }
            out += DigestTask(title, score, attachment, signalDetail(signal, baseTitle))
        }
        memoryLines.forEach { content ->
            if (out.any { it.title.contains(content.take(6)) || content.contains(it.title.take(6)) }) return@forEach
            val score = if (listOf("今天", "今晚", "明天").any { content.contains(it) }) 2 else 1
            out += DigestTask(shortenAtBoundary(content, 28), score, "")
        }
        return out.distinctBy { it.title }.sortedByDescending { it.score }.take(2)
    }

    /** Vela's own rules / patrol logs must never be read back to the owner as personal to-dos. */
    private fun isNoiseTask(text: String): Boolean = NOISE_TASK.containsMatchIn(text)

    /** A short detail from the notification body so a bare group name isn't left dangling. */
    private fun signalDetail(signal: ProactiveSignal, title: String): String {
        val cleanTitleRaw = cleanSourceNoise(signal.title)
        var detail = cleanSourceNoise(signal.content)
        if (detail.isBlank() || detail == cleanTitleRaw) return ""
        val rawTitle = cleanTitleRaw
        if (rawTitle.isNotEmpty() && detail.startsWith(rawTitle)) {
            detail = detail.removePrefix(rawTitle)
        } else if (title.isNotBlank() && detail.startsWith(title)) {
            detail = detail.removePrefix(title)
        }
        detail = detail.trimStart('：', ':', '，', ',', '。', ' ', '-', '—', '·', '\n')
        if (detail.isBlank() || detail.startsWith("http://") || detail.startsWith("https://")) return ""
        val sentences = detail.split('。', '\n', '；', ';', '！', '!')
            .map { it.trim() }
            .filter { it.length >= 2 }
        val pick = sentences.firstOrNull { s ->
            DEADLINE_WORDS.any { s.contains(it, ignoreCase = true) }
        } ?: sentences.firstOrNull() ?: return ""
        return shortenAtBoundary(pick, 26)
    }

    private fun polish(fallback: String, context: DailyDigestContext): String {
        if (textClient == null) return fallback
        val raw = try {
            textClient.complete(
                "下面是一条给手机主人的提醒草稿。请把它改得更自然、更好懂（像朋友发来的消息），并遵守：\n" +
                    "1. 说清楚是什么事、什么时候、要做什么；不要用「顺手提两嘴」「提两嘴」「说两句」这类让人看不懂的口水话，不要用分号把几件事挤成一句；\n" +
                    "2. 保留草稿里的全部具体信息（事项名、时间、文件名和 **加粗** 的重点），每条事项单独一行，不新增事实、不改变原意；\n" +
                    "3. 最多 3 行、总共不超过 120 字；不要出现「性质：/起因：/背景：/结论：」这类词。\n" +
                    "草稿：\n$fallback",
                timeoutMs,
            )
        } catch (t: Throwable) {
            return fallback
        }
        if (raw.isNullOrBlank()) return fallback
        val candidate = clamp(listOf(raw.trim()), 118)
        return if (isFaithfulPolish(fallback, candidate)) candidate else fallback
    }

    /** Rejects model rewrites that lose the draft's facts or turn it into cryptic chatter. */
    private fun isFaithfulPolish(fallback: String, candidate: String): Boolean {
        if (candidate.isBlank()) return false
        if (OFFICIAL_HEADER.containsMatchIn(candidate)) return false
        if (CHATTY_FILLER.containsMatchIn(candidate)) return false
        if (fallback.contains("**") && !candidate.contains("**")) return false
        val bulletCount = fallback.lines().count { it.trimStart().startsWith("·") }
        if (bulletCount >= 2) {
            if (candidate.contains('；') || candidate.contains(';')) return false
            if (candidate.lines().count { it.isNotBlank() } < 2) return false
        }
        val normalize: (String) -> String = { it.replace('：', ':').replace(Regex("\\s+"), "") }
        val candidateFlat = normalize(candidate)
        val clocks = Regex("""\d{1,2}:\d{2}""").findAll(normalize(fallback)).map { it.value }.toSet()
        if (clocks.any { it !in candidateFlat }) return false
        val titles = Regex("""《([^》]+)》""").findAll(fallback).map { normalize(it.groupValues[1]) }.toSet()
        if (titles.any { it !in candidateFlat }) return false
        return true
    }

    private fun clamp(lines: List<String>, maxChars: Int): String =
        ensureBalancedBold(shortenAtBoundary(lines.take(3).joinToString("\n"), maxChars))

    private fun shortenLine(line: String, maxChars: Int): String =
        ensureBalancedBold(shortenAtBoundary(line, maxChars))

    /** Cuts at punctuation / whitespace, never mid-date or mid-number, and closes brackets. */
    private fun shortenAtBoundary(text: String, maxChars: Int): String {
        val safe = text.trim()
        if (safe.length <= maxChars) return closeOpenBrackets(safe)
        val window = safe.take(maxChars)
        val boundary = listOf('\n', '。', '；', '！', '!', '，', ',', ' ')
            .map { window.lastIndexOf(it) }
            .filter { it >= (maxChars * 3) / 5 }
            .maxOrNull()
        val cut = if (boundary != null && boundary > 0) {
            window.take(boundary + 1).trimEnd('，', ',', ' ', '\n', '。', '；')
        } else {
            var end = maxChars
            while (end > 1 && isDateOrNumberChar(window[end - 1]) &&
                (end >= safe.length || isDateOrNumberChar(safe[end]))
            ) {
                end--
            }
            window.take(end).trimEnd()
        }
        return closeOpenBrackets(cut)
    }

    private fun isDateOrNumberChar(ch: Char): Boolean =
        ch.isDigit() || ch in setOf('-', '/', ':', '：', '月', '日', '号', '年', '点', '半')

    /** Removes dangling opening brackets and trailing punctuation; closes unmatched pairs near head. */
    private fun closeOpenBrackets(text: String): String {
        var out = text.trimEnd().trimEnd('，', ',', '、', '：', ':', '-', '—', ' ')
        val pairs = mapOf('(' to ')', '（' to '）', '「' to '」', '【' to '】', '《' to '》')
        val stack = ArrayDeque<Char>()
        for (ch in out) {
            when {
                ch in pairs -> stack.addLast(ch)
                pairs.values.contains(ch) && stack.isNotEmpty() && pairs[stack.last()] == ch -> stack.removeLast()
            }
        }
        if (stack.isNotEmpty()) {
            val firstUnclosed = out.indexOf(stack.first())
            if (firstUnclosed >= 0 && out.length - firstUnclosed <= 24) {
                out = out.take(firstUnclosed).trimEnd('，', ',', '、', '：', ':', '-', '—', ' ')
            } else {
                out += stack.reversed().joinToString("") { pairs[it]?.toString() ?: "" }
            }
        }
        return out.trimEnd()
    }

    private fun ensureBalancedBold(text: String): String {
        var result = text
        if (Regex("""\*\*""").findAll(result).count() % 2 != 0) result += "**"
        return result.trimEnd()
    }

    /** Strips noisy forwarding prefixes so the owner sees the actual event body. */
    private fun cleanSourceNoise(raw: String): String {
        var s = raw.trim().replace(Regex("""\s+"""), " ")
        while (true) {
            val before = s
            s = SOURCE_PREFIX_REGEX.replace(s, "")
            s = stripLeadingDecorations(s)
            if (s == before) break
        }
        return s.trim()
    }

    private fun stripLeadingDecorations(raw: String): String {
        val decorations = listOf("📢", "🔔", "📌", "✨", "💡", "⚠", "️", "·", "-", "—")
        var s = raw
        while (true) {
            val trimmed = s.trimStart()
            val hit = decorations.firstOrNull { trimmed.startsWith(it) } ?: return trimmed
            s = trimmed.removePrefix(hit)
        }
    }

    private fun cleanTitle(raw: String): String = cleanSourceNoise(raw)
        .replace(Regex("""^(?:【[^】]{1,16}】|\[[^\]]{1,16}\])"""), "")
        .removeSuffix("提醒")
        .removeSuffix("通知")
        .let { shortenAtBoundary(it, 26) }
        .ifBlank { "待办事项" }

    private fun formatClock(millis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        return "%02d:%02d".format(Locale.getDefault(), cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }

    private data class DigestTask(
        val title: String,
        val score: Int,
        val attachmentName: String,
        val detail: String = "",
    )

    private companion object {
        val DEADLINE_WORDS = listOf(
            "截止", "提交", "考试", "测验", "比赛", "ddl", "前交", "报名", "作业", "今天", "今晚",
            "取件", "快递", "到期", "续费", "发车", "航班", "车票", "检票", "报到", "回执",
            "导师", "教务", "面试", "会议", "待取",
        )
        val NOISE_TASK = Regex(
            "副屏静默|静默巡检|副屏巡检|白名单|免打扰|勿扰|通知使用权|无障碍|所有文件访问|电池优化|" +
                "每日节奏|早安规划|晚安收尾|提醒偏好|主动规则|后台自主检索|预查|规则设置|" +
                "(记得放|放到).{0,14}后|再提醒我|以后.{0,8}提醒",
        )
        val OFFICIAL_HEADER = Regex("""(性质|起因|背景|结论)：""")
        val CHATTY_FILLER = Regex("""顺手提两嘴|提两嘴|说两嘴|顺手说两句|提一嘴|说一嘴|整两句|唠两句""")
        val SOURCE_PREFIX_REGEX = Regex(
            """^(?:微信里转发来的消息|微信转发来的消息|微信转发消息|转发来的消息|来自微信的消息|微信消息|群消息|消息通知|通知消息)[：:\s]*""",
        )
    }
}
