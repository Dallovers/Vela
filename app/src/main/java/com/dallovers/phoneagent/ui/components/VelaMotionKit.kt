package com.dallovers.phoneagent.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** State machine for [VelaMorphSubmitButton]: idle -> compact spinner -> checkmark. */
enum class VelaSubmitPhase {
    IDLE,
    LOADING,
    SUCCESS,
}

/**
 * 1. 形变提交按钮（Morphing Submit Button）:
 * Press micro-scale -> shrinks cleanly into a circular spinner -> blooms into a checkmark pill
 * with an optional [VelaParticleBurst], all inside the exact same button footprint.
 */
@Composable
fun VelaMorphSubmitButton(
    label: String,
    phase: VelaSubmitPhase,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    successLabel: String = "已完成",
    minWidth: Dp = 148.dp,
    height: Dp = 46.dp,
    containerColor: Color = VelaThemeTokens.colors.brandPrimary,
    contentColor: Color = VelaThemeTokens.colors.onBrandPrimary,
) {
    val colors = VelaThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && phase == VelaSubmitPhase.IDLE) 0.95f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "morph_scale",
    )
    val targetBg = when (phase) {
        VelaSubmitPhase.SUCCESS -> colors.accentBlue
        else -> if (enabled) containerColor else colors.surfaceElevated
    }
    val animatedBg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "morph_bg",
    )
    val targetContent = when (phase) {
        VelaSubmitPhase.SUCCESS -> Color.White
        else -> if (enabled) contentColor else colors.textSecondary
    }
    val animatedWidth by animateDpAsState(
        targetValue = when (phase) {
            VelaSubmitPhase.LOADING -> height
            VelaSubmitPhase.SUCCESS -> minWidth
            VelaSubmitPhase.IDLE -> minWidth
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "morph_width",
    )

    LaunchedEffect(phase) {
        if (phase == VelaSubmitPhase.SUCCESS) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier
                .scale(scale)
                .height(height)
                .defaultMinSize(minWidth = animatedWidth)
                .clip(CircleShape)
                .clickable(
                    enabled = enabled && phase == VelaSubmitPhase.IDLE,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    },
                ),
            shape = CircleShape,
            color = animatedBg,
        ) {
            Box(
                modifier = Modifier.padding(horizontal = if (phase == VelaSubmitPhase.LOADING) 0.dp else 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = phase,
                    transitionSpec = {
                        (fadeIn(tween(180)) + scaleIn(tween(200), initialScale = 0.86f))
                            .togetherWith(fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.86f))
                    },
                    label = "morph_content",
                ) { current ->
                    when (current) {
                        VelaSubmitPhase.IDLE -> Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = targetContent,
                            maxLines = 1,
                        )
                        VelaSubmitPhase.LOADING -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.2.dp,
                            color = targetContent,
                        )
                        VelaSubmitPhase.SUCCESS -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = targetContent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = successLabel,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = targetContent,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        VelaParticleBurst(
            triggerKey = if (phase == VelaSubmitPhase.SUCCESS) 1 else 0,
            modifier = Modifier.size(height * 2.1f),
        )
    }
}

/**
 * 2. 果冻开关（Jelly Spring Switch）:
 * Smooth Apple-proportioned toggle whose thumb stretches horizontally mid-travel and rebounds
 * cleanly with spring physics + subtle haptic tick.
 */
@Composable
fun VelaJellySwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = VelaThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    val trackWidth = 52.dp
    val trackHeight = 31.dp
    val thumbBase = 25.dp
    val padding = 3.dp

    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "jelly_progress",
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.outlineSubtle.copy(alpha = 0.5f)
            checked -> colors.accentBlue
            else -> colors.outlineSubtle
        },
        animationSpec = tween(200),
        label = "jelly_track",
    )
    // Mid-travel horizontal jelly stretch: peaks at progress = 0.5
    val stretchFactor = 1f + (1f - kotlin.math.abs(progress - 0.5f) * 2f).coerceIn(0f, 1f) * 0.34f
    val thumbWidth = thumbBase * stretchFactor
    val maxOffset = trackWidth - padding * 2 - thumbWidth
    val thumbOffsetX = padding + maxOffset * progress.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .size(width = trackWidth, height = trackHeight)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(!checked)
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffsetX)
                .size(width = thumbWidth, height = thumbBase)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (enabled) 1f else 0.72f)),
        )
    }
}

