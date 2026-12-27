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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSnapshot
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaIconBadge
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.AdShieldSnapshot
import com.dallovers.phoneagent.v05.MascotSettings
import com.dallovers.phoneagent.v05.V05UiLogic
import com.dallovers.phoneagent.v05.VelaV05Controller
import kotlinx.coroutines.flow.MutableStateFlow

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
    /** v0.5 local UI state (mascot / ad shield / notification apps). */
    v05Controller: VelaV05Controller? = null,
    onOpenMascot: () -> Unit = {},
    onOpenAdShield: () -> Unit = {},
    onOpenNotifyApps: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val fallbackMascotFlow = remember { MutableStateFlow(MascotSettings()) }
    val fallbackAdFlow = remember { MutableStateFlow(AdShieldSnapshot()) }
    val mascotSettings by (v05Controller?.mascot ?: fallbackMascotFlow).collectAsStateWithLifecycle()
    val adShieldSnapshot by (v05Controller?.adShield ?: fallbackAdFlow).collectAsStateWithLifecycle()
    val weeklyBlockedCount = remember(adShieldSnapshot.events) {
        V05UiLogic.weeklyAdCount(adShieldSnapshot.events, System.currentTimeMillis())
    }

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
        "light" -> "极净瓷白"
        "dark" -> "黑曜深墨"
        else -> "跟随系统"
    }
    val enabledRulesCount = proactiveSnapshot.rules.count { it.enabled }
    val memoryCount = ownerProfile.courses.size + ownerProfile.habitRules.size + if (ownerProfile.identityNote.isNotBlank()) 1 else 0
    val shortModelValue = when {
        currentModel.isBlank() -> "去配置"
        currentModel.contains("deepseek", ignoreCase = true) -> "DeepSeek"
        else -> currentModel.substringAfterLast('/').take(12)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Large crisp header matching flagship light/dark reference
        Text(
            text = "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
        )

        // Deep Ink Teal "Vela 本机助手" Status Hub Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.heroStart,
            shadowElevation = if (colors.isDark) 0.dp else 3.dp,
            border = if (colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)))
                    .padding(VelaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "Vela 本机助手",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            text = currentModel.ifBlank { "尚未配置模型接口" },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (serviceAvailability == ServiceAvailability.READY) colors.mintPulse else Color.White.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = when (serviceAvailability) {
                                ServiceAvailability.READY -> "运行中"
                                ServiceAvailability.STARTING -> "连接中…"
                                ServiceAvailability.DISABLED -> "待开启"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.14f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    HeroMetricColumn("权限", "$readyCount/6", Modifier.weight(1f))
                    HeroMetricColumn("主动规则", "$enabledRulesCount", Modifier.weight(1f))
                    HeroMetricColumn("后台副屏", if (secondaryStatus.available) "已就绪" else "未连接", Modifier.weight(1f))
                }
            }
        }

        // Group 0: v0.5 highlights — prominent right under the status hub so they are easy to find
        Text(
            text = "新功能 · 萌宠与通知",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            SettingsTileRow(
                glyph = "spark",
                badgeColor = Color(0xFF10B981),
                title = "桌面悬浮萌宠",
                value = when {
                    !mascotSettings.enabled -> "未开启"
                    mascotSettings.hasCustomSkin -> mascotSettings.customSkinName.take(8).ifBlank { "自定义皮肤" }
                    else -> "奶龙（默认）"
                },
                valueHighlight = mascotSettings.enabled,
                onClick = onOpenMascot,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
            SettingsTileRow(
                glyph = "shield",
                badgeColor = Color(0xFF14B8A6),
                title = "广告拦截盾",
                value = if (adShieldSnapshot.autoCleanEnabled) "本周 $weeklyBlockedCount 条" else "已关闭",
                valueHighlight = adShieldSnapshot.autoCleanEnabled,
                onClick = onOpenAdShield,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
            SettingsTileRow(
                glyph = "bell",
                badgeColor = Color(0xFF0EA5E9),
                title = "全应用通知管理",
                value = "允许 ${proactiveSnapshot.whitelist.size} 个",
                valueHighlight = false,
                onClick = onOpenNotifyApps,
            )
        }

        // Group 1: AI & Memory
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            SettingsTileRow(
                glyph = "spark",
                badgeColor = Color(0xFF0EA5E9),
                title = "模型与接口配置",
                value = shortModelValue,
                valueHighlight = currentModel.isNotBlank(),
                onClick = onOpenModels,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
            SettingsTileRow(
                glyph = "user",
                badgeColor = Color(0xFF4F46E5),
                title = "我的资料与偏好",
                value = if (memoryCount > 0) "$memoryCount 项" else "未填写",
                valueHighlight = false,
                onClick = onOpenMemory,
            )
        }

        // Group 2: Dual-Screen Control & Permissions
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            SettingsTileRow(
                glyph = "display",
                badgeColor = Color(0xFF10B981),
                title = "后台副屏与手机操控",
                value = if (secondaryStatus.available) "已就绪" else ownerProfile.preferredChannel.label,
                valueHighlight = secondaryStatus.available,
                onClick = onOpenControl,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
            SettingsTileRow(
                glyph = "shield",
                badgeColor = Color(0xFFF59E0B),
                title = "权限体检与安全边界",
                value = "$readyCount/6",
                valueHighlight = readyCount >= 5,
                onClick = onOpenControl,
            )
        }

        // Group 3: Proactive & Appearance
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            SettingsTileRow(
                glyph = "bell",
                badgeColor = Color(0xFF475569),
                title = "主动提醒与通知",
                value = if (enabledRulesCount > 0) "$enabledRulesCount 条" else "未启用",
                valueHighlight = false,
                onClick = onOpenProactive,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
            SettingsTileRow(
                glyph = if (colors.isDark) "moon" else "sun",
                badgeColor = Color(0xFF7C3AED),
                title = "外观主题",
                value = appearanceLabel,
                valueHighlight = false,
                onClick = onOpenAppearance,
            )
        }

        // Group 4: Files, Logs & Demo Studio
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            SettingsTileRow(
                glyph = "folder",
                badgeColor = Color(0xFF0F766E),
                title = "文件与文件夹",
                value = activeWorkspaceName,
                valueHighlight = false,
                onClick = onOpenFiles,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
            SettingsTileRow(
                glyph = "file",
                badgeColor = Color(0xFF64748B),
                title = "运行记录与诊断",
                value = formatBytes(runLogSizeBytes),
                valueHighlight = false,
                onClick = onOpenLogs,
            )
            if (onOpenDemoStudio != null) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(start = 48.dp))
                SettingsTileRow(
                    glyph = "play",
                    badgeColor = Color(0xFF059669),
                    title = "比赛演示台",
                    value = "演练",
                    valueHighlight = true,
                    onClick = onOpenDemoStudio,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun HeroMetricColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.68f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsTileRow(
    glyph: String,
    badgeColor: Color,
    title: String,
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
            .padding(vertical = 10.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VelaIconBadge(
            glyph = glyph,
            badgeColor = badgeColor,
            size = 34.dp,
            iconSize = 17.dp,
            cornerRadius = 9.dp,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (valueHighlight) FontWeight.SemiBold else FontWeight.Normal,
            color = if (valueHighlight) colors.mintPulse else colors.textSecondary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 124.dp),
        )
        Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary.copy(alpha = 0.7f))
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes > 0 -> "不到 1 KB"
    else -> "0 KB"
}
