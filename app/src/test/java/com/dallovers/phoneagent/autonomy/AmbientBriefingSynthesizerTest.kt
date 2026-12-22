package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientBriefingSynthesizerTest {
    private val profile = OwnerMemoryProfile(courses = listOf("高等数学"))

    private fun sig(
        app: String,
        title: String,
        content: String = "",
        source: SignalSource = SignalSource.NOTIFICATION,
        dedup: String = "$app|$title",
    ) = ProactiveSignal(source = source, sourceApp = app, title = title, content = content, dedupKey = dedup)

    @Test
    fun emptySignalsReturnEmptyBriefing() {
        val briefing = AmbientBriefingSynthesizer().synthesize(emptyList(), profile = profile)
        assertTrue(briefing.focusProposals.isEmpty())
        assertTrue(briefing.digestGroups.isEmpty())
        assertTrue(briefing.briefingChatSeed.isEmpty())
    }

    @Test
    fun sameAppSameTopicFiveSignalsCollapseToOneFocus() {
        val signals = (1..5).map { sig("学习通", "高数作业讨论", "第$it 条讨论，今天截止") }
        val briefing = AmbientBriefingSynthesizer().synthesize(signals, profile = profile)
        assertEquals(1, briefing.focusProposals.size)
        assertTrue(briefing.focusProposals[0].title.contains("作业"))
    }

    @Test
    fun focusIsCappedAtMaxFocus() {
        val signals = listOf(
            sig("学习通", "高数作业今天截止", "今天 23:00 提交"),
            sig("教务", "考试安排明天", "明天考试"),
            sig("微信群", "会议通知", "下午开会"),
            sig("邮件", "快递到了", "取件码"),
            sig("日历", "生日提醒", "后天"),
        )
        val briefing = AmbientBriefingSynthesizer(maxFocus = 2).synthesize(signals, profile = profile)
        assertTrue("focus must be <= 2, got ${briefing.focusProposals.size}", briefing.focusProposals.size <= 2)
    }

    @Test
    fun digestGroupsAggregateByAppAndNeverBecomeCards() {
        val signals = listOf(
            sig("快递App", "快递已到", "取件码1234"),
            sig("快递App", "快递派送中", "派送中"),
            sig("微信群", "群消息1", "闲聊"),
            sig("微信群", "群消息2", "闲聊"),
        )
        val briefing = AmbientBriefingSynthesizer().synthesize(signals, profile = profile)
        assertTrue("digest groups should exist", briefing.digestGroups.isNotEmpty())
        assertTrue(briefing.digestGroups.any { it.label.contains("快递") && it.count == 2 })
        assertTrue(briefing.briefingChatSeed.contains("归档动态"))
    }

    @Test
    fun briefingChatSeedMentionsCountsAndAskablePrompt() {
        val signals = listOf(sig("学习通", "高数作业今天截止", "今天 23:00 提交"))
        val briefing = AmbientBriefingSynthesizer().synthesize(signals, profile = profile)
        assertTrue(briefing.briefingChatSeed.contains("共 1 条信号"))
        assertTrue(briefing.briefingChatSeed.contains("哪个最急"))
    }

    @Test
    fun ingestBatchIsAliasOfSynthesize() {
        val signals = listOf(sig("学习通", "高数作业今天截止", "今天 23:00 提交"))
        val a = AmbientBriefingSynthesizer().ingestBatch(signals, profile)
        val b = AmbientBriefingSynthesizer().synthesize(signals, profile = profile)
        assertEquals(a.focusProposals.size, b.focusProposals.size)
        assertEquals(a.digestGroups.size, b.digestGroups.size)
    }

    @Test
    fun noiseSignalsAreIgnoredNotCardified() {
        val signals = listOf(sig("广告推送", "限时秒杀", "促销广告"))
        val briefing = AmbientBriefingSynthesizer().synthesize(signals, profile = profile)
        assertTrue(briefing.focusProposals.isEmpty())
        assertTrue(briefing.digestGroups.isEmpty())
    }

    @Test
    fun totalSignalsCountsBothFocusAndDigest() {
        val signals = listOf(
            sig("学习通", "高数作业今天截止", "今天提交"),
            sig("快递App", "快递到了", "取件"),
            sig("快递App", "派送中", "派送"),
        )
        val briefing = AmbientBriefingSynthesizer().synthesize(signals, profile = profile)
        assertEquals(signals.size, briefing.totalSignals)
    }
}
