package com.dallovers.phoneagent.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

@Composable
fun VelaCard(
    modifier: Modifier = Modifier,
    containerColor: Color = VelaThemeTokens.colors.surfaceCard,
    borderColor: Color = VelaThemeTokens.colors.outlineSubtle,
    contentPadding: PaddingValues = PaddingValues(VelaSpacing.lg),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val shape = RoundedCornerShape(18.dp)
    val border = if (colors.isDark) {
        BorderStroke(1.dp, borderColor)
    } else {
        BorderStroke(0.5.dp, borderColor)
    }
    val elevation = if (colors.isDark) 0.dp else 1.5.dp
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            shadowElevation = elevation,
            border = border,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            shadowElevation = elevation,
            border = border,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

/**
 * Apple / Linear style vivid solid rounded-square icon badge.
 */
@Composable
fun VelaIconBadge(
    glyph: String,
    badgeColor: Color,
    modifier: Modifier = Modifier,
    iconTint: Color = Color.White,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    cornerRadius: Dp = 10.dp,
) {
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = badgeColor,
    ) {
        Box(contentAlignment = Alignment.Center) {
            AgentGlyph(glyph, color = iconTint, modifier = Modifier.size(iconSize))
        }
    }
}

/**
 * Geometric Vela "V" brand mark — crisp vector sails in deep teal + living emerald.
 */
@Composable
fun VelaBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
) {
    val colors = VelaThemeTokens.colors
    val leftWing = colors.brandPrimary
    val rightWing = colors.mintPulse
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val left = Path().apply {
            moveTo(w * 0.14f, h * 0.18f)
            lineTo(w * 0.38f, h * 0.18f)
            lineTo(w * 0.56f, h * 0.82f)
            lineTo(w * 0.42f, h * 0.82f)
            close()
        }
        val right = Path().apply {
            moveTo(w * 0.62f, h * 0.18f)
            lineTo(w * 0.86f, h * 0.18f)
            lineTo(w * 0.56f, h * 0.82f)
            lineTo(w * 0.45f, h * 0.56f)
            close()
        }
        drawPath(left, leftWing)
        drawPath(right, rightWing)
    }
}

/**
 * Crisp vector illustration of Main Phone + Secondary Virtual Display collaboration.
 */
@Composable
fun VelaDualScreenIllustration(
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val mainStroke = if (colors.isDark) Color(0xFF94A3B8) else Color(0xFFCBD5E1)
    val secondaryStroke = if (connected) colors.mintPulse else mainStroke
    val secondaryFill = if (connected) {
        if (colors.isDark) Color(0xFF0F2E28) else Color(0xFF134E4A)
    } else {
        if (colors.isDark) Color(0xFF1E2631) else Color(0xFF164A5B)
    }
    val mainFill = if (colors.isDark) Color(0xFF1C232D) else Color(0xFF134555)

    Canvas(modifier.size(width = 96.dp, height = 64.dp)) {
        val strokeW = 1.8.dp.toPx()
        // Main phone (left)
        val mainW = 34.dp.toPx()
        val mainH = 56.dp.toPx()
        val mainLeft = 14.dp.toPx()
        val mainTop = 4.dp.toPx()
        drawRoundRect(
            color = mainFill,
            topLeft = Offset(mainLeft, mainTop),
            size = Size(mainW, mainH),
            cornerRadius = CornerRadius(7.dp.toPx()),
        )
        drawRoundRect(
            color = mainStroke,
            topLeft = Offset(mainLeft, mainTop),
            size = Size(mainW, mainH),
            cornerRadius = CornerRadius(7.dp.toPx()),
            style = Stroke(width = strokeW),
        )
        // Top speaker bar on main phone
        drawLine(
            color = mainStroke.copy(alpha = 0.7f),
            start = Offset(mainLeft + mainW * 0.35f, mainTop + 5.dp.toPx()),
            end = Offset(mainLeft + mainW * 0.65f, mainTop + 5.dp.toPx()),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )

        // Secondary virtual display (right, slightly smaller)
        val secW = 26.dp.toPx()
        val secH = 44.dp.toPx()
        val secLeft = 56.dp.toPx()
        val secTop = 10.dp.toPx()
        drawRoundRect(
            color = secondaryFill,
            topLeft = Offset(secLeft, secTop),
            size = Size(secW, secH),
            cornerRadius = CornerRadius(6.dp.toPx()),
        )
        drawRoundRect(
            color = secondaryStroke,
            topLeft = Offset(secLeft, secTop),
            size = Size(secW, secH),
            cornerRadius = CornerRadius(6.dp.toPx()),
            style = Stroke(width = strokeW),
        )
        // Mini content lines inside secondary display
        val lineColor = if (connected) colors.mintPulse.copy(alpha = 0.85f) else mainStroke.copy(alpha = 0.45f)
        drawLine(
            color = lineColor,
            start = Offset(secLeft + 5.dp.toPx(), secTop + 14.dp.toPx()),
            end = Offset(secLeft + secW - 5.dp.toPx(), secTop + 14.dp.toPx()),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = lineColor.copy(alpha = 0.65f),
            start = Offset(secLeft + 5.dp.toPx(), secTop + 21.dp.toPx()),
            end = Offset(secLeft + secW - 9.dp.toPx(), secTop + 21.dp.toPx()),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
        )
        if (connected) {
            drawCircle(
                color = colors.mintPulse,
                radius = 3.dp.toPx(),
                center = Offset(secLeft + secW / 2f, secTop + secH - 8.dp.toPx()),
            )
        }
    }
}

