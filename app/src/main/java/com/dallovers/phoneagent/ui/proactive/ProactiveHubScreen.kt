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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
 * Chat-first Proactive Assistant screen.
 *
 * Vela proactively sends conversational messages into this feed (and posts Android system
 * notifications) whenever important notifications, screenshots, calendar events, or patrols
 * arrive. The owner can reply naturally right here in multi-turn chat, use quick-reply chips,
 * or hand off any topic to phone/secondary-display execution.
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
    onReplyInChat: (suspend (List<ProactiveChatMessage>, String) -> String)? = null,
    onTestNotification: (() -> String)? = null,
) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val emptyRecords = remember { MutableStateFlow(emptyList<NotificationRecord>()) }
    val records by (history?.records ?: emptyRecords).collectAsStateWithLifecycle()

    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var showRules by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showLedger by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var replying by remember { mutableStateOf(false) }

    val enabledRules = snapshot.rules.count { it.enabled }
    val proposalsById = remember(snapshot.proposals) { snapshot.proposals.associateBy { it.id } }
    val messages = snapshot.chatMessages

    LaunchedEffect(messages.size, replying) {
        val total = messages.size + if (replying) 1 else 0
        if (total > 0) {
            runCatching { listState.animateScrollToItem(total - 1) }
        }
    }

    val sendUserReply: (String) -> Unit = { rawText ->
        val clean = rawText.trim()
        if (clean.isNotEmpty() && !replying) {
            val historySnapshot = snapshot.chatMessages
            store.appendChatMessage(ProactiveChatMessage(role = "user", text = clean))
            draft = ""
            focus.clearFocus()
            replying = true
            scope.launch {
                val reply = runCatching {
                    onReplyInChat?.invoke(historySnapshot, clean)
                        ?: ProactiveNarration.localChatReply(clean, records, snapshot.proposals)
                }.getOrElse {
                    ProactiveNarration.localChatReply(clean, records, snapshot.proposals)
                }
                store.appendChatMessage(ProactiveChatMessage(role = "assistant", text = reply))
                replying = false
            }
        }
    }

    val handleCalendarQuickAction: (ProactiveProposal) -> Unit = { proposal ->
        when (val result = ProactiveActions.writeProposalToCalendar(context, proposal)) {
            ProposalCalendarResult.NoDeadline ->
                Toast.makeText(context, "这条消息里没有识别到明确的截止时间", Toast.LENGTH_SHORT).show()
            is ProposalCalendarResult.Ready -> when (val write = result.write) {
                is CalendarWriteOutcome.Inserted -> {
                    feedback?.recordAcceptance(proposal.sourceApp, proposal.conversationKey)
                    if (store.hasProposal(proposal.id)) {
                        store.markProposalStatus(proposal.id, ProposalStatus.COMPLETED, "已写入系统日历")
                    }
                    store.appendChatMessage(
                        ProactiveChatMessage(
                            role = "assistant",
                            text = "好嘞，已经帮你把「${result.draft.title}」记进系统日历啦 ✓",
                            sourceLabel = "系统日历",
                        ),
                    )
                }
                is CalendarWriteOutcome.NeedPermission ->
                    launchCalendarEditor(context, write.fallbackIntent, "打开系统日历确认时间")
                is CalendarWriteOutcome.NoCalendar ->
                    launchCalendarEditor(context, write.fallbackIntent, "没有可写入的日历账户，已打开日历编辑器")
                is CalendarWriteOutcome.Failed ->
                    launchCalendarEditor(context, write.fallbackIntent, write.message)
            }
        }
    }

    val handleDismissProposal: (ProactiveProposal) -> Unit = { proposal ->
        feedback?.recordDismissal(proposal.sourceApp, proposal.conversationKey)
        if (store.hasProposal(proposal.id)) {
            store.markProposalStatus(proposal.id, ProposalStatus.DISMISSED, "主人点了暂不需要")
        }
    }

    val handleExecutePhone: (ProactiveProposal) -> Unit = { proposal ->
        feedback?.recordAcceptance(proposal.sourceApp, proposal.conversationKey)
        if (store.hasProposal(proposal.id)) {
            store.markProposalStatus(proposal.id, ProposalStatus.APPROVED, "主人交给 Vela 执行")
        }
        onExecuteProposal(proposal)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Compact calm status bar at top of the proactive chat
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VelaSpacing.lg, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.mintPulse))
            Text(
                text = buildString {
                    append(if (enabledRules > 0) "主动留意中" else "未开启监听规则")
                    if (records.isNotEmpty()) append(" · 已记 ${records.size} 条通知")
                    if (secondaryStatus.available) append(" · 副屏就绪")
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            CompactHeaderPill(
                text = if (records.isNotEmpty()) "通知历史 ${records.size}" else "通知历史",
                onClick = { showHistory = true },
            )
            CompactHeaderPill(
                text = if (enabledRules > 0) "规则 $enabledRules" else "规则",
                onClick = { showRules = true },
            )
        }
        HorizontalDivider(color = colors.outlineSubtle.copy(alpha = 0.6f))

        // Chat stream (oldest -> newest)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (messages.isEmpty()) {
                item(key = "welcome") {
                    VelaChatGreeting(
                        onSummarizeToday = { sendUserReply("帮我总结一下今天收到的通知，有要紧事吗？") },
                        onSimulateMessage = {
                            store.addPracticeProposal()
                            onTestNotification?.invoke()
                        },
                        onOpenRules = { showRules = true },
                    )
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    if (msg.role == "user") {
                        UserProactiveBubble(message = msg)
                    } else {
                        val linked = msg.proposalId.takeIf { it.isNotBlank() }?.let { proposalsById[it] }
                        VelaProactiveBubble(
                            message = msg,
                            proposal = linked,
                            secondaryAvailable = secondaryStatus.available,
                            onCalendar = { linked?.let(handleCalendarQuickAction) },
                            onExecutePhone = { linked?.let(handleExecutePhone) },
                            onQuickReply = { replyText ->
                                if (linked != null && linked.status == ProposalStatus.PENDING) {
                                    feedback?.recordAcceptance(linked.sourceApp, linked.conversationKey)
                                    store.markProposalStatus(linked.id, ProposalStatus.APPROVED, "主人选择继续聊")
                                }
                                sendUserReply(replyText)
                            },
                            onDismiss = { linked?.let(handleDismissProposal) },
                        )
                    }
                }
            }

            if (replying) {
                item(key = "typing") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp, 18.dp, 18.dp, 18.dp),
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.outlineSubtle),
                        ) {
                            Text(
                                text = "Vela 正在回复…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }

        // Sticky bottom chat composer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuickPromptChip("总结今天通知") {
                    sendUserReply("帮我总结一下今天收到的通知，哪些最值得注意？")
                }
                QuickPromptChip("发一条测试通知") {
                    val outcome = onTestNotification?.invoke() ?: "no_handler"
                    val tip = when (outcome) {
                        "posted" -> "已发送系统通知，下拉状态栏可以看到"
                        "permission_denied" -> "请先在「规则」里开启通知推送权限"
                        else -> "系统通知未启用，请检查应用通知权限"
                    }
                    Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
                }
                val latestTopic = snapshot.proposals.firstOrNull { it.status != ProposalStatus.DISMISSED }
                if (latestTopic != null) {
                    QuickPromptChip(if (secondaryStatus.available) "让 Vela 副屏处理" else "让 Vela 操作手机") {
                        handleExecutePhone(latestTopic)
                    }
                }
                QuickPromptChip("行动账本") { showLedger = true }
            }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = colors.surfaceCard,
                border = BorderStroke(1.dp, colors.outlineSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "回复 Vela，或问问今天有什么事…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textSecondary.copy(alpha = 0.7f),
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it.take(600) },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.brandPrimary),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val canSend = draft.isNotBlank() && !replying
                    Surface(
                        onClick = { if (canSend) sendUserReply(draft) },
                        shape = CircleShape,
                        color = if (canSend) colors.userBubble else colors.surfaceElevated,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "↑",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (canSend) colors.onUserBubble else colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRules) {
        ProactiveRulesSheet(
            store = store,
            onTestNotification = onTestNotification,
            onDismiss = { showRules = false },
        )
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
private fun CompactHeaderPill(text: String, onClick: () -> Unit) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun QuickPromptChip(text: String, onClick: () -> Unit) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceElevated,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun VelaChatGreeting(
    onSummarizeToday: () -> Unit,
    onSimulateMessage: () -> Unit,
    onOpenRules: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.mintPulse))
            Text("Vela", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text("· 随时待命", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
        Surface(
            shape = RoundedCornerShape(6.dp, 20.dp, 20.dp, 20.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(
                text = "嗨，我会安静地帮你留意学习通、QQ、微信通知和截屏里的要紧事。发现值得注意的变化时，我会直接在这里给你发消息，也会弹通知提醒你。随时可以直接回复我～",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickPromptChip("总结今天通知", onSummarizeToday)
            QuickPromptChip("模拟一条主动消息", onSimulateMessage)
            QuickPromptChip("去配置规则", onOpenRules)
        }
    }
}

@Composable
private fun UserProactiveBubble(message: ProactiveChatMessage) {
    val colors = VelaThemeTokens.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp, 6.dp, 20.dp, 20.dp),
            color = colors.userBubble,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onUserBubble,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
            )
        }
        Text(
            text = relativeTime(message.timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun VelaProactiveBubble(
    message: ProactiveChatMessage,
    proposal: ProactiveProposal?,
    secondaryAvailable: Boolean,
    onCalendar: () -> Unit,
    onExecutePhone: () -> Unit,
    onQuickReply: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val hasDeadline = remember(proposal?.id, proposal?.summary, proposal?.title) {
        proposal != null && ProactiveActions.calendarDraftFor(proposal) != null
    }
    val matchedCourseware = message.attachmentHint.ifBlank { proposal?.relatedAttachmentHint.orEmpty() }.trim()
    val showCourseware = matchedCourseware.isNotBlank() &&
        !matchedCourseware.startsWith("可一键") &&
        !matchedCourseware.startsWith("可归档") &&
        !matchedCourseware.startsWith("包含可打开") &&
        !matchedCourseware.startsWith("静默巡检") &&
        !matchedCourseware.startsWith("L1 ")
    val isPending = proposal != null && proposal.status == ProposalStatus.PENDING

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.mintPulse))
            Text(
                text = "Vela",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            if (message.sourceLabel.isNotBlank()) {
                Text(
                    text = "· ${message.sourceLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
            Text(
                text = "· ${relativeTime(message.timestamp)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }

        Surface(
            shape = RoundedCornerShape(6.dp, 20.dp, 20.dp, 20.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val title = proposal?.title?.trim().orEmpty()
                if (title.isNotBlank() && !message.text.contains(title.take(6))) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                )
                if (showCourseware) {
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
            }
        }

        if (isPending && proposal != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasDeadline) {
                    Surface(
                        onClick = onCalendar,
                        shape = RoundedCornerShape(999.dp),
                        color = colors.mintPulse,
                    ) {
                        Text(
                            text = "加进日历",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onMintPulse,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
                Surface(
                    onClick = { onQuickReply("帮我理一下「${proposal.title}」的要点和下一步安排") },
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceCard,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                ) {
                    Text(
                        text = "帮我理要点",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
                Surface(
                    onClick = onExecutePhone,
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceCard,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                ) {
                    Text(
                        text = if (secondaryAvailable) "去副屏处理" else "帮我操作手机",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("不用管", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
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
private fun ProactiveRulesSheet(
    store: ProactiveStore,
    onTestNotification: (() -> String)? = null,
    onDismiss: () -> Unit,
) {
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
    val postNotifyReady = remember { ProactiveNotifications.hasPostPermission(context) }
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
                    title = "主动消息推送通知",
                    subtitle = "Vela 主动给你发消息时，同步弹出手机系统通知提醒",
                    ready = postNotifyReady,
                    statusLabel = if (postNotifyReady) "发测试通知" else "去开启",
                    onClick = {
                        if (postNotifyReady) {
                            val outcome = onTestNotification?.invoke() ?: "no_handler"
                            Toast.makeText(
                                context,
                                if (outcome == "posted") "已发送测试通知" else "请在系统设置开启 Vela 通知开关",
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else if (Build.VERSION.SDK_INT >= 33) {
                            requestRuntimePermissions(context, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFY_PERMISSION)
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
private const val REQUEST_NOTIFY_PERMISSION = 45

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
