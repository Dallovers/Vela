package com.dallovers.phoneagent.ui.proactive

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.proactive.*
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaPermissionRow
import com.dallovers.phoneagent.ui.components.VelaSectionHeader
import com.dallovers.phoneagent.ui.components.VelaStatusPill
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Muse / Ambient-AI style proactive page (Member B, phase 2).
 *
 * Layout, top to bottom:
 * 1. one calm natural-language briefing sentence + "规则" / "通知历史" entries;
 * 2. "此刻焦点": at most 1-2 focus cards — light source + time, one bold sentence,
 *    ≤2 lines of AI suggestion, scene action chips, "跟 Vela 聊聊这件事…", "暂不需要";
 * 3. folded "静默动态": low-priority notifications, folded proposals and archived history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProactiveHubScreen(
    store: ProactiveStore,
    secondaryStatus: SecondaryDisplayStatus,
    onExecuteProposal: (ProactiveProposal) -> Unit,
    modifier: Modifier = Modifier,
    history: NotificationHistoryStore? = null,
    feedback: ProactiveFeedbackLedger? = null,
    onOpenChat: ((ProactiveProposal, String) -> Unit)? = null,
    summarizer: (suspend (List<NotificationRecord>) -> String?)? = null,
) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val emptyRecords = remember { MutableStateFlow(emptyList<NotificationRecord>()) }
    val emptyEvents = remember { MutableStateFlow(emptyList<FeedbackEvent>()) }
    val records by (history?.records ?: emptyRecords).collectAsStateWithLifecycle()
    val feedbackEvents by (feedback?.events ?: emptyEvents).collectAsStateWithLifecycle()

    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val synthesizer = remember { LocalBriefingSynthesizer() }
    val briefing = remember(records, snapshot.proposals, feedbackEvents) {
        synthesizer.synthesize(records, snapshot.pendingProposals, feedback)
    }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showLedger by rememberSaveable { mutableStateOf(false) }
    var digestExpanded by rememberSaveable { mutableStateOf(false) }
    val enabledRules = snapshot.rules.count { it.enabled }

    val accept: (ProactiveProposal, String) -> Unit = { proposal, note ->
        feedback?.recordAcceptance(proposal.sourceApp, proposal.conversationKey)
        if (store.hasProposal(proposal.id)) {
            store.markProposalStatus(proposal.id, ProposalStatus.APPROVED, note)
        }
    }
    val dispatchChat: (ProactiveProposal, String) -> Unit = { proposal, message ->
        val open = onOpenChat
        if (open != null) open(proposal, message) else onExecuteProposal(proposal.copy(recommendedPrompt = message))
    }
    val handleDismiss: (ProactiveProposal) -> Unit = { proposal ->
        feedback?.recordDismissal(proposal.sourceApp, proposal.conversationKey)
        if (store.hasProposal(proposal.id)) {
            store.markProposalStatus(proposal.id, ProposalStatus.DISMISSED, "主人点了暂不需要")
        }
    }
    val handleAction: (ProactiveProposal, ProposalActionOption) -> Unit = { proposal, option ->
        if (option.kind == ProposalActionOption.KIND_CALENDAR) {
            when (val result = ProactiveActions.writeProposalToCalendar(context, proposal)) {
                ProposalCalendarResult.NoDeadline ->
                    Toast.makeText(context, "这条建议里没有识别到明确的截止时间", Toast.LENGTH_SHORT).show()
                is ProposalCalendarResult.Ready -> when (val write = result.write) {
                    is CalendarWriteOutcome.Inserted -> {
                        feedback?.recordAcceptance(proposal.sourceApp, proposal.conversationKey)
                        if (store.hasProposal(proposal.id)) {
                            store.markProposalStatus(proposal.id, ProposalStatus.COMPLETED, "已写入系统日历")
                        }
                        Toast.makeText(context, "已写入日历：${result.draft.title}", Toast.LENGTH_SHORT).show()
                    }
                    is CalendarWriteOutcome.NeedPermission ->
                        launchCalendarEditor(context, write.fallbackIntent, "打开系统日历确认时间")
                    is CalendarWriteOutcome.NoCalendar ->
                        launchCalendarEditor(context, write.fallbackIntent, "没有可写入的日历账户，已打开日历编辑器")
                    is CalendarWriteOutcome.Failed ->
                        launchCalendarEditor(context, write.fallbackIntent, write.message)
                }
            }
        } else {
            accept(proposal, "主人选择：${option.label}")
            if (option.label.contains("副屏")) {
                onExecuteProposal(proposal.copy(recommendedPrompt = option.prompt))
            } else {
                dispatchChat(proposal, option.prompt)
            }
        }
    }
    val handleChat: (ProactiveProposal, String) -> Unit = { proposal, message ->
        accept(proposal, "主人想聊一聊这件事")
        dispatchChat(proposal, message)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        // 1. Calm briefing header
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, if (colors.isDark) colors.outlineSubtle else Color.Transparent),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)))
                    .padding(VelaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(colors.mintPulse))
                    Text(
                        text = "今日轻量简报",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.86f),
                        modifier = Modifier.weight(1f),
                    )
                    HeroPill(
                        text = if (enabledRules > 0) "规则 $enabledRules" else "规则",
                        onClick = { showRules = true },
                    )
                    HeroPill(
                        text = if (records.isNotEmpty()) "通知历史 ${records.size}" else "通知历史",
                        onClick = { showHistory = true },
                    )
                }
                Text(
                    text = briefing.headline,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Text(
                    text = if (secondaryStatus.available) {
                        "副屏通道就绪（${secondaryStatus.transport}）· 已启用 $enabledRules 条主动规则"
                    } else {
                        "已启用 $enabledRules 条主动规则 · 副屏未连接时批准后将直接转入 Vela 对话处理"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
        }

        // 2. Focus cards (at most 2)
        VelaSectionHeader(
            title = "此刻焦点",
            count = briefing.focus.size,
            trailing = {
                if (briefing.focus.isEmpty()) {
                    TextButton(onClick = { store.addPracticeProposal() }) {
                        Text("+ 本地演练", color = colors.mintPulse)
                    }
                }
            },
        )
        if (briefing.focus.isEmpty()) {
            VelaCard {
                Text(
                    text = "现在没有需要你立刻处理的事",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Vela 正在安静地帮你留意通知和截屏。开启「规则」里的学习通通知、截屏识别或定时巡检后，" +
                        "真正值得你看一眼的变化会出现在这里，其余都会收进下方静默动态。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showRules = true },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.mintPulse,
                            contentColor = colors.onMintPulse,
                        ),
                    ) { Text("去开启规则") }
                    OutlinedButton(
                        onClick = { store.addPracticeProposal() },
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("生成演练卡片") }
                }
            }
        } else {
            briefing.focus.forEach { proposal ->
                FocusCard(
                    proposal = proposal,
                    onAction = handleAction,
                    onChat = handleChat,
                    onDismiss = handleDismiss,
                )
            }
        }

        // 3. Folded quiet digest
        VelaSectionHeader(
            title = "静默动态",
            count = briefing.digestGroups.size,
            trailing = { TextButton(onClick = { showLedger = true }) { Text("账本 ▸") } },
        )
        VelaCard(onClick = { digestExpanded = !digestExpanded }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (briefing.digestGroups.isEmpty()) "暂时没有静默动态" else "已静默收好 ${briefing.digestGroups.size} 组动态",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (briefing.digestGroups.isEmpty()) {
                            "低优先级通知、定时巡检汇总和已归档记录会折叠在这里。"
                        } else {
                            "低优先级通知、巡检汇总和其余提案 · 过去 3 小时共留意 ${briefing.reviewedCount} 条"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = if (digestExpanded) "收起 ▾" else "展开 ▸",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.mintPulse,
                )
            }
        }
        if (digestExpanded && briefing.digestGroups.isNotEmpty()) {
            VelaCard {
                briefing.digestGroups.forEachIndexed { index, group ->
                    if (index > 0) HorizontalDivider(color = colors.outlineSubtle)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            VelaStatusPill(
                                text = group.appLabel.ifBlank { group.packageName.ifBlank { "系统" } },
                                dotColor = if (group.kind == DigestGroup.KIND_SILENT) colors.textSecondary else colors.skyInfo,
                                containerColor = colors.surfaceElevated,
                                contentColor = colors.textPrimary,
                            )
                            Text(
                                text = group.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${group.count} 条 · ${relativeTime(group.latestAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                        if (group.preview.isNotBlank()) {
                            Text(
                                text = group.preview,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showRules) {
        ProactiveRulesSheet(store = store, onDismiss = { showRules = false })
    }
    if (showHistory && history != null) {
        NotificationHistorySheet(
            history = history,
            summarizer = summarizer,
            onDismiss = { showHistory = false },
        )
    }
    if (showLedger) {
        ProactiveLedgerSheet(logs = snapshot.actionLogs, onDismiss = { showLedger = false })
    }
}

@Composable
private fun HeroPill(text: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = Color.White.copy(alpha = 0.14f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun FocusCard(
    proposal: ProactiveProposal,
    onAction: (ProactiveProposal, ProposalActionOption) -> Unit,
    onChat: (ProactiveProposal, String) -> Unit,
    onDismiss: (ProactiveProposal) -> Unit,
) {
    val colors = VelaThemeTokens.colors
    var chatting by rememberSaveable(proposal.id) { mutableStateOf(false) }
    var idea by rememberSaveable(proposal.id) { mutableStateOf("") }
    val headline = proposal.situation.ifBlank { proposal.title }
    VelaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VelaStatusPill(
                text = proposal.sourceLabel.ifBlank { proposal.source.label },
                dotColor = colors.mintPulse,
                containerColor = colors.mintContainer,
                contentColor = colors.onMintContainer,
            )
            Text(
                text = relativeTime(proposal.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = headline,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        val pitch = proposal.assistantPitch.ifBlank { proposal.summary }
        if (pitch.isNotBlank() && pitch != headline) {
            Text(
                text = pitch,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val matchedCourseware = proposal.relatedAttachmentHint.trim()
        if (matchedCourseware.isNotBlank() &&
            !matchedCourseware.startsWith("可一键") &&
            !matchedCourseware.startsWith("可归档") &&
            !matchedCourseware.startsWith("包含可打开") &&
            !matchedCourseware.startsWith("静默巡检") &&
            !matchedCourseware.startsWith("L1 ")
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
            ) {
                Text(
                    text = if (matchedCourseware.startsWith("已关联")) matchedCourseware else "已匹配课件：$matchedCourseware",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.brandPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        if (proposal.suggestedActions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                proposal.suggestedActions.forEach { option ->
                    val accent = option.kind == ProposalActionOption.KIND_CALENDAR
                    Surface(
                        onClick = { onAction(proposal, option) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (accent) colors.mintPulse else colors.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (accent) colors.mintPulse else colors.outlineSubtle,
                        ),
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (accent) colors.onMintPulse else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = colors.outlineSubtle)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = { chatting = !chatting }) {
                Text(
                    text = if (chatting) "先不聊了" else "跟 Vela 聊聊这件事…",
                    color = colors.mintPulse,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onDismiss(proposal) }) {
                Text("暂不需要", color = colors.textSecondary)
            }
        }
        if (chatting) {
            OutlinedTextField(
                value = idea,
                onValueChange = { idea = it.take(300) },
                placeholder = { Text("跟 Vela 聊聊这件事…（可以先说说你的想法，也可以直接开始）") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        val message = proactiveChatMessage(proposal, idea)
                        chatting = false
                        idea = ""
                        onChat(proposal, message)
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.mintPulse,
                        contentColor = colors.onMintPulse,
                    ),
                ) {
                    Text(if (idea.isBlank()) "直接开始聊" else "带着这个想法去聊")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationHistorySheet(
    history: NotificationHistoryStore,
    summarizer: (suspend (List<NotificationRecord>) -> String?)?,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val records by history.records.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<String?>(null) }
    var summarizing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val visible = records.filter { it.postedAt <= now + 60_000L }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "通知历史",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (visible.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text("清空", color = colors.textSecondary)
                    }
                }
            }
            Text(
                text = "仅保存在本机 · 保留最近 48 小时 / 500 条 · 验证码、银行与支付类通知不会入库。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Button(
                onClick = {
                    if (!summarizing) {
                        summarizing = true
                        scope.launch {
                            val today = history.today()
                            val result = runCatching { summarizer?.invoke(today) }.getOrNull()
                            summary = result?.takeIf { it.isNotBlank() } ?: ProactiveNarration.localSummary(today)
                            summarizing = false
                        }
                    }
                },
                enabled = !summarizing && visible.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.mintPulse,
                    contentColor = colors.onMintPulse,
                ),
            ) {
                if (summarizing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.onMintPulse,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Vela 正在翻看今天的通知…")
                } else {
                    Text("让 Vela 总结今天全部通知")
                }
            }
            if (visible.isEmpty()) {
                Text(
                    text = "还没有记录到通知。请在系统设置里为 Vela 开启「通知使用权」，之后白名单应用的通知会被静默记下。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            summary?.let { text ->
                VelaCard(
                    containerColor = colors.mintContainer,
                    borderColor = colors.mintPulse.copy(alpha = 0.35f),
                ) {
                    Text(
                        text = "今日总结",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onMintContainer,
                    )
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onMintContainer,
                    )
                }
            }
            if (visible.isNotEmpty()) {
                val grouped = visible.groupBy { dayLabel(it.postedAt) }
                grouped.forEach { (day, rows) ->
                    Text(
                        text = "$day · ${rows.size} 条",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    rows.forEach { record -> HistoryRow(record) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空通知历史？") },
            text = { Text("会删除本机记录的全部通知历史，主动简报将暂时变空。此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    history.clear()
                    summary = null
                    confirmClear = false
                }) { Text("清空", color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun HistoryRow(record: NotificationRecord) {
    val colors = VelaThemeTokens.colors
    VelaCard(containerColor = colors.bgCanvas) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VelaStatusPill(
                text = record.appLabel.ifBlank { record.packageName },
                dotColor = colors.skyInfo,
                containerColor = colors.surfaceElevated,
                contentColor = colors.textPrimary,
            )
            Text(
                text = record.threadLabel,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = clockLabel(record.postedAt),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
        if (record.title.isNotBlank() && record.title != record.threadLabel) {
            Text(
                text = record.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )
        }
        if (record.text.isNotBlank()) {
            Text(
                text = record.text,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProactiveRulesSheet(store: ProactiveStore, onDismiss: () -> Unit) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDetail by remember { mutableStateOf("") }
    var newSource by remember { mutableStateOf(SignalSource.NOTIFICATION) }
    var addingApp by remember { mutableStateOf(false) }
    var newPkg by remember { mutableStateOf("") }
    var newAppName by remember { mutableStateOf("") }
    val listenerReady = remember {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().contains(context.packageName)
    }
    val mediaReady = remember { ScreenshotWatcher.hasPermission(context) }
    val calendarReady = remember { CalendarTool.hasPermission(context) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "主动感知与巡检规则",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { adding = !adding }) { Text(if (adding) "收起" else "+ 新增") }
            }
            Text(
                text = "规则由本地触发器消费（通知监听 / 截屏检测 / 定时调度 / 日历临近）。开启后仅在授权范围内运行，所有主动建议都只提议、不擅自执行。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            VelaCard(containerColor = colors.bgCanvas) {
                Text(
                    text = "监听与授权状态",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                VelaPermissionRow(
                    title = "通知使用权",
                    subtitle = "静默记录白名单应用的通知历史，并实时捕获重要提醒",
                    ready = listenerReady,
                    statusLabel = if (listenerReady) "已开启" else "去开启",
                    onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                            .onFailure {
                                Toast.makeText(context, "无法自动打开，请在系统设置中搜索“通知使用权”", Toast.LENGTH_SHORT).show()
                            }
                    },
                )
                HorizontalDivider(color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "截屏识别（读取新截图）",
                    subtitle = "本地 OCR 抽取截图里的截止时间、报名与链接，图片不上传",
                    ready = mediaReady,
                    statusLabel = if (mediaReady) "已授权" else "去授权",
                    onClick = { requestRuntimePermissions(context, arrayOf(screenshotPermission()), REQUEST_MEDIA_PERMISSION) },
                )
                HorizontalDivider(color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "日历读写",
                    subtitle = "把建议里的截止时间写进系统日历，并提醒临近日程",
                    ready = calendarReady,
                    statusLabel = if (calendarReady) "已授权" else "去授权",
                    onClick = {
                        requestRuntimePermissions(
                            context,
                            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                            REQUEST_CALENDAR_PERMISSION,
                        )
                    },
                )
            }
            if (adding) {
                VelaCard(containerColor = colors.bgCanvas) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it.take(48) },
                        label = { Text("规则名称") },
                        placeholder = { Text("例如：学习通新作业提醒") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SignalSource.entries.filter { it != SignalSource.MANUAL }.forEach { src ->
                            FilterChip(
                                selected = newSource == src,
                                onClick = { newSource = src },
                                label = { Text(src.label) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = newDetail,
                        onValueChange = { newDetail = it.take(160) },
                        label = { Text("触发后希望 Vela 做什么") },
                        placeholder = { Text("例如：提取课程与截止时间，提示我匹配课件") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            store.addRule(newTitle, newSource, newDetail)
                            newTitle = ""
                            newDetail = ""
                            adding = false
                        },
                        enabled = newTitle.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("保存并启用规则") }
                }
            }
            snapshot.rules.forEach { rule ->
                VelaCard(containerColor = colors.bgCanvas) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(rule.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${rule.source.label} · ${rule.level.badge}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mintPulse,
                            )
                            Text(rule.detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        Switch(checked = rule.enabled, onCheckedChange = { store.toggleRule(rule.id, it) })
                    }
                }
            }

            Text(
                text = "监听白名单",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Text(
                text = "只有这些应用的通知会被静默记入通知历史并触发实时规则。默认包含学习通、短信、微信、QQ，可自行增删。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            VelaCard(containerColor = colors.bgCanvas) {
                if (snapshot.whitelist.isEmpty()) {
                    Text(
                        text = "白名单为空：目前不会记录任何通知。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                snapshot.whitelist.forEachIndexed { index, app ->
                    if (index > 0) HorizontalDivider(color = colors.outlineSubtle)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = app.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                        TextButton(onClick = { store.removeWhitelistApp(app.packageName) }) {
                            Text("移除", color = colors.textSecondary)
                        }
                    }
                }
                if (snapshot.whitelist.isNotEmpty()) HorizontalDivider(color = colors.outlineSubtle)
                TextButton(
                    onClick = { addingApp = !addingApp },
                    enabled = snapshot.whitelist.size < ProactiveSignalPolicy.MAX_WHITELIST_APPS,
                ) {
                    Text(if (addingApp) "收起添加" else "+ 添加应用", color = colors.mintPulse)
                }
                if (addingApp) {
                    val pkgInvalid = newPkg.isNotBlank() && !ProactiveSignalPolicy.isValidPackageName(newPkg)
                    OutlinedTextField(
                        value = newPkg,
                        onValueChange = { newPkg = it.trim().take(120) },
                        label = { Text("应用包名") },
                        placeholder = { Text("例如 com.tencent.mm") },
                        singleLine = true,
                        isError = pkgInvalid,
                        supportingText = if (pkgInvalid) {
                            { Text("包名格式应类似 com.example.app") }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newAppName,
                        onValueChange = { newAppName = it.take(ProactiveSignalPolicy.MAX_APP_LABEL_CHARS) },
                        label = { Text("显示名称（可选）") },
                        placeholder = { Text("例如 微信") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            store.addWhitelistApp(newPkg, newAppName)
                            newPkg = ""
                            newAppName = ""
                            addingApp = false
                        },
                        enabled = ProactiveSignalPolicy.isValidPackageName(newPkg) &&
                            newPkg != ProactiveSignalPolicy.SELF_PACKAGE,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("加入监听白名单") }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProactiveLedgerSheet(logs: List<ProactiveActionLog>, onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("自主行动账本（Why & What）", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "按时间倒序记录每一次触发信号、主人决策与执行结果，确保透明可追溯。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (logs.isEmpty()) {
                Text("目前还没有记录。", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            } else {
                logs.forEach { log ->
                    VelaCard(containerColor = colors.bgCanvas) {
                        Text(log.triggerSummary, style = MaterialTheme.typography.titleSmall)
                        Text("动作：${log.actionTaken}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "结果：${log.outcome} · ${formatShortTime(log.timestamp)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun launchCalendarEditor(context: Context, intent: Intent, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "没有找到可用的日历应用", Toast.LENGTH_SHORT).show()
    }
}

private const val REQUEST_MEDIA_PERMISSION = 43
private const val REQUEST_CALENDAR_PERMISSION = 44

private fun screenshotPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun requestRuntimePermissions(context: Context, permissions: Array<String>, requestCode: Int) {
    val activity = context as? ComponentActivity
    if (activity != null) {
        activity.requestPermissions(permissions, requestCode)
    } else {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
            )
        }
    }
}

private fun dayLabel(timestamp: Long): String =
    SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date(timestamp))

private fun clockLabel(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun formatShortTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
