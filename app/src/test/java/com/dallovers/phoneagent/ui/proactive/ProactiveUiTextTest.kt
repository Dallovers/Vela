package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveUiTextTest {
    private val proposal = ProactiveProposal(
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通",
        title = "作业提醒",
        summary = "学习通发来作业提醒",
        recommendedPrompt = "帮我理一理",
        situation = "学习通提醒你实验三明晚截止",
        conversationSeed = "学习通：实验三 12月25日 23:59 截止",
        contextSummary = "上下文",
    )

    @Test
    fun chatMessageCarriesContextAndOwnerIdea() {
        val message = proactiveChatMessage(proposal, " 我想先确认截止时间 ")
        assertTrue(message.startsWith("我想先确认截止时间\n\n"))
        assertTrue(message.contains("【背景】学习通提醒你实验三明晚截止"))
        assertTrue(message.contains("【原始线索】学习通：实验三 12月25日 23:59 截止"))
        assertTrue(message.contains("【来源】学习通"))
    }

    @Test
    fun chatMessageFallsBackWhenIdeaOrSeedMissing() {
        val bare = proposal.copy(situation = "", conversationSeed = "", contextSummary = "只有上下文")
        val message = proactiveChatMessage(bare, "")
        assertTrue(message.startsWith("我想聊聊这件事。\n\n"))
        assertTrue(message.contains("【背景】作业提醒"))
        assertTrue(message.contains("【原始线索】只有上下文"))
    }

    @Test
    fun chatMessageCapsLongSeed() {
        val long = proposal.copy(conversationSeed = "很长".repeat(600))
        val message = proactiveChatMessage(long, "看看")
        assertTrue(message.contains("【原始线索】" + "很长".repeat(300)))
        assertTrue(message.length < 800)
    }

    @Test
    fun relativeTimeBuckets() {
        val now = 1_800_000_000_000L
        assertEquals("刚刚", relativeTime(now - 10_000L, now))
        assertEquals("12 分钟前", relativeTime(now - 12 * 60_000L, now))
        assertEquals("3 小时前", relativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2 天前", relativeTime(now - 2 * 86_400_000L, now))
        assertEquals("刚刚", relativeTime(now + 5_000L, now))
    }
}
