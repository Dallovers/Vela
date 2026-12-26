package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProactiveAgendaTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun proposal(
        id: String,
        title: String,
        situation: String = "",
        status: ProposalStatus = ProposalStatus.PENDING,
        category: ProactiveCategory = ProactiveCategory.STUDY,
        level: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
        conversationKey: String = "com.chaoxing.mobile|作业提醒",
    ) = ProactiveProposal(
        id = id,
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通",
        title = title,
        summary = situation,
        recommendedPrompt = "",
        level = level,
        status = status,
        createdAt = now,
        situation = situation,
        sourceApp = "com.chaoxing.mobile",
        conversationKey = conversationKey,
        category = category,
    )

    @Test
    fun collectsTodayAndTomorrowDeadlinesSortedByTime() {
        val items = ProactiveAgenda.items(
            listOf(
                proposal("late", "高数作业", situation = "12月21日 23:59 截止"),
                proposal("tomorrow", "实验三报告", situation = "明天 18:00 截止"),
                proposal("later", "期末报名", situation = "12月25日 12:00 截止"),
                proposal("past", "昨天的会", situation = "12月20日 09:00 开始"),
            ),
            now = now,
            zone = zone,
        )
        assertEquals(listOf("late", "tomorrow"), items.map { it.proposalId })
        assertEquals("今天 23:59", items[0].deadlineLabel)
        assertEquals("明天 18:00", items[1].deadlineLabel)
        assertTrue(items.none { it.done })
    }

    @Test
    fun collapsesDuplicatesAndFoldsCompletedSilentDismissedArchived() {
        val items = ProactiveAgenda.items(
            listOf(
                proposal("a", "高数作业", situation = "今晚 23:59 截止", conversationKey = "com.chaoxing.mobile|作业提醒"),
                proposal("dup", "高数作业（转发）", situation = "12月21日 23:59 截止", conversationKey = "com.chaoxing.mobile|作业提醒"),
                proposal("done", "已完成的事", situation = "今天 20:00 截止", status = ProposalStatus.COMPLETED, conversationKey = "com.chaoxing.mobile|签到"),
                proposal("dismissed", "不想管", situation = "今天 22:00 截止", status = ProposalStatus.DISMISSED, conversationKey = "com.chaoxing.mobile|其他"),
                proposal("silent", "静默", situation = "今天 21:00 截止", level = AutonomyLevel.L1_SILENT, conversationKey = "com.chaoxing.mobile|静默"),
                proposal("archived", "已归档", situation = "今天 21:00 截止", category = ProactiveCategory.ARCHIVED, conversationKey = "com.chaoxing.mobile|归档"),
            ),
            now = now,
            zone = zone,
        )
        assertEquals(listOf("a", "done"), items.map { it.proposalId })
        assertFalse(items[0].done)
        assertTrue(items[1].done)
    }

    @Test
    fun relativeLabelHandlesTodayTomorrowAndOtherDays() {
        val at = { y: Int, m: Int, d: Int, h: Int, min: Int ->
            ZonedDateTime.of(y, m, d, h, min, 0, 0, zone)
        }
        val current = at(2026, 12, 21, 10, 0)
        assertEquals("今天 23:59", ProactiveAgenda.relativeLabel(at(2026, 12, 21, 23, 59), current))
        assertEquals("明天 18:00", ProactiveAgenda.relativeLabel(at(2026, 12, 22, 18, 0), current))
        assertEquals("12月25日 09:05", ProactiveAgenda.relativeLabel(at(2026, 12, 25, 9, 5), current))
    }

    @Test
    fun keepsBackgroundReconResultPinnedUntilHandled() {
        val recon = proposal("recon", "学习通 · 发布了新作业").copy(
            mayHaveClearedOriginUnread = true,
            reconSteps = 8,
            reconSummary = "《高数》第三章作业，共 5 题",
        )
        val done = recon.copy(id = "recon-done", status = ProposalStatus.COMPLETED)
        val pendingOther = proposal("plain", "普通提醒")
        val items = ProactiveAgenda.items(listOf(recon, done, pendingOther), now = now, zone = zone)
        assertEquals(listOf("recon"), items.map { it.proposalId })
        assertEquals("待确认", items.single().deadlineLabel)
        assertFalse(items.single().done)
    }
}
