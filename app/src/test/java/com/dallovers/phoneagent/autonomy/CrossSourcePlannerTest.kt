package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CrossSourcePlannerTest {
    private val profile = OwnerMemoryProfile()
    private val now = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 21, 8, 0)
    }.timeInMillis

    private fun tomorrowAt(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 22, hour, minute)
    }.timeInMillis

    private fun dec24At(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 24, hour, minute)
    }.timeInMillis

    private fun cal(title: String, start: Long, hours: Int = 1) = CalendarSlot(
        title = title,
        startMillis = start,
        endMillis = start + hours * 3600_000L,
    )

    private fun sig(title: String, content: String) = ProactiveSignal(
        source = SignalSource.NOTIFICATION, sourceApp = "学习通",
        title = title, content = content, dedupKey = title,
    )

    @Test
    fun scheduleConflictProducesUrgentNudge() {
        // Signal says "明天 15:00-16:00 会议"; calendar already has "明天 15:00-16:00 高数课".
        val signal = sig("紧急会议通知", "明天 15:00-16:00 开会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        assertTrue(nudges.isNotEmpty())
        val conflict = nudges.first { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }
        assertTrue(conflict.proposal.title.contains("冲突"))
        assertTrue(conflict.explanation.contains("高数课"))
        assertTrue(conflict.proposal.summary.contains("冲突"))
    }

    @Test
    fun singlePointAfternoonChineseTimeDetectsConflict() {
        val signal = sig("班会通知", "明天下午3点开会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        assertTrue(nudges.any { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT })
        assertTrue(nudges.first { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }.explanation.contains("高数课"))
    }

    @Test
    fun singlePointWeekdayEveningTimeDetectsConflict() {
        val signal = sig("班级通知", "周四晚上7点班会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("辩论赛", dec24At(19))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).any { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT })
    }

    @Test
    fun singlePointNumericDateDetectsConflict() {
        val signal = sig("宣讲会通知", "12月24日 19:30 宣讲会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("导师会", dec24At(19, 30))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).any { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT })
    }

    @Test
    fun singlePointWithoutOverlapDoesNotNudge() {
        val signal = sig("普通通知", "明天下午3点开会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(17))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun malformedSinglePointTimeDoesNotCrash() {
        val signal = sig("模糊通知", "明天下午奇怪时间开会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun noConflictReturnsEmptyNotFabricated() {
        val signal = sig("普通通知", "明天 10:00-11:00 活动")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun hiddenTodoNeedsCrossSourceSupport() {
        // Deadline + local courseware -> hidden todo; no calendar needed.
        val signal = sig("高数作业截止", "高数作业明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = emptyList(),
            attachments = listOf(IndexedAttachment("高等数学第3章讲义.pdf", "中值定理")),
            profile = profile,
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        assertTrue(nudges.any { it.kind == PlannedNudge.Kind.HIDDEN_TODO })
        assertTrue(nudges.first { it.kind == PlannedNudge.Kind.HIDDEN_TODO }.proposal.summary.contains("高等数学"))
    }

    @Test
    fun plainDeadlineWithoutSupportIsNotInflated() {
        val signal = sig("普通作业", "数据结构作业截止")
        val context = CrossSourceContext(
            signals = listOf(signal), calendarEvents = emptyList(),
            attachments = emptyList(), profile = profile, nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun hiddenTodoFromShortTermMemory() {
        val signal = sig("攀登杯比赛通知", "攀登杯报名后天截止")
        val context = CrossSourceContext(
            signals = listOf(signal), calendarEvents = emptyList(),
            attachments = emptyList(), profile = profile,
            shortTermMemories = listOf(ShortTermMemoryItem("在赶攀登杯计划书", "攀登杯")),
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).any { it.kind == PlannedNudge.Kind.HIDDEN_TODO })
    }

    @Test
    fun llmPolishFailureDoesNotSuppressConflict() {
        val signal = sig("紧急会议通知", "明天 15:00-16:00 开会")
        val context = CrossSourceContext(
            signals = listOf(signal), calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile, nowMillis = now,
        )
        val planner = CrossSourcePlanner(textClient = ThrowingClient())
        assertTrue(planner.plan(context).any { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT })
    }

    @Test
    fun llmPolishSuccessUsesModelPitch() {
        val signal = sig("紧急会议通知", "明天 15:00-16:00 开会")
        val context = CrossSourceContext(
            signals = listOf(signal), calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile, nowMillis = now,
        )
        val planner = CrossSourcePlanner(textClient = FakeClient("模型润色的冲突提醒"))
        val conflict = planner.plan(context).first { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }
        assertEquals("模型润色的冲突提醒", conflict.proposal.summary)
    }

    @Test
    fun emptyContextReturnsEmpty() {
        assertTrue(CrossSourcePlanner().plan(CrossSourceContext(profile = profile, nowMillis = now)).isEmpty())
    }

    // --- v5 regression: false alarms, dynamic topics, free alternative slots ---

    @Test
    fun selfOcrScreenshotNeverBecomesNudge() {
        val junk = ProactiveSignal(
            source = SignalSource.SCREENSHOT,
            sourceApp = "system:screenshot",
            title = "主动(田意中",
            content = "提前处理：主动(田意中 明天还排了1件事，要不要把讲义要点整理进笔记",
            dedupKey = "ocr-junk",
        )
        val context = CrossSourceContext(
            signals = listOf(junk),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun staleDeadlineScreenshotNeverBecomesNudge() {
        val stale = ProactiveSignal(
            source = SignalSource.SCREENSHOT,
            sourceApp = "system:screenshot",
            title = "主动(• 图意中",
            content = "12月12日 23:59 截止",
            dedupKey = "stale-ocr",
        )
        val context = CrossSourceContext(
            signals = listOf(stale),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun oneBusyTomorrowEventIsNotEnoughToInflateDeadline() {
        val signal = sig("数学作业提醒", "线性代数作业明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile.copy(courses = listOf("线性代数")),
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun twoBusyTomorrowEventsAllowCrossSourceNudgeWithoutCoursewareHallucination() {
        val signal = sig("线性代数作业截止", "线性代数作业明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", tomorrowAt(10)), cal("实验", tomorrowAt(15))),
            profile = profile.copy(courses = listOf("线性代数")),
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        val todo = nudges.firstOrNull { it.kind == PlannedNudge.Kind.HIDDEN_TODO }
        assertNotNull(todo)
        assertTrue(todo!!.proposal.summary.contains("明天已经排了 2 件事"))
        assertFalse(todo.proposal.summary.contains("写进笔记"))
        assertFalse(todo.proposal.summary.contains("讲义要点"))
        assertFalse(todo.proposal.summary.contains("建议今晚先抽"))
    }

    @Test
    fun customCourseLinearAlgebraMatchesLocalCourseware() {
        val signal = sig("线性代数作业截止", "线性代数作业明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            attachments = listOf(IndexedAttachment("线性代数-第2章讲义.pdf", "行列式")),
            profile = profile.copy(courses = listOf("线性代数")),
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        val todo = nudges.firstOrNull { it.kind == PlannedNudge.Kind.HIDDEN_TODO }
        assertNotNull(todo)
        assertTrue(todo!!.proposal.summary.contains("线性代数-第2章讲义.pdf"))
    }

    @Test
    fun customTopicAnalogCircuitMatchesShortTermMemoryByAlias() {
        val signal = sig("模拟电路实验报告截止", "模拟电路实验报告明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            profile = profile.copy(courses = listOf("电路原理")),
            shortTermMemories = listOf(ShortTermMemoryItem("在赶模电报告", "模拟电路")),
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        val todo = nudges.firstOrNull { it.kind == PlannedNudge.Kind.HIDDEN_TODO }
        assertNotNull(todo)
        assertTrue(todo!!.proposal.summary.contains("模电报告"))
        assertFalse(todo.proposal.summary.contains("写进笔记"))
    }

    @Test
    fun cetTopicFromProfileMatchesCourseware() {
        val signal = sig("四六级报名通知", "四六级报名明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            attachments = listOf(IndexedAttachment("四六级-真题.pdf", "听力")),
            profile = profile.copy(courses = listOf("大学英语四六级")),
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).any { it.kind == PlannedNudge.Kind.HIDDEN_TODO })
    }

    @Test
    fun conflictSuggestsSameDayFreeSlot() {
        val signal = sig("班会通知", "周四晚上7点班会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(
                cal("白天课程", dec24At(8), 10),
                cal("辩论赛", dec24At(19), 1),
                CalendarSlot("晚饭", dec24At(20), dec24At(20, 30)),
            ),
            profile = profile,
            nowMillis = now,
        )
        val conflict = CrossSourcePlanner().plan(context).first { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }
        assertTrue(conflict.proposal.summary.contains("20:30–22:00"))
        assertFalse(conflict.proposal.summary.contains("当天和次日日程都比较满"))
    }

    @Test
    fun conflictWithFullDayFallsBackToNextDaySlot() {
        val signal = sig("班会通知", "周四晚上7点班会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(
                cal("全天占用", dec24At(8), 14),
                cal("上午实验", Calendar.getInstance().apply {
                    clear(); set(2026, Calendar.DECEMBER, 25, 8, 0)
                }.timeInMillis, 6),
            ),
            profile = profile,
            nowMillis = now,
        )
        val conflict = CrossSourcePlanner().plan(context).first { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }
        assertTrue(conflict.proposal.summary.contains("当天日程较满"))
        assertTrue(conflict.proposal.summary.contains("14:00 后"))
    }

    @Test
    fun conflictWithBothDaysFullStatesSoHonestly() {
        val signal = sig("班会通知", "周四晚上7点班会")
        val nextDay = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 25, 8, 0) }.timeInMillis
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("全天占用", dec24At(8), 14), cal("次日全天", nextDay, 14)),
            profile = profile,
            nowMillis = now,
        )
        val conflict = CrossSourcePlanner().plan(context).first { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }
        assertTrue(conflict.proposal.summary.contains("当天和次日日程都比较满"))
    }

    @Test
    fun expiredEventWindowIsIgnored() {
        val signal = sig("旧活动", "12月12日 19:30 宣讲会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("辩论赛", dec24At(19, 30))),
            profile = profile,
            nowMillis = now,
        )
        assertTrue(CrossSourcePlanner().plan(context).isEmpty())
    }

    @Test
    fun operatingSystemCoursewareIsNotChoppedIntoGenericWord() {
        val signal = sig("操作系统实验报告截止", "操作系统实验报告明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            attachments = listOf(IndexedAttachment("操作系统-第3章讲义.pdf", "进程调度")),
            profile = profile,
            nowMillis = now,
        )
        val todo = CrossSourcePlanner().plan(context).firstOrNull { it.kind == PlannedNudge.Kind.HIDDEN_TODO }
        assertNotNull(todo)
        assertTrue(todo!!.proposal.summary.contains("操作系统-第3章讲义.pdf"))
    }

    @Test
    fun crossMonthTomorrowStillCountsAsBusy() {
        val yearEnd = Calendar.getInstance().apply {
            clear(); set(2026, Calendar.DECEMBER, 31, 8, 0)
        }.timeInMillis
        val newYear = Calendar.getInstance().apply {
            clear(); set(2027, Calendar.JANUARY, 1, 10, 0)
        }.timeInMillis
        val signal = sig("线性代数作业截止", "线性代数作业明天截止")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("高数课", newYear), cal("实验", newYear + 5 * 3600_000L)),
            profile = profile.copy(courses = listOf("线性代数")),
            nowMillis = yearEnd,
        )
        assertTrue(CrossSourcePlanner().plan(context).any { it.kind == PlannedNudge.Kind.HIDDEN_TODO })
    }

    @Test
    fun passedWeekdayPhraseRollsToNextWeekInsteadOfStaleConflict() {
        val thursdayEvening = Calendar.getInstance().apply {
            clear(); set(2026, Calendar.DECEMBER, 24, 19, 30)
        }.timeInMillis
        val nextThursday = Calendar.getInstance().apply {
            clear(); set(2026, Calendar.DECEMBER, 31, 19, 0)
        }.timeInMillis
        val signal = sig("班会通知", "周四晚上7点班会")
        val context = CrossSourceContext(
            signals = listOf(signal),
            calendarEvents = listOf(cal("辩论赛", nextThursday)),
            profile = profile,
            nowMillis = thursdayEvening,
        )
        val conflict = CrossSourcePlanner().plan(context).firstOrNull { it.kind == PlannedNudge.Kind.SCHEDULE_CONFLICT }
        assertNotNull(conflict)
        assertTrue(conflict!!.explanation.contains("辩论赛"))
    }

    private class FakeClient(private val reply: String?) : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = reply
    }

    private class ThrowingClient : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = throw IllegalStateException("boom")
    }
}
