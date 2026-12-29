package com.dallovers.phoneagent.ui.components

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.DeepSeekAccountState
import com.dallovers.phoneagent.DeepSeekSignInStatus
import com.dallovers.phoneagent.GlobalAutonomyRuntime
import com.dallovers.phoneagent.autonomy.GlobalAutonomyMode
import com.dallovers.phoneagent.SnapshotImage
import com.dallovers.phoneagent.TextAttachment
import com.dallovers.phoneagent.TokenPolicyRuntime
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Turns picked attachments into the prompt text sent with the next message: file name plus
 * its extracted text (or a note that images / pages live in the workspace) so both the phone
 * runner and the chat model process them together with the owner's sentence.
 */
internal fun mergeAttachmentsIntoPrompt(userText: String, files: List<TextAttachment>): String {
    if (files.isEmpty()) return userText
    val block = files.joinToString("\n") { file ->
        val body = when {
            file.text.isNotBlank() -> file.text.trim().take(1600)
            file.pages.isNotEmpty() -> "（图片 ${file.pages.size} 张，已随消息附上原图，请直接看图理解）"
            file.document.isNotBlank() -> "（文档 ${file.name}，共 ${file.pageCount} 页，已保存在工作区附件中）"
            else -> "（已保存在工作区附件中）"
        }
        "【附件：${file.name}】\n$body"
    }
    return userText.trimEnd() + "\n\n" + block +
        "\n（以上附件已存入工作区，请结合附件内容一起处理。）"
}

/** Formats thinking time with a fixed one-decimal shape, e.g. `3.2s` / `1m08s`. */
internal fun formatThinkingSeconds(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    return if (safe < 60_000L) {
        String.format(Locale.US, "%.1fs", safe / 1000.0)
    } else {
        String.format(Locale.US, "%dm%02ds", safe / 60_000L, (safe % 60_000L) / 1000L)
    }
}

/** Plain-language one-liner for each of C's v10 global modes (the enum itself has no summary). */
private fun modeSummary(mode: GlobalAutonomyMode): String = when (mode) {
    GlobalAutonomyMode.STRICT -> "不会自动读屏，动任何应用前都先问你"
    GlobalAutonomyMode.DEFAULT -> "可能产生后果的操作先问你"
    GlobalAutonomyMode.FULL_AUTO -> "常见操作直接做，发送和付款仍先问你"
}

/**
 * Codex-style three-tier global autonomy pill shared by the chat and proactive composers.
 * Both pages observe [GlobalAutonomyRuntime.mode], so switching here updates the other page
 * live and persists in [com.dallovers.phoneagent.SettingsStore].
 */
