package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v8 P1: nailong-codex-pet pet.json 8x11 standard + single GIF/WebP + malformed safety. */
class MascotSkinManifestParserTest {
    private val parser = MascotSkinManifestParser()

    /** Verbatim standard from Tomorins/nailong-codex-pet/output/nailong/pet.json. */
    private val standardNailongPetJson = """
{
  "id": "nailong",
  "displayName": "奶龙",
  "description": "会走路、捂肚爆笑、托腮思考，也会穿西装认真敲代码的奶龙桌宠。",
  "spriteVersionNumber": 2,
  "spritesheetPath": "spritesheet.webp"
}
""".trimIndent()

    @Test
    fun standardNailongPetJsonParsesWithZeroErrorsAndAllStatesMapped() {
        val result = parser.parse(standardNailongPetJson, "assets/mascot/nailong")
        assertTrue(result is SkinParseResult.Success)
        result as SkinParseResult.Success
        val m = result.manifest
        assertEquals("nailong", m.id)
        assertEquals("奶龙", m.displayName)
        assertEquals(2, m.version)
        assertEquals(SkinKind.SPRITESHEET, m.kind)
        assertEquals("assets/mascot/nailong/spritesheet.webp", m.assetPath)
        assertEquals(8, m.columns)
        assertEquals(11, m.rows)
        assertEquals(192, m.cellWidth)
        assertEquals(208, m.cellHeight)
        MascotState.entries.forEach { state ->
            assertTrue("状态 $state 必须映射到位", m.states.containsKey(state))
            assertTrue(m.actionFor(state).row in 0 until m.rows)
            assertTrue(m.actionFor(state).frameCount in 1..m.columns)
        }
    }

