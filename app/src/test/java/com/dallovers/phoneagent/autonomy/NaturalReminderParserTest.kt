package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** v14: zero-token Chinese natural-language reminder and schedule parsing. */
class NaturalReminderParserTest {
    private val parser = NaturalReminderParser()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ts(2026, 12, 28, 10, 0) // 周一上午十点

    private fun ts(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun parsesRelativeMinutes() {
        val r = parser.parse("20分钟后拿楼下外卖", now)
        assertNotNull(r)
        assertEquals(ts(2026, 12, 28, 10, 20), r!!.triggerAtMillis)
        assertEquals("拿楼下外卖", r.title)
        assertTrue(r.confidence >= 0.9)
    }

    @Test
    fun parsesHalfHourAndTwoHours() {
        assertEquals(ts(2026, 12, 28, 10, 30), parser.parse("半小时后吃药", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 28, 12, 0), parser.parse("2小时后交作业", now)!!.triggerAtMillis)
    }

    @Test
    fun parsesRelativeDaysWithDefaultMorningClock() {
        val r = parser.parse("3天后交表", now)
        assertEquals(ts(2026, 12, 31, 9, 0), r!!.triggerAtMillis)
        assertEquals("交表", r.title)
    }

    @Test
    fun parsesTodayAndTomorrowWithClock() {
        assertEquals(ts(2026, 12, 28, 15, 0), parser.parse("今天下午3点交表", now)!!.triggerAtMillis)
        val r = parser.parse("明天上午9点半开组会", now)
        assertEquals(ts(2026, 12, 29, 9, 30), r!!.triggerAtMillis)
        assertEquals("开组会", r.title)
    }

    @Test
    fun parsesDayAfterTomorrowAndThirdDay() {
        assertEquals(ts(2026, 12, 30, 20, 0), parser.parse("后天晚上八点聚餐", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 31, 9, 0), parser.parse("大后天交材料", now)!!.triggerAtMillis)
    }

    @Test
    fun parsesTonightTomorrowMorningAndTomorrowEvening() {
        assertEquals(ts(2026, 12, 28, 20, 0), parser.parse("今晚八点吃饭", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 29, 8, 0), parser.parse("明早交表", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 29, 9, 30), parser.parse("明早9点半上课", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 29, 20, 30), parser.parse("明晚8点半看电影", now)!!.triggerAtMillis)
    }

    @Test
    fun parsesThisWeekAndNextWeekWeekdays() {
        assertEquals(ts(2027, 1, 1, 15, 0), parser.parse("本周五下午3点开组会", now)!!.triggerAtMillis)
        assertEquals(ts(2027, 1, 5, 14, 0), parser.parse("下周二下午2点答辩", now)!!.triggerAtMillis)
        assertEquals(ts(2027, 1, 2, 9, 0), parser.parse("周六交表", now)!!.triggerAtMillis)
    }

    @Test
    fun parsesMonthDayAcrossMonthAndYear() {
        assertEquals(ts(2026, 12, 30, 8, 0), parser.parse("12月30日早8点交表", now)!!.triggerAtMillis)
        assertEquals(ts(2027, 1, 5, 15, 0), parser.parse("1月5号下午3点开会", now)!!.triggerAtMillis)
    }

    @Test
    fun parsesIsoAbsoluteDate() {
        val r = parser.parse("2027-01-05 09:30 交材料", now)
        assertEquals(ts(2027, 1, 5, 9, 30), r!!.triggerAtMillis)
        assertEquals("交材料", r.title)
    }

    @Test
    fun parsesChineseNumbersAndDeadlineBefore() {
        assertEquals(ts(2026, 12, 28, 20, 0), parser.parse("晚上八点吃饭", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 28, 23, 59), parser.parse("23:59前提交", now)!!.triggerAtMillis)
        assertEquals(ts(2026, 12, 28, 15, 15), parser.parse("下午3点15开会", now)!!.triggerAtMillis)
    }

    @Test
    fun extractsLocationsFromSpokenChinese() {
        val a = parser.parse("明天下午3点在B204开组会", now)!!
        assertEquals("B204", a.location)
        assertEquals("开组会", a.title)
        val b = parser.parse("明天下午3点在求实楼302交软件国大创中期表", now)!!
        assertEquals("求实楼302", b.location)
        assertEquals("交软件国大创中期表", b.title)
        val c = parser.parse("明早到菜鸟驿站取快递", now)!!
        assertEquals("菜鸟驿站", c.location)
        assertEquals("取快递", c.title)
    }

    @Test
    fun stripsPrefixesTimeWordsAndLeadTime() {
        val r = parser.parse("提醒我明天下午3点在B204开组会，提前15分钟", now)!!
        assertEquals("开组会", r.title)
        assertEquals("B204", r.location)
        assertEquals(15, r.leadMinutes)
        assertEquals(ts(2026, 12, 29, 15, 0), r.triggerAtMillis)
        assertFalse(r.summaryText.contains("提醒我"))
        assertTrue(r.summaryText.contains("开组会"))
        assertTrue(r.summaryText.contains("B204"))
    }

    @Test
    fun stripsPrefixFromProjectDeadlineReminder() {
        val r = parser.parse("帮我记个提醒：交软件国大创中期表，明天晚上八点前", now)!!
        assertEquals("交软件国大创中期表", r.title)
        assertEquals(ts(2026, 12, 29, 20, 0), r.triggerAtMillis)
        assertFalse(r.summaryText.contains("前，"))
    }

    @Test
    fun parsesTimeRangeAndHalfHourLead() {
        val r = parser.parse("下午3点到4点开组会，提前半小时", now)!!
        assertEquals(ts(2026, 12, 28, 15, 0), r.triggerAtMillis)
        assertEquals(ts(2026, 12, 28, 16, 0), r.endAtMillis)
        assertEquals(30, r.leadMinutes)
        assertEquals("开组会", r.title)
    }

    @Test
    fun clockOnlyRollsToTomorrowWhenAlreadyPassed() {
        val lateNow = ts(2026, 12, 28, 20, 0)
        val r = parser.parse("下午3点开会", lateNow)!!
        assertEquals(ts(2026, 12, 29, 15, 0), r.triggerAtMillis)
        assertEquals("开会", r.title)
    }

    @Test
    fun noUsableTimeOrInvalidHourReturnsNull() {
        assertNull(parser.parse("记得买牛奶", now))
        assertNull(parser.parse("在B204开组会", now))
        assertNull(parser.parse("", now))
        assertNull(parser.parse("明天25点开会", now))
    }
}