/**
 * 3. 长按确认按钮（Hold-to-Confirm, 1.5s）:
 * Prevents accidental destructive taps (delete / clear / sign out) without interrupting the user
 * with a second confirmation dialog. Hold for [holdDurationMs] to fill the progress ring/bar;
 * release early to spring back and cancel immediately.
 */
@Composable
fun VelaHoldConfirmButton(
    label: String,
    holdingLabel: String = "继续按住确认…",
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    holdDurationMs: Long = 1500L,
    enabled: Boolean = true,
    destructive: Boolean = true,
) {
    val colors = VelaThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var holding by remember { mutableStateOf(false) }

    val accent = if (destructive) colors.danger else colors.accentBlue
    val bg = if (destructive) colors.dangerContainer else colors.accentBlueContainer

    Box(
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(bg.copy(alpha = if (enabled) 1f else 0.5f))
            .border(1.dp, accent.copy(alpha = 0.28f), CircleShape)
            .pointerInput(enabled, holdDurationMs) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        holding = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val job = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = holdDurationMs.toInt(), easing = FastOutSlowInEasing),
                            )
                            if (progress.value >= 0.99f) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirmed()
                                delay(160)
                                progress.snapTo(0f)
                            }
                        }
                        tryAwaitRelease()
                        holding = false
                        if (job.isActive) {
                            job.cancel()
                            scope.launch {
                                progress.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // Progressive fill backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            val fillWidth = size.width * progress.value.coerceIn(0f, 1f)
            if (fillWidth > 0f) {
                drawRect(
                    color = accent.copy(alpha = 0.22f),
                    size = size.copy(width = fillWidth),
                )
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (holding || progress.value > 0.02f) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    drawArc(
                        color = accent.copy(alpha = 0.25f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = accent,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.value.coerceIn(0f, 1f),
                        useCenter = false,
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            Text(
                text = if (holding) holdingLabel else label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = accent,
                maxLines = 1,
            )
        }
    }
}

/**
 * 4. 展开式胶囊入口（Expandable Action Pill）:
 * Single compact entry that reveals grouped secondary options smoothly on demand
 * (progressive disclosure + common region), preventing bloated 15-item menus.
 */
@Composable
fun VelaExpandablePill(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    summaryBadge: String = "",
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "expand_chevron",
    )

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle.copy(alpha = 0.7f)),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = colors.accentBlue,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (summaryBadge.isNotBlank()) {
                    Text(
                        text = summaryBadge,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(dampingRatio = Spring.DampingRatioNoBouncy)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
            ) {
                Column(
                    modifier = Modifier.padding(PaddingValues(start = 14.dp, end = 14.dp, bottom = 12.dp)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

/**
 * 5. 微粒子反馈（Restrained Apple-Blue Particle Burst）:
 * Fires a brief 480ms radial sparkle burst whenever [triggerKey] becomes > 0 and changes.
 * Ideal for pairing success, batch calendar import, and onboarding step checkmarks.
 */
@Composable
fun VelaParticleBurst(
    triggerKey: Int,
    modifier: Modifier = Modifier,
    particleColor: Color = VelaThemeTokens.colors.accentBlue,
) {
    var burstProgress by remember { mutableFloatStateOf(0f) }
    var active by remember { mutableStateOf(false) }

    LaunchedEffect(triggerKey) {
        if (triggerKey <= 0) return@LaunchedEffect
        active = true
        val anim = Animatable(0f)
        anim.animateTo(1f, animationSpec = tween(480, easing = FastOutSlowInEasing)) {
            burstProgress = value
        }
        active = false
        burstProgress = 0f
    }

    if (!active) return
    val secondaryColor = VelaThemeTokens.colors.textSecondary
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxRadius = size.minDimension * 0.46f
        val count = 10
        val alpha = (1f - burstProgress).coerceIn(0f, 1f)
        val dotRadius = (3.4.dp.toPx() * (1f - burstProgress * 0.55f)).coerceAtLeast(1.dp.toPx())
        for (i in 0 until count) {
            val angle = (2.0 * PI * i / count) - PI / 2.0
            val dist = maxRadius * (0.25f + 0.75f * burstProgress)
            val x = center.x + (cos(angle) * dist).toFloat()
            val y = center.y + (sin(angle) * dist).toFloat()
            drawCircle(
                color = (if (i % 2 == 0) particleColor else secondaryColor).copy(alpha = alpha * 0.85f),
                radius = dotRadius,
                center = Offset(x, y),
            )
        }
    }
}
