package com.dallovers.phoneagent.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class VelaExtendedColors(
    val isDark: Boolean,
    val bgCanvas: Color,
    val surfaceCard: Color,
    val surfaceElevated: Color,
    val brandPrimary: Color,
    val onBrandPrimary: Color,
    val accentBlue: Color,
    val accentBlueContainer: Color,
    val onAccentBlueContainer: Color,
    /** Reserved strictly for tiny 6-8dp online/ready semantic dots, never large fills. */
    val statusOnline: Color,
    /** Legacy token kept for binary/source compatibility; mapped to neutral/Apple-blue (de-greened). */
    val mintPulse: Color,
    val onMintPulse: Color,
    val mintContainer: Color,
    val onMintContainer: Color,
    val skyInfo: Color,
    val skyContainer: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val outlineSubtle: Color,
    val danger: Color,
    val dangerContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val userBubble: Color,
    val onUserBubble: Color,
)

/**
 * Light Mode — 「纯净纸白」 (Pure Paper White · Apple HIG Minimalist)
 * Opaque content surfaces, graphite primary, restrained Apple blue accent, zero emerald fills.
 */
val VelaLightExtendedColors = VelaExtendedColors(
    isDark = false,
    bgCanvas = Color(0xFFFBFBFB),
    surfaceCard = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF3F4F6),
    brandPrimary = Color(0xFF1C1C1E),
    onBrandPrimary = Color(0xFFFFFFFF),
    accentBlue = Color(0xFF007AFF),
    accentBlueContainer = Color(0xFFEDF4FF),
    onAccentBlueContainer = Color(0xFF0055B3),
    statusOnline = Color(0xFF34C759),
    mintPulse = Color(0xFF1C1C1E),
    onMintPulse = Color(0xFFFFFFFF),
    mintContainer = Color(0xFFF3F4F6),
    onMintContainer = Color(0xFF1C1C1E),
    skyInfo = Color(0xFF007AFF),
    skyContainer = Color(0xFFEDF4FF),
    textPrimary = Color(0xFF111111),
    textSecondary = Color(0xFF8E8E93),
    outlineSubtle = Color(0xFFE5E5EA),
    danger = Color(0xFFFF3B30),
    dangerContainer = Color(0xFFFFF0EE),
    warning = Color(0xFFFF9500),
    warningContainer = Color(0xFFFFF6E5),
    heroStart = Color(0xFF1C1C1E),
    heroEnd = Color(0xFF2C2C2E),
    userBubble = Color(0xFF1C1C1E),
    onUserBubble = Color(0xFFFFFFFF),
)

/**
 * Dark Mode — 「曜石纯黑」 (Obsidian Pure Black · Apple HIG Elevated Surfaces)
 * Distinct base (#0B0B0D) vs elevated (#161618 / #222226) surfaces, crisp white primary, soft Apple blue.
 */
val VelaDarkExtendedColors = VelaExtendedColors(
    isDark = true,
    bgCanvas = Color(0xFF0B0B0D),
    surfaceCard = Color(0xFF161618),
    surfaceElevated = Color(0xFF222226),
    brandPrimary = Color(0xFFF5F5F7),
    onBrandPrimary = Color(0xFF111111),
    accentBlue = Color(0xFF0A84FF),
    accentBlueContainer = Color(0xFF14233B),
    onAccentBlueContainer = Color(0xFF70B5FF),
    statusOnline = Color(0xFF30D158),
    mintPulse = Color(0xFF0A84FF),
    onMintPulse = Color(0xFFFFFFFF),
    mintContainer = Color(0xFF222226),
    onMintContainer = Color(0xFFF5F5F7),
    skyInfo = Color(0xFF0A84FF),
    skyContainer = Color(0xFF14233B),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF8E8E93),
    outlineSubtle = Color(0xFF2C2C2E),
    danger = Color(0xFFFF453A),
    dangerContainer = Color(0xFF3A1615),
    warning = Color(0xFFFF9F0A),
    warningContainer = Color(0xFF38270D),
    heroStart = Color(0xFF1C1C1E),
    heroEnd = Color(0xFF141416),
    userBubble = Color(0xFF26262B),
    onUserBubble = Color(0xFFF5F5F7),
)

