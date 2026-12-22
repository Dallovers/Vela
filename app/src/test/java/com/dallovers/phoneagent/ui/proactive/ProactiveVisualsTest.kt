package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProactiveVisualsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun proposal(
        source: SignalSource = SignalSource.NOTIFICATION,
        title: String = "《高等数学》作业提醒",
        summary: String = "第3章习题 12月30日 21:00 截止",
        situation: String = "",
        pitch: String = "",
    ) = ProactiveProposal(
        source = source,
        sourceLabel = "学习通",
        title = title,
        summary = summary,
        recommendedPrompt = "帮我理一理",
        situation = situation,
        assistantPitch = pitch,
    )

    @Test
    fun sourceToneMapsKnownSourcesToTheirColours() {
        assertEquals(ProactiveSourceTone.STUDY, ProactiveVisuals.sourceTone("学习通", "com.chaoxing.mobile"))
        assertEquals(ProactiveSourceTone.QQ, ProactiveVisuals.sourceTone("QQ", "com.tencent.mobileqq"))
        assertEquals(ProactiveSourceTone.WECHAT, ProactiveVisuals.sourceTone("微信", "com.tencent.mm"))
        assertEquals(ProactiveSourceTone.SCREENSHOT, ProactiveVisuals.sourceTone("截屏识别", "com.android.systemui"))
        assertEquals(
            ProactiveSourceTone.CALENDAR,
            ProactiveVisuals.sourceTone("日历临近", "", SignalSource.CALENDAR),
        )
        assertEquals(
            ProactiveSourceTone.CALENDAR,
            ProactiveVisuals.sourceTone("定时巡检", "", SignalSource.SCHEDULE),
        )
        assertEquals(ProactiveSourceTone.STUDY, ProactiveVisuals.sourceTone("文件变动", "", SignalSource.FILE_CHANGE))
        assertEquals(ProactiveSourceTone.GENERIC, ProactiveVisuals.sourceTone("短信", "com.android.mms"))
        assertEquals(ProactiveSourceTone.GENERIC, ProactiveVisuals.sourceTone("", ""))
    }

    @Test
    fun attachmentNameStripsPrefixesAndGenericHints() {
        assertEquals("微积分-第3章.txt", ProactiveVisuals.attachmentName("已关联课件：微积分-第3章.txt"))
        assertEquals("notes.md", ProactiveVisuals.attachmentName("可打开文件: notes.md"))
        assertEquals("", ProactiveVisuals.attachmentName("可一键写入系统日历"))
        assertEquals("", ProactiveVisuals.attachmentName("可归档"))
        assertEquals("", ProactiveVisuals.attachmentName("静默巡检"))
        assertEquals("", ProactiveVisuals.attachmentName(""))
        assertEquals("高等数学-第3章中值定理.txt", ProactiveVisuals.attachmentName("高等数学-第3章中值定理.txt"))
        assertEquals(48, ProactiveVisuals.attachmentName("已关联：" + "a".repeat(80)).length)
    }

    @Test
    fun deadlineChipFormatsUrgentAndDatedDeadlines() {
        val fact = proposal(
            source = SignalSource.CALENDAR,
            title = "高等数学课",
            summary = "今天 10:30 开始",
            situation = "将在 30 分钟后开始 · 地点：教三 201",
        )
        val soon = ProactiveVisuals.deadlineChip(fact, "30 分钟后开始", now)!!
        assertEquals("⏰ 30分钟后开始", soon.label)
        assertTrue(soon.urgent)
        assertEquals(now.plusMinutes(30).toInstant().toEpochMilli(), soon.atMillis)

        val homework = proposal()
        val dated = ProactiveVisuals.deadlineChip(homework, "记得交作业", now)!!
        assertEquals("⏰ 12月30日 21:00 截止", dated.label)
        assertFalse(dated.urgent)

        val twoHours = ProactiveVisuals.deadlineChip(proposal(summary = "今天 12:00 截止"), "", now)!!
        assertEquals("⏰ 2小时后截止", twoHours.label)
        assertTrue(twoHours.urgent)

        val ninety = ProactiveVisuals.deadlineChip(proposal(summary = "今天 11:30 截止"), "", now)!!
        assertEquals("⏰ 90分钟后截止", ninety.label)
    }

    @Test
    fun deadlineChipIsNullWithoutDeadlineOrWhenPast() {
        assertNull(ProactiveVisuals.deadlineChip(null, "今天天气不错", now))
        assertNull(ProactiveVisuals.deadlineChip(proposal(summary = "没有时间"), "普通聊天", now))
        assertNull(ProactiveVisuals.deadlineChip(proposal(summary = "12月19日 21:00 截止"), "", now))
    }

    @Test
    fun urgencyFollowsTwelveHourAndThreeDayLadders() {
        assertEquals(
            ProactiveUrgency.URGENT,
            ProactiveVisuals.urgency(proposal(summary = "今天 20:00 截止"), "", now),
        )
        assertEquals(
            ProactiveUrgency.SOON,
            ProactiveVisuals.urgency(proposal(summary = "12月22日 20:00 截止"), "", now),
        )
        assertEquals(
            ProactiveUrgency.NONE,
            ProactiveVisuals.urgency(proposal(summary = "12月30日 21:00 截止"), "", now),
        )
        assertEquals(ProactiveUrgency.NONE, ProactiveVisuals.urgency(null, "普通聊天回复", now))
    }

    @Test
    fun urgencyWordsEscalateLinkedRemindersOnly() {
        val urgent = proposal(
            summary = "紧急通知，马上处理",
            title = "紧急班会通知",
        )
        assertEquals(ProactiveUrgency.URGENT, ProactiveVisuals.urgency(urgent, "", now))
        assertEquals(ProactiveUrgency.NONE, ProactiveVisuals.urgency(null, "这条消息里写着紧急但不是提醒", now))
    }
}
