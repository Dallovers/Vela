package com.dallovers.phoneagent

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.view.Display
import com.dallovers.phoneagent.autonomy.LlmMemoryLearner
import com.dallovers.phoneagent.autonomy.MemoryCandidate
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.ShortTermMemoryStore
import com.dallovers.phoneagent.autonomy.applyCandidate
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryPromptContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException

data class AgentState(
    val connected: Boolean = false,
    val running: Boolean = false,
    val status: String = "请先开启操作服务",
    val logs: List<String> = emptyList(),
    val screenshot: Bitmap? = null,
    val step: Int = 0,
    val sessions: List<TaskSession> = emptyList(),
    val selectedSessionId: String? = null,
    val streamingText: String = "",
    val streamingSessionId: String? = null,
    val workspaces: List<WorkspaceInfo> = listOf(WorkspaceInfo(WorkspacePaths.DEFAULT, "本机工作区")),
    val activeWorkspaceId: String = WorkspacePaths.DEFAULT,
    val overlayStatus: String = "没有等你回答的问题",
    val questionNavigation: Int = 0,
    val secondaryPracticeStatus: String = "",
    val pendingMemoryCandidates: List<MemoryCandidate> = emptyList(),
    val pendingFileWrite: PendingFileWrite? = null,
)

internal fun AgentState.pendingPhoneQuestion(): TaskSession? = sessions.firstOrNull {
    it.mode == ConversationMode.PHONE && it.status == SessionStatus.NEEDS_USER && it.question != null
}

