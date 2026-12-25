package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun phoneOperationIntentMatchesImperativeSendRequests() {
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("你帮我发"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我发消息给张敬哲说高数作业一点没写"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("给张敬哲发条微信"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我回他：我马上到"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我把这段话发给张敬哲"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("在微信里跟张敬哲说一声我不去了"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我打开学习通签到"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我在 QQ 里签到"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我打电话给张敬哲"))
    }

    @Test
    fun phoneOperationIntentIgnoresChatFileAndCalendarRequests() {
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("帮我看看 workspace 里有什么文件"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("打开 workspace/作业.txt"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("帮我理一下今天要做的事"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("你能帮我发微信吗？"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("帮我把这条记到日历"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("接下来有什么日程"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("   "))
    }

    @Test
    fun phoneOperationIntentMatchesSpokenDelegationAndLookups() {
        // Spoken orders that used to slip through to the pure chat model.
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("好的你去办吧"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("好，你去学习通帮我看看"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("去学习通看看有没有作业"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("去群里看下刚发了啥"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我查下美团订单"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("帮我查一下快递"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("你帮我查一下快递"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("去打开设置看看 Wi-Fi"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("你去看看"))
        assertTrue(ProactiveChatIntents.wantsPhoneOperation("那你去操作一下吧"))
    }

    @Test
    fun phoneOperationIntentDoesNotMistakeCasualPlansForCommands() {
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("今天下午去图书馆看看书"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("周末去公园看看吧"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("我去教学楼下拿个外卖"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("帮我看看这个句子翻译得对不对"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("去去年那件事我怎么处理的"))
        assertFalse(ProactiveChatIntents.wantsPhoneOperation("明天会不会下雨吗？"))
    }

    @Test
    fun phoneContextKeepsLatestTurnsWithSpeakers() {
        val messages = listOf(
            ProactiveChatMessage(role = "assistant", text = "好的，**草稿**：高数作业一点没写", timestamp = 2),
            ProactiveChatMessage(role = "user", text = "   ", timestamp = 3),
            ProactiveChatMessage(role = "user", text = "给张敬哲发消息", timestamp = 4),
        )
        assertEquals(
            "Vela：好的，草稿：高数作业一点没写\n主人：给张敬哲发消息",
            formatPhoneContext(messages),
        )
        assertEquals("", formatPhoneContext(emptyList()))
    }

    @Test
    fun phoneContextCapsMessagesAndTotalLength() {
        val many = (1..12).map {
            ProactiveChatMessage(
                role = if (it % 2 == 0) "assistant" else "user",
                text = "第 $it 条消息",
                timestamp = it.toLong(),
            )
        }
        val context = formatPhoneContext(many)
        assertFalse(context.contains("第 4 条消息"))
        assertTrue(context.contains("主人：第 11 条消息"))
        assertTrue(context.contains("Vela：第 12 条消息"))

        val long = (1..6).map {
            ProactiveChatMessage(role = "assistant", text = "长".repeat(400), timestamp = it.toLong())
        }
        assertTrue(formatPhoneContext(long, maxTotalChars = 300).length <= 300)
    }

    @Test
    fun testNotificationOutcomesExplainRealReason() {
        assertEquals("已发送测试通知", testNotificationOutcomeMessage("posted"))
        assertTrue(testNotificationOutcomeMessage("permission_denied").contains("权限"))
        assertTrue(testNotificationOutcomeMessage("notifications_disabled").contains("总开关"))
        assertTrue(testNotificationOutcomeMessage("channel_disabled").contains("静音"))
        assertTrue(testNotificationOutcomeMessage("weird").contains("weird"))
        assertTrue(testNotificationFailureNeedsSettings("permission_denied"))
        assertTrue(testNotificationFailureNeedsSettings("notifications_disabled"))
        assertTrue(testNotificationFailureNeedsSettings("channel_disabled"))
        assertFalse(testNotificationFailureNeedsSettings("posted"))
        assertFalse(testNotificationFailureNeedsSettings("no_handler"))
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
