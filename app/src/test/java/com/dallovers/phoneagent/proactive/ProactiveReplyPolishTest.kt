package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression fixtures for proactive chat replies: the model is asked to summarise messages
 * from one sender, and if it still answers with a per-message timeline the polish pass folds
 * those bullets into one sentence. Legitimate bullet lists must stay untouched.
 */
class ProactiveReplyPolishTest {
    private data class Fixture(val name: String, val raw: String, val expected: String)

    private val fixtures = listOf(
        Fixture(
            name = "quoted timeline after a lead-in",
            raw = "从通知记录里只能看到两条，都是贺曹平发的：\n" +
                "• 11:10「有没有什么论文去AI化的软件」\n" +
                "• 11:22 一个动画表情",
            expected = "从通知记录里只能看到两条，都是贺曹平发的：有没有什么论文去AI化的软件；一个动画表情。",
        ),
        Fixture(
            name = "unquoted timeline with message lead-in",
            raw = "贺曹平发了这些：\n" +
                "- 下午2:30 有没有论文去AI化的软件\n" +
                "- 下午2:31 一个动画表情",
            expected = "贺曹平发了这些：有没有论文去AI化的软件；一个动画表情。",
        ),
        Fixture(
            name = "blank lines between bullets are folded too",
            raw = "他今天发了好几条消息：\n\n" +
                "• 09:05「在吗」\n\n" +
                "• 09:06「帮我带份饭」\n\n" +
                "• 09:07「谢谢」",
            expected = "他今天发了好几条消息：在吗；帮我带份饭；谢谢。",
        ),
        Fixture(
            name = "full-width colon and middle dot bullet",
            raw = "微信里来了两条通知：\n" +
                "· 11：10「作业提醒」\n" +
                "· 11：20「社团招新」",
            expected = "微信里来了两条通知：作业提醒；社团招新。",
        ),
        Fixture(
            name = "agenda bullets are not mistaken for messages",
            raw = "今天安排：\n• 09:00 开会\n• 14:00 面试",
            expected = "今天安排：\n• 09:00 开会\n• 14:00 面试",
        ),
        Fixture(
            name = "independent advice bullets stay untouched",
            raw = "给你几个建议：\n• 记得带书\n• 早点睡",
            expected = "给你几个建议：\n• 记得带书\n• 早点睡",
        ),
        Fixture(
            name = "a single timeline bullet is left alone",
            raw = "他发了一条消息：\n• 11:10「在吗」",
            expected = "他发了一条消息：\n• 11:10「在吗」",
        ),
        Fixture(
            name = "already summarised reply is unchanged",
            raw = "贺曹平发了两条消息：先问有没有论文去 AI 化的软件，后面还跟了个表情。",
            expected = "贺曹平发了两条消息：先问有没有论文去 AI 化的软件，后面还跟了个表情。",
        ),
    )

    @Test
    fun timelineFixturesMatchGoldenSummaries() {
        fixtures.forEach { fixture ->
            assertEquals(fixture.name, fixture.expected, ProactiveReplyPolish.polish(fixture.raw))
        }
    }

    @Test
    fun crlfRepliesKeepTheirLineBreaks() {
        val raw = "都是贺曹平发的消息：\r\n• 11:10「有没有什么论文去AI化的软件」\r\n• 11:22 一个动画表情"
        assertEquals(
            "都是贺曹平发的消息：有没有什么论文去AI化的软件；一个动画表情。",
            ProactiveReplyPolish.polish(raw),
        )
    }

    @Test
    fun blankRepliesStayBlank() {
        assertEquals("", ProactiveReplyPolish.polish(""))
        assertEquals("   ", ProactiveReplyPolish.polish("   "))
    }
}