@Composable
internal fun GlobalAutonomyPill(modifier: Modifier = Modifier) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val mode by GlobalAutonomyRuntime.mode.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var anchorHeight by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier
                .onSizeChanged { anchorHeight = it.height }
                .semantics {
                    contentDescription = "全局权限：${mode.label}，点按切换"
                },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AgentGlyph("shield", color = colors.textSecondary, modifier = Modifier.size(13.dp))
                Text(
                    text = "全局权限 · ${mode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        VelaGlassPopover(
            expanded = open,
            onDismissRequest = { open = false },
            alignment = Alignment.BottomStart,
            offset = IntOffset(0, -(anchorHeight + gap)),
            minWidth = 252.dp,
        ) {
            Text(
                text = "全局权限",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            GlobalAutonomyMode.entries.forEach { option ->
                val selected = option == mode
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            open = false
                            if (!selected) {
                                runCatching { GlobalAutonomyRuntime.setMode(context, option) }
                                    .onFailure {
                                        Toast.makeText(context, it.message ?: "保存失败，请重试", Toast.LENGTH_SHORT).show()
                                    }
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) colors.accentBlue else colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Text(
                                text = "✓",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = colors.accentBlue,
                            )
                        }
                    }
                    Text(
                        text = modeSummary(option),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * v0.8: bottom-sheet version of the three-tier global autonomy picker, opened from the proactive
 * `+` popover (the inline pill stays for the chat composer). Same [GlobalAutonomyRuntime] state.
 */
@Composable
internal fun GlobalAutonomySheet(onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val mode by GlobalAutonomyRuntime.mode.collectAsStateWithLifecycle()
    VelaFormSheet(
        title = "全局权限",
        confirmLabel = "完成",
        onDismiss = onDismiss,
        onConfirm = onDismiss,
        cancelLabel = "关闭",
    ) {
        Text(
            text = "当前：${mode.label}",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Column(Modifier.fillMaxWidth()) {
            GlobalAutonomyMode.entries.forEachIndexed { index, option ->
                val selected = option == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable {
                            if (!selected) {
                                runCatching { GlobalAutonomyRuntime.setMode(context, option) }
                                    .onFailure {
                                        Toast.makeText(context, it.message ?: "保存失败，请重试", Toast.LENGTH_SHORT).show()
                                    }
                            }
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) colors.accentBlue else colors.textPrimary,
                        )
                        Text(
                            text = modeSummary(option),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    if (selected) {
                        Text(
                            text = "✓",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.accentBlue,
                        )
                    }
                }
                if (index != GlobalAutonomyMode.entries.lastIndex) HorizontalDivider(color = colors.outlineSubtle)
            }
        }
        Text(
            text = "微信与支付类应用始终受保护，任何权限下都不会自动操作。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}

/** Unified attachment pill used by both composers to start picking images or files. */
@Composable
internal fun ComposerAttachPill(
    label: String = "附件",
    listening: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = modifier.semantics {
            contentDescription = if (listening) "取消听写" else "附件：添加图片、文档或 PDF"
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AgentGlyph(if (listening) "close" else "plus", color = colors.textPrimary, modifier = Modifier.size(14.dp))
            Text(
                text = if (listening) "取消" else label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Fixed-size attachment preview strip shown above the composer input. Every row stays 56dp
 * tall with a locked 44dp thumbnail box (solid placeholder while loading), so the composer
 * never jumps and dark mode never flashes a white box.
 */
@Composable
internal fun ComposerAttachmentStrip(
    attachments: List<TextAttachment>,
    controller: AgentController,
    onRemove: (TextAttachment) -> Unit,
    onPreview: (TextAttachment) -> Unit,
    modifier: Modifier = Modifier,
    labelPrefix: String = "",
) {
    val colors = VelaThemeTokens.colors
    if (attachments.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (labelPrefix.isNotBlank()) {
            Text(
                text = labelPrefix,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            attachments.forEach { file ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.height(56.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clickable(role = Role.Button) { onPreview(file) },
                            contentAlignment = Alignment.Center,
                        ) {
                            val thumb = file.pages.firstOrNull()
                            if (thumb != null) {
                                SnapshotImage(controller.media, thumb, file.name, true)
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.surfaceCard,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AgentGlyph("file", color = colors.brandPrimary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .widthIn(max = 104.dp)
                                .clickable(role = Role.Button) { onPreview(file) },
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = file.name.substringAfterLast('/'),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    file.pageCount > 0 -> "${file.pageCount} 页文档"
                                    file.pages.isNotEmpty() -> "图片"
                                    else -> "文本资料"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                            )
                        }
                        Surface(
                            onClick = { onRemove(file) },
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            modifier = Modifier
                                .size(32.dp)
                                .semantics { contentDescription = "移除${file.name}" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shared thinking-time line:
 *  - while [active]: live `思考中 · 3.2s` (tabular figures via `tnum` so digits never jitter);
 *  - once finished: collapses to `已思考 6.4s`, tapping expands the step summary.
 * Pass [finishedElapsedLabel] for a completed turn rendered outside this timer's lifetime.
 */
@Composable
internal fun ThinkingStatusRow(
    active: Boolean,
    modifier: Modifier = Modifier,
    finishedElapsedLabel: String? = null,
    steps: List<String> = emptyList(),
    defaultExpanded: Boolean = false,
) {
    val colors = VelaThemeTokens.colors
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var finishedMs by remember { mutableLongStateOf(-1L) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var expanded by remember { mutableStateOf(defaultExpanded) }

    LaunchedEffect(active) {
        if (active) {
            startedAt = SystemClock.uptimeMillis()
            finishedMs = -1L
            elapsedMs = 0L
            while (true) {
                elapsedMs = (SystemClock.uptimeMillis() - startedAt).coerceAtLeast(0L)
                delay(100L)
            }
        } else if (startedAt > 0L) {
            finishedMs = (SystemClock.uptimeMillis() - startedAt).coerceAtLeast(elapsedMs)
            elapsedMs = finishedMs.coerceAtLeast(0L)
            startedAt = 0L
        }
    }

    val doneLabel = when {
        active -> null
        finishedMs >= 0L -> formatThinkingSeconds(finishedMs)
        !finishedElapsedLabel.isNullOrBlank() -> finishedElapsedLabel
        else -> null
    }

    if (active) {
        Row(
            modifier = modifier.semantics { contentDescription = "正在思考" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = colors.accentBlue,
            )
            Text(
                text = "思考中 · ${formatThinkingSeconds(elapsedMs)}",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
            )
        }
    } else if (doneLabel != null) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics { contentDescription = "已思考 $doneLabel，点按查看步骤" }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                AgentGlyph("spark", color = colors.textSecondary, modifier = Modifier.size(13.dp))
                Text(
                    text = "已思考 $doneLabel",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
                Text(
                    text = if (expanded) "收起" else "看步骤",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentBlue,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (expanded) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (steps.isEmpty()) {
                            Text(
                                text = "这一步没有调用其他工具，直接给出了回答。",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        } else {
                            steps.forEachIndexed { index, step ->
                                Text(
                                    text = "${index + 1}. $step",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Shared DeepSeek account form sheet (browser PKCE login + balance + sign out). */
@Composable
internal fun DeepSeekAccountSheet(onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val bridge = remember(context) { (context.applicationContext as? AgentApplication)?.deepSeekAccount }
    if (bridge == null) {
        VelaFormSheet(
            title = "DeepSeek 账号",
            confirmLabel = "好",
            onDismiss = onDismiss,
            onConfirm = onDismiss,
            cancelLabel = "关闭",
        ) {
            Text(
                text = "账号服务暂时不可用，请重新打开 Vela 再试。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
        }
        return
    }
    val state by bridge.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val busy = state.busy || state.status == DeepSeekSignInStatus.WAITING_BROWSER ||
        state.status == DeepSeekSignInStatus.EXCHANGING
    // v0.8: opening the DeepSeek sheet while signed in always refreshes the real wallet once.
    var autoRefreshed by remember { mutableStateOf(false) }
    LaunchedEffect(state.signedIn, busy) {
        if (!autoRefreshed && state.signedIn && !busy) {
            autoRefreshed = true
            scope.launch { runCatching { bridge.refreshDeepSeekAccountAndBalance() } }
        }
    }
    // v0.9: 登录 / 刷新余额接 VelaMorphSubmitButton（缩成圆转圈 → 变蓝打勾 + 粒子）。
    var signInRequested by remember { mutableStateOf(false) }
    var signInFlash by remember { mutableStateOf(false) }
    LaunchedEffect(state.signedIn, busy) {
        if (!signInRequested) return@LaunchedEffect
        if (state.signedIn) {
            signInFlash = true
            delay(1500L)
            signInFlash = false
            signInRequested = false
        } else if (!busy) {
            signInRequested = false
        }
    }
    val signInPhase = when {
        signInFlash -> VelaSubmitPhase.SUCCESS
        signInRequested -> VelaSubmitPhase.LOADING
        else -> VelaSubmitPhase.IDLE
    }
    var balanceFlash by remember { mutableStateOf(false) }
    val balancePhase = when {
        state.balanceRefreshing -> VelaSubmitPhase.LOADING
        balanceFlash -> VelaSubmitPhase.SUCCESS
        else -> VelaSubmitPhase.IDLE
    }
    fun beginSignIn() {
        runCatching { bridge.startDeepSeekBrowserSignIn() }
            .onSuccess { signInRequested = true }
            .onFailure {
                signInRequested = false
                Toast.makeText(context, "打不开系统浏览器，请先设置默认浏览器", Toast.LENGTH_LONG).show()
            }
    }
    VelaFormSheet(
        title = "DeepSeek 账号",
        confirmLabel = "完成",
        onDismiss = onDismiss,
        onConfirm = onDismiss,
        cancelLabel = "关闭",
    ) {
        Text(
            text = "密码只在 DeepSeek 官方页面输入，不会经过 Vela。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        AccountStatusBlock(state = state, onRetry = {
            if (!state.balanceRefreshing) scope.launch { runCatching { bridge.refreshDeepSeekAccountAndBalance() } }
        })
        if (!state.signedIn || signInFlash) {
            VelaMorphSubmitButton(
                label = if (busy) "等待浏览器登录…" else "去浏览器登录 DeepSeek",
                phase = signInPhase,
                onClick = { if (!busy && !state.signedIn) beginSignIn() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && !state.signedIn,
                successLabel = "登录成功",
            )
            if (busy) {
                Text(
                    text = if (state.status == DeepSeekSignInStatus.EXCHANGING) "正在完成登录…"
                    else "请在浏览器里完成登录，完成后会自动回到这里。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        signInRequested = false
                        bridge.cancelDeepSeekSignIn()
                    }) {
                        Text("取消登录", color = colors.textSecondary)
                    }
                    TextButton(onClick = {
                        bridge.cancelDeepSeekSignIn()
                        beginSignIn()
                    }) {
                        Text("重新打开浏览器", color = colors.accentBlue)
                    }
                }
            }
        } else {
            VelaMorphSubmitButton(
                label = "刷新余额",
                phase = balancePhase,
                onClick = {
                    if (!state.balanceRefreshing && balancePhase == VelaSubmitPhase.IDLE) {
                        scope.launch {
                            runCatching { bridge.refreshDeepSeekAccountAndBalance() }
                            balanceFlash = true
                            delay(1300L)
                            balanceFlash = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.balanceRefreshing,
                successLabel = "已刷新",
                height = 44.dp,
            )
            // v0.9: 退出登录是危险操作 —— VelaHoldConfirmButton 按住 1.5s 确认，不再弹二次确认。
            VelaHoldConfirmButton(
                label = "按住退出登录",
                holdingLabel = "继续按住退出…",
                onConfirmed = { bridge.signOutDeepSeekAccount() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AccountStatusBlock(state: DeepSeekAccountState, onRetry: (() -> Unit)? = null) {
    val colors = VelaThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(
                            if (state.signedIn) colors.statusOnline else colors.textSecondary.copy(alpha = 0.5f),
                            CircleShape,
                        ),
                )
                Text(
                    text = when {
                        state.signedIn -> "已登录 DeepSeek 账号"
                        state.status == DeepSeekSignInStatus.WAITING_BROWSER -> "等待浏览器里完成登录"
                        state.status == DeepSeekSignInStatus.EXCHANGING -> "正在确认登录"
                        state.status == DeepSeekSignInStatus.FAILED -> "还没有登录成功"
                        else -> "还没有登录"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
            }
            if (state.signedIn) {
                Text(
                    text = when {
                        state.balanceRefreshing -> "正在查询账户余额…"
                        state.balanceLabel.isNotBlank() -> "账户余额：${state.balanceLabel}"
                        state.error != null -> "账户余额：暂时没查到"
                        else -> "点下方「刷新余额」查看账户余额"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
            state.error?.takeIf { it.isNotBlank() }?.let { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.signedIn && onRetry != null && !state.balanceRefreshing) {
                        TextButton(
                            onClick = onRetry,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text("重试", style = MaterialTheme.typography.labelMedium, color = colors.accentBlue)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Edits the 0-Token background policy in plain language: ordinary notifications stay purely
 * local; only urgent rules or the apps switched on here may ask the model to write a card.
 */
@Composable
internal fun TokenFocusSheet(onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val current by TokenPolicyRuntime.focusAppsFlow.collectAsStateWithLifecycle()
    val rows = remember {
        listOf(
            "学习通" to listOf("com.chaoxing.mobile"),
            "短信" to listOf("com.android.mms", "com.vivo.mms"),
            "微信" to listOf("com.tencent.mm"),
            "QQ" to listOf("com.tencent.mobileqq"),
        )
    }
    fun toggle(packages: List<String>, on: Boolean) {
        val next = if (on) current - packages.toSet() else current + packages.toSet()
        runCatching { TokenPolicyRuntime.setFocusApps(context, next) }
            .onFailure { Toast.makeText(context, "没能保存，请再试一次", Toast.LENGTH_SHORT).show() }
    }
    VelaFormSheet(
        title = "后台省 Token",
        confirmLabel = "完成",
        onDismiss = onDismiss,
        onConfirm = onDismiss,
        cancelLabel = "关闭",
    ) {
        Text(
            text = "普通消息只在手机本地整理，不消耗 Token。只有紧急消息，或下面打开的应用来了新消息，才请 Vela 润色卡片。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Column(Modifier.fillMaxWidth()) {
            rows.forEachIndexed { index, (label, packages) ->
                val checked = packages.any { it in current }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Switch) { toggle(packages, checked) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    VelaJellySwitch(
                        checked = checked,
                        onCheckedChange = { toggle(packages, checked) },
                    )
                }
                if (index != rows.lastIndex) HorizontalDivider(color = colors.outlineSubtle)
            }
        }
        Text(
            text = "微信只用来接收通知；无论这里是否打开，Vela 都不会读微信的屏幕或替你操作微信。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}
