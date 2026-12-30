package com.dallovers.phoneagent.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Single shared skeleton block used by every async loading area so the app keeps one calm,
 * solid-surface loading language (theme-token color only; never a white box in dark mode).
 */
@Composable
fun VelaSkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
) {
    val colors = VelaThemeTokens.colors
    val transition = rememberInfiniteTransition(label = "velaSkeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "velaSkeletonAlpha",
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.surfaceElevated.copy(alpha = alpha)),
    )
}
