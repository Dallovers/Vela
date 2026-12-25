package com.dallovers.phoneagent.ui.settings

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.PracticeActivity
import com.dallovers.phoneagent.TaskSession
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

private data class FeatureTile(
    val glyph: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
    val onClick: () -> Unit,
)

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
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("全部功能", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
            Text("Vela 的核心能力与系统入口，都在这里", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }

        // Current session banner (DSH 12-features style)
        Surface(
            onClick = onOpenCurrentChat,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.outlineSubtle),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = colors.mintContainer,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AgentGlyph("chat", color = colors.mintPulse, modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = currentSession?.title ?: "开始新对话",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (currentSession != null) "当前打开的对话" else "直接发送消息或语音交代任务",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Text("›", style = MaterialTheme.typography.titleLarge, color = colors.textSecondary)
            }
        }

        FeatureSection(
            title = "自主与手机操控",
            tiles = listOf(
                FeatureTile(
                    glyph = "spark",
                    title = "主动中心",
                    subtitle = if (pendingProactiveCount > 0) "$pendingProactiveCount 项待你确认的发现" else "简报、感知规则与账本",
                    accent = colors.mintPulse,
                    onClick = onOpenProactive,
                ),
                FeatureTile(
                    glyph = "display",
                    title = "副屏不打扰",
                    subtitle = if (secondaryAvailable) "虚拟副屏已就绪" else "后台虚拟屏与通道检测",
                    accent = colors.mintPulse,
                    onClick = onOpenControl,
                ),
                FeatureTile(
                    glyph = "shield",
                    title = "权限与安全",
                    subtitle = "权限体检、确认策略与名单",
                    accent = colors.brandPrimary,
                    onClick = onOpenControl,
                ),
                FeatureTile(
                    glyph = "phone",
                    title = "本地安全练习",
                    subtitle = "无副作用演练点击与输入",
                    accent = colors.skyInfo,
                    onClick = { context.startActivity(Intent(context, PracticeActivity::class.java)) },
                ),
            ),
        )

        FeatureSection(
            title = "文档、记忆与对话",
            tiles = listOf(
                FeatureTile(
                    glyph = "folder",
                    title = "本机文件工作区",
                    subtitle = "50MB PDF / Office 解析",
                    accent = colors.brandPrimary,
                    onClick = onOpenFiles,
                ),
                FeatureTile(
                    glyph = "chat",
                    title = "主人记忆库",
                    subtitle = "课程、目录、免打扰与习惯",
                    accent = colors.skyInfo,
                    onClick = onOpenMemory,
                ),
                FeatureTile(
                    glyph = "control",
                    title = "对话进度详情",
                    subtitle = if (currentSession != null) "步骤、记住的信息与产物" else "打开对话后可查看轨迹",
                    accent = colors.brandPrimary,
                    onClick = if (currentSession != null) onOpenSessionDetail else onOpenCurrentChat,
                ),
                FeatureTile(
                    glyph = "file",
                    title = "运行诊断日志",
                    subtitle = "查看本地记录与导出 JSONL",
                    accent = colors.textSecondary,
                    onClick = onOpenLogs,
                ),
            ),
        )

        FeatureSection(
            title = "模型与系统设置",
            tiles = listOf(
                FeatureTile(
                    glyph = "spark",
                    title = "模型配置",
                    subtitle = "接口地址、多套配置与思考",
                    accent = colors.brandPrimary,
                    onClick = onOpenModels,
                ),
                FeatureTile(
                    glyph = "settings",
                    title = "全部设置",
                    subtitle = "外观主题、模型与权限总览",
                    accent = colors.textPrimary,
                    onClick = onOpenSettings,
                ),
                FeatureTile(
                    glyph = "image",
                    title = "外观主题",
                    subtitle = "极净瓷白浅色 / 黑曜深墨",
                    accent = colors.mintPulse,
                    onClick = onOpenAppearance,
                ),
                FeatureTile(
                    glyph = "play",
                    title = "比赛 3 分钟演示台",
                    subtitle = "一键演练课件、主动卡与悬浮窗",
                    accent = colors.mintPulse,
                    onClick = onOpenDemoStudio,
                ),
            ),
        )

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
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = tile.accent.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                modifier = Modifier.size(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    AgentGlyph(tile.glyph, color = tile.accent, modifier = Modifier.size(19.dp))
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