val LocalVelaColors = staticCompositionLocalOf { VelaLightExtendedColors }

val VelaLightColorScheme = lightColorScheme(
    primary = VelaLightExtendedColors.brandPrimary,
    onPrimary = VelaLightExtendedColors.onBrandPrimary,
    primaryContainer = VelaLightExtendedColors.mintContainer,
    onPrimaryContainer = VelaLightExtendedColors.onMintContainer,
    secondary = VelaLightExtendedColors.mintPulse,
    onSecondary = VelaLightExtendedColors.onMintPulse,
    secondaryContainer = VelaLightExtendedColors.mintContainer,
    onSecondaryContainer = VelaLightExtendedColors.onMintContainer,
    tertiary = VelaLightExtendedColors.skyInfo,
    tertiaryContainer = VelaLightExtendedColors.skyContainer,
    background = VelaLightExtendedColors.bgCanvas,
    onBackground = VelaLightExtendedColors.textPrimary,
    surface = VelaLightExtendedColors.surfaceCard,
    onSurface = VelaLightExtendedColors.textPrimary,
    surfaceVariant = VelaLightExtendedColors.surfaceElevated,
    onSurfaceVariant = VelaLightExtendedColors.textSecondary,
    outline = VelaLightExtendedColors.outlineSubtle,
    outlineVariant = VelaLightExtendedColors.outlineSubtle,
    error = VelaLightExtendedColors.danger,
    errorContainer = VelaLightExtendedColors.dangerContainer,
)

val VelaDarkColorScheme = darkColorScheme(
    primary = VelaDarkExtendedColors.brandPrimary,
    onPrimary = VelaDarkExtendedColors.onBrandPrimary,
    primaryContainer = VelaDarkExtendedColors.mintContainer,
    onPrimaryContainer = VelaDarkExtendedColors.onMintContainer,
    secondary = VelaDarkExtendedColors.mintPulse,
    onSecondary = VelaDarkExtendedColors.onMintPulse,
    secondaryContainer = VelaDarkExtendedColors.mintContainer,
    onSecondaryContainer = VelaDarkExtendedColors.onMintContainer,
    tertiary = VelaDarkExtendedColors.skyInfo,
    tertiaryContainer = VelaDarkExtendedColors.skyContainer,
    background = VelaDarkExtendedColors.bgCanvas,
    onBackground = VelaDarkExtendedColors.textPrimary,
    surface = VelaDarkExtendedColors.surfaceCard,
    onSurface = VelaDarkExtendedColors.textPrimary,
    surfaceVariant = VelaDarkExtendedColors.surfaceElevated,
    onSurfaceVariant = VelaDarkExtendedColors.textSecondary,
    outline = VelaDarkExtendedColors.outlineSubtle,
    outlineVariant = VelaDarkExtendedColors.outlineSubtle,
    error = VelaDarkExtendedColors.danger,
    errorContainer = VelaDarkExtendedColors.dangerContainer,
)

val VelaTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

val VelaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
)

object VelaSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
}

object VelaThemeTokens {
    val colors: VelaExtendedColors
        @Composable get() = LocalVelaColors.current
}

