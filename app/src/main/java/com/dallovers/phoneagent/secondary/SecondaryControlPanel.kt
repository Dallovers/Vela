package com.dallovers.phoneagent.secondary

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
 * Uses Vela's built-in Wireless Debugging ADB client (zero third-party Shizuku app required).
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
    var showManualPairing by remember { mutableStateOf(false) }
    var showManualConnect by remember { mutableStateOf(false) }
    var pairPortText by remember { mutableStateOf("") }
    var pairCodeText by remember { mutableStateOf("") }
    var connectPortText by remember { mutableStateOf("") }

    // Probe local daemon when entering the control panel so an already-running daemon reconnects immediately.
    LaunchedEffect(Unit) {
        engine.probeWirelessDaemonAsync()
    }
    LaunchedEffect(snap.shizuku.discoveredPairPort) {
        snap.shizuku.discoveredPairPort?.let { discovered ->
            pairPortText = discovered.toString()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VelaSectionHeader(
            title = "副屏引擎与内置无线通道",
            trailing = {
                TextButton(
                    onClick = {
                        engine.probeWirelessDaemonAsync()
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
                    dotColor = if (snap.shizuku.isConnected) colors.mintPulse else colors.warning,
                    containerColor = if (snap.shizuku.isConnected) colors.mintContainer else colors.surfaceElevated,
                    contentColor = if (snap.shizuku.isConnected) colors.onMintContainer else colors.textSecondary,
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

            // Adaptive display resolution & DPI presets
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

            // Built-in Wireless Debugging Pairing & Local Daemon Activation (Zero third-party Shizuku app!)
            when (snap.shizuku.status) {
                ShizukuBridgeStatus.NOT_PAIRED, ShizukuBridgeStatus.PAIRING_LISTENING -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                engine.startWirelessPairingDiscovery()
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                }
                            },
                            modifier = Modifier.weight(1.3f),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                        ) {
                            Text(
                                if (snap.shizuku.status == ShizukuBridgeStatus.PAIRING_LISTENING) {
                                    "去无线调试看配对码"
                                } else {
                                    "开始配对 · 去无线调试"
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = { showManualPairing = !showManualPairing },
                            modifier = Modifier.weight(0.85f),
                            shape = RoundedCornerShape(999.dp),
                        ) { Text(if (showManualPairing) "收起填码" else "手动填码") }
                    }
                    if (snap.shizuku.status == ShizukuBridgeStatus.PAIRING_LISTENING) {
                        Text(
                            text = "提示：打开「无线调试 → 使用配对码配对设备」后，可直接下拉通知栏输入 6 位配对码，无需切出系统设置页。",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mintPulse,
                        )
                    }
                    if (showManualPairing || snap.shizuku.discoveredPairPort != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = pairPortText,
                                onValueChange = { pairPortText = it.filter(Char::isDigit).take(5) },
                                label = { Text("配对端口") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = pairCodeText,
                                onValueChange = { pairCodeText = it.filter(Char::isDigit).take(6) },
                                label = { Text("6位配对码") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Button(
                            onClick = {
                                val port = pairPortText.toIntOrNull() ?: 0
                                if (!busy) {
                                    busy = true
                                    scope.launch {
                                        engine.pairAndActivateWirelessChannel(
                                            host = snap.shizuku.discoveredPairHost,
                                            port = port,
                                            pairingCode = pairCodeText,
                                        )
                                        onRefreshEnvironment()
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && pairPortText.isNotBlank() && pairCodeText.length == 6,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                        ) { Text(if (busy) "正在配对并启动…" else "配对并启动内置通道") }
                    }
                }
                ShizukuBridgeStatus.PAIRED_STOPPED, ShizukuBridgeStatus.STARTING -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!busy) {
                                    busy = true
                                    scope.launch {
                                        engine.activateWirelessChannel()
                                        onRefreshEnvironment()
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && snap.shizuku.status != ShizukuBridgeStatus.STARTING,
                            modifier = Modifier.weight(1.35f),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                        ) { Text(if (busy || snap.shizuku.status == ShizukuBridgeStatus.STARTING) "启动中…" else "一键启动无线通道") }
                        OutlinedButton(
                            onClick = {
                                engine.startWirelessPairingDiscovery()
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                }
                            },
                            modifier = Modifier.weight(0.85f),
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("重新配对") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { showManualConnect = !showManualConnect },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (showManualConnect) "收起手动端口" else "手动填无线调试端口",
                                maxLines = 1,
                            )
                        }
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        ) { Text("开发者选项", maxLines = 1) }
                    }
                    if (showManualConnect) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = connectPortText,
                                onValueChange = { connectPortText = it.filter(Char::isDigit).take(5) },
                                label = { Text("无线调试连接端口") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = {
                                    val port = connectPortText.toIntOrNull()
                                    if (!busy && port != null) {
                                        busy = true
                                        scope.launch {
                                            engine.activateWirelessChannel(explicitHost = "127.0.0.1", explicitPort = port)
                                            onRefreshEnvironment()
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && connectPortText.isNotBlank(),
                                shape = RoundedCornerShape(999.dp),
                            ) { Text("连接") }
                        }
                    }
                }
                ShizukuBridgeStatus.CONNECTED -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            ) { Text(if (busy) "建屏中…" else "一键创建后台无线副屏") }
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

            // Auto-sleep toggle & Lightweight floating preview toggle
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
                    Text("副屏悬浮预览小窗", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        text = "轻量 1fps 连续预览，低功耗不抢焦点，支持手动接管与随时切到主屏",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Switch(
                    checked = snap.miniPreviewVisible,
                    enabled = snap.displayStatus.available && state.connected,
                    onCheckedChange = engine::setMiniPreviewVisible,
                )
            }

            // Real secondary-display quick actions & preview thumbnail
            if (snap.displayStatus.available && state.connected) {
                HorizontalDivider(color = colors.outlineSubtle)
                Text("副屏画面与切主屏", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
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

/** Compact live peek sheet opened from the Chat secondary banner (zero dead blank box, zero clipping). */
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
                        text = "#${displayStatus.displayId} · 轻量预览",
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

            Text(
                text = if (displayStatus.available) {
                    listOf(displayStatus.transport, displayStatus.resolutionSummary, snap.stepSummary.takeIf { it.isNotBlank() })
                        .filterNotNull()
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                } else {
                    "当前未连接虚拟副屏，请前往通道管理通过内置无线调试一键建屏。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
            )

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
                                    text = "轻量预览 1fps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.mintPulse,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }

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
                    text = if (snap.miniPreviewVisible) "关闭悬浮预览小窗" else "开启悬浮预览小窗",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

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
