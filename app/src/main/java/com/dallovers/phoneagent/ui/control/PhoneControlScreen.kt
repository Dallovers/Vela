package com.dallovers.phoneagent.ui.control

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.ServiceAvailabilityRules
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.enabledAccessibilityPackages
import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.secondary.SecondaryEngineControlSection
import com.dallovers.phoneagent.secondary.SecondaryPeekBottomSheet
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaDualScreenIllustration
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaPermissionRow
import com.dallovers.phoneagent.ui.components.VelaQuickUnlockBlock
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

@Composable
fun PhoneControlScreen(
    controller: AgentController,
    state: AgentState,
    memoryStore: OwnerMemoryStore,
    secondaryEngine: SecondaryDisplayEngine,
    secondaryStatus: SecondaryDisplayStatus,
    onRefreshEnvironment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    var accessibilityHelp by rememberSaveable { mutableStateOf<String?>(null) }
    var showChannelSettings by rememberSaveable { mutableStateOf(false) }
    var showPeekSheet by remember { mutableStateOf(false) }
    var addingAppRule by remember { mutableStateOf(false) }
    var protectedRuleExplain by remember { mutableStateOf<Pair<String, String>?>(null) }

    val mediaPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    var mediaReady by remember { mutableStateOf(context.checkSelfPermission(mediaPermission) == PackageManager.PERMISSION_GRANTED) }
    val requestMedia = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        mediaReady = granted || context.checkSelfPermission(mediaPermission) == PackageManager.PERMISSION_GRANTED
        if (mediaReady) ProactiveRuntime.start(context)
        onRefreshEnvironment()
    }
    val allFilesReady = Environment.isExternalStorageManager()
    val serviceAvailability = remember(state.connected, secondaryStatus) {
        if (state.connected) ServiceAvailability.READY
        else ServiceAvailabilityRules.of(false, context.enabledAccessibilityPackages(), context.packageName)
    }
    var notificationsOn by remember { mutableStateOf(controller.notificationsEnabled()) }
    val notificationListenerReady = remember(state.connected, secondaryStatus) {
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        enabled.contains(context.packageName)
    }
    val postNotificationReady = if (Build.VERSION.SDK_INT >= 33) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
    val readyCount = listOf(
        serviceAvailability == ServiceAvailability.READY,
        allFilesReady,
        notificationListenerReady,
        mediaReady,
        postNotificationReady && notificationsOn,
        secondaryStatus.available,
    ).count { it }

    if (showPeekSheet) {
        SecondaryPeekBottomSheet(
            engine = secondaryEngine,
            controller = controller,
            state = state,
            onOpenControl = { showChannelSettings = true },
            onDismiss = { showPeekSheet = false },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = 36.dp),
    ) {
        // 1. Light status card: dual-screen state, one primary capsule, one secondary capsule
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceCard,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VelaDualScreenIllustration(connected = secondaryStatus.available)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (secondaryStatus.available) colors.statusOnline else colors.warning)
                            )
                            Text(
                                text = if (secondaryStatus.available) "后台副屏已就绪" else "后台副屏未连接",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                        }
                        Text(
                            text = if (secondaryStatus.available) "不抢你的屏幕" else "配对一次，后台替你办事",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VelaCapsuleButton(
                        text = if (secondaryStatus.available) "偷看副屏" else "连接副屏",
                        onClick = {
                            if (secondaryStatus.available) showPeekSheet = true
                            else showChannelSettings = true
                        },
                        modifier = Modifier.weight(1f),
                    )
                    VelaCapsuleButton(
                        text = if (showChannelSettings) "收起连接设置" else "连接设置",
                        onClick = { showChannelSettings = !showChannelSettings },
                        primary = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (showChannelSettings) {
            Spacer(Modifier.height(10.dp))
            SecondaryEngineControlSection(
                engine = secondaryEngine,
                controller = controller,
                state = state,
                onRefreshEnvironment = onRefreshEnvironment,
            )
        }

        // 2. Execution channel: minimal capsule switch
        VelaGroupLabel(text = "执行方式", topPadding = 22.dp)
        VelaSegmentedControl(
            options = listOf("主屏操控", "副屏不打扰"),
            selectedIndex = if (profile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY) 1 else 0,
            onSelect = { index ->
                memoryStore.setPreferredChannel(
                    if (index == 1) ExecutionChannel.SECONDARY_DISPLAY else ExecutionChannel.MAIN_SCREEN
                )
            },
        )

        // 3. Accessibility service warning (only when not READY)
        if (serviceAvailability != ServiceAvailability.READY) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.warningContainer,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (serviceAvailability == ServiceAvailability.DISABLED) "操作服务已被系统关闭" else "操作服务已开启，正在连接…",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (serviceAvailability == ServiceAvailability.DISABLED) {
                            "到系统无障碍页面重新开启「Vela 操作服务」即可恢复。"
                        } else {
                            "通常几秒内会自动连上。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    VelaCapsuleButton(
                        text = if (serviceAvailability == ServiceAvailability.DISABLED) "去系统无障碍重新开启" else "打开系统无障碍核对",
                        onClick = {
                            accessibilityHelp = runCatching {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                null
                            }.getOrElse { "无法自动打开，请在系统设置里搜索「无障碍」，启用「Vela 操作服务」。" }
                        },
                    )
                }
            }
        }

        // 4. Permission check: plain canvas rows, no subtitles, right-aligned tabular count
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 24.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "权限体检",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$readyCount/6",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = if (readyCount >= 6) colors.textSecondary else colors.warning,
            )
            Text(
                text = "重新检查",
                style = MaterialTheme.typography.labelLarge,
                color = colors.accentBlue,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button, onClick = onRefreshEnvironment)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        // One-tap guided unlock: runtime dialogs, then the system pages one after another.
        VelaQuickUnlockBlock(
            onChanged = onRefreshEnvironment,
            onEnableInAppNotifications = {
                controller.setNotificationsEnabled(true)
                notificationsOn = true
            },
        )
        VelaHairline()
        VelaPermissionRow(
            title = "无障碍操作服务",
            subtitle = "",
            ready = serviceAvailability == ServiceAvailability.READY,
            statusLabel = when (serviceAvailability) {
                ServiceAvailability.READY -> "已连接"
                ServiceAvailability.STARTING -> "连接中"
                ServiceAvailability.DISABLED -> "去开启"
            },
            onClick = {
                accessibilityHelp = runCatching {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    null
                }.getOrElse { "无法自动打开，请在系统设置里搜索「无障碍」，启用「Vela 操作服务」。" }
            },
        )
        VelaHairline()
        VelaPermissionRow(
            title = "通知使用权",
            subtitle = "",
            ready = notificationListenerReady,
            statusLabel = if (notificationListenerReady) "已开启" else "去授权",
            onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            },
        )
        VelaHairline()
        VelaPermissionRow(
            title = "所有文件访问权限",
            subtitle = "",
            ready = allFilesReady,
            statusLabel = if (allFilesReady) "已授权" else "去开启",
            onClick = {
                runCatching {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                    context.startActivity(intent)
                }.onFailure {
                    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }
            },
        )
        VelaHairline()
        VelaPermissionRow(
            title = "相册截屏识别权限",
            subtitle = "",
            ready = mediaReady,
            statusLabel = if (mediaReady) "已授权" else "去授权",
            onClick = { requestMedia.launch(mediaPermission) },
        )
        VelaHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(
                    value = notificationsOn,
                    role = Role.Switch,
                    onValueChange = {
                        controller.setNotificationsEnabled(it)
                        notificationsOn = it
                    },
                )
                .padding(horizontal = 2.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "结果与询问通知",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = notificationsOn, onCheckedChange = null)
        }
        if (notificationsOn) {
            VelaHairline()
            VelaPermissionRow(
                title = "系统通知权限",
                subtitle = "",
                ready = postNotificationReady,
                statusLabel = if (postNotificationReady) "已允许" else "去允许",
                onClick = {
                    if (Build.VERSION.SDK_INT >= 33) {
                        (context as? ComponentActivity)?.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
                    }
                },
            )
        }
        VelaHairline()
        VelaPermissionRow(
            title = "后台副屏",
            subtitle = "",
            ready = secondaryStatus.available,
            statusLabel = if (secondaryStatus.available) "已连接" else "待连接",
            onClick = {
                showChannelSettings = true
                onRefreshEnvironment()
            },
        )
        accessibilityHelp?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }

        // 5. Safety rules: minimal radio rows (no subtitle), app list, action-sheet explanation
        VelaGroupLabel(text = "安全规则", topPadding = 24.dp)
        ApprovalPolicyMode.entries.forEachIndexed { index, mode ->
            val selected = profile.approvalMode == mode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { memoryStore.setApprovalMode(mode) },
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = mode.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    AgentGlyph("check", color = colors.accentBlue, modifier = Modifier.size(17.dp))
                }
            }
            if (index < ApprovalPolicyMode.entries.lastIndex) VelaHairline()
        }
        profile.appRules.forEach { rule ->
            val protectedApp = SensitiveAppShield.isProtectedRule(rule.appName, rule.packageHint)
            val explain = if (protectedApp) SensitiveAppShield.ruleExplanationFor(rule.appName, rule.packageHint) else ""
            val effectivePolicy = if (protectedApp) AppRulePolicy.BLOCK_AUTO else rule.policy
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "shield",
                title = rule.appName,
                subtitle = if (protectedApp) "固定保护 · 不自动操控" else null,
                onClick = {
                    if (protectedApp) {
                        protectedRuleExplain = rule.appName to explain
                    } else {
                        memoryStore.cycleAppRulePolicy(rule.id)
                    }
                },
                trailing = {
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated) {
                        Text(
                            text = if (protectedApp) "已保护" else effectivePolicy.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (protectedApp) colors.danger else colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                },
            )
        }
        VelaHairline(startIndent = 35.dp)
        VelaRow(
            glyph = "plus",
            title = "添加应用规则",
            titleColor = colors.accentBlue,
            onClick = { addingAppRule = true },
            showChevron = false,
        )
    }

    if (addingAppRule) {
        var newAppName by remember { mutableStateOf("") }
        VelaFormSheet(
            title = "添加应用规则",
            confirmLabel = "保存规则",
            onDismiss = { addingAppRule = false },
            onConfirm = {
                memoryStore.addAppRule(newAppName, "", AppRulePolicy.ASK_BEFORE_ACTION)
                newAppName = ""
                addingAppRule = false
            },
            confirmEnabled = newAppName.isNotBlank(),
        ) {
            VelaGroupedField(
                value = newAppName,
                onValueChange = { newAppName = it.take(40) },
                placeholder = "如：浏览器、便签",
                label = "应用名称",
            )
        }
    }

    protectedRuleExplain?.let { (appName, reason) ->
        VelaActionSheet(
            title = "为什么不自动操控$appName？",
            message = reason,
            actions = emptyList(),
            cancelLabel = "知道了",
            onDismiss = { protectedRuleExplain = null },
        )
    }
}
