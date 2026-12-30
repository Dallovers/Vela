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

    private fun line(text: String, top: Int, bottom: Int = top + 50, left: Int = 40) =
        OcrLineBox(text, top, left, bottom)

    @Test
    fun seamDuplicateReadDifferentlyByOcrIsKeptExactlyOnce() {
        // Real-device case: line 018 sits fully inside the 2080..2200 overlap and both tiles
        // recognised it, but one read "M018" and the other "MO18".
        val upper = OcrTile(
            start = 0, end = 2200,
            lines = listOf(
                line("第017行 通知编号M017", 1980),
                line("第018行 通知编号M018", 2100),
            ),
        )
        val lower = OcrTile(
            start = 2080, end = 4280,
            lines = listOf(
                line("第018行 通知编号MO18", 2100),
                line("第019行 通知编号MO19", 2220),
            ),
        )
        val merged = ScreenshotOcrStitcher.stitchTiles(listOf(upper, lower))
        assertEquals(
            "第017行 通知编号M017\n第018行 通知编号M018\n第019行 通知编号MO19",
            merged,
        )
    }

    @Test
    fun slicedGarbageLineAtTileTopIsDroppedInFavourOfTheFullCopy() {
        // Real-device case: line 35 starts before tile 3 (4160) and got sliced; tile 3 read
        // garbage for the fragment, tile 2 (2080..4280) holds the complete line. Line 36 is cut
        // at tile 2's bottom and only complete in tile 3.
        val tile2 = OcrTile(
            start = 2080, end = 4280,
            lines = listOf(
                line("第035行 通知编号M035", 4140),
                line("035行退和彌亏M035 头拉", 4260, bottom = 4280),
            ),
        )
        val tile3 = OcrTile(
            start = 4160, end = 4600,
            lines = listOf(
                line("035行退和彌亏M035 头拉", 4160, bottom = 4200),
                line("第036行 通知编号M036", 4260, bottom = 4310),
                line("第037行 通知编号M037", 4380, bottom = 4430),
            ),
        )
        val merged = ScreenshotOcrStitcher.stitchTiles(listOf(tile2, tile3))
        assertEquals(
            "第035行 通知编号M035\n第036行 通知编号M036\n第037行 通知编号M037",
            merged,
        )
    }

    @Test
    fun lineFullyInsideOverlapIsAssignedToExactlyOneSide() {
        val upper = OcrTile(0, 2200, listOf(line("甲", 300), line("乙", 2120)))
        val lower = OcrTile(2080, 4000, listOf(line("乙", 2125, bottom = 2175), line("丙", 2300)))
        val merged = ScreenshotOcrStitcher.stitchTiles(listOf(upper, lower))
        assertEquals("甲\n乙\n丙", merged)
        assertEquals(1, Regex("乙").findAll(merged).count())
    }

    @Test
    fun emptyTilesAreSkippedWithoutLosingOtherLines() {
        val first = OcrTile(0, 2200, listOf(line("开头", 100)))
        val empty = OcrTile(2080, 4280, emptyList())
        val last = OcrTile(4160, 4600, listOf(line("结尾", 4500)))
        assertEquals("开头\n结尾", ScreenshotOcrStitcher.stitchTiles(listOf(first, empty, last)))
        assertEquals("", ScreenshotOcrStitcher.stitchTiles(emptyList()))
        assertEquals(
            "只有一段",
            ScreenshotOcrStitcher.stitchTiles(listOf(OcrTile(0, 500, listOf(line("只有一段", 10))))),
        )
    }

    @Test
    fun noOverlapBetweenTilesKeepsBothSides() {
        val upper = OcrTile(0, 2000, listOf(line("上半", 1900, bottom = 1950)))
        val lower = OcrTile(2000, 4000, listOf(line("下半", 2100, bottom = 2150)))
        assertEquals("上半\n下半", ScreenshotOcrStitcher.stitchTiles(listOf(upper, lower)))
    }

    @Test
    fun repeatedContentAwayFromTheSeamIsPreserved() {
        val upper = OcrTile(0, 2200, listOf(line("小标题", 100), line("正文第一段", 220)))
        val lower = OcrTile(2080, 4000, listOf(line("小标题", 2300)))
        assertEquals(
            "小标题\n正文第一段\n小标题",
            ScreenshotOcrStitcher.stitchTiles(listOf(upper, lower)),
        )
    }
}
