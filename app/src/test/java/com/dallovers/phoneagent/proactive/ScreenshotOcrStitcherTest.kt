package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotOcrStitcherTest {
    @Test
    fun normalScreenshotIsNotTiled() {
        assertFalse(ScreenshotOcrStitcher.needsTiling(2400))
        assertFalse(ScreenshotOcrStitcher.needsTiling(1600))
        assertEquals(listOf(0 until 2400), ScreenshotOcrStitcher.tileRanges(2400))
        assertTrue(ScreenshotOcrStitcher.needsTiling(2401))
    }

    @Test
    fun longScreenshotTilesCoverEverythingWithOverlap() {
        val height = 9000
        val ranges = ScreenshotOcrStitcher.tileRanges(height)
        assertEquals(0, ranges.first().first)
        assertEquals(height - 1, ranges.last().last)
        assertTrue(ranges.all { it.last - it.first + 1 <= ScreenshotOcrStitcher.TILE_HEIGHT })
        ranges.zipWithNext().forEach { (a, b) ->
            val overlap = a.last - b.first + 1
            assertEquals(ScreenshotOcrStitcher.TILE_OVERLAP, overlap)
            // No gap between consecutive tiles.
            assertEquals(a.last + 1, b.first + overlap)
        }
        // Every pixel belongs to at least one tile.
        val covered = BooleanArray(height)
        ranges.forEach { r -> for (i in r) covered[i] = true }
        assertTrue(covered.all { it })
    }

    @Test
    fun tinyLastSliceIsStillCovered() {
        val height = 4500
        val ranges = ScreenshotOcrStitcher.tileRanges(height)
        assertEquals(height - 1, ranges.last().last)
        assertTrue(ranges.all { it.first >= 0 && it.last < height })
        ranges.forEach { assertTrue(it.last - it.first + 1 in 1..ScreenshotOcrStitcher.TILE_HEIGHT) }
    }

    @Test
    fun emptyOrDegenerateHeightsAreSafe() {
        assertTrue(ScreenshotOcrStitcher.tileRanges(0).isEmpty())
        assertTrue(ScreenshotOcrStitcher.tileRanges(-10).isEmpty())
        assertEquals(listOf(0 until 3000), ScreenshotOcrStitcher.tileRanges(3000, tileHeight = 100, overlap = 100))
    }

    @Test
    fun blocksAndLinesAreRebuiltByTopThenLeft() {
        val blocks = listOf(
            OcrBlockBox(
                listOf(
                    OcrLineBox("第二行", top = 300, left = 40),
                    OcrLineBox("第一行", top = 180, left = 40),
                ),
            ),
            OcrBlockBox(
                listOf(
                    OcrLineBox("右下角", top = 500, left = 420),
                    OcrLineBox("左下角", top = 500, left = 40),
                ),
            ),
            OcrBlockBox(
                listOf(
                    OcrLineBox("标题", top = 40, left = 60),
                    OcrLineBox("", top = 10, left = 0),
                ),
            ),
        )
        assertEquals(
            "标题\n第一行\n第二行\n左下角\n右下角",
            ScreenshotOcrStitcher.composeBlocks(blocks),
        )
    }

    @Test
    fun blocksOnTheSameRowSortByLeft() {
        val blocks = listOf(
            OcrBlockBox(listOf(OcrLineBox("右边", top = 100, left = 500))),
            OcrBlockBox(listOf(OcrLineBox("左边", top = 100, left = 20))),
        )
        assertEquals("左边\n右边", ScreenshotOcrStitcher.composeBlocks(blocks))
    }

    @Test
    fun stitchDropsOverlapLinesBetweenTiles() {
        val tile1 = "活动通知\n报名截止：12月25日 23:59\n报名链接：https://example.com/signup"
        val tile2 = "报名截止：12月25日 23:59\n报名链接：https://example.com/signup\n主办：校团委\n地点：大礼堂"
        val merged = ScreenshotOcrStitcher.stitch(listOf(tile1, tile2))
        assertEquals(
            "活动通知\n报名截止：12月25日 23:59\n报名链接：https://example.com/signup\n主办：校团委\n地点：大礼堂",
            merged,
        )
        assertEquals(1, Regex("报名截止").findAll(merged).count())
    }

    @Test
    fun stitchToleratesPunctuationAndWhitespaceDifferencesAtSeam() {
        val merged = ScreenshotOcrStitcher.stitch(
            listOf("第一段\n截止时间 12月25日\n", "截止时间：12月25日\n第二段"),
        )
        assertEquals("第一段\n截止时间 12月25日\n第二段", merged)
    }

    @Test
    fun stitchHandlesEmptyTilesAndNoOverlap() {
        assertEquals("", ScreenshotOcrStitcher.stitch(emptyList()))
        assertEquals("只有一段", ScreenshotOcrStitcher.stitch(listOf("", "只有一段", "  ")))
        assertEquals("甲\n乙", ScreenshotOcrStitcher.stitch(listOf("甲", "乙")))
    }

    @Test
    fun stitchKeepsRepeatedContentThatIsNotAtTheSeam() {
        val merged = ScreenshotOcrStitcher.stitch(
            listOf("小标题\n正文第一段\n小标题", "正文第二段\n结尾"),
        )
        assertEquals("小标题\n正文第一段\n小标题\n正文第二段\n结尾", merged)
    }
}
