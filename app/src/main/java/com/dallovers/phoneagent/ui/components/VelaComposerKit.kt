package com.dallovers.phoneagent.ui.components

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier.semantics {
                contentDescription = "全局权限：${mode.label}，点按切换"
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                AgentGlyph("shield", color = colors.textSecondary, modifier = Modifier.size(13.dp))
                Text(
                    text = "全局权限 · ${mode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            GlobalAutonomyMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (option == mode) "${option.label} · 当前" else option.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (option == mode) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            Text(
                                text = modeSummary(option),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    onClick = {
                        open = false
                        if (option != mode) {
                            runCatching { GlobalAutonomyRuntime.setMode(context, option) }
                                .onFailure { Toast.makeText(context, it.message ?: "保存失败，请重试", Toast.LENGTH_SHORT).show() }
                        }
                    },
                )
            }
        }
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
            contentDescription = if (listening) "取消听写" else "添加图片或文件"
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
                color = colors.mintPulse,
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
                    color = colors.brandPrimary,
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

/** Shared DeepSeek account sign-in sheet (browser PKCE login + balance + sign out). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeepSeekAccountSheet(onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val bridge = remember(context) { (context.applicationContext as? AgentApplication)?.deepSeekAccount }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    if (bridge == null) {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard, sheetState = sheetState) {
            Text(
                text = "DeepSeek 账号暂时不可用，请重新打开 Vela 再试。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(20.dp),
            )
        }
        return
    }
    val state by bridge.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("DeepSeek 账号", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text(
                text = "用 DeepSeek 账号登录后，不用再手动填访问密钥。密码只在 DeepSeek 官方页面输入，不会经过 Vela。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            AccountStatusBlock(state = state)
            HorizontalDivider(color = colors.outlineSubtle)
            when {
                state.busy || state.status == DeepSeekSignInStatus.WAITING_BROWSER ||
                    state.status == DeepSeekSignInStatus.EXCHANGING -> {
                    Text(
                        text = if (state.status == DeepSeekSignInStatus.EXCHANGING) "正在完成登录…" else "已经打开浏览器，请在 DeepSeek 页面完成登录，完成后会自动回到这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { bridge.cancelDeepSeekSignIn() }) { Text("取消登录") }
                        TextButton(onClick = {
                            bridge.cancelDeepSeekSignIn()
                            bridge.startDeepSeekBrowserSignIn()
                        }) { Text("重新打开浏览器") }
                    }
                }
                state.signedIn -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { scope.launch { bridge.refreshDeepSeekAccountAndBalance() } }) { Text("刷新余额") }
                        TextButton(onClick = { bridge.signOutDeepSeekAccount() }) { Text("退出登录") }
                    }
                }
                else -> {
                    Surface(
                        onClick = {
                            runCatching { bridge.startDeepSeekBrowserSignIn() }
                                .onFailure { Toast.makeText(context, "打不开系统浏览器，请先设置默认浏览器", Toast.LENGTH_LONG).show() }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = colors.brandPrimary,
                    ) {
                        Text(
                            text = "用浏览器登录 DeepSeek 账号",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onBrandPrimary,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountStatusBlock(state: DeepSeekAccountState) {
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
                        .size(8.dp)
                        .background(if (state.signedIn) colors.mintPulse else colors.textSecondary.copy(alpha = 0.5f), CircleShape),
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
                    text = if (state.balanceLabel.isNotBlank()) "账户余额：${state.balanceLabel}" else "点下方「刷新余额」查看账户余额",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
            state.error?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
        }
    }
}

/**
 * Explains and edits the 0-Token background policy in plain language: ordinary notifications
 * stay purely local; only urgent rules or the apps switched on here may ask the model to
 * write a smoother card. All rows are whole-line tappable and use one skeleton.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = "后台省 Token",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = "普通消息只在手机本地整理和提醒，不调用大模型，不消耗 Token。只有收到紧急消息，或者下面打开的应用来了新消息，才会请 Vela 润色卡片文案；你主动点开消息追问时照常回答。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )
            rows.forEachIndexed { index, (label, packages) ->
                val checked = packages.any { it in current }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Switch) { toggle(packages, checked) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = checked,
                        onCheckedChange = { toggle(packages, checked) },
                    )
                }
                if (index != rows.lastIndex) HorizontalDivider(color = colors.outlineSubtle)
            }
            Text(
                text = "微信只用来接收通知；无论这里是否打开，Vela 都不会读微信的屏幕或替你操作微信。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
