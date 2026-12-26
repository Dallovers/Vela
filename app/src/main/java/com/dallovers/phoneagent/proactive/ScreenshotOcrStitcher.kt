package com.dallovers.phoneagent.proactive

import java.util.Locale

/** One recognised text line with its top-left corner in bitmap pixels (pure JVM, unit-testable). */
data class OcrLineBox(val text: String, val top: Int, val left: Int)

/** Lines that ML Kit grouped into one text block (a paragraph). */
data class OcrBlockBox(val lines: List<OcrLineBox>)

/**
 * Pure post-processing for screenshot OCR (v0.5).
 *
 * Long screenshots are split into overlapping horizontal tiles before recognition; this
 * object decides the tile ranges, rebuilds reading order from ML Kit's block/line boxes
 * (top first, then left) and stitches per-tile text by dropping lines that belong to the
 * overlap shared with the previous tile. No Android types are used here so the rules stay
 * deterministic and testable on the JVM.
 */
object ScreenshotOcrStitcher {
    /** Taller than this is treated as a long screenshot and recognised tile by tile. */
    const val LONG_SCREENSHOT_MIN_HEIGHT = 2400

    /** Target height of one OCR tile (~2200px as agreed for v0.5). */
    const val TILE_HEIGHT = 2200

    /** Overlap kept between neighbouring tiles so a line cut at a seam appears in at least one. */
    const val TILE_OVERLAP = 120

    private const val MAX_OVERLAP_LINES = 8
    private val PUNCTUATION = Regex("[\\s\\p{Punct}，。、；：？！“”‘’（）《》【】…—·]+")

    fun needsTiling(height: Int): Boolean = height > LONG_SCREENSHOT_MIN_HEIGHT

    /**
     * Half-open `[top, bottom)` pixel ranges to recognise in order. Normal screenshots return
     * one range covering the whole image; tall ones return ~[TILE_HEIGHT] tall slices that
     * overlap by [TILE_OVERLAP], with the final slice cut at the image bottom.
     */
    fun tileRanges(
        height: Int,
        tileHeight: Int = TILE_HEIGHT,
        overlap: Int = TILE_OVERLAP,
    ): List<IntRange> {
        if (height <= 0) return emptyList()
        if (!needsTiling(height) || tileHeight <= 0 || overlap >= tileHeight) return listOf(0 until height)
        val ranges = ArrayList<IntRange>()
        val step = tileHeight - overlap
        var top = 0
        while (top < height) {
            if (height - top <= tileHeight) {
                ranges += top until height
                break
            }
            ranges += top until (top + tileHeight)
            top += step
        }
        return ranges
    }

    /**
     * Rebuilds reading order from ML Kit boxes: blocks sorted by their top-left corner,
     * lines inside each block sorted the same way, then joined with newlines. This replaces
     * the raw `Text.text` whose line order can interleave columns or appear scrambled.
     */
    fun composeBlocks(blocks: List<OcrBlockBox>): String {
        val ordered = blocks
            .mapNotNull { block ->
                val lines = block.lines
                    .filter { it.text.isNotBlank() }
                    .sortedWith(compareBy({ it.top }, { it.left }))
                if (lines.isEmpty()) null else lines
            }
            .sortedWith(
                compareBy(
                    { lines -> lines.first().top },
                    { lines -> lines.minOf { it.left } },
                ),
            )
        return ordered.flatten().joinToString("\n") { it.text.trim() }
    }

    /**
     * Joins per-tile OCR texts (top to bottom). The leading lines of a tile that repeat the
     * trailing lines of everything stitched so far come from the overlap band and are dropped.
     */
    fun stitch(parts: List<String>): String {
        var acc = emptyList<String>()
        for (part in parts) {
            val lines = part.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (acc.isEmpty()) {
                acc = lines
                continue
            }
            val overlap = overlapLineCount(acc, lines)
            acc = acc + lines.drop(overlap)
        }
        return acc.joinToString("\n")
    }

    private fun overlapLineCount(previous: List<String>, next: List<String>): Int {
        val max = minOf(previous.size, next.size, MAX_OVERLAP_LINES)
        for (k in max downTo 1) {
            val tail = previous.takeLast(k).map(::normalizeLine)
            val head = next.take(k).map(::normalizeLine)
            if (tail == head) return k
        }
        // Fallback: OCR sometimes reorders a line at the seam; drop any leading line that
        // already appeared in the recent tail of the accumulated text.
        val recent = previous.takeLast(MAX_OVERLAP_LINES * 2).map(::normalizeLine).toSet()
        var dropped = 0
        while (dropped < next.size && dropped < MAX_OVERLAP_LINES &&
            normalizeLine(next[dropped]) in recent
        ) {
            dropped++
        }
        return dropped
    }

    private fun normalizeLine(line: String): String =
        line.lowercase(Locale.ROOT).replace(PUNCTUATION, "")
}
