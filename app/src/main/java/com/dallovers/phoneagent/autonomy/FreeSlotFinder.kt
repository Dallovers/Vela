package com.dallovers.phoneagent.autonomy

import java.util.Calendar
import java.util.Locale

/** One contiguous free window found between calendar commitments. */
data class FreeSlot(
    val startMillis: Long,
    val endMillis: Long,
    val label: String,
)

/**
 * Shared deterministic free-window scanner used by both cross-source conflict
 * suggestions and the morning/evening digest engine. Pure JVM, no Android deps.
 */
object FreeSlotFinder {
    const val DEFAULT_START_HOUR = 8
    const val DEFAULT_END_HOUR = 22
    const val DEFAULT_MIN_MS = 60L * 60L * 1000L

    fun find(
        events: List<CalendarSlot>,
        baseMillis: Long,
        dayOffsets: IntRange = 0..1,
        windowStartHour: Int = DEFAULT_START_HOUR,
        windowEndHour: Int = DEFAULT_END_HOUR,
        minDurationMs: Long = DEFAULT_MIN_MS,
        extraBusy: List<Pair<Long, Long>> = emptyList(),
        maxSlots: Int = 2,
        includeDayName: Boolean = true,
    ): List<FreeSlot> {
        val base = Calendar.getInstance().apply { timeInMillis = baseMillis }
        val busy = events.map { it.startMillis to it.endMillis } + extraBusy
        val out = mutableListOf<FreeSlot>()
        for (offset in dayOffsets) {
            val day = Calendar.getInstance().apply {
                timeInMillis = base.timeInMillis
                add(Calendar.DAY_OF_YEAR, offset)
            }
            val windowStart = at(day, windowStartHour, 0)
            val windowEnd = at(day, windowEndHour, 0)
            val intervals = busy.mapNotNull { (s, e) ->
                val cs = s.coerceAtLeast(windowStart)
                val ce = e.coerceAtMost(windowEnd)
                if (ce > cs) cs to ce else null
            }.sortedBy { it.first }
            var cursor = windowStart
            for ((s, e) in intervals) {
                if (s - cursor >= minDurationMs) {
                    out += FreeSlot(cursor, s, format(cursor, s, includeDayName))
                }
                cursor = maxOf(cursor, e)
            }
            if (windowEnd - cursor >= minDurationMs) {
                out += FreeSlot(cursor, windowEnd, format(cursor, windowEnd, includeDayName))
            }
            if (out.size >= maxSlots) break
        }
        return out.sortedBy { it.startMillis }.take(maxSlots)
    }

    fun format(start: Long, end: Long, includeDayName: Boolean = true): String {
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
        val dayPrefix = if (includeDayName) dayName else ""
        return if (endHour == 22 && endMinute == 0 && end - start >= 2L * 60L * 60L * 1000L) {
            val period = if (hh < 12) "上午" else if (hh < 18) "下午" else "晚上"
            "$dayPrefix$period $clock 后"
        } else {
            "$dayPrefix $clock–%02d:%02d".format(Locale.getDefault(), endHour, endMinute)
        }.trim()
    }

    private fun at(day: Calendar, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        clear()
        set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH), hour, minute, 0)
    }.timeInMillis
}