class AgentController(
    context: Context,
    private val preferredChannelProvider: () -> ExecutionChannel = { ExecutionChannel.MAIN_SCREEN },
    private val secondaryEngine: SecondaryDisplayEngine? = null,
    private val ownerMemoryProvider: () -> OwnerMemoryProfile = { OwnerMemoryProfile() },
    private val ownerMemoryStore: OwnerMemoryStore? = null,
    private val llmMemoryLearner: LlmMemoryLearner? = null,
    private val shortTermMemoryStore: ShortTermMemoryStore? = null,
    private val safetyDecisionTracker: com.dallovers.phoneagent.autonomy.SafetyDecisionTracker? = null,
    private val dshTokenProvider: () -> String? = { null },
) {
    private val appContext = context.applicationContext
    private val settingsStore = SettingsStore(context)
    private val drafts = context.getSharedPreferences("conversation_drafts", Context.MODE_PRIVATE)
    private val sessionRepository = SessionRepository(context)
    private val workspaceStore = WorkspaceStore(context)
    private val notifications = AgentNotifications(context)
    private val journal = RunJournal(java.io.File(context.filesDir, "run_logs"))
    internal val media = DeviceAttachments(appContext)
    private val modelClient = ModelClient(media::dataUrl, dshTokenProvider)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val restoredSessions = sessionRepository.load()
    init {
        if (sessionRepository.loadError == null) runCatching {
            val keptDocuments = restoredSessions.flatMap { it.tasks }.flatMap { it.attachments }.map { it.document }.filter(String::isNotEmpty).toMutableSet()
            val kept = restoredSessions.flatMap { it.tasks }.flatMap { it.attachments }.flatMap { it.pages }.toMutableSet()
            drafts.all.filterKeys { it.startsWith("files:") }.values.forEach { value ->
                AttachmentCodec.decode(org.json.JSONArray(value as String)).forEach { kept.addAll(it.pages); if (it.document.isNotEmpty()) keptDocuments.add(it.document) }
            }
            media.prune(kept, keptDocuments)
        }
    }
    private val mutableState = MutableStateFlow(AgentState(sessions = restoredSessions, workspaces = workspaceStore.list(), activeWorkspaceId = workspaceStore.current(),
        selectedSessionId = (restoredSessions.firstOrNull { it.question != null }
            ?: restoredSessions.lastOrNull { !it.archived && (it.fileChatDirectory == null || it.messages.isNotEmpty() || it.tasks.isNotEmpty()) })?.id,
        status = sessionRepository.loadError ?: "请先开启操作服务"))
    val state = mutableState.asStateFlow()
    private var service: PhoneAccessibilityService? = null
    private var operation: Job? = null
    private var generation = 0L
    private var answerResume: Job? = null
    @Volatile
    private var activeExecutionDisplayId: Int = Display.DEFAULT_DISPLAY
    private var activeSessionId: String? = null

    private var trackedQuestionId: String? = null
    private var notificationUrgent: Boolean? = null
    private var questionWindowEvent: String? = null
    private var reminderJob: Job? = null
    private val returnToChatAfterPhone = mutableSetOf<String>()
    private var pendingPhoneHandoff: Pair<String, ModelSettings>? = null
    private data class DeferredAfterProtectedTask(
        val request: String,
        val context: String,
        val forceChannel: ExecutionChannel?,
        val enqueuedAtMs: Long,
        val onCompleted: (ProactivePhoneOutcome) -> Unit,
    )
    @Volatile
    private var deferredAfterProtectedTask: DeferredAfterProtectedTask? = null
    private var deferredDispatchJob: Job? = null
    /** 界面是否在前台。只有前台且正看着这条会话时才不打扰。 */
    private var foreground = false
    /** 应用内通知开关，默认开。关掉后两类通知都不发，系统权限本身不动。 */
    private var notificationsOn = settingsStore.notificationsEnabled()

    private data class PendingSafetyConfirmation(
        val sessionId: String,
        val taskId: String,
        val questionId: String,
        val fingerprint: String,
        val hardBlock: Boolean,
        val appName: String = "",
        val actionKind: com.dallovers.phoneagent.autonomy.ActionKind = com.dallovers.phoneagent.autonomy.ActionKind.OTHER,
    )
    private var pendingSafetyConfirmation: PendingSafetyConfirmation? = null
    private val oneShotSafetyApprovals = mutableMapOf<String, MutableSet<String>>()
    private var pendingFileWriteDeferred: CompletableDeferred<Boolean>? = null
    private var pendingFileWriteId: String? = null

    init {
        journal.record("process_started", count = restoredSessions.count { it.status == SessionStatus.PAUSED })
        trackPendingQuestion()
    }
    /** 由 Activity 的 onResume / onPause 同步；回到前台顺手收掉上次留下的完成通知。 */
    fun setForeground(visible: Boolean) {
        foreground = visible
        if (visible) notifications.clearCompleted()
    }
    fun notificationsEnabled(): Boolean = notificationsOn
    /** 关掉时把已经挂着的通知一起收掉，不留一条点不动的旧提醒。 */
    fun setNotificationsEnabled(enabled: Boolean) {
        notificationsOn = enabled
        runCatching { settingsStore.setNotificationsEnabled(enabled) }.onFailure { status(it.message ?: "通知设置保存失败") }
        if (!enabled) notifications.clearAll()
        journal.record("notification_setting", phase = if (enabled) "enabled" else "disabled")
    }
    fun exportRunLogs(): String = journal.export()
    fun evidenceFileName(sessionId: String): String {
        val session = state.value.sessions.firstOrNull { it.id == sessionId } ?: error("没有找到这个对话")
        return EvidenceBundle.fileName(session.title, session.id, System.currentTimeMillis())
    }
    /** 在 IO 线程调用：打包不碰截图、不碰密钥，只读已落盘的会话与运行日志。 */
    internal fun evidenceBundle(sessionId: String): BundleExport {
        val session = state.value.sessions.firstOrNull { it.id == sessionId } ?: error("没有找到这个对话")
        return EvidenceBundle.export(session, journal.export(), settingsStore.modelName(), System.currentTimeMillis())
    }
    fun recentRunLogs(): List<String> = journal.export().lineSequence().filter(String::isNotBlank).toList().takeLast(60).mapNotNull { line ->
        runCatching { org.json.JSONObject(line).let { row ->
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(row.getLong("time")))
            "$time  ${row.getString("event")}  ${row.optString("action")} ${row.optString("phase")} ${row.optString("package")}".trim()
        } }.getOrNull()
    }
    fun runLogSize(): Long = journal.size()
    fun runLogError(): String? = journal.error
    internal fun voiceEvent(event: String, count: Int) {
        require(event in setOf("voice_started", "voice_cancelled", "voice_decoded", "voice_failed"))
        scope.launch(Dispatchers.IO) { journal.record(event, action = "sensevoice", count = count) }
    }
    private fun trackPendingQuestion() {
        val pending = state.value.pendingPhoneQuestion()
        val id = pending?.question?.id
        if (trackedQuestionId == id) return
        trackedQuestionId = id
        questionWindowEvent = null
        notificationUrgent = null
        reminderJob?.cancel()
        if (pending == null) {
            notifications.clearQuestion()
            overlayStatus("没有等你回答的问题")
            return
        }
        overlayStatus(if (state.value.connected) "正在显示等你回答的问题" else "Vela 操作服务还没连上，问题已为你保留")
        reminderJob = scope.launch {
            delay(1500)
            if (trackedQuestionId == id) postQuestionReminder(pending,
                urgent = questionWindowEvent !in setOf("overlay_shown", "overlay_collapsed"))
        }
    }

    private fun postQuestionReminder(session: TaskSession, urgent: Boolean, force: Boolean = false) {
        if (!notificationsOn) {
            journal.record("question_notification", session.id, session.question?.taskId.orEmpty(), phase = "disabled")
            return
        }
        if (!force && (notificationUrgent == urgent || notificationUrgent == true)) return
        val result = notifications.showQuestion(session.id, urgent)
        notificationUrgent = urgent
        journal.record("question_notification", session.id, session.question?.taskId.orEmpty(),
            action = if (urgent) "fallback" else "normal", phase = result)
    }

    internal fun questionWindowStatus(session: TaskSession, message: String, event: String) {
        if (session.question?.id != trackedQuestionId || questionWindowEvent == event) return
        questionWindowEvent = event
        journal.record(event, session.id, session.question?.taskId.orEmpty())
        overlayStatus(message)
        if (event in setOf("overlay_failed", "overlay_not_visible")) postQuestionReminder(session, urgent = true)
    }

    internal fun overlayStatus(message: String) {
        mutableState.update { it.copy(overlayStatus = message) }
    }

    fun refreshQuestionOverlay() {
        service?.refreshQuestionControl()
        state.value.pendingPhoneQuestion()?.let { postQuestionReminder(it, urgent = questionWindowEvent !in
            setOf("overlay_shown", "overlay_collapsed"), force = true) }
    }

    fun openQuestionSession(id: String) {
        if (state.value.sessions.any { it.id == id && it.question != null }) {
            mutableState.update { it.copy(selectedSessionId = id, questionNavigation = it.questionNavigation + 1) }
        }
    }

    fun loadSettings(): ModelSettings = settingsStore.load()
    fun workspaceFiles(id: String) = workspaceStore.files(id)
    private fun fileTools(session: TaskSession, task: SessionTask): FileTools {
        val documents = (session.tasks.filter { it.status == TaskStatus.COMPLETED } + task)
            .flatMap { it.attachments }.filter { it.document.isNotEmpty() }.associateBy { it.name }.values.toList()
        return buildFileTools(
            workspaceId = session.workspaceId,
            fileChatDirectory = session.fileChatDirectory,
            confirmWrite = { pending -> requestFileWriteApproval(session.id, task.id, pending) },
            documents = documents,
        )
    }

    /**
     * The same file-tool surface the main chat uses (list_directory / read_text / read_file /
     * write_text / edit_text over workspace/ and phone/ storage), exposed to the Proactive Chat
     * page which has no TaskSession. Writes go through the in-chat confirm card via
     * [requestFileWriteApproval] and surface on [AgentState.pendingFileWrite].
     */
    internal fun buildProactiveFileTools(
        onApprovalRequested: (PendingFileWrite) -> Unit = {},
        workspaceId: String = state.value.activeWorkspaceId,
    ): FileTools = buildFileTools(
        workspaceId = workspaceId,
        fileChatDirectory = null,
        confirmWrite = { pending ->
            onApprovalRequested(pending)
            requestFileWriteApproval(PROACTIVE_CHAT_SESSION_ID, PROACTIVE_CHAT_TASK_ID, pending)
        },
        documents = emptyList(),
    )

    private fun buildFileTools(
        workspaceId: String,
        fileChatDirectory: String?,
        confirmWrite: suspend (PendingFileWrite) -> Boolean,
        documents: List<TextAttachment>,
    ): FileTools {
        val reader = DocumentReader(appContext, media)
        val readDocument = reader::read
        val onWorkspaceWritten: (String) -> Unit = { relativePath ->
            runCatching {
                UserUploadedFilesRegistry(java.io.File(appContext.filesDir, "vela_user_uploads.json"))
                    .add(workspaceId, relativePath)
            }
        }
        val base: FileTools = if (fileChatDirectory != null) {
            WorkspaceFileTools(
                files = workspaceFiles(workspaceId),
                directory = fileChatDirectory,
                readDocument = readDocument,
                displayPrefix = fileChatDirectory,
                isPhoneStorage = false,
                confirmWrite = confirmWrite,
                onWritten = onWorkspaceWritten,
                profileProvider = ownerMemoryProvider,
            )
        } else {
            val storage = PhoneStorage(appContext)
            val shared = if (android.os.Environment.isExternalStorageManager()) storage.volumes().associate { volume ->
                volume.id to {
                    val folder = PhoneFolder(volume.id, "")
                    val root = storage.root(folder)
                    WorkspaceFileTools(
                        files = WorkspaceFiles(root, "") {
                            check(storage.root(folder) == root) { "存储位置已变化" }
                        },
                        directory = "",
                        readDocument = readDocument,
                        displayPrefix = "phone/${volume.id}",
                        isPhoneStorage = true,
                        confirmWrite = confirmWrite,
                        profileProvider = ownerMemoryProvider,
                    )
                }
            } else emptyMap()
            ConversationFileTools(
                workspace = {
                    WorkspaceFileTools(
                        files = workspaceFiles(workspaceId),
                        directory = "",
                        readDocument = readDocument,
                        displayPrefix = "workspace",
                        isPhoneStorage = false,
                        confirmWrite = confirmWrite,
                        onWritten = onWorkspaceWritten,
                        profileProvider = ownerMemoryProvider,
                    )
                },
                shared = shared,
            )
        }
        return if (documents.isEmpty()) base else AttachedDocumentTools(base, documents, media, reader)
    }

    private suspend fun requestFileWriteApproval(sessionId: String, taskId: String, pending: PendingFileWrite): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main.immediate) {
            pendingFileWriteDeferred?.complete(false)
            pendingFileWriteDeferred = deferred
            pendingFileWriteId = pending.id
            mutableState.update { it.copy(pendingFileWrite = pending, status = "等待确认${pending.operation}：${pending.path}") }
        }
        journal.record("file_write_confirm", sessionId, taskId, action = pending.operation, phase = if (pending.isPhoneStorage) "phone" else "workspace")
        return try {
            val approved = deferred.await()
            journal.record(
                if (approved) "file_write_approved" else "file_write_rejected",
                sessionId,
                taskId,
                action = pending.operation,
                phase = if (pending.isPhoneStorage) "phone" else "workspace",
            )
            approved
        } finally {
            withContext(Dispatchers.Main.immediate) {
                if (pendingFileWriteId == pending.id) {
                    pendingFileWriteDeferred = null
                    pendingFileWriteId = null
                    mutableState.update { it.copy(pendingFileWrite = null) }
                }
            }
        }
    }

    fun resolveFileWrite(id: String, approved: Boolean) {
        if (pendingFileWriteId != id) return
        val deferred = pendingFileWriteDeferred
        pendingFileWriteDeferred = null
        pendingFileWriteId = null
        mutableState.update {
            it.copy(
                pendingFileWrite = null,
                status = if (approved) "已批准写入文件，正在保存" else "已拒绝写入文件",
            )
        }
        deferred?.complete(approved)
    }

    internal fun openPhoneFolder(folder: PhoneFolder) {
        val info = workspaceStore.openFolder(folder)
        mutableState.update { it.copy(workspaces = workspaceStore.list(), activeWorkspaceId = info.id) }
    }
    fun chooseWorkspace(id: String) {
        workspaceStore.choose(id)
        mutableState.update { it.copy(activeWorkspaceId = id) }
    }
    fun createWorkspace(name: String): Result<Unit> = runCatching {
        val info = workspaceStore.create(name)
        mutableState.update { it.copy(workspaces = workspaceStore.list(), activeWorkspaceId = info.id) }
    }
    fun renameWorkspace(id: String, name: String): Result<Unit> = runCatching {
        workspaceStore.rename(id, name)
        mutableState.update { it.copy(workspaces = workspaceStore.list()) }
    }
    fun deleteWorkspace(id: String): Result<File?> = runCatching {
        val bound = state.value.sessions.count { it.workspaceId == id }
        require(bound == 0) { "还有 $bound 个对话在这个工作区里，先删除这些对话再移除" }
        val kept = workspaceStore.remove(id)
        mutableState.update { it.copy(workspaces = workspaceStore.list(), activeWorkspaceId = workspaceStore.current()) }
        kept
    }
    suspend fun readAttachments(workspaceId: String, names: List<String>): List<TextAttachment> = withContext(Dispatchers.IO) {
        require(names.size <= TextAttachment.MAX_FILES) { "最多选择 4 个附件" }
        val files = workspaceFiles(workspaceId)
        val items = names.map { name ->
            val text = runCatching { files.read(name) }.getOrNull()?.takeIf { it.toByteArray(Charsets.UTF_8).size <= TextAttachment.MAX_BYTES }
            if (text != null) TextAttachment.snapshot(workspaceId, name, text)
            else media.import(android.net.Uri.fromFile(files.existingFile(name)), workspaceId, name.substringAfterLast('/')).copy(name = name)
        }
        TextAttachment.validateBatch(items, workspaceId)
        items
    }
    fun loadAttachmentDraft(sessionId: String?, workspaceId: String): List<TextAttachment> = runCatching {
        val rows = org.json.JSONArray(drafts.getString("files:${sessionId ?: "new"}:$workspaceId", "[]"))
        AttachmentCodec.decode(rows).also { TextAttachment.validateBatch(it, workspaceId) }
    }.getOrDefault(emptyList())
    fun saveAttachmentDraft(sessionId: String?, workspaceId: String, items: List<TextAttachment>) {
        TextAttachment.validateBatch(items, workspaceId)
        val key = "files:${sessionId ?: "new"}:$workspaceId"
        drafts.edit().apply { if (items.isEmpty()) remove(key) else putString(key, AttachmentCodec.encode(items).toString()) }.apply()
    }
    fun startFileChat(workspaceId: String, directory: String) {
        check(sessionRepository.loadError == null) { "会话记录无法写入" }
        if (directory.isNotEmpty()) validateRelativePath(directory)
        val workspace = state.value.workspaces.first { it.id == workspaceId }
        val label = directory.substringAfterLast('/').ifBlank { workspace.name }
        val session = TaskSession(title = "询问 $label".take(80), goal = "", tasks = emptyList(),
            mode = ConversationMode.CHAT, workspaceId = workspaceId, fileChatDirectory = directory)
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
    }

    suspend fun referenceFile(workspaceId: String, name: String) {
        check(sessionRepository.loadError == null) { "会话记录无法写入" }
        val items = readAttachments(workspaceId, listOf(name))
        val session = TaskSession(title = "关于 $name".take(80), goal = "", tasks = emptyList(), mode = ConversationMode.CHAT, workspaceId = workspaceId)
        persistSessions(state.value.sessions + session)
        saveAttachmentDraft(session.id, workspaceId, items)
        selectSession(session.id)
    }
    suspend fun saveReplyFile(sessionId: String, messageId: String, partIndex: Int, name: String) {
        check(sessionRepository.loadError == null) { "会话记录无法写入" }
        val session = state.value.sessions.first { it.id == sessionId }
        val message = session.conversationMessages().first { it.id == messageId && it.role == "assistant" }
        val text = ReplyFiles.parts(message.text).getOrNull(partIndex)?.text ?: error("没有找到这段内容")
        WorkspaceNames.validate(name)
        val path = childPath(session.fileChatDirectory.orEmpty(), name)
        withContext(Dispatchers.IO) { workspaceFiles(session.workspaceId).save(path, text, create = true) }
        val record = SavedReplyFile(path, TextAttachment.hash(text), messageId)
        updateSession(sessionId) { it.copy(savedFiles = it.savedFiles + record) }
    }
    fun modelProfiles() = runCatching { settingsStore.profiles() }.onFailure { status("已保存的模型配置无法读取，原数据已保留") }.getOrDefault(emptyList())
    fun saveModelProfile(name: String, settings: ModelSettings): Boolean = runCatching {
        check(!state.value.running) { "请等当前回复结束后再切换模型" }
        settings.validate(); settingsStore.saveProfile(name, settings)
    }.onFailure { status(it.message ?: "保存失败") }.isSuccess
    fun removeModelProfile(id: String) { if (!state.value.running) runCatching { settingsStore.removeProfile(id) }.onFailure { status("删除配置失败，原数据已保留") } }
    fun appearance() = settingsStore.appearance()
    fun setAppearance(value: String) = settingsStore.setAppearance(value)

    fun setConversationMode(id: String, mode: ConversationMode) {
        if (state.value.running) return
        updateSession(id) { if (it.canChangeMode()) it.copy(mode = mode) else it }
    }

    fun organizeSession(id: String, title: String, folder: String, pinned: Boolean) {
        if (title.isBlank()) return
        updateSession(id) { it.copy(title = title.trim().take(80), folder = folder.trim().take(30), pinned = pinned) }
    }

    fun branchReply(sessionId: String, messageId: String, retry: Boolean, settings: ModelSettings) {
        if (state.value.running || sessionRepository.loadError != null) return
        val original = state.value.sessions.firstOrNull { it.id == sessionId } ?: return
        val branch = runCatching { original.chatBranch(messageId, retry) }.getOrElse { status(it.message ?: "无法创建分支"); return }
        persistSessions(state.value.sessions + branch)
        selectSession(branch.id)
        if (retry) runSession(branch.id, settings)
    }

    fun loadDraft(sessionId: String?, questionId: String? = null): String =
        drafts.getString("${sessionId ?: "new"}:${questionId.orEmpty()}", "").orEmpty()

    fun saveDraft(sessionId: String?, questionId: String?, text: String) {
        val key = "${sessionId ?: "new"}:${questionId.orEmpty()}"
        drafts.edit().apply { if (text.isEmpty()) remove(key) else putString(key, text.take(4000)) }.apply()
    }

    fun sendMessage(text: String, settings: ModelSettings, replaceCurrent: Boolean = false, mode: ConversationMode = ConversationMode.PHONE, attachments: List<TextAttachment> = emptyList()): Boolean {
        if (text.isBlank() || text.length > 4000 || sessionRepository.loadError != null) return false
        val selected = state.value.sessions.firstOrNull { it.id == state.value.selectedSessionId }
        if (selected?.archived == true) return false
        val workspaceId = selected?.workspaceId ?: state.value.activeWorkspaceId
        if (runCatching { TextAttachment.validateBatch(attachments, workspaceId) }.isFailure) return false
        if (attachments.isNotEmpty() && selected?.question != null) return false
        if (selected?.question != null) return answerQuestion(selected.id, selected.question.id, text)
        val learner = llmMemoryLearner
        if (learner != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val profile = ownerMemoryProvider()
                    val extraction = learner.extract(text, profile)
                    extraction.shortTermMemories.forEach { item ->
                        shortTermMemoryStore?.add(item)
                    }
                    if (extraction.candidates.isNotEmpty()) {
                        mutableState.update { current ->
                            current.copy(
                                pendingMemoryCandidates = ChatMemorySuggestions.mergeCandidates(
                                    extracted = extraction.candidates,
                                    profile = ownerMemoryProvider(),
                                    existingPending = current.pendingMemoryCandidates,
                                ),
                            )
                        }
                    }
                }
            }
        } else {
            runCatching {
                val updatedCandidates = ChatMemorySuggestions.extractNew(
                    userMessage = text,
                    profile = ownerMemoryProvider(),
                    existingPending = state.value.pendingMemoryCandidates,
                )
                if (updatedCandidates != state.value.pendingMemoryCandidates) {
                    mutableState.update { it.copy(pendingMemoryCandidates = updatedCandidates) }
                }
            }
        }
        if (replaceCurrent && selected != null && selected.status in setOf(SessionStatus.RUNNING, SessionStatus.PAUSED, SessionStatus.FAILED)) {
            if (selected.status == SessionStatus.RUNNING) stop("已收到新要求，正在调整")
            val latest = state.value.sessions.first { it.id == selected.id }.replaceCurrentRequest(text, attachments)
            persistSessions(state.value.sessions.map { if (it.id == latest.id) latest else it })
            runSession(latest.id, settings)
            return true
        }
        val session = if (selected == null) {
            val task = SessionTask(title = text.trim(), completion = text.trim(), attachments = attachments)
            TaskSession(title = text.trim().lineSequence().first().take(40), goal = text.trim(), tasks = listOf(task), mode = mode, workspaceId = workspaceId,
                messages = listOf(ConversationMessage(role = "user", text = text.trim(), taskId = task.id)))
        } else selected.queueMessage(text, attachments)
        persistSessions(state.value.sessions.filterNot { it.id == session.id } + session)
        selectSession(session.id)
        if (selected?.status in setOf(SessionStatus.PAUSED, SessionStatus.FAILED)) {
            updateSession(session.id) { it.copy(notice = "消息已记下。点“继续”后一起处理。") }
        } else if (!state.value.running) runSession(session.id, settings)
        else if (selected?.status != SessionStatus.RUNNING) updateSession(session.id) { it.copy(notice = "消息已记下。另一个对话还在处理，稍后点“继续”。") }
        return true
    }

    fun createSession(title: String, goal: String, taskLines: String): Boolean {
        if (sessionRepository.loadError != null) { status(sessionRepository.loadError!!); return false }
        val tasks = parseTaskPlan(taskLines)
        if (title.isBlank() || goal.isBlank() || tasks.isEmpty()) return false
        val session = TaskSession(title = title.trim().take(80), goal = goal.trim().take(2000), tasks = tasks)
        persistSessions(mutableState.value.sessions + session)
        mutableState.update { it.copy(selectedSessionId = session.id) }
        return true
    }

    fun acceptMemoryCandidate(candidate: MemoryCandidate): Boolean {
        val saved = ownerMemoryStore?.let { runCatching { applyCandidate(it, candidate) }.getOrDefault(false) } ?: false
        mutableState.update { current ->
            current.copy(
                pendingMemoryCandidates = current.pendingMemoryCandidates.filterNot {
                    ChatMemorySuggestions.sameCandidate(it, candidate)
                },
            )
        }
        if (saved) {
            val label = ChatMemorySuggestions.formatLabel(candidate)
            journal.record("memory_learned", action = candidate.field.name)
            status("已记住：$label")
            log("主人记忆已更新 · $label")
        }
        return saved
    }

    fun dismissMemoryCandidate(candidate: MemoryCandidate) {
        mutableState.update { current ->
            current.copy(
                pendingMemoryCandidates = current.pendingMemoryCandidates.filterNot {
                    ChatMemorySuggestions.sameCandidate(it, candidate)
                },
            )
        }
    }

    fun selectSession(id: String?) { mutableState.update { it.copy(selectedSessionId = id) } }

    fun archiveSession(id: String, archived: Boolean) {
        updateSession(id) { if (it.status == SessionStatus.RUNNING || it.question != null) it else it.copy(archived = archived) }
    }

    fun deleteSession(id: String) {
        if (mutableState.value.sessions.firstOrNull { it.id == id }?.status == SessionStatus.RUNNING) return
        drafts.edit().apply { drafts.all.keys.filter { it.startsWith("$id:") || it.startsWith("files:$id:") }.forEach { remove(it) } }.apply()
        val remaining = mutableState.value.sessions.filterNot { it.id == id }
        persistSessions(remaining)
        mutableState.update { it.copy(selectedSessionId = if (it.selectedSessionId == id) remaining.firstOrNull()?.id else it.selectedSessionId) }
    }

    fun deleteSessions(ids: Set<String>) {
        val removable = state.value.sessions.filter { it.id in ids && it.status != SessionStatus.RUNNING }.map { it.id }.toSet()
        if (removable.isEmpty()) return
        val remaining = state.value.sessions.filterNot { it.id in removable }
        persistSessions(remaining)
        drafts.edit().apply { drafts.all.keys.filter { k -> removable.any { k.startsWith("$it:") || k.startsWith("files:$it:") } }.forEach { remove(it) } }.apply()
        mutableState.update { it.copy(selectedSessionId = it.selectedSessionId.takeUnless { id -> id in removable }) }
        journal.record("sessions_deleted", count = removable.size)
    }

    fun editTask(sessionId: String, taskId: String, title: String) {
        if (title.isBlank()) return
        updateSession(sessionId) { session ->
            if (session.status == SessionStatus.RUNNING) session else session.copy(tasks = session.tasks.map {
                if (it.id == taskId && it.status in setOf(TaskStatus.TODO, TaskStatus.PAUSED)) it.copy(title = title.trim().take(500), completion = title.trim().take(500)) else it
            })
        }
    }

    fun addTask(sessionId: String, title: String) {
        if (title.isBlank()) return
        updateSession(sessionId) { it.copy(status = if (it.status == SessionStatus.COMPLETED) SessionStatus.PAUSED else it.status, tasks = it.tasks + SessionTask(title = title.trim().take(500), completion = title.trim().take(500))) }
    }

    fun updateContext(sessionId: String, summary: String) {
        updateSession(sessionId) { if (it.status == SessionStatus.RUNNING) it else it.copy(summary = summary.take(6000)) }
    }

    fun changeTask(sessionId: String, taskId: String, direction: Int) {
        updateSession(sessionId) { session ->
            val tasks = session.tasks.toMutableList()
            val index = tasks.indexOfFirst { it.id == taskId }
            if (session.status == SessionStatus.RUNNING || index < 0 || tasks[index].status !in setOf(TaskStatus.TODO, TaskStatus.PAUSED)) return@updateSession session
            if (direction == 0) tasks.removeAt(index) else {
                val destination = index + direction
                if (destination !in tasks.indices || tasks[destination].status !in setOf(TaskStatus.TODO, TaskStatus.PAUSED)) return@updateSession session
                val moving = tasks.removeAt(index)
                tasks.add(destination, moving)
            }
            session.copy(tasks = tasks)
        }
    }

    fun createPracticeSession() {
        if (state.value.running || state.value.sessions.any { it.question != null }) return
        val session = TaskSession(title = "本地多任务问答练习", goal = "仅在定位练习页执行本地测试，不操作其他应用。",
            constraints = "practice-clarification-v1",
            tasks = listOf(SessionTask(title = "填写用户选择的练习文字，先不要发送", completion = "输入框包含用户答复中的练习文字"),
                SessionTask(title = "点击一次本地模拟发送并核对计数", completion = "已模拟发送 1 次且输入框为空")))
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
        runSession(session.id, loadSettings())
    }

    fun createOverlayAnswerPractice() {
        if (state.value.running || state.value.sessions.any { it.question != null }) return
        val task = SessionTask(title = "跨应用浮层答复练习，仅重新读取页面", status = TaskStatus.NEEDS_USER)
        val question = UserQuestion(taskId = task.id, prompt = "你想怎样继续？", reason = "这是本地练习；答复后只读取当前页面，不点击、不输入。",
            options = listOf("继续查看", "先核对一下"))
        val session = TaskSession(title = "浮层答复练习", goal = task.title, constraints = "overlay-answer-practice-v1",
            tasks = listOf(task), status = SessionStatus.NEEDS_USER, question = question,
            messages = listOf(ConversationMessage(role = "user", text = task.title, taskId = task.id),
                ConversationMessage(role = "assistant", text = question.prompt, taskId = task.id)))
        persistSessions(state.value.sessions + session); selectSession(session.id)
    }

    /** Hackathon cross-app overlay rehearsal using the same side-effect-free practice constraint. */
    fun createHackathonOverlayDemo() {
        if (state.value.running || state.value.sessions.any { it.question != null }) return
        val now = System.currentTimeMillis()
        val task = SessionTask(
            title = "副屏查看学习通《数据结构》实验三并匹配本地讲义（演示）",
            status = TaskStatus.NEEDS_USER,
            startedAt = now - 3800L,
            stepsTaken = 3,
            progress = listOf(
                TaskStep(1, "open_app", "在副屏启动学习通", "submitted", "com.chaoxing.mobile", "s1", now - 3600L),
                TaskStep(2, "tap_element", "打开《数据结构》实验三详情页", "submitted", "com.chaoxing.mobile", "s2", now - 2100L),
                TaskStep(3, "tool:read_file", "匹配并读取《第4章-树与图重点讲义.md》", "submitted", "workspace", "files", now - 800L),
            ),
        )
        val question = UserQuestion(
            taskId = task.id,
            prompt = "检测到《数据结构》实验三要求，已匹配手机内第 4 章讲义，是否现在整理要点并写入学习目录？",
            reason = "比赛演示演练：写入学习目录属于需主人确认的操作，点选任一胶囊后浮层自动收起且不打断当前前台应用。",
            options = listOf("整理并写入", "仅设明晚提醒"),
        )
        val session = TaskSession(
            title = "学习通副屏作业整理（演示）",
            goal = task.title,
            constraints = "overlay-answer-practice-v1",
            tasks = listOf(task),
            status = SessionStatus.NEEDS_USER,
            question = question,
            messages = listOf(
                ConversationMessage(role = "user", text = task.title, taskId = task.id),
                ConversationMessage(role = "assistant", text = question.prompt, taskId = task.id),
            ),
        )
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
    }

    /** Creates a local sample session demonstrating collapsible trace cards, GFM tables, and code blocks. */
    fun createHackathonShowcaseSession(): Boolean {
        if (state.value.running || sessionRepository.loadError != null) return false
        val workspaceId = state.value.activeWorkspaceId
        val docName = com.dallovers.phoneagent.ui.demo.VelaDemoPlaybook.DEMO_COURSEWARE_FILE
        val docContent = com.dallovers.phoneagent.ui.demo.VelaDemoPlaybook.sampleCoursewareMarkdown()
        runCatching { workspaceFiles(workspaceId).save(docName, docContent, create = true) }
        val attachment = TextAttachment.snapshot(workspaceId, docName, docContent)
        val now = System.currentTimeMillis()
        val replyText = com.dallovers.phoneagent.ui.demo.VelaDemoPlaybook.sampleRichMarkdownShowcaseReply()
        val task = SessionTask(
            title = "结合第4章讲义，去副屏学习通看看《数据结构》实验三要求并整理成要点表格",
            completion = "整理《数据结构》实验三要点",
            status = TaskStatus.COMPLETED,
            result = replyText,
            attachments = listOf(attachment),
            stepsTaken = 4,
            startedAt = now - 4200L,
            progress = listOf(
                TaskStep(1, "tool:read_file", docName, "submitted", "workspace", "files", now - 3600L),
                TaskStep(2, "open_app", "在虚拟副屏打开学习通", "submitted", "com.chaoxing.mobile", "sc-1", now - 2600L),
                TaskStep(3, "tap_element", "进入《数据结构》课程 → 实验三作业页", "submitted", "com.chaoxing.mobile", "sc-2", now - 1400L),
                TaskStep(4, "finish", "核对截止时间与章节考点并生成对比表", "submitted", "com.chaoxing.mobile", "sc-3", now),
            ),
        )
        val session = TaskSession(
            title = "数据结构作业整理（演示样板）",
            goal = task.title,
            constraints = "vela-demo-showcase",
            tasks = listOf(task),
            status = TaskStatus.COMPLETED.let { SessionStatus.COMPLETED },
            mode = ConversationMode.PHONE,
            workspaceId = workspaceId,
            messages = listOf(
                ConversationMessage(role = "user", text = task.title, taskId = task.id),
                ConversationMessage(role = "assistant", text = replyText, taskId = task.id),
            ),
        )
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
        return true
    }

    fun clearHackathonDemoSessions() {
        if (state.value.running) return
        val demoIds = state.value.sessions
            .filter {
                it.status != SessionStatus.RUNNING &&
                    (it.constraints in setOf("vela-demo-showcase", "overlay-answer-practice-v1") && "演示" in it.title)
            }
            .map { it.id }
            .toSet()
        if (demoIds.isNotEmpty()) {
            state.value.pendingPhoneQuestion()?.takeIf { it.id in demoIds }?.let { pending ->
                pending.question?.let { q -> dismissQuestion(pending.id, q.id, "暂停") }
            }
            deleteSessions(demoIds)
        }
    }

    /** Uses the same interruption path as a real blocked action; no model or external action. */
    fun createRecoveryPractice() {
        if (state.value.running || state.value.sessions.any { it.question != null }) return
        val task = SessionTask(title = "中断恢复与浮层练习", status = TaskStatus.RUNNING,
            progress = listOf(TaskStep(1, "wait", "只读练习检查点", "submitted", "com.android.settings", "practice")), stepsTaken = 1)
        val session = TaskSession(title = "恢复练习", goal = task.title, constraints = "overlay-answer-practice-v1", tasks = listOf(task), status = SessionStatus.RUNNING)
        persistSessions(state.value.sessions + session); selectSession(session.id)
        requestRecovery(session.id, "练习：动作未能推进，检查点已经保存。")
    }

    private fun requestRecovery(sessionId: String, reason: String, interruptedTaskId: String? = null) {
        val session = state.value.sessions.firstOrNull { it.id == sessionId } ?: return
        val task = session.tasks.firstOrNull {
            it.status in setOf(TaskStatus.RUNNING, TaskStatus.PAUSED) &&
                (interruptedTaskId == null || it.id == interruptedTaskId)
        } ?: return
        val question = UserQuestion(taskId = task.id, prompt = "这一步卡住了，要怎样继续？", reason = reason.take(500) + " 已保留进度，也可以自己操作到合适页面后告诉我。",
            options = listOf("核对当前页面后继续", "我已调整好页面，请继续"))
        updateSession(sessionId) { it.copy(status = SessionStatus.NEEDS_USER, question = question, notice = reason.take(500),
            messages = it.conversationMessages() + ConversationMessage(role = "assistant", text = question.prompt, taskId = task.id),
            tasks = it.tasks.map { t -> if (t.id == task.id) t.copy(status = TaskStatus.NEEDS_USER, lastIssue = reason.take(500)) else t }) }
        journal.record("recovery_question", session.id, task.id, phase = "needs_user", count = task.stepsTaken)
        status("这一步需要你帮忙，进度已保留")
    }

    fun answerQuestion(sessionId: String, questionId: String, answer: String): Boolean {
        if (answer.isBlank() || answer.length > 4000) return false
        val session = mutableState.value.sessions.firstOrNull { it.id == sessionId } ?: return false
        val safetyPending = pendingSafetyConfirmation?.takeIf { it.sessionId == sessionId && it.questionId == questionId }
        val answered = session.withAnswer(questionId, answer)
        if (answered == session) return false
        val cancelledBySafety = safetyPending != null && ActionSafetyGate.isCancelAnswer(answer)
        if (runCatching {
                updateSession(sessionId) {
                    val updated = it.withAnswer(questionId, answer)
                    if (cancelledBySafety) updated.copy(notice = "已按你的选择取消该受控操作") else updated
                }
            }.isFailure
        ) {
            status("答复没有保存成功，请重试"); return false
        }
        if (safetyPending != null) {
            pendingSafetyConfirmation = null
            val approved = !safetyPending.hardBlock && ActionSafetyGate.isApprovalAnswer(answer)
            if (approved) {
                oneShotSafetyApprovals.getOrPut(safetyPending.taskId) { mutableSetOf() }.add(safetyPending.fingerprint)
            }
            if (!safetyPending.hardBlock && (approved || cancelledBySafety)) {
                runCatching {
                    safetyDecisionTracker?.record(
                        appName = safetyPending.appName,
                        kind = safetyPending.actionKind,
                        allowed = approved,
                    )
                }
            }
        }
        service?.hideQuestionControl()
        saveDraft(sessionId, questionId, "")
        journal.record(
            if (cancelledBySafety) "safety_gate_cancelled" else "user_answer",
            sessionId,
            session.question?.taskId.orEmpty(),
        )
        mutableState.update { it.copy(selectedSessionId = sessionId) }
        if (cancelledBySafety) {
            answerResume?.cancel()
            status("已取消该高风险操作，未执行任何点击或输入")
            log("主人已取消受控操作，任务保持暂停")
            return true
        }
        log("已收到当前会话的补充；浮层收起后重新读取屏幕并继续")
        answerResume?.cancel()
        answerResume = scope.launch {
            // Let the overlay and its IME leave the compositor before taking the next frame.
            delay(450)
            while (state.value.running) delay(100)
            val latest = state.value.sessions.firstOrNull { it.id == sessionId } ?: return@launch
            if (latest.status == SessionStatus.PAUSED && latest.question == null &&
                latest.tasks.any { it.id == session.question?.taskId && it.status == TaskStatus.PAUSED }) {
                runSession(sessionId, loadSettings())
            }
        }
        return true
    }

    fun dismissQuestion(sessionId: String, questionId: String, outcome: String) {
        val session = mutableState.value.sessions.firstOrNull { it.id == sessionId } ?: return
        if (session.question?.id != questionId) return
        if (pendingSafetyConfirmation?.questionId == questionId) pendingSafetyConfirmation = null
        answerResume?.cancel()
        updateSession(sessionId) { it.copy(status = SessionStatus.PAUSED,
            question = null, tasks = it.tasks.map { task -> if (task.id == session.question?.taskId)
                task.copy(status = if (outcome == "跳过") TaskStatus.SKIPPED else TaskStatus.PAUSED) else task }) }
        service?.hideQuestionControl()
    }

    private fun runChat(sessionId: String, settings: ModelSettings) {
        val invalid = runCatching { settings.validate() }.exceptionOrNull()
        if (invalid != null) { updateSession(sessionId) { it.copy(notice = invalid.message.orEmpty()) }; return }
        launchOperation("正在回复", allowPendingQuestion = true) {
            activeSessionId = sessionId
            while (true) {
                ensureActive()
                val session = state.value.sessions.firstOrNull { it.id == sessionId } ?: return@launchOperation
                val task = session.tasks.firstOrNull { it.status in setOf(TaskStatus.TODO, TaskStatus.PAUSED) }
                    ?: run { updateSession(sessionId) { it.copy(status = SessionStatus.COMPLETED) }; status("回复已完成"); return@launchOperation }
                updateSession(sessionId) { it.copy(status = SessionStatus.RUNNING, notice = "",
                    tasks = it.tasks.map { t -> if (t.id == task.id) t.copy(status = TaskStatus.RUNNING, startedAt = t.startedAt.takeIf { s -> s > 0 } ?: System.currentTimeMillis()) else t }) }
                val token = generation
                mutableState.update { it.copy(streamingText = "", streamingSessionId = sessionId) }
                val fileTools = withContext(Dispatchers.IO) { fileTools(session, task) }
                val messages = withContext(Dispatchers.IO) { ChatProtocol.messages(session, task, media::dataUrl) }
                val runner = ProactiveChatRunner(
                    transport = ProactiveStreamingTransport(dshTokenProvider = dshTokenProvider),
                )
                val phoneExecutor = ProactivePhoneToolExecutor { goal, _, _ ->
                    if (!state.value.connected) {
                        ProactivePhoneOutcome.Failed("本机操作服务还没连上，先到「手机操控」打开本机操作服务再试")
                    } else {
                        throw ChatPhoneHandoffException(goal.ifBlank { task.title })
                    }
                }
                val answer = try {
                    withContext(Dispatchers.IO) {
                        runner.run(
                            messages = messages,
                            settings = settings,
                            tools = fileTools,
                            onDelta = { text ->
                                scope.launch { if (generation == token) mutableState.update { it.copy(streamingText = text) } }
                            },
                            onStep = { step ->
                                scope.launch { recordToolStep(sessionId, task.id, step.name, step.path.ifBlank { step.label }, step.ok) }
                            },
                            phoneExecutor = phoneExecutor,
                            webExecutor = com.dallovers.phoneagent.proactive.DefaultProactiveWebTools(appContext.filesDir, context = appContext),
                        )
                    }
                } catch (handoff: ChatPhoneHandoffException) {
                    // Model analyzed the request and determined phone operation is truly needed:
                    // seamlessly hand this task over to PHONE execution, then restore CHAT mode when done.
                    val cleanGoal = handoff.goal.trim().take(400)
                    updateSession(sessionId) { s ->
                        s.copy(
                            mode = ConversationMode.PHONE,
                            status = SessionStatus.READY,
                            notice = "",
                            tasks = s.tasks.map { t ->
                                if (t.id == task.id) {
                                    val cleanedProgress = t.progress.filterNot { it.action == "tool:$PROACTIVE_PHONE_TOOL_NAME" }
                                    val dropped = t.progress.size - cleanedProgress.size
                                    t.copy(
                                        status = TaskStatus.TODO,
                                        completion = cleanGoal.ifBlank { t.completion },
                                        progress = cleanedProgress,
                                        stepsTaken = (t.stepsTaken - dropped).coerceAtLeast(0),
                                    )
                                } else t
                            },
                        )
                    }
                    returnToChatAfterPhone += sessionId
                    pendingPhoneHandoff = sessionId to settings
                    return@launchOperation
                }
                ensureActive()
                updateSession(sessionId) { it.completeTask(task.id, answer) }
                mutableState.update { it.copy(streamingText = "", streamingSessionId = null) }
            }
        }
    }

    fun runSession(
        sessionId: String,
        settings: ModelSettings,
        fromHome: Boolean = false,
        forceChannel: ExecutionChannel? = null,
        onSecondaryStep: ((Int, String) -> Unit)? = null,
        onStep: ((Int, String) -> Unit)? = null,
        /** Background read-only recon: strictly read-only prompt + graceful step cap + never asks the owner. */
        readOnlyRecon: Boolean = false,
        /** Optional step budget for [readOnlyRecon] (defaults to 8 when null). */
        maxSteps: Int? = null,
        /** Package whitelist enforced by Member C's read-only recon sandbox. */
        reconAllowedPackages: Set<String> = emptySet(),
    ) {
        val session = mutableState.value.sessions.firstOrNull { it.id == sessionId } ?: return
        if (session.status == SessionStatus.RUNNING || session.status == SessionStatus.NEEDS_USER || session.tasks.none { it.status in setOf(TaskStatus.TODO, TaskStatus.PAUSED) }) return
        if (session.archived) return
        if (session.mode == ConversationMode.CHAT) { runChat(sessionId, settings); return }
        val channel = forceChannel ?: preferredChannelProvider()
        val reason = when {
            state.value.running -> "另一个任务还在处理，请稍后继续。"
            state.value.sessions.any { it.question != null } -> "另一个对话正在等你回答，请先处理那个问题。"
            !state.value.connected -> "先到“手机操控”打开本机操作服务，再回来继续。"
            else -> runCatching { settings.validate() }.exceptionOrNull()?.message
        }
        if (reason != null) { updateSession(sessionId) { it.copy(notice = reason) }; status(reason); return }
        launchOperation(if (channel == ExecutionChannel.SECONDARY_DISPLAY) "正在打开后台副屏" else "正在继续刚才的对话") {
            activeSessionId = sessionId
            journal.record("task_resumed", sessionId, phase = channel.wireName)
            settings.validate()
            val activeService = requireService()
            val secondaryStatus = if (channel == ExecutionChannel.SECONDARY_DISPLAY) {
                val engine = secondaryEngine
                    ?: error("后台副屏还没准备好，请重启应用或切回主屏操控。")
                engine.ensureSecondaryDisplayReady().getOrElse { failure ->
                    error(failure.message ?: "后台副屏还没连上，请先连好副屏或切回主屏操控。")
                }
            } else null
            val initialDisplayId = secondaryStatus?.displayId ?: Display.DEFAULT_DISPLAY
            activeExecutionDisplayId = initialDisplayId
            val startedOnSecondary = initialDisplayId != Display.DEFAULT_DISPLAY
            if (startedOnSecondary) {
                secondaryEngine?.onTaskStarted(initialDisplayId, session.title)
                mutableState.update { it.copy(secondaryPracticeStatus = "副屏 #$initialDisplayId 正在执行 · ${session.title}") }
                log("已进入副屏不打扰执行通道 · displayId=$initialDisplayId (${secondaryStatus?.transport.orEmpty()})")
            } else {
                activeService.showStopControl()
            }
            try {
            updateSession(sessionId) { it.copy(status = SessionStatus.RUNNING, question = null, notice = "",
                tasks = it.tasks.map { t -> if (t.status == TaskStatus.PAUSED && t.lastIssue.isBlank()) t.copy(lastIssue = session.notice.take(500)) else t }) }
            if (fromHome && !startedOnSecondary) { activeService.execute(AgentAction("home", "从桌面开始")); delay(1000) }
            var history = emptyList<String>()
            var inputFailures = 0
            var rejectedActions = 0
            var lastTapObservation: ScreenObservation? = null
            var unchangedClicks = 0
            val reconStepLimit = if (readOnlyRecon) (maxSteps ?: 8).coerceIn(1, 60) else null
            var lastReconSnapshot = ""
            while (true) {
                ensureActive()
                val latest = mutableState.value.sessions.firstOrNull { it.id == sessionId } ?: error("这条对话已删除")
                val task = latest.tasks.firstOrNull { it.status in setOf(TaskStatus.TODO, TaskStatus.PAUSED, TaskStatus.RUNNING) }
                    ?: run {
                        updateSession(sessionId) { it.copy(status = SessionStatus.COMPLETED) }
                        status(if (activeExecutionDisplayId != Display.DEFAULT_DISPLAY) "副屏任务已完成" else "会话已完成")
                        return@launchOperation
                    }
                updateSession(sessionId) { it.copy(status = SessionStatus.RUNNING,
                    tasks = it.tasks.map { item -> if (item.id == task.id) item.copy(status = TaskStatus.RUNNING, startedAt = item.startedAt.takeIf { stamp -> stamp > 0 } ?: System.currentTimeMillis()) else item }) }
                val progressGuard = ProgressGuard()
                modelClient.beginTask()
                history = emptyList()
                inputFailures = 0
                rejectedActions = 0
                lastTapObservation = null
                unchangedClicks = 0
                val availableFiles = withContext(Dispatchers.IO) { fileTools(latest, task) }
                var taskSteps = 0
                var autoRecoveries = 0
                var taskComplete = false
                stepLoop@ while (!taskComplete) {
                    ensureActive()
                    val stepDisplayId = activeExecutionDisplayId
                    val stepIsSecondary = stepDisplayId != Display.DEFAULT_DISPLAY
                    val live = mutableState.value.sessions.firstOrNull { it.id == sessionId } ?: error("这条对话已删除")
                    if (reconStepLimit != null && taskSteps >= reconStepLimit) {
                        // Read-only recon budget reached: converge gracefully with what we have seen.
                        val summary = buildString {
                            append("后台先帮你看了一圈（$taskSteps 步）：")
                            append(lastReconSnapshot.ifBlank { history.lastOrNull().orEmpty() }
                                .ifBlank { "已查看应用内页面，未提取到更多详情。" })
                        }
                        modelClient.recordOutcome("只读预查达到 $reconStepLimit 步上限，已自动结束。")
                        journal.record("recon_budget_reached", sessionId, task.id, count = taskSteps)
                        updateSession(sessionId) { it.completeTask(task.id, summary.take(400)) }
                        taskComplete = true
                        continue@stepLoop
                    }
                    if (++taskSteps > 60) error("这件事已尝试 60 步仍未完成，已暂停，请补充更具体的要求")
                    val frame = try {
                        capture(stepDisplayId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        val msg = error.message.orEmpty()
                        if (!isHardStopPhoneError(msg) && autoRecoveries < MAX_AUTO_RECOVERIES) {
                            autoRecoveries++
                            taskSteps = (taskSteps - 1).coerceAtLeast(0)
                            log("画面读取瞬时抖动（${msg.take(60)}），自动等待 1.2 秒重拍继续（第 $autoRecoveries/$MAX_AUTO_RECOVERIES 次）")
                            status("页面加载中，正在自动核对当前画面…")
                            delay(1200)
                            if (isProtectedAppInForeground()) throw error
                            continue@stepLoop
                        }
                        throw error
                    }
                    val observed = frame.observation
                    if (readOnlyRecon) {
                        lastReconSnapshot = observed?.targets
                            ?.mapNotNull { target -> target.label.trim().takeIf { it.isNotEmpty() } }
                            ?.distinct()
                            ?.take(12)
                            ?.joinToString(" / ")
                            .orEmpty()
                    }
                    if (stepIsSecondary) {
                        val stepText = "第 $taskSteps 步 · ${observed?.packageName?.substringAfterLast('.').orEmpty().ifBlank { "副屏画面" }}"
                        secondaryEngine?.updateLiveFrame(stepDisplayId, frame.bitmap, observed?.packageName.orEmpty(), taskSteps, stepText)
                        mutableState.update { it.copy(secondaryPracticeStatus = "副屏 #$stepDisplayId $stepText") }
                        onSecondaryStep?.invoke(taskSteps, stepText)
                    }
                    journal.record("observation", sessionId, task.id, packageName = observed?.packageName.orEmpty(), count = observed?.targets?.size ?: 0)
                    if (latest.constraints == "overlay-answer-practice-v1") {
                        val answer = live.conversationMessages().lastOrNull { it.role == "user" && it.taskId == task.id }?.text.orEmpty()
                        updateSession(sessionId) { it.completeTask(task.id, "已收到答复：$answer。当前页面已重新读取；本次练习未执行点击或输入。") }
                        taskComplete = true
                        continue
                    }
                    if (latest.constraints == "practice-clarification-v1" && observed?.packageName != "com.dallovers.phoneagent") error("练习会话仅允许在本应用内执行，请返回定位练习后继续")
                    if (observed != null) {
                        val visits = progressGuard.observe(observed)
                        if (progressGuard.feedback.isNotBlank()) history = (history + progressGuard.feedback).takeLast(8)
                        if (visits >= 6) error("多次尝试仍回到同一页面，已暂停，请补充要求或换一种方式")
                        if (visits >= 3) history = (history + "近期同一页面反复出现，请先核对是否已完成；无法推进则询问用户。").takeLast(8)
                    }
                    val beforeTap = lastTapObservation
                    if (beforeTap != null) {
                        val unchanged = observed != null && beforeTap.visiblySameAs(observed)
                        unchangedClicks = if (unchanged) unchangedClicks + 1 else 0
                        if (!unchanged) autoRecoveries = 0
                        if (unchangedClicks >= 3) {
                            if (autoRecoveries < MAX_AUTO_RECOVERIES) {
                                autoRecoveries++
                                unchangedClicks = 0
                                lastTapObservation = null
                                log("页面连续未变化，自动等待 1.3 秒刷新当前画面继续（第 $autoRecoveries/$MAX_AUTO_RECOVERIES 次）")
                                status("页面加载较慢，正在自动核对最新画面…")
                                history = (history + "页面刚才可能还在加载动画，已自动等待刷新画面，请核对最新界面并换一种操作方式，不要重复点击无效位置。").takeLast(8)
                                delay(1300)
                                continue@stepLoop
                            }
                            error("连续点击后页面没有变化，已停止，请检查目标")
                        }
                        if (unchanged) history = (history + "上次点击后可识别内容未变化，重新评估当前画面并避免重复猜测。").takeLast(8)
                    }
                    lastTapObservation = null
                    mutableState.update { it.copy(step = it.step + 1) }
                    val officialThinking = settings.thinking && runCatching { java.net.URI(settings.endpoint).host == "api.deepseek.com" }.getOrDefault(false)
                    status(if (officialThinking) "正在思考下一步 · ${task.title}" else "正在查看屏幕 · ${task.title}")
                    onStep?.invoke(
                        taskSteps,
                        if (officialThinking) "思考下一步"
                        else "查看屏幕 · ${observed?.packageName?.substringAfterLast('.').orEmpty().ifBlank { "手机" }}",
                    )
                    if (latest.constraints == "practice-clarification-v1" && latest.summary.isBlank()) {
                        val question = UserQuestion(taskId = task.id, prompt = "练习输入框应填写哪段文字？",
                            reason = "本地确定性歧义注入：存在两个候选内容，还没动手输入或点击。仅影响练习页。",
                            options = listOf("定位测试", "比赛演示"))
                        updateSession(sessionId) { it.copy(status = SessionStatus.NEEDS_USER, question = question,
                            messages = it.conversationMessages() + ConversationMessage(role = "assistant", text = question.prompt, taskId = task.id),
                            tasks = it.tasks.map { item -> if (item.id == task.id) item.copy(status = TaskStatus.NEEDS_USER) else item }) }
                        status("本地练习等待答复，所有自动操作已暂停")
                        return@launchOperation
                    }
                    val decision = try {
                        val secondaryHint = if (stepIsSecondary) {
                            "\n" + SecondaryPromptContext.build(
                                displayId = stepDisplayId,
                                transport = secondaryStatus?.transport.orEmpty(),
                                resolution = secondaryStatus?.resolutionSummary.orEmpty(),
                                mainDisplayPackage = activeService.foregroundPackage(Display.DEFAULT_DISPLAY),
                                shizukuConnected = secondaryEngine?.shizukuBridge?.snapshot?.value?.isConnected == true,
                                inputConnectionReady = activeService.hasActiveInputConnectionFor(observed?.packageName.orEmpty()),
                            )
                        } else ""
                        val reconHint = if (readOnlyRecon && reconStepLimit != null) {
                            "\n【后台只读预查】本次最多 $reconStepLimit 步：只允许打开应用、点击查看、滚动、返回等只读浏览，严禁输入文字、发送消息、提交、付款、删除或修改任何设置。请尽快提取页面上的关键信息，看完直接 finish 并用一段话总结详情。"
                        } else ""
                        modelClient.nextDecision(settings, live.executionContext(live.tasks.first { it.id == task.id }) + secondaryHint + reconHint + "\n应用操作参考：" + AppPlaybooks.forScreen(observed?.packageName.orEmpty(), task.title) + "\n可直接打开的应用（open_app 仅接受此列表中的 package_name）：" +
                            org.json.JSONArray(activeService.launchableApps().filterNot { (_, pkg) -> SensitiveAppShield.isProtectedFromAutomation(pkg) }.map { (label, pkg) -> org.json.JSONObject().put("label", label).put("package_name", pkg) }), frame, history, task.attachments, availableFiles) { tool, success ->
                            journal.record("file_read", sessionId, task.id, action = tool, phase = if (success) "completed" else "failed")
                            recordToolStep(sessionId, task.id, tool, "", success)
                            status(if (success) "已读取文件资料，正在整理" else "文件读取失败，正在核对路径")
                        }
                    } catch (rejected: ModelActionRejectedException) {
                        modelClient.recordOutcome("动作未执行：${rejected.code}，${rejected.message}")
                        rejectedActions++
                        log("动作未执行 [${rejected.code}] · ${rejected.message}")
                        journal.record("invalid_decision", sessionId, task.id, phase = rejected.code)
                        if (rejectedActions >= 3) error("模型连续返回无效决策，任务已安全暂停")
                        history = (history + "动作未执行 [${rejected.code}]：${rejected.message}。根据最新屏幕重新决定。").takeLast(8)
                        continue
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        val msg = error.message.orEmpty()
                        if (!isHardStopPhoneError(msg) && autoRecoveries < MAX_AUTO_RECOVERIES) {
                            autoRecoveries++
                            log("模型决策瞬时异常（${msg.take(60)}），自动核对当前页面重试（第 $autoRecoveries/$MAX_AUTO_RECOVERIES 次）")
                            status("正在自动重试当前步骤…")
                            delay(1200)
                            if (isProtectedAppInForeground()) throw error
                            continue@stepLoop
                        }
                        throw error
                    }
                    rejectedActions = 0
                    ensureActive()
                    if (activeExecutionDisplayId != stepDisplayId) {
                        val handoffNote = "用户已将当前页面从副屏切到主屏继续执行，正在用主屏最新画面无缝接着推进，任务未中断。"
                        log(handoffNote)
                        history = (history + handoffNote).takeLast(8)
                        modelClient.recordOutcome(handoffNote)
                        delay(350)
                        continue
                    }
                    journal.record("decision", sessionId, task.id, phase = when (decision) { is AgentDecision.Act -> "act"; is AgentDecision.AskUser -> "ask_user"; is AgentDecision.Complete -> "complete"; is AgentDecision.FileRead -> "file" })
                    when (decision) {
                        is AgentDecision.FileRead -> error("文件请求应在模型工具循环内执行")
                        is AgentDecision.AskUser -> {
                            if (readOnlyRecon) {
                                // Background recon never interrupts the owner: end with what was seen.
                                val note = decision.reason.ifBlank { decision.prompt }.trim().take(200)
                                modelClient.recordOutcome("只读预查不向主人提问，已按当前页面结束。")
                                journal.record("recon_question_converged", sessionId, task.id, phase = "completed")
                                updateSession(sessionId) { it.completeTask(task.id, "后台帮你看完了：${note.ifBlank { "没有找到更多详情" }}") }
                                taskComplete = true
                            } else {
                                modelClient.recordOutcome("未执行手机动作，正在等待用户回答。")
                                val question = UserQuestion(taskId = task.id, prompt = decision.prompt,
                                    reason = decision.reason, options = decision.options)
                                updateSession(sessionId) { it.copy(status = SessionStatus.NEEDS_USER, question = question,
                                messages = it.conversationMessages() + ConversationMessage(role = "assistant", text = question.prompt, taskId = task.id),
                                    tasks = it.tasks.map { item -> if (item.id == task.id) item.copy(status = TaskStatus.NEEDS_USER) else item }) }
                                status("${task.title} · 等待你的答复")
                                onStep?.invoke(taskSteps, "需要你补充信息")
                                journal.record("model_question", sessionId, task.id, phase = "needs_user")
                                log("任务遇到不确定项，已暂停操作并等待答复")
                                return@launchOperation
                            }
                        }
                        is AgentDecision.Complete -> {
                            if (CopiedLinks.requested(task.title) && state.value.sessions.first { it.id == sessionId }.tasks.first { it.id == task.id }.copiedLink.isBlank())
                                error("还没有核对本次复制的链接，不能确认任务完成")
                            modelClient.recordOutcome("当前任务结束。")
                            updateSession(sessionId) { it.completeTask(task.id, decision.result) }
                            taskComplete = true
                            history = (history + "任务结果：${decision.result}").takeLast(6)
                        }
                        is AgentDecision.Act -> {
                            val requested = decision.action
                            val action = try {
                                if (observed == null) requested else progressGuard.choose(requested, observed, activeService.isLauncher(observed.packageName))
                            } catch (blocked: InputActionUnavailableException) {
                                modelClient.recordOutcome("动作未执行：${blocked.message}")
                                history = (history + "动作未执行：${blocked.message}").takeLast(8)
                                if (++inputFailures >= 3) error("翻页未能推进，已暂停；请使用应用搜索或补充信息")
                                continue
                            }
                            if (action.kind == "finish") {
                                if (ClarificationGuard.needsReply(action.reason)) {
                                    if (readOnlyRecon) {
                                        modelClient.recordOutcome("只读预查结束。")
                                        updateSession(sessionId) {
                                            it.completeTask(task.id, "后台帮你看完了：${action.reason.trim().take(300).ifBlank { "已看过相关页面" }}")
                                        }
                                        taskComplete = true
                                        history = (history + "任务结果：${action.reason}").takeLast(6)
                                    } else {
                                        requestRecovery(sessionId, action.reason); return@launchOperation
                                    }
                                } else {
                                    if (CopiedLinks.requested(task.title) && state.value.sessions.first { it.id == sessionId }.tasks.first { it.id == task.id }.copiedLink.isBlank())
                                        error("还没有核对本次复制的链接，不能确认任务完成")
                                    modelClient.recordOutcome("当前任务结束。")
                                    updateSession(sessionId) { it.completeTask(task.id, action.reason.ifBlank { "这件事已经处理好了。" }) }
                                    taskComplete = true
                                    history = (history + "任务结果：${action.reason}").takeLast(6)
                                }
                            } else {
                                val position = when (action.kind) {
                                    "tap_element" -> " ${action.targetId}@${action.screenId}"
                                    "tap", "long_press" -> " (${(action.x * 1000).toInt()},${(action.y * 1000).toInt()})"
                                    else -> ""
                                }
                                val isLocalPractice = latest.constraints in setOf("practice-clarification-v1", "overlay-answer-practice-v1")
                                if (!isLocalPractice) {
                                    val gate = ActionSafetyGate.evaluate(
                                        action = action,
                                        observed = observed,
                                        profile = ownerMemoryProvider(),
                                        onSecondary = stepIsSecondary,
                                        secondaryReady = secondaryEngine?.currentStatus()?.available == true,
                                        readOnlyRecon = readOnlyRecon,
                                        reconAllowedPackages = reconAllowedPackages,
                                    )
                                    if (gate.isBlockedOrNeedsConfirm) {
                                        if (readOnlyRecon) {
                                            // Never block on a user confirmation during background recon: skip the action.
                                            modelClient.recordOutcome("只读预查已跳过需要确认或受控的操作（${gate.verdict.reason}）。")
                                            journal.record("recon_action_skipped", sessionId, task.id, action.kind, gate.verdict.ruleId, observed?.packageName.orEmpty())
                                            log("后台帮看跳过需要确认的操作 · ${gate.actionSummary} · ${gate.verdict.reason}")
                                            history = (history + "该操作需要主人确认或已被安全闸门拦截，后台只读预查不能执行，已跳过；不要重试，改看其他页面或直接总结。").takeLast(8)
                                            continue@stepLoop
                                        }
                                        val approvedSet = oneShotSafetyApprovals[task.id]
                                        val consumedApproval = !gate.isHardBlock && approvedSet?.remove(gate.fingerprint) == true
                                        if (consumedApproval) {
                                            log("已按你刚才的授权放行 · ${gate.actionSummary}")
                                            journal.record("safety_gate_approved", sessionId, task.id, action.kind, gate.verdict.ruleId, observed?.packageName.orEmpty())
                                        } else {
                                            val question = ActionSafetyGate.buildQuestion(task.id, gate)
                                            pendingSafetyConfirmation = PendingSafetyConfirmation(
                                                sessionId = sessionId,
                                                taskId = task.id,
                                                questionId = question.id,
                                                fingerprint = gate.fingerprint,
                                                hardBlock = gate.isHardBlock,
                                                appName = gate.request.targetApp,
                                                actionKind = gate.request.kind,
                                            )
                                            modelClient.recordOutcome("安全闸门已拦截动作（${gate.verdict.reason}），未执行手机操作，等待主人确认。")
                                            updateSession(sessionId) {
                                                it.copy(
                                                    status = SessionStatus.NEEDS_USER,
                                                    question = question,
                                                    notice = gate.verdict.reason,
                                                    messages = it.conversationMessages() + ConversationMessage(role = "assistant", text = question.prompt, taskId = task.id),
                                                    tasks = it.tasks.map { item -> if (item.id == task.id) item.copy(status = TaskStatus.NEEDS_USER) else item },
                                                )
                                            }
                                            journal.record(
                                                if (gate.isHardBlock) "safety_gate_blocked" else "safety_gate_confirm",
                                                sessionId,
                                                task.id,
                                                action.kind,
                                                gate.verdict.ruleId,
                                                observed?.packageName.orEmpty(),
                                            )
                                            status("已拦下这一步 · 等你确认")
                                            onStep?.invoke(taskSteps, "等待你确认：${gate.actionSummary.take(30)}")
                                            log("已拦下需要确认的操作 · ${gate.actionSummary} · ${gate.verdict.reason}")
                                            return@launchOperation
                                        }
                                    }
                                }
                                val description = "${action.kind}$position · ${action.reason}"
                                log("模型动作 · ${action.kind}$position")
                                val copyTap = if (CopiedLinks.requested(task.title) && CopiedLinks.isCopyTap(action, observed)) System.currentTimeMillis() else 0L
                                updateSession(sessionId) { s -> s.copy(tasks = s.tasks.map { t -> if (t.id == task.id) t.checkpoint(action, observed, "prepared").let { if (copyTap > 0) it.copy(copiedLink = "", copyAttemptAt = 0) else it } else t }) }
                                journal.record("action", sessionId, task.id, action.kind, "prepared", observed?.packageName.orEmpty())
                                val result = try {
                                    val link = if (action.kind == "read_copied_link") {
                                        check(CopiedLinks.requested(task.title)) { "只有明确要求复制或分享链接的任务才能核对剪贴板" }
                                        val currentTask = state.value.sessions.first { it.id == sessionId }.tasks.first { it.id == task.id }
                                        if (currentTask.copyAttemptAt <= 0) throw InputActionUnavailableException("本任务还没有实际点击复制链接或分享链接。先在当前分享面板点击该按钮，再调用 read_copied_link；旧页面提示不算本次复制。")
                                        val verified = try { CopiedLinks.read(appContext, maxOf(currentTask.startedAt, currentTask.copyAttemptAt)) }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { throw InputActionUnavailableException("没有读到本次点击后复制的新链接。请重新点击分享面板中的复制链接/分享链接，再核对；不能重复读取旧剪贴板。") }
                                        verified.also { url ->
                                            updateSession(sessionId) { s -> s.copy(tasks = s.tasks.map { t -> if (t.id == task.id) t.copy(copiedLink = url) else t }) }
                                        }
                                    } else { activeService.execute(action, frame, stepDisplayId); "" }
                                    updateSession(sessionId) { s -> s.copy(tasks = s.tasks.map { t -> if (t.id == task.id) t.checkpoint(action, observed, "submitted").let { if (copyTap > 0) it.copy(copyAttemptAt = copyTap) else it } else t }) }
                                    journal.record("action", sessionId, task.id, action.kind, "submitted", observed?.packageName.orEmpty())
                                    onStep?.invoke(taskSteps, "${stepKindLabel(action.kind)} · ${action.reason.ifBlank { action.kind }.take(24)}")
                                    if (observed != null) progressGuard.submitted(action, observed)
                                    if (action.kind != "wait") inputFailures = 0
                                    if (action.kind in setOf("tap", "tap_element", "long_press")) lastTapObservation = observed else unchangedClicks = 0
                                    if (link.isNotBlank()) "已核对本次任务刚复制的链接：$link。返回给用户，不要编造或修改。"
                                    else if (action.kind == "wait") "已实际等待 ${action.duration} 毫秒，等待动作已结束。若目标仅要求等待该时长，现在应完成，不能因画面没变化再次等待。"
                                    else if (action.kind == "type_text") "已填写并读回一致；这不代表已发送。下一帧核对目标输入框和内容。"
                                    else "动作已提交；应使用下一帧重新验证业务结果，不能仅凭提交就声称成功。"
                                } catch (unavailable: InputActionUnavailableException) {
                                    updateSession(sessionId) { s -> s.copy(tasks = s.tasks.map { t -> if (t.id == task.id) t.checkpoint(action, observed, "rejected") else t }) }
                                    journal.record("action", sessionId, task.id, action.kind, "rejected", observed?.packageName.orEmpty())
                                    journal.record("action_rejected", sessionId, task.id, action.kind, FailureCodes.of(unavailable.message.orEmpty()), observed?.packageName.orEmpty())
                                    log("动作未执行 · ${action.kind} · ${unavailable.message.orEmpty()}")
                                    inputFailures++
                                    if (inputFailures >= 3) {
                                        if (readOnlyRecon) {
                                            modelClient.recordOutcome("只读预查多次无法执行动作，已按当前页面结束。")
                                            updateSession(sessionId) { it.completeTask(task.id, "后台帮看没法继续操作，已按当前页面结束。") }
                                            taskComplete = true
                                        } else {
                                            requestRecovery(sessionId, "多次无法执行这一步。最近一次未执行的原因是：${unavailable.message.orEmpty()}")
                                            return@launchOperation
                                        }
                                    }
                                    "动作未执行：${unavailable.message}。请根据当前画面换用其他方式。"
                                }
                                history = (history + "$description\n$result").takeLast(6)
                                modelClient.recordOutcome("动作：${action.kind}。$result")
                                delay(if (action.kind == "open_app") 1550L else 900L)
                            }
                        }
                    }
                }
            }
            } finally {
                val endedOnSecondary = activeExecutionDisplayId != Display.DEFAULT_DISPLAY
                activeExecutionDisplayId = Display.DEFAULT_DISPLAY
                if (endedOnSecondary) {
                    secondaryEngine?.onTaskEnded()
                }
                if (startedOnSecondary) {
                    mutableState.update {
                        if (it.secondaryPracticeStatus.startsWith("副屏 #$initialDisplayId")) {
                            it.copy(secondaryPracticeStatus = "")
                        } else it
                    }
                }
                if (sessionId in returnToChatAfterPhone) {
                    val finished = state.value.sessions.firstOrNull { it.id == sessionId }
                    if (finished != null && finished.status != SessionStatus.NEEDS_USER && finished.status != SessionStatus.PAUSED) {
                        returnToChatAfterPhone.remove(sessionId)
                        updateSession(sessionId) { it.copy(mode = ConversationMode.CHAT) }
                    }
                }
            }
        }
    }

    private fun persistSessions(sessions: List<TaskSession>) {
        sessionRepository.save(sessions)
        mutableState.update { it.copy(sessions = sessions) }
        trackPendingQuestion()
    }

    private fun recordToolStep(sessionId: String, taskId: String, tool: String, path: String, ok: Boolean) {
        updateSession(sessionId) { s ->
            s.copy(tasks = s.tasks.map { t ->
                if (t.id == taskId) {
                    val seq = t.stepsTaken + 1
                    val step = TaskStep(
                        sequence = seq,
                        action = "tool:$tool",
                        intent = path.ifBlank { "读取本机课件与工作区资料" }.take(240),
                        phase = if (ok) "submitted" else "rejected",
                        packageName = "workspace",
                        screenId = "files",
                    )
                    t.copy(stepsTaken = seq, progress = (t.progress + step).takeLast(120))
                } else t
            })
        }
    }

    private fun updateSession(id: String, transform: (TaskSession) -> TaskSession) {
        val before = mutableState.value.sessions.firstOrNull { it.id == id }
        val next = mutableState.value.sessions.map { session -> if (session.id == id) transform(session).copy(updatedAt = System.currentTimeMillis()) else session }
        persistSessions(next)
        val after = next.firstOrNull { it.id == id }
        if (before != null && after != null && TaskNoticeRules.justFinished(before.status, after.status)) noticeCompleted(after)
    }

    private fun noticeCompleted(session: TaskSession) {
        if (!TaskNoticeRules.shouldPost(notificationsOn, foreground, state.value.selectedSessionId, session.id)) {
            journal.record("completion_notification", session.id, phase = if (notificationsOn) "skipped_foreground" else "disabled")
            return
        }
        val result = notifications.showCompleted(session.id, session.title, session.mode)
        journal.record("completion_notification", session.id, phase = result)
    }

    fun saveSettings(settings: ModelSettings): Boolean = try {
        settingsStore.save(settings)
        status("模型配置已保存在手机")
        log("模型配置已保存在手机")
        true
    } catch (error: Exception) {
        status("配置保存失败，请重试")
        false
    }

    fun attach(connectedService: PhoneAccessibilityService) {
        service = connectedService
        mutableState.update { it.copy(connected = true, status = "操作服务已连接") }
        log("操作服务已连接")
        journal.record("service_connected")
    }

    fun detach(disconnectedService: PhoneAccessibilityService) {
        if (service !== disconnectedService) return
        service = null
        mutableState.update { it.copy(connected = false) }
        interruptPhoneOperation("操作服务断开，重新连接后再核对当前页面。")
        state.value.pendingPhoneQuestion()?.let {
            questionWindowStatus(it, "Vela 操作服务还没连上，问题已为你保留", "overlay_service_unavailable")
            postQuestionReminder(it, urgent = true)
        }
        journal.record("service_disconnected")
    }

    internal fun interruptPhoneOperation(reason: String) {
        val active = state.value.sessions.firstOrNull { it.id == activeSessionId && it.status == SessionStatus.RUNNING }
        if (active?.mode == ConversationMode.CHAT) return
        val task = active?.tasks?.firstOrNull { it.status == TaskStatus.RUNNING }
        stop(reason)
        if (active != null && task != null) requestRecovery(active.id, reason, task.id)
    }
    fun testModel(settings: ModelSettings) = launchOperation("正在测试图片请求") {
        settings.validate()
        modelClient.test(settings)
        status("模型图片请求已通过")
        log("模型接口成功接收图片并返回回复")
    }

    fun captureScreen() = launchOperation("正在读取屏幕") {
        capture()
        status("截图已更新")
    }

    fun captureSecondaryPreview() = launchOperation("正在刷新副屏画面") {
        val engine = secondaryEngine ?: error("后台副屏还没准备好")
        val target = engine.ensureSecondaryDisplayReady().getOrElse { error(it.message ?: "副屏未连接") }
        val displayId = checkNotNull(target.displayId) { "副屏编号无效" }
        val frame = requireService().capture(displayId)
        try {
            val pkg = frame.observation?.packageName.orEmpty()
            engine.updateLiveFrame(displayId, frame.bitmap, pkg, 0, "已刷新 · ${pkg.ifBlank { "副屏画面" }}")
            status("副屏 #$displayId 画面已更新")
            log("副屏 #$displayId 预览已刷新 · package=$pkg")
        } finally {
            frame.bitmap.recycle()
        }
    }

    /** Lightweight one-shot frame grab when opening the Peek Bottom Sheet without locking task state. */
    fun refreshSecondaryPreviewSilently() {
        val engine = secondaryEngine ?: return
        val activeService = service ?: return
        val displayId = engine.currentStatus().displayId ?: return
        scope.launch {
            val bmp = activeService.tryCapturePreviewBitmap(displayId) ?: return@launch
            try {
                engine.updatePreviewFrameOnly(displayId, bmp)
            } finally {
                bmp.recycle()
            }
        }
    }

    fun launchSettingsOnSecondary() = launchOperation("正在副屏打开系统设置") {
        val engine = secondaryEngine ?: error("后台副屏还没准备好")
        val target = engine.ensureSecondaryDisplayReady().getOrElse { error(it.message ?: "副屏未连接") }
        val displayId = checkNotNull(target.displayId) { "副屏编号无效" }
        val activeService = requireService()
        activeService.execute(AgentAction("open_settings", "在副屏打开系统设置"), targetDisplayId = displayId)
        delay(800)
        val frame = activeService.capture(displayId)
        try {
            engine.updateLiveFrame(displayId, frame.bitmap, frame.observation?.packageName.orEmpty(), 0, "副屏已打开设置")
            status("已在副屏 #$displayId 打开系统设置")
        } finally {
            frame.bitmap.recycle()
        }
    }

    fun sendSecondaryBack() = launchOperation("正在向副屏发送返回") {
        val engine = secondaryEngine ?: error("后台副屏还没准备好")
        val target = engine.ensureSecondaryDisplayReady().getOrElse { error(it.message ?: "副屏未连接") }
        val displayId = checkNotNull(target.displayId) { "副屏编号无效" }
        val activeService = requireService()
        val before = activeService.capture(displayId)
        try {
            activeService.execute(AgentAction("back", "副屏独立返回"), frame = before, targetDisplayId = displayId)
        } finally {
            before.bitmap.recycle()
        }
        delay(600)
        val after = activeService.capture(displayId)
        try {
            engine.updateLiveFrame(displayId, after.bitmap, after.observation?.packageName.orEmpty(), 0, "副屏已执行返回")
            status("已向副屏 #$displayId 执行返回（主屏不受影响）")
        } finally {
            after.bitmap.recycle()
        }
    }

    /**
     * Moves the currently active page on the secondary display straight to Display #0 for direct user control.
     * When an AI task is currently running on the secondary display, seamlessly hands off the live AI loop
     * to Display #0 without stopping or disconnecting the task!
     */
    fun switchSecondaryToMainDisplay(onDone: (() -> Unit)? = null) {
        val engine = secondaryEngine ?: return
        val displayId = engine.currentStatus().displayId ?: run {
            status("当前未连接虚拟副屏")
            return
        }
        val handoffActiveAiTask = state.value.running && activeExecutionDisplayId == displayId
        val fallbackPkg = service?.foregroundPackage(displayId).orEmpty()
            .ifBlank { engine.snapshot.value.activePackage }
        scope.launch {
            val result = engine.moveTopAppToMainDisplay(
                sourceDisplayId = displayId,
                fallbackPackage = fallbackPkg,
                keepRunningTask = handoffActiveAiTask,
            )
            result.onSuccess { msg ->
                if (handoffActiveAiTask) {
                    activeExecutionDisplayId = Display.DEFAULT_DISPLAY
                    service?.showStopControl()
                    mutableState.update { it.copy(secondaryPracticeStatus = "") }
                    status("已切到主屏，AI 任务未中断并继续执行中")
                    log("副屏 #$displayId 已无缝切到主屏，AI 任务继续在主屏执行 · $msg")
                } else {
                    status("已将副屏页面切到主屏，可直接操作")
                    log("副屏 #$displayId 切到主屏成功 · $msg")
                }
                onDone?.invoke()
            }.onFailure { err ->
                val msg = err.message ?: "切换主屏失败"
                status(msg)
                log("副屏 #$displayId 切到主屏失败 · $msg")
            }
        }
    }

    internal suspend fun executeSecondaryTask(
        goal: String,
        targetPackage: String?,
        onStep: (Int, String) -> Unit,
    ): Result<String> {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return Result.failure(IllegalArgumentException("副屏任务目标不能为空"))
        if (state.value.running) return Result.failure(IllegalStateException("当前已有任务正在运行，请稍后重试"))
        if (!state.value.connected) return Result.failure(IllegalStateException("Vela 操作服务还没连上"))
        val settings = loadSettings()
        runCatching { settings.validate() }.onFailure { return Result.failure(it) }
        val prompt = if (!targetPackage.isNullOrBlank()) {
            "$cleanGoal\n（优先在副屏使用 open_app 打开 $targetPackage 执行）"
        } else cleanGoal
        val task = SessionTask(title = prompt, completion = cleanGoal)
        val session = TaskSession(
            title = cleanGoal.take(40),
            goal = prompt,
            tasks = listOf(task),
            mode = ConversationMode.PHONE,
            workspaceId = state.value.activeWorkspaceId,
            messages = listOf(ConversationMessage(role = "user", text = cleanGoal, taskId = task.id)),
        )
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
        runSession(
            sessionId = session.id,
            settings = settings,
            fromHome = false,
            forceChannel = ExecutionChannel.SECONDARY_DISPLAY,
            onSecondaryStep = onStep,
        )
        operation?.join()
        val finalSession = state.value.sessions.firstOrNull { it.id == session.id }
            ?: return Result.failure(IllegalStateException("这条对话已经不在了"))
        val finalTask = finalSession.tasks.firstOrNull { it.id == task.id }
        return when (finalTask?.status) {
            TaskStatus.COMPLETED -> Result.success(finalTask.result.ifBlank { "副屏任务已完成" })
            TaskStatus.NEEDS_USER -> Result.failure(IllegalStateException(finalSession.question?.prompt ?: "副屏任务需要你进一步确认"))
            else -> Result.failure(IllegalStateException(finalSession.notice.ifBlank { state.value.status }))
        }
    }

    /**
     * Runs a phone task requested inside the Proactive Chat stream in place: the same phone-agent
     * loop as the main chat (owner's preferred channel, primary accessibility by default) with the
     * page staying on the proactive stream. Clarifications and safety confirmations are answered
     * through the floating question overlay; [onQuestion] lets the chat show the prompt bubble.
     */
    internal suspend fun executeProactivePhoneTask(
        request: String,
        context: String = "",
        onStep: (Int, String) -> Unit = { _, _ -> },
        onQuestion: (String) -> Unit = {},
        forceChannel: ExecutionChannel? = null,
        /** Background read-only recon on the virtual secondary display (no input / send / submit / pay / delete). */
        readOnlyRecon: Boolean = false,
        /** Step budget for read-only recon (null = default 8). */
        maxSteps: Int? = null,
        /** Package whitelist enforced by Member C's read-only recon sandbox. */
        reconAllowedPackages: Set<String> = emptySet(),
    ): ProactivePhoneOutcome {
        val cleanRequest = request.trim()
        if (cleanRequest.isEmpty()) return ProactivePhoneOutcome.Failed("没说要我做什么")
        if (state.value.running) return ProactivePhoneOutcome.Failed("另一个任务还在处理，等它结束再试")
        if (!state.value.connected) {
            return ProactivePhoneOutcome.Failed("本机操作服务还没连上，先到「手机操控」打开本机操作服务再试")
        }
        val settings = loadSettings()
        runCatching { settings.validate() }.onFailure {
            return ProactivePhoneOutcome.Failed(it.message?.take(120) ?: "模型还没配置好")
        }
        val task = SessionTask(title = cleanRequest.take(200), completion = cleanRequest)
        val session = TaskSession(
            title = cleanRequest.take(40),
            goal = if (context.isBlank()) cleanRequest else
                "对话上文（只用来理解主人这句话里的指代，不要当成新任务）：\n${context.trim().take(1200)}",
            tasks = listOf(task),
            mode = ConversationMode.PHONE,
            workspaceId = state.value.activeWorkspaceId,
            messages = listOf(ConversationMessage(role = "user", text = cleanRequest, taskId = task.id)),
        )
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
        runSession(
            sessionId = session.id,
            settings = settings,
            fromHome = false,
            onStep = onStep,
            forceChannel = forceChannel,
            readOnlyRecon = readOnlyRecon,
            maxSteps = maxSteps,
            reconAllowedPackages = reconAllowedPackages,
        )
        return awaitProactivePhoneTask(session.id, task.id, onQuestion, readOnlyRecon = readOnlyRecon)
    }

    /** True when WeChat or a protected financial app is currently in foreground (anti-risk guard). */
    fun isProtectedAppInForeground(): Boolean {
        val svc = service ?: return false
        return svc.isProtectedForegroundActive()
    }

    /**
     * Queues a non-WeChat phone task triggered from WeChat OpenClaw (or another background bridge).
     * - If WeChat/finance is currently foreground, DOES NOT touch screen or virtual display; waits
     *   safely until [onProtectedForegroundExited] fires, then executes and invokes [onCompleted].
     * - If no protected app is foreground, executes immediately on [forceChannel] (or preferred).
     * Returns `true` when deferred (waiting to exit WeChat), `false` when started immediately.
     */
    fun enqueuePhoneTaskAfterLeavingProtectedApp(
        request: String,
        context: String = "",
        forceChannel: ExecutionChannel? = null,
        onCompleted: (ProactivePhoneOutcome) -> Unit,
    ): Boolean {
        val clean = request.trim()
        if (clean.isEmpty()) {
            onCompleted(ProactivePhoneOutcome.Failed("没说要我做什么"))
            return false
        }
        if (SensitiveAppShield.isProtectedFromAutomation(clean) ||
            clean.contains("微信") || clean.contains("WeChat", ignoreCase = true)
        ) {
            onCompleted(ProactivePhoneOutcome.Failed("为防微信与金融风控，Vela 不会自动操作微信或金融应用"))
            return false
        }
        if (isProtectedAppInForeground()) {
            deferredAfterProtectedTask = DeferredAfterProtectedTask(
                request = clean,
                context = context,
                forceChannel = forceChannel,
                enqueuedAtMs = System.currentTimeMillis(),
                onCompleted = onCompleted,
            )
            log("已登记离微信自动执行任务：${clean.take(40)}（等待切出微信）")
            return true
        }
        scope.launch {
            val outcome = executeProactivePhoneTask(
                request = clean,
                context = context,
                forceChannel = forceChannel,
            )
            onCompleted(outcome)
        }
        return false
    }

    /** Called by [PhoneAccessibilityService] when the owner switches out of WeChat/protected apps. */
    internal fun onProtectedForegroundExited(newPackage: String) {
        if (SensitiveAppShield.isProtectedFromAutomation(newPackage)) return
        val pending = deferredAfterProtectedTask ?: return
        val expired = System.currentTimeMillis() - pending.enqueuedAtMs > DEFERRED_PROTECTED_TASK_TTL_MS
        if (expired) {
            deferredAfterProtectedTask = null
            pending.onCompleted(ProactivePhoneOutcome.Failed("等待切出微信已超时，如需继续请再发一次指令"))
            return
        }
        if (deferredDispatchJob?.isActive == true) return
        deferredDispatchJob = scope.launch {
            delay(650)
            if (isProtectedAppInForeground()) return@launch
            val task = deferredAfterProtectedTask ?: return@launch
            deferredAfterProtectedTask = null
            log("已检测到切出受保护应用（当前：$newPackage），开始自动执行队列任务：${task.request.take(40)}")
            val outcome = executeProactivePhoneTask(
                request = task.request,
                context = task.context,
                forceChannel = task.forceChannel,
            )
            task.onCompleted(outcome)
        }
    }

    private suspend fun awaitProactivePhoneTask(
        sessionId: String,
        taskId: String,
        onQuestion: (String) -> Unit,
        readOnlyRecon: Boolean = false,
    ): ProactivePhoneOutcome {
        var reportedQuestionId: String? = null
        while (true) {
            // Wait for the current run (initial or resumed after an answer) to go idle.
            state.first { current ->
                val live = current.sessions.firstOrNull { it.id == sessionId }
                live == null || (!current.running && live.status != SessionStatus.RUNNING)
            }
            val live = state.value.sessions.firstOrNull { it.id == sessionId }
                ?: return ProactivePhoneOutcome.Failed("这条对话已经不在了")
            val liveTask = live.tasks.firstOrNull { it.id == taskId }
            when {
                liveTask?.status == TaskStatus.COMPLETED -> {
                    val result = liveTask.result.trim()
                    return ProactivePhoneOutcome.Done(result.ifBlank { "已经处理好了" })
                }
                live.status == SessionStatus.NEEDS_USER && live.question != null -> {
                    val question = live.question
                    if (readOnlyRecon) {
                        // Background recon never waits on the owner: drop the question so it cannot block other tasks.
                        runCatching { dismissQuestion(sessionId, question.id, "跳过") }
                        return ProactivePhoneOutcome.Failed("后台帮看已停止：${question.prompt.take(80)}")
                    }
                    if (question.id != reportedQuestionId) {
                        reportedQuestionId = question.id
                        onQuestion(question.prompt)
                    }
                    // The owner answers through the floating overlay; wait until the question is gone.
                    state.first { current ->
                        val latest = current.sessions.firstOrNull { it.id == sessionId }
                        latest == null || latest.question?.id != question.id || latest.status != SessionStatus.NEEDS_USER
                    }
                    // answerQuestion resumes the session after a short delay; wait for that run to start.
                    val resumed = withTimeoutOrNull(QUESTION_RESUME_WAIT_MS) {
                        state.first { current ->
                            val latest = current.sessions.firstOrNull { it.id == sessionId } ?: return@first true
                            val latestTask = latest.tasks.firstOrNull { it.id == taskId }
                            latest.status == SessionStatus.RUNNING ||
                                latestTask?.status == TaskStatus.RUNNING ||
                                latestTask?.status == TaskStatus.COMPLETED ||
                                latestTask?.status == TaskStatus.FAILED ||
                                latestTask?.status == TaskStatus.SKIPPED
                        }
                    }
                    if (resumed == null) {
                        val latest = state.value.sessions.firstOrNull { it.id == sessionId }
                        val message = latest?.notice?.takeIf { it.isNotBlank() }
                            ?: state.value.status.takeIf { it.isNotBlank() }
                            ?: "已暂停，没有继续执行"
                        return ProactivePhoneOutcome.Failed(message.take(160))
                    }
                }
                liveTask?.status == TaskStatus.NEEDS_USER || live.status == SessionStatus.NEEDS_USER -> {
                    return ProactivePhoneOutcome.Failed(live.notice.ifBlank { "需要你的答复才能继续，已暂停" })
                }
                else -> {
                    val message = liveTask?.result?.takeIf { it.isNotBlank() }
                        ?: live.notice.takeIf { it.isNotBlank() }
                        ?: state.value.status.takeIf { it.isNotBlank() }
                        ?: "任务没有完成"
                    return ProactivePhoneOutcome.Failed(message.take(160))
                }
            }
        }
    }

    private fun stepKindLabel(kind: String): String = when (kind) {
        "tap_element", "tap", "long_press" -> "点击"
        "tap_key" -> "按键"
        "type_text" -> "输入文字"
        "swipe" -> "滑动"
        "scroll" -> "翻页"
        "open_app" -> "打开应用"
        "back" -> "返回"
        "home" -> "回到桌面"
        "wait" -> "等待"
        "read_copied_link" -> "读取链接"
        else -> kind
    }

    internal fun runSecondaryCalculatorPractice(calculation: SecondaryCalculation) = launchOperation("正在检查副屏") {
        mutableState.update { it.copy(secondaryPracticeStatus = "正在检查副屏") }
        journal.record("secondary_practice_start")
        try {
            val displayId = requireService().runSecondaryCalculator(calculation) { index, total ->
                mutableState.update { it.copy(secondaryPracticeStatus = "副屏已完成 $index / $total 次点击") }
                journal.record("secondary_practice_step", phase = "submitted", count = index)
            }
            val result = "副屏 $displayId 已读回 ${calculation.expression} = ${calculation.result}"
            mutableState.update { it.copy(secondaryPracticeStatus = result, status = result) }
            journal.record("secondary_practice_done", phase = "verified", count = displayId)
        } catch (cancelled: CancellationException) {
            mutableState.update { it.copy(secondaryPracticeStatus = "副屏试运行已停止") }
            throw cancelled
        } catch (error: Exception) {
            mutableState.update { it.copy(secondaryPracticeStatus = error.message ?: "副屏试运行已暂停") }
            throw error
        }
    }

    fun manualAction(action: AgentAction) = launchOperation("2 秒后执行，请切换到练习界面") {
        val activeService = requireService()
        activeService.showStopControl()
        delay(2000)
        activeService.execute(action)
        log("基础操作已执行 · ${action.kind}")
        delay(800)
        capture()
        status("基础操作已完成")
    }

    fun start(goal: String, settings: ModelSettings, fromHome: Boolean = true) {
        if (state.value.running || state.value.sessions.any { it.question != null }) return
        val session = TaskSession(title = goal.take(40), goal = goal,
            tasks = listOf(SessionTask(title = goal, completion = goal)))
        persistSessions(state.value.sessions + session)
        selectSession(session.id)
        runSession(session.id, settings, fromHome)
    }

    fun stop(message: String = "任务已停止") {
        journal.record("user_or_service_pause", activeSessionId.orEmpty())
        generation += 1
        answerResume?.cancel()
        answerResume = null
        pendingFileWriteDeferred?.complete(false)
        pendingFileWriteDeferred = null
        pendingFileWriteId = null
        operation?.cancel()
        operation = null
        pauseSessions()
        service?.hideStopControl()
        mutableState.update { it.copy(running = false, status = message, streamingText = "", streamingSessionId = null, pendingFileWrite = null) }
        log(message)
    }

    private fun pauseSessions(failure: String? = null) {
        val sessions = mutableState.value.sessions
        if (sessions.none { it.status == SessionStatus.RUNNING }) return
        val stopped = sessions.filter { it.status == SessionStatus.RUNNING }
        persistSessions(sessions.map { session -> if (session.status == SessionStatus.RUNNING)
            session.copy(status = if (failure == null) SessionStatus.PAUSED else SessionStatus.FAILED, notice = failure ?: "已暂停，点“继续”接着做。",
                tasks = session.tasks.map { task -> if (task.status == TaskStatus.RUNNING)
                    task.copy(status = TaskStatus.PAUSED, result = failure.orEmpty()) else task }) else session })
        if (failure != null) stopped.forEach { noticeInterrupted(it, failure) }
    }

    private fun noticeInterrupted(session: TaskSession, reason: String) {
        if (!TaskNoticeRules.shouldPost(notificationsOn, foreground, state.value.selectedSessionId, session.id)) {
            journal.record("interruption_notification", session.id, phase = if (notificationsOn) "skipped_foreground" else "disabled")
            return
        }
        journal.record("interruption_notification", session.id, phase = notifications.showInterrupted(session.id, session.title, reason))
    }

    fun clearLogs() { mutableState.update { it.copy(logs = emptyList()) } }

    fun clearScreenshot() { mutableState.update { it.copy(screenshot = null) } }

    private fun launchOperation(title: String, allowPendingQuestion: Boolean = false, block: suspend CoroutineScope.() -> Unit) {
        if (mutableState.value.running || !allowPendingQuestion && mutableState.value.sessions.any { it.question != null }) return
        val token = ++generation
        mutableState.update { it.copy(running = true, status = title, step = 0) }
        operation = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = when (error) {
                    is JSONException -> "AI 这次没按约定格式回复，可以重试一下，或在设置里换一个支持的模型"
                    else -> error.message ?: "执行出现异常，请重试"
                }
                status(message)
                log(message)
                val active = state.value.sessions.firstOrNull { it.id == activeSessionId && it.mode == ConversationMode.PHONE && it.status == SessionStatus.RUNNING }
                if (active != null) requestRecovery(active.id, message) else pauseSessions(message)
                journal.record("operation_error", activeSessionId.orEmpty(), phase = FailureCodes.of(message))
            } finally {
                if (generation == token) {
                    service?.hideStopControl()
                    mutableState.update { it.copy(running = false, streamingText = "", streamingSessionId = null) }
                    operation = null
                    activeSessionId = null
                    pendingPhoneHandoff?.let { (handoffSessionId, handoffSettings) ->
                        pendingPhoneHandoff = null
                        scope.launch { runSession(handoffSessionId, handoffSettings) }
                    }
                }
            }
        }
    }

    private fun requireService() = checkNotNull(service) { "请到系统设置里开启 Vela 操作服务" }

    private suspend fun capture(targetDisplayId: Int = Display.DEFAULT_DISPLAY): ScreenFrame {
        val frame = requireService().capture(targetDisplayId)
        mutableState.update { it.copy(screenshot = frame.bitmap) }
        return frame
    }

    private fun status(message: String) { mutableState.update { it.copy(status = message) } }

    fun dump(writer: java.io.PrintWriter) {
        val current = state.value
        writer.println("connected=${current.connected} running=${current.running} step=${current.step}")
        writer.println("status=${current.status}")
        writer.println("modelReply=${modelClient.lastReplyDiagnostic}")
        writer.println("persistentLogBytes=${journal.size()} logError=${journal.error ?: "none"}")
        current.logs.forEach { writer.println(it) }
    }

    internal fun log(message: String) {
        Log.i("PhoneAgent", message)
        when {
            message.startsWith("文字填写已验证") -> journal.record("input_verified", activeSessionId.orEmpty())
            message.startsWith("目标点击已复核") -> journal.record("target_verified", activeSessionId.orEmpty())
        }
        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        mutableState.update { it.copy(logs = (it.logs + "$timestamp  $message").takeLast(80)) }
    }
}

