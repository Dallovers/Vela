package com.dallovers.phoneagent.ui.proactive

import java.nio.charset.StandardCharsets

/**
 * Pure-JVM ISO/IEC 18004 QR Code encoder (Byte mode, EC Level L, Versions 1–10).
 * Supports up to 271 UTF-8 bytes with zero third-party dependencies so offline builds
 * stay self-contained and QR rendering is 100% unit-testable.
 */
object QrCodeMatrix {
    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val dataCodewords: Int,
        val ecPerBlock: Int,
        val group1Blocks: Int,
        val group1Data: Int,
        val group2Blocks: Int,
        val group2Data: Int,
        val alignments: IntArray,
    )

    // ISO/IEC 18004 Table 9 (Error Correction Level L, Versions 1–10)
    private val VERSIONS = listOf(
        VersionSpec(1, 21, 19, 7, 1, 19, 0, 0, intArrayOf()),
        VersionSpec(2, 25, 34, 10, 1, 34, 0, 0, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, 1, 55, 0, 0, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, 1, 80, 0, 0, intArrayOf(6, 26)),
        VersionSpec(5, 37, 108, 26, 1, 108, 0, 0, intArrayOf(6, 30)),
        VersionSpec(6, 41, 136, 18, 2, 68, 0, 0, intArrayOf(6, 34)),
        VersionSpec(7, 45, 156, 20, 2, 78, 0, 0, intArrayOf(6, 22, 38)),
        VersionSpec(8, 49, 194, 24, 2, 97, 0, 0, intArrayOf(6, 24, 42)),
        VersionSpec(9, 53, 232, 30, 2, 116, 0, 0, intArrayOf(6, 26, 46)),
        VersionSpec(10, 57, 274, 18, 2, 68, 2, 69, intArrayOf(6, 28, 50)),
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
    }

    /** Returns a square [size x size] boolean matrix (`true` = dark module), or null if input exceeds V10 capacity. */
    fun encode(content: String): Array<BooleanArray>? {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isEmpty()) return null
        val spec = VERSIONS.firstOrNull { candidate ->
            val countBits = if (candidate.version <= 9) 8 else 16
            val neededBits = 4 + countBits + bytes.size * 8
            neededBits <= candidate.dataCodewords * 8
        } ?: return null

        val dataCodewords = buildDataCodewords(bytes, spec)
        val finalBytes = interleaveWithEc(dataCodewords, spec)
        val size = spec.size
        val modules = Array(size) { BooleanArray(size) }
        val reserved = Array(size) { BooleanArray(size) }

        placeFinder(modules, reserved, 0, 0)
        placeFinder(modules, reserved, size - 7, 0)
        placeFinder(modules, reserved, 0, size - 7)
        placeTiming(modules, reserved)
        placeAlignments(modules, reserved, spec.alignments)
        // Dark module always at (4 * version + 9, 8)
        setFunction(modules, reserved, 4 * spec.version + 9, 8, true)
        reserveFormatAreas(reserved)
        if (spec.version >= 7) {
            placeVersionInfo(modules, reserved, spec.version)
        }

        // Write data bits using mask 0 ((row + col) % 2 == 0)
        val totalBits = finalBytes.size * 8
        var bitIdx = 0
        var upward = true
        var col = size - 1
        while (col > 0) {
            if (col == 6) col-- // Skip vertical timing column
            for (step in 0 until size) {
                val row = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val c = col - dx
                    if (!reserved[row][c]) {
                        val bit = if (bitIdx < totalBits) {
                            ((finalBytes[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        bitIdx++
                        val masked = if ((row + c) % 2 == 0) !bit else bit
                        modules[row][c] = masked
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        // EC Level L = 01, Mask 0 = 000 -> 5-bit data = 0b01000 (8)
        val formatBits = computeFormatBits(ecBits = 0b01, maskPattern = 0)
        placeFormatBits(modules, formatBits)
        return modules
    }

    internal fun computeFormatBits(ecBits: Int, maskPattern: Int): Int {
        val data = ((ecBits and 3) shl 3) or (maskPattern and 7)
        var rem = data shl 10
        for (i in 14 downTo 10) {
            if ((rem ushr i) and 1 != 0) rem = rem xor (0x537 shl (i - 10))
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    internal fun computeVersionBits(version: Int): Int {
        var rem = version shl 12
        for (i in 17 downTo 12) {
            if ((rem ushr i) and 1 != 0) rem = rem xor (0x1F25 shl (i - 12))
        }
        return (version shl 12) or rem
    }

    private fun buildDataCodewords(bytes: ByteArray, spec: VersionSpec): ByteArray {
        val bits = ArrayList<Int>(spec.dataCodewords * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits += (value ushr i) and 1
        }
        appendBits(0b0100, 4) // Byte mode
        appendBits(bytes.size, if (spec.version <= 9) 8 else 16)
        for (b in bytes) appendBits(b.toInt() and 0xFF, 8)
        val capacityBits = spec.dataCodewords * 8
        val terminator = minOf(4, capacityBits - bits.size)
        repeat(terminator) { bits += 0 }
        while (bits.size % 8 != 0) bits += 0

        val out = ByteArray(spec.dataCodewords)
        var byteIdx = 0
        var i = 0
        while (i < bits.size) {
            var v = 0
            for (k in 0 until 8) v = (v shl 1) or bits[i + k]
            out[byteIdx++] = v.toByte()
            i += 8
        }
        var padToggle = true
        while (byteIdx < out.size) {
            out[byteIdx++] = (if (padToggle) 0xEC else 0x11).toByte()
            padToggle = !padToggle
        }
        return out
    }

    private fun interleaveWithEc(data: ByteArray, spec: VersionSpec): ByteArray {
        val dataBlocks = ArrayList<ByteArray>(spec.group1Blocks + spec.group2Blocks)
        val ecBlocks = ArrayList<ByteArray>(spec.group1Blocks + spec.group2Blocks)
        val generator = rsGenerator(spec.ecPerBlock)
        var offset = 0
        repeat(spec.group1Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group1Data)
            offset += spec.group1Data
            dataBlocks += block
            ecBlocks += rsCompute(block, generator)
        }
        repeat(spec.group2Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group2Data)
            offset += spec.group2Data
            dataBlocks += block
            ecBlocks += rsCompute(block, generator)
        }
        val maxDataLen = maxOf(spec.group1Data, spec.group2Data)
        val out = ArrayList<Byte>(data.size + ecBlocks.size * spec.ecPerBlock)
        for (i in 0 until maxDataLen) {
            for (block in dataBlocks) {
                if (i < block.size) out += block[i]
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) out += ec[i]
        }
        return out.toByteArray()
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsCompute(data: ByteArray, generator: IntArray): ByteArray {
        val ecLen = generator.size - 1
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) {
                    rem[j] = rem[j] xor gfMul(generator[j + 1], factor)
                }
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    private fun setFunction(modules: Array<BooleanArray>, reserved: Array<BooleanArray>, r: Int, c: Int, dark: Boolean) {
        if (r in modules.indices && c in modules.indices) {
            modules[r][c] = dark
            reserved[r][c] = true
        }
    }

    private fun placeFinder(modules: Array<BooleanArray>, reserved: Array<BooleanArray>, top: Int, left: Int) {
        for (dr in -1..7) {
            for (dc in -1..7) {
                val r = top + dr
                val c = left + dc
                if (r !in modules.indices || c !in modules.indices) continue
                val dark = dr in 0..6 && dc in 0..6 && (
                    dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4)
                )
                setFunction(modules, reserved, r, c, dark)
            }
        }
    }

    private fun placeTiming(modules: Array<BooleanArray>, reserved: Array<BooleanArray>) {
        val size = modules.size
        for (i in 8 until size - 8) {
            val dark = i % 2 == 0
            if (!reserved[6][i]) setFunction(modules, reserved, 6, i, dark)
            if (!reserved[i][6]) setFunction(modules, reserved, i, 6, dark)
        }
    }

    private fun placeAlignments(modules: Array<BooleanArray>, reserved: Array<BooleanArray>, coords: IntArray) {
        if (coords.isEmpty()) return
        val size = modules.size
        for (rCenter in coords) {
            for (cCenter in coords) {
                val overlapsFinder =
                    (rCenter < 9 && cCenter < 9) ||
                        (rCenter < 9 && cCenter > size - 10) ||
                        (rCenter > size - 10 && cCenter < 9)
                if (overlapsFinder) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dark = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                        setFunction(modules, reserved, rCenter + dr, cCenter + dc, dark)
                    }
                }
            }
        }
    }

    private fun reserveFormatAreas(reserved: Array<BooleanArray>) {
        val size = reserved.size
        for (i in 0..8) {
            if (i != 6) {
                reserved[8][i] = true
                reserved[i][8] = true
            }
        }
        for (i in 0 until 8) {
            reserved[8][size - 1 - i] = true
            reserved[size - 1 - i][8] = true
        }
    }

    private fun placeVersionInfo(modules: Array<BooleanArray>, reserved: Array<BooleanArray>, version: Int) {
        val bits = computeVersionBits(version)
        val size = modules.size
        for (i in 0 until 18) {
            val dark = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            setFunction(modules, reserved, a, b, dark)
            setFunction(modules, reserved, b, a, dark)
        }
    }

    private fun placeFormatBits(modules: Array<BooleanArray>, formatBits: Int) {
        val size = modules.size
        // Bit 14 (MSB) to bit 0 (LSB)
        for (i in 0..5) modules[8][i] = ((formatBits ushr (14 - i)) and 1) != 0
        modules[8][7] = ((formatBits ushr 8) and 1) != 0
        modules[8][8] = ((formatBits ushr 7) and 1) != 0
        modules[7][8] = ((formatBits ushr 6) and 1) != 0
        for (i in 0..5) modules[5 - i][8] = ((formatBits ushr (5 - i)) and 1) != 0

        for (i in 0..6) modules[size - 1 - i][8] = ((formatBits ushr (14 - i)) and 1) != 0
        for (i in 0..7) modules[8][size - 8 + i] = ((formatBits ushr (7 - i)) and 1) != 0
    }
}
