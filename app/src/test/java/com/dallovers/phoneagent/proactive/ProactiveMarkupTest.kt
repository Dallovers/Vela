package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveMarkupTest {
    @Test
    fun parsesBoldSpan() {
        val lines = ProactiveMarkup.parse("**重点**：记得交作业")
        assertEquals(1, lines.size)
        val spans = lines[0].spans
        assertEquals(2, spans.size)
        assertTrue(spans[0].bold)
        assertEquals("重点", spans[0].text)
        assertFalse(spans[1].bold)
        assertEquals("：记得交作业", spans[1].text)
        assertEquals("重点：记得交作业", lines[0].plainText)
    }

    @Test
    fun unclosedBoldMarkerIsKeptLiterally() {
        val lines = ProactiveMarkup.parse("**还没闭合的加粗")
        assertEquals(1, lines.size)
        assertEquals("**还没闭合的加粗", lines[0].plainText)
        assertTrue(lines[0].spans.none { it.bold })
    }

    @Test
    fun parsesInlineCodeAndHighlightedFileName() {
        val code = ProactiveMarkup.parse("运行 `val x = 1` 即可")
        val codeSpan = code[0].spans.first { it.code }
        assertEquals("val x = 1", codeSpan.text)
        assertFalse(codeSpan.file)

        val file = ProactiveMarkup.parse("看下 `notes.md` 里的内容")
        val quotedFile = file[0].spans.first { it.code }
        assertEquals("notes.md", quotedFile.text)
        assertTrue(quotedFile.file)

        val bare = ProactiveMarkup.parse("记得看 高等数学-第3章.txt 哦")
        val fileSpan = bare[0].spans.single { it.file }
        assertEquals("高等数学-第3章.txt", fileSpan.text)
        assertFalse(fileSpan.code)
    }

    @Test
    fun unclosedBacktickIsKeptLiterally() {
        val lines = ProactiveMarkup.parse("这里有个 ` 孤立的反引号")
        assertEquals("这里有个 ` 孤立的反引号", lines[0].plainText)
        assertTrue(lines[0].spans.none { it.code })
    }

    @Test
    fun parsesBulletLinesAndSkipsBlankLines() {
        val lines = ProactiveMarkup.parse("要点：\n\n• 第一条 **加粗**\n- 第二条\n* 第三条\n普通一行")
        assertEquals(5, lines.size)
        assertFalse(lines[0].bullet)
        assertTrue(lines[1].bullet)
        assertEquals("第一条 加粗", lines[1].plainText)
        assertTrue(lines[1].spans.any { it.bold && it.text == "加粗" })
        assertTrue(lines[2].bullet)
        assertEquals("第二条", lines[2].plainText)
        assertTrue(lines[3].bullet)
        assertEquals("第三条", lines[3].plainText)
        assertFalse(lines[4].bullet)
    }

    @Test
    fun boldCanWrapFileNames() {
        val lines = ProactiveMarkup.parse("**重点看 `作业.txt` 和 实验报告.pdf**")
        assertEquals(1, lines.size)
        val spans = lines[0].spans
        assertTrue(spans.all { it.bold })
        assertTrue(spans.any { it.code && it.file && it.text == "作业.txt" })
        assertTrue(spans.any { it.file && !it.code && it.text == "实验报告.pdf" })
        assertEquals("重点看 作业.txt 和 实验报告.pdf", lines[0].plainText)
    }

    @Test
    fun plainFlattensMarkupAndBullets() {
        val text = "**明日 21:00 截止**\n• 先交 `高等数学.txt`\n- 再复习讲义"
        assertEquals("明日 21:00 截止\n• 先交 高等数学.txt\n• 再复习讲义", ProactiveMarkup.plain(text))
    }

    @Test
    fun plainTextMatchesOriginalForPlainInput() {
        val text = "就是一段没有任何标记的普通聊天回复，包含数字 12:30 和英文 DDL。"
        val lines = ProactiveMarkup.parse(text)
        assertEquals(1, lines.size)
        assertEquals(text, lines[0].plainText)
        assertEquals(text, ProactiveMarkup.plain(text))
    }
}
