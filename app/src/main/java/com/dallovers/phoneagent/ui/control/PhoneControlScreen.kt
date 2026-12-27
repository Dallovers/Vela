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
    onOpenLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    var accessibilityHelp by rememberSaveable { mutableStateOf<String?>(null) }
    var showChannelSettings by rememberSaveable { mutableStateOf(false) }
    var showPeekSheet by remember { mutableStateOf(false) }
    var showDeveloperSection by rememberSaveable { mutableStateOf(false) }
    var advancedPhone by rememberSaveable { mutableStateOf(false) }
    var addingAppRule by remember { mutableStateOf(false) }
    var protectedRuleExplain by remember { mutableStateOf<Pair<String, String>?>(null) }
    var newAppName by remember { mutableStateOf("") }
    var newAppPkg by remember { mutableStateOf("") }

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
        // 1. Flagship Dual-Screen Status Hero Card (matches dark/light reference)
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
                        color = if (secondaryStatus.available) colors.mintPulse else colors.warning,
                        active = secondaryStatus.available,
                    )
                    Text(
                        text = if (secondaryStatus.available) {
                            "${secondaryStatus.transport} · 已就绪"
                        } else {
                            "后台副屏 · 待连接"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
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
                            containerColor = colors.mintPulse,
                            contentColor = colors.onMintPulse,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) {
                        Text(
                            text = if (secondaryStatus.available) "偷看副屏" else "连接副屏",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Surface(
                        onClick = { showChannelSettings = !showChannelSettings },
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (showChannelSettings) "收起连接设置" else "连接设置",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = Color.White,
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
                subtitle = "直接在当前屏幕执行",
                glyph = "phone",
                selected = profile.preferredChannel == ExecutionChannel.MAIN_SCREEN,
                highlightMint = false,
                onClick = { memoryStore.setPreferredChannel(ExecutionChannel.MAIN_SCREEN) },
                modifier = Modifier.weight(1f),
            )
            ChannelOptionCard(
                title = "副屏不打扰",
                subtitle = if (secondaryStatus.available) "后台虚拟屏已就绪" else "配对一次，就能在后台静静帮你办",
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
                        "进入系统无障碍页面 →「已安装的服务 / 已下载的应用」→ 重新开启「Vela 操作服务」即可立即恢复。"
                    } else {
                        "系统无障碍列表已包含 Vela，通常几秒内自动连上。若长时间未恢复，可点下方按钮核对。"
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
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$readyCount/6 已开启",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (readyCount >= 5) colors.mintPulse else colors.warning,
                )
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = onRefreshEnvironment,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) { Text("刷新", style = MaterialTheme.typography.labelMedium) }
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
                    ServiceAvailability.READY -> "让 Vela 能看懂屏幕并帮你点按钮，也能在别的 App 上弹出确认窗"
                    ServiceAvailability.STARTING -> "系统里已开启，正在重新连上"
                    ServiceAvailability.DISABLED -> "被系统关掉了，需要到无障碍设置里重新打开"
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
                title = "通知使用权（读取通知）",
                subtitle = "让 Vela 读到学习通等应用的通知，帮你挑出要紧事",
                ready = notificationListenerReady,
                statusLabel = if (notificationListenerReady) "已开启" else "去授权",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "所有文件访问权限",
                subtitle = "允许后可以直接帮你读课件、PDF 和 Word 文档（最大 50MB）",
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
                subtitle = "留意你新截的图，自动找出截止时间和报名链接",
                ready = mediaReady,
                statusLabel = if (mediaReady) "已授权" else "去授权",
                onClick = { requestMedia.launch(mediaPermission) },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("结果与询问通知", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    Text(
                        text = if (notificationsOn) "任务跑完、出错或等你回答时通知你" else "已关闭应用内提醒",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Switch(
                    checked = notificationsOn,
                    onCheckedChange = {
                        controller.setNotificationsEnabled(it)
                        notificationsOn = it
                    },
                )
            }
            if (notificationsOn) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "系统通知权限",
                    subtitle = "允许在通知栏提醒你任务完成、出错或等你回答",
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
                    "${secondaryStatus.displayName} (ID ${secondaryStatus.displayId}) · ${secondaryStatus.transport}"
                } else {
                    "配对一次，就能脱离电脑在后台多一块自己的小屏"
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

        // 4. Safety & App Whitelist Card
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("安全规则与应用名单", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.textPrimary, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { addingAppRule = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) { Text("+ 添加应用", style = MaterialTheme.typography.labelLarge) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ApprovalPolicyMode.entries.forEach { mode ->
                    val selected = profile.approvalMode == mode
                    Surface(
                        onClick = { memoryStore.setApprovalMode(mode) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.mintContainer else colors.surfaceElevated,
                        border = if (selected) BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.5f)) else null,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (selected) colors.mintPulse else colors.surfaceCard,
                                border = if (selected) null else BorderStroke(1.dp, colors.outlineSubtle),
                                modifier = Modifier.size(18.dp),
                            ) {
                                if (selected) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AgentGlyph("check", color = colors.onMintPulse, modifier = Modifier.size(11.dp))
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(mode.title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = if (selected) colors.onMintContainer else colors.textPrimary)
                                Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = if (selected) colors.onMintContainer.copy(alpha = 0.8f) else colors.textSecondary)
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
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(rule.appName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                            if (explain.isNotEmpty()) {
                                Text(explain, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            }
                        }
                        val effectivePolicy = if (protectedApp) AppRulePolicy.BLOCK_AUTO else rule.policy
                        val (bg, fg) = when (effectivePolicy) {
                            AppRulePolicy.ALLOW_SECONDARY -> colors.mintContainer to colors.onMintContainer
                            AppRulePolicy.ASK_BEFORE_ACTION -> colors.warningContainer to colors.warning
                            AppRulePolicy.BLOCK_AUTO -> colors.dangerContainer to colors.danger
                        }
                        Surface(
                            onClick = {
                                if (protectedApp) {
                                    protectedRuleExplain = rule.appName to explain
                                } else {
                                    memoryStore.cycleAppRulePolicy(rule.id)
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = bg,
                        ) {
                            Text(
                                text = if (protectedApp) "已保护" else effectivePolicy.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = fg,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }

        // 5. Collapsible "高级功能与练习 ›" (All engineering trials & practice items tucked cleanly away!)
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { showDeveloperSection = !showDeveloperSection }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (showDeveloperSection) "收起高级功能与练习 ▴" else "高级功能与练习 ›",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary,
                )
            }
        }

        if (showDeveloperSection) {
            VelaCard {
                var expression by rememberSaveable { mutableStateOf("37+58") }
                val calculation = SecondaryCalculation.parse(expression)
                Text("副屏试运行（需要电脑）", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "先用电脑连接打开后台副屏里的计算器，再提交加法算式；运行期间主屏可以照常滑动切换。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                OutlinedTextField(
                    value = expression,
                    onValueChange = { expression = it.take(18) },
                    label = { Text("加法算式") },
                    enabled = !state.running,
                    singleLine = true,
                    isError = calculation == null,
                    supportingText = { if (calculation == null) Text("输入两个 1–999 的整数，例如 37+58") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.secondaryPracticeStatus.isNotBlank()) {
                    Text(state.secondaryPracticeStatus, style = MaterialTheme.typography.bodySmall, color = colors.mintPulse)
                }
                Button(
                    onClick = { calculation?.let(controller::runSecondaryCalculatorPractice) },
                    enabled = calculation != null && state.connected && !state.running && state.pendingPhoneQuestion() == null,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("在副屏试算") }
            }

            VelaCard {
                Text("浮层、练习与日志", style = MaterialTheme.typography.titleSmall)
                Text(state.overlayStatus, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { context.startActivity(Intent(context, PracticeActivity::class.java)) },
                        enabled = !state.running && state.connected,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("本地练习页") }
                    OutlinedButton(
                        onClick = onOpenLogs,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("运行日志") }
                }
                state.pendingPhoneQuestion()?.let { pending ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { controller.openQuestionSession(pending.id) }, modifier = Modifier.weight(1f)) { Text("打开等你回复的对话") }
                        OutlinedButton(onClick = { controller.refreshQuestionOverlay() }, enabled = state.connected, modifier = Modifier.weight(1f)) { Text("重显浮层") }
                    }
                }
                OutlinedButton(
                    onClick = { controller.createRecoveryPractice() },
                    enabled = state.connected && !state.running && state.sessions.none { it.question != null },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("检查浮层与中断后的恢复") }
                TextButton(onClick = { advancedPhone = !advancedPhone }) {
                    Text(if (advancedPhone) "收起基础动作测试" else "展开基础动作测试")
                }
                if (advancedPhone) {
                    Text("动作会在 2 秒后执行，请先切到练习页面。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    listOf(
                        "看看当前屏幕" to { controller.captureScreen() },
                        "打开系统设置" to { controller.manualAction(AgentAction("open_settings", "打开设置")) },
                        "向下翻页" to { controller.manualAction(AgentAction("scroll", "向下翻页", direction = "down")) },
                        "返回上一页" to { controller.manualAction(AgentAction("back", "返回")) },
                    ).forEach { (label, action) ->
                        OutlinedButton(onClick = action, enabled = !state.running && state.connected, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                    state.screenshot?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), contentDescription = "手机最近一次屏幕截图", modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp))
                        TextButton(onClick = controller::clearScreenshot, enabled = !state.running) { Text("清除截图预览") }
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
                TextButton(onClick = { protectedRuleExplain = null }) { Text("知道了") }
            },
        )
    }

    if (addingAppRule) {
        AlertDialog(
            onDismissRequest = { addingAppRule = false },
            title = { Text("添加应用规则") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(newAppName, { newAppName = it.take(40) }, label = { Text("应用名称") }, placeholder = { Text("如：浏览器 / 便签") }, singleLine = true)
                    OutlinedTextField(newAppPkg, { newAppPkg = it.take(80) }, label = { Text("应用包名（可选）") }, placeholder = { Text("如：com.android.chrome") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        memoryStore.addAppRule(newAppName, newAppPkg, AppRulePolicy.ASK_BEFORE_ACTION)
                        newAppName = ""
                        newAppPkg = ""
                        addingAppRule = false
                    },
                    enabled = newAppName.isNotBlank(),
                ) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { addingAppRule = false }) { Text("取消") } },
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
    val accent = if (highlightMint) colors.mintPulse else colors.brandPrimary
    val borderColor = if (selected) accent else colors.outlineSubtle
    val container = when {
        selected && highlightMint -> colors.mintContainer
        else -> colors.surfaceCard
    }
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = container,
        shadowElevation = if (colors.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(if (selected) 1.5.dp else if (colors.isDark) 1.dp else 0.5.dp, borderColor),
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
                    color = if (selected) accent else colors.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
                if (selected) {
                    Surface(
                        shape = CircleShape,
                        color = accent,
                        modifier = Modifier.size(20.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AgentGlyph(
                                "check",
                                color = if (highlightMint) colors.onMintPulse else colors.onBrandPrimary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected && highlightMint) colors.onMintContainer else colors.textPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected && highlightMint) colors.onMintContainer.copy(alpha = 0.8f) else colors.textSecondary,
                    maxLines = 2,
                )
            }
        }
    }
}
