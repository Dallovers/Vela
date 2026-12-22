package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.SignalSource
import java.util.Calendar

/** A calendar event used for conflict detection. */
data class CalendarSlot(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val location: String = "",
) {
    fun overlaps(otherStart: Long, otherEnd: Long): Boolean =
        otherStart < endMillis && otherEnd > startMillis
}

/** All sources the planner reasons over in one snapshot. */
data class CrossSourceContext(
    val signals: List<ProactiveSignal> = emptyList(),
    val calendarEvents: List<CalendarSlot> = emptyList(),
    val attachments: List<IndexedAttachment> = emptyList(),
    val profile: OwnerMemoryProfile,
    val shortTermMemories: List<ShortTermMemoryItem> = emptyList(),
    val nowMillis: Long = System.currentTimeMillis(),
)

/** A planner result: a proposal plus why it was raised, for B's chat-style hub. */
data class PlannedNudge(
    val proposal: ProactiveProposal,
    val kind: Kind,
    val explanation: String,
) {
    enum class Kind { SCHEDULE_CONFLICT, HIDDEN_TODO }
}

/**
 * Cross-source reasoning: connects notifications, calendar, uploaded courseware
 * and short-term memory into a few genuinely useful proactive nudges.
 *
 * Deterministic rules decide *whether* to raise anything; an optional LlmTextClient
 * only polishes the pitch (failure never suppresses a real conflict). No conflict
 * and no hidden todo -> empty list, never fabricates to fill a quota.
 */
