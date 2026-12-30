package com.dallovers.phoneagent.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentGlyph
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
    weChatConnected: Boolean = false,
    mailConnected: Boolean = false,
    activeWatchCount: Int = 0,
    onOpenWeChatAssistant: () -> Unit = {},
    onOpenMonitor: (() -> Unit)? = null,
    onResetTours: () -> Unit = {},
    onTourAnchors: (grid: Rect, beginner: Rect) -> Unit = { _, _ -> },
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

    // Spotlight anchors for the Settings tab's first-entry tour.
    var gridRect by remember { mutableStateOf(Rect.Zero) }
    var beginnerRect by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(gridRect, beginnerRect) {
        if (gridRect.width > 0f && beginnerRect.width > 0f) onTourAnchors(gridRect, beginnerRect)
    }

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

        // Pareto 2×2: the four high-frequency capabilities, one tap away, live status on every card.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { gridRect = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VelaCapabilityCard(
                    title = "微信助手",
                    tag = "OpenClaw",
                    status = if (weChatConnected) "已连接" else "去扫码绑定",
                    online = weChatConnected,
                    glyph = "chat",
                    onClick = onOpenWeChatAssistant,
                    modifier = Modifier.weight(1f),
                )
                VelaCapabilityCard(
                    title = "后台副屏",
                    status = if (secondaryStatus.available) "已就绪" else "去配对",
                    online = secondaryStatus.available,
                    glyph = "display",
                    onClick = onOpenControl,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VelaCapabilityCard(
                    title = "桌面奶龙",
                    status = if (mascotSettings.enabled) "运行中" else "未开启",
                    online = mascotSettings.enabled,
                    glyph = "spark",
                    onClick = onOpenMascot,
                    modifier = Modifier.weight(1f),
                )
                val mailCount = if (mailConnected) 1 else 0
                val monitorTotal = mailCount + activeWatchCount
                VelaCapabilityCard(
                    title = "邮箱与网站监控",
                    status = if (monitorTotal <= 0) "去配置" else "邮箱${mailCount}·监控${activeWatchCount}",
                    online = monitorTotal > 0,
                    glyph = "bell",
                    onClick = onOpenMonitor ?: onOpenProactiveRules,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        VelaStatHeader(
            modifier = Modifier.padding(top = 14.dp),
            value = "$readyCount/6",
            label = "权限已开启",
            caption = "$statusWord · $shortModelValue · 主动规则 $enabledRulesCount 条",
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { beginnerRect = it.boundsInRoot() },
        ) {
            VelaGroupLabel(text = "入门", topPadding = 20.dp)
            VelaRow(glyph = "play", title = "新手教程与功能介绍", value = "7 步互动", onClick = onOpenOnboarding)
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "spark",
                title = "重置全部页面导览",
                value = "重新导览",
                onClick = onResetTours,
            )
        }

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

/** Apple-style 2×2 capability tile: glyph, live status dot, title and a ≤8-character status phrase. */
@Composable
private fun VelaCapabilityCard(
    title: String,
    status: String,
    online: Boolean,
    glyph: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    val colors = VelaThemeTokens.colors
    val dotColor = if (online) colors.statusOnline else colors.warning
    Surface(
        onClick = onClick,
        modifier = modifier
            .height(112.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${if (tag != null) "$title（$tag）" else title}，$status" },
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceCard,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(colors.accentBlueContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    AgentGlyph(glyph, color = colors.accentBlue, modifier = Modifier.size(16.dp))
                }
                if (!tag.isNullOrBlank()) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.surfaceElevated)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = if (title.length > 5) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes > 0 -> "不到 1 KB"
    else -> "0 KB"
}
