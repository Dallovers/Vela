package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ScreenshotTextClassifierTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    @Test
    fun classifiesPosterWithDeadlineSignupAndLink() {
        val ocr = buildString {
            appendLine("校园歌手大赛")
            appendLine("报名截止：12月25日 23:59")
            appendLine("报名链接：https://example.com/signup")
            appendLine("主办：校团委")
        }
        val clue = ScreenshotTextClassifier.classify(ocr, now)
        assertNotNull(clue)
        val value = clue!!
        assertTrue(value.kinds.contains(ClueKind.SIGNUP))
        assertTrue(value.kinds.contains(ClueKind.DEADLINE))
        assertEquals("12月25日 23:59", value.deadline!!.dateLabel)
        assertEquals("https://example.com/signup", value.link)
        assertEquals("校园歌手大赛", value.title)
        assertTrue(value.signalContent().contains("线索："))
        assertTrue(value.signalContent().contains("截止：12月25日 23:59"))
        assertTrue(value.signalContent().contains("链接：https://example.com/signup"))

        val draft = value.calendarDraft()
        assertNotNull(draft)
        assertEquals(value.deadline!!.atMillis, draft!!.startAtMillis)
    }

    @Test
    fun classifiesMeetingScreenshotWithRelativeTime() {
        val clue = ScreenshotTextClassifier.classify(
            "班会通知\n明天 19:00 教学楼 A101\n请准时参加",
            now,
        )!!
        assertTrue(clue.kinds.contains(ClueKind.MEETING))
        assertNotNull(clue.deadline)
        assertTrue(clue.signalContent().contains("会议"))
        assertNull(clue.link)
    }

    @Test
    fun ignoresScreenshotsWithoutClues() {
        assertNull(ScreenshotTextClassifier.classify("今天的晚霞真好看", now))
        assertNull(ScreenshotTextClassifier.classify("ab", now))
        assertNull(ScreenshotTextClassifier.classify("   \n  \n ", now))
    }

    @Test
    fun linkOnlyScreenshotStillProducesClueWithKind() {
        val clue = ScreenshotTextClassifier.classify("扫码查看 https://vela.example.com/demo", now)!!
        assertTrue(clue.kinds.contains(ClueKind.LINK))
        assertEquals("https://vela.example.com/demo", clue.link)
        assertNull(clue.deadline)
        assertNull(clue.calendarDraft())
    }

    @Test
    fun dedupKeyIsStableAcrossWhitespaceAndRescans() {
        val first = ScreenshotTextClassifier.classify("报名截止：12月25日 23:59\n链接：https://example.com/a", now)!!
        val second = ScreenshotTextClassifier.classify("报名截止：12月25日   23:59\n\n链接：https://example.com/a", now)!!
        assertEquals(first.dedupKey, second.dedupKey)
        val different = ScreenshotTextClassifier.classify("报名截止：12月26日 23:59\n链接：https://example.com/a", now)!!
        assertFalse(first.dedupKey == different.dedupKey)
        assertEquals(64, first.dedupKey.length)
    }

    @Test
    fun longOcrTextIsBounded() {
        val longText = "报名截止：12月25日 23:59\n" + "说明文字".repeat(2000)
        val clue = ScreenshotTextClassifier.classify(longText, now)!!
        assertTrue(clue.excerpt.length <= 180)
    }

    @Test
    fun ignoresVelaOwnUiScreenshots() {
        val selfUi = "主动中心\n副屏已就绪 · Shizuku 无线虚拟副屏\n待你确认 2\n可以代写作业吗\n副屏查看并整理"
        assertNull(ScreenshotTextClassifier.classify(selfUi, now))
    }

    @Test
    fun dropsScreenshotsOfVelaOwnUi() {
        val proactivePage = buildString {
            appendLine("主动中心")
            appendLine("今日轻量简报")
            appendLine("过去 3 小时帮你留意了 4 条动态，有 1 件事值得你现在看一眼")
            appendLine("此刻焦点")
            appendLine("副屏通道就绪（Shizuku）")
            appendLine("加个提醒")
            appendLine("报名截止：12月25日 23:59")
        }
        assertTrue(ScreenshotTextClassifier.isVelaOwnUi(proactivePage))
        assertNull(ScreenshotTextClassifier.classify(proactivePage, now))
        assertNull(ScreenshotTextClassifier.classify("文件与记忆\n全部功能\n运行记录", now))
        assertTrue(ScreenshotTextClassifier.isVelaOwnUi("看板\nVela 主动中心"))
        assertFalse(ScreenshotTextClassifier.isVelaOwnUi("校园歌手大赛\n报名截止：12月25日 23:59"))
        assertFalse(ScreenshotTextClassifier.isVelaOwnUi(""))
        // A normal poster that merely mentions the app name is still classified.
        assertNotNull(ScreenshotTextClassifier.classify("Vela 社团招新\n报名截止：12月25日 23:59", now))
    }
}
