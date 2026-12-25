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
        assertEquals(0xFFEEEEEC.toInt(), light.surfaceElevated)
        assertEquals(0xFF111827.toInt(), light.textPrimary)
        assertEquals(0xFF6B7280.toInt(), light.textSecondary)
        assertEquals(0xFF0F3D4C.toInt(), light.brandPrimary)
        assertEquals(0xFFE6F7F0.toInt(), light.mintContainer)

        assertEquals(0xFF161B22.toInt(), dark.surfaceCard)
        assertEquals(0xFF21262D.toInt(), dark.surfaceElevated)
        assertEquals(0xFFF0F6FC.toInt(), dark.textPrimary)
        assertEquals(0xFF8B949E.toInt(), dark.textSecondary)
        assertEquals(0xFF4FD1C5.toInt(), dark.brandPrimary)
        assertEquals(0xFF0F2E28.toInt(), dark.mintContainer)

        assertEquals(0xFF10B981.toInt(), light.mintPulse)
        assertEquals(0xFF10B981.toInt(), dark.mintPulse)
        assertNotEquals(light.surfaceCard, dark.surfaceCard)
    }

    @Test
    fun cardBorderUsesOutlineInLightAndMintHaloInDark() {
        val light = overlayPalette(dark = false)
        val dark = overlayPalette(dark = true)

        assertEquals(VelaLightExtendedColors.outlineSubtle.toArgb(), light.cardBorder)
        assertEquals(VelaDarkExtendedColors.mintPulse.copy(alpha = 0.45f).toArgb(), dark.cardBorder)
    }
}
