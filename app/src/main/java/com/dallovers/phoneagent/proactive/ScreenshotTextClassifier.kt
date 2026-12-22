package com.dallovers.phoneagent.proactive

import java.time.ZonedDateTime

/** Lightweight clue categories recognised in screenshot OCR text. */
enum class ClueKind(val label: String, val keywords: List<String>) {
    DEADLINE("截止", listOf("截止", "ddl", "deadline", "截至")),
    SIGNUP("报名", listOf("报名", "预约", "抢票")),
    HOMEWORK("作业", listOf("作业", "实验报告", "论文", "习题", "提交")),
    TIMETABLE("课表", listOf("课表", "课程表", "上课", "教室")),
    MEETING("会议", listOf("会议", "开会", "讲座", "分享会", "班会")),
    LINK("链接", listOf("链接", "网址", "扫码", "二维码", "http://", "https://"));

    companion object {
        fun detect(text: String): List<ClueKind> =
            entries.filter { kind -> ProactiveSignalPolicy.matchedKeywords(text, kind.keywords).isNotEmpty() }
    }
}

/** What a single screenshot turned out to contain. */
data class ScreenshotClue(
    val title: String,
    val kinds: List<ClueKind>,
    val deadline: DeadlineCandidate?,
    val link: String?,
    val excerpt: String,
    val dedupKey: String,
) {
    /** Compact text stored as [ProactiveSignal.content] and shown in proposal summaries. */
    fun signalContent(): String = buildString {
        if (kinds.isNotEmpty()) append("线索：").append(kinds.joinToString("、") { it.label }).append('\n')
        deadline?.let { append("截止：").append(it.dateLabel).append('\n') }
        link?.let { append("链接：").append(it).append('\n') }
        append("摘录：").append(excerpt)
    }

    /** Calendar draft ending at the detected deadline, or null when no deadline was found. */
    fun calendarDraft(): CalendarDraft? = deadline?.toCalendarDraft(title, signalContent())
}

/**
 * Pure OCR post-processor: decides whether a screenshot is worth a proactive proposal.
 *
 * It is intentionally deterministic and local (no network, no model) so the same
 * screenshot scanned twice produces the same [ScreenshotClue.dedupKey] and is dropped
 * by [SignalDedupLedger] on the second pass.
 */
object ScreenshotTextClassifier {
    private val URL = Regex("https?://[^\\s，。；、）)】\\]\"'<>]+")
    private const val MAX_INPUT_CHARS = 4000
    private const val MIN_INPUT_CHARS = 4

    /** Marks that, next to the "主动中心" title, identify Vela's own proactive page. */
    private val VELA_UI_MARKERS = listOf(
        "副屏", "shizuku", "vela", "运行记录", "文件与记忆", "全部功能", "通知历史",
        "此刻焦点", "静默动态", "主动简报", "主动规则", "自主行动账本", "规则 (", "规则(",
    )

    /** Page titles that only appear together inside Vela's own screens. */
    private val VELA_PAGE_MARKERS = listOf(
        "主动中心", "主动简报", "此刻焦点", "静默动态", "文件与记忆", "全部功能", "运行记录",
    )

    /**
     * True when OCR text looks like a screenshot of Vela itself (e.g. the owner captured
     * the proactive page or a settings/log screen). Such screenshots are dropped before
     * classification so Vela never reacts to its own UI and loops.
     */
    fun isVelaOwnUi(text: String): Boolean {
        if (text.isBlank()) return false
        val haystack = text.lowercase(java.util.Locale.ROOT)
        if (haystack.contains("主动中心") && VELA_UI_MARKERS.any { haystack.contains(it) }) return true
        return VELA_PAGE_MARKERS.count { haystack.contains(it) } >= 2
    }

    fun classify(text: String, now: ZonedDateTime): ScreenshotClue? {
        val clean = text.trim().take(MAX_INPUT_CHARS)
        if (clean.length < MIN_INPUT_CHARS) return null
        if (isVelaOwnUi(clean)) return null
        val kinds = ClueKind.detect(clean)
        val deadline = DeadlineParser.find(clean, now)
        val link = URL.find(clean)?.value?.trimEnd('.', ',', '。', '）', ')')
        if (kinds.isEmpty() && deadline == null && link == null) return null
        val lines = clean.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        // Posters put the headline on top; fall back to the first line with a clue.
        val titleLine = lines.firstOrNull { line -> line.any { it.isLetter() } && line.length >= 2 }
            ?: lines.firstOrNull { line ->
                DeadlineParser.find(line, now) != null ||
                    kinds.any { kind -> ProactiveSignalPolicy.matchedKeywords(line, kind.keywords).isNotEmpty() }
            } ?: lines.firstOrNull().orEmpty()
        val title = titleLine.take(40).ifBlank { "截图线索" }
        val excerpt = lines.joinToString(" / ").take(180)
        val material = buildString {
            append(kinds.joinToString(",") { it.label })
            append('|').append(deadline?.dateLabel.orEmpty())
            append('|').append(link.orEmpty())
            append('|').append(excerpt)
        }
        val key = ProactiveSignalPolicy.dedupKey(SignalSource.SCREENSHOT, ProactiveSignalPolicy.SCREENSHOT_APP, material)
        return ScreenshotClue(title, kinds, deadline, link, excerpt, key)
    }
}
