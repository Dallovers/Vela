package com.dallovers.phoneagent.ui.v05

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogCreationResult
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.autonomy.WatchdogTask
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.V05UiLogic
import com.dallovers.phoneagent.v05.WatchdogCheckResult
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Always-visible banner pinned right under「今日要事」on the Proactive page.
 * 0 running watches -> gentle invitation; N -> "正在帮你盯着 · N 件事".
 */
@Composable
fun WatchdogBanner(
    activeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val hasActive = activeCount > 0
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = if (hasActive) {
                    "正在帮你盯着 $activeCount 件事，点开查看我的盯梢"
                } else {
                    "有等结果的事？让 Vela 帮我盯着更新，点一下新建盯梢"
                }
            },
        shape = RoundedCornerShape(16.dp),
        color = if (hasActive) colors.mintContainer else colors.surfaceCard,
        border = BorderStroke(1.dp, if (hasActive) colors.mintPulse.copy(alpha = 0.35f) else colors.outlineSubtle),
        shadowElevation = if (colors.isDark || hasActive) 0.dp else 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (hasActive) colors.mintPulse else colors.mintContainer,
                modifier = Modifier.size(32.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AgentGlyph(
                        "spark",
                        color = if (hasActive) colors.onMintPulse else colors.onMintContainer,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = V05UiLogic.watchdogBannerText(activeCount),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hasActive) colors.onMintContainer else colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = V05UiLogic.watchdogBannerHint(activeCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasActive) colors.onMintContainer.copy(alpha = 0.82f) else colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasActive) {
                Text(
                    text = "查看 ›",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onMintContainer,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Composer capsule「帮我盯着」, sits beside「操作手机」and「权限」. */
@Composable
fun WatchdogQuickPill(
    activeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (activeCount > 0) colors.mintContainer else colors.surfaceElevated,
        border = BorderStroke(1.dp, if (activeCount > 0) colors.mintPulse.copy(alpha = 0.4f) else colors.outlineSubtle),
        modifier = modifier.semantics {
            contentDescription = if (activeCount > 0) {
                "帮我盯着：正在盯 $activeCount 件事，点开新建或查看"
            } else {
                "帮我盯着：点一下新建盯梢"
            }
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            AgentGlyph(
                "spark",
                color = if (activeCount > 0) colors.onMintContainer else colors.mintPulse,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = if (activeCount > 0) "帮我盯着 · $activeCount" else "帮我盯着",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (activeCount > 0) colors.onMintContainer else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WatchdogCreateSheet(
    initialText: String = "",
    activeCount: Int,
    onDismiss: () -> Unit,
    onCreate: (text: String, days: Int) -> WatchdogCreationResult,
    onOpenManage: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    var text by rememberSaveable { mutableStateOf(initialText) }
    var days by rememberSaveable { mutableIntStateOf(7) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val suggestions = remember {
        listOf(
            "帮我盯着学习通线代作业的更新",
            "帮我盯着教务处公告网页的更新",
            "帮我盯着快递取件通知的更新",
        )
    }
    fun submit() {
        val result = onCreate(text, days)
        when (result) {
            is WatchdogCreationResult.Created -> onDismiss()
            is WatchdogCreationResult.Rejected -> error = result.reason
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceCard,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "让 Vela 帮你盯着",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (activeCount > 0) {
                    TextButton(onClick = onOpenManage) { Text("我的盯梢 · $activeCount") }
                }
            }
            Text(
                text = "把要等结果的事交给我：网页能直接看，其他应用只留意新通知，不会偷偷打开聊天消红点。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("试试这样说", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScrollCompat(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestions.forEach { sample ->
                        Surface(
                            onClick = {
                                text = sample
                                error = null
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.outlineSubtle),
                        ) {
                            Text(
                                text = sample.removePrefix("帮我盯着"),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it.take(200)
                    error = null
                },
                label = { Text("要盯什么") },
                placeholder = { Text("例如：帮我盯着学习通线代作业，或贴一个公告网页链接") },
                isError = error != null,
                supportingText = {
                    Text(error ?: "可以顺手写上「每 2 小时」「盯 3 天」；不写就默认每 1 小时看一次。")
                },
                minLines = 2,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) submit() }),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Text("想盯多久？", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScrollCompat(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(3, 7, 14, 30).forEach { option ->
                    FilterChip(
                        selected = days == option,
                        onClick = { days = option },
                        label = { Text("$option 天") },
                    )
                }
            }
            Text(
                text = "到时间会自动停止，期间随时可以暂停、改天数或删掉。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
            }

            Button(
                onClick = { submit() },
                enabled = text.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("开始盯着")
            }
            if (activeCount > 0) {
                TextButton(
                    onClick = onOpenManage,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("查看正在盯的 $activeCount 件事")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MyWatchdogSheet(
    tasks: List<WatchdogTask>,
    now: Long,
    onDismiss: () -> Unit,
    onNew: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Boolean,
    onSetDays: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onCheckNow: suspend (WatchdogTask) -> WatchdogCheckResult,
) {
    val colors = VelaThemeTokens.colors
    val scope = rememberCoroutineScope()
    var checkingId by remember { mutableStateOf<String?>(null) }
    var inlineMessage by remember { mutableStateOf<Pair<String, String>?>(null) }
    var daysTask by remember { mutableStateOf<WatchdogTask?>(null) }
    var deleteTask by remember { mutableStateOf<WatchdogTask?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "我的盯梢",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (tasks.isEmpty()) "还没有盯着的事" else "共 ${tasks.size} 条 · 有变化会第一时间叫你",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Button(
                    onClick = onNew,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    AgentGlyph("plus", color = colors.onBrandPrimary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建", maxLines = 1)
                }
            }
            Text(
                text = "三种盯法：网页直连、后台副屏看、仅盯通知不消红点。涉及付款、银行或系统设置的事不会被接管。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )

            if (tasks.isEmpty()) {
                VelaCard(containerColor = colors.bgCanvas) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(shape = RoundedCornerShape(14.dp), color = colors.mintContainer, modifier = Modifier.size(48.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                AgentGlyph("spark", color = colors.onMintContainer, modifier = Modifier.size(24.dp))
                            }
                        }
                        Text("有等结果的事？", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(
                            text = "比如等作业发布、等公告更新、等快递通知，交给 Vela 盯着，有变化再叫你。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Button(onClick = onNew, shape = RoundedCornerShape(999.dp)) { Text("新建一个盯梢") }
                    }
                }
            }

            val displayNow = maxOf(now, System.currentTimeMillis())
            tasks.forEach { task ->
                val isChecking = checkingId == task.id
                val message = inlineMessage?.takeIf { it.first == task.id }?.second
                VelaCard(containerColor = colors.bgCanvas, contentPadding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        V05Tag(
                            text = V05UiLogic.watchdogStatusLabel(task, displayNow),
                            container = when (task.status) {
                                WatchdogStatus.RUNNING -> colors.mintContainer
                                WatchdogStatus.PAUSED -> colors.warningContainer
                                WatchdogStatus.EXPIRED -> colors.dangerContainer
                                WatchdogStatus.COMPLETED -> colors.surfaceElevated
                            },
                            content = when (task.status) {
                                WatchdogStatus.RUNNING -> colors.onMintContainer
                                WatchdogStatus.PAUSED -> colors.warning
                                WatchdogStatus.EXPIRED -> colors.danger
                                WatchdogStatus.COMPLETED -> colors.textSecondary
                            },
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        V05Tag(
                            text = V05UiLogic.channelLabel(task.channel),
                            container = when (task.channel) {
                                WatchdogChannel.WEB_URL -> colors.mintContainer
                                WatchdogChannel.SECONDARY_SAFE_APP -> colors.skyContainer
                                WatchdogChannel.NOTIFICATION_TOPIC -> colors.surfaceElevated
                            },
                            content = when (task.channel) {
                                WatchdogChannel.WEB_URL -> colors.onMintContainer
                                WatchdogChannel.SECONDARY_SAFE_APP -> colors.skyInfo
                                WatchdogChannel.NOTIFICATION_TOPIC -> colors.textSecondary
                            },
                        )
                        if (task.keyword.isNotBlank()) {
                            V05Tag(text = "关键词：${task.keyword.take(12)}", container = colors.surfaceCard, content = colors.textSecondary)
                        }
                    }
                    val detail = task.url.ifBlank {
                        task.targetContent.ifBlank { V05UiLogic.channelHint(task.channel) }
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "上次查看：" + if (task.lastCheckedAt > 0L) {
                            SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(task.lastCheckedAt))
                        } else {
                            "还没看过"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    if (message != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.outlineSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = colors.outlineSubtle)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (isChecking) return@OutlinedButton
                                checkingId = task.id
                                inlineMessage = null
                                scope.launch {
                                    val result = onCheckNow(task)
                                    checkingId = null
                                    inlineMessage = task.id to result.message
                                }
                            },
                            enabled = !isChecking && task.status == WatchdogStatus.RUNNING,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 34.dp),
                        ) {
                            if (isChecking) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.6.dp)
                                Spacer(Modifier.width(5.dp))
                                Text("正在看…", style = MaterialTheme.typography.labelMedium)
                            } else {
                                Text("现在看一次", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        TextButton(
                            onClick = { daysTask = task },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 34.dp),
                        ) {
                            Text("改天数", style = MaterialTheme.typography.labelMedium)
                        }
                        when (task.status) {
                            WatchdogStatus.RUNNING -> TextButton(
                                onClick = { onPause(task.id) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 34.dp),
                            ) { Text("暂停", style = MaterialTheme.typography.labelMedium) }
                            WatchdogStatus.PAUSED, WatchdogStatus.EXPIRED -> TextButton(
                                onClick = {
                                    val ok = onResume(task.id)
                                    inlineMessage = task.id to if (ok) "已恢复，接着帮你盯着" else "已经到期了，先点「改天数」再继续"
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 34.dp),
                            ) { Text("继续", style = MaterialTheme.typography.labelMedium) }
                            WatchdogStatus.COMPLETED -> Unit
                        }
                        TextButton(
                            onClick = { deleteTask = task },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 34.dp),
                        ) {
                            Text("删除", color = colors.danger, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }

    daysTask?.let { task ->
        val liveNow = System.currentTimeMillis()
        val remaining = ((task.expiresAt - liveNow + V05UiLogic.DAY_MS / 2) / V05UiLogic.DAY_MS).coerceIn(1L, 30L).toString()
        var daysText by remember(task.id) { mutableStateOf(remaining) }
        val parsed = daysText.trim().toIntOrNull()
        AlertDialog(
            onDismissRequest = { daysTask = null },
            title = { Text("想再盯几天？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "「${task.title.take(24)}」从今天起重新算天数，最多 30 天。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(3, 7, 14, 30).forEach { preset ->
                            FilterChip(
                                selected = parsed == preset,
                                onClick = { daysText = preset.toString() },
                                label = { Text("$preset 天") },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = daysText,
                        onValueChange = { input -> if (input.length <= 2 && input.all { it.isDigit() }) daysText = input },
                        label = { Text("天数（1–30）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = parsed ?: return@TextButton
                        onSetDays(task.id, target)
                        inlineMessage = task.id to "已改成再盯 $target 天"
                        daysTask = null
                    },
                    enabled = parsed != null && parsed in 1..30,
                ) { Text("改好了") }
            },
            dismissButton = { TextButton(onClick = { daysTask = null }) { Text("取消") } },
        )
    }

    deleteTask?.let { task ->
        AlertDialog(
            onDismissRequest = { deleteTask = null },
            title = { Text("删掉这条盯梢？") },
            text = { Text("删掉后就不再帮你盯着「${task.title.take(24)}」了，之后还能重新建。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(task.id)
                    deleteTask = null
                }) { Text("删掉", color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTask = null }) { Text("留着") } },
        )
    }
}

@Composable
fun V05Tag(
    text: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = container,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = content,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** Local one-row horizontal scroll so suggestion chips never wrap oddly or push buttons away. */
@Composable
private fun Modifier.horizontalScrollCompat(): Modifier =
    this.then(Modifier.horizontalScroll(rememberScrollState()))
