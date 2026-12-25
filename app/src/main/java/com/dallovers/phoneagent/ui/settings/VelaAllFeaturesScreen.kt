package com.dallovers.phoneagent.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.TaskSession
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

private data class FeatureTile(
    val glyph: String,
    val title: String,
    val subtitle: String,
    val badgeBg: Color,
    val badgeFg: Color,
    val statusText: String = "",
    val onClick: () -> Unit,
)

/**
 * Focused quick-tools hub: removes redundant bottom-tab duplicates and engineering debug tools,
 * keeping only high-frequency shortcuts in a clean solid-surface UI 2.0 layout.
 */
@Composable
fun VelaAllFeaturesScreen(
    currentSession: TaskSession?,
    pendingProactiveCount: Int,
    secondaryAvailable: Boolean,
    onOpenCurrentChat: () -> Unit,
    onOpenSessionDetail: () -> Unit,
    onOpenProactive: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDemoStudio: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors

    // Keep unused callbacks referenced gracefully so MainActivity's signature stays intact.
    @Suppress("UNUSED_EXPRESSION")
    listOf(onOpenSessionDetail, onOpenProactive, onOpenFiles, onOpenLogs, onOpenSettings)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "快捷工具",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            )
            Text(
                text = "常用功能一键直达，底部四个页面里有的这里不重复放",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        // Current conversation resume pill (only when an active session exists)
        if (currentSession != null) {
            Surface(
                onClick = onOpenCurrentChat,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceCard,
                shadowElevation = if (colors.isDark) 0.dp else 1.5.dp,
                border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.mintContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AgentGlyph("chat", color = colors.mintPulse, modifier = Modifier.size(20.dp))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = currentSession.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "继续刚才的对话",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Text("›", style = MaterialTheme.typography.titleLarge, color = colors.textSecondary)
                }
            }
        }

        FeatureSection(
            title = "核心能力",
            tiles = listOf(
                FeatureTile(
                    glyph = "display",
                    title = "后台副屏",
                    subtitle = if (secondaryAvailable) "后台副屏已就绪，不抢你的屏幕" else "配对一次，就能在后台悄悄帮你干活",
                    badgeBg = colors.mintContainer,
                    badgeFg = colors.mintPulse,
                    statusText = if (secondaryAvailable) "已就绪" else "去连接",
                    onClick = onOpenControl,
                ),
                FeatureTile(
                    glyph = "shield",
                    title = "权限一键体检",
                    subtitle = "无障碍、通知和文件读取一键检查",
                    badgeBg = colors.skyContainer,
                    badgeFg = colors.skyInfo,
                    onClick = onOpenControl,
                ),
                FeatureTile(
                    glyph = "chat",
                    title = "主人记忆档案",
                    subtitle = "课程偏好、近期事项与本地备份",
                    badgeBg = colors.warningContainer,
                    badgeFg = colors.warning,
                    onClick = onOpenMemory,
                ),
                FeatureTile(
                    glyph = "spark",
                    title = "模型与思考",
                    subtitle = "切换接口、模型与深度思考",
                    badgeBg = colors.surfaceElevated,
                    badgeFg = colors.brandPrimary,
                    onClick = onOpenModels,
                ),
            ),
        )

        // Secondary clean solid list card: Appearance + Demo Studio
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "外观与演示",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceCard,
                shadowElevation = if (colors.isDark) 0.dp else 1.5.dp,
                border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    CompactFeatureRow(
                        glyph = "image",
                        title = "外观主题",
                        subtitle = "极净瓷白浅色 / 黑曜深墨",
                        badgeBg = colors.surfaceElevated,
                        badgeFg = colors.brandPrimary,
                        onClick = onOpenAppearance,
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = colors.outlineSubtle,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    CompactFeatureRow(
                        glyph = "play",
                        title = "比赛演示台",
                        subtitle = if (pendingProactiveCount > 0) "一键走一遍核心流程（当前有 $pendingProactiveCount 条待确认发现）" else "一键预置样例走完演示",
                        badgeBg = colors.mintContainer,
                        badgeFg = colors.mintPulse,
                        onClick = onOpenDemoStudio,
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun FeatureSection(title: String, tiles: List<FeatureTile>) {
    val colors = VelaThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp),
        )
        tiles.chunked(2).forEach { rowTiles ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowTiles.forEach { tile ->
                    Surface(
                        onClick = tile.onClick,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp),
                        color = colors.surfaceCard,
                        shadowElevation = if (colors.isDark) 0.dp else 1.5.dp,
                        border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = tile.badgeBg,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AgentGlyph(tile.glyph, color = tile.badgeFg, modifier = Modifier.size(19.dp))
                                    }
                                }
                                if (tile.statusText.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = tile.badgeBg,
                                    ) {
                                        Text(
                                            text = tile.statusText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = tile.badgeFg,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = tile.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = tile.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 3,
                                minLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (rowTiles.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CompactFeatureRow(
    glyph: String,
    title: String,
    subtitle: String,
    badgeBg: Color,
    badgeFg: Color,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = badgeBg,
                modifier = Modifier.size(34.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AgentGlyph(glyph, color = badgeFg, modifier = Modifier.size(17.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = colors.textSecondary)
        }
    }
}