    @Test
    fun bundledNailongPetJsonIsParsedIfPresent() {
        val bundled = runCatching {
            javaClass.getResourceAsStream("/assets/mascot/nailong/pet.json")
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        val json = bundled ?: standardNailongPetJson
        val result = parser.parse(json, "assets/mascot/nailong")
        assertTrue(result is SkinParseResult.Success)
        MascotState.entries.forEach { state ->
            assertTrue((result as SkinParseResult.Success).manifest.states.containsKey(state))
        }
    }

    @Test
    fun nailongDefaultStateRowsMatchDocumentedGrid() {
        val m = (parser.parse(standardNailongPetJson) as SkinParseResult.Success).manifest
        assertEquals(0, m.actionFor(MascotState.IDLE).row)
        assertEquals(6, m.actionFor(MascotState.THINKING).row)
        assertEquals(7, m.actionFor(MascotState.WORKING).row)
        assertEquals(3, m.actionFor(MascotState.HAPPY).row)
        // No dedicated sleeping row in the 8x11 sheet: falls back cleanly to idle.
        assertEquals(0, m.actionFor(MascotState.SLEEPING).row)
    }

    @Test
    fun everyCellRectStaysInsideGridAcrossAllStatesAndTicks() {
        val m = (parser.parse(standardNailongPetJson) as SkinParseResult.Success).manifest
        MascotState.entries.forEach { state ->
            (0..100).forEach { tick ->
                val rect = m.cellRectFor(state, tick)
                assertTrue(rect[0] >= 0 && rect[1] >= 0)
                assertTrue(rect[0] + rect[2] <= m.columns * m.cellWidth)
                assertTrue(rect[1] + rect[3] <= m.rows * m.cellHeight)
            }
        }
    }

    @Test
    fun customGridAndStateOverridesAreRespected() {
        val json = """
        {
          "id": "custom",
          "displayName": "自定义桌宠",
          "spritesheetPath": "sheet.webp",
          "grid": {"columns": 6, "rows": 4, "cellWidth": 64, "cellHeight": 64},
          "states": {
            "idle": {"row": 1, "frames": 4, "fps": 12},
            "thinking": {"row": 2, "frames": 3, "loop": false}
          }
        }
        """.trimIndent()
        val m = (parser.parse(json) as SkinParseResult.Success).manifest
        assertEquals(6, m.columns)
        assertEquals(4, m.rows)
        assertEquals(64, m.cellWidth)
        assertEquals(StateAction(1, 4, 12, true), m.actionFor(MascotState.IDLE))
        assertEquals(StateAction(2, 3, 8, false), m.actionFor(MascotState.THINKING))
    }

    @Test
    fun animationTriggersStyleStateNamesAreUnderstood() {
        val json = """
        {
          "spritesheetPath": "spritesheet.webp",
          "states": {
            "waiting": {"row": 6},
            "running": {"row": 7},
            "waving": {"row": 3},
            "failed": {"row": 5}
          }
        }
        """.trimIndent()
        val m = (parser.parse(json) as SkinParseResult.Success).manifest
        assertEquals(6, m.actionFor(MascotState.THINKING).row)
        assertEquals(7, m.actionFor(MascotState.WORKING).row)
        assertEquals(3, m.actionFor(MascotState.HAPPY).row)
        assertEquals(5, m.actionFor(MascotState.SLEEPING).row)
    }

    @Test
    fun unknownStateFallsBackToIdle() {
        val m = (parser.parse(standardNailongPetJson) as SkinParseResult.Success).manifest
        assertEquals(0, m.actionFor(null).row)
        assertEquals(m.frameFor(MascotState.IDLE, 3), m.frameFor(null, 3))
        assertEquals(m.fallbackState, MascotState.IDLE)
    }

    @Test
    fun singleGifAndSingleWebpParseAsSingleImage() {
        listOf("pet.gif", "cute.webp", "assets/mascot/mine.webp").forEach { path ->
            val result = parser.parse(path)
            assertTrue(result is SkinParseResult.Success)
            result as SkinParseResult.Success
            assertEquals(SkinKind.SINGLE_IMAGE, result.manifest.kind)
            assertEquals(1, result.manifest.actionFor(MascotState.HAPPY).frameCount)
            assertArrayEquals(intArrayOf(0, 0, 192, 208), result.manifest.cellRectFor(MascotState.HAPPY, 99))
        }
    }

    @Test
    fun singleImageManifestFromJsonField() {
        val result = parser.parse("""{"assetPath": "pet.gif", "displayName": "小可爱"}""")
        assertTrue(result is SkinParseResult.Success)
        result as SkinParseResult.Success
        assertEquals(SkinKind.SINGLE_IMAGE, result.manifest.kind)
        assertEquals("pet.gif", result.manifest.assetPath)
        assertEquals("小可爱", result.manifest.displayName)
    }

    @Test
    fun malformedJsonReturnsInvalidWithoutCrash() {
        listOf("", "{", "[]", "{\"states\": 123}", "not a manifest").forEach { bad ->
            val result = parser.parse(bad)
            assertTrue("畸形输入应安全失败：$bad", result is SkinParseResult.Invalid)
            result as SkinParseResult.Invalid
            assertFalse(result.reason.isBlank())
            assertFalse(Regex("""[A-Za-z_]{3,}""").containsMatchIn(result.reason))
        }
    }

    @Test
    fun outOfRangeRowsAndFramesAreClampedSafely() {
        val json = """
        {
          "spritesheetPath": "sheet.webp",
          "grid": {"columns": 3, "rows": 2},
          "states": {"idle": {"row": 999, "frames": 999}}
        }
        """.trimIndent()
        val m = (parser.parse(json) as SkinParseResult.Success).manifest
        assertEquals(0, m.actionFor(MascotState.IDLE).row)
        assertEquals(3, m.actionFor(MascotState.IDLE).frameCount)
        val rect = m.cellRectFor(MascotState.IDLE, 500)
        assertTrue(rect[0] + rect[2] <= m.columns * m.cellWidth)
        assertTrue(rect[1] + rect[3] <= m.rows * m.cellHeight)
    }
}