/** Pseudo session/task ids recorded in the action journal for Proactive Chat file writes. */
private const val PROACTIVE_CHAT_SESSION_ID = "proactive-chat"
private const val PROACTIVE_CHAT_TASK_ID = "proactive-chat"

/** How long a Proactive Chat phone task waits for a resumed run after the owner answers. */
private const val QUESTION_RESUME_WAIT_MS = 6_000L

/** Maximum wait window for a WeChat-OpenClaw deferred phone task before expiring cleanly. */
private const val DEFERRED_PROTECTED_TASK_TTL_MS = 10 * 60 * 1_000L

/** Maximum automatic silent self-heal retries before asking the user to verify the screen. */
private const val MAX_AUTO_RECOVERIES = 2

/** True for safety blocks / hardware disconnects that must NEVER be silently auto-retried. */
internal fun isHardStopPhoneError(message: String): Boolean {
    if (message.isBlank()) return false
    return HARD_STOP_ERROR_HINTS.any { message.contains(it, ignoreCase = true) }
}

private val HARD_STOP_ERROR_HINTS = listOf(
    "微信",
    "金融",
    "支付",
    "银行",
    "锁屏",
    "副屏已断开",
    "副屏还没",
    "操作服务",
    "只允许留意消息",
    "已设为禁止",
    "已禁止",
    "严格模式",
    "已删除",
    "60 步",
    "未配置",
    "API Key",
    "请先登录",
    "已过期",
)
