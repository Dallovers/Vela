package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.SignalSource
import java.util.Calendar
import java.util.Locale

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
 * Rules decide *whether* to raise anything; an optional LlmTextClient only
 * polishes the pitch (failure never suppresses a real conflict). No conflict
 * and no high-confidence hidden todo -> empty list, never fabricates to fill a
 * quota.
 */
class CrossSourcePlanner(
    private val textClient: LlmTextClient? = null,
    private val timeoutMs: Long = 5_000L,
) {
    fun plan(context: CrossSourceContext): List<PlannedNudge> {
        // Vela's own OCR screenshots and stale deadlines never reach reasoning.
        val clean = context.copy(
            signals = context.signals.filter { SignalQualityGuard.isUsable(it, context.nowMillis) },
        )
        val out = mutableListOf<PlannedNudge>()
        out += detectScheduleConflicts(clean)
        out += detectHiddenTodos(clean)
        return out.distinctBy { it.proposal.title }.take(MAX_NUDGES)
    }

    private fun detectScheduleConflicts(ctx: CrossSourceContext): List<PlannedNudge> {
        if (ctx.calendarEvents.isEmpty()) return emptyList()
        val out = mutableListOf<PlannedNudge>()

        for (signal in ctx.signals) {
            val extracted = extractEventWindow(signal, ctx.nowMillis) ?: continue
            val (start, end, label) = extracted
            // An activity that already ended more than 2 hours ago is history, not a conflict.
            if (end < ctx.nowMillis - STALE_EVENT_MS) continue
            val conflict = ctx.calendarEvents.firstOrNull { it.overlaps(start, end) } ?: continue

            val slots = findAlternativeSlots(ctx, conflict, start, end)
            val sameDay = slots.filter { isSameDay(it.startMillis, conflict.startMillis) }
            val nextDay = slots.filterNot { isSameDay(it.startMillis, conflict.startMillis) }
            val slotText = when {
                slots.isEmpty() -> "当天和次日日程都比较满，建议看看之后的空档，"
                sameDay.isNotEmpty() && nextDay.isNotEmpty() ->
                    "${sameDay.joinToString("和") { it.label }}和${nextDay.joinToString("和") { it.label }}目前都空着，"
                sameDay.isNotEmpty() -> "${sameDay.joinToString("和") { it.label }}目前都空着，"
                else -> "当天日程较满，${nextDay.joinToString("和") { it.label }}目前空着，"
            }
            val fallback = "你刚收到「${label}」，时间和日历里的《${conflict.title}》冲突了。${slotText}要不要帮你挪一下？"
            val pitch = polish(
                fallback = fallback,
                ctx = ctx,
                hint = "日程冲突：$label 与《${conflict.title}》时间重叠；可用空档：${slots.joinToString("、") { it.label }}",
            )
            out += PlannedNudge(
                proposal = nudgeProposal(
                    title = "日程冲突：$label × 《${conflict.title}》",
                    pitch = pitch,
                    prompt = "我发现「$label」和你的《${conflict.title}》时间冲突了。$slotText" +
                        "帮我看看哪件更重要，给出协调方案；涉及改动日历前先问我确认。",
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
        val deadlineSignals = ctx.signals.filter { hasDeadline(it, ctx.nowMillis) }
        if (deadlineSignals.isEmpty()) return emptyList()

        val busyTomorrow = ctx.calendarEvents.filter { isTomorrow(it.startMillis, ctx.nowMillis) }
        val out = mutableListOf<PlannedNudge>()

        val knownTopics = ctx.profile.courses + ctx.shortTermMemories.mapNotNull { it.topic.takeIf(String::isNotBlank) }
        for (signal in deadlineSignals.take(2)) {
            val topic = extractTopic(signal, ctx) ?: continue
            val terms = topicTerms(topic)
            val attachment = ctx.attachments.firstOrNull { a ->
                val core = coreTopic(a.name, knownTopics)
                core == topic || terms.any { a.name.contains(it, true) || a.textPreview.contains(it, true) }
            }
            val memory = ctx.shortTermMemories.firstOrNull { item ->
                normalizeTopic(item.topic) == topic ||
                    terms.any { item.content.contains(it, true) || item.topic.contains(it, true) }
            }

            // High-confidence bar: a real deadline plus either local courseware / a
            // remembered item, or an actually busy tomorrow (>= 2 events).
            // "明天只有 1 件事" is never an excuse to manufacture a cross-source todo.
            val strongSupport = attachment != null || memory != null
            val busyEnough = busyTomorrow.size >= 2
            if (!strongSupport && !busyEnough) continue

            val evidence = buildList {
                if (attachment != null) add("本地正好有《${attachment.name}》")
                if (memory != null) add("你之前记下「${memory.content}」")
                if (busyTomorrow.isNotEmpty()) add("明天已经排了 ${busyTomorrow.size} 件事")
            }
            val action = when {
                attachment != null -> "要我先对照这份资料把要点理出来吗？"
                memory != null -> "要我按你之前记下的安排，先帮你列一份准备清单吗？"
                else -> "要不要我帮你先把明天的安排腾出时间？"
            }
            val parts = buildString {
                append("你有一件「${signal.title}」快到时间了")
                if (evidence.isNotEmpty()) append("，").append(evidence.joinToString("，"))
                append("。").append(action)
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
        val prompt = "把下面这句助理提醒改得更自然克制（一句话，别加新事实，别提没匹配到的课件）：\n$hint\n$fallback"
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
        level = AutonomyLevel.L2_PROPOSE,
        status = ProposalStatus.PENDING,
        createdAt = nowMillis,
    )

    private fun hasDeadline(signal: ProactiveSignal, nowMillis: Long): Boolean {
        val text = signal.title + signal.content
        if (SignalQualityGuard.expiredReason(text, nowMillis) != null) return false
        return DEADLINE_HINT.any { text.contains(it, ignoreCase = true) }
    }

    /**
     * Dynamic topic discovery: profile courses, short-term memory topics/contents,
     * local courseware filenames and a broad common course/competition vocabulary.
     * No hardcoded private course list, so any subject (线代 / 模电 / 四六级 / 社会实践)
     * can be linked across sources.
     */
    private fun extractTopic(signal: ProactiveSignal, ctx: CrossSourceContext): String? {
        val text = signal.title + " " + signal.content
        val knownTopics = ctx.profile.courses + ctx.shortTermMemories.mapNotNull { it.topic.takeIf(String::isNotBlank) }
        val candidates = buildList {
            addAll(knownTopics)
            addAll(ctx.shortTermMemories.mapNotNull { coreTopic(it.content, knownTopics) })
            addAll(ctx.attachments.mapNotNull { coreTopic(it.name, knownTopics) })
            addAll(COMMON_TOPICS)
        }
        return candidates
            .map(::normalizeTopic)
            .filter { it.length in 2..12 }
            .distinct()
            .sortedByDescending { it.length }
            .firstOrNull { topic -> topicTerms(topic).any { text.contains(it, ignoreCase = true) } }
    }

    private fun normalizeTopic(raw: String): String {
        val clean = raw.trim().trim('《', '》', '【', '】', ' ', '：', ':')
        return ALIASES.entries.firstOrNull { (_, aliasList) -> clean in aliasList }?.key ?: clean
    }

    private fun topicTerms(topic: String): List<String> =
        (listOf(topic) + (ALIASES[topic] ?: emptyList())).distinct()

    /**
     * Extracts a subject from a filename like "线性代数-第3章讲义.pdf".
     * Known course/topic vocabulary wins over generic splitting, so "操作系统"
     * is never chopped into "系统" by a suffix character like "作".
     */
    private fun coreTopic(raw: String, knownTopics: List<String> = emptyList()): String? {
        val name = raw.substringBefore('.').substringBeforeLast(' ')
        val vocabulary = buildList {
            addAll(knownTopics)
            addAll(COMMON_TOPICS)
            addAll(ALIASES.keys)
            addAll(ALIASES.values.flatten())
        }.map(::normalizeTopic).filter { it.length >= 2 }.distinct().sortedByDescending { it.length }
        vocabulary.firstOrNull { term ->
            name.contains(term, ignoreCase = true) ||
                (ALIASES[term]?.any { name.contains(it, ignoreCase = true) } == true)
        }?.let { return it }

        val cleaned = name.replace(
            Regex("""(?:第\s*[一二三四五六七八九十\d]+\s*[章节讲]|(?:课件|讲义|作业|复习|资料|通知|清单|计划|真题|答案|解析|汇总|笔记))+"""),
            " ",
        )
        return cleaned.split(' ', '-', '–', '—', '_', '（', '(', '【', '[', '、', '：', ':')
            .map { it.trim() }
            .firstOrNull { part -> part.length in 2..8 && part.any { c -> c in '\u4e00'..'\u9fff' } }
    }

    /** Scans the conflict day and the next day (08:00–22:00) for >= 60 min free windows. */
    private fun findAlternativeSlots(
        ctx: CrossSourceContext,
        conflict: CalendarSlot,
        signalStart: Long,
        signalEnd: Long,
    ): List<FreeSlot> {
        val base = Calendar.getInstance().apply { timeInMillis = conflict.startMillis }
        val busy = ctx.calendarEvents.map { it.startMillis to it.endMillis } + (signalStart to signalEnd)
        val out = mutableListOf<FreeSlot>()
        for (offset in 0..1) {
            val day = Calendar.getInstance().apply {
                timeInMillis = base.timeInMillis
                add(Calendar.DAY_OF_YEAR, offset)
            }
            val windowStart = at(day, 8, 0)
            val windowEnd = at(day, 22, 0)
            val intervals = busy.mapNotNull { (s, e) ->
                val cs = s.coerceAtLeast(windowStart)
                val ce = e.coerceAtMost(windowEnd)
                if (ce > cs) cs to ce else null
            }.sortedBy { it.first }
            var cursor = windowStart
            for ((s, e) in intervals) {
                if (s - cursor >= MIN_FREE_SLOT_MS) out += makeSlot(cursor, s)
                cursor = maxOf(cursor, e)
            }
            if (windowEnd - cursor >= MIN_FREE_SLOT_MS) out += makeSlot(cursor, windowEnd)
            if (out.size >= 2) break
        }
        return out.sortedBy { it.startMillis }.take(2)
    }

    private fun makeSlot(start: Long, end: Long): FreeSlot {
        val cal = Calendar.getInstance().apply { timeInMillis = start }
        val dayName = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "周一"
            Calendar.TUESDAY -> "周二"
            Calendar.WEDNESDAY -> "周三"
            Calendar.THURSDAY -> "周四"
            Calendar.FRIDAY -> "周五"
            Calendar.SATURDAY -> "周六"
            else -> "周日"
        }
        val hh = cal.get(Calendar.HOUR_OF_DAY)
        val mm = cal.get(Calendar.MINUTE)
        val clock = "%02d:%02d".format(Locale.getDefault(), hh, mm)
        val endCal = Calendar.getInstance().apply { timeInMillis = end }
        val endHour = endCal.get(Calendar.HOUR_OF_DAY)
        val endMinute = endCal.get(Calendar.MINUTE)
        val label = if (endHour == 22 && endMinute == 0 && end - start >= 2L * 60L * 60L * 1000L) {
            val period = if (hh < 12) "上午" else if (hh < 18) "下午" else "晚上"
            "$dayName$period $clock 后"
        } else {
            "$dayName $clock–%02d:%02d".format(Locale.getDefault(), endHour, endMinute)
        }
        return FreeSlot(start, end, label)
    }

    private fun at(day: Calendar, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        clear()
        set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH), hour, minute, 0)
    }.timeInMillis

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
        // "周四晚上7点" spoken on Thursday 19:30 means next week, not 30 minutes ago.
        if ((dayWord.startsWith("周") || dayWord.startsWith("星期")) &&
            startMillis < nowMillis - 10L * 60L * 1000L
        ) {
            cal.add(Calendar.DAY_OF_YEAR, 7)
            startMillis = cal.timeInMillis
            if (endMillis != 0L) endMillis += 7L * 24L * 60L * 60L * 1000L
        }
        if (isMonthDayWord(dayWord) && startMillis < nowMillis) {
            cal.add(Calendar.YEAR, 1)
            startMillis = cal.timeInMillis
        }
        if (endMillis == 0L) endMillis = startMillis + DEFAULT_EVENT_MS
        if (endMillis <= startMillis) return null
        // An event that already ended is not an upcoming conflict.
        if (endMillis < nowMillis - 10L * 60L * 1000L) return null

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

    private fun isSameDay(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
            ca.get(Calendar.MONTH) == cb.get(Calendar.MONTH) &&
            ca.get(Calendar.DAY_OF_MONTH) == cb.get(Calendar.DAY_OF_MONTH)
    }

    private fun isTomorrow(eventStart: Long, nowMillis: Long): Boolean {
        val tomorrow = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val event = Calendar.getInstance().apply { timeInMillis = eventStart }
        return tomorrow.get(Calendar.YEAR) == event.get(Calendar.YEAR) &&
            tomorrow.get(Calendar.MONTH) == event.get(Calendar.MONTH) &&
            tomorrow.get(Calendar.DAY_OF_MONTH) == event.get(Calendar.DAY_OF_MONTH)
    }

    private data class FreeSlot(val startMillis: Long, val endMillis: Long, val label: String)

    private companion object {
        const val MAX_NUDGES = 2
        const val DEFAULT_EVENT_MS = 60L * 60L * 1000L
        const val MIN_FREE_SLOT_MS = 60L * 60L * 1000L
        const val STALE_EVENT_MS = 2L * 60L * 60L * 1000L
        private const val DAY_TOKEN = """(今天|明天|后天|下(?:周|星期)[一二三四五六日天]|(?:周|星期)[一二三四五六日天]|\d{1,2}月\d{1,2}日)"""
        val RANGE_TIME = Regex("$DAY_TOKEN\\s*(\\d{1,2})[:：](\\d{2})\\s*[-–—~至]\\s*(\\d{1,2})[:：](\\d{2})")
        val NUMERIC_TIME = Regex("$DAY_TOKEN\\s*(\\d{1,2})[:：](\\d{2})")
        val CHINESE_TIME = Regex("$DAY_TOKEN\\s*(凌晨|早上|上午|中午|下午|傍晚|晚上|夜里)?\\s*(\\d{1,2})\\s*[点时](?:(\\d{1,2}\\s*分|半))?")
        val MONTH_DAY = Regex("""(\d{1,2})月(\d{1,2})日""")
        val DEADLINE_HINT = listOf("截止", "提交", "考试", "测验", "比赛", "ddl", "前交", "报名")
        val ALIASES = mapOf(
            "高等数学" to listOf("高数", "微积分"),
            "线性代数" to listOf("线代"),
            "大学物理" to listOf("大物"),
            "模拟电路" to listOf("模电"),
            "数字电路" to listOf("数电"),
            "大学英语" to listOf("四六级", "英语", "大学英语"),
            "计算机网络" to listOf("计网"),
        )
        val COMMON_TOPICS = listOf(
            "高等数学", "线性代数", "概率论", "大学物理", "模拟电路", "数字电路",
            "数据结构", "操作系统", "计算机网络", "机器学习", "深度学习",
            "编译原理", "大学英语", "有机化学", "无机化学", "数学分析",
            "攀登杯", "挑战杯", "互联网+", "社会实践", "辩论赛", "大学英语四六级",
        )
    }
}