@Composable
fun VelaTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val target = if (darkTheme) VelaDarkExtendedColors else VelaLightExtendedColors
    val spec = tween<Color>(durationMillis = 220, easing = FastOutSlowInEasing)
    val extended = VelaExtendedColors(
        isDark = darkTheme,
        bgCanvas = animateColorAsState(target.bgCanvas, spec, label = "bgCanvas").value,
        surfaceCard = animateColorAsState(target.surfaceCard, spec, label = "surfaceCard").value,
        surfaceElevated = animateColorAsState(target.surfaceElevated, spec, label = "surfaceElevated").value,
        brandPrimary = animateColorAsState(target.brandPrimary, spec, label = "brandPrimary").value,
        onBrandPrimary = animateColorAsState(target.onBrandPrimary, spec, label = "onBrandPrimary").value,
        accentBlue = animateColorAsState(target.accentBlue, spec, label = "accentBlue").value,
        accentBlueContainer = animateColorAsState(target.accentBlueContainer, spec, label = "accentBlueContainer").value,
        onAccentBlueContainer = animateColorAsState(target.onAccentBlueContainer, spec, label = "onAccentBlueContainer").value,
        statusOnline = animateColorAsState(target.statusOnline, spec, label = "statusOnline").value,
        mintPulse = animateColorAsState(target.mintPulse, spec, label = "mintPulse").value,
        onMintPulse = animateColorAsState(target.onMintPulse, spec, label = "onMintPulse").value,
        mintContainer = animateColorAsState(target.mintContainer, spec, label = "mintContainer").value,
        onMintContainer = animateColorAsState(target.onMintContainer, spec, label = "onMintContainer").value,
        skyInfo = animateColorAsState(target.skyInfo, spec, label = "skyInfo").value,
        skyContainer = animateColorAsState(target.skyContainer, spec, label = "skyContainer").value,
        textPrimary = animateColorAsState(target.textPrimary, spec, label = "textPrimary").value,
        textSecondary = animateColorAsState(target.textSecondary, spec, label = "textSecondary").value,
        outlineSubtle = animateColorAsState(target.outlineSubtle, spec, label = "outlineSubtle").value,
        danger = animateColorAsState(target.danger, spec, label = "danger").value,
        dangerContainer = animateColorAsState(target.dangerContainer, spec, label = "dangerContainer").value,
        warning = animateColorAsState(target.warning, spec, label = "warning").value,
        warningContainer = animateColorAsState(target.warningContainer, spec, label = "warningContainer").value,
        heroStart = animateColorAsState(target.heroStart, spec, label = "heroStart").value,
        heroEnd = animateColorAsState(target.heroEnd, spec, label = "heroEnd").value,
        userBubble = animateColorAsState(target.userBubble, spec, label = "userBubble").value,
        onUserBubble = animateColorAsState(target.onUserBubble, spec, label = "onUserBubble").value,
    )
    val baseScheme = if (darkTheme) VelaDarkColorScheme else VelaLightColorScheme
    val scheme = baseScheme.copy(
        primary = extended.brandPrimary,
        onPrimary = extended.onBrandPrimary,
        primaryContainer = extended.mintContainer,
        onPrimaryContainer = extended.onMintContainer,
        secondary = extended.mintPulse,
        onSecondary = extended.onMintPulse,
        secondaryContainer = extended.mintContainer,
        onSecondaryContainer = extended.onMintContainer,
        tertiary = extended.skyInfo,
        tertiaryContainer = extended.skyContainer,
        background = extended.bgCanvas,
        onBackground = extended.textPrimary,
        surface = extended.surfaceCard,
        onSurface = extended.textPrimary,
        surfaceVariant = extended.surfaceElevated,
        surfaceContainerLowest = extended.surfaceCard,
        surfaceContainerLow = extended.surfaceCard,
        surfaceContainer = extended.surfaceElevated,
        surfaceContainerHigh = extended.surfaceElevated,
        surfaceContainerHighest = extended.surfaceElevated,
        surfaceTint = extended.brandPrimary,
        onSurfaceVariant = extended.textSecondary,
        outline = extended.outlineSubtle,
        outlineVariant = extended.outlineSubtle,
        error = extended.danger,
        errorContainer = extended.dangerContainer,
    )
    CompositionLocalProvider(LocalVelaColors provides extended) {
        MaterialTheme(colorScheme = scheme, typography = VelaTypography, shapes = VelaShapes) {
            CompositionLocalProvider(LocalContentColor provides extended.textPrimary) {
                content()
            }
        }
    }
}
