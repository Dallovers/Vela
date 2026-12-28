package com.dallovers.phoneagent.ui.theme

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class OverlayPaletteTest {

    @Test
    fun overlayPaletteMirrorsUi20ThemeTokens() {
        val light = overlayPalette(dark = false)
        val dark = overlayPalette(dark = true)

        assertEquals(0xFFFFFFFF.toInt(), light.surfaceCard)
        assertEquals(0xFFF3F4F6.toInt(), light.surfaceElevated)
        assertEquals(0xFF111111.toInt(), light.textPrimary)
        assertEquals(0xFF8E8E93.toInt(), light.textSecondary)
        assertEquals(0xFF1C1C1E.toInt(), light.brandPrimary)
        assertEquals(0xFF007AFF.toInt(), light.accentBlue)
        assertEquals(0xFF34C759.toInt(), light.statusOnline)

        assertEquals(0xFF161618.toInt(), dark.surfaceCard)
        assertEquals(0xFF222226.toInt(), dark.surfaceElevated)
        assertEquals(0xFFF5F5F7.toInt(), dark.textPrimary)
        assertEquals(0xFF8E8E93.toInt(), dark.textSecondary)
        assertEquals(0xFFF5F5F7.toInt(), dark.brandPrimary)
        assertEquals(0xFF0A84FF.toInt(), dark.accentBlue)
        assertEquals(0xFF30D158.toInt(), dark.statusOnline)

        assertNotEquals(light.surfaceCard, dark.surfaceCard)
    }

    @Test
    fun cardBorderUsesSubtleOutlineInBothThemes() {
        val light = overlayPalette(dark = false)
        val dark = overlayPalette(dark = true)

        assertEquals(VelaLightExtendedColors.outlineSubtle.toArgb(), light.cardBorder)
        assertEquals(VelaDarkExtendedColors.outlineSubtle.toArgb(), dark.cardBorder)
    }
}