class CrossSourcePlanner(
    private val textClient: LlmTextClient? = null,
    private val timeoutMs: Long = 5_000L,
) {
    fun plan(context: CrossSourceContext): List<PlannedNudge> {
        val out = mutableListOf<PlannedNudge>()

        // Scenario A: schedule conflicts from a notification/screenshot time vs calendar.
        out += detectScheduleConflicts(context)

        // Scenario B: hidden todos — deadline + busy tomorrow + local courseware + short-term memory.
        out += detectHiddenTodos(context)

        return out.distinctBy { it.proposal.title }.take(MAX_NUDGES)
    }

    private fun detectScheduleConflicts(ctx: CrossSourceContext): List<PlannedNudge> {
        if (ctx.calendarEvents.isEmpty()) return emptyList()
        val out = mutableListOf<PlannedNudge>()

        for (signal in ctx.signals) {
            val extracted = extractEventWindow(signal, ctx.nowMillis) ?: continue
            val (start, end, label) = extracted
            val conflict = ctx.calendarEvents.firstOrNull { it.overlaps(start, end) } ?: continue

            val pitch = polish(
                fallback = "你刚收到「${label}」，时间和日历里的《${conflict.title}》冲突了。要不要我帮你错开、或者先把其中一件移到别的时间？",
                ctx = ctx,
                hint = "日程冲突：$label 与《${conflict.title}》时间重叠",
            )
            out += PlannedNudge(
                proposal = nudgeProposal(
                    title = "日程冲突：$label × 《${conflict.title}》",
                    pitch = pitch,
                    prompt = "我发现「$label」和你的《${conflict.title}》时间冲突了。帮我看看哪件更重要，给出协调方案；涉及改动日历前先问我确认。",
                    source = signal.source,
                    sourceLabel = signal.sourceApp,
                    nowMillis = ctx.nowMillis,
                    urgent = true,
                ),
                kind = PlannedNudge.Kind.SCHEDULE_CONFLICT,
                explanation = "通知中的事件时间与日历《${conflict.title}》重叠",
            )
        }
        return out
    }

    private fun detectHiddenTodos(ctx: CrossSourceContext): List<PlannedNudge> {
        val deadlineSignals = ctx.signals.filter { hasDeadline(it) }
        if (deadlineSignals.isEmpty()) return emptyList()

        val busyTomorrow = ctx.calendarEvents.filter { isTomorrow(it.startMillis, ctx.nowMillis) }
        val out = mutableListOf<PlannedNudge>()

        for (signal in deadlineSignals.take(2)) {
            val topic = extractTopic(signal) ?: continue
            val attachment = ctx.attachments.firstOrNull { a ->
                a.name.contains(topic, ignoreCase = true) || a.textPreview.contains(topic, ignoreCase = true)
            }
            val memory = ctx.shortTermMemories.firstOrNull { it.topic.contains(topic) || it.content.contains(topic) }

            // Need at least one supporting cross-source signal, otherwise it's just a plain deadline.
            if (attachment == null && memory == null && busyTomorrow.isEmpty()) continue

            val parts = buildString {
                append("你有一件「${signal.title}」快到时间了")
                if (busyTomorrow.isNotEmpty()) append("，但明天已经排了 ${busyTomorrow.size} 件事")
                if (attachment != null) append("，本地正好有《${attachment.name}》")
                if (memory != null) append("，你之前提过「${memory.content}」")
                append("。建议今晚先抽 30 分钟过一遍重点，要不要我帮你把讲义要点写进笔记？")
            }
            val pitch = polish(fallback = parts, ctx = ctx, hint = "跨源待办：${signal.title}")
            out += PlannedNudge(
                proposal = nudgeProposal(
                    title = "提前处理：${signal.title}",
                    pitch = pitch,
                    prompt = parts + " 涉及写入文件或日历前先问我确认。",
                    source = signal.source,
                    sourceLabel = signal.sourceApp,
                    nowMillis = ctx.nowMillis,
                    urgent = false,
                ),
                kind = PlannedNudge.Kind.HIDDEN_TODO,
                explanation = "串联了截止时间、明日日程、本地课件与短期记忆",
            )
        }
        return out
    }

    /** Only polishes wording; never decides whether to raise a nudge. */
    private fun polish(fallback: String, ctx: CrossSourceContext, hint: String): String {
        if (textClient == null) return fallback
        val prompt = "把下面这句助理提醒改得更自然克制（一句话，别加新事实）：\n$hint\n$fallback"
        val raw = try {
            textClient.complete(prompt, timeoutMs)
        } catch (t: Throwable) {
            return fallback
        }
        return if (raw.isNullOrBlank()) fallback else raw.trim().take(300)
    }

    private fun nudgeProposal(
        title: String,
        pitch: String,
        prompt: String,
        source: SignalSource,
        sourceLabel: String,
        nowMillis: Long,
        urgent: Boolean,
    ): ProactiveProposal = ProactiveProposal(
        source = source,
        sourceLabel = sourceLabel.ifBlank { source.label },
        title = title,
        summary = pitch.take(400),
        recommendedPrompt = prompt,
        relatedAttachmentHint = "",
        level = if (urgent) com.dallovers.phoneagent.proactive.AutonomyLevel.L2_PROPOSE
                else com.dallovers.phoneagent.proactive.AutonomyLevel.L2_PROPOSE,
        status = ProposalStatus.PENDING,
        createdAt = nowMillis,
    )

    private fun hasDeadline(signal: ProactiveSignal): Boolean =
        DEADLINE_HINT.any { (signal.title + signal.content).contains(it) }

    private fun extractTopic(signal: ProactiveSignal): String? {
        val text = signal.title + signal.content
        return listOf("高等数学", "高数", "数据结构", "操作系统", "机器学习", "攀登杯", "英语")
            .firstOrNull { text.contains(it) }
            ?.let { if (it == "高数") "高等数学" else it }
    }

    /**
     * Deterministic event-time extraction from real notification wording.
     * Supports ranges ("明天 15:00-16:00") and single points
     * ("明天下午3点", "周四晚上7点", "12月24日 19:30"). A single point is
     * treated as a 60-minute event window so calendar overlap checks still work.
     */
    private fun extractEventWindow(signal: ProactiveSignal, nowMillis: Long): Triple<Long, Long, String>? {
        val text = signal.title + " " + signal.content
        val range = RANGE_TIME.find(text)
        val single = if (range == null) NUMERIC_TIME.find(text) else null
        val chinese = if (range == null && single == null) CHINESE_TIME.find(text) else null

        val dayWord: String
        val startHour: Int
        val startMinute: Int
        var endMillis: Long = 0L

        when {
            range != null -> {
                dayWord = range.groupValues[1]
                startHour = range.groupValues[2].toIntOrNull() ?: return null
                startMinute = range.groupValues[3].toIntOrNull() ?: return null
                val endHour = range.groupValues[4].toIntOrNull() ?: return null
                val endMinute = range.groupValues[5].toIntOrNull() ?: return null
                val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
                if (!applyDayWord(cal, dayWord, nowMillis)) return null
                cal.set(Calendar.HOUR_OF_DAY, endHour)
                cal.set(Calendar.MINUTE, endMinute)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                endMillis = cal.timeInMillis
            }
            single != null -> {
                dayWord = single.groupValues[1]
                startHour = single.groupValues[2].toIntOrNull() ?: return null
                startMinute = single.groupValues[3].toIntOrNull() ?: return null
            }
            chinese != null -> {
                dayWord = chinese.groupValues[1]
                val period = chinese.groupValues[2]
                val rawHour = chinese.groupValues[3].toIntOrNull() ?: return null
                startHour = normalizeChineseHour(period, rawHour)
                startMinute = parseChineseMinute(chinese.groupValues[4])
            }
            else -> return null
        }

        if (startHour !in 0..23 || startMinute !in 0..59) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        if (!applyDayWord(cal, dayWord, nowMillis)) return null
        cal.set(Calendar.HOUR_OF_DAY, startHour)
        cal.set(Calendar.MINUTE, startMinute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        var startMillis = cal.timeInMillis
        if (isMonthDayWord(dayWord) && startMillis < nowMillis) {
            cal.add(Calendar.YEAR, 1)
            startMillis = cal.timeInMillis
        }
        if (endMillis == 0L) endMillis = startMillis + DEFAULT_EVENT_MS
        if (endMillis <= startMillis) return null

        val label = signal.title.ifBlank { signal.content.take(20) }
        return Triple(startMillis, endMillis, label)
    }

    private fun applyDayWord(cal: Calendar, dayWord: String, nowMillis: Long): Boolean {
        when {
            dayWord == "今天" -> Unit
            dayWord == "明天" -> cal.add(Calendar.DAY_OF_YEAR, 1)
            dayWord == "后天" -> cal.add(Calendar.DAY_OF_YEAR, 2)
            dayWord.startsWith("下") -> {
                val target = weekdayTarget(dayWord.takeLast(1)) ?: return false
                val current = cal.get(Calendar.DAY_OF_WEEK)
                val diff = ((target - current + 7) % 7).let { if (it == 0) 7 else it }
                cal.add(Calendar.DAY_OF_YEAR, diff)
            }
            dayWord.startsWith("周") || dayWord.startsWith("星期") -> {
                val target = weekdayTarget(dayWord.takeLast(1)) ?: return false
                val current = cal.get(Calendar.DAY_OF_WEEK)
                cal.add(Calendar.DAY_OF_YEAR, (target - current + 7) % 7)
            }
            isMonthDayWord(dayWord) -> {
                val md = MONTH_DAY.find(dayWord) ?: return false
                val month = md.groupValues[1].toIntOrNull() ?: return false
                val day = md.groupValues[2].toIntOrNull() ?: return false
                if (month !in 1..12 || day !in 1..31) return false
                cal.set(Calendar.MONTH, month - 1)
                cal.set(Calendar.DAY_OF_MONTH, day)
            }
            else -> return false
        }
        if (cal.timeInMillis < nowMillis && dayWord in setOf("今天", "明天", "后天")) return false
        return true
    }

    private fun weekdayTarget(token: String): Int? = when (token) {
        "一" -> Calendar.MONDAY
        "二" -> Calendar.TUESDAY
        "三" -> Calendar.WEDNESDAY
        "四" -> Calendar.THURSDAY
        "五" -> Calendar.FRIDAY
        "六" -> Calendar.SATURDAY
        "日", "天" -> Calendar.SUNDAY
        else -> null
    }

    private fun isMonthDayWord(dayWord: String): Boolean = MONTH_DAY.matches(dayWord)

    private fun normalizeChineseHour(period: String, rawHour: Int): Int = when (period) {
        "下午", "傍晚", "晚上", "夜里" -> if (rawHour < 12) rawHour + 12 else rawHour
        "中午" -> if (rawHour < 11) 12 else rawHour
        "上午", "早上", "凌晨" -> if (rawHour == 12) 0 else rawHour
        else -> rawHour
    }

    private fun parseChineseMinute(raw: String): Int = when {
        raw.startsWith("半") -> 30
        raw.isBlank() -> 0
        else -> raw.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 59) ?: 0
    }

    private fun isTomorrow(eventStart: Long, nowMillis: Long): Boolean {
        val today = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val event = Calendar.getInstance().apply { timeInMillis = eventStart }
        return today.get(Calendar.YEAR) == event.get(Calendar.YEAR) &&
            today.get(Calendar.MONTH) == event.get(Calendar.MONTH) &&
            today.get(Calendar.DAY_OF_MONTH) + 1 == event.get(Calendar.DAY_OF_MONTH)
    }

    private companion object {
        const val MAX_NUDGES = 2
        const val DEFAULT_EVENT_MS = 60L * 60L * 1000L
        private const val DAY_TOKEN = """(今天|明天|后天|下(?:周|星期)[一二三四五六日天]|(?:周|星期)[一二三四五六日天]|\d{1,2}月\d{1,2}日)"""
        val RANGE_TIME = Regex("$DAY_TOKEN\\s*(\\d{1,2})[:：](\\d{2})\\s*[-–—~至]\\s*(\\d{1,2})[:：](\\d{2})")
        val NUMERIC_TIME = Regex("$DAY_TOKEN\\s*(\\d{1,2})[:：](\\d{2})")
        val CHINESE_TIME = Regex("$DAY_TOKEN\\s*(凌晨|早上|上午|中午|下午|傍晚|晚上|夜里)?\\s*(\\d{1,2})\\s*[点时](?:(\\d{1,2}\\s*分|半))?")
        val MONTH_DAY = Regex("""(\d{1,2})月(\d{1,2})日""")
        val DEADLINE_HINT = listOf("截止", "提交", "考试", "测验", "比赛", "ddl", "前交", "报名")
    }
}
