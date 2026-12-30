package com.dallovers.phoneagent.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Shared bottom clearance for scrollable content on primary tabs so the last item
 * scrolls cleanly above [VelaFloatingGlassNavBar].
 */
val VelaFloatingNavBarBottomClearance: Dp = 96.dp

/**
 * Native zero-dependency Apple iOS 26 Liquid Glass container for floating chrome ONLY
 * (floating tab bar, floating circle controls, popovers, floating composer bars).
 * Never use for content cards or list rows.
 */
@Composable
fun VelaLiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp),
    shadowElevation: Dp = 14.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val glassFill = if (colors.isDark) {
        Color(0xFF1C1C1E).copy(alpha = 0.80f)
    } else {
        Color.White.copy(alpha = 0.82f)
    }
    // Uneven refractive rim: brightest upper-left, soft through the sides, gentle lower-right sheen.
    val rimBrush = if (colors.isDark) {
        Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = 0.34f),
                0.42f to Color.White.copy(alpha = 0.08f),
                0.78f to Color.White.copy(alpha = 0.06f),
                1.0f to Color.White.copy(alpha = 0.20f),
            ),
            start = Offset.Zero,
            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
        )
    } else {
        Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = 0.92f),
                0.45f to Color(0xFFD1D1D6).copy(alpha = 0.38f),
                0.80f to Color(0xFFD1D1D6).copy(alpha = 0.28f),
                1.0f to Color.White.copy(alpha = 0.65f),
            ),
            start = Offset.Zero,
            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
        )
    }
    val topSheen = if (colors.isDark) {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.08f), Color.Transparent),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.45f), Color.Transparent),
        )
    }
    val spotShadow = if (colors.isDark) {
        Color.Black.copy(alpha = 0.45f)
    } else {
        Color.Black.copy(alpha = 0.12f)
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = shadowElevation,
                shape = shape,
                ambientColor = spotShadow,
                spotColor = spotShadow,
            )
            .clip(shape)
            .background(glassFill)
            .background(topSheen)
            .border(BorderStroke(1.dp, rimBrush), shape),
        content = content,
    )
}

/**
 * Floating iOS 26 Liquid Glass pill navigation bar for the 4 primary tabs.
 * Floats 12-14dp above the bottom safe edge with a critically-damped spring thumb.
 */
@Composable
fun VelaFloatingGlassNavBar(
    destinations: List<VelaNavDestination>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val selectedIndex = destinations.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val thumbColor = if (colors.isDark) {
        Color.White.copy(alpha = 0.13f)
    } else {
        Color(0xFF1C1C1E).copy(alpha = 0.08f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp, top = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        VelaLiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp),
            shape = RoundedCornerShape(999.dp),
            shadowElevation = 16.dp,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val count = destinations.size.coerceAtLeast(1)
                val slotWidth = maxWidth / count
                val thumbOffset by animateDpAsState(
                    targetValue = slotWidth * selectedIndex,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                    label = "glass_nav_thumb_offset",
                )

                // Sliding Liquid Glass selection capsule
                Box(
                    modifier = Modifier
                        .offset(x = thumbOffset)
                        .width(slotWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(thumbColor),
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    destinations.forEach { dest ->
                        val selected = dest.id == selectedId
                        val tint = if (selected) colors.brandPrimary else colors.textSecondary
                        val interactionSource = remember(dest.id) { MutableInteractionSource() }
                        val pressed by interactionSource.collectIsPressedAsState()
                        val scale by animateFloatAsState(
                            targetValue = if (pressed) 0.94f else 1f,
                            animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
                            label = "glass_nav_item_scale",
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                ) { onSelect(dest.id) }
                                .semantics { contentDescription = dest.label },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    AgentGlyph(
                                        name = dest.glyph,
                                        color = tint,
                                        modifier = Modifier.size(21.dp),
                                    )
                                    if (dest.badgeCount > 0) {
                                        Box(
                                            modifier = Modifier
                                                .offset(x = 4.dp, y = (-2).dp)
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(colors.accentBlue),
                                        )
                                    }
                                }
                                Text(
                                    text = dest.label,
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = tint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Floating 48dp circular Liquid Glass button (search, new chat, menu, scroll-to-bottom).
 * Includes tactile press-state scale feedback per Apple HIG.
 */
@Composable
fun VelaGlassCircleButton(
    glyph: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    tint: Color = VelaThemeTokens.colors.textPrimary,
    badgeDot: Boolean = false,
) {
    val colors = VelaThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "glass_circle_scale",
    )

    VelaLiquidGlassSurface(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        shape = CircleShape,
        shadowElevation = 10.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AgentGlyph(name = glyph, color = tint, modifier = Modifier.size(20.dp))
            if (badgeDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.accentBlue),
                )
            }
        }
    }
}

/**
 * Anchored floating Liquid Glass popover menu (light scale + fade, never stacked).
 * Intended for quick switchers (autonomy mode, model picker, overflow actions).
 */
@Composable
fun VelaGlassPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopEnd,
    offset: IntOffset = IntOffset(0, 8),
    minWidth: Dp = 200.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + scaleIn(
                initialScale = 0.92f,
                transformOrigin = TransformOrigin(0.85f, 0f),
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
            ),
            exit = fadeOut(tween(110)) + scaleOut(
                targetScale = 0.94f,
                transformOrigin = TransformOrigin(0.85f, 0f),
                animationSpec = tween(110),
            ),
        ) {
            VelaLiquidGlassSurface(
                modifier = modifier.width(minWidth),
                shape = RoundedCornerShape(18.dp),
                shadowElevation = 18.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    content = content,
                )
            }
        }
    }
}

/** Standard full-row clickable item inside [VelaGlassPopover]. */
@Composable
fun VelaGlassPopoverItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    destructive: Boolean = false,
    showDividerBelow: Boolean = false,
) {
    val colors = VelaThemeTokens.colors
    val textColor = when {
        destructive -> colors.danger
        selected -> colors.accentBlue
        else -> colors.textPrimary
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Text(
                    text = "✓",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.accentBlue,
                )
            }
        }
        if (showDividerBelow) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.outlineSubtle.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}
