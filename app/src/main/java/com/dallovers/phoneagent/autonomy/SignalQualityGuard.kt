package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import java.util.Calendar
import java.util.Locale

/**
 * Signal quality gate shared by the proposal engine, the briefing synthesizer
 * and the cross-source planner.
 *
 * Real-device testing showed that Vela can screenshot its own proactive screen
 * and feed the OCR garbage back in as a fresh notification ("主动(田意中",
 * "主动(• 图意中"), then attach a stale date from the old screenshot and build
 * a fake "快到期" card. Anything rejected here never reaches reasoning.
 */
object SignalQualityGuard {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val STALE_TOLERANCE_MS = 2L * 60L * 60L * 1000L
    private const val MAX_RECALL_WINDOW_MS = 21L * DAY_MS

    private val SELF_UI_TOKENS = listOf(
        "主动中心", "留意中", "田意中", "图意中", "回到底部", "副屏通道",
        "副屏已就绪", "内置无线副屏", "先确认再决定", "不用急着动手",
        "vela 副屏", "vela副屏", "偷看副屏", "操作服务", "system:screenshot",
        "主动(", "主动（", "主人记忆", "记忆与边界", "安全与隐私边界",
    )
    private val SELF_UI_REGEX = Regex("""[\u7530\u56fe\u7559\u7532\u7533]意中""")
    private val EXPLICIT_DATE = Regex(
        """(\d{4})[-/年.](\d{1,2})[-/月.](\d{1,2})日?(?:\s*(?:上午|下午|晚上|夜里)?\s*(\d{1,2})[:：](\d{2}))?""",
    )
    private val MONTH_DAY_TIME = Regex(
        """(\d{1,2})月(\d{1,2})日(?:\s*(?:上午|下午|晚上|夜里)?\s*(\d{1,2})[:：](\d{2}))?""",
    )
    private val ISO_DATE = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")

    /** Null means the signal is usable; a non-null string is the drop reason. */
    fun reasonToDrop(signal: ProactiveSignal, nowMillis: Long = System.currentTimeMillis()): String? {
        val title = signal.title.trim()
        val content = signal.content.trim()
        val combined = "$title $content"

        if (combined.contains('\uFFFD') || combined.any { it.code < 0x20 && it != '\n' && it != '\t' }) {
            return "识别内容含乱码字符"
        }
        if (SELF_UI_TOKENS.any { combined.lowercase(Locale.getDefault()).contains(it) } ||
            SELF_UI_REGEX.containsMatchIn(combined)
        ) {
            return "来自 Vela 自身界面或截屏识别噪声"
        }
        if (title.isNotEmpty()) {
            val open = title.count { it == '(' || it == '（' || it == '[' || it == '【' }
            val close = title.count { it == ')' || it == '）' || it == ']' || it == '】' }
            if (open != close) return "标题括号残缺"
            val titleText = title.count { it.isLetterOrDigit() }
            val bodyText = content.count { it.isLetterOrDigit() }
            if (titleText < 2 || (titleText < 3 && bodyText < 6)) return "标题过短或无可识别文字"
        }
        if (combined.isBlank()) return "正文为空"
        if (garbledRatio(combined) > 0.35f) return "正文乱码比例过高"
        val stale = expiredReason(combined, nowMillis)
        if (stale != null) return stale
        return null
    }

    fun isUsable(signal: ProactiveSignal, nowMillis: Long = System.currentTimeMillis()): Boolean =
        reasonToDrop(signal, nowMillis) == null

    /** Detects a deadline/activity time that is already more than 2 hours in the past. */
    fun expiredReason(text: String, nowMillis: Long): String? {
        val explicit = EXPLICIT_DATE.find(text) ?: ISO_DATE.find(text)
        if (explicit != null) {
            val year = explicit.groupValues[1].toIntOrNull() ?: return null
            val month = explicit.groupValues[2].toIntOrNull() ?: return null
            val day = explicit.groupValues[3].toIntOrNull() ?: return null
            val hour = explicit.groupValues.getOrNull(4)?.toIntOrNull() ?: 23
            val minute = explicit.groupValues.getOrNull(5)?.toIntOrNull() ?: 59
            val ts = timestamp(year, month, day, hour, minute) ?: return null
            if (ts < nowMillis - STALE_TOLERANCE_MS) return "识别到的截止或活动时间已过期"
        }
        MONTH_DAY_TIME.find(text)?.let { m ->
            val month = m.groupValues[1].toIntOrNull() ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            val hour = m.groupValues.getOrNull(3)?.toIntOrNull()
            val minute = m.groupValues.getOrNull(4)?.toIntOrNull()
            val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val ts = timestamp(
                nowCal.get(Calendar.YEAR), month, day,
                hour ?: 23, minute ?: 59,
            ) ?: return@let
            val age = nowMillis - ts
            // Only treat a recent month/day as stale; an old "10月24日" in a
            // December test fixture is a next-year reference, not an expired alert.
            if (age >= STALE_TOLERANCE_MS && age <= MAX_RECALL_WINDOW_MS) {
                return "识别到的截止或活动时间已过期"
            }
        }
        return null
    }

    private fun timestamp(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long? {
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return null
        val cal = Calendar.getInstance().apply { clear() }
        cal.set(year, month - 1, day, hour, minute, 0)
        // Reject impossible dates like 2月30日 that Calendar silently rolls over.
        if (cal.get(Calendar.MONTH) != month - 1 || cal.get(Calendar.DAY_OF_MONTH) != day) return null
        return cal.timeInMillis
    }

    private fun garbledRatio(text: String): Float {
        if (text.isEmpty()) return 0f
        val clean = text.filterNot { it.isWhitespace() }
        if (clean.isEmpty()) return 0f
        val bad = clean.count { ch ->
            val cjk = ch in '\u4e00'..'\u9fff'
            val ascii = ch.isLetterOrDigit() || ch in ".,:;!?()[]-_/:@#&+%= "
            val zhPunct = ch in "，。！？、：；（）《》“”‘’—…·【】～"
            !(cjk || ascii || zhPunct)
        }
        return bad.toFloat() / clean.length
    }
}
