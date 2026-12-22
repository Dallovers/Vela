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
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.*
import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.secondary.SecondaryEngineControlSection
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaPermissionRow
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
    var advancedPhone by rememberSaveable { mutableStateOf(false) }
    var addingAppRule by remember { mutableStateOf(false) }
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        // Channel selector: Main vs Secondary Display
        VelaSectionHeader(
            title = "操控通道",
            trailing = { TextButton(onClick = onRefreshEnvironment) { Text("刷新检测") } },
        )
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
                subtitle = if (secondaryStatus.available) "已就绪 · ${secondaryStatus.transport}" else "未连接虚拟副屏",
                glyph = "display",
                selected = profile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY,
                highlightMint = true,
                onClick = { memoryStore.setPreferredChannel(ExecutionChannel.SECONDARY_DISPLAY) },
                modifier = Modifier.weight(1f),
            )
        }

        // Brand-neutral Accessibility Service Status Guidance (READY vs STARTING vs DISABLED)
        if (serviceAvailability != ServiceAvailability.READY) {
            VelaCard(
                containerColor = colors.warningContainer.copy(alpha = if (colors.isDark) 0.55f else 0.75f),
                borderColor = colors.warning.copy(alpha = 0.45f),
            ) {
                Text(
                    text = if (serviceAvailability == ServiceAvailability.DISABLED) "操作服务已被系统关闭" else "操作服务已开启，正在连接…",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                Text(
                    text = if (serviceAvailability == ServiceAvailability.DISABLED) {
                        "强制停止、重启或系统省电清理后，Android 会将服务移出启用列表。进入系统无障碍页面 →「已安装的服务 / 已下载的应用」→ 重新开启「Vela 操作服务」即可立即恢复，无需重装。"
                    } else {
                        "系统无障碍列表已包含 Vela，通常几秒内自动连上。若长时间未恢复，可点下方按钮进系统设置关一次再开一次。"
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
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.brandPrimary, contentColor = colors.onBrandPrimary),
                ) {
                    Text(if (serviceAvailability == ServiceAvailability.DISABLED) "去系统无障碍重新开启" else "打开系统无障碍核对")
                }
            }
        }

        // Permission Health Check
        VelaSectionHeader(title = "权限体检（$readyCount/6 已就绪）")
        VelaCard {
            VelaPermissionRow(
                title = "无障碍操作服务",
                subtitle = when (serviceAvailability) {
                    ServiceAvailability.READY -> "用于读屏、点击、滑动与跨应用悬浮窗"
                    ServiceAvailability.STARTING -> "服务已在系统开启，正在连接回绑"
                    ServiceAvailability.DISABLED -> "当前被系统关闭，需在无障碍设置重新开启"
                },
                ready = serviceAvailability == ServiceAvailability.READY,
                statusLabel = when (serviceAvailability) {
                    ServiceAvailability.READY -> "已连接"
                    ServiceAvailability.STARTING -> "正在连接"
                    ServiceAvailability.DISABLED -> "已关闭·去开启"
                },
                onClick = {
                    accessibilityHelp = runCatching {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        null
                    }.getOrElse { "无法自动打开，请在系统设置中搜索“无障碍”，启用“Vela 操作服务”。" }
                },
            )
            HorizontalDivider(color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "所有文件访问权限",
                subtitle = "支持后台直接读取 50MB 课件 PDF / Office 与文档工作区",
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
            HorizontalDivider(color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "通知监听权限",
                subtitle = "用于实时捕获学习通/教务等白名单应用提醒",
                ready = notificationListenerReady,
                statusLabel = if (notificationListenerReady) "已开启" else "去授权",
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
            )
            HorizontalDivider(color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "相册截屏识别权限",
                subtitle = "用于监听新截屏并自动提取截止时间与活动链接",
                ready = mediaReady,
                statusLabel = if (mediaReady) "已授权" else "去授权",
                onClick = { requestMedia.launch(mediaPermission) },
            )
            HorizontalDivider(color = colors.outlineSubtle)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("应用内结果与待答提醒", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    Text(
                        text = if (notificationsOn) "后台跑完、异常停下或等你回答时发一条通知" else "已关闭应用内提醒（系统通知权限本身保持不变）",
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
                HorizontalDivider(color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "系统通知权限",
                    subtitle = "允许任务完成、异常中断或待答时在通知栏提醒",
                    ready = postNotificationReady,
                    statusLabel = if (postNotificationReady) "已允许" else "去允许",
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            (context as? ComponentActivity)?.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
                        }
                    },
                )
            }
            HorizontalDivider(color = colors.outlineSubtle)
            VelaPermissionRow(
                title = "副屏后台通道",
                subtitle = if (secondaryStatus.available) {
                    "${secondaryStatus.displayName} (ID ${secondaryStatus.displayId}) · ${secondaryStatus.transport}"
                } else {
                    "支持 USB scrcpy 与 Shizuku 无线虚拟副屏"
                },
                ready = secondaryStatus.available,
                statusLabel = if (secondaryStatus.available) "已连接" else "待连接",
                onClick = onRefreshEnvironment,
            )
            accessibilityHelp?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.danger)
            }
        }

        // Member A: Secondary Display Engine & Untethered Wireless Channel
        SecondaryEngineControlSection(
            engine = secondaryEngine,
            controller = controller,
            state = state,
            onRefreshEnvironment = onRefreshEnvironment,
        )

        // DSH-aligned Approval Safety Policy
        VelaSectionHeader(title = "安全确认策略")
        VelaCard {
            ApprovalPolicyMode.entries.forEachIndexed { idx, mode ->
                if (idx > 0) HorizontalDivider(color = colors.outlineSubtle)
                val selected = profile.approvalMode == mode
                Surface(
                    onClick = { memoryStore.setApprovalMode(mode) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) colors.mintContainer.copy(alpha = 0.55f) else colors.surfaceCard,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(mode.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                    }
                }
            }
        }

        // App Whitelist / Blacklist rules
        VelaSectionHeader(
            title = "应用黑白名单规则",
            count = profile.appRules.size,
            trailing = { TextButton(onClick = { addingAppRule = true }) { Text("+ 添加") } },
        )
        VelaCard {
            Text(
                text = "点击右侧策略胶囊可在「允许副屏 / 操作前询问 / 禁止自动」之间切换。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            profile.appRules.forEachIndexed { idx, rule ->
                if (idx > 0) HorizontalDivider(color = colors.outlineSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.appName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        if (rule.packageHint.isNotBlank()) {
                            Text(rule.packageHint, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        }
                    }
                    val (bg, fg) = when (rule.policy) {
                        AppRulePolicy.ALLOW_SECONDARY -> colors.mintContainer to colors.onMintContainer
                        AppRulePolicy.ASK_BEFORE_ACTION -> colors.warningContainer to colors.warning
                        AppRulePolicy.BLOCK_AUTO -> colors.dangerContainer to colors.danger
                    }
                    Surface(
                        onClick = { memoryStore.cycleAppRulePolicy(rule.id) },
                        shape = RoundedCornerShape(999.dp),
                        color = bg,
                    ) {
                        Text(
                            text = rule.policy.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = fg,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // Secondary Display Calculator Trial (Preserves 0.3.8 verified capability)
        VelaSectionHeader(title = "副屏试运行与安全练习")
        VelaCard {
            var expression by rememberSaveable { mutableStateOf("37+58") }
            val calculation = SecondaryCalculation.parse(expression)
            Text("副屏试运行（USB 原型）", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "通过 scrcpy 打开虚拟副屏中的计算器后提交加法算式，运行期间可在主屏自由滑动切换。",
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
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("在副屏试算") }
        }

        // Floating Overlay & Local Practice & Diagnostics
        VelaCard {
            Text("浮层、练习与诊断", style = MaterialTheme.typography.titleSmall)
            Text(state.overlayStatus, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { context.startActivity(Intent(context, PracticeActivity::class.java)) },
                    enabled = !state.running && state.connected,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(999.dp),
                ) { Text("本地练习页") }
                OutlinedButton(
                    onClick = onOpenLogs,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(999.dp),
                ) { Text("运行日志") }
            }
            state.pendingPhoneQuestion()?.let { pending ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { controller.openQuestionSession(pending.id) }, modifier = Modifier.weight(1f)) { Text("打开待答会话") }
                    OutlinedButton(onClick = { controller.refreshQuestionOverlay() }, enabled = state.connected, modifier = Modifier.weight(1f)) { Text("重显浮层") }
                }
            }
            OutlinedButton(
                onClick = { controller.createRecoveryPractice() },
                enabled = state.connected && !state.running && state.sessions.none { it.question != null },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(999.dp),
            ) { Text("检查浮层与中断恢复") }
            TextButton(onClick = { advancedPhone = !advancedPhone }) {
                Text(if (advancedPhone) "收起基础动作调试" else "展开基础动作调试")
            }
            if (advancedPhone) {
                Text("动作延迟 2 秒执行，请先切换到练习页面。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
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

        Spacer(Modifier.height(12.dp))
    }

    if (addingAppRule) {
        AlertDialog(
            onDismissRequest = { addingAppRule = false },
            title = { Text("添加应用规则") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(newAppName, { newAppName = it.take(40) }, label = { Text("应用名称") }, placeholder = { Text("如：浏览器 / 便签") }, singleLine = true)
                    OutlinedTextField(newAppPkg, { newAppPkg = it.take(80) }, label = { Text("包名（可选）") }, placeholder = { Text("如：com.android.chrome") }, singleLine = true)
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
    val borderColor = when {
        selected && highlightMint -> colors.mintPulse
        selected -> colors.brandPrimary
        else -> colors.outlineSubtle
    }
    val container = when {
        selected && highlightMint -> colors.mintContainer.copy(alpha = if (colors.isDark) 0.75f else 0.7f)
        selected -> colors.surfaceCard
        else -> colors.surfaceCard
    }
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = container,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                AgentGlyph(glyph, color = if (selected && highlightMint) colors.mintPulse else colors.brandPrimary)
                if (selected) {
                    Text(
                        text = "当前",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (highlightMint) colors.mintPulse else colors.brandPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, minLines = 2)
        }
    }
}
