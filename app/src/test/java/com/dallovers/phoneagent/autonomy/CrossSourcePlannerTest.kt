package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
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

    private class FakeClient(private val reply: String?) : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = reply
    }

    private class ThrowingClient : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = throw IllegalStateException("boom")
    }
}
