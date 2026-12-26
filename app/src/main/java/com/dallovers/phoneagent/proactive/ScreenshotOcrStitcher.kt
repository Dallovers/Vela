package com.dallovers.phoneagent.proactive

/** One recognised text line with its bounding box in pixels (pure JVM, unit-testable). */
data class OcrLineBox(val text: String, val top: Int, val left: Int, val bottom: Int = top)

/** Lines that ML Kit grouped into one text block (a paragraph). */
data class OcrBlockBox(val lines: List<OcrLineBox>)

/**
 * Recognised lines of one OCR tile. [start]/[end] are the tile's half-open pixel range in
 * the full screenshot; the line boxes use GLOBAL (full-screenshot) coordinates.
 */
data class OcrTile(val start: Int, val end: Int, val lines: List<OcrLineBox>)

/**
 * Pure post-processing for screenshot OCR (v0.5).
 *
 * Long screenshots are split into overlapping horizontal tiles before recognition; this
 * object decides the tile ranges, rebuilds reading order from ML Kit's block/line boxes
 * (top first, then left) and stitches per-tile lines by GEOMETRY: inside the overlap band
 * a cut line is placed between two distinct text lines (never through a line, and never
 * between two OCR copies of the same line), so a line recognised twice at slightly
 * different positions is kept exactly once. No Android types are used here so the rules
 * stay deterministic and testable on the JVM.
 */
object ScreenshotOcrStitcher {
    /** Taller than this is treated as a long screenshot and recognised tile by tile. */
    const val LONG_SCREENSHOT_MIN_HEIGHT = 2400

    /** Target height of one OCR tile (~2200px as agreed for v0.5). */
    const val TILE_HEIGHT = 2200

    /** Overlap kept between neighbouring tiles so a line cut at a seam appears in at least one. */
    const val TILE_OVERLAP = 120

    /** Two boxes whose centres are closer than this share of their taller side are one line. */
    private const val SAME_LINE_RATIO = 0.7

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

    /** Flattens blocks into reading order (blocks by top then left, lines by top then left). */
    fun composeLines(blocks: List<OcrBlockBox>): List<OcrLineBox> {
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
        return ordered.flatten()
    }

    /**
     * Rebuilds reading order from ML Kit boxes and joins the lines with newlines. This
     * replaces the raw `Text.text` whose line order can interleave columns or appear scrambled.
     */
    fun composeBlocks(blocks: List<OcrBlockBox>): String =
        composeLines(blocks).joinToString("\n") { it.text.trim() }

    /**
     * Joins per-tile OCR lines (top to bottom) using the overlap geometry. For every
     * neighbouring pair a cut is placed inside the shared band, between the centres of two
     * distinct lines (or right after the last line when the band holds only one line). Lines
     * above the cut come from the upper tile and lines at/after the cut from the lower tile;
     * this drops both duplicate seam lines (even when OCR read them slightly differently)
     * and garbage lines produced from a text row sliced in half by a tile edge.
     */
    fun stitchTiles(tiles: List<OcrTile>): String {
        if (tiles.isEmpty()) return ""
        if (tiles.size == 1) return joinClean(tiles[0].lines)
        val cuts = IntArray(tiles.size - 1) { index -> boundaryCut(tiles[index], tiles[index + 1]) }
        val out = ArrayList<String>()
        tiles.forEachIndexed { index, tile ->
            val lower = if (index == 0) Int.MIN_VALUE else cuts[index - 1]
            val upper = if (index == tiles.lastIndex) Int.MAX_VALUE else cuts[index]
            for (line in tile.lines) {
                if (line.text.isBlank()) continue
                val center = centerY(line)
                if (center >= lower && center < upper) out += line.text.trim()
            }
        }
        return out.joinToString("\n")
    }

    private fun joinClean(lines: List<OcrLineBox>): String =
        lines.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    private fun centerY(line: OcrLineBox): Int {
        val bottom = if (line.bottom > line.top) line.bottom else line.top + 1
        return (line.top + bottom) / 2
    }

    private fun lineHeight(line: OcrLineBox): Int = (line.bottom - line.top).coerceAtLeast(1)

    /**
     * Chooses the y coordinate separating [upper]'s lines from [lower]'s lines inside the
     * shared overlap band `[lower.start, upper.end)`. Guarantees the cut never splits a
     * cluster of boxes that represent one visual line.
     */
    private fun boundaryCut(upper: OcrTile, lower: OcrTile): Int {
        val bandStart = lower.start
        val bandEnd = upper.end
        if (bandEnd <= bandStart) return bandStart
        val bandMid = (bandStart + bandEnd) / 2

        // Boxes from both tiles whose centre lies inside the band, sorted by centre.
        val boxes = ArrayList<OcrLineBox>()
        for (line in upper.lines) {
            val c = centerY(line)
            if (line.text.isNotBlank() && c in bandStart until bandEnd) boxes += line
        }
        for (line in lower.lines) {
            val c = centerY(line)
            if (line.text.isNotBlank() && c in bandStart until bandEnd) boxes += line
        }
        if (boxes.isEmpty()) return bandMid
        boxes.sortBy { centerY(it) }

        // Cluster boxes that are the same visual line (duplicates / sliced fragments).
        // Each cluster remembers its lowest and highest centre so a cut can be placed just
        // outside the whole cluster, never between two copies of the same line.
        val clusterMins = ArrayList<Int>()
        val clusterMaxs = ArrayList<Int>()
        var clusterMin = centerY(boxes[0])
        var clusterMax = clusterMin
        var clusterMaxHeight = lineHeight(boxes[0])
        var lastCenter = clusterMin
        for (i in 1 until boxes.size) {
            val box = boxes[i]
            val c = centerY(box)
            val threshold = SAME_LINE_RATIO * maxOf(clusterMaxHeight, lineHeight(box)).toDouble()
            if (c - lastCenter < threshold) {
                if (c < clusterMin) clusterMin = c
                if (c > clusterMax) clusterMax = c
                clusterMaxHeight = maxOf(clusterMaxHeight, lineHeight(box))
            } else {
                clusterMins += clusterMin
                clusterMaxs += clusterMax
                clusterMin = c
                clusterMax = c
                clusterMaxHeight = lineHeight(box)
            }
            lastCenter = c
        }
        clusterMins += clusterMin
        clusterMaxs += clusterMax

        // Valid cuts: before the first cluster, between clusters, or right after the last one.
        val candidates = ArrayList<Int>()
        candidates += (clusterMins.first() - 1).coerceAtLeast(bandStart)
        for (i in 0 until clusterMins.size - 1) candidates += (clusterMaxs[i] + clusterMins[i + 1]) / 2
        candidates += (clusterMaxs.last() + 1).coerceAtMost(bandEnd)
        return candidates.minByOrNull { kotlin.math.abs(it - bandMid) } ?: bandMid
    }
}
