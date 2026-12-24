package com.dallovers.phoneagent.secondary

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    var showTutorialSheet by remember { mutableStateOf(false) }
    var pairPortText by remember { mutableStateOf("") }
    var pairCodeText by remember { mutableStateOf("") }
    var connectPortText by remember { mutableStateOf("") }

    if (showTutorialSheet) {
        SecondaryWirelessTutorialSheet(
            onStartPairing = {
                showTutorialSheet = false
                engine.startWirelessPairingDiscovery()
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }
            },
            onDismiss = { showTutorialSheet = false },
        )
    }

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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    TextButton(
                        onClick = { showTutorialSheet = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) { Text("配对教程", color = colors.mintPulse) }
                    TextButton(
                        onClick = {
                            engine.probeWirelessDaemonAsync()
                            engine.refreshEnvironment()
                            onRefreshEnvironment()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) { Text("重新检测") }
                }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { showTutorialSheet = true },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) { Text("首次使用不会配对？查看详细步骤教程 ›", color = colors.mintPulse) }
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
                            onClick = { showTutorialSheet = true },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) { Text("配对教程", color = colors.mintPulse) }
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
    val context = LocalContext.current
    val displayStatus = snap.displayStatus
    var showTutorialSheet by remember { mutableStateOf(false) }

    if (showTutorialSheet) {
        SecondaryWirelessTutorialSheet(
            onStartPairing = {
                showTutorialSheet = false
                engine.startWirelessPairingDiscovery()
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }
                onDismiss()
            },
            onDismiss = { showTutorialSheet = false },
        )
    }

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
                if (!displayStatus.available) {
                    TextButton(
                        onClick = { showTutorialSheet = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) { Text("配对教程", color = colors.mintPulse) }
                }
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

/** Brand-specific system navigation paths for Android 11+ built-in Wireless Debugging tutorial. */
enum class WirelessTutorialBrand(
    val chipLabel: String,
    val devOptionsPath: String,
    val specialSwitchTitle: String,
    val specialSwitchDetail: String,
) {
    OPPO_FAMILY(
        chipLabel = "OPPO / 一加 / 真我",
        devOptionsPath = "系统设置 → 关于本机 → 版本信息 → 连续点击「版本号」7 次，输入锁屏密码即可开启开发者选项。",
        specialSwitchTitle = "必开：禁止权限监控",
        specialSwitchDetail = "进入「设置 → 其他设置 → 开发者选项」，拉到最底部打开「禁止权限监控」（英文系统为 Disable permission monitoring）。建议同时在「电池 → 应用耗电管理」给 Vela 开启「允许完全后台行为」。",
    ),
    XIAOMI_FAMILY(
        chipLabel = "小米 / 红米",
        devOptionsPath = "系统设置 → 我的设备 → 全部参数与信息 → 连续点击「OS 版本 / MIUI 版本」7 次即可开启开发者选项。",
        specialSwitchTitle = "必开：USB 调试（安全设置）",
        specialSwitchDetail = "进入「设置 → 更多设置 → 开发者选项」，同时打开「无线调试」和「USB 调试（安全设置）」（部分机型首次开启需登录小米账号并插 SIM 卡）。",
    ),
    VIVO_FAMILY(
        chipLabel = "vivo / iQOO",
        devOptionsPath = "系统设置 → 系统管理 → 关于手机 → 版本信息 → 连续点击「软件版本号」7 次即可开启开发者选项。",
        specialSwitchTitle = "建议：开启后台高耗电白名单",
        specialSwitchDetail = "进入「设置 → 系统管理 → 开发者选项」打开「无线调试」，并在「电池 → 后台耗电管理」允许 Vela 后台高耗电，避免熄屏后断连。",
    ),
    GENERIC(
        chipLabel = "三星 / 通用 Android",
        devOptionsPath = "系统设置 → 关于手机 → 软件信息 → 连续点击「版本号 / 编译编号」7 次即可开启开发者选项。",
        specialSwitchTitle = "开启原生「无线调试」",
        specialSwitchDetail = "进入「系统设置 → 系统 → 开发者选项」，找到并打开「无线调试」即可（需 Android 11 及以上版本）。",
    );

    companion object {
        fun detect(manufacturer: String?, brand: String?): WirelessTutorialBrand {
            val combined = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()
            return when {
                combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme") || combined.contains("oplus") -> OPPO_FAMILY
                combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") -> XIAOMI_FAMILY
                combined.contains("vivo") || combined.contains("iqoo") -> VIVO_FAMILY
                else -> GENERIC
            }
        }
    }
}

/** In-app detailed step-by-step guide for pairing Vela's built-in Wireless Debugging channel (zero PC, zero third-party apps). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecondaryWirelessTutorialSheet(
    onStartPairing: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val detectedBrand = remember { WirelessTutorialBrand.detect(Build.MANUFACTURER, Build.BRAND) }
    var selectedBrand by remember { mutableStateOf(detectedBrand) }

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
            // Title header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "无线副屏配对教程",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "无需电脑 · 无需第三方工具 · 配对一次即可反复使用",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                VelaStatusPill(
                    text = "Android 11+",
                    dotColor = colors.mintPulse,
                    containerColor = colors.mintContainer,
                    contentColor = colors.onMintContainer,
                )
            }

            // Scrollable tutorial body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Pre-flight checklist
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.mintContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "开始前只需确认 2 件事",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "1. 手机已连接外部 Wi‑Fi（注意：手机自己开个人热点不算 Wi‑Fi；成功建屏后断开 Wi‑Fi 副屏仍可继续跑）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "2. 已允许 Vela 发送通知（这样可以直接下拉通知栏填 6 位配对码，不用切出系统弹窗）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                    }
                }

                // Brand selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "选择手机品牌（已自动识别：${detectedBrand.chipLabel}）",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WirelessTutorialBrand.entries.forEach { brand ->
                            FilterChip(
                                selected = selectedBrand == brand,
                                onClick = { selectedBrand = brand },
                                label = { Text(brand.chipLabel) },
                            )
                        }
                    }
                }

                TutorialStepCard(
                    stepNumber = "1",
                    title = "开启手机「开发者选项」（已开可跳过）",
                    body = selectedBrand.devOptionsPath,
                    actionLabel = "打开「关于手机」",
                    onAction = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
                    },
                )

                TutorialStepCard(
                    stepNumber = "2",
                    title = selectedBrand.specialSwitchTitle,
                    body = selectedBrand.specialSwitchDetail,
                    actionLabel = "直达「开发者选项」",
                    onAction = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    },
                )

                TutorialStepCard(
                    stepNumber = "3",
                    title = "启动 Vela 配对监听并打开「无线调试」",
                    body = "点底部「去开始配对」按钮，Vela 会在后台自动监听本机配对端口并弹出通知；随后在系统开发者选项里打开「无线调试」开关，并点进「无线调试」详情页。",
                )

                TutorialStepCard(
                    stepNumber = "4",
                    title = "输入 6 位配对码（仅首次需要）",
                    body = "点系统里的「使用配对码配对设备」，屏幕会弹出 6 位配对码和 5 位端口（不要关闭该弹窗，关闭后配对码会失效）：\n" +
                        "• 推荐：直接下拉通知栏，点 Vela 的配对通知输入 6 位配对码发送。\n" +
                        "• 备选：分屏或小窗切回 Vela，点「手动填码」，填入 5 位端口和 6 位配对码并点「配对并启动内置通道」。",
                )

                TutorialStepCard(
                    stepNumber = "5",
                    title = "一键建屏 & 重启手机后怎么用",
                    body = "配对通过后回到 Vela，状态变成「内置无线通道已连接」即可点「一键创建后台无线副屏」。\n" +
                        "• 以后手机不重启就一直可用（断 Wi‑Fi 也不掉）。\n" +
                        "• 手机重启后无需重新配对：连上 Wi‑Fi 打开「无线调试」，在 Vela 点「一键启动无线通道」即可。",
                )

                // Concise FAQ troubleshooting
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "常见问题快速排查",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "• 提示未连接 Wi‑Fi：请关闭个人热点并连入外部 Wi‑Fi 路由器/他人热点后再试。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = "• 通知栏没弹填码框：检查是否允许 Vela 通知权限，或直接用分屏 + Vela「手动填码」。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = "• 提示守护进程未响应：99% 是 OPPO/一加未开「禁止权限监控」或小米未开「USB 调试（安全设置）」。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = "• 启动时自动发现超时：进系统「无线调试」页面看「IP 地址和端口」末尾的 5 位端口号，在 Vela 点「自动发现超时？点此填无线调试端口」手动填入连接即可。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            // Sticky bottom action bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onStartPairing,
                    modifier = Modifier.weight(1.45f).height(46.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.mintPulse,
                        contentColor = colors.onMintPulse,
                    ),
                ) {
                    Text("去开始配对", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(0.85f).height(46.dp),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("我知道了")
                }
            }
        }
    }
}

@Composable
private fun TutorialStepCard(
    stepNumber: String,
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(colors.mintPulse),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stepNumber,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onMintPulse,
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (actionLabel != null && onAction != null) {
                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
