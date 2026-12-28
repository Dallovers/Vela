package com.dallovers.phoneagent.ui.v05

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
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
import com.dallovers.phoneagent.autonomy.WatchdogCreationResult
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.autonomy.WatchdogTask
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaPillChoice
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
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AgentGlyph("spark", color = colors.textSecondary, modifier = Modifier.size(19.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = V05UiLogic.watchdogBannerText(activeCount),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = V05UiLogic.watchdogBannerHint(activeCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textSecondary.copy(alpha = 0.55f),
            )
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
        color = colors.surfaceElevated,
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
                color = colors.textSecondary,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = if (activeCount > 0) "帮我盯着 · $activeCount" else "帮我盯着",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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

    VelaFormSheet(
        title = "新增盯梢",
        confirmLabel = "开始盯着",
        onDismiss = onDismiss,
        onConfirm = { submit() },
        confirmEnabled = text.isNotBlank(),
    ) {
        if (activeCount > 0) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    text = "我的盯梢 · $activeCount",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentBlue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = onOpenManage)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        VelaGroupedField(
            value = text,
            onValueChange = {
                text = it.take(200)
                error = null
            },
            placeholder = "比如：学习通线代作业更新，或贴一个公告网页链接",
            label = "要盯什么",
            singleLine = false,
            minLines = 2,
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )
        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Text(
            text = "试试这样",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            suggestions.forEach { sample ->
                VelaPillChoice(
                    label = sample.removePrefix("帮我盯着"),
                    selected = text == sample,
                    onClick = {
                        text = sample
                        error = null
                    },
                )
            }
        }
        Text(
            text = "盯多久",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(3, 7, 14, 30).forEach { option ->
                VelaPillChoice(
                    label = "$option 天",
                    selected = days == option,
                    onClick = { days = option },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    var daysEditingId by remember { mutableStateOf<String?>(null) }
    var daysText by remember { mutableStateOf("7") }
    var deleteConfirmId by remember { mutableStateOf<String?>(null) }

    VelaFormSheet(
        title = "我的盯梢",
        confirmLabel = "新建",
        onDismiss = onDismiss,
        onConfirm = onNew,
        cancelLabel = "关闭",
    ) {
        if (tasks.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier.size(56.dp).clip(CircleShape).background(colors.surfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    AgentGlyph("spark", color = colors.textSecondary, modifier = Modifier.size(24.dp))
                }
                Text(
                    text = "还没有盯梢",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                Text(
                    text = "等作业、公告或快递更新，有变化再叫你",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                VelaCapsuleButton(text = "新建一个盯梢", onClick = onNew, primary = false)
            }
        }

        val displayNow = maxOf(now, System.currentTimeMillis())
        tasks.forEachIndexed { index, task ->
            if (index > 0) VelaHairline()
            val isChecking = checkingId == task.id
            val message = inlineMessage?.takeIf { it.first == task.id }?.second
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
                    Text(
                        text = V05UiLogic.watchdogStatusLabel(task, displayNow),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (task.status == WatchdogStatus.EXPIRED) colors.warning else colors.textSecondary,
                        maxLines = 1,
                    )
                }
                Text(
                    text = buildString {
                        append(V05UiLogic.channelLabel(task.channel))
                        if (task.keyword.isNotBlank()) append(" · 关键词 ${task.keyword.take(12)}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
                if (message != null) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WatchdogTextAction(
                        label = if (isChecking) "正在看…" else "现在看一次",
                        enabled = !isChecking && task.status == WatchdogStatus.RUNNING,
                        color = colors.accentBlue,
                        onClick = {
                            checkingId = task.id
                            inlineMessage = null
                            scope.launch {
                                val result = onCheckNow(task)
                                checkingId = null
                                inlineMessage = task.id to result.message
                            }
                        },
                    )
                    WatchdogTextAction(
                        label = "改天数",
                        color = colors.textSecondary,
                        onClick = {
                            val liveNow = System.currentTimeMillis()
                            val remaining = ((task.expiresAt - liveNow + V05UiLogic.DAY_MS / 2) / V05UiLogic.DAY_MS).coerceIn(1L, 30L).toString()
                            daysText = remaining
                            daysEditingId = if (daysEditingId == task.id) null else task.id
                            deleteConfirmId = null
                        },
                    )
                    when (task.status) {
                        WatchdogStatus.RUNNING -> WatchdogTextAction(
                            label = "暂停",
                            color = colors.textSecondary,
                            onClick = { onPause(task.id) },
                        )
                        WatchdogStatus.PAUSED, WatchdogStatus.EXPIRED -> WatchdogTextAction(
                            label = "继续",
                            color = colors.textSecondary,
                            onClick = {
                                val ok = onResume(task.id)
                                inlineMessage = task.id to if (ok) "已恢复，接着帮你盯着" else "已经到期了，先点「改天数」再继续"
                            },
                        )
                        WatchdogStatus.COMPLETED -> Unit
                    }
                    WatchdogTextAction(
                        label = "删除",
                        color = colors.textSecondary,
                        onClick = {
                            deleteConfirmId = if (deleteConfirmId == task.id) null else task.id
                            daysEditingId = null
                        },
                    )
                }
                if (daysEditingId == task.id) {
                    val parsed = daysText.trim().toIntOrNull()
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceElevated,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "从今天起重新算天数",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(3, 7, 14, 30).forEach { preset ->
                                    VelaPillChoice(
                                        label = "$preset 天",
                                        selected = parsed == preset,
                                        onClick = { daysText = preset.toString() },
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                VelaGroupedField(
                                    value = daysText,
                                    onValueChange = { input -> if (input.length <= 2 && input.all { it.isDigit() }) daysText = input },
                                    placeholder = "7",
                                    label = "天数（1–30）",
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                    modifier = Modifier.weight(1f),
                                )
                                VelaCapsuleButton(
                                    text = "保存",
                                    onClick = {
                                        val target = parsed ?: return@VelaCapsuleButton
                                        onSetDays(task.id, target)
                                        inlineMessage = task.id to "已改成再盯 $target 天"
                                        daysEditingId = null
                                    },
                                    enabled = parsed != null && parsed in 1..30,
                                )
                            }
                            Text(
                                text = "取消",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) { daysEditingId = null }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                if (deleteConfirmId == task.id) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.dangerContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "删掉「${task.title.take(20)}」？",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            WatchdogTextAction(
                                label = "留着",
                                color = colors.textSecondary,
                                onClick = { deleteConfirmId = null },
                            )
                            WatchdogTextAction(
                                label = "删除",
                                color = colors.danger,
                                bold = true,
                                onClick = {
                                    onDelete(task.id)
                                    deleteConfirmId = null
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun WatchdogTextAction(
    label: String,
    color: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    bold: Boolean = false,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
        color = if (enabled) color else color.copy(alpha = 0.4f),
        maxLines = 1,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp),
    )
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
