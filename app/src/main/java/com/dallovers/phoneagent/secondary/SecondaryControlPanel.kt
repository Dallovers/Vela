package com.dallovers.phoneagent.secondary

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSectionHeader
import com.dallovers.phoneagent.ui.components.VelaStatusPill
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.launch

/**
 * Self-contained Secondary Display Engine control panel owned by Member A.
 * Plugged into PhoneControlScreen with a single call to minimize cross-team merge conflicts.
 */
@Composable
fun SecondaryEngineControlSection(
    engine: SecondaryDisplayEngine,
    controller: AgentController,
    state: AgentState,
    onRefreshEnvironment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snap by engine.snapshot.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VelaSectionHeader(
            title = "副屏引擎与拔线无线通道",
            trailing = {
                TextButton(
                    onClick = {
                        engine.refreshEnvironment()
                        onRefreshEnvironment()
                    },
                ) { Text("重新检测") }
            },
        )

        VelaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (snap.displayStatus.available) {
                            "${snap.displayStatus.transport}（#${snap.displayStatus.displayId}）"
                        } else {
                            "当前未连接虚拟副屏"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    val subtitle = buildString {
                        if (snap.displayStatus.available) {
                            append(snap.displayStatus.displayName)
                            if (snap.displayStatus.resolutionSummary.isNotBlank()) {
                                append(" · ").append(snap.displayStatus.resolutionSummary)
                            }
                            if (snap.activePackage.isNotBlank()) {
                                append(" · ").append(snap.activePackage)
                            }
                        } else {
                            append(snap.shizuku.detail)
                        }
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                VelaStatusPill(
                    text = snap.shizuku.status.label,
                    dotColor = if (snap.shizuku.isGranted) colors.mintPulse else colors.warning,
                    containerColor = if (snap.shizuku.isGranted) colors.mintContainer else colors.surfaceElevated,
                    contentColor = if (snap.shizuku.isGranted) colors.onMintContainer else colors.textSecondary,
                )
            }

            if (snap.notice.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                ) {
                    Text(
                        text = snap.notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                    )
                }
            }

            // Adaptive display resolution & DPI presets (OPPO / vivo / iQOO / Standard)
            Text("虚拟副屏规格（机型自适应）", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VirtualDisplayProfile.presets.forEach { preset ->
                    val selected = snap.selectedProfile.id == preset.id
                    FilterChip(
                        selected = selected,
                        onClick = { engine.selectProfile(preset) },
                        label = { Text(preset.label) },
                    )
                }
            }
            Text(snap.selectedProfile.note, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)

            // Untethered Shizuku / Wireless virtual display controls
            if (!snap.shizuku.isGranted) {
                val brand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
                val oemTip = when {
                    listOf("oppo", "oneplus", "realme").any { it in brand } ->
                        "OPPO / 一加 / 真我机型：若无线激活提示权限受限，请在「开发者选项」底部开启「禁止权限监控」（英文界面为 Disable permission monitoring）。"
                    listOf("xiaomi", "redmi", "poco").any { it in brand } ->
                        "小米 / 红米机型：请在「开发者选项」开启「USB 调试（安全设置）」。"
                    else ->
                        "Android 11 及以上机型无需电脑，直接在手机 Wi‑Fi 下通过「无线调试」配对激活 Shizuku 即可（重启手机后需点一次无线启动）。"
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "其他用户如何开启 60fps 无线副屏直播（无需电脑）",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "1. 安装免费开源的 Shizuku（一次配置，拔线独立运行）；\n2. 连接 Wi‑Fi，在手机「开发者选项 → 无线调试」里配对并启动 Shizuku；\n3. 回到 Vela 点「授权 Shizuku」→「一键创建无线副屏」，即可开启 60fps 悬浮直播。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = oemTip,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mintPulse,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (snap.shizuku.status) {
                    ShizukuBridgeStatus.NOT_INSTALLED -> {
                        Button(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/zh-hans/download/"))
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                        ) { Text("下载 Shizuku") }
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("开发者选项") }
                    }
                    ShizukuBridgeStatus.NOT_RUNNING -> {
                        Button(
                            onClick = {
                                val launch = context.packageManager.getLaunchIntentForPackage(ShizukuSecondaryBridge.SHIZUKU_PACKAGE)
                                if (launch != null) {
                                    runCatching { context.startActivity(launch) }
                                } else {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                        ) { Text("打开 Shizuku 激活") }
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("去无线调试") }
                    }
                    ShizukuBridgeStatus.PERMISSION_REQUIRED -> {
                        Button(
                            onClick = { engine.requestShizukuPermission() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                        ) { Text("授权 Shizuku") }
                    }
                    ShizukuBridgeStatus.READY, ShizukuBridgeStatus.CONNECTED -> {
                        if (!snap.displayStatus.managedByVela) {
                            Button(
                                onClick = {
                                    if (!busy) {
                                        busy = true
                                        scope.launch {
                                            engine.createWirelessDisplay()
                                            onRefreshEnvironment()
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && !state.running,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                            ) { Text(if (busy) "建屏中…" else "一键创建无线副屏") }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    if (!busy) {
                                        busy = true
                                        scope.launch {
                                            engine.destroyWirelessDisplay()
                                            onRefreshEnvironment()
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && !state.running,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(999.dp),
                            ) { Text("销毁无线副屏") }
                        }
                    }
                }
            }

            // Auto-sleep toggle & Floating mini-preview toggle
            HorizontalDivider(color = colors.outlineSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("任务后自动休眠销毁", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("无线副屏空闲 90 秒后自动释放，降低后台耗电", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Switch(
                    checked = snap.autoDestroyIdle,
                    onCheckedChange = engine::setAutoDestroyIdle,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("副屏实时直播小窗", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    val modeDesc = if (snap.miniPreviewVisible) {
                        snap.liveStreamMode.detail
                    } else {
                        "Shizuku 副屏走 Surface 硬件直播（30–60fps），USB 副屏自动连续流刷新"
                    }
                    Text(modeDesc, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Switch(
                    checked = snap.miniPreviewVisible,
                    enabled = snap.displayStatus.available && state.connected,
                    onCheckedChange = engine::setMiniPreviewVisible,
                )
            }

            // Real secondary-display quick actions & live preview thumbnail
            if (snap.displayStatus.available && state.connected) {
                HorizontalDivider(color = colors.outlineSubtle)
                Text("副屏实时画面与隔离验证", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { controller.captureSecondaryPreview() },
                        enabled = !state.running,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("刷新画面") }
                    OutlinedButton(
                        onClick = { controller.launchSettingsOnSecondary() },
                        enabled = !state.running,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("副屏开设置") }
                    OutlinedButton(
                        onClick = { controller.switchSecondaryToMainDisplay() },
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("切到主屏") }
                }
                snap.previewBitmap?.takeIf { !it.isRecycled }?.let { bitmap ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.outlineSubtle),
                        color = colors.surfaceElevated,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "虚拟副屏实时缩略画面",
                                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            )
                            if (snap.stepSummary.isNotBlank()) {
                                Text(snap.stepSummary, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Redesigned compact live peek sheet opened from the Chat secondary banner (no dead blank box, zero bottom clipping). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecondaryPeekBottomSheet(
    engine: SecondaryDisplayEngine,
    controller: AgentController,
    state: AgentState,
    onOpenControl: () -> Unit,
    onDismiss: () -> Unit,
) {
    val snap by engine.snapshot.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val displayStatus = snap.displayStatus
    val isHardwareCapable = SecondaryStreamModeSelector.choose(
        status = displayStatus,
        shizukuConnected = snap.shizuku.isConnected,
        shizukuGranted = snap.shizuku.isGranted,
    ) == SecondaryStreamMode.HARDWARE_SURFACE

    // Automatically grab a fresh frame when opening the sheet so the viewport never stays blank.
    LaunchedEffect(displayStatus.displayId, state.connected) {
        if (displayStatus.available && state.connected && !state.running && snap.previewBitmap == null) {
            controller.refreshSecondaryPreviewSilently()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header row: Title + glowing live status pill + Channel Management link
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "副屏实时预览",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                if (displayStatus.available && displayStatus.displayId != null) {
                    VelaStatusPill(
                        text = "#${displayStatus.displayId} · ${if (isHardwareCapable) "60fps" else "连续流"}",
                        dotColor = colors.mintPulse,
                        containerColor = colors.mintContainer,
                        contentColor = colors.onMintContainer,
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { onDismiss(); onOpenControl() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) { Text("通道管理 ›") }
            }

            // Compact metadata subtitle
            Text(
                text = if (displayStatus.available) {
                    listOf(displayStatus.transport, displayStatus.resolutionSummary, snap.stepSummary.takeIf { it.isNotBlank() })
                        .filterNotNull()
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                } else {
                    "当前未连接虚拟副屏，请前往通道管理一键建屏或连接 USB scrcpy。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
            )

            // Centered sleek 9:16 phone-ratio live preview card (compact so all controls fit cleanly on screen)
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = if (displayStatus.available) colors.mintPulse.copy(alpha = 0.7f) else colors.outlineSubtle,
                    ),
                    color = colors.surfaceElevated,
                    modifier = Modifier.width(156.dp).height(256.dp),
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val bitmap = snap.previewBitmap?.takeIf { !it.isRecycled }
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "副屏实时画面",
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (displayStatus.available) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.mintPulse,
                                )
                                Text(
                                    text = "正在同步副屏画面…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        } else {
                            Text(
                                text = "副屏未连接",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }

                        if (displayStatus.available) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.surfaceCard.copy(alpha = 0.84f),
                                border = BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.45f)),
                                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                            ) {
                                Text(
                                    text = if (isHardwareCapable) "硬件直通 LIVE" else "连续流 LIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.mintPulse,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Primary full-width CTA: Open / Close Floating Live PiP Window
            Button(
                onClick = {
                    engine.setMiniPreviewVisible(!snap.miniPreviewVisible)
                    onDismiss()
                },
                enabled = displayStatus.available && state.connected,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.mintPulse,
                    contentColor = colors.onMintPulse,
                ),
            ) {
                Text(
                    text = if (snap.miniPreviewVisible) "关闭悬浮直播小窗" else "开启悬浮直播小窗",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Secondary 2-pill action row: Refresh Frame + ALWAYS-AVAILABLE Switch to Main Screen
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { controller.captureSecondaryPreview() },
                    enabled = displayStatus.available && state.connected && !state.running,
                    modifier = Modifier.weight(1f).height(42.dp),
                    shape = RoundedCornerShape(999.dp),
                ) { Text("刷新画面") }
                OutlinedButton(
                    onClick = { controller.switchSecondaryToMainDisplay(onDone = onDismiss) },
                    enabled = displayStatus.available && state.connected,
                    modifier = Modifier.weight(1f).height(42.dp),
                    shape = RoundedCornerShape(999.dp),
                ) { Text("切到主屏") }
            }
            if (state.running) {
                OutlinedButton(
                    onClick = { controller.stop("已暂停副屏任务"); onDismiss() },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(999.dp),
                ) { Text("暂停当前 AI 任务", color = colors.danger) }
            }
        }
    }
}
