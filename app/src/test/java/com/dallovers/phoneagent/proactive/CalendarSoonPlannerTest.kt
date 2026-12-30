package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarSoonPlannerTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun event(title: String, minutesFromNow: Long, location: String = "") = UpcomingEvent(
        title = title,
        beginAt = now + minutesFromNow * minute,
        endAt = now + (minutesFromNow + 60) * minute,
        location = location,
        description = "desc",
    )

    @Test
    fun surfacesOnlyEventsInsideTheLeadWindowSortedByStart() {
        val events = listOf(
            event("已经开始的课", -5),
            event("高数课", 20, location = "教三 201"),
            event("班会", 40),
            event("晚上的讲座", 120),
            event("  ", 10),
        )
        val due = CalendarSoonPlanner.due(events, now)
        assertEquals(listOf("高数课", "班会"), due.map { it.title })
        assertEquals(20L, due[0].minutesUntil)
        assertEquals(40L, due[1].minutesUntil)
        assertEquals("教三 201", due[0].location)
        assertEquals(now + 20 * minute, due[0].beginAt)
        assertTrue(due.none { it.title == "已经开始的课" })
    }

    @Test
    fun respectsCustomLeadAndMinimumLead() {
        val events = listOf(
            event("马上开始", 0), // starts in 0 min — below the 1-minute minimum lead
            event("十分钟后", 10),
            event("两小时后", 120),
        )
        assertTrue(CalendarSoonPlanner.due(events, now, leadMs = 5 * minute).isEmpty())
        assertEquals(listOf("十分钟后"), CalendarSoonPlanner.due(events, now, leadMs = 15 * minute).map { it.title })
        val exact = CalendarSoonPlanner.due(listOf(event("刚好在边界", 45)), now)
        assertEquals(1, exact.size)
        assertEquals(45L, exact.first().minutesUntil)
    }

    @Test
    fun emptyInputYieldsNoCandidates() {
        assertTrue(CalendarSoonPlanner.due(emptyList(), now).isEmpty())
    }
}
