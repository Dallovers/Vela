package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.UpcomingEvent
import java.time.Instant
import java.time.ZoneId

/** Builds the chat message carrying the full context seed of a focus card. */
internal fun proactiveChatMessage(proposal: ProactiveProposal, idea: String): String = buildString {
    append(idea.trim().ifBlank { "我想聊聊这件事。" }).append("\n\n")
    append("【背景】").append(proposal.situation.ifBlank { proposal.title }).append('\n')
    val seed = proposal.conversationSeed.ifBlank { proposal.contextSummary }
    if (seed.isNotBlank()) append("【原始线索】").append(seed.take(600)).append('\n')
    if (proposal.sourceLabel.isNotBlank()) append("【来源】").append(proposal.sourceLabel)
}

/** Short relative time used on focus/digest rows ("刚刚" / "12 分钟前" / "3 小时前"). */
internal fun relativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    val diff = (now - timestamp).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "刚刚"
        diff < 60L * 60_000L -> "${diff / 60_000L} 分钟前"
        diff < 24L * 60L * 60_000L -> "${diff / (60L * 60_000L)} 小时前"
        else -> "${diff / (24L * 60L * 60_000L)} 天前"
    }
}

/** Local intent phrases that close the calendar loop inside the proactive chat. */
internal object ProactiveChatIntents {
    private val CALENDAR_WRITE = Regex(
        "记到日历|记进日历|加到日历|加进日历|写入日历|存到日历|加个日历|加个提醒|设个提醒|设提醒|设个日历|提醒我|建个提醒|新建日程",
    )
    private val CALENDAR_WORD = Regex("日程|日历|行程|安排|会议|课表|临近|待办")
    private val CALENDAR_ASK = Regex("什么|哪些|看看|看下|看一下|查|读|接下来|最近|今天|明天|后天|附近|近|有|吗|？|\\?")

    fun wantsCalendarReminder(text: String): Boolean = CALENDAR_WRITE.containsMatchIn(text.trim())

    fun wantsUpcomingCalendar(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || wantsCalendarReminder(clean)) return false
        return CALENDAR_WORD.containsMatchIn(clean) && CALENDAR_ASK.containsMatchIn(clean)
    }
}

/** Deterministic reply for "接下来有什么日程" once calendar permission is granted. */
internal fun formatUpcomingCalendar(
    events: List<UpcomingEvent>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val sorted = events.sortedBy { it.beginAt }.take(6)
    if (sorted.isEmpty()) return "接下来 48 小时没有日程安排，可以安心安排自己的事～"
    return buildString {
        append("接下来 48 小时的日程：")
        sorted.forEach { event ->
            val zoned = Instant.ofEpochMilli(event.beginAt).atZone(zone)
            val clock = "%02d:%02d".format(zoned.hour, zoned.minute)
            append("\n• **${ProactiveStream.dayLabel(event.beginAt, now, zone)} $clock** ${event.title.take(40)}")
            if (event.location.isNotBlank()) append("（${event.location.take(20)}）")
        }
    }
}
