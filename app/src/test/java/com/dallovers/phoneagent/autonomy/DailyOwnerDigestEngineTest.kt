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

class DailyOwnerDigestEngineTest {
    private val now = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.DECEMBER, 24, 8, 0)
    }.timeInMillis

    private fun todayAt(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.DECEMBER, 24, hour, minute)
    }.timeInMillis

    private fun tomorrowAt(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.DECEMBER, 25, hour, minute)
    }.timeInMillis

    private fun sig(title: String, content: String) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = "学习通",
        title = title,
        content = content,
        dedupKey = title + content,
    )

    private fun slot(title: String, start: Long, hours: Int = 1) = CalendarSlot(
        title = title, startMillis = start, endMillis = start + hours * 3600_000L,
    )

    private fun assertCleanCopy(text: String) {
        assertFalse(text.contains("性质："))
        assertFalse(text.contains("起因："))
        assertFalse(text.contains("背景："))
        assertFalse(text.contains("结论："))
        val withoutExtension = text.replace(Regex("""\.(pdf|pptx|docx|txt|xlsx)""", RegexOption.IGNORE_CASE), "")
        assertFalse(Regex("""[A-Za-z_]{3,}""").containsMatchIn(withoutExtension))
        assertTrue("规划超过 120 字：$text", text.length <= 120)
        assertTrue("规划超过 3 行：$text", text.lines().size <= 3)
        assertEquals("加粗标记不成对：$text", 0, text.count { it == '*' } % 2)
    }

    @Test
    fun morningPlanRecommendsFreeSlotAndMatchingCourseware() {
        val plan = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(
                todayEvents = listOf(
                    slot("早读", todayAt(8), 2),
                    slot("高等数学", todayAt(10), 2),
                    slot("班会", todayAt(17), 1),
                ),
                signals = listOf(sig("线性代数作业提醒", "线性代数作业今天截止")),
                attachments = listOf(IndexedAttachment("线性代数-第2章讲义.pdf", "行列式")),
                profile = OwnerMemoryProfile(courses = listOf("线性代数")),
                nowMillis = now,
            ),
        )!!
        assertTrue(plan.contains("线性代数作业"))
        assertTrue(plan.contains("**"))
        assertTrue(plan.contains("12:00–17:00"))
        assertTrue(plan.contains("线性代数-第2章讲义.pdf"))
        assertCleanCopy(plan)
    }

    @Test
    fun morningPlanWithNoUrgentWorkIsHonestNotFabricated() {
        val plan = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(
                todayEvents = listOf(slot("读书会", todayAt(10), 1)),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertTrue(plan.contains("今天日程比较轻松"))
        assertTrue(plan.contains("暂时没有快截止的事项"))
        assertCleanCopy(plan)
    }

    @Test
    fun morningPlanIgnoresSelfOcrNoise() {
        val junk = ProactiveSignal(
            source = SignalSource.SCREENSHOT,
            sourceApp = "system:screenshot",
            title = "主动(田意中",
            content = "12月12日 23:59 截止",
            dedupKey = "junk",
        )
        val plan = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(signals = listOf(junk), profile = OwnerMemoryProfile(), nowMillis = now),
        )!!
        assertTrue(plan.contains("今天日程比较轻松"))
        assertFalse(plan.contains("田意中"))
    }

    @Test
    fun morningPlanUsesShortTermMemoryWhenNoSignal() {
        val plan = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(
                profile = OwnerMemoryProfile(),
                shortTermMemories = listOf(ShortTermMemoryItem("下周二考线性代数", "线性代数", now, now + 5 * 24 * 3600_000L)),
                nowMillis = now,
            ),
        )!!
        assertTrue(plan.contains("线性代数"))
        assertCleanCopy(plan)
    }

    @Test
    fun eveningWrapUpMentionsTomorrowFirstEvent() {
        val wrap = DailyOwnerDigestEngine().generateEveningWrapUp(
            DailyDigestContext(
                tomorrowEvents = listOf(slot("高等数学", tomorrowAt(8, 30), 2), slot("班会", tomorrowAt(15), 1)),
                pendingTitles = listOf("模拟电路实验报告"),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertTrue(wrap.contains("模拟电路实验报告"))
        assertTrue(wrap.contains("明天最早一件事是 **08:30《高等数学》**"))
        assertCleanCopy(wrap)
    }

    @Test
    fun eveningWrapUpWhenNothingPendingIsGentle() {
        val wrap = DailyOwnerDigestEngine().generateEveningWrapUp(
            DailyDigestContext(profile = OwnerMemoryProfile(), nowMillis = now),
        )!!
        assertTrue(wrap.contains("早点休息"))
        assertTrue(wrap.contains("晚安"))
        assertCleanCopy(wrap)
    }

    @Test
    fun eveningWrapUpExcludesCompletedItems() {
        val wrap = DailyOwnerDigestEngine().generateEveningWrapUp(
            DailyDigestContext(
                signals = listOf(sig("线性代数作业提醒", "线性代数作业今天截止")),
                completedTitles = listOf("线性代数作业提醒"),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertFalse(wrap.contains("没收尾"))
        assertCleanCopy(wrap)
    }

    @Test
    fun llmPolishFailureDegradesToDeterministicCopy() {
        val engine = DailyOwnerDigestEngine(textClient = ThrowingClient())
        val wrap = engine.generateEveningWrapUp(
            DailyDigestContext(
                tomorrowEvents = listOf(slot("高等数学", tomorrowAt(8, 30))),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertTrue(wrap.contains("08:30"))
        assertCleanCopy(wrap)
    }

    @Test
    fun llmPolishWithOfficialPrefixIsRejected() {
        val engine = DailyOwnerDigestEngine(textClient = FakeClient("性质：明日有课；起因：日历提醒；结论：早点睡"))
        val wrap = engine.generateEveningWrapUp(
            DailyDigestContext(
                tomorrowEvents = listOf(slot("高等数学", tomorrowAt(8, 30))),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertFalse(wrap.contains("性质："))
        assertTrue(wrap.contains("08:30"))
    }

    @Test
    fun llmPolishSuccessUsesNaturalRewriteWithinLimits() {
        val engine = DailyOwnerDigestEngine(textClient = FakeClient("今晚都收拾好啦，**08:30《高等数学》** 最早，早点睡吧"))
        val wrap = engine.generateEveningWrapUp(
            DailyDigestContext(
                tomorrowEvents = listOf(slot("高等数学", tomorrowAt(8, 30))),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertEquals("今晚都收拾好啦，**08:30《高等数学》** 最早，早点睡吧", wrap)
    }

    @Test
    fun morningPlanSkipsVelaOwnRulesAndExplainsBareTitles() {
        val patrolSignal = ProactiveSignal(
            source = SignalSource.SCHEDULE,
            sourceApp = "system:schedule",
            title = "每晚 20:00 副屏静默巡检 · 20:00 巡检",
            content = "当前有 2 项待确认建议、3 条主动规则启用中。",
            dedupKey = "patrol",
        )
        val plan = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(
                signals = listOf(patrolSignal, sig("桌游社活动报名", "今晚 7 点桌游局，报名截止今晚")),
                profile = OwnerMemoryProfile(),
                shortTermMemories = listOf(
                    ShortTermMemoryItem("每晚 20:00 副屏静默巡检", "近况", now, now + 3 * 24 * 3600_000L),
                    ShortTermMemoryItem("记得放上午 08:00 后再提醒", "近况", now, now + 3 * 24 * 3600_000L),
                ),
                nowMillis = now,
            ),
        )!!
        assertTrue(plan.contains("桌游社活动报名"))
        assertTrue(plan.contains("今晚 7 点桌游局"))
        assertFalse(plan.contains("巡检"))
        assertFalse(plan.contains("副屏"))
        assertFalse(plan.contains("记得放"))
        assertCleanCopy(plan)
    }

    @Test
    fun llmPolishRejectsCrypticRunOnRewrite() {
        val engine = DailyOwnerDigestEngine(
            textClient = FakeClient("早啊，顺手提两嘴：桌游社报名记得放上午08:00后；每晚20:00副屏静默巡检。"),
        )
        val plan = engine.generateMorningPlan(
            DailyDigestContext(
                signals = listOf(sig("桌游社活动报名", "今晚 7 点桌游局，报名截止今晚")),
                profile = OwnerMemoryProfile(),
                nowMillis = now,
            ),
        )!!
        assertFalse(plan.contains("顺手提两嘴"))
        assertTrue(plan.contains("桌游社活动报名"))
        assertTrue(plan.contains("建议安排在"))
        assertTrue(plan.contains("今晚 7 点桌游局"))
        assertCleanCopy(plan)
    }

    @Test
    fun llmPolishMustKeepDraftFactsLikeTimesAndFiles() {
        val ctx = DailyDigestContext(
            todayEvents = listOf(
                slot("早读", todayAt(8), 2),
                slot("高等数学", todayAt(10), 2),
                slot("班会", todayAt(17), 1),
            ),
            signals = listOf(sig("线性代数作业提醒", "线性代数作业今天截止")),
            attachments = listOf(IndexedAttachment("线性代数-第2章讲义.pdf", "行列式")),
            profile = OwnerMemoryProfile(),
            nowMillis = now,
        )
        val draft = DailyOwnerDigestEngine().generateMorningPlan(ctx)!!
        assertTrue(draft.contains("12:00–17:00"))
        // Rewrite that drops the recommended time, file name and bold markers is rejected.
        val dropped = DailyOwnerDigestEngine(textClient = FakeClient("今天记得写线性代数作业哦"))
            .generateMorningPlan(ctx)!!
        assertEquals(draft, dropped)
        // A faithful rewrite that keeps time, file name and **bold** is accepted.
        val faithful = DailyOwnerDigestEngine(
            textClient = FakeClient("早安～**线性代数作业**今天截止，建议 **12:00–17:00** 写，手边有《线性代数-第2章讲义.pdf》"),
        ).generateMorningPlan(ctx)!!
        assertTrue(faithful.contains("12:00–17:00"))
        assertFalse(faithful.contains("早安～今天有"))
        assertCleanCopy(faithful)
    }

    @Test
    fun buildDigestReturnsCompatibleProposal() {
        val proposal = DailyOwnerDigestEngine().buildDigest(
            DigestKind.MORNING,
            DailyDigestContext(profile = OwnerMemoryProfile(), nowMillis = now),
        )
        assertNotNull(proposal)
        assertEquals("早安规划", proposal!!.title)
        assertTrue(proposal.summary.contains("日程比较轻松"))
    }

    private class FakeClient(private val reply: String?) : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = reply
    }

    private class ThrowingClient : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = throw IllegalStateException("timeout")
    }
}
