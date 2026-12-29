package com.dallovers.phoneagent.ui.proactive

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.res.painterResource
import com.dallovers.phoneagent.R
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AttachmentPreview
import com.dallovers.phoneagent.ComposerPicker
import com.dallovers.phoneagent.PendingFileWrite
import com.dallovers.phoneagent.TextAttachment
import com.dallovers.phoneagent.WorkspacePaths
import com.dallovers.phoneagent.ProactiveChatDelegate
import com.dallovers.phoneagent.ProactiveChatReply
import com.dallovers.phoneagent.ProactivePhoneOutcome
import com.dallovers.phoneagent.ProactivePhoneRunner
import com.dallovers.phoneagent.ProactiveToolStep
import com.dallovers.phoneagent.GlobalAutonomyRuntime
import com.dallovers.phoneagent.autonomy.WatchdogCreationResult
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.autonomy.WatchdogTask
import com.dallovers.phoneagent.proactive.*
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.v05.ExpressPickupCard
import com.dallovers.phoneagent.ui.v05.MyWatchdogSheet
import com.dallovers.phoneagent.ui.v05.V05Tag
import com.dallovers.phoneagent.ui.v05.WatchdogCreateSheet
import com.dallovers.phoneagent.v05.VelaV05Controller
import com.dallovers.phoneagent.ui.components.ComposerAttachPill
import com.dallovers.phoneagent.ui.components.ComposerAttachmentStrip
import com.dallovers.phoneagent.ui.components.GlobalAutonomySheet
import com.dallovers.phoneagent.ui.components.VelaExpandablePill
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGlassCircleButton
import com.dallovers.phoneagent.ui.components.VelaGlassPopover
import com.dallovers.phoneagent.ui.components.VelaGlassPopoverItem
import com.dallovers.phoneagent.ui.components.VelaHoldConfirmButton
import com.dallovers.phoneagent.ui.components.VelaJellySwitch
import com.dallovers.phoneagent.ui.components.VelaLiquidGlassSurface
import com.dallovers.phoneagent.ui.components.VelaMorphSubmitButton
import com.dallovers.phoneagent.ui.components.VelaSubmitPhase
import com.dallovers.phoneagent.ui.components.QuickPermission
import com.dallovers.phoneagent.ui.components.ThinkingStatusRow
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.formatThinkingSeconds
import com.dallovers.phoneagent.ui.components.mergeAttachmentsIntoPrompt
import com.dallovers.phoneagent.ui.components.VelaPermissionRow
import com.dallovers.phoneagent.ui.components.VelaQuickUnlockBlock
import com.dallovers.phoneagent.ui.components.VelaStatusPill
import com.dallovers.phoneagent.ui.components.parsePermissionRequest
import com.dallovers.phoneagent.ui.components.rememberQuickPermissionUnlocker
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Chat-first Proactive Assistant (v3).
 *
 * Vela proactively sends conversational messages into this stream (and Android system
 * notifications). The owner can answer right here: Vela streams replies with the same file
 * tools as the main chat (writes go through an in-chat diff confirm card), runs calendar
 * read/write and secondary-display tasks in place, and reports results as chat bubbles.
 *
 * Visual hierarchy per bubble:
 *  L1 meta row (avatar badge + colored app dot label + tabular relative time)
 *  L2 bold headline (titleMedium, max 2 lines)
 *  L3 highlight capsules (⏰ deadline/upcoming + 📎 matched courseware file)
 *  L4 rich body (lineHeight 22sp, **bold** / bullets / `code` / file names)
 *
 * Flood control: category pill bar (全部/学习/社交/日程/已归档 with unread badges), centered
 * day capsules, and same-source same-topic updates folded into one bubble.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProactiveHubScreen(
    store: ProactiveStore,
    secondaryStatus: SecondaryDisplayStatus,
    onExecuteProposal: (ProactiveProposal) -> Unit,
    modifier: Modifier = Modifier,
    history: NotificationHistoryStore? = null,
    /** v0.5 ad-notification shield store (auto-clean switch, muted apps, 24h inbox). */
    adBlockShield: com.dallovers.phoneagent.proactive.AdBlockShieldStore? = null,
    adFeedback: com.dallovers.phoneagent.autonomy.AdFeedbackStore? = null,
    feedback: ProactiveFeedbackLedger? = null,
    onOpenChat: ((ProactiveProposal, String) -> Unit)? = null,
    summarizer: (suspend (List<NotificationRecord>) -> String?)? = null,
    chatDelegate: ProactiveChatDelegate? = null,
    onTestNotification: (() -> String)? = null,
    pendingFileWrite: PendingFileWrite? = null,
    onResolveFileWrite: (String, Boolean) -> Unit = { _, _ -> },
    phoneRunner: ProactivePhoneRunner? = null,
    /** Owner's editable quiet-hours window (e.g. "23:00 - 07:30"); items in it are archived, not pushed. */
    quietHours: String = "",
    /** Owner's default channel: true when the memory profile prefers the secondary display. */
    preferredSecondary: Boolean = false,
    /** Stops an in-progress in-place phone task (wired to `controller.stop`). */
    onStopPhoneTask: (() -> Unit)? = null,
    /** Proposal id from a tapped system notification: scroll to its bubble and highlight it. */
    focusProposalId: String? = null,
    onFocusConsumed: () -> Unit = {},
    /** v0.5 local UI state: watchdog, express pickups, mascot / ad shield entry points. */
    v05Controller: VelaV05Controller? = null,
    onOpenMascot: (() -> Unit)? = null,
    onOpenAdShield: (() -> Unit)? = null,
    onOpenNotifyApps: (() -> Unit)? = null,
    /** v0.6: shared runtime for importing attachments into the active workspace. */
    controller: AgentController? = null,
) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val emptyRecords = remember { MutableStateFlow(emptyList<NotificationRecord>()) }
    val records by (history?.records ?: emptyRecords).collectAsStateWithLifecycle()

    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val v05 = v05Controller ?: remember(context) { VelaV05Controller(context.applicationContext) }
    val watchdogTasks by v05.watchdogTasks.collectAsStateWithLifecycle()
    val expressPickups by v05.pickups.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val permissions = rememberProactivePermissionState()
    // In-chat permission panel: the same 6 gates as「规则与权限」, changed right from the chat.
    val chatPermissionUnlocker = rememberQuickPermissionUnlocker()
    val chatMissingPermissions = chatPermissionUnlocker.missing()
    val chatReadyPermissionCount = QuickPermission.entries.size - chatMissingPermissions.size
    var showChatPermissions by rememberSaveable { mutableStateOf(false) }
    var permissionWatch by remember { mutableStateOf(false) }
    val chatPermissionScroll = rememberScrollState()

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = System.currentTimeMillis()
        }
    }

    var showRules by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showAdShield by rememberSaveable { mutableStateOf(false) }
    var showCreateWatch by rememberSaveable { mutableStateOf(false) }
    var showMyWatch by rememberSaveable { mutableStateOf(false) }
    var createWatchSeed by rememberSaveable { mutableStateOf("") }
    var createReturnsToManage by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var confirmArchive by remember { mutableStateOf(false) }
    var floatingToast by remember { mutableStateOf<String?>(null) }
    var pendingDeleteMessage by remember { mutableStateOf<ProactiveChatMessage?>(null) }
    var toolAnchorHeight by remember { mutableIntStateOf(0) }
    val popGap = with(LocalDensity.current) { 6.dp.roundToPx() }
    var selectedCategoryWire by rememberSaveable { mutableStateOf(ProactiveCategory.ALL.wireName) }
    var draft by rememberSaveable { mutableStateOf("") }
    var toolMenu by remember { mutableStateOf(false) }
    // v0.6 unified composer: attachments (images/files), attachment preview strip, DeepSeek account.
    val proactiveWorkspaceId = controller?.state?.value?.activeWorkspaceId ?: WorkspacePaths.DEFAULT
    var proactiveAttachments by remember { mutableStateOf(emptyList<TextAttachment>()) }
    var focusedProposal by remember { mutableStateOf<ProactiveProposal?>(null) }
    var proactiveAddSheet by remember { mutableStateOf(false) }
    var proactiveImporting by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<TextAttachment?>(null) }
    /** `+` popover → global autonomy sheet (same runtime as the chat composer pill). */
    var showGlobalAutonomy by remember { mutableStateOf(false) }
    /**
     * v0.9 `+` popover 执行通道（三选一）:
     * "secondary" = 副屏不打扰 · "main" = 主屏执行 · "off" = 关闭操控 · null = 跟随主人的默认偏好.
     */
    var phoneChannelOverride by rememberSaveable { mutableStateOf<String?>(null) }
    /** v0.9: 执行通道在 `+` 弹层内的渐进式展开状态（VelaExpandablePill）。 */
    var channelExpanded by remember { mutableStateOf(false) }
    val globalAutonomyMode by GlobalAutonomyRuntime.mode.collectAsStateWithLifecycle()
    var expandedMerges by remember { mutableStateOf(setOf<String>()) }
    var chipsDismissed by remember { mutableStateOf(setOf<String>()) }
    var replying by remember { mutableStateOf(false) }
    var streamingText by remember { mutableStateOf("") }
    var replySteps by remember { mutableStateOf(emptyList<ProactiveToolStep>()) }
    var replyJob by remember { mutableStateOf<Job?>(null) }
    var replyTurn by remember { mutableIntStateOf(0) }
    var executing by remember { mutableStateOf(false) }
    var executionTitle by remember { mutableStateOf("") }
    var executionSteps by remember { mutableStateOf(emptyList<String>()) }
    var executionJob by remember { mutableStateOf<Job?>(null) }
    var executionStopping by remember { mutableStateOf(false) }
    var guideDismissed by rememberSaveable { mutableStateOf(false) }
    var agendaExpanded by rememberSaveable { mutableStateOf(false) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    var initialScrollDone by remember { mutableStateOf(false) }
    /** Bumped whenever the owner sends something: the stream must always follow their own turn. */
    var followTick by remember { mutableIntStateOf(0) }
    /** Key of the last streamed row, so a progress card turning into a reply still counts as news. */
    var lastTailKey by remember { mutableStateOf("") }
    var lastScrollRows by remember { mutableIntStateOf(0) }
    var lastCategory by remember { mutableStateOf(ProactiveCategory.ALL) }
    // v0.6 thinking timer: live while replying/executing, collapses to「已思考 X.Xs」afterwards.
    var thinkingStartedAt by remember { mutableStateOf(0L) }
    var lastThinkMs by remember { mutableStateOf<Long?>(null) }
    var lastThinkSteps by remember { mutableStateOf(emptyList<String>()) }
    val thinkingNow = replying || executing
    LaunchedEffect(thinkingNow) {
        if (thinkingNow) {
            thinkingStartedAt = SystemClock.uptimeMillis()
            lastThinkMs = null
            lastThinkSteps = emptyList()
        } else if (thinkingStartedAt > 0L) {
            lastThinkMs = (SystemClock.uptimeMillis() - thinkingStartedAt).coerceAtLeast(0L)
            lastThinkSteps = replySteps.map { it.label.take(48) }.ifEmpty { executionSteps.takeLast(6) }
            thinkingStartedAt = 0L
        }
    }

    val quietNow = remember(now, quietHours) {
        ProactiveCategoryClassifier.inQuietHours(now, quietHours)
    }
    // v0.9 执行通道三态：副屏不打扰 / 主屏执行 / 关闭操控；未显式选过时按主人的默认偏好显示。
    val channelChoice = when (phoneChannelOverride) {
        "off" -> "off"
        "main" -> "main"
        "secondary" -> "secondary"
        else -> if (preferredSecondary) "secondary" else "main"
    }
    val channelLabel = when (channelChoice) {
        "off" -> "关闭操控"
        "main" -> "主屏执行"
        else -> "副屏不打扰"
    }
    val phoneControlOff = phoneChannelOverride == "off"
    val preferSecondaryForTask = when (phoneChannelOverride) {
        "secondary" -> true
        "main", "off" -> false
        else -> preferredSecondary
    }
    val activeCategory = ProactiveCategory.fromWire(selectedCategoryWire) ?: ProactiveCategory.ALL
    val enabledRules = snapshot.rules.count { it.enabled }
    val proposalsById = remember(snapshot.proposals) { snapshot.proposals.associateBy { it.id } }
    val unread = remember(snapshot.chatMessages, snapshot.proposals, quietHours) {
        ProactiveStream.unreadCounts(snapshot.chatMessages, snapshot.proposals, quietHours)
    }
    val searchHit = remember(showSearch, searchQuery, snapshot.chatMessages, snapshot.proposals, records) {
        if (showSearch && searchQuery.isNotBlank()) {
            ProactiveStream.search(searchQuery, snapshot.chatMessages, snapshot.proposals, records)
        } else null
    }
    val streamMessages = remember(snapshot.chatMessages, snapshot.proposals, activeCategory, searchHit, quietHours) {
        if (searchHit != null) searchHit.messages
        else ProactiveStream.visibleMessages(snapshot.chatMessages, activeCategory, proposalsById, quietHours)
    }
    val streamItems = remember(streamMessages, now) { ProactiveStream.withDateCapsules(streamMessages, now) }
    val archivableCount = remember(snapshot.chatMessages, snapshot.proposals, quietHours) {
        val decided = snapshot.proposals
            .filter {
                it.status == ProposalStatus.COMPLETED ||
                    it.status == ProposalStatus.APPROVED ||
                    it.status == ProposalStatus.DISMISSED
            }
            .map { it.id }
            .toSet()
        snapshot.chatMessages.count { msg ->
            msg.role == "assistant" && msg.proposalId in decided &&
                ProactiveStream.effectiveCategory(msg, proposalsById, quietHours) != ProactiveCategory.ARCHIVED
        }
    }
    val archivedCount = remember(snapshot.chatMessages, snapshot.proposals, quietHours) {
        snapshot.chatMessages.count { msg ->
            ProactiveStream.effectiveCategory(msg, proposalsById, quietHours) == ProactiveCategory.ARCHIVED
        }
    }
    val agendaItems = remember(snapshot.proposals, now) {
        ProactiveAgenda.items(snapshot.proposals, now)
    }
    val activeWatchCount = remember(watchdogTasks, now) {
        watchdogTasks.count { it.status == WatchdogStatus.RUNNING && it.expiresAt > now }
    }
    // Pull any pickup codes that arrived in notification history into the local pickup ledger.
    LaunchedEffect(records) {
        if (records.isNotEmpty()) {
            v05.syncPickupsFromTexts(
                records.takeLast(80).map { record ->
                    listOf(record.title, record.text, record.appLabel).filter { it.isNotBlank() }.joinToString(" ")
                },
            )
        }
    }

    if (controller != null) {
        key(proactiveWorkspaceId) {
            ComposerPicker(
                controller = controller,
                workspace = proactiveWorkspaceId,
                open = proactiveAddSheet,
                dismiss = { proactiveAddSheet = false },
                attachments = proactiveAttachments,
                onChange = { proactiveAttachments = it },
                // v0.9: 「附件」入口已经独立在输入条左侧，选择器里的次级入口不再绕回旧菜单。
                onWorkspaceFiles = {
                    proactiveAddSheet = false
                    floatingToast = "点输入框左侧「附件」可直接选图片、文档和 PDF"
                },
                onMore = { proactiveAddSheet = false; toolMenu = true },
                onVoice = {},
                onBusy = { proactiveImporting = it },
                onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
                enabled = !proactiveImporting,
            )
        }
        previewAttachment?.let { file ->
            AttachmentPreview(file, controller.media, onDismiss = { previewAttachment = null })
        }
    }
    if (showGlobalAutonomy) GlobalAutonomySheet { showGlobalAutonomy = false }

    val appendVela: (String, String) -> Unit = { text, source ->
        store.appendChatMessage(ProactiveChatMessage(role = "assistant", text = text, sourceLabel = source))
    }

    /** Chat sentence about permissions: report status, or start unlocking right here in chat. */
    val handlePermissionChat: (Set<QuickPermission>) -> Unit = { targets ->
        showChatPermissions = true
        val missingNow = chatPermissionUnlocker.missing()
        when {
            missingNow.isEmpty() -> appendVela(
                "6 项权限都已经开好了，Vela 可以完整工作 ✓ 以后要改权限，直接在聊天里跟我说就行，不用去系统设置。",
                "权限",
            )
            targets.isEmpty() -> appendVela(
                "权限检查：已开 ${QuickPermission.entries.size - missingNow.size}/${QuickPermission.entries.size}，还有 ${missingNow.size} 项没开：${missingNow.joinToString("、") { it.label }}。\n\n我已经在输入框上方展开了聊天内权限面板，点「一键解锁全部权限」或回我「开权限」，我直接在这里帮你开。",
                "权限",
            )
            else -> {
                val wanted = targets.filter { it in missingNow }
                if (wanted.isEmpty()) {
                    appendVela("你点名的权限都已经开好了 ✓", "权限")
                } else {
                    appendVela(
                        "好的，我在聊天里直接帮你开启：${wanted.joinToString("、") { it.label }}。能直接开好的会立刻开好，其余的按提示点一下就行～",
                        "权限",
                    )
                    permissionWatch = true
                    chatPermissionUnlocker.start(wanted.toSet())
                }
            }
        }
    }

    // One calm summary bubble after a permission pass started from chat finishes or pauses.
    LaunchedEffect(chatPermissionUnlocker.running) {
        if (chatPermissionUnlocker.running) {
            permissionWatch = true
        } else if (permissionWatch) {
            permissionWatch = false
            val left = chatPermissionUnlocker.missing()
            appendVela(
                if (left.isEmpty()) {
                    "权限全部开好了 ✓ 以后要改权限，直接在聊天里跟我说，或点输入框上方的权限按钮就行。"
                } else {
                    "还有 ${left.size} 项没开启：${left.joinToString("、") { it.label }}。点输入框上方的权限按钮可以继续开，不用去设置里翻。"
                },
                "权限",
            )
        }
    }

    val dismissProposal: (ProactiveProposal) -> Unit = { proposal ->
        feedback?.recordDismissal(proposal.sourceApp, proposal.conversationKey)
        if (store.hasProposal(proposal.id)) {
            store.markProposalStatus(proposal.id, ProposalStatus.DISMISSED, "主人点了不用管")
        }
    }

    /** Long-press「以后少提醒这类」: mute the thread (or whole app when no thread key), archive its pending cards. */
    val muteSource: (ProactiveChatMessage, ProactiveProposal?) -> Unit = { message, linked ->
        val sourceApp = message.sourceApp.ifBlank { linked?.sourceApp.orEmpty() }.trim()
        val convKey = message.conversationKey.ifBlank { linked?.conversationKey.orEmpty() }.trim()
        if (sourceApp.isNotEmpty() || convKey.isNotEmpty()) {
            val label = buildString {
                val src = linked?.sourceLabel?.ifBlank { message.sourceLabel } ?: message.sourceLabel
                if (src.isNotBlank()) append(src)
                val title = linked?.title?.trim().orEmpty()
                if (title.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(title.take(20))
                }
                if (isEmpty()) append(convKey.ifBlank { sourceApp })
            }.take(60)
            if (convKey.isNotBlank()) {
                feedback?.muteThread(sourceApp, convKey, label)
            } else {
                feedback?.muteApp(sourceApp, label)
            }
            snapshot.proposals
                .filter { p ->
                    p.status == ProposalStatus.PENDING &&
                        if (convKey.isNotBlank()) p.conversationKey == convKey
                        else p.sourceApp == sourceApp
                }
                .forEach { p ->
                    if (store.hasProposal(p.id)) {
                        store.markProposalStatus(p.id, ProposalStatus.DISMISSED, "以后少提醒这类")
                    }
                }
            appendVela(
                "好的，以后这类提醒我会少打扰；想恢复的话，点右上角「＋ → 规则与权限 → 提醒偏好」里点「恢复」就行。",
                "提醒偏好",
            )
        }
    }

    val deleteMessage: (ProactiveChatMessage) -> Unit = { message ->
        if (store.deleteChatMessage(message.id)) {
            expandedMerges = expandedMerges - message.id
            floatingToast = "已删除这条消息"
        }
    }

    /** Ticks / unticks an agenda row: completed rows stay visible ticked until the day ends. */
    val markAgendaDone: (AgendaItem, Boolean) -> Unit = { item, done ->
        if (store.hasProposal(item.proposalId)) {
            if (done) {
                store.markProposalStatus(item.proposalId, ProposalStatus.COMPLETED, "在今日要事里勾选完成")
            } else {
                store.markProposalStatus(item.proposalId, ProposalStatus.PENDING, "在今日要事里恢复为待办")
            }
        }
    }

    val writeProposalToCalendar: (ProactiveProposal) -> Unit = { proposal ->
        when (val result = ProactiveActions.writeProposalToCalendar(context, proposal)) {
            ProposalCalendarResult.NoDeadline ->
                appendVela("这条消息里没有识别到明确的截止时间，直接告诉我几点要做什么，我也可以帮你记进日历～", "系统日历")
            is ProposalCalendarResult.Ready -> when (val write = result.write) {
                is CalendarWriteOutcome.Inserted -> {
                    feedback?.recordAcceptance(proposal.sourceApp, proposal.conversationKey)
                    if (store.hasProposal(proposal.id)) {
                        store.markProposalStatus(proposal.id, ProposalStatus.COMPLETED, "已写入系统日历")
                    }
                    appendVela(
                        "好嘞，已经帮你把 **${result.draft.title.take(30)}** 记进系统日历啦 ✓ 到时间前会提前提醒你。",
                        "系统日历",
                    )
                }
                is CalendarWriteOutcome.NeedPermission -> {
                    launchCalendarEditor(context, write.fallbackIntent, "打开系统日历确认时间")
                    appendVela(
                        "我还没有写日历的权限，已经帮你打开日历编辑器确认 **${result.draft.title.take(30)}** 了。想以后一键写入，可以在右上角「＋ → 规则与权限」里授权日历读写。",
                        "系统日历",
                    )
                }
                is CalendarWriteOutcome.NoCalendar -> {
                    launchCalendarEditor(context, write.fallbackIntent, "没有可写入的日历账户，已打开日历编辑器")
                    appendVela("没找到可写入的日历账户，已经打开日历编辑器，你手动确认一下 **${result.draft.title.take(30)}** 的时间吧。", "系统日历")
                }
                is CalendarWriteOutcome.Failed -> {
                    launchCalendarEditor(context, write.fallbackIntent, write.message)
                    appendVela("没能直接写进系统日历（${write.message.take(60)}），已打开日历编辑器，你确认一下就行。", "系统日历")
                }
            }
        }
    }

    /** 「今日要事」一键全部写进日历：writes every unchecked item in one go and reports once. */
    val writeAgendaToCalendar: () -> Unit = {
        val targets = agendaItems.filter { !it.done }
        if (targets.isNotEmpty()) {
            var inserted = 0
            val failures = ArrayList<CalendarWriteOutcome>()
            var fallbackIntent: Intent? = null
            targets.forEach { item ->
                val proposal = proposalsById[item.proposalId] ?: return@forEach
                val draft = ProactiveActions.calendarDraftFor(proposal) ?: return@forEach
                when (val outcome = CalendarTool.write(context, draft)) {
                    is CalendarWriteOutcome.Inserted -> {
                        inserted++
                        feedback?.recordAcceptance(proposal.sourceApp, proposal.conversationKey)
                        if (store.hasProposal(proposal.id)) {
                            store.markProposalStatus(proposal.id, ProposalStatus.COMPLETED, "从今日要事写入系统日历")
                        }
                    }
                    else -> {
                        failures += outcome
                        if (fallbackIntent == null) {
                            fallbackIntent = when (outcome) {
                                is CalendarWriteOutcome.NeedPermission -> outcome.fallbackIntent
                                is CalendarWriteOutcome.NoCalendar -> outcome.fallbackIntent
                                is CalendarWriteOutcome.Failed -> outcome.fallbackIntent
                                else -> null
                            }
                        }
                    }
                }
            }
            if (inserted == 0 && failures.isNotEmpty()) {
                fallbackIntent?.let { launchCalendarEditor(context, it, "打开系统日历确认时间") }
            }
            val text = buildString {
                if (inserted > 0) append("好嘞，已经帮你把 $inserted 件事写进系统日历啦 ✓ 到点前会提醒你。")
                if (failures.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    val needPermission = failures.any { it is CalendarWriteOutcome.NeedPermission }
                    if (needPermission) {
                        append("还有 ${failures.size} 件没拿到日历权限，已帮你打开日历编辑器；想以后一键写入，可以在「＋ → 规则与权限」里授权日历读写。")
                    } else {
                        val reason = (failures.firstOrNull() as? CalendarWriteOutcome.Failed)?.message?.take(40) ?: "没有可写入的日历账户"
                        append("还有 ${failures.size} 件没能直接写入（$reason），已经打开日历编辑器让你确认一下。")
                    }
                }
            }
            if (text.isNotBlank()) appendVela(text, "系统日历")
        }
    }

    val runPhoneTask: (ProactiveProposal?, String) -> Unit = { proposal, rawGoal ->
        val cleanGoal = rawGoal.trim().ifBlank { proposal?.recommendedPrompt.orEmpty().trim() }
        if (phoneControlOff && !executing && cleanGoal.isNotEmpty()) {
            // v0.9 执行通道「关闭操控」：只提醒，不自动操作手机。
            appendVela(
                "执行通道现在是「关闭操控」，这条只提醒、不操作手机。想让我动手的话，点输入框旁「更多」→ 执行通道，改成「副屏不打扰」或「主屏执行」就好。",
                "执行通道",
            )
        } else if (!executing && cleanGoal.isNotEmpty()) {
            proposal?.let { linked ->
                feedback?.recordAcceptance(linked.sourceApp, linked.conversationKey)
                if (store.hasProposal(linked.id)) {
                    store.markProposalStatus(linked.id, ProposalStatus.APPROVED, "主人交给 Vela 去操作手机")
                }
            }
            val runner = phoneRunner
            if (runner == null) {
                // No in-place runner wired (preview / older host): hand off to the classic chat flow.
                proposal?.let(onExecuteProposal)
            } else {
                val context = formatPhoneContext(snapshot.chatMessages)
                executing = true
                executionStopping = false
                executionTitle = cleanGoal.take(48)
                executionSteps = emptyList()
                followTick++
                executionJob = scope.launch {
                    var thrown: Throwable? = null
                    val outcome: ProactivePhoneOutcome? = try {
                        runner.run(
                            cleanGoal,
                            context,
                            { question ->
                                appendVela(
                                    "这一步需要你确认：\n\n${question.trim().take(500)}\n\n屏幕上方会弹出确认浮层，点「确认执行这一步 / 允许本次执行」我就接着做，点取消我就停下。",
                                    "手机操作",
                                )
                            },
                            { step, summary ->
                                scope.launch {
                                    val line = "步骤 $step · ${summary.trim().take(60)}"
                                    executionSteps = (executionSteps + line).takeLast(4)
                                }
                            },
                            // v0.9 执行通道（副屏不打扰 / 主屏执行）在这里生效；关闭操控时 runPhoneTask 已提前拦下。
                            preferSecondaryForTask,
                        )
                    } catch (cancelled: CancellationException) {
                        if (!executionStopping) throw cancelled
                        null
                    } catch (error: Throwable) {
                        thrown = error
                        null
                    }
                    val stopped = executionStopping
                    executing = false
                    executionStopping = false
                    executionTitle = ""
                    executionSteps = emptyList()
                    executionJob = null
                    val message = when {
                        stopped -> "⏹ 已经停止操作，后面的步骤没有再执行。要继续的话再告诉我一次就行。"
                        outcome == null -> "没办成：${thrown?.message?.take(120) ?: "操作被打断"}。"
                        outcome is ProactivePhoneOutcome.Done -> {
                            val detail = outcome.summary.trim().take(200)
                            "✅ 已经帮你操作好了" + if (detail.isNotBlank()) "：$detail" else "。"
                        }
                        else -> "没办成：${(outcome as ProactivePhoneOutcome.Failed).message.take(160)}"
                    }
                    appendVela(message, "手机操作")
                }
            }
        }
    }

    val stopPhoneTask: () -> Unit = {
        if (executing && !executionStopping) {
            executionStopping = true
            val stopper = onStopPhoneTask
            if (stopper != null) {
                runCatching { stopper() }
            } else {
                executionJob?.cancel()
            }
        }
    }

    // Runs one model chat turn (optionally retrying a degraded bubble) and records the reply.
    val startChatReply: (String, String?, ProactiveProposal?, List<String>) -> Unit = { rawText, retryOf, targetProposal, imageDataUrls ->
        val clean = rawText.trim()
        if (clean.isNotEmpty() && !replying && !executing) {
            val rawHistory = snapshot.chatMessages
            val historySnapshot = if (retryOf != null) {
                val degradedIndex = rawHistory.indexOfFirst { it.id == retryOf }
                val userBeforeId = if (degradedIndex > 0 &&
                    rawHistory[degradedIndex - 1].let { it.role == "user" && it.text == clean }
                ) {
                    rawHistory[degradedIndex - 1].id
                } else null
                rawHistory.filterNot { it.id == retryOf || it.id == userBeforeId }
            } else if (rawHistory.lastOrNull()?.let { it.role == "user" && it.text == clean } == true) {
                rawHistory.dropLast(1)
            } else {
                rawHistory
            }
            replying = true
            streamingText = ""
            replySteps = emptyList()
            followTick++
            val turn = ++replyTurn
            val delegate = chatDelegate
            replyJob = scope.launch {
                var accumulated = ""
                val result = runCatching {
                    delegate?.reply(
                        history = historySnapshot,
                        userMessage = clean,
                        onDelta = { text ->
                            accumulated = text
                            scope.launch { if (replyTurn == turn) streamingText = text }
                        },
                        onStep = { step ->
                            scope.launch { if (replyTurn == turn) replySteps = (replySteps + step).takeLast(6) }
                        },
                        focusedProposal = targetProposal,
                        imageDataUrls = imageDataUrls,
                    ) ?: ProactiveChatReply(ProactiveNarration.localChatReply(clean, records, snapshot.proposals))
                }
                val failure = result.exceptionOrNull()
                val cancelled = failure is CancellationException
                val reply = result.getOrNull()
                val baseAnswer = reply?.text?.trim().orEmpty().ifBlank { accumulated.trim() }
                val failed = !cancelled && (failure != null || reply?.degraded == true)
                val failureReason = reply?.fallbackReason?.takeIf { it.isNotBlank() }
                    ?: failure?.message?.takeIf { it.isNotBlank() }
                    ?: if (failed) "未知原因" else ""
                if (!cancelled || baseAnswer.isNotBlank()) {
                    val fallbackText = ProactiveNarration.localChatReply(clean, records, snapshot.proposals)
                    val finalAnswer = baseAnswer.ifBlank { fallbackText }
                    val text = when {
                        cancelled -> "$finalAnswer\n\n（已停止生成）"
                        failed -> "$finalAnswer\n\n（没连上模型：${failureReason.take(80)}，先用本地回复）"
                        baseAnswer.isNotBlank() -> baseAnswer
                        else -> fallbackText
                    }
                    // Degraded bubbles persist reason + original prompt so「重试」survives
                    // leaving the page / process restarts and works on the stored message.
                    store.appendChatMessage(
                        ProactiveChatMessage(
                            role = "assistant",
                            text = text,
                            proposalId = targetProposal?.id.orEmpty(),
                            sourceLabel = targetProposal?.sourceLabel.orEmpty(),
                            category = targetProposal?.category ?: ProactiveCategory.ALL,
                            fallbackReason = if (failed) failureReason.take(120) else "",
                            retryPrompt = if (failed) clean.take(800) else "",
                        ),
                    )
                    if (retryOf != null) store.clearRetryPrompt(retryOf)
                }
                if (replyTurn == turn) {
                    replying = false
                    streamingText = ""
                    replySteps = emptyList()
                    replyJob = null
                }
            }
        }
    }

    val sendUserReplyWithTarget: (String, ProactiveProposal?) -> Unit = { rawText, explicitTarget ->
        val clean = rawText.trim()
        if (clean.isNotEmpty() && !replying && !executing) {
            val activeTarget = explicitTarget ?: focusedProposal
            val pickedFiles = proactiveAttachments
            val imageUrls = pickedFiles.flatMap { it.pages }.mapNotNull { digest ->
                runCatching { controller?.media?.dataUrl(digest) }.getOrNull()
            }
            val fullPrompt = mergeAttachmentsIntoPrompt(clean, pickedFiles)
            val bubbleText = if (pickedFiles.isEmpty()) clean
                else "$clean\n附件：${pickedFiles.joinToString("、") { it.name.substringAfterLast('/') }}"
            store.appendChatMessage(
                ProactiveChatMessage(
                    role = "user",
                    text = bubbleText,
                    proposalId = activeTarget?.id.orEmpty(),
                    category = activeTarget?.category ?: ProactiveCategory.ALL,
                ),
            )
            draft = ""
            if (pickedFiles.isNotEmpty()) proactiveAttachments = emptyList()
            focus.clearFocus()
            followTick++
            val permissionTargets = parsePermissionRequest(clean)
            when {
                // Permission talk ("开权限" / "打开短信权限" / "检查权限"): handled right here in
                // the chat panel — no Settings walk needed.
                permissionTargets != null -> handlePermissionChat(permissionTargets)
                ProactiveChatIntents.wantsCalendarReminder(clean) -> {
                    val candidate = activeTarget?.takeIf { ProactiveActions.calendarDraftFor(it) != null }
                        ?: snapshot.proposals.firstOrNull {
                            it.status == ProposalStatus.PENDING && ProactiveActions.calendarDraftFor(it) != null
                        } ?: snapshot.proposals.firstOrNull { ProactiveActions.calendarDraftFor(it) != null }
                    if (candidate != null) {
                        writeProposalToCalendar(candidate)
                    } else {
                        appendVela(
                            "想记哪件事、什么时间？比如「12月30日 21:00 交高数作业」，或者直接点提醒气泡里的「加进日历」。",
                            "系统日历",
                        )
                    }
                }
                // "你帮我发" / "帮我发微信给张敬哲…" / "帮我打开学习通签到": run the phone agent
                // in place, exactly like a phone task in the main chat, instead of refusing.
                ProactiveChatIntents.wantsPhoneOperation(clean) -> runPhoneTask(activeTarget, fullPrompt)
                ProactiveChatIntents.wantsUpcomingCalendar(clean) -> {
                    val answer = if (!CalendarTool.hasPermission(context)) {
                        "我还没有读取日历的权限～ 点右上角「＋ → 规则与权限」里的「日历读写」授权后，我就能帮你看临近日程啦。"
                    } else {
                        val events = CalendarTool.upcoming(context, System.currentTimeMillis(), UPCOMING_WINDOW_MS)
                        formatUpcomingCalendar(events, System.currentTimeMillis())
                    }
                    appendVela(answer, "系统日历")
                }
                else -> startChatReply(fullPrompt, null, activeTarget, imageUrls)
            }
        }
    }
    val sendUserReply: (String) -> Unit = { rawText -> sendUserReplyWithTarget(rawText, null) }

    val stopReply: () -> Unit = {
        replyJob?.cancel()
    }

    val handleQuickChip: (ProactiveChatMessage, ProactiveProposal, QuickChip) -> Unit = { message, linked, chip ->
        chipsDismissed = chipsDismissed + message.id
        focusedProposal = linked
        when (chip.kind) {
            QuickChipKind.CALENDAR -> writeProposalToCalendar(linked)
            QuickChipKind.PHONE -> runPhoneTask(linked, chip.prompt)
            QuickChipKind.CHAT -> {
                feedback?.recordAcceptance(linked.sourceApp, linked.conversationKey)
                if (store.hasProposal(linked.id)) {
                    store.markProposalStatus(linked.id, ProposalStatus.APPROVED, "主人选择继续聊")
                }
                sendUserReplyWithTarget(chip.prompt.ifBlank { "帮我理一下「${linked.title}」的要点和下一步安排" }, linked)
            }
        }
    }

    // ---- LazyColumn bookkeeping for auto-scroll ----
    val showPermissionGuide = !guideDismissed && (!permissions.listenerReady || !permissions.postNotifyReady)
    // Guide + pickup card scroll with the stream so large fonts / expanded card never squeeze
    // the chat viewport or push the composer away. The watchdog banner stays pinned on top.
    val showGuideRow = showPermissionGuide && searchHit == null
    val showPickupRow = searchHit == null && activeCategory != ProactiveCategory.ARCHIVED && expressPickups.isNotEmpty()
    val topRows = (if (showGuideRow) 1 else 0) + (if (showPickupRow) 1 else 0)
    val historyRows = if (searchHit != null) {
        searchHit.records.size + if (searchHit.records.isNotEmpty()) 1 else 0
    } else 0
    val searchEmptyRow = if (searchHit != null && searchHit.messages.isEmpty() && searchHit.records.isEmpty()) 1 else 0
    val greetingRow = if (streamItems.isEmpty() && searchHit == null) 1 else 0
    val showThinkDone = lastThinkMs != null && !replying && !executing && searchHit == null
    val totalRows = topRows + streamItems.size + historyRows + searchEmptyRow + greetingRow +
        (if (executing) 1 else 0) + (if (replying) 1 else 0) + (if (showThinkDone) 1 else 0)
    // Only auto-follow when the owner is already near the newest row; scrolling up through
    // history is never yanked away by a new message or tool progress update.
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            total == 0 || (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= total - 2
        }
    }
    // Opening the page / switching category lands on the true end of the stream — not on the
    // top edge of the newest row, so a bubble taller than the viewport still shows its tail.
    // Afterwards only auto-follow when the owner is already near the newest row, so scrolling
    // up through history is never yanked away by a new message or tool progress update.
    val tailKey = streamItems.lastOrNull()?.key ?: ""
    LaunchedEffect(totalRows, tailKey, focusProposalId, activeCategory) {
        if (totalRows <= 0) return@LaunchedEffect
        if (focusProposalId != null) return@LaunchedEffect
        val categoryChanged = activeCategory != lastCategory
        lastCategory = activeCategory
        when {
            !initialScrollDone || categoryChanged -> {
                // Wait until this row set has been measured once, then pin the stream end.
                // With no messages yet, stay at the top so the guide / pickup card and greeting
                // are visible instead of jumping past them.
                runCatching {
                    snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it == totalRows }
                    if (streamItems.isEmpty() && searchHit == null && showPickupRow) listState.scrollToItem(0)
                    else listState.jumpToStreamEnd()
                }
                initialScrollDone = true
                lastScrollRows = totalRows
                lastTailKey = tailKey
            }
            totalRows != lastScrollRows || tailKey != lastTailKey -> {
                lastScrollRows = totalRows
                lastTailKey = tailKey
                // A progress/typing card swapped for the final reply keeps the row count but
                // changes the tail key; following it when near the bottom keeps the tail in view.
                if (nearBottom) runCatching { listState.animateToStreamEnd() }
            }
        }
    }
    // The owner's own turn always lands at the end, even when several rows (user bubble,
    // progress card / reply card) appear at once and the list was pinned right at the bottom.
    LaunchedEffect(followTick) {
        if (followTick == 0) return@LaunchedEffect
        if (focusProposalId != null) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        runCatching { listState.jumpToStreamEnd() }
        initialScrollDone = true
        lastScrollRows = listState.layoutInfo.totalItemsCount
        lastTailKey = streamItems.lastOrNull()?.key ?: ""
    }
    // Tapped system notification: jump to the matching bubble (switching tab when it is
    // hidden in 已归档 / another category) and highlight it briefly.
    LaunchedEffect(focusProposalId, snapshot.chatMessages, activeCategory, showSearch, streamItems.size, topRows) {
        val targetId = focusProposalId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val target = snapshot.chatMessages.lastOrNull { msg ->
            msg.proposalId == targetId || msg.mergedUpdates.any { it.proposalId == targetId }
        }
        if (target == null) {
            onFocusConsumed()
            return@LaunchedEffect
        }
        val category = ProactiveStream.effectiveCategory(target, proposalsById, quietHours)
        val visible = when (activeCategory) {
            ProactiveCategory.ALL -> category != ProactiveCategory.ARCHIVED
            ProactiveCategory.ARCHIVED -> category == ProactiveCategory.ARCHIVED
            else -> category == activeCategory
        }
        if (!visible) {
            selectedCategoryWire = category.wireName
            showSearch = false
            searchQuery = ""
            return@LaunchedEffect
        }
        if (showSearch) {
            showSearch = false
            searchQuery = ""
            return@LaunchedEffect
        }
        val index = streamItems.indexOfFirst { it is ProactiveStreamItem.Bubble && it.message.id == target.id }
        if (index < 0) {
            onFocusConsumed()
            return@LaunchedEffect
        }
        highlightedMessageId = target.id
        initialScrollDone = true
        lastScrollRows = totalRows
        lastCategory = activeCategory
        lastTailKey = streamItems.lastOrNull()?.key ?: ""
        runCatching { listState.animateScrollToItem(topRows + index) }
        onFocusConsumed()
    }
    LaunchedEffect(highlightedMessageId) {
        val id = highlightedMessageId ?: return@LaunchedEffect
        delay(2800L)
        if (highlightedMessageId == id) highlightedMessageId = null
    }
    // 「↑ N 条未读」：oldest still-pending unread reminder in the current category. It is only
    // surfaced while that first unread sits above the viewport (e.g. the list opened at the
    // bottom), and disappears as soon as the bubble scrolls into view or everything is read.
    val unreadIds = remember(snapshot.chatMessages, snapshot.proposals, activeCategory, quietHours) {
        ProactiveStream.unreadMessages(snapshot.chatMessages, snapshot.proposals, activeCategory, quietHours)
            .map { it.id }
            .toSet()
    }
    // Reaching the top of the unread block reads the whole tab's unread set in one shot, so the
    // badges drop straight to zero instead of ticking down bubble by bubble while scrolling up.
    // While pinned at the bottom only the bubbles actually on screen count (a fresh arrival).
    val readBatchIds by remember(streamItems, unreadIds, topRows) {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            val firstStream = (visible.firstOrNull()?.index ?: topRows) - topRows
            val lastStream = (visible.lastOrNull()?.index ?: -1) - topRows
            ProactiveStream.unreadReadBatch(
                streamItems = streamItems,
                unreadIds = unreadIds,
                firstVisibleIndex = firstStream.coerceAtLeast(0),
                lastVisibleIndex = lastStream,
                nearBottom = nearBottom,
            )
        }
    }
    LaunchedEffect(readBatchIds, activeCategory, showSearch) {
        if (readBatchIds.isEmpty() || showSearch) return@LaunchedEffect
        delay(900L)
        store.markMessagesRead(readBatchIds)
    }
    val unreadAnchor by remember(streamItems, unreadIds, searchHit, topRows) {
        derivedStateOf {
            if (searchHit != null) null
            else ProactiveStream.unreadJumpAnchor(
                streamItems,
                (listState.firstVisibleItemIndex - topRows).coerceAtLeast(0),
                unreadIds,
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        FloatingToastHost(message = floatingToast, onDismiss = { floatingToast = null })
        // UI 2.0 Ultra-Compact 2-Layer Header: Row 1 = Big Bold "主动" + Status Pill + Search/Rules icons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = VelaSpacing.lg, end = 12.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "主动",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            )
            VelaStatusPill(
                text = when {
                    quietNow -> "免打扰 · 仅归档"
                    enabledRules > 0 -> "留意中"
                    else -> "未开启"
                },
                dotColor = colors.textSecondary,
                containerColor = colors.surfaceElevated,
                contentColor = colors.textSecondary,
                onClick = { showRules = true },
            )
            Spacer(Modifier.weight(1f))
            val unreadTotal = unread[ProactiveCategory.ALL] ?: 0
            if (unreadTotal > 0) {
                Surface(
                    onClick = { store.markAllRead() },
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.semantics {
                        contentDescription = "全部标为已读（$unreadTotal 条未读）"
                    },
                ) {
                    Text(
                        text = "全已读",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
            HeaderGlyphButton(
                glyph = "search",
                description = if (showSearch) "关闭搜索" else "搜索主动消息和通知历史",
                active = showSearch,
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) {
                        searchQuery = ""
                        focus.clearFocus()
                    }
                },
            )
            HeaderGlyphButton(
                glyph = "sliders",
                description = "规则与监听管理",
                active = false,
                onClick = { showRules = true },
            )
        }

        // Row 2 = Full-width single-row solid category pills (never clips "日程")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = VelaSpacing.lg, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProactiveCategory.tabs.forEach { tab ->
                CategoryPill(
                    label = tab.label,
                    selected = tab == activeCategory,
                    badge = unread[tab] ?: 0,
                    onClick = {
                        selectedCategoryWire = tab.wireName
                        if (showSearch) {
                            showSearch = false
                            searchQuery = ""
                        }
                    },
                )
            }
        }

        if (showSearch) {
            SearchRow(
                query = searchQuery,
                onQueryChange = { searchQuery = it.take(40) },
                onCancel = {
                    showSearch = false
                    searchQuery = ""
                },
            )
        }

        // Top cards + chat stream share the space above the composer; the composer is
        // measured first so an expanded pickup/agenda card can never push it off-screen.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            Column(Modifier.fillMaxSize()) {
        // Pinned today/tomorrow deadlines: tick one off or write them all into the calendar.
        if (agendaItems.isNotEmpty() &&
            activeCategory != ProactiveCategory.ARCHIVED &&
            searchHit == null
        ) {
            TodayAgendaCard(
                items = agendaItems,
                now = now,
                expanded = agendaExpanded,
                onToggleExpanded = { agendaExpanded = !agendaExpanded },
                onToggleDone = { item, done -> markAgendaDone(item, done) },
                onWriteAll = writeAgendaToCalendar,
            )
        }

        // Chat stream (oldest -> newest), with a "back to bottom" pill when reading older history
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            if (showGuideRow) {
                item(key = "top-guide") {
                    PermissionGuideCard(
                        listenerReady = permissions.listenerReady,
                        postNotifyReady = permissions.postNotifyReady,
                        onOpenListenerSettings = {
                            runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                                .onFailure {
                                    Toast.makeText(context, "无法自动打开，请在系统设置中搜索“通知使用权”", Toast.LENGTH_SHORT).show()
                                }
                        },
                        onRequestNotify = {
                            if (Build.VERSION.SDK_INT >= 33) {
                                requestRuntimePermissions(
                                    context,
                                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                    REQUEST_NOTIFY_PERMISSION,
                                )
                            }
                        },
                        onOpenRules = { showRules = true },
                        onDismiss = { guideDismissed = true },
                    )
                }
            }
            if (showPickupRow) {
                item(key = "top-pickup") {
                    ExpressPickupCard(
                        pickups = expressPickups,
                        onMarkPickedUp = { pickup ->
                            val ok = v05.markPickupPickedUp(pickup)
                            if (ok) Toast.makeText(context, "已取件，从待取清单里划掉了", Toast.LENGTH_SHORT).show()
                            ok
                        },
                    )
                }
            }
            if (streamItems.isEmpty() && searchHit == null) {
                item(key = "greeting") {
                    VelaChatGreeting(
                        onSummarizeToday = { sendUserReply("帮我总结一下今天收到的通知，有要紧事吗？") },
                        onSimulateMessage = {
                            store.addPracticeProposal()
                            onTestNotification?.invoke()
                        },
                        onOpenRules = { showRules = true },
                    )
                }
            }
            items(streamItems, key = { it.key }) { item ->
                when (item) {
                    is ProactiveStreamItem.DateCapsule -> DateCapsuleRow(item.label)
                    is ProactiveStreamItem.Bubble -> {
                        val message = item.message
                        if (message.role == "user") {
                            UserProactiveBubble(
                                message = message,
                                now = now,
                                onDelete = { pendingDeleteMessage = message },
                                onToast = { floatingToast = it },
                            )
                        } else {
                            val linked = proposalsById[message.proposalId]
                            val showChips = linked != null &&
                                linked.status == ProposalStatus.PENDING &&
                                linked.level != AutonomyLevel.L1_SILENT &&
                                message.id !in chipsDismissed
                            val chips = if (showChips && linked != null) {
                                val hasDeadline = remember(linked.id, linked.title, linked.summary) {
                                    ProactiveActions.calendarDraftFor(linked) != null
                                }
                                quickChipsFor(linked, hasDeadline)
                            } else emptyList()
                            val retryPrompt = message.retryPrompt.takeIf { it.isNotBlank() }
                            val previousUserPrompt = remember(message.id, snapshot.chatMessages) {
                                val index = snapshot.chatMessages.indexOfFirst { it.id == message.id }
                                if (index > 0) {
                                    snapshot.chatMessages.subList(0, index)
                                        .lastOrNull { it.role == "user" }
                                        ?.text?.trim()?.takeIf { it.isNotEmpty() }
                                } else null
                            }
                            val regeneratePrompt = retryPrompt ?: previousUserPrompt
                            val hasSource = message.sourceApp.ifBlank { linked?.sourceApp.orEmpty() }.isNotBlank() ||
                                message.conversationKey.ifBlank { linked?.conversationKey.orEmpty() }.isNotBlank()
                            VelaProactiveBubble(
                                message = message,
                                linked = linked,
                                now = now,
                                expandedMerge = message.id in expandedMerges,
                                highlighted = message.id == highlightedMessageId,
                                chips = chips,
                                onToggleMerge = {
                                    expandedMerges = if (message.id in expandedMerges) {
                                        expandedMerges - message.id
                                    } else {
                                        expandedMerges + message.id
                                    }
                                },
                                onChip = { chip -> linked?.let { handleQuickChip(message, it, chip) } },
                                onDismiss = { linked?.let(dismissProposal) },
                                onOpenChat = linked?.let { proposal ->
                                    if (onOpenChat != null) {
                                        { onOpenChat(proposal, proposal.recommendedPrompt.ifBlank { proposal.title }) }
                                    } else null
                                },
                                onRetry = retryPrompt?.let { prompt ->
                                    { startChatReply(prompt, message.id, linked, emptyList()) }
                                },
                                onRegenerate = regeneratePrompt?.let { prompt ->
                                    { startChatReply(prompt, message.id, linked, emptyList()) }
                                },
                                onDelete = { pendingDeleteMessage = message },
                                onToast = { floatingToast = it },
                                onMute = if (hasSource) {
                                    { muteSource(message, linked) }
                                } else null,
                                onToggleRead = { store.setMessageRead(message.id, !message.read) },
                                isRead = message.read,
                                onTap = {
                                    if (linked != null) focusedProposal = linked
                                    if (!message.read && message.proposalId.isNotBlank()) {
                                        store.setMessageRead(message.id, true)
                                    }
                                },
                                onWatchFollowUp = if (
                                    linked != null ||
                                    (message.sourceLabel.isNotBlank() && message.sourceLabel !in INTERNAL_SOURCE_LABELS)
                                ) {
                                    {
                                        val watchTitle = linked?.title?.trim().orEmpty()
                                            .ifBlank { message.text.lineSequence().firstOrNull()?.trim().orEmpty().take(32) }
                                        val watchSource = message.sourceLabel.ifBlank { linked?.sourceLabel.orEmpty() }
                                        val result = v05.createWatchFromFollowUp(watchTitle, watchSource, message.text)
                                        when (result) {
                                            is WatchdogCreationResult.Created -> {
                                                appendVela(result.confirmation, "委托盯梢")
                                                Toast.makeText(context, "已开始帮你盯着", Toast.LENGTH_SHORT).show()
                                            }
                                            is WatchdogCreationResult.Rejected -> {
                                                Toast.makeText(context, "这个我盯不了：${result.reason}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                } else null,
                                // v0.8 + v13 folded-notice shortcut: only C's shield verdict (never
                                // WeChat / finance, never the wxbot pseudo-source) allows a peek.
                                onSecondaryPeek = linked?.takeIf { proposal ->
                                    val dry = NotificationDryGoods.fromProposal(proposal)
                                    dry != null && dry.folded && dry.canOfferSecondaryPeek &&
                                        proposal.reconSteps == 0 &&
                                        !proposal.mayHaveClearedOriginUnread
                                }?.let { proposal ->
                                    {
                                        if (ProactiveRuntime.requestSecondaryPeek(context, proposal)) {
                                            floatingToast = "正在副屏帮你看一眼，看完把要点放回卡片"
                                        } else {
                                            floatingToast = "副屏还没连上，连上后再点一次就能看"
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (executing) {
                item(key = "executing") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThinkingStatusRow(active = true, steps = emptyList())
                        ExecutionProgressCard(
                            title = executionTitle,
                            steps = executionSteps,
                            stopping = executionStopping,
                            onStop = stopPhoneTask,
                        )
                    }
                }
            }
            if (replying) {
                item(key = "replying") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThinkingStatusRow(
                            active = true,
                            steps = replySteps.map { it.label.take(48) },
                        )
                        TypingOrProgressCard(streamingText = streamingText, steps = replySteps, showProgress = false)
                    }
                }
            }
            if (showThinkDone) {
                lastThinkMs?.let { elapsedMs ->
                    item(key = "think-done") {
                        ThinkingStatusRow(
                            active = false,
                            finishedElapsedLabel = formatThinkingSeconds(elapsedMs),
                            steps = lastThinkSteps,
                        )
                    }
                }
            }
            if (searchHit != null) {
                if (searchHit.records.isNotEmpty()) {
                    item(key = "search-history-header") { SearchHistoryHeader(searchHit.records.size) }
                    items(searchHit.records, key = { "hist-${it.id}" }) { record -> HistoryRow(record) }
                }
                if (searchHit.messages.isEmpty() && searchHit.records.isEmpty()) {
                    item(key = "search-empty") { SearchEmptyHint(searchQuery) }
                }
            }
            }
            // WeChat-style「↑ N 条未读」: solid capsule at the top-right of the stream that jumps
            // to the oldest unread reminder and flashes it via the existing highlight.
            unreadAnchor?.let { anchor ->
                VelaGlassCircleButton(
                    glyph = "chevron_up",
                    contentDescription = "跳到第一条未读消息（共 ${anchor.count} 条未读）",
                    onClick = {
                        scope.launch {
                            runCatching { listState.animateScrollToItem(topRows + anchor.index) }
                            highlightedMessageId = anchor.messageId
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 14.dp),
                    size = 44.dp,
                    tint = colors.accentBlue,
                    badgeDot = true,
                )
            }
            if (!nearBottom && totalRows > 0) {
                VelaGlassCircleButton(
                    glyph = "chevron_down",
                    contentDescription = "回到底部",
                    onClick = {
                        scope.launch { runCatching { listState.animateScrollToItem((totalRows - 1).coerceAtLeast(0)) } }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 12.dp),
                    size = 44.dp,
                )
            }
        }
            }
        }

        // Sticky bottom area: pending file-write diff card + single calm composer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showChatPermissions) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(chatPermissionScroll),
                ) {
                    VelaQuickUnlockBlock(sharedUnlocker = chatPermissionUnlocker)
                }
            }
            if (pendingFileWrite != null) {
                PendingFileWriteCard(
                    pending = pendingFileWrite,
                    onReject = { onResolveFileWrite(pendingFileWrite.id, false) },
                    onApprove = { onResolveFileWrite(pendingFileWrite.id, true) },
                )
            }
            // v0.9 slim single-row glass capsule: 独立的「附件」一级入口 + 精简的「更多」弹层
            // （分组一 权限与执行通道 / 分组二 主动消息工具，一级入口共 5 个）。
            VelaLiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                shadowElevation = 14.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                    focusedProposal?.let { focused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
                                .clickable { focusedProposal = null }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "正在针对「${focused.title.take(20)}」回复",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "取消引用",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentBlue,
                            )
                        }
                    }
                    controller?.let { ctrl ->
                        if (proactiveAttachments.isNotEmpty()) {
                            ComposerAttachmentStrip(
                                attachments = proactiveAttachments,
                                controller = ctrl,
                                onRemove = { file -> proactiveAttachments = proactiveAttachments - file },
                                onPreview = { file -> previewAttachment = file },
                                labelPrefix = "随消息发送",
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // v0.9: 「附件」独立成输入框左侧的一级入口（图片 / 文档 / PDF 一键直达），
                        // 不再藏在 `+` 弹层里。
                        ComposerAttachPill(
                            label = if (proactiveImporting) "导入中…" else "附件",
                            enabled = controller != null && !proactiveImporting,
                            onClick = {
                                if (controller != null && !proactiveImporting) {
                                    focus.clearFocus()
                                    proactiveAddSheet = true
                                }
                            },
                        )
                        Box(
                            modifier = Modifier.onSizeChanged { toolAnchorHeight = it.height },
                        ) {
                            Surface(
                                onClick = { toolMenu = true },
                                shape = CircleShape,
                                color = colors.surfaceElevated,
                                border = BorderStroke(1.dp, colors.outlineSubtle),
                                modifier = Modifier
                                    .size(36.dp)
                                    .semantics { contentDescription = "更多：权限、执行通道与主动消息工具" },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    AgentGlyph("plus", color = colors.textPrimary, modifier = Modifier.size(18.dp))
                                }
                            }
                            VelaGlassPopover(
                                expanded = toolMenu,
                                onDismissRequest = { toolMenu = false; channelExpanded = false },
                                alignment = Alignment.BottomStart,
                                offset = IntOffset(0, -(toolAnchorHeight + popGap)),
                                minWidth = 264.dp,
                            ) {
                                // 分组一：权限与执行通道（2 个一级入口；执行通道用 VelaExpandablePill 渐进展开三选一）
                                PopoverGroupLabel("权限与执行通道")
                                VelaGlassPopoverItem(
                                    label = "全局权限 · ${globalAutonomyMode.label}",
                                    onClick = {
                                        toolMenu = false
                                        channelExpanded = false
                                        showGlobalAutonomy = true
                                    },
                                )
                                VelaExpandablePill(
                                    title = "执行通道",
                                    expanded = channelExpanded,
                                    onToggle = { channelExpanded = !channelExpanded },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    summaryBadge = channelLabel,
                                ) {
                                    ChannelChoiceRow(
                                        label = "副屏不打扰",
                                        hint = "手机任务在副屏里跑，不抢你的屏",
                                        selected = channelChoice == "secondary",
                                        onClick = {
                                            phoneChannelOverride = "secondary"
                                            channelExpanded = false
                                            toolMenu = false
                                            floatingToast = "执行通道：副屏不打扰"
                                        },
                                    )
                                    ChannelChoiceRow(
                                        label = "主屏执行",
                                        hint = "直接在你的主屏上操作",
                                        selected = channelChoice == "main",
                                        onClick = {
                                            phoneChannelOverride = "main"
                                            channelExpanded = false
                                            toolMenu = false
                                            floatingToast = "执行通道：主屏执行"
                                        },
                                    )
                                    ChannelChoiceRow(
                                        label = "关闭操控",
                                        hint = "只提醒，不自动操作手机",
                                        selected = channelChoice == "off",
                                        onClick = {
                                            phoneChannelOverride = "off"
                                            channelExpanded = false
                                            toolMenu = false
                                            floatingToast = "执行通道：关闭操控"
                                        },
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    color = colors.outlineSubtle.copy(alpha = 0.7f),
                                )
                                // 分组二：主动消息工具（3 个一级入口）
                                PopoverGroupLabel("主动消息工具")
                                VelaGlassPopoverItem(
                                    label = if (records.isNotEmpty()) "通知历史（${records.size} 条）" else "通知历史",
                                    onClick = {
                                        toolMenu = false
                                        channelExpanded = false
                                        showHistory = true
                                    },
                                )
                                if (adBlockShield != null) {
                                    VelaGlassPopoverItem(
                                        label = "广告通知清理",
                                        onClick = {
                                            toolMenu = false
                                            channelExpanded = false
                                            showAdShield = true
                                        },
                                    )
                                }
                                VelaGlassPopoverItem(
                                    label = if (archivableCount + archivedCount > 0) {
                                        "整理已处理消息（${archivableCount + archivedCount}）"
                                    } else {
                                        "整理已处理消息"
                                    },
                                    onClick = {
                                        toolMenu = false
                                        channelExpanded = false
                                        confirmArchive = true
                                    },
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (draft.isEmpty()) {
                                Text(
                                    text = "和 Vela 说点什么…",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.textSecondary.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = draft,
                                onValueChange = { draft = it.take(600) },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                                cursorBrush = SolidColor(colors.brandPrimary),
                                singleLine = true,
                                maxLines = 1,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        val canSend = draft.isNotBlank() && !replying
                        Surface(
                            onClick = {
                                if (replying) stopReply()
                                else if (canSend) sendUserReply(draft)
                            },
                            shape = CircleShape,
                            color = when {
                                replying -> colors.surfaceElevated
                                canSend -> colors.brandPrimary
                                else -> colors.surfaceElevated
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (replying) {
                                    AgentGlyph("stop", color = colors.danger)
                                } else {
                                    AgentGlyph("send", color = if (canSend) colors.onBrandPrimary else colors.textSecondary)
                                }
                            }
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
            quietHours = quietHours,
            feedback = feedback,
            onRunRecon = { ProactiveRuntime.runReconNow(context) },
            onOpenMascot = onOpenMascot,
            onOpenAdShield = onOpenAdShield,
            onOpenNotifyApps = onOpenNotifyApps,
        )
    }
    if (showCreateWatch) {
        WatchdogCreateSheet(
            initialText = createWatchSeed,
            activeCount = activeWatchCount,
            onDismiss = {
                showCreateWatch = false
                createReturnsToManage = false
            },
            onCreate = { text, days ->
                val result = v05.createWatchFromText(text, days)
                if (result is WatchdogCreationResult.Created) {
                    appendVela(result.confirmation, "委托盯梢")
                    if (createReturnsToManage) {
                        showMyWatch = true
                        createReturnsToManage = false
                    }
                }
                result
            },
            onOpenManage = {
                showCreateWatch = false
                createReturnsToManage = false
                showMyWatch = true
            },
        )
    }
    if (showMyWatch) {
        MyWatchdogSheet(
            tasks = watchdogTasks,
            now = now,
            onDismiss = { showMyWatch = false },
            onNew = {
                showMyWatch = false
                createWatchSeed = ""
                createReturnsToManage = true
                showCreateWatch = true
            },
            onPause = { id -> v05.pauseWatchdog(id) },
            onResume = { id -> v05.resumeWatchdog(id) },
            onSetDays = { id, days -> v05.setWatchdogDays(id, days) },
            onDelete = { id -> v05.deleteWatchdog(id) },
            onCheckNow = { task ->
                val result = v05.checkWatchdogNow(task.id)
                if (result.ok && result.changed) {
                    appendVela("你让我盯梢的「${task.title}」有新变化啦：${result.message}", "委托盯梢")
                }
                result
            },
        )
    }
    if (showHistory && history != null) {
        NotificationHistorySheet(
            history = history,
            summarizer = summarizer,
            onDismiss = { showHistory = false },
        )
    }
    if (showAdShield && adBlockShield != null) {
        AdShieldSheet(shield = adBlockShield, feedback = adFeedback, onDismiss = { showAdShield = false })
    }
    // v0.9: 桌面奶龙 / 微信官方助手 / DeepSeek 账号 / 行动账本 / 后台省 Token 已移出主动 `+` 菜单，
    // 由「设置」首屏的 2×2 宫格承接（D 负责入口）。
    if (confirmArchive) {
        ArchiveCleanupSheet(
            archivableCount = archivableCount,
            archivedCount = archivedCount,
            onArchive = { store.archiveProcessed() },
            onClearArchived = {
                store.clearArchivedMessages(quietHours)
                confirmArchive = false
                floatingToast = "已清空归档消息"
            },
            onDismiss = { confirmArchive = false },
        )
    }
    pendingDeleteMessage?.let { message ->
        DeleteMessageSheet(
            preview = message.text,
            onConfirm = {
                deleteMessage(message)
                pendingDeleteMessage = null
            },
            onDismiss = { pendingDeleteMessage = null },
        )
    }
}

/** Zero-height host so [VelaFloatingToast] overlays the page without shifting layout. */
@Composable
private fun FloatingToastHost(message: String?, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().height(0.dp).zIndex(2f),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.wrapContentHeight(unbounded = true, align = Alignment.Top)) {
            VelaFloatingToast(message = message, onDismiss = onDismiss)
        }
    }
}

// ---------------------------------------------------------------------------
// Stream-end scrolling + composer helpers
// ---------------------------------------------------------------------------

/**
 * Lands on the true end of the stream. `scrollToItem(last)` alone pins the final row's top
 * edge to the viewport top, so a bubble taller than the viewport would only show its opening
 * lines; we then consume whatever scroll range remains below the fold until its tail is in.
 */
private suspend fun LazyListState.jumpToStreamEnd() {
    val total = layoutInfo.totalItemsCount
    if (total <= 0) return
    val last = total - 1
    scrollToItem(last)
    withFrameNanos { }
    repeat(3) {
        val tail = layoutInfo.visibleItemsInfo.lastOrNull { it.index == last } ?: return
        val overflow = tail.offset + tail.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
        if (overflow <= 0) return
        scrollBy(overflow.toFloat() + 1f)
        withFrameNanos { }
    }
}

/** Smooth variant of [jumpToStreamEnd] used when a new message arrives while near the bottom. */
private suspend fun LazyListState.animateToStreamEnd() {
    val total = layoutInfo.totalItemsCount
    if (total <= 0) return
    val last = total - 1
    animateScrollToItem(last)
    withFrameNanos { }
    repeat(3) {
        val tail = layoutInfo.visibleItemsInfo.lastOrNull { it.index == last } ?: return
        val overflow = tail.offset + tail.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
        if (overflow <= 0) return
        animateScrollBy(overflow.toFloat() + 1f)
        withFrameNanos { }
    }
}

/** Slim solid capsule toggling「操作手机」mode in the composer. */
@Composable
private fun PhoneModePill(
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (active) colors.brandPrimary else colors.surfaceElevated,
        border = if (active) null else BorderStroke(1.dp, colors.outlineSubtle),
        modifier = modifier.semantics {
            contentDescription = if (active) {
                "操作手机模式已开启，点击关闭"
            } else {
                "开启操作手机模式：发送的指令直接交给 Vela 操作手机"
            }
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.onBrandPrimary else colors.textSecondary.copy(alpha = 0.55f)),
            )
            Text(
                text = if (active) "操作手机 · 副屏优先" else "操作手机",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (active) colors.onBrandPrimary else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Composer-level helpers
// ---------------------------------------------------------------------------

private enum class QuickChipKind { CHAT, CALENDAR, PHONE }

private data class QuickChip(val label: String, val kind: QuickChipKind, val prompt: String)

/** At most 3 high-relevance scene chips under an unhandled reminder bubble. */
private fun quickChipsFor(
    proposal: ProactiveProposal,
    hasDeadline: Boolean,
): List<QuickChip> {
    val chips = ArrayList<QuickChip>()
    if (hasDeadline) chips += QuickChip("加进日历", QuickChipKind.CALENDAR, "")
    proposal.suggestedActions.forEach { option ->
        if (chips.size >= 3) return@forEach
        val label = option.label.trim().take(10)
        if (label.isEmpty()) return@forEach
        if (option.kind == ProposalActionOption.KIND_CALENDAR) {
            if (hasDeadline && chips.none { it.kind == QuickChipKind.CALENDAR }) {
                chips += QuickChip(label, QuickChipKind.CALENDAR, "")
            }
        } else if (chips.none { it.label == label }) {
            chips += QuickChip(label, QuickChipKind.CHAT, option.prompt.ifBlank { option.label })
        }
    }
    if (chips.size < 2) {
        chips += QuickChip("帮我理要点", QuickChipKind.CHAT, "帮我理一下「${proposal.title.take(40)}」的要点和下一步安排")
    }
    if (chips.size < 3) {
        chips += QuickChip("让 Vela 去操作手机", QuickChipKind.PHONE, proposal.recommendedPrompt)
    }
    return chips.distinctBy { it.label }.take(3)
}

@Composable
private fun HeaderGlyphButton(
    glyph: String,
    description: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    VelaGlassCircleButton(
        glyph = glyph,
        contentDescription = description,
        onClick = onClick,
        size = 44.dp,
        tint = if (active) colors.accentBlue else colors.textPrimary,
    )
}

@Composable
private fun CategoryPill(label: String, selected: Boolean, badge: Int, onClick: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val selectedBg = colors.brandPrimary
    val selectedFg = colors.onBrandPrimary
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) selectedBg else colors.surfaceCard,
        shadowElevation = if (!selected && !colors.isDark) 1.dp else 0.dp,
        border = if (selected) null else BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) selectedFg else colors.textSecondary,
            )
            if (badge > 0) {
                Text(
                    text = if (badge > 99) "99+" else badge.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) selectedFg.copy(alpha = 0.85f) else colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Compact「今日要事」bar: collapsed to a slim 1-line strip by default so chat stays spacious. */
@Composable
private fun TodayAgendaCard(
    items: List<AgendaItem>,
    now: Long,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleDone: (AgendaItem, Boolean) -> Unit,
    onWriteAll: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val pendingCount = items.count { !it.done }
    val shown = if (expanded) items.take(3) else emptyList()
    val remaining = if (expanded) (items.size - shown.size).coerceAtLeast(0) else 0
    val firstPending = items.firstOrNull { !it.done } ?: items.firstOrNull()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceCard,
        border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = VelaSpacing.lg, vertical = 3.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = if (expanded) 10.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (pendingCount > 0) colors.warning else colors.statusOnline),
                )
                Text(
                    text = "今日要事",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = when {
                        expanded -> if (pendingCount > 0) "$pendingCount 件待办" else "全部完成"
                        firstPending != null && pendingCount > 0 ->
                            "$pendingCount 件 · ${firstPending.deadlineLabel} ${firstPending.title}"
                        else -> "今日待办已全部完成"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (expanded && pendingCount > 0) {
                    Surface(
                        onClick = onWriteAll,
                        shape = RoundedCornerShape(999.dp),
                        color = colors.brandPrimary,
                    ) {
                        Text(
                            text = "写进日历",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onBrandPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
                Text(
                    text = if (expanded) "收起 ⌃" else "展开 ⌄",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentBlue,
                )
            }
            shown.forEach { item ->
                val urgent = !item.done && item.deadlineAt - now in 0..12L * 60L * 60L * 1000L
                Surface(
                    onClick = { onToggleDone(item, !item.done) },
                    shape = RoundedCornerShape(10.dp),
                    color = colors.bgCanvas,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(if (item.done) colors.brandPrimary else colors.surfaceElevated),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.done) {
                                Text(
                                    text = "✓",
                                    color = colors.onBrandPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (item.done) colors.textSecondary else colors.textPrimary,
                                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = item.deadlineLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = when {
                                        item.done -> colors.textSecondary
                                        urgent -> colors.danger
                                        else -> colors.warning
                                    },
                                )
                                if (item.sourceLabel.isNotBlank()) {
                                    Text(
                                        text = item.sourceLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (remaining > 0) {
                Text(
                    text = if (expanded) "还有 $remaining 件，到聊天流里看" else "还有 $remaining 件，点「展开」查看",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun SearchRow(query: String, onQueryChange: (String) -> Unit, onCancel: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        VelaLiquidGlassSurface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(999.dp),
            shadowElevation = 8.dp,
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜主动消息、通知历史，如「作业」「快递」",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.brandPrimary),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
            }
        }
        TextButton(onClick = {
            focusManager.clearFocus()
            onCancel()
        }) {
            Text("取消", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
        }
    }
}

@Composable
private fun DateCapsuleRow(label: String) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceElevated.copy(alpha = 0.65f),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun VelaAvatarBadge(size: Int = 28) {
    val colors = VelaThemeTokens.colors
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "V",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
        )
    }
}

private fun sourceToneColor(tone: ProactiveSourceTone): Color = when (tone) {
    ProactiveSourceTone.WECHAT -> Color(0xFF07C160)
    ProactiveSourceTone.QQ -> Color(0xFF12B7F5)
    ProactiveSourceTone.STUDY -> Color(0xFF0FA3A3)
    ProactiveSourceTone.SCREENSHOT -> Color(0xFF8B5CF6)
    ProactiveSourceTone.CALENDAR -> Color(0xFFE08A00)
    ProactiveSourceTone.GENERIC -> Color(0xFF3B82F6)
}

@Composable
private fun SourceLabel(label: String, tone: ProactiveSourceTone) {
    val colors = VelaThemeTokens.colors
    val toneColor = sourceToneColor(tone)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(toneColor))
        Text(
            text = label.take(18),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.outlineSubtle),
                modifier = Modifier.size(116.dp),
            ) {
                ProactiveEmptyArt(modifier = Modifier.fillMaxSize().padding(10.dp))
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VelaAvatarBadge()
            Column {
                Text(
                    text = "Vela",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                )
                Text("随时待命", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
        }
        Surface(
            shape = RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier.widthIn(max = 330.dp),
        ) {
            ProactiveRichText(
                text = "嗨～ 我会帮你留意**学习通、QQ、微信通知**和截屏里的要紧事，有事第一时间告诉你。\n\n也可以直接回复我，或让我查文件、写笔记、记日历。",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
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

/** Theme-aware empty-state art: crescent + card drawn in Compose so dark mode has no white photo box. */
@Composable
private fun ProactiveEmptyArt(modifier: Modifier = Modifier) {
    val colors = VelaThemeTokens.colors
    val moon = if (colors.isDark) colors.brandPrimary else colors.heroStart
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val s = minOf(w, h)
        // crescent: outer disc + mask disc in the same surface color
        drawCircle(color = moon, radius = s * 0.36f, center = Offset(w * 0.44f, h * 0.52f))
        drawCircle(color = colors.surfaceElevated, radius = s * 0.32f, center = Offset(w * 0.58f, h * 0.44f))
        // small plant dot
        drawCircle(color = colors.accentBlue, radius = s * 0.045f, center = Offset(w * 0.31f, h * 0.46f))
        // message card
        val left = w * 0.38f
        val top = h * 0.25f
        val cardW = w * 0.40f
        val cardH = h * 0.50f
        drawRoundRect(
            color = colors.surfaceCard,
            topLeft = Offset(left, top),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(s * 0.08f),
        )
        drawRoundRect(
            color = colors.outlineSubtle,
            topLeft = Offset(left, top),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(s * 0.08f),
            style = Stroke(width = s * 0.018f),
        )
        val line = colors.textSecondary.copy(alpha = 0.55f)
        drawLine(line, Offset(left + cardW * 0.25f, top + cardH * 0.38f), Offset(left + cardW * 0.75f, top + cardH * 0.38f), strokeWidth = s * 0.03f, cap = StrokeCap.Round)
        drawLine(line, Offset(left + cardW * 0.25f, top + cardH * 0.56f), Offset(left + cardW * 0.62f, top + cardH * 0.56f), strokeWidth = s * 0.03f, cap = StrokeCap.Round)
    }
}

@Composable
private fun QuickPromptChip(text: String, onClick: () -> Unit) {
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
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserProactiveBubble(
    message: ProactiveChatMessage,
    now: Long,
    onDelete: (() -> Unit)? = null,
    onToast: (String) -> Unit = {},
) {
    val colors = VelaThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    var anchorHeight by remember { mutableStateOf(0) }
    val popGap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.onSizeChanged { anchorHeight = it.height }) {
            Surface(
                shape = RoundedCornerShape(18.dp, 4.dp, 18.dp, 18.dp),
                color = colors.userBubble,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { menuOpen = true },
                    ),
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                    color = colors.onUserBubble,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
            VelaGlassPopover(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                alignment = Alignment.BottomEnd,
                offset = IntOffset(0, -(anchorHeight + popGap)),
                minWidth = 168.dp,
            ) {
                VelaGlassPopoverItem(label = "复制", onClick = {
                    menuOpen = false
                    clipboard.setText(AnnotatedString(message.text))
                    onToast("已复制")
                })
                if (onDelete != null) {
                    VelaGlassPopoverItem(label = "删除这条", destructive = true, onClick = {
                        menuOpen = false
                        onDelete()
                    })
                }
            }
        }
        Text(
            text = relativeTime(message.timestamp, now),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = colors.textSecondary,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VelaProactiveBubble(
    message: ProactiveChatMessage,
    linked: ProactiveProposal?,
    now: Long,
    expandedMerge: Boolean,
    chips: List<QuickChip>,
    onToggleMerge: () -> Unit,
    onChip: (QuickChip) -> Unit,
    onDismiss: () -> Unit,
    onOpenChat: (() -> Unit)?,
    onRetry: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onToast: (String) -> Unit = {},
    onMute: (() -> Unit)? = null,
    onToggleRead: (() -> Unit)? = null,
    isRead: Boolean = false,
    onTap: () -> Unit = {},
    highlighted: Boolean = false,
    onWatchFollowUp: (() -> Unit)? = null,
    onSecondaryPeek: (() -> Unit)? = null,
) {
    val colors = VelaThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    var anchorHeight by remember { mutableStateOf(0) }
    val popGap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val zonedNow = remember(now) {
        java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), java.time.ZoneId.systemDefault())
    }
    val deadline = remember(message.id, message.text, linked?.id, linked?.summary, linked?.title, now) {
        ProactiveVisuals.deadlineChip(linked, message.text, zonedNow)
    }
    val attachment = remember(message.attachmentHint, linked?.relatedAttachmentHint) {
        ProactiveVisuals.attachmentName(message.attachmentHint.ifBlank { linked?.relatedAttachmentHint.orEmpty() })
    }
    // v5 lookup badges: direct SMS / web lookup and background read-only recon on the secondary display.
    val directSource = message.directSource.ifBlank { linked?.directSource.orEmpty() }
    val reconSteps = if (message.reconSteps > 0) message.reconSteps else (linked?.reconSteps ?: 0)
    val mayHaveClearedOriginUnread = message.mayHaveClearedOriginUnread || linked?.mayHaveClearedOriginUnread == true
    val hasLookupBadge = directSource == "web" || directSource == "sms" || directSource == "mail" || directSource == "wxbot" || reconSteps > 0 || mayHaveClearedOriginUnread
    val urgency = remember(message.id, message.text, linked?.id, linked?.title, now) {
        ProactiveVisuals.urgency(linked, message.text, zonedNow)
    }
    val tone = ProactiveVisuals.sourceTone(
        sourceLabel = message.sourceLabel.ifBlank { linked?.sourceLabel.orEmpty() },
        sourceApp = message.sourceApp.ifBlank { linked?.sourceApp.orEmpty() },
        source = linked?.source,
    )
    val sourceText = message.sourceLabel.ifBlank { linked?.sourceLabel.orEmpty() }
    val isPending = linked != null && linked.status == ProposalStatus.PENDING
    // v0.8 dry goods: raw captured notification excerpt (sender + original wording + highlights).
    // v0.9: 公告网页（directSource == "web"）的 contextSummary 是整页正文，卡片正文已经给出
    // 核心摘要，不再重复渲染「原始通知」块；其余来源保留干货摘录。
    val dryGoods = remember(linked?.id, linked?.contextSummary, linked?.title, linked?.sourceApp, directSource) {
        if (directSource == "web") null else NotificationDryGoods.fromProposal(linked)
    }
    val headline = linked?.title?.trim().orEmpty()
    // v0.9: 模型口吻常以「标题」开头（如「『标题』核心摘要：…」），粗体标题已在正文上方，
    // 正文剥掉重复的标题前缀，避免同一句话在卡片里说两遍。
    val bodyText = remember(message.text, headline) { proactiveBubbleBody(headline, message.text) }
    val bodyRepeatsDryGoods = proactiveBodyDuplicatesDryGoods(bodyText, dryGoods?.rawText)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // L1 meta row: avatar badge + colored app dot + tabular relative time
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VelaAvatarBadge()
            Text(
                text = "Vela",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            if (sourceText.isNotBlank()) {
                SourceLabel(sourceText, tone)
            }
            Text(
                text = relativeTime(message.timestamp, now),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
            )
        }

        // Solid bubble card: urgency / pending shown with a calm border, no decorative side bar.
        Row(modifier = Modifier.padding(start = 12.dp)) {
            Box(modifier = Modifier.weight(1f, fill = false).onSizeChanged { anchorHeight = it.height }) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (highlighted) colors.accentBlueContainer else colors.surfaceCard,
                    shadowElevation = if (colors.isDark) 0.dp else 1.dp,
                    border = when {
                        highlighted -> BorderStroke(1.5.dp, colors.accentBlue)
                        urgency == ProactiveUrgency.URGENT -> BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f))
                        isPending -> BorderStroke(1.dp, colors.warning.copy(alpha = 0.5f))
                        else -> BorderStroke(1.dp, colors.outlineSubtle)
                    },
                    modifier = Modifier
                        .widthIn(max = 332.dp)
                        .combinedClickable(
                            onClick = onTap,
                            onLongClick = { menuOpen = true },
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // L2 bold headline (max 2 lines)
                        if (headline.isNotBlank()) {
                            Text(
                                text = headline,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // L3 highlight capsules
                        if (hasLookupBadge || deadline != null || attachment.isNotBlank()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (directSource == "web" || directSource == "sms" || directSource == "mail" || directSource == "wxbot") DirectLookupCapsule()
                                if (reconSteps > 0) ReconLookupCapsule(reconSteps)
                                if (mayHaveClearedOriginUnread) OriginUnreadCapsule()
                                if (deadline != null) DeadlineCapsule(deadline)
                                if (attachment.isNotBlank()) AttachmentCapsule(attachment)
                            }
                        }
                        // v0.8 dry goods first: show what was actually captured (sender / original
                        // wording / highlighted deadline-pickup-location), folded notices flagged.
                        if (dryGoods != null) {
                            DryGoodsBlock(
                                excerpt = dryGoods,
                                reconSummary = linked?.reconSummary.orEmpty(),
                                reconSteps = reconSteps,
                                onSecondaryPeek = onSecondaryPeek,
                            )
                        }
                        // L4 suggestion / reply body（v0.9：与干货摘录完全重复时只保留带高亮的摘录块）
                        if (!bodyRepeatsDryGoods) {
                            ProactiveRichText(bodyText)
                        }

                        // Anti-flood merged updates fold bar
                        if (message.mergedUpdates.isNotEmpty()) {
                            MergedUpdatesPanel(
                                message = message,
                                expanded = expandedMerge,
                                onToggle = onToggleMerge,
                            )
                        }

                        // Inline compact action chips inside the card for crisp scannability
                        if ((isPending && (chips.isNotEmpty() || linked != null)) || onRetry != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (onRetry != null) {
                                    QuickReplyChip(label = "重试", emphasized = true, onClick = onRetry)
                                }
                                chips.forEach { chip ->
                                    QuickReplyChip(
                                        label = chip.label,
                                        emphasized = chip.kind == QuickChipKind.CALENDAR,
                                        onClick = { onChip(chip) },
                                    )
                                }
                                if (isPending) {
                                    if (onOpenChat != null) {
                                        TextButton(
                                            onClick = onOpenChat,
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text("转到对话", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                        }
                                    }
                                    TextButton(
                                        onClick = onDismiss,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text("忽略", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                    }
                                }
                            }
                        }
                        if (onWatchFollowUp != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Surface(
                                    onClick = onWatchFollowUp,
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.outlineSubtle),
                                    modifier = Modifier.semantics {
                                        contentDescription = "盯着后续，让 Vela 帮你留意这件事的更新"
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        AgentGlyph("spark", color = colors.accentBlue, modifier = Modifier.size(12.dp))
                                        Text(
                                            text = "盯着后续",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                VelaGlassPopover(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    alignment = Alignment.BottomEnd,
                    offset = IntOffset(0, -(anchorHeight + popGap)),
                    minWidth = 180.dp,
                ) {
                    VelaGlassPopoverItem(label = "复制文字", onClick = {
                        menuOpen = false
                        val copyText = buildString {
                            val headline = linked?.title?.trim().orEmpty()
                            if (headline.isNotBlank()) append(headline).append('\n')
                            append(message.text)
                        }
                        clipboard.setText(AnnotatedString(copyText))
                        onToast("已复制")
                    })
                    if (onRegenerate != null) {
                        VelaGlassPopoverItem(label = "重新生成", onClick = {
                            menuOpen = false
                            onRegenerate()
                        })
                    }
                    if (onToggleRead != null) {
                        VelaGlassPopoverItem(label = if (isRead) "标为未读" else "标为已读", onClick = {
                            menuOpen = false
                            onToggleRead()
                        })
                    }
                    if (onMute != null) {
                        VelaGlassPopoverItem(label = "以后少提醒这类", onClick = {
                            menuOpen = false
                            onMute()
                        })
                    }
                    if (onDelete != null) {
                        VelaGlassPopoverItem(label = "删除这条", destructive = true, onClick = {
                            menuOpen = false
                            onDelete()
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun DeadlineCapsule(chip: ProactiveDeadlineChip) {
    val colors = VelaThemeTokens.colors
    val container = if (chip.urgent) colors.dangerContainer else colors.surfaceElevated
    val content = if (chip.urgent) colors.danger else colors.textSecondary
    Surface(shape = RoundedCornerShape(10.dp), color = container) {
        Text(
            text = chip.label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            ),
            color = content,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun AttachmentCapsule(name: String) {
    val colors = VelaThemeTokens.colors
    Surface(shape = RoundedCornerShape(10.dp), color = colors.surfaceElevated) {
        Text(
            text = "附件 · $name",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

/** Solid capsule: SMS inbox / announcement page was read directly, no app was opened. */
@Composable
private fun DirectLookupCapsule() {
    val colors = VelaThemeTokens.colors
    Surface(shape = RoundedCornerShape(10.dp), color = colors.surfaceElevated) {
        Text(
            text = "已帮你查过",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

/** Solid capsule: the virtual secondary display ran a read-only recon for [steps] steps. */
@Composable
private fun ReconLookupCapsule(steps: Int) {
    val colors = VelaThemeTokens.colors
    Surface(shape = RoundedCornerShape(10.dp), color = colors.surfaceElevated) {
        Text(
            text = "已先帮你看过 · ${steps} 步",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

/** Solid amber notice: the background recon opened the origin app and may have cleared its red dot. */
@Composable
private fun OriginUnreadCapsule() {
    val colors = VelaThemeTokens.colors
    Surface(shape = RoundedCornerShape(10.dp), color = colors.warningContainer) {
        Text(
            text = "Vela 已帮你看过 · 原红点可能已消",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = colors.warning,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

/**
 * L4 editorial body: airy line height (24sp), clear visual contrast between muted body text
 * and highlighted **key points**, automatic section headers + hanging-indent bullet rows with
 * leading label badges (e.g. "性质：" / "起因："), and smart folding for long multi-point replies.
 */
@Composable
private fun ProactiveRichText(text: String, modifier: Modifier = Modifier) {
    val colors = VelaThemeTokens.colors
    val lines = remember(text) { ProactiveMarkup.parse(text) }
    val bodyColor = if (colors.isDark) Color(0xFFB8C4D0) else Color(0xFF3E4C59)
    val emphasisColor = if (colors.isDark) Color(0xFFFFFFFF) else Color(0xFF0F172A)
    val sectionColor = colors.textPrimary
    val bodyStyle = MaterialTheme.typography.bodyMedium.copy(
        fontSize = 14.5.sp,
        lineHeight = 24.sp,
    )

    val canFold = lines.size > 5 && text.length > 160
    var expanded by remember(text) { mutableStateOf(false) }
    val visibleLines = if (canFold && !expanded) lines.take(4) else lines
    val hiddenCount = (lines.size - visibleLines.size).coerceAtLeast(0)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        visibleLines.forEachIndexed { idx, line ->
            val nextIsBullet = visibleLines.getOrNull(idx + 1)?.bullet == true
            val plain = line.plainText.trim()
            val isSectionHeader = !line.bullet &&
                idx > 0 &&
                nextIsBullet &&
                plain.length in 2..24 &&
                (plain.endsWith("：") || plain.endsWith(":"))
            val isLeadIntro = !line.bullet && idx == 0 && nextIsBullet && plain.length <= 60

            when {
                isSectionHeader -> {
                    Column(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                        Text(
                            text = plain.trimEnd('：', ':'),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = sectionColor,
                        )
                    }
                }

                isLeadIntro -> {
                    Text(
                        text = buildProactiveSpans(line.spans, bodyColor, emphasisColor, colors),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            lineHeight = 21.sp,
                        ),
                        color = colors.textSecondary,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }

                line.bullet -> {
                    val cleanedSpans = stripStiffBulletPrefix(line.spans)
                    val split = splitNaturalBulletLabel(cleanedSpans)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 9.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(colors.textSecondary.copy(alpha = 0.55f)),
                        )
                        val annotated = buildAnnotatedString {
                            if (split != null) {
                                withStyle(
                                    SpanStyle(
                                        fontWeight = FontWeight.Bold,
                                        color = sectionColor,
                                    ),
                                ) {
                                    append(split.first)
                                    append("  ")
                                }
                                append(buildProactiveSpans(split.second, bodyColor, emphasisColor, colors))
                            } else {
                                append(buildProactiveSpans(cleanedSpans, bodyColor, emphasisColor, colors))
                            }
                        }
                        Text(
                            text = annotated,
                            style = bodyStyle,
                            color = bodyColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                else -> {
                    Text(
                        text = buildProactiveSpans(stripStiffBulletPrefix(line.spans), bodyColor, emphasisColor, colors),
                        style = bodyStyle,
                        color = bodyColor,
                    )
                }
            }
        }

        if (canFold) {
            Surface(
                onClick = { expanded = !expanded },
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text(
                    text = if (expanded) "收起详情 ⌃" else "展开其余 $hiddenCount 条要点 ⌄",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = sectionColor,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                )
            }
        }
    }
}

private val AUTO_HIGHLIGHT_REGEX = Regex(
    "(?:\\d{1,2}月\\d{1,2}[日号](?:\\s*\\d{1,2}[:：]\\d{2})?|" +
        "(?:今天|今晚|今早|明天|明早|明晚|后天|本周|下周[一二三四五六日天]?)(?:\\s*\\d{1,2}[:：]\\d{2}|\\s*(?:上午|下午|晚上)?\\d{1,2}点半?)?|" +
        "\\b\\d{1,2}[:：]\\d{2}\\b|" +
        "\\d+\\s*(?:分钟|小时|天)(?:后|内)?|" +
        "《[^》]{1,20}》|「[^」]{1,20}」)",
)

private val STIFF_PREFIX_LABELS = setOf(
    "性质", "起因", "背景", "原因", "情况", "说明", "状态", "概述", "原由", "事由", "提示",
)

private fun buildProactiveSpans(
    spans: List<ProactiveRichSpan>,
    bodyColor: Color,
    emphasisColor: Color,
    colors: com.dallovers.phoneagent.ui.theme.VelaExtendedColors,
) = buildAnnotatedString {
    val autoHighlightStyle = SpanStyle(
        fontWeight = FontWeight.SemiBold,
        color = emphasisColor,
    )
    spans.forEach { span ->
        when {
            span.code || span.file -> withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (span.file) colors.skyInfo else colors.textPrimary,
                    background = colors.surfaceElevated,
                ),
            ) { append(span.text) }

            span.bold -> withStyle(
                SpanStyle(
                    fontWeight = FontWeight.Bold,
                    color = emphasisColor,
                    background = colors.accentBlueContainer,
                ),
            ) { append(span.text) }

            else -> {
                var pos = 0
                AUTO_HIGHLIGHT_REGEX.findAll(span.text).forEach { match ->
                    if (match.range.first > pos) {
                        withStyle(SpanStyle(color = bodyColor)) {
                            append(span.text.substring(pos, match.range.first))
                        }
                    }
                    withStyle(autoHighlightStyle) { append(match.value) }
                    pos = match.range.last + 1
                }
                if (pos < span.text.length) {
                    withStyle(SpanStyle(color = bodyColor)) {
                        append(span.text.substring(pos))
                    }
                }
            }
        }
    }
}

/** Strips stiff bureaucratic lead-ins like "性质：" or "起因：" at display time so messages read naturally. */
private fun stripStiffBulletPrefix(spans: List<ProactiveRichSpan>): List<ProactiveRichSpan> {
    val first = spans.firstOrNull() ?: return spans
    if (first.code || first.file) return spans
    val colonIdx = first.text.indexOfAny(charArrayOf('：', ':'))
    if (colonIdx !in 2..4) return spans
    val label = first.text.substring(0, colonIdx).trim()
    if (label !in STIFF_PREFIX_LABELS) return spans
    val remainder = first.text.substring(colonIdx + 1).trimStart()
    val tail = buildList {
        if (remainder.isNotEmpty()) add(first.copy(text = remainder))
        addAll(spans.drop(1))
    }
    return if (tail.isEmpty()) spans else tail
}

/** Highlights natural concise action/subject prefixes (excluding stiff boilerplate words). */
private fun splitNaturalBulletLabel(spans: List<ProactiveRichSpan>): Pair<String, List<ProactiveRichSpan>>? {
    val first = spans.firstOrNull() ?: return null
    if (first.code || first.file) return null
    val colonIdx = first.text.indexOfAny(charArrayOf('：', ':'))
    if (colonIdx !in 2..6) return null
    val label = first.text.substring(0, colonIdx).trim()
    if (label.length < 2 || label in STIFF_PREFIX_LABELS || label.any { it.isWhitespace() }) return null
    val remainder = first.text.substring(colonIdx + 1).trimStart()
    val tail = buildList {
        if (remainder.isNotEmpty()) add(first.copy(text = remainder))
        addAll(spans.drop(1))
    }
    if (tail.isEmpty()) return null
    return label to tail
}

@Composable
private fun MergedUpdatesPanel(
    message: ProactiveChatMessage,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            onClick = onToggle,
            shape = RoundedCornerShape(8.dp),
            color = colors.surfaceElevated,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = ProactiveMergePolicy.mergedUpdatesLabel(message) + if (expanded) " ▴" else " ▾",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                message.mergedUpdates.forEach { update ->
                    val updateTone = ProactiveVisuals.sourceTone(update.sourceLabel)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.bgCanvas)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (update.sourceLabel.isNotBlank()) SourceLabel(update.sourceLabel, updateTone)
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = clockLabel(update.timestamp),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.textSecondary,
                            )
                        }
                        Text(
                            text = ProactiveMarkup.plain(update.text),
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickReplyChip(label: String, emphasized: Boolean, onClick: () -> Unit) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (emphasized) colors.surfaceElevated else colors.surfaceCard,
        border = BorderStroke(1.dp, if (emphasized) colors.accentBlue.copy(alpha = 0.45f) else colors.outlineSubtle),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** In-chat diff confirm card for `write_text` / `edit_text` (same payload as the main chat). */
@Composable
private fun PendingFileWriteCard(
    pending: PendingFileWrite,
    onReject: () -> Unit,
    onApprove: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
        border = BorderStroke(
            1.dp,
            if (pending.isPhoneStorage) colors.warning.copy(alpha = 0.65f) else colors.accentBlue.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (pending.isPhoneStorage) "请求${pending.operation}（手机存储）" else "请求${pending.operation}（我的文件）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${pending.bytes} B",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
            Surface(shape = RoundedCornerShape(10.dp), color = colors.surfaceElevated) {
                Text(
                    text = pending.path,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = colors.brandPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            if (pending.preview.isNotBlank()) {
                Surface(shape = RoundedCornerShape(10.dp), color = colors.bgCanvas) {
                    Text(
                        text = pending.preview,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, lineHeight = 18.sp),
                        color = colors.textSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onReject,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("拒绝") }
                Button(
                    onClick = onApprove,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary,
                    ),
                    modifier = Modifier.weight(1f),
                ) { Text("确认写入", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

/** Lightweight streaming/progress card: shows tool steps and the streamed partial reply. */
@Composable
private fun TypingOrProgressCard(streamingText: String, steps: List<ProactiveToolStep>, showProgress: Boolean = true) {
    val colors = VelaThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showProgress && (steps.isNotEmpty() || streamingText.isBlank())) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.surfaceCard,
                border = BorderStroke(1.dp, colors.outlineSubtle),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (streamingText.isBlank()) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.6.dp,
                                color = colors.accentBlue,
                            )
                        }
                        Text(
                            text = if (streamingText.isBlank()) "Vela 正在处理" else "Vela 正在翻看资料",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                    steps.takeLast(3).forEach { step ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = if (!step.done) "…" else if (step.ok) "✓" else "✕",
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    !step.done -> colors.brandPrimary
                                    step.ok -> colors.statusOnline
                                    else -> colors.danger
                                },
                            )
                            Text(
                                text = step.label.take(60),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (steps.isEmpty()) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = colors.accentBlue,
                            trackColor = colors.surfaceElevated,
                        )
                    }
                }
            }
        }
        if (streamingText.isNotBlank()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                VelaAvatarBadge()
                Surface(
                    shape = RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp),
                    color = colors.surfaceCard,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.widthIn(max = 332.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ProactiveRichText(streamingText)
                        Text(
                            text = "▍正在输入…",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

/** Progress card for an in-place phone task (`controller.executeProactivePhoneTask`). */
@Composable
private fun ExecutionProgressCard(
    title: String,
    steps: List<String>,
    stopping: Boolean,
    onStop: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.accentBlue.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = colors.accentBlue,
                )
                Text(
                    text = if (stopping) "正在停止手机操作…" else "Vela 正在操作手机：${title.take(40)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = onStop,
                    enabled = !stopping,
                    shape = RoundedCornerShape(999.dp),
                    color = colors.dangerContainer,
                    border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = if (stopping) "停止中" else "停止",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.danger,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            steps.forEach { line ->
                Text(
                    text = "· $line",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SearchHistoryHeader(count: Int) {
    val colors = VelaThemeTokens.colors
    Text(
        text = "通知历史 · 命中 $count 条",
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        color = colors.textSecondary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun SearchEmptyHint(query: String) {
    val colors = VelaThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "没有找到包含「${query.take(20)}」的主动消息或通知历史",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}

// ---------------------------------------------------------------------------
// Sheets (notification history / rules & permissions / ledger)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationHistorySheet(
    history: NotificationHistoryStore,
    summarizer: (suspend (List<NotificationRecord>) -> String?)?,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val records by history.records.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<String?>(null) }
    var summarizing by remember { mutableStateOf(false) }
    var summarizeDone by remember { mutableStateOf(false) }
    LaunchedEffect(summarizeDone) {
        if (summarizeDone) {
            delay(1400L)
            summarizeDone = false
        }
    }
    val summarizePhase = when {
        summarizing -> VelaSubmitPhase.LOADING
        summarizeDone -> VelaSubmitPhase.SUCCESS
        else -> VelaSubmitPhase.IDLE
    }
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
                    Text(
                        text = "${visible.size} 条 · 近 48 小时",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
            }
            Text(
                text = "仅保存在本机，保留最近 48 小时；验证码和支付类通知不会入库。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            // v0.9: 总结按钮接 VelaMorphSubmitButton（加载缩成圆转圈 → 成功变蓝打勾 + 粒子）。
            VelaMorphSubmitButton(
                label = "让 Vela 总结今天全部通知",
                phase = summarizePhase,
                onClick = {
                    if (!summarizing) {
                        summarizing = true
                        summary = null
                        scope.launch {
                            val today = history.today()
                            val result = runCatching { summarizer?.invoke(today) }.getOrNull()
                            summary = result?.takeIf { it.isNotBlank() } ?: ProactiveNarration.localSummary(today)
                            summarizing = false
                            summarizeDone = true
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = visible.isNotEmpty(),
                successLabel = "总结好了",
            )
            // v0.9: 清空通知历史改为 VelaHoldConfirmButton（按住 1.5s 确认，松手即取消）。
            if (visible.isNotEmpty()) {
                VelaHoldConfirmButton(
                    label = "按住清空全部通知历史",
                    holdingLabel = "继续按住清空…",
                    onConfirmed = {
                        history.clear()
                        summary = null
                        summarizeDone = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (visible.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "还没有记录到通知。开启通知使用权后，允许的应用通知会安静记在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        TextButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                            },
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                        ) { Text("打开通知使用权设置") }
                    }
                }
            }
            summary?.let { text ->
                VelaCard(
                    containerColor = colors.accentBlueContainer,
                    borderColor = colors.accentBlue.copy(alpha = 0.25f),
                ) {
                    Text(
                        text = "今日总结",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onAccentBlueContainer,
                    )
                    ProactiveRichText(text)
                }
            }
            if (visible.isNotEmpty()) {
                val grouped = visible.groupBy { dayLabel(it.postedAt) }
                grouped.forEach { (day, rows) ->
                    Text(
                        text = "$day · ${rows.size} 条",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                    )
                    rows.forEach { record -> HistoryRow(record) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HistoryRow(record: NotificationRecord) {
    val colors = VelaThemeTokens.colors
    val tone = ProactiveVisuals.sourceTone(record.appLabel, record.packageName)
    VelaCard(containerColor = colors.bgCanvas) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VelaStatusPill(
                text = record.appLabel.ifBlank { record.packageName },
                dotColor = sourceToneColor(tone),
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
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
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

private data class ProactivePermissionState(
    val listenerReady: Boolean,
    val postNotifyReady: Boolean,
    val mediaReady: Boolean,
    val calendarReady: Boolean,
    val batteryUnrestricted: Boolean,
)

private fun readProactivePermissionState(context: Context): ProactivePermissionState =
    ProactivePermissionState(
        listenerReady = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().contains(context.packageName),
        postNotifyReady = ProactiveNotifications.hasPostPermission(context),
        mediaReady = ScreenshotWatcher.hasPermission(context),
        calendarReady = CalendarTool.hasPermission(context),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) ?: true,
    )

/** Permission snapshot refreshed every ON_RESUME so returning from system settings updates the UI. */
@Composable
private fun rememberProactivePermissionState(): ProactivePermissionState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var state by remember { mutableStateOf(readProactivePermissionState(context)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state = readProactivePermissionState(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return state
}

/** First-run guidance card: guide the owner to grant notification listener / post permission. */
@Composable
private fun PermissionGuideCard(
    listenerReady: Boolean,
    postNotifyReady: Boolean,
    onOpenListenerSettings: () -> Unit,
    onRequestNotify: () -> Unit,
    onOpenRules: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val needsListener = !listenerReady
    val title = if (needsListener) "开启通知使用权，我才能开始留意" else "允许通知，我才能主动弹提醒"
    val body = if (needsListener) {
        "现在我还看不到微信、QQ、学习通的通知。开启后我会安静地记下通知历史，只在发现作业、截止或要紧消息时在这里告诉你。"
    } else {
        "别忘了允许 Vela 发送系统通知；这样你不在页面里时，我也能把重要提醒第一时间推给你。"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                color = colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    onClick = if (needsListener) onOpenListenerSettings else onRequestNotify,
                    shape = RoundedCornerShape(999.dp),
                    color = colors.brandPrimary,
                ) {
                    Text(
                        text = if (needsListener) "去开启" else "允许通知",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onBrandPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
                TextButton(onClick = onOpenRules, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Text("一键全部解锁", style = MaterialTheme.typography.labelMedium, color = colors.accentBlue)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Text("稍后", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                }
            }
        }
    }
}

/**
 * Shared body for the proactive-rule settings: used by the in-page sheet on the Proactive tab and
 * by the independent「主动提醒与通知」settings subpage (no bottom-tab jump, no nested dialogs).
 */
@Composable
internal fun ProactiveRulesContent(
    store: ProactiveStore,
    onTestNotification: (() -> String)? = null,
    quietHours: String = "",
    feedback: ProactiveFeedbackLedger? = null,
    onRunRecon: (() -> Boolean)? = null,
    onOpenMascot: (() -> Unit)? = null,
    onOpenAdShield: (() -> Unit)? = null,
    onOpenNotifyApps: (() -> Unit)? = null,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
    showHeading: Boolean = true,
    /** v0.8: sheet popup from the proactive page is slimmed to quiet hours + SMS switch + rules. */
    compact: Boolean = false,
) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val feedbackEvents by (feedback?.events ?: remember { MutableStateFlow(emptyList<FeedbackEvent>()) })
        .collectAsStateWithLifecycle()
    val mutes = remember(feedbackEvents) {
        feedbackEvents.filter { it.muted }.distinctBy { it.sourceApp to it.conversationKey }
    }
    var adding by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDetail by remember { mutableStateOf("") }
    var newSource by remember { mutableStateOf(SignalSource.NOTIFICATION) }
    var newWebUrl by remember { mutableStateOf("") }
    val permissions = rememberProactivePermissionState()
    val listenerReady = permissions.listenerReady
    val postNotifyReady = permissions.postNotifyReady
    val mediaReady = permissions.mediaReady
    val calendarReady = permissions.calendarReady

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (compact) {
            // v0.8 slimmed sheet (60%+ shorter): quiet-hours row, SMS switch, custom rules + 「+ 新增」.
            // Everything else (permissions, mascot/ad shield, web subscriptions, notify apps) lives
            // on the independent 设置 → 主动提醒与通知 page, so it is not repeated here.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "主动提醒规则",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { adding = !adding }) { Text(if (adding) "收起" else "+ 新增") }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        Toast.makeText(context, "免打扰时段在「我的资料与偏好」里修改", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("免打扰时段", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Text(
                        text = if (quietHours.isBlank()) "未设置，这段时间不打扰"
                        else "${quietHours.trim()} · 这段时间的提醒先收进「已归档」",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
                Text("去修改", style = MaterialTheme.typography.labelMedium, color = colors.accentBlue)
            }
            HorizontalDivider(color = colors.outlineSubtle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("后台看短信", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    Text(
                        text = "只看最近 7 天，不标已读、不消红点；验证码和营销短信会跳过",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
                VelaJellySwitch(
                    checked = snapshot.recon.smsEnabled,
                    onCheckedChange = { checked -> store.updateReconConfig { it.copy(smsEnabled = checked) } },
                    modifier = Modifier.semantics { contentDescription = "后台看短信" },
                )
            }
            HorizontalDivider(color = colors.outlineSubtle)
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
                    // v0.9: 规则保存接 VelaMorphSubmitButton（形变加载 → 打勾 + 粒子，再收起表单）。
                    SaveRuleMorphButton(
                        enabled = newTitle.isNotBlank(),
                        onSave = {
                            store.addRule(newTitle, newSource, newDetail)
                            newTitle = ""
                            newDetail = ""
                        },
                        onFinished = { adding = false },
                    )
                }
            }
            if (snapshot.rules.isEmpty() && !adding) {
                Text(
                    text = "还没有自定义规则，点右上角「+ 新增」加一条。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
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
                                color = colors.textSecondary,
                            )
                            Text(rule.detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        VelaJellySwitch(
                            checked = rule.enabled,
                            onCheckedChange = { store.toggleRule(rule.id, it) },
                            modifier = Modifier.semantics { contentDescription = "启用规则：${rule.title}" },
                        )
                    }
                }
            }
        } else {
            if (showHeading) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "主动提醒规则",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { adding = !adding }) { Text(if (adding) "收起" else "+ 新增") }
                }
            }
            Text(
                text = "Vela 会在本机留意通知、截屏和日程变化；有事会先跟你商量。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (quietHours.isNotBlank()) {
                Text(
                    text = "免打扰时段：${quietHours.trim()}（这段时间的提醒会收进「已归档」；可在「我的资料与偏好」修改）",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            // One-tap「默认权限」: unlock everything Vela needs without walking each row by hand.
            VelaQuickUnlockBlock()
            if (onOpenMascot != null || onOpenAdShield != null) {
                VelaCard(containerColor = colors.bgCanvas) {
                    Text(
                        text = "萌宠与广告拦截",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    if (onOpenMascot != null) {
                        VelaPermissionRow(
                            title = "桌面悬浮萌宠",
                            subtitle = "开关、大小与换肤",
                            ready = true,
                            statusLabel = "去设置",
                            onClick = {
                                onDismiss()
                                onOpenMascot()
                            },
                        )
                    }
                    if (onOpenMascot != null && onOpenAdShield != null) {
                        HorizontalDivider(color = colors.outlineSubtle)
                    }
                    if (onOpenAdShield != null) {
                        VelaPermissionRow(
                            title = "广告拦截盾",
                            subtitle = "自动清理推销通知，误拦可放行",
                            ready = true,
                            statusLabel = "打开",
                            onClick = {
                                onDismiss()
                                onOpenAdShield()
                            },
                        )
                    }
                }
            }
            // v5「后台自主检索与预查」: SMS / announcement direct lookup + secondary-display read-only recon.
            VelaCard(containerColor = colors.bgCanvas) {
                Text(
                    text = "后台先帮你看看",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                Text(
                    text = "只看短信和公开网页，必要时用后台副屏看一眼；不抢当前屏幕。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "开启后台帮看",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    VelaJellySwitch(
                        checked = snapshot.recon.enabled,
                        onCheckedChange = { checked -> store.updateReconConfig { it.copy(enabled = checked) } },
                        modifier = Modifier.semantics { contentDescription = "开启后台帮看" },
                    )
                }
                HorizontalDivider(color = colors.outlineSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("帮你看短信", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                        Text(
                            "只看最近 7 天，不标已读、不消红点；验证码和营销短信会跳过",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                    VelaJellySwitch(
                        checked = snapshot.recon.smsEnabled,
                        onCheckedChange = { checked -> store.updateReconConfig { it.copy(smsEnabled = checked) } },
                        modifier = Modifier.semantics { contentDescription = "后台看短信" },
                    )
                }
                HorizontalDivider(color = colors.outlineSubtle)
                Text(
                    text = "公告网页订阅（${snapshot.recon.webSources.size}/${ReconConfig.MAX_WEB_SOURCES}，只读公开网页）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                snapshot.recon.webSources.forEach { url ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            store.updateReconConfig { config -> config.copy(webSources = config.webSources - url) }
                        }) { Text("移除", color = colors.textSecondary) }
                    }
                }
                val webUrlSafe = WebSnippetPolicy.isSafePublicUrl(newWebUrl)
                OutlinedTextField(
                    value = newWebUrl,
                    onValueChange = { newWebUrl = it.trim().take(300) },
                    label = { Text("添加公告网页链接") },
                    placeholder = { Text("https://jwc.example.edu.cn/notice") },
                    singleLine = true,
                    isError = newWebUrl.isNotBlank() && !webUrlSafe,
                    supportingText = if (newWebUrl.isNotBlank() && !webUrlSafe) {
                        { Text("只支持公开的网页链接（局域网地址会被拦截）") }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val url = newWebUrl.trim()
                            store.updateReconConfig { config ->
                                if (!WebSnippetPolicy.isSafePublicUrl(url) || url in config.webSources ||
                                    config.webSources.size >= ReconConfig.MAX_WEB_SOURCES
                                ) {
                                    config
                                } else {
                                    config.copy(webSources = config.webSources + url)
                                }
                            }
                            newWebUrl = ""
                        },
                        enabled = webUrlSafe &&
                            newWebUrl.trim() !in snapshot.recon.webSources &&
                            snapshot.recon.webSources.size < ReconConfig.MAX_WEB_SOURCES,
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("添加订阅") }
                    Text(
                        text = "只读取标题和正文摘要，不上传，也不会运行网页里的脚本",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalDivider(color = colors.outlineSubtle)
                Text(
                    text = "可以先帮你看一眼的应用",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "只在通知没说清时（比如“发布了新作业 / 点击查看详情”）去后台看一眼；后台副屏没准备好、免打扰、电量低于 20% 或刚查过还在冷却时会自动跳过，不抢你当前屏幕。微信/QQ 默认关闭，免得把原 App 的红点弄消。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                ReconPlanner.KNOWN_RECON_APPS.forEach { (pkg, label) ->
                    val appEnabled = pkg in snapshot.recon.reconApps
                    val offByDefault = pkg != ProactiveSignalPolicy.CHAOXING_PACKAGE
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = if (offByDefault) "$label · 默认关闭" else label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = if (offByDefault) "需要时再打开；默认不碰它的红点" else "可以后台先看一眼，不会标已读",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                        VelaJellySwitch(
                            checked = appEnabled,
                            onCheckedChange = { checked ->
                                store.updateReconConfig { config ->
                                    config.copy(
                                        reconApps = if (checked) config.reconApps + pkg else config.reconApps - pkg,
                                    )
                                }
                            },
                            modifier = Modifier.semantics { contentDescription = "后台先看一眼：$label" },
                        )
                    }
                }
                HorizontalDivider(color = colors.outlineSubtle)
                Button(
                    onClick = {
                        val started = onRunRecon?.invoke() ?: false
                        Toast.makeText(
                            context,
                            if (started) "已开始帮你看：短信和公告网页" else "先开启「后台帮看」总开关",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("现在帮我看一次") }
            }
            VelaCard(containerColor = colors.bgCanvas) {
                Text(
                    text = "权限与运行状态",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                VelaPermissionRow(
                    title = "通知使用权",
                    subtitle = "记下你允许的应用通知，遇到重要提醒告诉你",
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
                    subtitle = "",
                    ready = postNotifyReady,
                    statusLabel = if (postNotifyReady) "发测试通知" else "去开启",
                    onClick = {
                        if (postNotifyReady) {
                            val outcome = onTestNotification?.invoke() ?: "no_handler"
                            Toast.makeText(context, testNotificationOutcomeMessage(outcome), Toast.LENGTH_SHORT).show()
                            if (testNotificationFailureNeedsSettings(outcome)) openAppNotificationSettings(context)
                        } else if (Build.VERSION.SDK_INT >= 33) {
                            requestRuntimePermissions(context, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFY_PERMISSION)
                        }
                    },
                )
                HorizontalDivider(color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "截屏识别（读取新截图）",
                    subtitle = "在本机识别截图里的截止时间、报名和链接",
                    ready = mediaReady,
                    statusLabel = if (mediaReady) "已授权" else "去授权",
                    onClick = { requestRuntimePermissions(context, screenshotPermissions(), REQUEST_MEDIA_PERMISSION) },
                )
                HorizontalDivider(color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "日历读写",
                    subtitle = "把截止时间写进日历，并在临近时提醒",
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
                HorizontalDivider(color = colors.outlineSubtle)
                VelaPermissionRow(
                    title = "后台运行（电池优化 / 自启动）",
                    subtitle = "防止锁屏后断掉提醒和定时帮看",
                    ready = permissions.batteryUnrestricted,
                    statusLabel = if (permissions.batteryUnrestricted) "已允许" else "去设置",
                    onClick = {
                        if (permissions.batteryUnrestricted) {
                            Toast.makeText(context, "已不受电池优化限制", Toast.LENGTH_SHORT).show()
                        } else {
                            requestIgnoreBatteryOptimization(context)
                        }
                    },
                )
            }
            if (feedback != null) {
                Text(
                    text = "提醒偏好",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "长按主动消息选「以后少提醒这类」后会记在这里，随时可以恢复。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                VelaCard(containerColor = colors.bgCanvas) {
                    if (mutes.isEmpty()) {
                        Text(
                            text = "还没有设置过「少提醒」；长按主动消息气泡就能选。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    mutes.forEachIndexed { index, event ->
                        if (index > 0) HorizontalDivider(color = colors.outlineSubtle)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = event.label.ifBlank {
                                        event.conversationKey.ifBlank { event.sourceApp }
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (event.conversationKey.isBlank()) {
                                        "整个应用 · 少提醒" + event.sourceApp.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                                    } else {
                                        "这个会话 · 少提醒"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                            TextButton(onClick = { feedback.restoreMute(event.sourceApp, event.conversationKey) }) {
                                Text("恢复", color = colors.accentBlue)
                            }
                        }
                    }
                }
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
                    // v0.9: 规则保存接 VelaMorphSubmitButton（形变加载 → 打勾 + 粒子，再收起表单）。
                    SaveRuleMorphButton(
                        enabled = newTitle.isNotBlank(),
                        onSave = {
                            store.addRule(newTitle, newSource, newDetail)
                            newTitle = ""
                            newDetail = ""
                        },
                        onFinished = { adding = false },
                    )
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
                                color = colors.textSecondary,
                            )
                            Text(rule.detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        VelaJellySwitch(
                            checked = rule.enabled,
                            onCheckedChange = { store.toggleRule(rule.id, it) },
                            modifier = Modifier.semantics { contentDescription = "启用规则：${rule.title}" },
                        )
                    }
                }
            }

            if (onOpenNotifyApps != null) {
                Text(
                    text = "应用权限",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                VelaCard(containerColor = colors.bgCanvas) {
                    Text(
                        text = "在应用权限中心按应用选择「无限制 / 需要询问 / 只监听消息 / 禁止」；微信与支付类已默认保护。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Button(
                        onClick = {
                            onDismiss()
                            onOpenNotifyApps()
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("管理全部应用权限") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProactiveRulesSheet(
    store: ProactiveStore,
    onTestNotification: (() -> String)? = null,
    onDismiss: () -> Unit,
    quietHours: String = "",
    feedback: ProactiveFeedbackLedger? = null,
    onRunRecon: (() -> Boolean)? = null,
    onOpenMascot: (() -> Unit)? = null,
    onOpenAdShield: (() -> Unit)? = null,
    onOpenNotifyApps: (() -> Unit)? = null,
) {
    val colors = VelaThemeTokens.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        ProactiveRulesContent(
            store = store,
            onTestNotification = onTestNotification,
            quietHours = quietHours,
            feedback = feedback,
            onRunRecon = onRunRecon,
            onOpenMascot = onOpenMascot,
            onOpenAdShield = onOpenAdShield,
            onOpenNotifyApps = onOpenNotifyApps,
            onDismiss = onDismiss,
            compact = true,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProactiveLedgerSheet(logs: List<ProactiveActionLog>, onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Vela 替你做过的事", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "按时间记下每次为什么提醒你、你做了什么决定、最后办成没有，随时都能翻。",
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
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** v0.9: 保存规则接 VelaMorphSubmitButton — 点击后形变加载 → 打勾 + 粒子，再交回给上层收起表单。 */
@Composable
private fun SaveRuleMorphButton(
    enabled: Boolean,
    onSave: () -> Unit,
    onFinished: () -> Unit,
) {
    var phase by remember { mutableStateOf(VelaSubmitPhase.IDLE) }
    LaunchedEffect(phase) {
        if (phase == VelaSubmitPhase.SUCCESS) {
            delay(700L)
            phase = VelaSubmitPhase.IDLE
            onFinished()
        }
    }
    VelaMorphSubmitButton(
        label = "保存并启用规则",
        phase = phase,
        onClick = {
            if (enabled && phase == VelaSubmitPhase.IDLE) {
                onSave()
                phase = VelaSubmitPhase.SUCCESS
            }
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        successLabel = "规则已启用",
    )
}

/** v0.9: 分组小标题（`+` 弹层内用，16dp 对齐 VelaGlassPopoverItem 文本）。 */
@Composable
private fun PopoverGroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = VelaThemeTokens.colors.textSecondary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
    )
}

/** v0.9: `+` → 执行通道三选一（副屏不打扰 / 主屏执行 / 关闭操控），放在 VelaExpandablePill 内容区。 */
@Composable
private fun ChannelChoiceRow(
    label: String,
    hint: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.accentBlueContainer else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.accentBlue else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.accentBlue,
            )
        }
    }
}

/**
 * v0.9「整理已处理消息」: 归档是安全操作（单点 + VelaMorphSubmitButton 形变成功反馈）；
 * 清空已归档是危险操作（VelaHoldConfirmButton 按住 1.5s 确认，不再弹二次确认弹窗）。
 */
@Composable
private fun ArchiveCleanupSheet(
    archivableCount: Int,
    archivedCount: Int,
    onArchive: () -> Unit,
    onClearArchived: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    var archivable by remember { mutableIntStateOf(archivableCount) }
    var archived by remember { mutableIntStateOf(archivedCount) }
    var archivePhase by remember { mutableStateOf(VelaSubmitPhase.IDLE) }
    LaunchedEffect(archivePhase) {
        if (archivePhase == VelaSubmitPhase.SUCCESS) {
            delay(1200L)
            archivePhase = VelaSubmitPhase.IDLE
        }
    }
    VelaFormSheet(
        title = "整理已处理消息",
        confirmLabel = "完成",
        onDismiss = onDismiss,
        onConfirm = onDismiss,
        cancelLabel = "关闭",
    ) {
        Text(
            text = "处理完的提醒收进「已归档」，不再占着「全部」。\n可归档 $archivable 条 · 已归档 $archived 条",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        if (archivable > 0 || archivePhase == VelaSubmitPhase.SUCCESS) {
            VelaMorphSubmitButton(
                label = "归档已处理 $archivable 条",
                phase = archivePhase,
                onClick = {
                    if (archivePhase == VelaSubmitPhase.IDLE && archivable > 0) {
                        val moved = archivable
                        onArchive()
                        archivable = 0
                        archived += moved
                        archivePhase = VelaSubmitPhase.SUCCESS
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = archivable > 0,
                successLabel = "已归档",
            )
        }
        if (archived > 0) {
            HorizontalDivider(color = colors.outlineSubtle)
            Text(
                text = "清空已归档的 $archived 条后无法恢复；按住下面按钮 1.5 秒才会清空，松手即取消。",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
            )
            VelaHoldConfirmButton(
                label = "按住清空已归档的 $archived 条",
                holdingLabel = "继续按住清空…",
                onConfirmed = onClearArchived,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (archivable == 0 && archived == 0 && archivePhase == VelaSubmitPhase.IDLE) {
            Text(
                text = "现在没有需要整理的已处理消息。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
    }
}

/** v0.9: 删除单条消息改用长按确认按钮，替代旧的二次确认 ActionSheet。 */
@Composable
private fun DeleteMessageSheet(
    preview: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    VelaFormSheet(
        title = "删除这条消息",
        confirmLabel = "完成",
        onDismiss = onDismiss,
        onConfirm = onDismiss,
        cancelLabel = "保留",
    ) {
        Text(
            text = preview.trim().take(120),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        VelaHoldConfirmButton(
            label = "按住删除这条消息",
            holdingLabel = "继续按住删除…",
            onConfirmed = onConfirm,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = "按住 1.5 秒才会删除，松手即取消；删除后无法恢复。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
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
private const val UPCOMING_WINDOW_MS = 48L * 60L * 60L * 1000L

private fun screenshotPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** Opens the per-app notification settings; false when neither notification nor app details opens. */
private fun openAppNotificationSettings(context: Context): Boolean =
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }.isSuccess || runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
        )
    }.isSuccess

/**
 * One-tap battery-optimization allow dialog when the ROM supports it; falls back to the battery
 * optimization list (and finally per-app details for 自启动 on aggressive ROMs).
 */
private fun requestIgnoreBatteryOptimization(context: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
    val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    val opened = runCatching { context.startActivity(direct) }.isSuccess ||
        runCatching { context.startActivity(list) }.isSuccess ||
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
            )
        }.isSuccess
    Toast.makeText(
        context,
        if (opened) "在电池优化里选「不优化 / 允许后台高耗电」，再把自启动设为允许"
        else "无法自动打开，请在系统设置里搜索「电池优化 / 自启动」",
        Toast.LENGTH_LONG,
    ).show()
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

private val INTERNAL_SOURCE_LABELS = setOf("权限", "提醒偏好", "委托盯梢", "系统日历")

private fun dayLabel(timestamp: Long): String =
    SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date(timestamp))

private fun clockLabel(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun formatShortTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))


/** Highlights deadline / pickup code / location spans inside the raw notification excerpt. */
private fun highlightDryGoods(excerpt: DryGoodsExcerpt, highlightColor: Color): AnnotatedString {
    val spans = excerpt.highlights.filter { it.start in 0 until it.end && it.end <= excerpt.rawText.length }
    if (spans.isEmpty()) return AnnotatedString(excerpt.rawText)
    return buildAnnotatedString {
        var cursor = 0
        spans.forEach { span ->
            if (span.start > cursor) append(excerpt.rawText.substring(cursor, span.start))
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = highlightColor)) {
                append(excerpt.rawText.substring(span.start, span.end))
            }
            cursor = span.end
        }
        if (cursor < excerpt.rawText.length) append(excerpt.rawText.substring(cursor))
    }
}

/** 去掉标点与空白后的小写文本，用来判断卡片正文和干货摘录是不是同一句话。 */
private fun normalizedForCompare(text: String): String =
    text.filter { it.isLetterOrDigit() }.lowercase()

/**
 * v0.9: 卡片正文（L4）去掉与上方粗体标题重复的「标题」前缀。
 * 例：headline = "关于图书馆闭馆的通知"，原文 = "「关于图书馆闭馆的通知」核心摘要：……"
 * → "核心摘要：……"；若剥完为空则保留原文。
 */
internal fun proactiveBubbleBody(headline: String, text: String): String {
    val raw = text.trim()
    val cleanHeadline = headline.trim()
    if (cleanHeadline.isNotBlank() && raw.startsWith("「$cleanHeadline」")) {
        return raw.removePrefix("「$cleanHeadline」").trimStart('：', ':', '，', ',', ' ', '　').ifBlank { raw }
    }
    return raw
}

/** v0.9: 正文与干货摘录去除标点空白后完全相同 → 不再重复渲染干货块。 */
internal fun proactiveBodyDuplicatesDryGoods(body: String, dryGoodsRaw: String?): Boolean {
    if (dryGoodsRaw == null || body.isBlank() || dryGoodsRaw.isBlank()) return false
    return normalizedForCompare(body) == normalizedForCompare(dryGoodsRaw)
}

/**
 * v0.8: compact dry-goods block inside a proactive card — sender + raw wording with highlighted
 * key items, an honest「原通知未展开正文」badge for folded notices, optional recon result, and
 * the「副屏看一眼」shortcut (never offered for WeChat / finance apps).
 */
@Composable
private fun DryGoodsBlock(
    excerpt: DryGoodsExcerpt,
    reconSummary: String,
    reconSteps: Int,
    onSecondaryPeek: (() -> Unit)?,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "原始通知" + if (excerpt.sender.isNotBlank()) " · ${excerpt.sender}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (excerpt.folded) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.warning.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "原通知未展开正文",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                text = highlightDryGoods(excerpt, colors.accentBlue),
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                color = colors.textPrimary,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
            if (reconSteps > 0 && reconSummary.isNotBlank()) {
                Text(
                    text = "副屏看到：${reconSummary.replace('\n', ' ').trim().take(140)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (excerpt.folded && onSecondaryPeek != null) {
                Surface(
                    onClick = onSecondaryPeek,
                    shape = RoundedCornerShape(999.dp),
                    color = colors.accentBlueContainer,
                    border = BorderStroke(1.dp, colors.accentBlue.copy(alpha = 0.35f)),
                    modifier = Modifier.semantics {
                        contentDescription = "用副屏帮我看一眼这条通知的正文，不抢当前屏幕"
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AgentGlyph("display", color = colors.accentBlue, modifier = Modifier.size(13.dp))
                        Text(
                            text = "副屏看一眼",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accentBlue,
                        )
                    }
                }
            }
        }
    }
}
