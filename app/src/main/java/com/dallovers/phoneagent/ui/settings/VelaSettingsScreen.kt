package com.dallovers.phoneagent.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSnapshot
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

@Composable
fun VelaSettingsScreen(
    state: AgentState,
    currentModel: String,
    thinkingEnabled: Boolean,
    appearance: String,
    activeWorkspaceName: String,
    runLogSizeBytes: Long,
    ownerProfile: OwnerMemoryProfile,
    proactiveSnapshot: ProactiveSnapshot,
    secondaryStatus: SecondaryDisplayStatus,
    onOpenModels: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenProactive: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenLogs: () -> Unit,
    serviceAvailability: ServiceAvailability = if (state.connected) ServiceAvailability.READY else ServiceAvailability.DISABLED,
    onOpenDemoStudio: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current

    val mediaPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    val mediaReady = context.checkSelfPermission(mediaPermission) == PackageManager.PERMISSION_GRANTED
    val allFilesReady = Environment.isExternalStorageManager()
    val notificationListenerReady = remember(state.connected) {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().contains(context.packageName)
    }
    val postNotificationReady = if (Build.VERSION.SDK_INT >= 33) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
    val readyCount = listOf(
        state.connected,
        allFilesReady,
        notificationListenerReady,
        mediaReady,
        postNotificationReady,
        secondaryStatus.available,
    ).count { it }

    val appearanceLabel = when (appearance) {
        "light" -> "浅色 · 温润陶瓷"
        "dark" -> "深色 · 深海静夜"
        else -> "跟随系统"
    }
    val enabledRulesCount = proactiveSnapshot.rules.count { it.enabled }
    val memoryCount = ownerProfile.courses.size + ownerProfile.habitRules.size + if (ownerProfile.identityNote.isNotBlank()) 1 else 0

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        // Overview status card (DSH-inspired hub summary)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, if (colors.isDark) colors.outlineSubtle else Color.Transparent),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)))
                    .padding(VelaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(colors.mintPulse))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Vela 本机助手", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            text = currentModel.ifBlank { "尚未配置模型接口" },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (serviceAvailability == ServiceAvailability.READY) colors.mintPulse.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = when (serviceAvailability) {
                                ServiceAvailability.READY -> "服务已连接"
                                ServiceAvailability.STARTING -> "正在连接…"
                                ServiceAvailability.DISABLED -> "待开启服务"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (serviceAvailability == ServiceAvailability.READY) colors.mintPulse else Color.White.copy(alpha = 0.9f),
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OverviewStatPill("权限", "$readyCount/6", Modifier.weight(1f))
                    OverviewStatPill("主动规则", "$enabledRulesCount 条", Modifier.weight(1f))
                    OverviewStatPill("副屏通道", if (secondaryStatus.available) "已就绪" else "未连接", Modifier.weight(1f))
                }
            }
        }

        // Group 1: AI & Model
        SettingsGroupTitle("AI 与模型")
        VelaCard {
            SettingsTileRow(
                glyph = "spark",
                iconTint = colors.brandPrimary,
                title = "模型与 API 配置",
                subtitle = if (thinkingEnabled) "已开启深度思考 · 密钥加密保存在本机" else "配置接口地址、模型名称与密钥",
                value = currentModel.ifBlank { "去配置" },
                valueHighlight = currentModel.isNotBlank(),
                onClick = onOpenModels,
            )
            HorizontalDivider(color = colors.outlineSubtle)
            SettingsTileRow(
                glyph = "chat",
                iconTint = colors.skyInfo,
                title = "主人记忆与偏好",
                subtitle = "身份、关注课程、免打扰时段与习惯规则",
                value = if (memoryCount > 0) "已设 $memoryCount 项" else "未填写",
                valueHighlight = memoryCount > 0,
                onClick = onOpenMemory,
            )
        }

        // Group 2: Phone Control & Permissions
        SettingsGroupTitle("权限与手机操控")
        VelaCard {
            SettingsTileRow(
                glyph = "shield",
                iconTint = colors.mintPulse,
                title = "权限体检与授权管理",
                subtitle = "无障碍、所有文件、通知监听与任务提醒",
                value = "$readyCount/6 就绪",
                valueHighlight = readyCount >= 5,
                onClick = onOpenControl,
            )
            HorizontalDivider(color = colors.outlineSubtle)
            SettingsTileRow(
                glyph = "display",
                iconTint = colors.mintPulse,
                title = "主屏 / 副屏不打扰通道",
                subtitle = "当前偏好：${ownerProfile.preferredChannel.label}",
                value = if (secondaryStatus.available) "副屏就绪" else ownerProfile.preferredChannel.label,
                valueHighlight = secondaryStatus.available,
                onClick = onOpenControl,
            )
            HorizontalDivider(color = colors.outlineSubtle)
            SettingsTileRow(
                glyph = "control",
                iconTint = colors.warning,
                title = "安全确认策略与黑白名单",
                subtitle = ownerProfile.approvalMode.title,
                value = "${ownerProfile.appRules.size} 条规则",
                valueHighlight = false,
                onClick = onOpenControl,
            )
        }

        // Group 3: Autonomy & Appearance
        SettingsGroupTitle("主动能力与外观")
        VelaCard {
            SettingsTileRow(
                glyph = "spark",
                iconTint = colors.mintPulse,
                title = "主动感知与定时巡检",
                subtitle = "通知历史、学习通等白名单应用监听、截屏识别与行动账本",
                value = if (enabledRulesCount > 0) "已启 $enabledRulesCount 条" else "未启用",
                valueHighlight = enabledRulesCount > 0,
                onClick = onOpenProactive,
            )
            HorizontalDivider(color = colors.outlineSubtle)
            SettingsTileRow(
                glyph = "settings",
                iconTint = colors.brandPrimary,
                title = "外观主题",
                subtitle = "浅色温润陶瓷 / 深色深海静夜 / 跟随系统",
                value = appearanceLabel,
                valueHighlight = false,
                onClick = onOpenAppearance,
            )
        }

        // Group 4: Workspace & Diagnostics
        SettingsGroupTitle("数据与诊断")
        VelaCard {
            SettingsTileRow(
                glyph = "folder",
                iconTint = colors.brandPrimary,
                title = "文件与工作区",
                subtitle = "支持 50MB PDF / Office / 图片解析与原件编辑",
                value = activeWorkspaceName,
                valueHighlight = false,
                onClick = onOpenFiles,
            )
            HorizontalDivider(color = colors.outlineSubtle)
            SettingsTileRow(
                glyph = "file",
                iconTint = colors.textSecondary,
                title = "运行日志与诊断导出",
                subtitle = "本地滚动保留 14 天，不含密钥与正文",
                value = formatBytes(runLogSizeBytes),
                valueHighlight = false,
                onClick = onOpenLogs,
            )
            if (onOpenDemoStudio != null) {
                HorizontalDivider(color = colors.outlineSubtle)
                SettingsTileRow(
                    glyph = "play",
                    iconTint = colors.mintPulse,
                    title = "比赛 3 分钟核心闭环演示台",
                    subtitle = "一键预置样例课件、双主动建议卡、跨应用悬浮窗与排版样板",
                    value = "演练",
                    valueHighlight = true,
                    onClick = onOpenDemoStudio,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun OverviewStatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color.White.copy(alpha = 0.11f),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.72f))
            Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        }
    }
}

@Composable
private fun SettingsGroupTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = VelaThemeTokens.colors.textSecondary,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun SettingsTileRow(
    glyph: String,
    iconTint: Color,
    title: String,
    subtitle: String,
    value: String,
    valueHighlight: Boolean,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = iconTint.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
            modifier = Modifier.size(38.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                AgentGlyph(glyph, color = iconTint, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (valueHighlight) colors.mintPulse else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 96.dp),
        )
        Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
