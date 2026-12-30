package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProactiveActionsTest {
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, ZoneId.of("Asia/Shanghai"))

    @Test
    fun screenshotProposalYieldsCalendarDraftFromSummary() {
        val refNow = ZonedDateTime.now(ZoneId.systemDefault()).withHour(10).withMinute(0).withSecond(0).withNano(0)
        val futureDay = refNow.plusDays(5)
        val dateText = "${futureDay.monthValue}月${futureDay.dayOfMonth}日 23:59"
        val clue = ScreenshotTextClassifier.classify(
            "校园歌手大赛\n报名截止：$dateText\n报名链接：https://example.com/signup",
            refNow,
        )!!
        val signal = ProactiveSignal(
            source = SignalSource.SCREENSHOT,
            sourceApp = ProactiveSignalPolicy.SCREENSHOT_APP,
            title = clue.title,
            content = clue.signalContent(),
            dedupKey = clue.dedupKey,
        )
        val proposal = DefaultSignalProposalEngine.propose(
            signal,
            ProactiveRule(title = "截屏", source = SignalSource.SCREENSHOT, detail = "d", enabled = true),
        )!!
        val draft = ProactiveActions.calendarDraftFor(proposal, refNow)
        assertNotNull(draft)
        assertEquals(clue.deadline!!.atMillis, draft!!.startAtMillis)
        assertEquals(clue.deadline!!.atMillis + 30 * 60 * 1000L, draft.endAtMillis)
        assertTrue(draft.description.contains("来自 Vela 主动建议"))
        assertEquals("校园歌手大赛", draft.title)
    }

    @Test
    fun notificationProposalYieldsCalendarDraftFromBody() {
        val proposal = DefaultSignalProposalEngine.propose(
            ProactiveSignal(
                source = SignalSource.NOTIFICATION,
                sourceApp = "com.chaoxing.mobile",
                title = "作业提醒",
                content = "《数据结构》实验报告 2026-12-25 23:59 截止",
                dedupKey = "k",
            ),
            ProactiveRule(title = "学习通", source = SignalSource.NOTIFICATION, detail = "d", enabled = true),
        )!!
        val draft = ProactiveActions.calendarDraftFor(proposal, now)
        assertNotNull(draft)
        assertEquals(
            ZonedDateTime.of(2026, 12, 25, 23, 59, 0, 0, now.zone).toInstant().toEpochMilli(),
            draft!!.startAtMillis,
        )
    }

    @Test
    fun proposalWithoutDeadlineReturnsNull() {
        val proposal = ProactiveProposal(
            source = SignalSource.MANUAL,
            sourceLabel = "手动演练",
            title = "整理学习笔记",
            summary = "没有提到任何时间",
            recommendedPrompt = "帮我整理笔记",
        )
        assertNull(ProactiveActions.calendarDraftFor(proposal, now))
    }
}