@Composable
fun VelaSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        if (count != null && count > 0) {
            Surface(
                shape = CircleShape,
                color = colors.mintContainer,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onMintContainer,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun VelaStatusPill(
    text: String,
    dotColor: Color,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(6.5.dp).clip(CircleShape).background(dotColor))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = RoundedCornerShape(999.dp),
            color = containerColor,
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(999.dp),
            color = containerColor,
            content = content,
        )
    }
}

@Composable
fun VelaSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceElevated,
        border = if (colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .selectable(
                            selected = selected,
                            onClick = { onSelect(index) },
                            role = Role.Tab,
                        ),
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) colors.surfaceCard else Color.Transparent,
                    shadowElevation = if (selected && !colors.isDark) 2.dp else 0.dp,
                    border = if (selected && colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
                ) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VelaPermissionRow(
    title: String,
    subtitle: String,
    ready: Boolean,
    statusLabel: String,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = if (ready) colors.surfaceElevated else colors.warningContainer,
            modifier = Modifier.size(22.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (ready) {
                    AgentGlyph("check", color = colors.textSecondary, modifier = Modifier.size(13.dp))
                } else {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(colors.warning))
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            text = statusLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = if (ready) colors.textSecondary else colors.warning,
        )
        Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
    }
}

@Composable
fun VelaBreathingDot(
    color: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val alpha = if (active) {
        val transition = rememberInfiniteTransition(label = "velaBreathingDot")
        val value by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dotAlpha",
        )
        value
    } else 1f
    Box(
        modifier
            .size(7.5.dp)
            .alpha(alpha)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun VelaSecondaryBanner(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    pulsing: Boolean = false,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onAction,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.mintContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VelaBreathingDot(color = colors.mintPulse, active = pulsing)
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = colors.onMintContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$actionLabel ›",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (colors.isDark) colors.mintPulse else colors.onMintContainer,
            )
        }
    }
}

data class VelaNavDestination(
    val id: String,
    val label: String,
    val glyph: String,
    val badgeCount: Int = 0,
)

@Composable
fun VelaBottomNavBar(
    destinations: List<VelaNavDestination>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceCard),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEach { dest ->
                val selected = dest.id == selectedId
                val activeColor = colors.brandPrimary
                val tint = if (selected) activeColor else colors.textSecondary
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .selectable(
                            selected = selected,
                            onClick = { onSelect(dest.id) },
                            role = Role.Tab,
                        )
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        AgentGlyph(dest.glyph, color = tint, modifier = Modifier.size(22.dp))
                        if (dest.badgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .offset(x = 6.dp, y = (-3).dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.mintPulse)
                                    .semantics { contentDescription = "${dest.label}有 ${dest.badgeCount} 项待处理" }
                            )
                        }
                    }
                    Text(
                        text = dest.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
