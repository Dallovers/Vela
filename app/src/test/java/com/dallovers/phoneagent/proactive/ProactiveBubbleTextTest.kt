package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.ui.proactive.proactiveBodyDuplicatesDryGoods
import com.dallovers.phoneagent.ui.proactive.proactiveBubbleBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9: proactive card copy de-duplication — the bold L2 headline should not be
 * repeated as a「标题」prefix in the L4 body, and a body identical to the raw
 * dry-goods excerpt should not be rendered twice.
 */
class ProactiveBubbleTextTest {

    @Test
    fun stripsRepeatedBracketHeadlineAndSeparator() {
        val headline = "关于图书馆闭馆的通知"
        val raw = "「关于图书馆闭馆的通知」核心摘要：本周六 18:00 起闭馆维护。"
        assertEquals("核心摘要：本周六 18:00 起闭馆维护。", proactiveBubbleBody(headline, raw))
    }

    @Test
    fun stripsHalfWidthColonAndLeadingSpaces() {
        val headline = "快递到柜"
        assertEquals("已到驿站，请尽快取件。", proactiveBubbleBody(headline, "「快递到柜」:  已到驿站，请尽快取件。"))
    }

    @Test
    fun keepsTextWithoutHeadlinePrefix() {
        assertEquals("今晚的事都收尾好了，早点休息，晚安。", proactiveBubbleBody("晚安收尾", "今晚的事都收尾好了，早点休息，晚安。"))
        assertEquals("没有标题的正文", proactiveBubbleBody("", "没有标题的正文"))
    }

    @Test
    fun keepsRawWhenOnlyPrefixWasPresent() {
        val headline = "只有标题"
        assertEquals("「只有标题」", proactiveBubbleBody(headline, "「只有标题」"))
    }

    @Test
    fun detectsBodyThatIsOnlyDryGoodsEcho() {
        assertTrue(
            proactiveBodyDuplicatesDryGoods(
                "同学们马上就开始发红包了，抢红包最少的叔叔免费送板栗饼",
                "同学们马上就开始发红包了，抢红包最少的叔叔免费送板栗饼。",
            ),
        )
    }

    @Test
    fun doesNotFlagBodyThatAddsSummaryOverDryGoods() {
        assertFalse(
            proactiveBodyDuplicatesDryGoods(
                "群里通知：今晚 22:11 开始发红包，手慢无。",
                "同学们马上就开始发红包了，抢红包最少的叔叔免费送板栗饼",
            ),
        )
    }

    @Test
    fun handlesMissingOrBlankDryGoods() {
        assertFalse(proactiveBodyDuplicatesDryGoods("任意正文", null))
        assertFalse(proactiveBodyDuplicatesDryGoods("任意正文", "   "))
        assertFalse(proactiveBodyDuplicatesDryGoods("  ", "任意摘录"))
    }
}
