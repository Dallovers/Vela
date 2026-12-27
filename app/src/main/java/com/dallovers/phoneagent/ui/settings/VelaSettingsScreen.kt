package com.dallovers.phoneagent.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSnapshot
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.AdShieldSnapshot
import com.dallovers.phoneagent.v05.AppAccessCenter
import com.dallovers.phoneagent.v05.AppAccessStats
import com.dallovers.phoneagent.v05.AppAccessUiLogic
import com.dallovers.phoneagent.v05.MascotSettings
import com.dallovers.phoneagent.v05.V05UiLogic
import com.dallovers.phoneagent.v05.VelaV05Controller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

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
    /** Independent secondary pages — never jump to the Files / Proactive bottom tabs. */
    onOpenProactiveRules: () -> Unit,
    onOpenWorkspaces: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenLogs: () -> Unit,
    serviceAvailability: ServiceAvailability = if (state.connected) ServiceAvailability.READY else ServiceAvailability.DISABLED,
    onOpenDemoStudio: (() -> Unit)? = null,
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
        currentModel.isBlank() -> "未配置"
        currentModel.contains("deepseek", ignoreCase = true) -> "DeepSeek"
        else -> currentModel.substringAfterLast('/').take(12)
    }

    // Real permission/listening statistics from the 4-level app access store.
    val accessStats by produceState<AppAccessStats?>(initialValue = null, proactiveSnapshot.whitelist, ownerProfile) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val accessStore = AppAccessCenter.store(context)
                AppAccessCenter.ensureLegacyMigrated(
                    context = context,
                    store = accessStore,
                    whitelist = proactiveSnapshot.whitelist,
                    appRules = ownerProfile.appRules,
                    approvalMode = ownerProfile.approvalMode,
                )
                val rows = AppAccessCenter.rows(context, accessStore.snapshot())
                AppAccessUiLogic.stats(rows)
            }.getOrNull()
        }
    }
    val accessValue = accessStats?.let { "可留意 ${it.monitored} · 禁止 ${it.forbidden}" } ?: "查看全部应用"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp).then(Modifier.padding(bottom = 8.dp)),
        )

        // Status hub: solid brand surface, calm neutral status pill.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.heroStart,
            border = if (colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(VelaSpacing.xl),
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
                            color = colors.onUserBubble,
                        )
                        Text(
                            text = currentModel.ifBlank { "还没有配置模型" },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onUserBubble.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.onUserBubble.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = when (serviceAvailability) {
                                ServiceAvailability.READY -> "运行中"
                                ServiceAvailability.STARTING -> "连接中…"
                                ServiceAvailability.DISABLED -> "待开启"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = colors.onUserBubble,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.onUserBubble.copy(alpha = 0.14f))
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

        SettingsGroupTitle("模型与资料")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            SettingsTileRow(
                glyph = "spark",
                title = "模型与账号",
                value = shortModelValue,
                onClick = onOpenModels,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = "user",
                title = "我的资料与偏好",
                value = if (memoryCount > 0) "$memoryCount 项" else "未填写",
                onClick = onOpenProfile,
            )
        }

        SettingsGroupTitle("提醒与权限")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            SettingsTileRow(
                glyph = "bell",
                title = "应用权限中心",
                value = accessValue,
                onClick = onOpenNotifyApps,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = "spark",
                title = "主动提醒与通知",
                value = if (enabledRulesCount > 0) "$enabledRulesCount 条规则" else "未启用",
                onClick = onOpenProactiveRules,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = "display",
                title = "后台副屏与手机操控",
                value = if (secondaryStatus.available) "已就绪" else "未连接",
                onClick = onOpenControl,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = "shield",
                title = "权限体检与安全边界",
                value = "$readyCount/6 已开启",
                onClick = onOpenControl,
            )
        }

        SettingsGroupTitle("桌面与外观")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            SettingsTileRow(
                glyph = "spark",
                title = "桌面悬浮萌宠",
                value = when {
                    !mascotSettings.enabled -> "未开启"
                    mascotSettings.hasCustomSkin -> mascotSettings.customSkinName.take(8).ifBlank { "自定义皮肤" }
                    else -> "奶龙（默认）"
                },
                onClick = onOpenMascot,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = "shield",
                title = "广告拦截盾",
                value = if (adShieldSnapshot.autoCleanEnabled) "本周 $weeklyBlockedCount 条" else "已关闭",
                onClick = onOpenAdShield,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = if (colors.isDark) "moon" else "sun",
                title = "外观主题",
                value = appearanceLabel,
                onClick = onOpenAppearance,
            )
        }

        SettingsGroupTitle("文件与记录")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            SettingsTileRow(
                glyph = "folder",
                title = "文件与文件夹",
                value = activeWorkspaceName,
                onClick = onOpenWorkspaces,
            )
            SettingsRowDivider()
            SettingsTileRow(
                glyph = "file",
                title = "运行记录与诊断",
                value = formatBytes(runLogSizeBytes),
                onClick = onOpenLogs,
            )
            if (onOpenDemoStudio != null) {
                SettingsRowDivider()
                SettingsTileRow(
                    glyph = "play",
                    title = "比赛演示台",
                    value = "打开",
                    onClick = onOpenDemoStudio,
                )
            }
        }

        Spacer(Modifier.size(14.dp))
    }
}

@Composable
private fun SettingsGroupTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = VelaThemeTokens.colors.textSecondary,
        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingsRowDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = VelaThemeTokens.colors.outlineSubtle,
        modifier = Modifier.padding(start = 48.dp),
    )
}

@Composable
private fun HeroMetricColumn(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = VelaThemeTokens.colors
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onUserBubble.copy(alpha = 0.68f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.onUserBubble,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsTileRow(
    glyph: String,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(9.dp),
            color = colors.surfaceElevated,
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                AgentGlyph(glyph, color = colors.textSecondary, modifier = Modifier.size(17.dp))
            }
        }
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
            color = colors.textSecondary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 132.dp),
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
