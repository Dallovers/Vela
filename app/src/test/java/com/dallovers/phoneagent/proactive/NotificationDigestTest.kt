package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDigestTest {
    @Test
    fun foldsMessagingStyleMessagesIntoOneContext() {
        val body = NotificationDigest.composeBody(
            text = "第三条：明早八点集合",
            messages = listOf(
                NotificationMessageLine(sender = "张三", text = "作业写完了吗", timestamp = 100L),
                NotificationMessageLine(sender = "李四", text = "明天要交实验报告", timestamp = 200L),
                NotificationMessageLine(sender = "张三", text = "第三条：明早八点集合", timestamp = 300L),
            ),
        )
        val lines = body.split("\n")
        assertEquals(
            listOf("张三：作业写完了吗", "李四：明天要交实验报告", "张三：第三条：明早八点集合"),
            lines,
        )
        // EXTRA_TEXT duplicates the newest folded line and is not repeated.
        assertEquals(1, body.split("第三条：明早八点集合").size - 1)
    }

    @Test
    fun keepsFlatExtrasButDropsRepeats() {
        val body = NotificationDigest.composeBody(
            text = "王五：收到",
            bigText = "3 条新消息",
            subText = "群聊",
            textLines = listOf("王五：收到", "赵六：好的", "群聊"),
            messages = listOf(
                NotificationMessageLine(sender = "王五", text = "收到"),
                NotificationMessageLine(sender = "", text = "赵六：好的"),
            ),
        )
        assertEquals(
            listOf("王五：收到", "赵六：好的", "3 条新消息", "群聊"),
            body.split("\n"),
        )
    }

    @Test
    fun ignoresBlankMessagesAndCapsAtFourThousandChars() {
        val empty = NotificationDigest.composeBody(
            text = "  ",
            messages = listOf(NotificationMessageLine("张三", "   ")),
        )
        assertEquals("", empty)

        val long = (1..600).joinToString("\n") { "第${it}条：" + "内容".repeat(10) }
        val body = NotificationDigest.composeBody(messages = listOf(NotificationMessageLine("张三", long)))
        assertEquals(NotificationDigest.MAX_CHARS, body.length)
        assertTrue(body.startsWith("张三：第1条："))
    }

    @Test
    fun plainTextWithoutMessagesStillWorks() {
        val body = NotificationDigest.composeBody(
            text = "正文",
            bigText = "展开的长正文",
            textLines = listOf("第一行", "第二行"),
        )
        assertFalse(body.isBlank())
        assertEquals("正文\n展开的长正文\n第一行\n第二行", body)
    }
}
