package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DeadlineParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun parsesFullDateWithTime() {
        val found = DeadlineParser.find("第三章作业 截止 2026-12-25 23:59 前提交", now)!!
        assertEquals(at(2026, 12, 25, 23, 59), found.atMillis)
        assertEquals("12月25日 23:59", found.dateLabel)
        assertTrue(found.hasTime)
    }

    @Test
    fun parsesChineseFullDateWithoutTimeAndDefaultsToEndOfDay() {
        val found = DeadlineParser.find("实验报告 2026年12月30日 前提交", now)!!
        assertEquals(at(2026, 12, 30, 23, 59), found.atMillis)
        assertFalse(found.hasTime)
        assertEquals("12月30日 23:59", found.dateLabel)
    }

    @Test
    fun parsesMonthDayAndPrefersTheOneNextToDeadlineHint() {
        val poster = "活动时间：12月20日 19:00\n报名截止：12月25日 23:59\n地点：大礼堂"
        val found = DeadlineParser.find(poster, now)!!
        assertEquals(at(2026, 12, 25, 23, 59), found.atMillis)
    }

    @Test
    fun untimedDeadlineHintWinsOverUnrelatedTimedDate() {
        val poster = "初赛时间：12月20日 19:00\n报名截止：12月25日"
        val found = DeadlineParser.find(poster, now)!!
        assertEquals(at(2026, 12, 25, 23, 59), found.atMillis)
    }

    @Test
    fun parsesRelativeDayWithPrefixHour() {
        val tonight = DeadlineParser.find("今晚8点前提交作业", now)!!
        assertEquals(at(2026, 12, 20, 20, 0), tonight.atMillis)
        val tomorrow = DeadlineParser.find("明天 18:30 班会", now)!!
        assertEquals(at(2026, 12, 21, 18, 30), tomorrow.atMillis)
        val afternoon = DeadlineParser.find("后天下午3点集合", now)!!
        assertEquals(at(2026, 12, 22, 15, 0), afternoon.atMillis)
    }

    @Test
    fun parsesDeadlineTimeOnlyAsTodayOrNextDay() {
        val today = DeadlineParser.find("截止时间：23:59", now)!!
        assertEquals(at(2026, 12, 20, 23, 59), today.atMillis)
        val alreadyPassed = DeadlineParser.find("今天 9:00 截止", now)!!
        // "今天 9:00" is an explicit relative day, kept on the same date even if just past.
        assertEquals(at(2026, 12, 20, 9, 0), alreadyPassed.atMillis)
        val lateNow = ZonedDateTime.of(2026, 12, 20, 23, 59, 0, 0, zone)
        val nextDay = DeadlineParser.find("截止时间：09:00", lateNow)!!
        assertEquals(at(2026, 12, 21, 9, 0), nextDay.atMillis)
    }

    @Test
    fun rollsOverToNextYearWhenMonthDayAlreadyPassedLongAgo() {
        val afterNewYear = ZonedDateTime.of(2026, 12, 28, 10, 0, 0, 0, zone)
        val found = DeadlineParser.find("12月25日 23:59 截止", afterNewYear)!!
        assertEquals(at(2027, 12, 25, 23, 59), found.atMillis)
        assertEquals("2027年12月25日 23:59", found.dateLabel)
    }

    @Test
    fun fullWidthDigitsAreNormalised() {
        val found = DeadlineParser.find("截止 １２月２５日 ２３：５９", now)!!
        assertEquals(at(2026, 12, 25, 23, 59), found.atMillis)
    }

    @Test
    fun returnsNullWhenNoDatePresent() {
        assertEquals(null, DeadlineParser.find("这是一张没有日期信息的海报", now))
        assertEquals(null, DeadlineParser.find("", now))
    }

    @Test
    fun parseTimeFragmentHandlesChinesePrefixes() {
        assertEquals(20 to 0, DeadlineParser.parseTimeFragment("晚上8点"))
        assertEquals(15 to 30, DeadlineParser.parseTimeFragment("下午3:30"))
        assertEquals(12 to 0, DeadlineParser.parseTimeFragment("中午12点"))
        assertEquals(0 to 15, DeadlineParser.parseTimeFragment("凌晨12:15"))
        assertEquals(null, DeadlineParser.parseTimeFragment("随便"))
    }

    @Test
    fun deadlineBuildsCalendarDraftEndingAtDeadline() {
        val found = DeadlineParser.find("报名截止：12月25日 23:59", now)!!
        val draft = found.toCalendarDraft("报名截止", "从截图识别")
        assertNotNull(draft)
        assertEquals(found.atMillis, draft.startAtMillis)
        assertEquals(found.atMillis + 30 * 60 * 1000L, draft.endAtMillis)
        assertEquals(30, draft.reminderMinutes)
        assertEquals("报名截止", draft.title)
    }
}
