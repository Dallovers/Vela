package com.dallovers.phoneagent.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSnapshot
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaFloatingNavBarBottomClearance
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
    onOpenOnboarding: () -> Unit = {},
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
        "light" -> "浅色"
        "dark" -> "深色"
        else -> "跟随系统"
    }
    val enabledRulesCount = proactiveSnapshot.rules.count { it.enabled }
    val memoryCount = ownerProfile.courses.size + ownerProfile.habitRules.size + if (ownerProfile.identityNote.isNotBlank()) 1 else 0
    val shortModelValue = when {
        currentModel.isBlank() -> "未配置"
        currentModel.contains("deepseek", ignoreCase = true) -> "DeepSeek"
        else -> currentModel.substringAfterLast('/').take(12)
    }
    val statusWord = when (serviceAvailability) {
        ServiceAvailability.READY -> "运行中"
        ServiceAvailability.STARTING -> "连接中"
        ServiceAvailability.DISABLED -> "待开启"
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
    val accessValue = accessStats?.let { "可留意 ${it.monitored} · 禁止 ${it.forbidden}" } ?: "查看全部"

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = VelaFloatingNavBarBottomClearance + 16.dp),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            modifier = Modifier.padding(start = 2.dp, bottom = 10.dp),
        )

        VelaStatHeader(
            value = "$readyCount/6",
            label = "权限已开启",
            caption = "$statusWord · $shortModelValue · 主动规则 $enabledRulesCount 条",
        )

        VelaGroupLabel(text = "入门", topPadding = 20.dp)
        VelaRow(glyph = "play", title = "新手教程与功能介绍", value = "6 步互动", onClick = onOpenOnboarding)

        VelaGroupLabel(text = "模型与资料")
        VelaRow(glyph = "spark", title = "模型与账号", value = shortModelValue, onClick = onOpenModels)
        VelaHairline(startIndent = 35.dp)
        VelaRow(
            glyph = "user",
            title = "我的资料与偏好",
            value = if (memoryCount > 0) "$memoryCount 项" else "未填写",
            onClick = onOpenProfile,
        )

        VelaGroupLabel(text = "提醒与权限")
        VelaRow(glyph = "bell", title = "应用权限中心", value = accessValue, onClick = onOpenNotifyApps)
        VelaHairline(startIndent = 35.dp)
        VelaRow(
            glyph = "spark",
            title = "主动提醒与通知",
            value = if (enabledRulesCount > 0) "$enabledRulesCount 条规则" else "未启用",
            onClick = onOpenProactiveRules,
        )
        VelaHairline(startIndent = 35.dp)
        VelaRow(
            glyph = "display",
            title = "后台副屏与手机操控",
            value = if (secondaryStatus.available) "已就绪" else "未连接",
            onClick = onOpenControl,
        )

        VelaGroupLabel(text = "桌面与外观")
        VelaRow(
            glyph = "spark",
            title = "桌面悬浮萌宠",
            value = when {
                !mascotSettings.enabled -> "未开启"
                mascotSettings.hasCustomSkin -> mascotSettings.customSkinName.take(8).ifBlank { "自定义皮肤" }
                else -> "奶龙"
            },
            onClick = onOpenMascot,
        )
        VelaHairline(startIndent = 35.dp)
        VelaRow(
            glyph = "shield",
            title = "广告拦截盾",
            value = if (adShieldSnapshot.autoCleanEnabled) "本周 $weeklyBlockedCount 条" else "已关闭",
            onClick = onOpenAdShield,
        )
        VelaHairline(startIndent = 35.dp)
        VelaRow(
            glyph = if (colors.isDark) "moon" else "sun",
            title = "外观主题",
            value = appearanceLabel,
            onClick = onOpenAppearance,
        )

        VelaGroupLabel(text = "文件与记录")
        VelaRow(glyph = "folder", title = "文件与文件夹", value = activeWorkspaceName, onClick = onOpenWorkspaces)
        VelaHairline(startIndent = 35.dp)
        VelaRow(glyph = "file", title = "运行记录与诊断", value = formatBytes(runLogSizeBytes), onClick = onOpenLogs)
        if (onOpenDemoStudio != null) {
            VelaHairline(startIndent = 35.dp)
            VelaRow(glyph = "play", title = "比赛演示台", value = "打开", onClick = onOpenDemoStudio)
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes > 0 -> "不到 1 KB"
    else -> "0 KB"
}
