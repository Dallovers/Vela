package com.dallovers.phoneagent.ui.control

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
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
import com.dallovers.phoneagent.ui.components.QuickPermission
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaJellySwitch
import com.dallovers.phoneagent.ui.components.VelaMorphSubmitButton
import com.dallovers.phoneagent.ui.components.VelaParticleBurst
import com.dallovers.phoneagent.ui.components.VelaPermissionRow
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.components.VelaSubmitPhase
import com.dallovers.phoneagent.ui.components.isQuickPermissionReady
import com.dallovers.phoneagent.ui.components.openQuickPermissionPage
import com.dallovers.phoneagent.ui.components.rememberQuickPermissionUnlocker
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.delay

@Composable
fun PhoneControlScreen(
    controller: AgentController,
    state: AgentState,
    memoryStore: OwnerMemoryStore,
    secondaryEngine: SecondaryDisplayEngine,
    secondaryStatus: SecondaryDisplayStatus,
    onRefreshEnvironment: () -> Unit,
    modifier: Modifier = Modifier,
    autoOpenChannelSettings: Boolean = false,
    onAutoOpenChannelSettingsConsumed: () -> Unit = {},
    showPairingSuccess: Boolean = false,
    onPairingSuccessShown: () -> Unit = {},
) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var accessibilityHelp by rememberSaveable { mutableStateOf<String?>(null) }
    var showChannelSettings by rememberSaveable { mutableStateOf(false) }
    var showPeekSheet by remember { mutableStateOf(false) }
    var addingAppRule by remember { mutableStateOf(false) }
    var protectedRuleExplain by remember { mutableStateOf<Pair<String, String>?>(null) }
    var permTick by remember { mutableIntStateOf(0) }
    var notificationsOn by remember { mutableStateOf(controller.notificationsEnabled()) }
    val haptic = LocalHapticFeedback.current
    var pairingPhase by remember { mutableStateOf(VelaSubmitPhase.IDLE) }
    var pairingBurstKey by remember { mutableIntStateOf(0) }
    var unlockFinished by remember { mutableStateOf(false) }
    var unlockWasRunning by remember { mutableStateOf(false) }
    var pairingBannerVisible by remember { mutableStateOf(false) }

    LaunchedEffect(pairingPhase) {
        if (pairingPhase == VelaSubmitPhase.LOADING) {
            delay(900)
            if (secondaryStatus.available) {
                pairingPhase = VelaSubmitPhase.SUCCESS
            } else {
                pairingPhase = VelaSubmitPhase.IDLE
            }
        } else if (pairingPhase == VelaSubmitPhase.SUCCESS) {
            delay(1600)
            pairingPhase = VelaSubmitPhase.IDLE
        }
    }
    LaunchedEffect(secondaryStatus.available) {
        if (!secondaryStatus.available && pairingPhase == VelaSubmitPhase.SUCCESS) pairingPhase = VelaSubmitPhase.IDLE
    }
    LaunchedEffect(showPairingSuccess) {
        if (showPairingSuccess) {
            pairingBannerVisible = true
            pairingPhase = VelaSubmitPhase.SUCCESS
            pairingBurstKey += 1
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            delay(4200)
            pairingBannerVisible = false
            pairingPhase = VelaSubmitPhase.IDLE
            onPairingSuccessShown()
        }
    }

    LaunchedEffect(autoOpenChannelSettings) {
        if (autoOpenChannelSettings) {
            showChannelSettings = true
            onAutoOpenChannelSettingsConsumed()
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) permTick++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mediaPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    val requestMedia = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permTick++
        if (granted || context.checkSelfPermission(mediaPermission) == PackageManager.PERMISSION_GRANTED) ProactiveRuntime.start(context)
        onRefreshEnvironment()
    }
    val requestPostNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permTick++
        onRefreshEnvironment()
    }
    val serviceAvailability = remember(state.connected, secondaryStatus, permTick) {
        if (state.connected) ServiceAvailability.READY
        else com.dallovers.phoneagent.ServiceAvailabilityRules.of(false, context.enabledAccessibilityPackages(), context.packageName)
    }
    val accessibilityReady = remember(permTick, state.connected) {
        state.connected || context.isQuickPermissionReady(QuickPermission.ACCESSIBILITY)
    }
    val notificationListenerReady = remember(permTick) { context.isQuickPermissionReady(QuickPermission.NOTIFICATION_LISTENER) }
    val allFilesReady = remember(permTick) { context.isQuickPermissionReady(QuickPermission.ALL_FILES) }
    val batteryReady = remember(permTick) { context.isQuickPermissionReady(QuickPermission.BATTERY) }
    val mediaPermissionReady = remember(permTick, mediaPermission) {
        context.checkSelfPermission(mediaPermission) == PackageManager.PERMISSION_GRANTED
    }
    val postNotificationReady = remember(permTick) {
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val groupReadyCount = listOf(
        notificationListenerReady,
        postNotificationReady,
        allFilesReady,
        mediaPermissionReady,
        batteryReady,
    ).count { it }
    val pendingCount = listOf(
        accessibilityReady,
        notificationListenerReady,
        postNotificationReady,
        allFilesReady,
        mediaPermissionReady,
        batteryReady,
    ).count { !it }
    val unlockSelection = buildSet {
        if (!accessibilityReady) add(QuickPermission.ACCESSIBILITY)
        if (!notificationListenerReady) add(QuickPermission.NOTIFICATION_LISTENER)
        if (!postNotificationReady || !mediaPermissionReady) add(QuickPermission.RUNTIME)
        if (!allFilesReady) add(QuickPermission.ALL_FILES)
        if (!batteryReady) add(QuickPermission.BATTERY)
    }
    val unlocker = rememberQuickPermissionUnlocker(onChanged = {
        permTick++
        onRefreshEnvironment()
    })

    LaunchedEffect(unlocker.running) {
        if (unlockWasRunning && !unlocker.running) {
            unlockFinished = true
            delay(1500)
            unlockFinished = false
        }
        unlockWasRunning = unlocker.running
    }

    fun openGate(gate: QuickPermission) {
        val opened = context.openQuickPermissionPage(gate)
        permTick++
        if (gate == QuickPermission.ACCESSIBILITY && !opened) {
            accessibilityHelp = "无法自动打开，请在系统设置里搜索「无障碍」，启用「Vela 操作服务」。"
        }
    }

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
            .padding(top = 12.dp, bottom = 36.dp),
    ) {
        // v0.9 Apple-style pairing success banner + restrained particle burst.
        AnimatedVisibility(
            visible = pairingBannerVisible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.accentBlueContainer,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(colors.accentBlue),
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("check", color = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "后台副屏已配对成功",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onAccentBlueContainer,
                            )
                            Text(
                                text = "以后可以在后台默默替你干活，不抢屏幕",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onAccentBlueContainer.copy(alpha = 0.82f),
                            )
                        }
                    }
                }
                VelaParticleBurst(
                    triggerKey = pairingBurstKey,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).size(104.dp),
                    particleColor = colors.accentBlue,
                )
            }
        }

        // Group 1 · core control channels: secondary display + accessibility first.
        VelaGroupLabel(text = "核心操控通道", topPadding = 4.dp)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceCard,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (secondaryStatus.available) colors.statusOnline else colors.warning),
                        )
                        Text(
                            text = "后台副屏",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (secondaryStatus.available) "已就绪" else "未连接",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (secondaryStatus.available) colors.textSecondary else colors.warning,
                        )
                    }
                    Text(
                        text = "后台隐形分屏，不抢当前屏幕",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (secondaryStatus.available) {
                            VelaCapsuleButton(
                                text = "偷看副屏",
                                onClick = { showPeekSheet = true },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            VelaMorphSubmitButton(
                                label = "配对后台副屏",
                                phase = pairingPhase,
                                onClick = {
                                    pairingPhase = VelaSubmitPhase.LOADING
                                    showChannelSettings = true
                                    onRefreshEnvironment()
                                },
                                successLabel = "已配对成功",
                                minWidth = 120.dp,
                                height = 46.dp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        VelaCapsuleButton(
                            text = if (showChannelSettings) "收起连接设置" else "连接设置",
                            onClick = {
                                showChannelSettings = !showChannelSettings
                                if (showChannelSettings) onRefreshEnvironment()
                            },
                            primary = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                VelaHairline(startIndent = 16.dp)
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaPermissionRow(
                        title = "无障碍操作服务",
                        subtitle = "",
                        ready = accessibilityReady,
                        statusLabel = when {
                            serviceAvailability == ServiceAvailability.READY -> "已连接"
                            serviceAvailability == ServiceAvailability.STARTING -> "连接中"
                            accessibilityReady -> "已开启"
                            else -> "去开启"
                        },
                        onClick = { openGate(QuickPermission.ACCESSIBILITY) },
                    )
                }
                accessibilityHelp?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                    )
                }
                VelaHairline(startIndent = 16.dp)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "执行方式",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    VelaSegmentedControl(
                        options = listOf("主屏操控", "副屏不打扰"),
                        selectedIndex = if (profile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY) 1 else 0,
                        onSelect = { index ->
                            memoryStore.setPreferredChannel(
                                if (index == 1) ExecutionChannel.SECONDARY_DISPLAY else ExecutionChannel.MAIN_SCREEN,
                            )
                        },
                    )
                }
            }
        }
        if (showChannelSettings) {
            Spacer(Modifier.height(12.dp))
            SecondaryEngineControlSection(
                engine = secondaryEngine,
                controller = controller,
                state = state,
                onRefreshEnvironment = onRefreshEnvironment,
            )
        }

        // Group 2 · basic permissions merged into one list, one-tap completion only when needed.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 24.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "基础权限",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$groupReadyCount/5",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = if (groupReadyCount >= 5) colors.textSecondary else colors.warning,
            )
            Text(
                text = "重新检查",
                style = MaterialTheme.typography.labelLarge,
                color = colors.accentBlue,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) {
                        permTick++
                        onRefreshEnvironment()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceCard,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaPermissionRow(
                        title = "通知使用权",
                        subtitle = "",
                        ready = notificationListenerReady,
                        statusLabel = if (notificationListenerReady) "已开启" else "去授权",
                        onClick = { openGate(QuickPermission.NOTIFICATION_LISTENER) },
                    )
                }
                VelaHairline(startIndent = 16.dp)
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaPermissionRow(
                        title = "系统通知权限",
                        subtitle = "",
                        ready = postNotificationReady,
                        statusLabel = if (postNotificationReady) "已允许" else "去允许",
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 33) {
                                requestPostNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                permTick++
                            }
                        },
                    )
                }
                VelaHairline(startIndent = 16.dp)
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaPermissionRow(
                        title = "所有文件访问",
                        subtitle = "",
                        ready = allFilesReady,
                        statusLabel = if (allFilesReady) "已授权" else "去开启",
                        onClick = { openGate(QuickPermission.ALL_FILES) },
                    )
                }
                VelaHairline(startIndent = 16.dp)
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaPermissionRow(
                        title = "相册截屏识别",
                        subtitle = "",
                        ready = mediaPermissionReady,
                        statusLabel = if (mediaPermissionReady) "已授权" else "去授权",
                        onClick = { requestMedia.launch(mediaPermission) },
                    )
                }
                VelaHairline(startIndent = 16.dp)
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaPermissionRow(
                        title = "后台运行",
                        subtitle = "",
                        ready = batteryReady,
                        statusLabel = if (batteryReady) "已允许" else "去开启",
                        onClick = { openGate(QuickPermission.BATTERY) },
                    )
                }
                if (pendingCount > 0) {
                    VelaHairline(startIndent = 16.dp)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VelaMorphSubmitButton(
                            label = "一键补齐未开权限",
                            phase = when {
                                unlocker.running -> VelaSubmitPhase.LOADING
                                unlockFinished -> VelaSubmitPhase.SUCCESS
                                else -> VelaSubmitPhase.IDLE
                            },
                            onClick = {
                                unlocker.start(
                                    selected = unlockSelection,
                                    onEnableInApp = {
                                        controller.setNotificationsEnabled(true)
                                        notificationsOn = true
                                    },
                                )
                            },
                            enabled = unlockSelection.isNotEmpty(),
                            successLabel = if (pendingCount == 0) "全部就绪" else "已补齐",
                            minWidth = 240.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (unlocker.running) {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "正在开启 ${(unlocker.unlockedCount + 1).coerceAtMost(unlocker.totalCount)}/${unlocker.totalCount}"
                                        + " · ${unlocker.current?.label.orEmpty()}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "停止",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable(role = Role.Button) { unlocker.stop() }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        } else if (pendingCount > 1) {
                            Text(
                                text = "还有 $pendingCount 项没开",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(start = 2.dp),
                            )
                        }
                        if (unlocker.message.isNotBlank()) {
                            Text(
                                text = unlocker.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }

        // Group 3 · notifications and safety rules live together.
        VelaGroupLabel(text = "通知与安全规则", topPadding = 24.dp)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceCard,
        ) {
            Column(Modifier.fillMaxWidth()) {
                JellySwitchRow(
                    title = "结果与询问通知",
                    checked = notificationsOn,
                    onCheckedChange = {
                        controller.setNotificationsEnabled(it)
                        notificationsOn = it
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                VelaHairline(startIndent = 16.dp)
                Text(
                    text = "安全规则",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp),
                )
                Column(Modifier.padding(horizontal = 14.dp)) {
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
                                .padding(vertical = 8.dp),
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
                        if (index < ApprovalPolicyMode.entries.lastIndex) VelaHairline(startIndent = 0.dp)
                    }
                }
                profile.appRules.forEach { rule ->
                    val protectedApp = SensitiveAppShield.isProtectedRule(rule.appName, rule.packageHint)
                    val explain = if (protectedApp) SensitiveAppShield.ruleExplanationFor(rule.appName, rule.packageHint) else ""
                    val effectivePolicy = if (protectedApp) AppRulePolicy.BLOCK_AUTO else rule.policy
                    VelaHairline(startIndent = 16.dp)
                    Box(Modifier.padding(horizontal = 12.dp)) {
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
                }
                VelaHairline(startIndent = 16.dp)
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VelaRow(
                        glyph = "plus",
                        title = "添加应用规则",
                        titleColor = colors.accentBlue,
                        onClick = { addingAppRule = true },
                        showChevron = false,
                    )
                }
            }
        }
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


@Composable
private fun JellySwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        VelaJellySwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
