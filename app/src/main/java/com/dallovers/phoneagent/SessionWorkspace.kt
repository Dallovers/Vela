package com.dallovers.phoneagent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import com.dallovers.phoneagent.ui.chat.ExecutionTraceCard
import com.dallovers.phoneagent.ui.chat.ExecutionTraceSummary
import com.dallovers.phoneagent.ui.components.ComposerAttachmentStrip
import com.dallovers.phoneagent.ui.components.ComposerAttachPill
import com.dallovers.phoneagent.ui.components.DeepSeekAccountSheet
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGlassPopover
import com.dallovers.phoneagent.ui.components.VelaGlassPopoverItem
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaHoldConfirmButton
import com.dallovers.phoneagent.ui.components.VelaJellySwitch
import com.dallovers.phoneagent.ui.components.VelaLiquidGlassSurface
import com.dallovers.phoneagent.ui.components.VelaMorphSubmitButton
import com.dallovers.phoneagent.ui.components.VelaSubmitPhase
import com.dallovers.phoneagent.ui.components.GlobalAutonomyPill
import com.dallovers.phoneagent.ui.components.ThinkingStatusRow
import com.dallovers.phoneagent.ui.components.VelaBrandMark
import com.dallovers.phoneagent.ui.demo.SetupChecklistStatus
import com.dallovers.phoneagent.ui.demo.VelaQuickSetupCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.SessionWorkspace(
    controller: AgentController,
    state: AgentState,
    settings: ModelSettings,
    onModel: () -> Unit,
    onPhone: () -> Unit,
    detail: Int,
    onDetail: (Int) -> Unit,
    onWorkspace: () -> Unit,
    onFiles: (String) -> Unit,
    preferredSecondary: Boolean = false,
    secondaryAvailable: Boolean = false,
    onToggleSecondary: () -> Unit = {},
    setupChecklist: SetupChecklistStatus? = null,
    onOpenMemory: () -> Unit = {},
    onOpenDemoStudio: () -> Unit = {},
) {
    val session = state.sessions.firstOrNull { it.id == state.selectedSessionId }
    val question = session?.question
    var draft by rememberSaveable(session?.id, question?.id) { mutableStateOf(controller.loadDraft(session?.id, question?.id)) }
    var editing by remember(session?.id) { mutableStateOf<SessionTask?>(null) }
    var deleting by remember(session?.id) { mutableStateOf(false) }
    var extras by remember { mutableStateOf(false) }
    var composing by remember(session?.id) { mutableStateOf(false) }
    var replaceCurrent by remember(session?.id) { mutableStateOf(true) }
    val mode = session?.mode ?: ConversationMode.CHAT
    val workspaceId = session?.workspaceId ?: state.activeWorkspaceId
    val workspaceName = state.workspaces.firstOrNull { it.id == workspaceId }?.name ?: "工作区"
    if (session?.fileChatDirectory != null) {
        val colors = VelaThemeTokens.colors
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "当前为旧版文件夹对话（$workspaceName）",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    onClick = {
                        if (session.messages.isEmpty() && session.tasks.isEmpty()) controller.deleteSession(session.id)
                        controller.selectSession(null)
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceElevated,
                ) {
                    Text(
                        text = "退出回普通对话",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentBlue,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
    var attachments by remember(session?.id, workspaceId) { mutableStateOf(controller.loadAttachmentDraft(session?.id, workspaceId)) }
    var addSheet by remember(session?.id, workspaceId) { mutableStateOf(false) }
    var importing by remember(session?.id, workspaceId) { mutableStateOf(false) }
    val visibleFiles = if (question == null) attachments else emptyList()
    var useScreen by rememberSaveable(session?.id, workspaceId, visibleFiles.isEmpty()) { mutableStateOf(false) }
    var attachmentPicker by remember(session?.id, workspaceId) { mutableStateOf(false) }
    var previewFile by remember(session?.id) { mutableStateOf<TextAttachment?>(null) }
    var saveReply by remember(session?.id) { mutableStateOf<ConversationMessage?>(null) }
    var showDeepSeek by remember { mutableStateOf(false) }
    val deepSeekContext = LocalContext.current
    val deepSeekBridge = remember(deepSeekContext) { (deepSeekContext.applicationContext as? AgentApplication)?.deepSeekAccount }
    val deepSeekState = deepSeekBridge?.state?.collectAsStateWithLifecycle()
    val deepSeekSignedIn = deepSeekState?.value?.signedIn == true
    var exportText by remember { mutableStateOf("") }
    var organizing by remember(session?.id) { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var extrasAnchorHeight by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val popGap = with(density) { 6.dp.roundToPx() }
    FloatingToastHost(message = toast, onDismiss = { toast = null })
    val speech = rememberReplySpeech(session?.id)
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val owner = "${session?.id ?: "new"}:$workspaceId:${question?.id.orEmpty()}"
    val voice = rememberVoiceInput(owner, onText = {
        draft = listOf(draft.trimEnd(), it).filter { part -> part.isNotBlank() }.joinToString(" ")
        controller.saveDraft(session?.id, question?.id, draft)
    }, onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }, onEvent = controller::voiceEvent)
    val listening = voice.recorder.active
    key(session?.id, workspaceId) {
        ComposerPicker(controller, workspaceId, addSheet, { addSheet = false }, attachments, {
            controller.saveAttachmentDraft(session?.id, workspaceId, it); attachments = it
        }, { attachmentPicker = true }, { extras = true }, { voice.start() }, { importing = it },
            { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }, question == null && session?.archived != true)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) {
            val ok = runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(exportText.toByteArray(Charsets.UTF_8)) } ?: error("无法写入") }.isSuccess
            if (ok) toast = "对话已导出" else Toast.makeText(context, "导出失败，请换一个保存位置", Toast.LENGTH_SHORT).show()
        }
        exportText = ""
    }
    val scope = rememberCoroutineScope()
    var exportingEvidence by remember(session?.id) { mutableStateOf(false) }
    val exportEvidence = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val sessionId = session?.id
        if (uri != null && sessionId != null) scope.launch {
            exportingEvidence = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val bundle = controller.evidenceBundle(sessionId)
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bundle.bytes) } ?: error("无法写入")
                    bundle
                }
            }.onSuccess { bundle ->
                val size = bundle.bytes.size
                val amount = if (size < 1024) "$size B" else "${size / 1024} KB"
                toast = if (bundle.omitted > 0) "证据包已导出（$amount，省略 ${bundle.omitted} 项）" else "证据包已导出（$amount）"
                if (bundle.omitted > 0) Toast.makeText(context, "已省略 ${bundle.omitted} 项，详见包内 README", Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(context, "证据包导出失败：${it.message ?: "请换个保存位置"}", Toast.LENGTH_LONG).show()
            }
            exportingEvidence = false
        }
    }
    if (attachmentPicker) AttachmentPickerSheet(controller, workspaceId, settings.model, attachments, onDismiss = { attachmentPicker = false }, onDone = {
        attachments = it; controller.saveAttachmentDraft(session?.id, workspaceId, it); attachmentPicker = false
    })
    previewFile?.let { AttachmentPreview(it, controller.media, onDismiss = { previewFile = null }) }
    if (session != null) saveReply?.let { SaveReplyFileDialog(controller, session, it, onDismiss = { saveReply = null }) }
    val list = rememberLazyListState()
    val messages = session?.conversationMessages().orEmpty()
    LaunchedEffect(session?.id, messages.size, question?.id, state.streamingSessionId) {
        if (messages.isNotEmpty()) list.animateScrollToItem(if (question != null || state.streamingSessionId == session?.id) messages.size else messages.lastIndex)
    }
    if (session == null) {
        val colors = VelaThemeTokens.colors
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = colors.surfaceCard,
                        shadowElevation = if (colors.isDark) 0.dp else 2.dp,
                        border = BorderStroke(1.dp, colors.outlineSubtle),
                        modifier = Modifier.size(88.dp),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.foundation.Canvas(modifier = Modifier.size(56.dp)) {
                                val w = size.width
                                val h = size.height
                                drawRoundRect(
                                    color = colors.surfaceElevated,
                                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.24f, h * 0.10f),
                                    size = androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.80f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f),
                                )
                                drawRoundRect(
                                    color = colors.brandPrimary,
                                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.24f, h * 0.10f),
                                    size = androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.80f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.5f),
                                )
                                drawRoundRect(
                                    color = colors.accentBlueContainer,
                                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.44f, h * 0.26f),
                                    size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.22f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                                )
                                drawRoundRect(
                                    color = colors.accentBlue,
                                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.44f, h * 0.26f),
                                    size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.22f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f),
                                )
                                drawRoundRect(
                                    color = colors.surfaceCard,
                                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.56f),
                                    size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.22f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                                )
                                drawRoundRect(
                                    color = colors.brandPrimary,
                                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.56f),
                                    size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.22f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f),
                                )
                                drawCircle(
                                    color = colors.accentBlue,
                                    radius = w * 0.06f,
                                    center = androidx.compose.ui.geometry.Offset(w * 0.80f, h * 0.14f),
                                )
                            }
                        }
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val greeting = when (LocalTime.now().hour) { in 5..10 -> "早上好"; in 11..13 -> "中午好"; in 14..17 -> "下午好"; else -> "晚上好" }
                        Text(greeting, style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
                        Text("想做什么，直接说。", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    }
                }
                if (setupChecklist != null && !setupChecklist.allReady) {
                    VelaQuickSetupCard(
                        checklist = setupChecklist,
                        onOpenModels = onModel,
                        onOpenControl = onPhone,
                        onOpenMemory = onOpenMemory,
                        onOpenDemoStudio = onOpenDemoStudio,
                    )
                }
                if (mode == ConversationMode.CHAT) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Suggestion("帮我写写", "把想法整理成文字", "spark", "帮我写一段文字，先问我写给谁、想表达什么。", Modifier.weight(1f)) { draft = it; controller.saveDraft(null, null, it) }
                        Suggestion("一起想想", "理清思路与选择", "chat", "我有件事想和你商量，先听我说。", Modifier.weight(1f)) { draft = it; controller.saveDraft(null, null, it) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Suggestion("学点东西", "把复杂问题讲明白", "file", "我想学点东西，先问问我对什么感兴趣。", Modifier.weight(1f)) { draft = it; controller.saveDraft(null, null, it) }
                        Suggestion("安排一下", "一起规划接下来的事", "bell", "帮我安排接下来的事情，先问我有哪些事和时间限制。", Modifier.weight(1f)) { draft = it; controller.saveDraft(null, null, it) }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Suggestion("看看屏幕", "读懂当前页面内容", "phone", "观察当前页面，用中文告诉我上面有什么，先不要点击。", Modifier.weight(1f)) { draft = it; controller.saveDraft(null, null, it) }
                        Suggestion("手机操控与副屏", "后台副屏与权限体检", "display", "phone", Modifier.weight(1f)) { onPhone() }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Suggestion("帮我找找", "查找页面或课件信息", "search", "看看当前页面有什么可以搜索的内容，先问我想找什么。", Modifier.weight(1f)) { draft = it; controller.saveDraft(null, null, it) }
                        Suggestion("演示台", "核心能力快速演练", "play", "demo", Modifier.weight(1f)) { onOpenDemoStudio() }
                    }
                }
                TextButton(onClick = { showDeepSeek = true }) {
                    Text(
                        text = if (deepSeekSignedIn) "DeepSeek 账号 · 已登录" else "使用 DeepSeek 账号",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (deepSeekSignedIn) colors.textSecondary else colors.accentBlue,
                    )
                }
            }
        }
    } else {
        val activeRunningTask = remember(session.tasks, messages) {
            session.tasks.firstOrNull { t ->
                t.status == TaskStatus.RUNNING &&
                    ExecutionTraceSummary.shouldShow(t) &&
                    messages.none { m -> m.role == "assistant" && m.taskId == t.id }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(messages, key = { it.id }) { message ->
                val user = message.role == "user"
                val task = session.tasks.firstOrNull { it.id == message.taskId }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (user) Surface(
                        shape = RoundedCornerShape(20.dp, 6.dp, 20.dp, 20.dp),
                        color = VelaThemeTokens.colors.userBubble,
                        modifier = Modifier.widthIn(max = 560.dp),
                    ) {
                        Text(
                            message.text,
                            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = VelaThemeTokens.colors.onUserBubble,
                        )
                    }
                    else {
                        if (task != null && ExecutionTraceSummary.shouldShow(task)) {
                            ExecutionTraceCard(
                                task = task,
                                preferSecondary = preferredSecondary || "副屏" in session.title || "副屏" in task.title,
                                secondaryActive = secondaryAvailable,
                                onPreviewAttachment = { previewFile = it },
                            )
                        }
                        if (task != null) {
                            val elapsedLabel = ExecutionTraceSummary.elapsedLabel(task)
                            val traceSteps = remember(task.id, task.progress) {
                                task.progress.takeLast(6).map { step ->
                                    ExecutionTraceSummary.friendlyActionLabel(step.action) +
                                        if (step.intent.isNotBlank()) " · ${step.intent.take(36)}" else ""
                                }
                            }
                            ThinkingStatusRow(
                                active = false,
                                finishedElapsedLabel = elapsedLabel,
                                steps = traceSteps,
                            )
                        }
                        MessageBody(message.text)
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("助手回复", message.text))
                                toast = "已复制"
                            }) { Text("复制", style = MaterialTheme.typography.labelMedium) }
                            TextButton(onClick = { runCatching {
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message.text), "分享回复"))
                            } }) { Text("分享", style = MaterialTheme.typography.labelMedium) }
                            TextButton(onClick = { speech.toggle(message.id, message.text) }) {
                                Text(if (speech.speakingId == message.id) "停止朗读" else "朗读", style = MaterialTheme.typography.labelMedium)
                            }
                            run {
                                var messageMenu by remember(message.id) { mutableStateOf(false) }
                                var menuAnchorHeight by remember(message.id) { mutableStateOf(0) }
                                val canBranch = !state.running && mode == ConversationMode.CHAT
                                Box(Modifier.onSizeChanged { menuAnchorHeight = it.height }) {
                                    TextButton(onClick = { messageMenu = true }) { Text("更多", style = MaterialTheme.typography.labelMedium) }
                                    VelaGlassPopover(
                                        expanded = messageMenu,
                                        onDismissRequest = { messageMenu = false },
                                        alignment = Alignment.BottomStart,
                                        offset = IntOffset(0, -(menuAnchorHeight + popGap)),
                                        minWidth = 176.dp,
                                    ) {
                                        if (canBranch) VelaGlassPopoverItem(label = "从这里继续", onClick = {
                                            messageMenu = false; speech.stop(); controller.branchReply(session.id, message.id, false, settings)
                                        })
                                        VelaGlassPopoverItem(label = "保存为文件", onClick = { messageMenu = false; saveReply = message })
                                        if (canBranch) VelaGlassPopoverItem(label = "重新回答", onClick = {
                                            messageMenu = false; speech.stop(); controller.branchReply(session.id, message.id, true, settings)
                                        })
                                    }
                                }
                            }
                        }
                    }
                    if (user && !task?.attachments.isNullOrEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
                        task?.attachments.orEmpty().forEach { file -> TextButton(onClick = { previewFile = file }) { Text(file.name) } }
                    }
                    if (user && task?.status == TaskStatus.TODO && session.status == SessionStatus.RUNNING)
                        Text("排队中", style = MaterialTheme.typography.labelSmall, color = VelaThemeTokens.colors.textSecondary)
                }
            }
            if (activeRunningTask != null) item(key = "running-trace-${activeRunningTask.id}") {
                ExecutionTraceCard(
                    task = activeRunningTask,
                    preferSecondary = preferredSecondary,
                    secondaryActive = secondaryAvailable,
                    onPreviewAttachment = { previewFile = it },
                    initiallyExpanded = true,
                )
            }
            if (state.streamingSessionId == session.id) item(key = "stream") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val streamingSteps = remember(session.tasks, state.streamingSessionId) {
                        session.tasks.lastOrNull { it.status == TaskStatus.RUNNING }?.progress?.takeLast(6)?.map { step ->
                            ExecutionTraceSummary.friendlyActionLabel(step.action) +
                                if (step.intent.isNotBlank()) " · ${step.intent.take(36)}" else ""
                        }.orEmpty()
                    }
                    ThinkingStatusRow(active = true, steps = streamingSteps)
                    if (state.streamingText.isNotBlank()) {
                        MessageBody(state.streamingText)
                    }
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            question?.let { pending -> item(key = pending.id) {
                val qColors = VelaThemeTokens.colors
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = qColors.surfaceCard,
                    border = BorderStroke(1.dp, qColors.outlineSubtle),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("等你回答", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = qColors.accentBlue)
                        Text(pending.prompt, style = MaterialTheme.typography.titleMedium, color = qColors.textPrimary)
                        Text(pending.reason, style = MaterialTheme.typography.bodyMedium, color = qColors.textSecondary)
                        pending.options.forEach { option -> OutlinedButton(onClick = {
                            focus.clearFocus(); controller.answerQuestion(session.id, pending.id, option)
                        }, modifier = Modifier.fillMaxWidth()) { Text(option) } }
                        Text("也可以在下面直接回复。", style = MaterialTheme.typography.bodySmall, color = qColors.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { controller.dismissQuestion(session.id, pending.id, "暂停") }) { Text("稍后再说", color = qColors.textSecondary) }
                            TextButton(onClick = { controller.dismissQuestion(session.id, pending.id, "跳过") }) { Text("跳过", color = qColors.textSecondary) }
                        }
                    }
                }
            } }
            if (session.notice.isNotBlank()) item(key = "notice") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(session.notice, style = MaterialTheme.typography.bodyMedium, color = VelaThemeTokens.colors.textSecondary)
                    if (mode == ConversationMode.PHONE && !state.connected) TextButton(onClick = onPhone) { Text("打开手机操控") }
                    else if (settings.endpoint.isBlank() || settings.model.isBlank() || (settings.apiKey.isBlank() && !deepSeekSignedIn)) TextButton(onClick = onModel) { Text("设置模型") }
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (session?.archived == true) Text("这个对话已归档。移出归档后可以继续聊天。", style = MaterialTheme.typography.bodySmall)

        state.pendingFileWrite?.let { pendingWrite ->
            val colors = VelaThemeTokens.colors
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.surfaceCard,
                border = BorderStroke(
                    1.dp,
                    if (pendingWrite.isPhoneStorage) colors.warning.copy(alpha = 0.65f) else colors.accentBlue.copy(alpha = 0.4f),
                ),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (pendingWrite.isPhoneStorage) "请求${pendingWrite.operation}（手机存储）" else "请求${pendingWrite.operation}（我的文件）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${pendingWrite.bytes} B",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceElevated,
                    ) {
                        Text(
                            text = pendingWrite.path,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.brandPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    if (pendingWrite.preview.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.bgCanvas,
                        ) {
                            Text(
                                text = pendingWrite.preview,
                                style = MaterialTheme.typography.bodySmall,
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
                            onClick = { controller.resolveFileWrite(pendingWrite.id, approved = false) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("拒绝")
                        }
                        Button(
                            onClick = { controller.resolveFileWrite(pendingWrite.id, approved = true) },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("确认写入", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        state.pendingMemoryCandidates.firstOrNull()?.let { candidate ->
            val colors = VelaThemeTokens.colors
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.surfaceCard,
                border = BorderStroke(1.dp, colors.outlineSubtle),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val badge = if (state.pendingMemoryCandidates.size > 1) {
                            "记住这条偏好？(1/${state.pendingMemoryCandidates.size})"
                        } else {
                            "记住这条偏好？"
                        }
                        Text(badge, style = MaterialTheme.typography.labelSmall, color = colors.accentBlue, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = ChatMemorySuggestions.formatLabel(candidate),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = { controller.dismissMemoryCandidate(candidate) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("忽略", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                    }
                    Button(
                        onClick = { controller.acceptMemoryCandidate(candidate) },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary,
                        ),
                    ) {
                        Text("记住", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (session != null && session.tasks.isNotEmpty() && (mode == ConversationMode.PHONE || session.status in setOf(SessionStatus.PAUSED, SessionStatus.FAILED, SessionStatus.READY))) {
            Surface(onClick = { focus.clearFocus(); onDetail(0) }, shape = RoundedCornerShape(16.dp), color = VelaThemeTokens.colors.surfaceElevated) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AgentGlyph(if (session.status == SessionStatus.COMPLETED) "check" else "phone")
                    Column(Modifier.weight(1f)) {
                        Text(session.status.label(), style = MaterialTheme.typography.labelLarge)
                        Text(if (mode == ConversationMode.CHAT) "${messages.size} 条消息" else "${session.tasks.count { it.status == TaskStatus.COMPLETED }} / ${session.tasks.size} 已完成", style = MaterialTheme.typography.labelSmall,
                            color = VelaThemeTokens.colors.textSecondary)
                    }
                    if (session.status == SessionStatus.RUNNING) TextButton(onClick = { controller.stop("已暂停") }) { Text("暂停") }
                    else if (!session.archived && question == null && session.tasks.any { it.status in setOf(TaskStatus.TODO, TaskStatus.PAUSED) })
                        TextButton(onClick = { focus.clearFocus(); controller.runSession(session.id, settings) }, enabled = !state.running) { Text("继续") }
                    else Text("查看", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        val composerColors = VelaThemeTokens.colors
        VelaLiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            shadowElevation = 14.dp,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (visibleFiles.isNotEmpty()) {
                    ComposerAttachmentStrip(
                        attachments = visibleFiles,
                        controller = controller,
                        onRemove = { file ->
                            attachments = attachments - file
                            controller.saveAttachmentDraft(session?.id, workspaceId, attachments)
                        },
                        onPreview = { previewFile = it },
                        labelPrefix = "随消息发送",
                    )
                    if (session == null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CompactChoicePill("结合手机操作", selected = useScreen) { useScreen = !useScreen }
                        }
                    }
                }
                if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())

                // Input Field Row
                if (listening) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(voice.recorder.phase + " · ${voice.recorder.elapsedSeconds} 秒", style = MaterialTheme.typography.labelSmall, color = composerColors.accentBlue)
                        Text(voice.recorder.transcript.ifBlank { "说完点右侧结束，文字可以再改" }, maxLines = 5, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    }
                } else {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it; controller.saveDraft(session?.id, question?.id, it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 30.dp)
                            .padding(vertical = 4.dp)
                            .onFocusChanged { composing = it.isFocused }
                            .semantics { contentDescription = if (question != null) "回复助手的问题" else "消息" },
                        maxLines = 6,
                        cursorBrush = SolidColor(composerColors.brandPrimary),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = composerColors.textPrimary),
                        decorationBox = { inner ->
                            if (draft.isEmpty()) {
                                Text(
                                    text = if (question != null) "直接回复…" else "给 Vela 发消息…",
                                    color = composerColors.textSecondary.copy(alpha = 0.72f),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                            inner()
                        },
                    )
                }

                // Bottom Action Row: 附件 / 语义胶囊（自适应分享宽度，不被语音按钮裁切） / 更多 / 发送或语音
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                    ComposerAttachPill(
                        listening = listening,
                        enabled = !importing && session?.archived != true,
                        onClick = {
                            if (listening) voice.recorder.cancel()
                            else if (!importing && question == null && session?.archived != true) { focus.clearFocus(); addSheet = true }
                            else extras = true
                        },
                    )

                    // v0.9: 「全局权限」与「副屏」两个胶囊按权重分享剩余宽度；窄屏/中屏时文字
                    // 在胶囊内自动省略，不再被右侧语音/发送按钮挤出屏幕裁掉半截。
                    GlobalAutonomyPill(modifier = Modifier.weight(1f))

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Surface(
                            onClick = onToggleSecondary,
                            shape = RoundedCornerShape(999.dp),
                            color = if (preferredSecondary) composerColors.accentBlueContainer else composerColors.surfaceElevated,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AgentGlyph(
                                    "display",
                                    color = if (preferredSecondary) composerColors.onAccentBlueContainer else composerColors.textSecondary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = when {
                                        preferredSecondary && secondaryAvailable -> "副屏 · 就绪"
                                        preferredSecondary -> "副屏 · 开"
                                        else -> "副屏 · 关"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (preferredSecondary) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (preferredSecondary) composerColors.onAccentBlueContainer else composerColors.textSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (session != null) {
                        val canArchive = session.status != SessionStatus.RUNNING && question == null
                        Box(Modifier.onSizeChanged { extrasAnchorHeight = it.height }) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable { extras = true }
                                    .semantics { contentDescription = "更多" },
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentGlyph("more", color = composerColors.textSecondary, modifier = Modifier.size(17.dp))
                            }
                            VelaGlassPopover(
                                expanded = extras,
                                onDismissRequest = { extras = false },
                                alignment = Alignment.BottomEnd,
                                offset = IntOffset(0, -(extrasAnchorHeight + popGap)),
                                minWidth = 220.dp,
                            ) {
                                VelaGlassPopoverItem(label = workspaceName, onClick = { extras = false; onFiles(workspaceId) })
                                VelaGlassPopoverItem(label = "手机操控", onClick = { extras = false; onPhone() })
                                VelaGlassPopoverItem(label = if (mode == ConversationMode.CHAT) "对话详情" else "查看进度", onClick = { extras = false; focus.clearFocus(); onDetail(0) })
                                VelaGlassPopoverItem(label = "记住的信息", onClick = { extras = false; focus.clearFocus(); onDetail(1) })
                                VelaGlassPopoverItem(label = if (deepSeekSignedIn) "DeepSeek 账号（已登录）" else "DeepSeek 账号", onClick = { extras = false; showDeepSeek = true })
                                VelaGlassPopoverItem(label = "命名与整理", onClick = { extras = false; organizing = true }, showDividerBelow = true)
                                VelaGlassPopoverItem(label = "导出对话", onClick = { extras = false; exportText = session.exportMarkdown(); export.launch("对话-${session.id.take(8)}.md") })
                                VelaGlassPopoverItem(label = if (exportingEvidence) "正在打包证据包…" else "导出证据包", onClick = {
                                    if (!exportingEvidence) {
                                        extras = false
                                        runCatching { controller.evidenceFileName(session.id) }
                                            .onSuccess { exportEvidence.launch(it) }
                                            .onFailure { Toast.makeText(context, it.message ?: "无法打包", Toast.LENGTH_LONG).show() }
                                    }
                                })
                                if (canArchive) VelaGlassPopoverItem(label = if (session.archived) "移出归档" else "归档对话", onClick = { extras = false; controller.archiveSession(session.id, !session.archived) })
                                if (session.status != SessionStatus.RUNNING) VelaGlassPopoverItem(label = "删除对话", destructive = true, onClick = { extras = false; deleting = true })
                            }
                        }
                    }

                    }

                    if (listening) {
                        Surface(
                            onClick = { voice.recorder.stop() },
                            enabled = voice.recorder.phase == "正在听…",
                            shape = CircleShape,
                            color = composerColors.danger,
                            modifier = Modifier.size(38.dp).semantics { contentDescription = "结束听写" },
                        ) {
                            Box(contentAlignment = Alignment.Center) { AgentGlyph("stop", color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp)) }
                        }
                    } else if (state.running && session?.status == SessionStatus.RUNNING && draft.isBlank() && visibleFiles.isEmpty()) {
                        Surface(
                            onClick = { controller.stop("已暂停") },
                            shape = CircleShape,
                            color = composerColors.surfaceElevated,
                            modifier = Modifier.size(38.dp).semantics { contentDescription = "停止" },
                        ) {
                            Box(contentAlignment = Alignment.Center) { AgentGlyph("stop", color = composerColors.danger, modifier = Modifier.size(18.dp)) }
                        }
                    } else if (draft.isBlank() && visibleFiles.isEmpty()) {
                        Surface(
                            onClick = { focus.clearFocus(); voice.start() },
                            enabled = !importing && session?.archived != true,
                            shape = CircleShape,
                            color = composerColors.brandPrimary,
                            modifier = Modifier.size(38.dp).semantics { contentDescription = "语音输入" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AgentGlyph(
                                    "mic",
                                    color = composerColors.onBrandPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        Surface(
                            onClick = {
                                focus.clearFocus()
                                val oldId = session?.id
                                val oldQuestion = question?.id
                                val resolvedMode = if (session == null) {
                                    if (useScreen) ConversationMode.PHONE else ConversationMode.CHAT
                                } else {
                                    mode
                                }
                                if (controller.sendMessage(draft.ifBlank { "请看看这些附件，概括主要内容。" }, settings, replaceCurrent = replaceCurrent && session?.status in setOf(SessionStatus.RUNNING, SessionStatus.PAUSED, SessionStatus.FAILED), mode = resolvedMode, attachments = visibleFiles)) {
                                    controller.saveDraft(oldId, oldQuestion, ""); draft = ""
                                    if (oldQuestion == null) { controller.saveAttachmentDraft(oldId, workspaceId, emptyList()); attachments = emptyList() }
                                }
                            },
                            enabled = !importing && draft.length <= 4000 && session?.archived != true,
                            shape = CircleShape,
                            color = composerColors.brandPrimary,
                            modifier = Modifier.size(38.dp).semantics { contentDescription = "发送" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AgentGlyph(
                                    "send",
                                    color = composerColors.onBrandPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (draft.length > 4000) Text("这条消息太长了，最多 4000 字。", color = composerColors.danger, style = MaterialTheme.typography.labelSmall)
                else if (question == null && draft.isNotBlank() && session?.status in setOf(SessionStatus.RUNNING, SessionStatus.PAUSED, SessionStatus.FAILED)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactChoicePill("改做这件事", selected = replaceCurrent) { replaceCurrent = true }
                        CompactChoicePill("做完再处理", selected = !replaceCurrent) { replaceCurrent = false }
                    }
                }
            }
        }
    }
    if (showDeepSeek) DeepSeekAccountSheet { showDeepSeek = false }
    if (detail >= 0 && session != null) ModalBottomSheet(onDismissRequest = { onDetail(-1) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), modifier = Modifier.fillMaxHeight(.92f)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Text(session.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            PrimaryTabRow(selectedTabIndex = detail, containerColor = MaterialTheme.colorScheme.surface) {
                listOf(if (mode == ConversationMode.CHAT) "消息记录" else "进度", "记住的信息", "文件").forEachIndexed { index, title -> Tab(selected = index == detail, onClick = { onDetail(index) }, text = { Text(title) }) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when(detail) {
            2 -> {
                Text("此对话保存的文件", style = MaterialTheme.typography.titleMedium)
                if (session.savedFiles.isEmpty()) Text("还没有保存文件。可在回复的“更多”中选择“保存为文件”。")
                session.savedFiles.forEach { file ->
                    OutlinedButton(onClick = { onDetail(-1); onFiles(workspaceId) }, modifier = Modifier.fillMaxWidth()) { Text(file.name) }
                }
                TextButton(onClick = { onDetail(-1); onFiles(workspaceId) }) { Text("打开我的文件") }
                HorizontalDivider()
                OutlinedButton(
                    onClick = {
                        runCatching { controller.evidenceFileName(session.id) }
                            .onSuccess { exportEvidence.launch(it) }
                            .onFailure { Toast.makeText(context, it.message ?: "无法打包", Toast.LENGTH_LONG).show() }
                    },
                    enabled = !exportingEvidence,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (exportingEvidence) "正在打包证据包…" else "导出完整任务证据包 (.zip)") }
            }
            0 -> {
                Text(if (mode == ConversationMode.CHAT) "对话中的请求" else "接下来要做的事", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (mode == ConversationMode.CHAT) "查看每条请求的状态；从回复的“更多”中可以创建分支。" else "可以修改还没开始的步骤，正在做的不会受影响。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                session.tasks.forEachIndexed { index, task ->
                    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${index + 1}. ${task.title}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(task.status.label(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (task.stepsTaken > 0) {
                                Text("已记录 ${task.stepsTaken} 步，继续时从当前页面核对", style = MaterialTheme.typography.bodySmall)
                                task.progress.takeLast(4).forEach { step -> Text("${step.sequence}. ${step.intent.ifBlank { step.action }} · ${when(step.phase) { "prepared" -> "结果待核对"; "submitted" -> "已提交，需核对结果"; else -> "未执行" }}", style = MaterialTheme.typography.bodySmall) }
                            }
                            if (!state.running && task.status in setOf(TaskStatus.TODO, TaskStatus.PAUSED)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(onClick = { onDetail(-1); editing = task }) { Text("编辑") }
                                    TextButton(onClick = { controller.changeTask(session.id, task.id, -1) }, enabled = index > 0) { Text("上移") }
                                    TextButton(onClick = { controller.changeTask(session.id, task.id, 1) }, enabled = index < session.tasks.lastIndex) { Text("下移") }
                                }
                            }
                        }
                    }
                }
            }
            1 -> {
                var memory by rememberSaveable(session.id, session.summary) { mutableStateOf(session.summary) }
                Text("记住的信息", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("这里保存你明确提供的事实与偏好，仅用于当前会话。模型观察显示在每一步的结果中。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(memory, { memory = it }, label = { Text("需要记住的事") }, minLines = 5,
                    enabled = !state.running, modifier = Modifier.fillMaxWidth())
                // v0.9: 保存接形变提交按钮；清空记忆是危险操作 —— 长按 1.5s 确认。
                MorphSaveButton(
                    label = "保存",
                    successLabel = "已保存",
                    enabled = !state.running,
                    onSave = { focus.clearFocus(); controller.updateContext(session.id, memory) },
                    modifier = Modifier.fillMaxWidth(),
                )
                VelaHoldConfirmButton(
                    label = "按住清空记忆",
                    holdingLabel = "继续按住清空…",
                    onConfirmed = { memory = ""; controller.updateContext(session.id, "") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.running,
                )
                HorizontalDivider()
                TextButton(onClick = { onDetail(-1); deleting = true }, enabled = !state.running) { Text("删除对话") }
            }
                }
            }
        }
    }
    if (organizing && session != null) {
        var name by rememberSaveable(session.id) { mutableStateOf(session.title) }
        var folder by rememberSaveable(session.id) { mutableStateOf(session.folder) }
        var pinned by rememberSaveable(session.id) { mutableStateOf(session.pinned) }
        VelaFormSheet(
            title = "命名与整理",
            confirmLabel = "保存",
            onDismiss = { organizing = false },
            onConfirm = {
                controller.organizeSession(session.id, name, folder, pinned)
                organizing = false
            },
            confirmEnabled = name.isNotBlank(),
        ) {
            VelaGroupedField(value = name, onValueChange = { name = it.take(80) }, placeholder = "给这个对话起个名字", label = "对话名称")
            VelaGroupedField(value = folder, onValueChange = { folder = it.take(30) }, placeholder = "留空则不分类", label = "文件夹")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("置顶", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = VelaThemeTokens.colors.textPrimary)
                VelaJellySwitch(pinned, { pinned = it })
            }
        }
    }
    editing?.let { task ->
        var text by rememberSaveable(task.id) { mutableStateOf(task.title) }
        VelaFormSheet(
            title = "修改这一步",
            confirmLabel = "保存修改",
            onDismiss = { editing = null },
            onConfirm = {
                controller.editTask(session!!.id, task.id, text)
                editing = null
            },
            confirmEnabled = text.isNotBlank(),
        ) {
            VelaGroupedField(value = text, onValueChange = { text = it }, placeholder = "想做什么", label = "这一项要做什么", singleLine = false, minLines = 3, maxLines = 6)
            // v0.9: 删除这一步是危险操作 —— 按住 1.5s 确认，不再是一次点击就删。
            VelaHoldConfirmButton(
                label = "按住删除这一步",
                holdingLabel = "继续按住删除这一步…",
                onConfirmed = { controller.changeTask(session!!.id, task.id, 0); editing = null },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (deleting && session != null) {
        // v0.9: 删除对话改为长按确认（VelaHoldConfirmButton），替代旧的二次确认 ActionSheet。
        VelaFormSheet(
            title = "删除这个对话",
            confirmLabel = "完成",
            onDismiss = { deleting = false },
            onConfirm = { deleting = false },
            cancelLabel = "保留",
        ) {
            Text(
                text = "「${session.title.take(40)}」的消息、步骤和记住的信息都会删除。",
                style = MaterialTheme.typography.bodySmall,
                color = VelaThemeTokens.colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            VelaHoldConfirmButton(
                label = "按住删除对话",
                holdingLabel = "继续按住删除对话…",
                onConfirmed = {
                    controller.deleteSession(session.id)
                    deleting = false
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "按住 1.5 秒才会删除，松手即取消；删除后无法恢复。",
                style = MaterialTheme.typography.labelSmall,
                color = VelaThemeTokens.colors.textSecondary,
            )
        }
    }
}

/** v0.9: 形变保存按钮（点击 → 圆转圈 → 打勾 + 粒子 → 复位），用于记住的信息等表单保存。 */
@Composable
private fun MorphSaveButton(
    label: String,
    successLabel: String,
    enabled: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var phase by remember { mutableStateOf(VelaSubmitPhase.IDLE) }
    LaunchedEffect(phase) {
        if (phase == VelaSubmitPhase.SUCCESS) {
            delay(750L)
            phase = VelaSubmitPhase.IDLE
        }
    }
    VelaMorphSubmitButton(
        label = label,
        phase = phase,
        onClick = {
            if (enabled && phase == VelaSubmitPhase.IDLE) {
                onSave()
                phase = VelaSubmitPhase.SUCCESS
            }
        },
        modifier = modifier,
        enabled = enabled,
        successLabel = successLabel,
        height = 44.dp,
    )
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

@Composable
private fun CompactChoicePill(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) colors.brandPrimary else colors.surfaceElevated,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineSubtle),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.onBrandPrimary else colors.textSecondary,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun Suggestion(title: String, subtitle: String, glyph: String, prompt: String, modifier: Modifier, onPick: (String) -> Unit) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = { onPick(prompt) },
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
        shadowElevation = if (colors.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                modifier = Modifier.size(32.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AgentGlyph(glyph, color = colors.brandPrimary, modifier = Modifier.size(16.dp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
