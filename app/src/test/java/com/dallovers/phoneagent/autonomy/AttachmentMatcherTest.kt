package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentMatcherTest {
    private fun index() = StaticAttachmentIndex(
        listOf(
            IndexedAttachment("高等数学第3章课件.pdf", "第三章 极限与连续"),
            IndexedAttachment("数据结构复习.pptx", "树与二叉树"),
        ),
    )

    @Test
    fun matchesCourseNameInFilename() {
        val result = AttachmentMatcher(index()).match(listOf("高等数学", "作业"))
        assertTrue(result.hasMatch)
        assertEquals("高等数学第3章课件.pdf", result.matchedNames.first())
        assertTrue(result.hint.contains("高等数学第3章课件.pdf"))
    }

    @Test
    fun matchesKeywordInExtractedBody() {
        val result = AttachmentMatcher(index()).match(listOf("二叉树"))
        assertTrue(result.hasMatch)
        assertEquals("数据结构复习.pptx", result.matchedNames.first())
    }

    @Test
    fun genericAndTooShortKeywordsAreIgnored() {
        val matcher = AttachmentMatcher(index())
        assertFalse(matcher.match(listOf("作业", "通知")).hasMatch)
        assertFalse(matcher.match(listOf("高")).hasMatch)
        assertFalse(matcher.match(emptyList()).hasMatch)
    }

    @Test
    fun maxResultsLimitsHintLength() {
        val result = AttachmentMatcher(index()).match(listOf("高等数学", "数据结构"), maxResults = 1)
        assertEquals(1, result.matchedNames.size)
    }

    @Test
    fun emptyIndexNeverHallucinatesAttachments() {
        assertFalse(AttachmentMatcher(EmptyAttachmentIndex).match(listOf("高等数学")).hasMatch)
    }

    @Test
    fun matchesFilenameSegmentsInsideLongChineseSignalTitle() {
        val sample = StaticAttachmentIndex(
            listOf(
                IndexedAttachment("高等数学-第3章中值定理.pdf", "中值定理 讲义"),
                IndexedAttachment("英语演讲稿.docx", "演讲"),
            )
        )
        val result = AttachmentMatcher(sample).match(listOf("高等数学中值定理作业通知"))
        assertTrue(result.hasMatch)
        assertEquals(listOf("高等数学-第3章中值定理.pdf"), result.matchedNames)
    }

    @Test
    fun doesNotFalseMatchPartialCjkNgramsLikeXuexiOrChapterNumber() {
        val sample = StaticAttachmentIndex(
            listOf(
                IndexedAttachment("机器学习.pdf", "线性回归与梯度下降"),
                IndexedAttachment("数据结构-第3章树.pptx", "二叉树遍历"),
            )
        )
        assertFalse(AttachmentMatcher(sample).match(listOf("学习通课程公告", "学习通知：考试通知")).hasMatch)
        assertFalse(AttachmentMatcher(sample).match(listOf("请完成第3章微分中值定理作业")).hasMatch)
    }
}
