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

    /** Minimal deterministic event-time extraction: "明天 15:00-16:00" or "12月24日 19:00". */
    private fun extractEventWindow(signal: ProactiveSignal, nowMillis: Long): Triple<Long, Long, String>? {
        val text = signal.title + " " + signal.content
        val range = Regex("""(今天|明天|后天|\d{1,2}月\d{1,2}日)\s*(\d{1,2})[:：](\d{2})\s*[-–—~至]\s*(\d{1,2})[:：](\d{2})""")
            .find(text) ?: return null
        val dayWord = range.groupValues[1]
        val startH = range.groupValues[2].toIntOrNull() ?: return null
        val startM = range.groupValues[3].toIntOrNull() ?: return null
        val endH = range.groupValues[4].toIntOrNull() ?: return null
        val endM = range.groupValues[5].toIntOrNull() ?: return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        when {
            dayWord == "明天" -> cal.add(Calendar.DAY_OF_YEAR, 1)
            dayWord == "后天" -> cal.add(Calendar.DAY_OF_YEAR, 2)
            Regex("""\d{1,2}月\d{1,2}日""").matches(dayWord) -> {
                val md = Regex("""(\d{1,2})月(\d{1,2})日""").find(dayWord) ?: return null
                cal.set(Calendar.MONTH, md.groupValues[1].toInt() - 1)
                cal.set(Calendar.DAY_OF_MONTH, md.groupValues[2].toInt())
            }
        }
        cal.set(Calendar.HOUR_OF_DAY, startH)
        cal.set(Calendar.MINUTE, startM)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val start = cal.timeInMillis
        val end = cal.apply {
            set(Calendar.HOUR_OF_DAY, endH)
            set(Calendar.MINUTE, endM)
        }.timeInMillis
        val label = signal.title.ifBlank { signal.content.take(20) }
        return Triple(start, end, label)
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
        val DEADLINE_HINT = listOf("截止", "提交", "考试", "测验", "比赛", "ddl", "前交", "报名")
    }
}
