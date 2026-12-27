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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.*
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.secondary.SecondaryEngineControlSection
import com.dallovers.phoneagent.secondary.SecondaryPeekBottomSheet
import com.dallovers.phoneagent.ui.components.VelaBreathingDot
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaDualScreenIllustration
import com.dallovers.phoneagent.ui.components.VelaPermissionRow
import com.dallovers.phoneagent.ui.components.VelaQuickUnlockBlock
import com.dallovers.phoneagent.ui.components.VelaSectionHeader
import com.dallovers.phoneagent.ui.theme.VelaSpacing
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
    var newAppName by remember { mutableStateOf("") }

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
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Dual-screen status hero card: solid brand surface, calm neutral status.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.heroStart,
            border = if (colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                VelaDualScreenIllustration(connected = secondaryStatus.available)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    VelaBreathingDot(
                        color = colors.onUserBubble,
                        active = false,
                    )
                    Text(
                        text = if (secondaryStatus.available) "后台副屏已就绪" else "后台副屏 · 待连接",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onUserBubble,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            if (secondaryStatus.available) showPeekSheet = true
                            else showChannelSettings = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.onUserBubble,
                            contentColor = colors.heroStart,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = if (secondaryStatus.available) "偷看副屏" else "连接副屏",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Surface(
                        onClick = { showChannelSettings = !showChannelSettings },
                        shape = RoundedCornerShape(12.dp),
                        color = colors.onUserBubble.copy(alpha = 0.14f),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (showChannelSettings) "收起连接设置" else "连接设置",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.onUserBubble,
                            )
                        }
                    }
                }
            }
        }

        // Expandable Wireless Dual-Screen Engine Panel (shown when user taps 通道设置 or not yet connected)
        if (showChannelSettings) {
            SecondaryEngineControlSection(
                engine = secondaryEngine,
                controller = controller,
                state = state,
                onRefreshEnvironment = onRefreshEnvironment,
            )
        }

        // 2. Two-Column Channel Selector: 主屏操控 vs 副屏不打扰
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChannelOptionCard(
                title = "主屏操控",
                subtitle = "在当前屏幕执行",
                glyph = "phone",
                selected = profile.preferredChannel == ExecutionChannel.MAIN_SCREEN,
                highlightMint = false,
                onClick = { memoryStore.setPreferredChannel(ExecutionChannel.MAIN_SCREEN) },
                modifier = Modifier.weight(1f),
            )
            ChannelOptionCard(
                title = "副屏不打扰",
                subtitle = if (secondaryStatus.available) "后台副屏已就绪" else "配对一次，后台静静帮你办",
                glyph = "display",
                selected = profile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY,
                highlightMint = true,
                onClick = { memoryStore.setPreferredChannel(ExecutionChannel.SECONDARY_DISPLAY) },
                modifier = Modifier.weight(1f),
            )
        }

        // Accessibility Service Guidance (only when not READY)
        if (serviceAvailability != ServiceAvailability.READY) {
            VelaCard(
                containerColor = colors.warningContainer,
                borderColor = colors.warning.copy(alpha = 0.45f),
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
                        "通常几秒内会自动连上，也可以到系统页面核对。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Button(
                    onClick = {
                        accessibilityHelp = runCatching {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            null
                        }.getOrElse { "无法自动打开，请在系统设置中搜索“无障碍”，启用“Vela 操作服务”。" }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.brandPrimary, contentColor = colors.onBrandPrimary),
                ) {
                    Text(if (serviceAvailability == ServiceAvailability.DISABLED) "去系统无障碍重新开启" else "打开系统无障碍核对")
                }
            }
        }

        // 3. Permission Health Check Card
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "权限体检",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$readyCount/6 已开启",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (readyCount >= 6) colors.textSecondary else colors.warning,
                )
                Spacer(Modifier.width(2.dp))
                TextButton(
                    onClick = onRefreshEnvironment,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) { Text("重新检查", style = MaterialTheme.typography.labelMedium) }
            }
            // One-tap「默认权限」: unlock every gate in a guided pass (runtime dialogs, then the
            // notification-listener / accessibility / files / battery pages one after another).
            VelaQuickUnlockBlock(
                onChanged = onRefreshEnvironment,
                onEnableInAppNotifications = {
                    controller.setNotificationsEnabled(true)
                    notificationsOn = true
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "无障碍操作服务",
                subtitle = when (serviceAvailability) {
                    ServiceAvailability.READY -> "能看懂屏幕并帮你点按"
                    ServiceAvailability.STARTING -> "正在重新连上"
                    ServiceAvailability.DISABLED -> "被系统关掉了，需要重新打开"
                },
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
                    }.getOrElse { "无法自动打开，请在系统设置中搜索“无障碍”，启用“Vela 操作服务”。" }
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "通知使用权",
                subtitle = "读取学习通等应用的通知，挑出要紧事",
                ready = notificationListenerReady,
                statusLabel = if (notificationListenerReady) "已开启" else "去授权",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "所有文件访问权限",
                subtitle = "读课件、PDF 和 Word 文档",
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
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "相册截屏识别权限",
                subtitle = "从新截图里找截止时间和报名链接",
                ready = mediaReady,
                statusLabel = if (mediaReady) "已授权" else "去授权",
                onClick = { requestMedia.launch(mediaPermission) },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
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
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("结果与询问通知", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    Text(
                        text = if (notificationsOn) "任务完成、出错或等你回答时通知" else "已关闭",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Switch(checked = notificationsOn, onCheckedChange = null)
            }
            if (notificationsOn) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "系统通知权限",
                    subtitle = "任务完成或需要你回答时提醒",
                    ready = postNotificationReady,
                    statusLabel = if (postNotificationReady) "已允许" else "去允许",
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            (context as? ComponentActivity)?.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
                        }
                    },
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "后台副屏",
                subtitle = if (secondaryStatus.available) {
                    "已连接，可在后台不打扰执行"
                } else {
                    "配对一次，就能在后台多一块自己的小屏"
                },
                ready = secondaryStatus.available,
                statusLabel = if (secondaryStatus.available) "已连接" else "待连接",
                onClick = {
                    showChannelSettings = true
                    onRefreshEnvironment()
                },
            )
            accessibilityHelp?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.danger)
            }
        }

        // 4. Safety rules and app list (inline add, calm pills, no package input)
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "安全规则与应用名单",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        addingAppRule = !addingAppRule
                        newAppName = ""
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) { Text(if (addingAppRule) "收起" else "+ 添加应用", style = MaterialTheme.typography.labelLarge) }
            }
            if (addingAppRule) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newAppName,
                        onValueChange = { newAppName = it.take(40) },
                        label = { Text("应用名称") },
                        placeholder = { Text("如：浏览器、便签") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = {
                            addingAppRule = false
                            newAppName = ""
                        }) { Text("取消") }
                        Button(
                            onClick = {
                                memoryStore.addAppRule(newAppName, "", AppRulePolicy.ASK_BEFORE_ACTION)
                                newAppName = ""
                                addingAppRule = false
                            },
                            enabled = newAppName.isNotBlank(),
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("保存规则") }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ApprovalPolicyMode.entries.forEach { mode ->
                    val selected = profile.approvalMode == mode
                    Surface(
                        onClick = { memoryStore.setApprovalMode(mode) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.surfaceElevated else colors.bgCanvas,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.brandPrimary.copy(alpha = 0.45f) else colors.outlineSubtle,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (selected) colors.brandPrimary else colors.surfaceCard,
                                border = if (selected) null else BorderStroke(1.dp, colors.outlineSubtle),
                                modifier = Modifier.size(18.dp),
                            ) {
                                if (selected) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AgentGlyph("check", color = colors.onBrandPrimary, modifier = Modifier.size(11.dp))
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = mode.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = colors.textPrimary,
                                )
                                Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                            }
                        }
                    }
                }
            }
            if (profile.appRules.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                profile.appRules.forEachIndexed { idx, rule ->
                    if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    val protectedApp = SensitiveAppShield.isProtectedRule(rule.appName, rule.packageHint)
                    val explain = if (protectedApp) SensitiveAppShield.ruleExplanationFor(rule.appName, rule.packageHint) else ""
                    val effectivePolicy = if (protectedApp) AppRulePolicy.BLOCK_AUTO else rule.policy
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                if (protectedApp) {
                                    protectedRuleExplain = rule.appName to explain
                                } else {
                                    memoryStore.cycleAppRulePolicy(rule.id)
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = rule.appName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary,
                            )
                            if (explain.isNotEmpty()) {
                                Text(
                                    text = explain,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surfaceElevated,
                        ) {
                            Text(
                                text = if (protectedApp) "已保护" else effectivePolicy.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    protectedRuleExplain?.let { (appName, reason) ->
        AlertDialog(
            onDismissRequest = { protectedRuleExplain = null },
            title = { Text("为什么不自动操控$appName？") },
            text = { Text(reason) },
            confirmButton = {
                TextButton(onClick = { protectedRuleExplain = null }) { Text("关闭说明") }
            },
        )
    }
}

@Composable
private fun ChannelOptionCard(
    title: String,
    subtitle: String,
    glyph: String,
    selected: Boolean,
    highlightMint: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val accent = if (highlightMint) colors.brandPrimary else colors.brandPrimary
    val borderColor = if (selected) accent.copy(alpha = 0.55f) else colors.outlineSubtle
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) colors.surfaceElevated else colors.surfaceCard,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                AgentGlyph(
                    glyph,
                    color = if (selected) colors.brandPrimary else colors.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
                if (selected) {
                    AgentGlyph("check", color = colors.brandPrimary, modifier = Modifier.size(18.dp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                )
            }
        }
    }
}
