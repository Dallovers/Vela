package com.dallovers.phoneagent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTableLayoutTest {

    @Test
    fun baseColumnWidthFollowsLongestCellLength() {
        assertEquals(84f, MarkdownTableLayout.columnWidthDp(2, 1f), 0.01f)
        assertEquals(84f, MarkdownTableLayout.columnWidthDp(6, 1f), 0.01f)
        assertEquals(132f, MarkdownTableLayout.columnWidthDp(7, 1f), 0.01f)
        assertEquals(132f, MarkdownTableLayout.columnWidthDp(14, 1f), 0.01f)
        assertEquals(188f, MarkdownTableLayout.columnWidthDp(15, 1f), 0.01f)
        assertEquals(188f, MarkdownTableLayout.columnWidthDp(26, 1f), 0.01f)
        assertEquals(240f, MarkdownTableLayout.columnWidthDp(27, 1f), 0.01f)
        assertEquals(240f, MarkdownTableLayout.columnWidthDp(200, 1f), 0.01f)
    }

    @Test
    fun columnWidthGrowsWithFontScaleWithinClampRange() {
        assertEquals(132f, MarkdownTableLayout.columnWidthDp(10, 0.85f), 0.01f)
        assertEquals(178.2f, MarkdownTableLayout.columnWidthDp(10, 1.35f), 0.01f)
        assertEquals(231f, MarkdownTableLayout.columnWidthDp(10, 1.75f), 0.01f)
        assertEquals(231f, MarkdownTableLayout.columnWidthDp(10, 2.4f), 0.01f)
        assertTrue(
            MarkdownTableLayout.columnWidthDp(20, 1.3f) > MarkdownTableLayout.columnWidthDp(20, 1f)
        )
    }
}
