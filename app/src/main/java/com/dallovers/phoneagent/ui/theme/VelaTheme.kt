package com.dallovers.phoneagent.ui.theme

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

val VelaLightExtendedColors = VelaExtendedColors(
    isDark = false,
    bgCanvas = Color(0xFFF6F3EC),
    surfaceCard = Color(0xFFFFFDF9),
    surfaceElevated = Color(0xFFEFEAE0),
    brandPrimary = Color(0xFF0E4A66),
    onBrandPrimary = Color(0xFFFFFDF9),
    mintPulse = Color(0xFF0E9F72),
    onMintPulse = Color(0xFFFFFFFF),
    mintContainer = Color(0xFFDFF6EC),
    onMintContainer = Color(0xFF095C42),
    skyInfo = Color(0xFF2B6CB0),
    skyContainer = Color(0xFFE3EFFC),
    textPrimary = Color(0xFF16222E),
    textSecondary = Color(0xFF566573),
    outlineSubtle = Color(0xFFE2DCD0),
    danger = Color(0xFFC63B48),
    dangerContainer = Color(0xFFFCE6E8),
    warning = Color(0xFFC97A10),
    warningContainer = Color(0xFFFFF2DD),
    heroStart = Color(0xFF0E4A66),
    heroEnd = Color(0xFF093449),
    userBubble = Color(0xFF0E4A66),
    onUserBubble = Color(0xFFFFFDF9),
)

val VelaDarkExtendedColors = VelaExtendedColors(
    isDark = true,
    bgCanvas = Color(0xFF0B1622),
    surfaceCard = Color(0xFF122233),
    surfaceElevated = Color(0xFF1A2F44),
    brandPrimary = Color(0xFF7CC4FA),
    onBrandPrimary = Color(0xFF082032),
    mintPulse = Color(0xFF2EE5A5),
    onMintPulse = Color(0xFF05291D),
    mintContainer = Color(0xFF103A33),
    onMintContainer = Color(0xFF8BF5CC),
    skyInfo = Color(0xFF6EA8FE),
    skyContainer = Color(0xFF153152),
    textPrimary = Color(0xFFEEF3F8),
    textSecondary = Color(0xFF94A8BC),
    outlineSubtle = Color(0xFF233A52),
    danger = Color(0xFFFF7A85),
    dangerContainer = Color(0xFF3E1C24),
    warning = Color(0xFFF6B84C),
    warningContainer = Color(0xFF3B2C12),
    heroStart = Color(0xFF132E45),
    heroEnd = Color(0xFF0D2031),
    userBubble = Color(0xFF193C59),
    onUserBubble = Color(0xFFEEF5FC),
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
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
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
    medium = RoundedCornerShape(16.dp),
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
    val extended = if (darkTheme) VelaDarkExtendedColors else VelaLightExtendedColors
    val scheme = if (darkTheme) VelaDarkColorScheme else VelaLightColorScheme
    CompositionLocalProvider(LocalVelaColors provides extended) {
        MaterialTheme(colorScheme = scheme, typography = VelaTypography, shapes = VelaShapes) {
            CompositionLocalProvider(LocalContentColor provides extended.textPrimary) {
                content()
            }
        }
    }
}
