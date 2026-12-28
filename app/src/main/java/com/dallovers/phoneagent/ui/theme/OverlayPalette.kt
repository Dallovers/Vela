package com.dallovers.phoneagent.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.toArgb

/**
 * ARGB mirror of the Compose design tokens for classic Android View surfaces
 * ([com.dallovers.phoneagent.QuestionOverlay] runs in a WindowManager overlay, outside Compose).
 * Deriving it from [VelaExtendedColors] keeps the overlay in lockstep with theme changes.
 */
@Immutable
data class VelaOverlayPalette(
    val surfaceCard: Int,
    val surfaceElevated: Int,
    val outlineSubtle: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val mintPulse: Int,
    val onMintPulse: Int,
    val mintContainer: Int,
    val onMintContainer: Int,
    val brandPrimary: Int,
    val accentBlue: Int,
    val statusOnline: Int,
    val cardBorder: Int,
)

fun VelaExtendedColors.toOverlayPalette(): VelaOverlayPalette = VelaOverlayPalette(
    surfaceCard = surfaceCard.toArgb(),
    surfaceElevated = surfaceElevated.toArgb(),
    outlineSubtle = outlineSubtle.toArgb(),
    textPrimary = textPrimary.toArgb(),
    textSecondary = textSecondary.toArgb(),
    mintPulse = mintPulse.toArgb(),
    onMintPulse = onMintPulse.toArgb(),
    mintContainer = mintContainer.toArgb(),
    onMintContainer = onMintContainer.toArgb(),
    brandPrimary = brandPrimary.toArgb(),
    accentBlue = accentBlue.toArgb(),
    statusOnline = statusOnline.toArgb(),
    cardBorder = outlineSubtle.toArgb(),
)

fun overlayPalette(dark: Boolean): VelaOverlayPalette =
    (if (dark) VelaDarkExtendedColors else VelaLightExtendedColors).toOverlayPalette()
