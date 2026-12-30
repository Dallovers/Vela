package com.dallovers.phoneagent.proactive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.ProactiveChatRunner
import com.dallovers.phoneagent.ProactivePhoneOutcome
import com.dallovers.phoneagent.ProactiveStreamingTransport
import com.dallovers.phoneagent.ProactiveWebToolExecutor
import com.dallovers.phoneagent.UserUploadedFilesRegistry
import com.dallovers.phoneagent.WorkspacePaths
import com.dallovers.phoneagent.autonomy.AttachmentContentExtractor
import com.dallovers.phoneagent.autonomy.CalendarSlot
import com.dallovers.phoneagent.autonomy.ClawBotInboundMessage
import com.dallovers.phoneagent.autonomy.ExtractionStatus
import com.dallovers.phoneagent.autonomy.CrossSourceContext
import com.dallovers.phoneagent.autonomy.DailyDigestContext
import com.dallovers.phoneagent.autonomy.DigestKind
import com.dallovers.phoneagent.autonomy.ImapMailConfig
import com.dallovers.phoneagent.autonomy.ImapMailReader
import com.dallovers.phoneagent.autonomy.ImapReadResult
import com.dallovers.phoneagent.autonomy.MemoryCandidate
import com.dallovers.phoneagent.autonomy.OpenClawIntent
import com.dallovers.phoneagent.autonomy.OpenClawPhoneIntentRouter
import com.dallovers.phoneagent.autonomy.OpenClawPhoneRouteDecision
import com.dallovers.phoneagent.autonomy.OpenClawScreenPreference
import com.dallovers.phoneagent.autonomy.toProactiveSignal
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.WatchdogTask
import com.dallovers.phoneagent.autonomy.WorkspaceAttachmentIndex
import com.dallovers.phoneagent.autonomy.applyCandidate
import com.dallovers.phoneagent.secondary.ExecutionChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wires the proactive triggers at process start. Called from [AgentApplication.onCreate],
 * [VelaNotificationListenerService.onListenerConnected] and [ProactivePatrolWorker.doWork];
 * idempotent and safe to call from any thread.
 *
 * Besides scheduling the patrol work and registering the screenshot watcher, it observes
 * the notification history: aggregated same-thread candidates from
 * [LocalBriefingSynthesizer.threadProposals] are persisted into [ProactiveStore] and,
 * when a model is configured, polished once by [ProactiveNarrator]. Any failure leaves
 * the deterministic template card in place.
 */
object ProactiveRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val synthesizer = LocalBriefingSynthesizer()
    private val narrationAttempted = ConcurrentHashMap.newKeySet<String>()
    private val timeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)

    @Volatile
    private var observing = false

    @Volatile
    private var lastCalendarCheckAt = 0L

    @Volatile
    private var lastAutonomyPassAt = 0L

    @Volatile
    private var reconRunner: ProactiveReconRunner? = null
    private val reconConsidered = ConcurrentHashMap.newKeySet<String>()
    private val reconPassRunning = AtomicBoolean(false)
    private val watchdogPassRunning = AtomicBoolean(false)
    private val weChatBotPollingStarted = AtomicBoolean(false)
    /** Per-user conversation memory for the official WeChat OpenClaw bot (persisted to disk). */
    private val weChatBotTurns = ConcurrentHashMap<String, ArrayDeque<Pair<String, String>>>()
    private val weChatBotTurnsLoaded = AtomicBoolean(false)
    private val weChatBotTurnsFileLock = Any()
    private val weChatBotProcessedIds = ConcurrentHashMap.newKeySet<String>()
    private val weChatBotProcessedIdsLoaded = AtomicBoolean(false)
    private val weChatBotProcessedFileLock = Any()

    fun start(context: Context) {
        val app = context.applicationContext as? AgentApplication ?: return
        runCatching { ScreenshotWatcher.register(app) }
        runCatching { ProactiveScheduler.sync(app, app.proactiveStore.state.value) }
        if (observing) return
        synchronized(this) {
            if (observing) return
            observing = true
            scope.launch {
                app.proactiveStore.state.collect { snapshot ->
                    runCatching { ProactiveScheduler.sync(app, snapshot) }
                    runCatching { ScreenshotWatcher.register(app) }
                    runCatching { maybeCheckCalendarSoon(app, snapshot) }
                    runCatching { maybeRunAutonomyPass(app, snapshot) }
                    runCatching { maybeReconNewProposals(app, snapshot) }
                }
            }
            scope.launch {
                app.notificationHistory.records.collect { records ->
                    runCatching { refreshThreadProposals(app, records) }
                }
            }
            scope.launch {
                lastCalendarCheckAt = System.currentTimeMillis()
                runCatching { submitCalendarSoon(app) }
            }
            // v5 scheduled direct lookup: SMS inbox scan + subscribed announcement pages.
            scope.launch {
                while (isActive) {
                    runCatching { runScheduledRecon(app) }
                    delay(RECON_INTERVAL_MS)
                }
            }
            // v0.6 delegated watchdog periodic patrol (L1 public web + L3 whitelisted secondary display).
            scope.launch {
                delay(WATCHDOG_INITIAL_DELAY_MS)
                while (isActive) {
                    runCatching { runScheduledWatchdogs(app) }
                    delay(WATCHDOG_POLL_INTERVAL_MS)
                }
            }
            // v9 official WeChat ClawBot (iLink Bot) long-polling loop.
            startWeChatBotPolling(app)
        }
    }

    /** Ensures the official WeChat ClawBot long-polling loop is running after a fresh QR bind. */
    fun wakeWeChatBotPolling(app: AgentApplication) {
        startWeChatBotPolling(app)
    }

    private fun loadPersistedWeChatIds(app: AgentApplication) {
        if (!weChatBotProcessedIdsLoaded.compareAndSet(false, true)) return
        runCatching {
            val file = File(app.filesDir, WXBOT_PROCESSED_IDS_FILE)
            if (file.isFile) {
                file.readLines(Charsets.UTF_8)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .takeLast(MAX_PERSISTED_WXBOT_IDS)
                    .forEach { weChatBotProcessedIds.add(it) }
            }
        }
    }

    private fun markWeChatMessageProcessed(app: AgentApplication, id: String): Boolean {
        if (id.isBlank()) return true
        loadPersistedWeChatIds(app)
        if (!weChatBotProcessedIds.add(id)) return false
        runCatching {
            synchronized(weChatBotProcessedFileLock) {
                val file = File(app.filesDir, WXBOT_PROCESSED_IDS_FILE)
                val existing = if (file.isFile) {
                    file.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
                } else emptyList()
                val updated = (existing + id).distinct().takeLast(MAX_PERSISTED_WXBOT_IDS)
                file.writeText(updated.joinToString("\n"), Charsets.UTF_8)
            }
        }
        return true
    }

    private fun loadPersistedWeChatTurns(app: AgentApplication) {
        if (!weChatBotTurnsLoaded.compareAndSet(false, true)) return
        runCatching {
            val file = File(app.filesDir, WXBOT_TURNS_FILE)
            if (!file.isFile) return
            val loaded = decodeWeChatTurnsJson(file.readText(Charsets.UTF_8))
            loaded.forEach { (userKey, list) ->
                val deque = weChatBotTurns.computeIfAbsent(userKey) { ArrayDeque() }
                synchronized(deque) {
                    if (deque.isEmpty()) list.takeLast(12).forEach { deque.addLast(it) }
                }
            }
        }
    }

    private fun savePersistedWeChatTurns(app: AgentApplication) {
        runCatching {
            synchronized(weChatBotTurnsFileLock) {
                val snapshot = LinkedHashMap<String, List<Pair<String, String>>>()
                weChatBotTurns.forEach { (userKey, deque) ->
                    val copy = synchronized(deque) { deque.toList().takeLast(12) }
                    if (copy.isNotEmpty()) snapshot[userKey] = copy
                }
                val file = File(app.filesDir, WXBOT_TURNS_FILE)
                val tmp = File(app.filesDir, "$WXBOT_TURNS_FILE.tmp")
                tmp.writeText(encodeWeChatTurnsJson(snapshot), Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(encodeWeChatTurnsJson(snapshot), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    private fun startWeChatBotPolling(app: AgentApplication) {
        if (!weChatBotPollingStarted.compareAndSet(false, true)) return
        loadPersistedWeChatIds(app)
        loadPersistedWeChatTurns(app)
        scope.launch {
            var backoffMs = 2_000L
            while (isActive) {
                val cfg = app.weChatBotAccountStore.config()
                val token = app.weChatBotAccountStore.loadBotToken()?.trim().orEmpty()
                if (!cfg.enabled || token.isEmpty()) {
                    backoffMs = 2_000L
                    delay(4_000L)
                    continue
                }
                val updates = runCatching {
                    app.weChatBotClient.getUpdates(
                        botToken = token,
                        baseUrl = cfg.baseUrl,
                        cursor = cfg.updatesCursor,
                    )
                }.getOrNull()
                if (updates == null) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2L).coerceAtMost(30_000L)
                    continue
                }
                if (updates.sessionPaused) {
                    app.weChatBotAccountStore.saveConfig(cfg.copy(enabled = false))
                    val pauseId = "wxbot-paused-${System.currentTimeMillis() / 3_600_000L}"
                    if (!app.proactiveStore.hasProposal(pauseId)) {
                        val notice = ProactiveProposal(
                            id = pauseId,
                            source = SignalSource.NOTIFICATION,
                            sourceLabel = "微信助手",
                            title = "微信官方助手需要重新扫码",
                            summary = updates.errorMessage.ifBlank { "微信助手登录已暂停，到「微信官方助手」重新扫一次码就能恢复。" },
                            recommendedPrompt = "帮我检查微信官方助手绑定状态",
                            level = AutonomyLevel.L2_PROPOSE,
                            category = ProactiveCategory.SOCIAL,
                            situation = "微信官方助手登录已暂停，重新扫码后可继续接收你转发的聊天和文件。",
                            assistantPitch = "微信那边的登录状态暂停了，点主动页左下角「+ → 微信官方助手」重新扫一次码就能马上续上。",
                            sourceApp = "微信助手",
                            conversationKey = "wxbot|session-paused",
                        )
                        app.proactiveStore.upsertProposal(notice)
                    }
                    delay(6_000L)
                    continue
                }
                if (!updates.success) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2L).coerceAtMost(30_000L)
                    continue
                }
                backoffMs = 2_000L
                // Persist cursor IMMEDIATELY so an app restart or slow LLM/CDN reply never re-fetches this batch.
                if (updates.cursor.isNotBlank() && updates.cursor != cfg.updatesCursor) {
                    app.weChatBotAccountStore.updateCursor(updates.cursor)
                }
                val now = System.currentTimeMillis()
                val quiet = ProactiveCategoryClassifier.inQuietHours(now, app.ownerMemoryStore.profile.value.quietHours)
                updates.messages.forEach { msg ->
                    app.weChatBotAccountStore.updateLastConversation(msg.fromUserId, msg.contextToken)
                    // v10/v11: decrypt WeChat CDN attachments into workspace + extract text or vision data URL.
                    val ingested = ingestWeChatAttachment(app, msg)
                    val attachedName = ingested?.fileName
                    val rawSignal = msg.toProactiveSignal(nowMillis = now)
                    val signal = if (attachedName != null) {
                        val extraText = ingested.extractedText.takeIf { it.isNotBlank() }?.let { "\n【附件摘要】${it.take(800)}" }.orEmpty()
                        rawSignal.copy(content = (rawSignal.content + "\n【微信附件：$attachedName】$extraText").take(4000))
                    } else rawSignal
                    val id = signal.dedupKey
                    if (markWeChatMessageProcessed(app, id)) {
                        val userText = msg.text.trim()
                        // v0.8 + v13: WeChat OpenClaw messages are routed by Member C's
                        // OpenClawPhoneIntentRouter (pure intent / screen / shield decision);
                        // only plain chat is recorded into the hub as a lightweight card.
                        val decision: OpenClawPhoneRouteDecision? = if (ingested == null) {
                            val weChatForeground = runCatching { app.controller.isProtectedAppInForeground() }.getOrDefault(false)
                            val secondaryReady = runCatching { app.secondaryEngine.currentStatus().available }.getOrDefault(false)
                            OpenClawPhoneIntentRouter().parse(
                                message = userText,
                                weChatInForeground = weChatForeground,
                                secondaryReady = secondaryReady,
                            )
                        } else {
                            null
                        }
                        val chatOnly = decision == null || decision.intent == OpenClawIntent.CHAT_ONLY
                        val shouldTrackInHub = chatOnly &&
                            shouldRecordWeChatMessageInHub(userText, ingested != null)
                        if (shouldTrackInHub && !app.proactiveStore.hasProposal(id)) {
                            val digest = signal.content.replace('\n', ' ').trim().take(160)
                            val attachmentHint = if (attachedName != null) "微信官方通道 · 附件：$attachedName" else "微信官方通道 · 零风控直收"
                            val prompt = buildString {
                                append("根据我从微信转发过来的内容「${signal.title}」（${digest.take(140)}）")
                                if (attachedName != null) append("以及附件「$attachedName」")
                                append("，帮我提炼重点、标出截止时间并列成待办。")
                            }
                            val base = ProactiveProposal(
                                id = id,
                                source = SignalSource.NOTIFICATION,
                                sourceLabel = "微信助手",
                                title = signal.title.take(60),
                                summary = digest.ifBlank { signal.title },
                                recommendedPrompt = prompt,
                                relatedAttachmentHint = attachmentHint,
                                level = AutonomyLevel.L2_PROPOSE,
                                preferSecondaryDisplay = true,
                                createdAt = now,
                                situation = "${signal.title}${if (digest.isNotBlank()) "——$digest" else ""}".take(240),
                                assistantPitch = "收到你从微信转发来的「${signal.title}」了！已经整理进主动中心，点一下就能让我帮你拆待办或加进日历。",
                                suggestedActions = listOf(
                                    ProposalActionOption(
                                        label = "帮我理要点",
                                        prompt = "帮我梳理这条从微信转发来的内容重点和待办：${signal.title}\n$digest",
                                        kind = ProposalActionOption.KIND_CHAT,
                                    ),
                                ),
                                conversationSeed = "微信转发内容：${signal.title}。$digest" + if (attachedName != null) "（附件：$attachedName）" else "",
                                contextSummary = signal.content.take(2000),
                                sourceApp = "微信助手",
                                conversationKey = "wxbot|${msg.fromUserId}|$id",
                                directSource = "wxbot",
                                reconSummary = digest.take(400),
                            )
                            val categorized = base.copy(
                                category = if (quiet) ProactiveCategory.ARCHIVED else ProactiveCategoryClassifier.classify(base),
                            )
                            app.proactiveStore.recordSignal(signal, categorized)
                            // Owner is already chatting with OpenClaw in WeChat — do NOT echo a redundant Android notification.
                        }
                        if (msg.fromUserId.isNotBlank() && msg.contextToken.isNotBlank()) {
                            when {
                                decision?.intent == OpenClawIntent.BLOCKED_BY_SHIELD -> {
                                    val refusal = decision.blockedReason.ifBlank { decision.confirmation }
                                        .ifBlank { "这个涉及微信或金融应用，为了防风控我不能自动操作它们。" }
                                    sendWeChatBotReply(app, msg.fromUserId, msg.contextToken, refusal)
                                }
                                decision == null ||
                                    decision.intent == OpenClawIntent.CHAT_ONLY ||
                                    shouldRouteOpenClawThroughLlmTools(userText, decision) -> {
                                    val replyText = buildSmartWeChatBotReply(app, msg, ingested, now)
                                    sendWeChatBotReply(app, msg.fromUserId, msg.contextToken, replyText)
                                }
                                else -> handleOpenClawPhoneTask(app, msg, userText, decision)
                            }
                        }
                    }
                }
                delay(600L)
            }
        }
    }

    private data class IngestedWeChatAttachment(
        val fileName: String,
        val extractedText: String = "",
        val imageDataUrls: List<String> = emptyList(),
        val unreadableHint: String = "",
    )

    private fun shouldRecordWeChatMessageInHub(text: String, hasAttachment: Boolean): Boolean {
        if (hasAttachment) return true
        val clean = text.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return false
        val casualGreetings = setOf(
            "hi", "hello", "hey", "你好", "您好", "在吗", "在不在", "早", "早安", "晚安",
            "谢谢", "感谢", "好的", "好", "ok", "okay", "收到", "测试", "test", "哈哈", "哈哈哈",
        )
        if (clean in casualGreetings) return false
        if (clean.length >= 24) return true
        val trackKeywords = listOf("截止", "作业", "通知", "考试", "会议", "日程", "提醒", "取件", "快递", "报名", "提交", "ddl", "群公告", "转发")
        return trackKeywords.any { clean.contains(it) }
    }

    private suspend fun buildSmartWeChatBotReply(
        app: AgentApplication,
        msg: ClawBotInboundMessage,
        ingested: IngestedWeChatAttachment?,
        now: Long,
    ): String {
        val userKey = msg.fromUserId.ifBlank { "owner" }
        val userText = buildString {
            val clean = msg.text.trim()
            if (clean.isNotBlank()) append(clean)
            if (ingested != null) {
                if (isNotEmpty()) append('\n')
                append("（附带文件：").append(ingested.fileName).append("）")
                if (ingested.extractedText.isNotBlank()) {
                    append("\n文件内容摘录：\n").append(ingested.extractedText.take(2400))
                } else if (ingested.imageDataUrls.isNotEmpty()) {
                    append("\n（已将文件页面渲染为高清图片附上，请直接识图阅读并提炼重点）")
                } else if (ingested.unreadableHint.isNotBlank()) {
                    append("\n【系统说明：").append(ingested.unreadableHint).append("】")
                }
            }
        }.ifBlank { "（收到一条空消息）" }

        val settings = runCatching { app.controller.loadSettings() }.getOrNull()
        if (settings != null && settings.endpoint.isNotBlank() && settings.model.isNotBlank()) {
            loadPersistedWeChatTurns(app)
            val historyDeque = weChatBotTurns.computeIfAbsent(userKey) { ArrayDeque() }
            val historySnapshot = synchronized(historyDeque) { historyDeque.toList() }
            val systemPrompt = buildString {
                append(
                    "你是 Vela，主人的私人手机助手，正在微信官方助手聊天窗口里和主人自然交流。" +
                        "请像真人助理一样直接、简洁、有温度地回复（通常 1–4 句话，避免长篇大论和机械模板话）。" +
                        "严禁复读「收到啦，已经记进 Vela 主动中心」这种固定话术！" +
                        "如果主人只是打招呼（如 hello / 你好 / 在吗），就自然亲切地打招呼并问有什么需要帮忙；" +
                        "如果主人发了图片、文件、通知或问今日安排/消息，直接看懂内容并提炼重点、截止时间或行动建议回复主人。" +
                        "严禁编造不存在的日程，也绝不要声称自己自动点击或操作了微信。"
                )
                val ownerSummary = runCatching { app.ownerMemoryStore.profile.value.toPromptSummary() }.getOrDefault("")
                if (ownerSummary.isNotBlank()) append("\n\n【主人资料与偏好】\n").append(ownerSummary.take(500))
                val props = app.proactiveStore.state.value.proposals.take(5)
                if (props.isNotEmpty()) {
                    append("\n\n【Vela 近期记录的要事】")
                    props.forEach { p ->
                        append("\n- [").append(p.sourceLabel.ifBlank { p.source.label }).append("] ")
                            .append(p.title.take(40)).append("：").append(p.summary.take(100))
                    }
                }
                val notifs = app.notificationHistory.records.value
                    .filter { it.postedAt <= now }
                    .sortedByDescending { it.postedAt }
                    .take(8)
                if (notifs.isNotEmpty()) {
                    append("\n\n【今日最近通知】")
                    notifs.forEach { n ->
                        append("\n- [").append(n.appLabel).append("] ")
                            .append(n.threadLabel.take(20)).append("：")
                            .append(n.text.ifBlank { n.title }.replace('\n', ' ').take(80))
                    }
                }
            }
            val messages = org.json.JSONArray()
                .put(org.json.JSONObject().put("role", "system").put("content", systemPrompt))
            historySnapshot.takeLast(6).forEachIndexed { idx, (role, content) ->
                val budget = if (idx >= historySnapshot.takeLast(6).size - 4) 6000 else 1500
                messages.put(org.json.JSONObject().put("role", role).put("content", content.take(budget)))
            }
            if (ingested != null && ingested.imageDataUrls.isNotEmpty()) {
                val parts = org.json.JSONArray()
                    .put(org.json.JSONObject().put("type", "text").put("text", userText))
                ingested.imageDataUrls.forEach { url ->
                    parts.put(
                        org.json.JSONObject()
                            .put("type", "image_url")
                            .put("image_url", org.json.JSONObject().put("url", url)),
                    )
                }
                messages.put(org.json.JSONObject().put("role", "user").put("content", parts))
            } else {
                messages.put(org.json.JSONObject().put("role", "user").put("content", userText))
            }

            val openClawPhoneExecutor = com.dallovers.phoneagent.ProactivePhoneToolExecutor { goal, _, _ ->
                if (SensitiveAppShield.isProtectedFromAutomation(goal) ||
                    goal.contains("微信") || goal.contains("WeChat", ignoreCase = true)
                ) {
                    ProactivePhoneOutcome.Failed("为防微信与金融风控，Vela 不会自动操作微信或金融应用")
                } else {
                    val preferPrimary = goal.contains("主屏") || goal.contains("主界面")
                    val channel = if (preferPrimary) ExecutionChannel.MAIN_SCREEN else ExecutionChannel.SECONDARY_DISPLAY
                    val channelText = channelLabel(channel)
                    val deferred = app.controller.enqueuePhoneTaskAfterLeavingProtectedApp(
                        request = goal.trim().take(500),
                        context = "来自微信官方助手的手机任务（$channelText）",
                        forceChannel = channel,
                    ) { outcome ->
                        val resultText = formatOpenClawPhoneOutcome(outcome, channelText)
                        scope.launch {
                            runCatching { sendWeChatBotReply(app, msg.fromUserId, msg.contextToken, resultText) }
                        }
                    }
                    if (deferred) {
                        ProactivePhoneOutcome.Done("已排好任务：为防微信风控，等你切出微信（回桌面或切其他 App）后我马上在${channelText}帮你办，办完把结果发回这里")
                    } else {
                        ProactivePhoneOutcome.Done("已经在${channelText}开始处理，完成后我会立刻把结果发回这里")
                    }
                }
            }

            val llmReply = runCatching {
                val runner = ProactiveChatRunner(
                    transport = ProactiveStreamingTransport(
                        dshTokenProvider = { app.deepSeekAccount.tokenOrNull() },
                    ),
                )
                runner.run(
                    messages = messages,
                    settings = settings.copy(thinking = false),
                    tools = null,
                    onDelta = {},
                    onStep = {},
                    phoneExecutor = openClawPhoneExecutor,
                    webExecutor = DefaultProactiveWebTools(app.filesDir, context = app),
                )
            }.getOrNull()?.trim().orEmpty()

            if (llmReply.isNotBlank()) {
                val cleanReply = ProactiveReplyPolish.polish(llmReply).ifBlank { llmReply }
                synchronized(historyDeque) {
                    historyDeque.addLast("user" to userText.take(6000))
                    historyDeque.addLast("assistant" to cleanReply.take(2400))
                    while (historyDeque.size > 12) historyDeque.removeFirst()
                }
                savePersistedWeChatTurns(app)
                return cleanReply
            }
        }

        // Graceful fallback only when offline or model is not configured yet.
        val low = msg.text.trim().lowercase(Locale.ROOT)
        return when {
            low in setOf("hi", "hello", "hey", "你好", "您好", "在吗") ->
                "嗨，我在呢！现在手机上的 Vela 暂时还没连上在线模型，先到 Vela 里登录 DeepSeek 账号后，我就能在这里直接和你聊和帮你看文件啦。"
            ingested != null ->
                "收到你发来的「${ingested.fileName}」啦，已经存进工作区；等 Vela 连上模型后我就能直接帮你读内容提要点。"
            else ->
                "收到啦，不过 Vela 这边暂时没连上模型，先帮你记下来，联网后再整理。"
        }
    }

    /**
     * v10/v11 WeChat CDN attachment decryption: downloads + decrypts the inbound media through
     * C's [com.dallovers.phoneagent.autonomy.WeChatClawBotClient.fetchAttachment], saves it in
     * the default workspace, and prepares either a compressed JPEG data URL (for native vision)
     * or pure-JDK extracted text (for Office/TXT/MD/PDF files).
     */
    private fun ingestWeChatAttachment(app: AgentApplication, msg: ClawBotInboundMessage): IngestedWeChatAttachment? {
        if (msg.media == null) return null
        val result = runCatching { app.weChatBotClient.fetchAttachment(msg) }.getOrNull() ?: return null
        if (!result.success) return null
        val attachment = result.attachment ?: return null
        if (attachment.bytes.isEmpty()) return null
        val savedName = runCatching {
            val root = WorkspacePaths.root(app.filesDir, WorkspacePaths.DEFAULT)
            if (!root.exists() && !root.mkdirs()) return null
            val baseName = sanitizeAttachmentName(attachment.fileName)
            var target = File(root, baseName)
            if (target.exists()) {
                val dot = baseName.lastIndexOf('.')
                val stem = if (dot > 0) baseName.substring(0, dot) else baseName
                val ext = if (dot > 0) baseName.substring(dot) else ""
                target = File(root, "${stem.take(60)}-${msg.msgId.takeLast(6).ifBlank { "wx" }}$ext")
            }
            if (target.canonicalFile.parentFile != root.canonicalFile) return null
            target.writeBytes(attachment.bytes)
            UserUploadedFilesRegistry(File(app.filesDir, "vela_user_uploads.json"))
                .add(WorkspacePaths.DEFAULT, target.name)
            target.name
        }.getOrNull() ?: return null

        val ext = savedName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val isImage = attachment.mimeType.startsWith("image/") ||
            ext in setOf("png", "jpg", "jpeg", "webp")
        val isPdf = ext == "pdf" || attachment.mimeType.equals("application/pdf", ignoreCase = true)

        if (!matchesExpectedFileSignature(attachment.bytes, savedName)) {
            return IngestedWeChatAttachment(
                fileName = savedName,
                unreadableHint = "文件「$savedName」在微信传输解密后格式校验未通过（可能加密或格式不兼容），请勿编造内容；如实提醒主人可在 Vela 对话页直接上传原文件或发关键页截图。",
            )
        }

        val imageDataUrls = mutableListOf<String>()
        if (isImage) {
            runCatching { encodeImageBytesForVision(attachment.bytes) }.getOrNull()?.let { imageDataUrls += it }
        }
        var extractedText = if (!isImage) {
            runCatching {
                val extracted = AttachmentContentExtractor().extract(attachment.bytes, savedName)
                if (extracted.status == ExtractionStatus.OK && !isLikelyGarbledText(extracted.text)) {
                    extracted.text.take(3000)
                } else ""
            }.getOrDefault("")
        } else ""

        // Chinese / scanned / CIDFont PDFs often fail pure-JDK text extraction; render pages via Android PdfRenderer for native vision!
        if (isPdf && extractedText.isBlank()) {
            imageDataUrls += renderPdfPagesForVision(app, attachment.bytes, maxPages = 3)
        }

        val unreadableHint = if (!isImage && extractedText.isBlank() && imageDataUrls.isEmpty()) {
            "「$savedName」暂无法直接解析出清晰文字（老版 .doc 或加密文档常见），请如实告诉主人另存为 .docx / PDF 或发关键页截图。"
        } else ""

        return IngestedWeChatAttachment(
            fileName = savedName,
            extractedText = extractedText,
            imageDataUrls = imageDataUrls,
            unreadableHint = unreadableHint,
        )
    }

    /** Renders up to [maxPages] PDF pages into white-background JPEG data URLs using Android's built-in PdfRenderer. */
    private fun renderPdfPagesForVision(app: AgentApplication, pdfBytes: ByteArray, maxPages: Int = 3): List<String> {
        val tempFile = runCatching { File.createTempFile("wx_pdf_", ".pdf", app.cacheDir) }.getOrNull() ?: return emptyList()
        return try {
            tempFile.writeBytes(pdfBytes)
            val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val count = minOf(renderer.pageCount, maxPages).coerceAtLeast(0)
                    val urls = ArrayList<String>(count)
                    for (index in 0 until count) {
                        renderer.openPage(index).use { page ->
                            val scale = (1120f / page.width.coerceAtLeast(1)).coerceIn(1f, 2.2f)
                            val w = (page.width * scale).toInt().coerceIn(320, 1400)
                            val h = (page.height * scale).toInt().coerceIn(320, 2000)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val out = java.io.ByteArrayOutputStream()
                                if (bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)) {
                                    val jpeg = out.toByteArray()
                                    if (jpeg.size <= 1_400_000) {
                                        urls += "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)
                                    }
                                }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                    urls
                }
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun encodeImageBytesForVision(rawBytes: ByteArray): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (maxSide / sample > 1280) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            rawBytes,
            0,
            rawBytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            },
        ) ?: return null
        return try {
            val out = java.io.ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)) return null
            val jpeg = out.toByteArray()
            if (jpeg.size > 1_800_000) null
            else "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    private fun sanitizeAttachmentName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(80)
        return cleaned.ifBlank { "微信附件" }
    }

    /** Pushes a daily digest or important update back to the bound official WeChat ClawBot chat. */
    private fun pushDigestToWeChatBot(app: AgentApplication, title: String, body: String) {
        val cfg = app.weChatBotAccountStore.config()
        val token = app.weChatBotAccountStore.loadBotToken()?.trim().orEmpty()
        if (!cfg.enabled || token.isEmpty() || cfg.lastUserId.isBlank() || cfg.lastContextToken.isBlank()) return
        val content = buildString {
            if (title.isNotBlank()) append(title.trim()).append('\n')
            append(body.trim())
        }.trim()
        if (content.isEmpty()) return
        scope.launch {
            runCatching {
                app.weChatBotClient.sendMessage(
                    botToken = token,
                    baseUrl = cfg.baseUrl,
                    toUserId = cfg.lastUserId,
                    contextToken = cfg.lastContextToken,
                    text = content,
                )
            }
        }
    }

    /**
     * v0.8 + v13 WeChat OpenClaw → real phone task, driven by Member C's
     * [OpenClawPhoneIntentRouter] decision:
     *  - [OpenClawIntent.EXECUTE_PHONE] only; the router already refused shielded targets;
     *  - [OpenClawPhoneRouteDecision.confirmation] is sent first as the natural ack;
     *  - [OpenClawPhoneRouteDecision.canExecuteNow] runs now; [OpenClawPhoneRouteDecision.mustDeferUntilExitWeChat]
     *    registers with [com.dallovers.phoneagent.AgentController.enqueuePhoneTaskAfterLeavingProtectedApp]
     *    so the task starts once the owner leaves WeChat, and the result is pushed back into the chat;
     *  - secondary display missing (`canExecuteNow == false`, no defer flag) only sends the router's
     *    「后台副屏还没连上…」 hint and does not touch the phone.
     */
    private fun handleOpenClawPhoneTask(
        app: AgentApplication,
        msg: ClawBotInboundMessage,
        userText: String,
        decision: OpenClawPhoneRouteDecision,
    ) {
        val toUserId = msg.fromUserId
        val contextToken = msg.contextToken
        val channel = openClawChannel(decision.screenPreference)
        val channelLabel = channelLabel(channel)
        if (decision.confirmation.isNotBlank()) {
            sendWeChatBotReply(app, toUserId, contextToken, decision.confirmation)
        }
        if (!decision.canExecuteNow && !decision.mustDeferUntilExitWeChat) {
            return
        }
        runCatching {
            app.controller.enqueuePhoneTaskAfterLeavingProtectedApp(
                request = userText.trim().take(500),
                context = "来自微信官方助手的手机任务（$channelLabel）",
                forceChannel = channel,
            ) { outcome ->
                val resultText = formatOpenClawPhoneOutcome(outcome, channelLabel)
                scope.launch {
                    runCatching { sendWeChatBotReply(app, toUserId, contextToken, resultText) }
                }
            }
        }.onFailure { error ->
            sendWeChatBotReply(
                app,
                toUserId,
                contextToken,
                "这次没办成：${error.message?.take(120) ?: "任务没排上"}",
            )
        }
    }

    private fun sendWeChatBotReply(
        app: AgentApplication,
        toUserId: String,
        contextToken: String,
        text: String,
    ) {
        if (text.isBlank() || toUserId.isBlank() || contextToken.isBlank()) return
        val cfg = app.weChatBotAccountStore.config()
        val token = app.weChatBotAccountStore.loadBotToken()?.trim().orEmpty()
        if (!cfg.enabled || token.isEmpty()) return
        runCatching {
            app.weChatBotClient.sendMessage(
                botToken = token,
                baseUrl = cfg.baseUrl,
                toUserId = toUserId,
                contextToken = contextToken,
                text = text,
            )
        }
    }

    /** v0.8「副屏看一眼」: owner-initiated read-only look at a folded notification on the secondary display. */
    fun requestSecondaryPeek(context: Context, proposal: ProactiveProposal): Boolean {
        val app = context.applicationContext as? AgentApplication ?: return false
        val pkg = proposal.sourceApp.trim()
        if (pkg.isBlank() || pkg == "com.tencent.mm" || SensitiveAppShield.isProtectedFromAutomation(pkg)) return false
        // v13: C's NotificationExcerptFormatter is the single source of truth for peek eligibility.
        if (NotificationDryGoods.fromProposal(proposal)?.canOfferSecondaryPeek != true) return false
        if (proposal.reconSteps > 0 || proposal.mayHaveClearedOriginUnread) return false
        val ready = runCatching { app.secondaryEngine.currentStatus().available }.getOrDefault(false)
        if (!ready) return false
        scope.launch {
            runCatching {
                val label = runCatching { ProactiveSignalPolicy.appLabel(pkg) }.getOrDefault(pkg).ifBlank { pkg }
                val input = ReconInput(
                    packageName = pkg,
                    title = proposal.title.take(60),
                    body = proposal.contextSummary.ifBlank { proposal.summary },
                )
                val goal = ReconPlanner.buildGoal(label, input)
                var steps = 0
                val outcome = app.controller.executeProactivePhoneTask(
                    request = goal,
                    context = "从主动卡片点「副屏看一眼」的只读预查",
                    onStep = { step, _ -> if (step > steps) steps = step },
                    forceChannel = ExecutionChannel.SECONDARY_DISPLAY,
                    readOnlyRecon = true,
                    maxSteps = ReconPlanner.MAX_STEPS,
                    reconAllowedPackages = app.proactiveStore.state.value.recon.reconApps + pkg,
                )
                if (outcome is ProactivePhoneOutcome.Done) {
                    var updated: ProactiveProposal? = null
                    app.proactiveStore.updateProposal(proposal.id) { current ->
                        if (current.status != ProposalStatus.PENDING) return@updateProposal current
                        current.copy(
                            reconSteps = maxOf(steps, 1),
                            reconSummary = outcome.summary.trim().take(600),
                            mayHaveClearedOriginUnread = true,
                        ).also { updated = it }
                    }
                    updated?.let { runCatching { app.proactiveNotifications.notifyProposal(it) } }
                }
            }
        }
        return true
    }

    /**
     * Re-checks the upcoming calendar whenever the owner enables the calendar rule (or any
     * other store change happens), throttled to once a minute so state writes from a
     * submitted signal can never loop.
     */
    private fun maybeCheckCalendarSoon(app: AgentApplication, snapshot: ProactiveSnapshot) {
        if (snapshot.rules.none { it.enabled && it.source == SignalSource.CALENDAR }) return
        val now = System.currentTimeMillis()
        if (now - lastCalendarCheckAt < CALENDAR_CHECK_INTERVAL_MS) return
        lastCalendarCheckAt = now
        submitCalendarSoon(app, now)
    }

    /**
     * Turns aggregated notification threads into pending proposals. Same-id candidates are
     * skipped so a narrated card is never overwritten by its template; a newer aggregate
     * for the same conversation replaces the stale pending card (see
     * [ProactiveStore.upsertProposal]).
     */
    fun refreshThreadProposals(
        app: AgentApplication,
        records: List<NotificationRecord> = app.notificationHistory.records.value,
        now: Long = System.currentTimeMillis(),
    ) {
        app.proactiveStore.pruneStaleBriefProposals(now)
        val snapshot = app.proactiveStore.state.value
        val quietHours = app.ownerMemoryStore.profile.value.quietHours
        val quietNow = ProactiveCategoryClassifier.inQuietHours(now, quietHours)
        val candidates = synthesizer.threadProposals(records, snapshot.pendingProposals, app.feedbackLedger, now)
        candidates.forEach { proposal ->
            if (snapshot.proposals.any { it.id == proposal.id }) return@forEach
            val classified = if (proposal.category == ProactiveCategory.ALL) {
                proposal.copy(category = ProactiveCategoryClassifier.classify(proposal, quietHours = quietNow))
            } else proposal
            app.proactiveStore.upsertProposal(classified)
            if (narrationAttempted.add(classified.id)) {
                // v0.6 0-Token local-first: ordinary thread cards keep the local template and
                // never call ProactiveNarrator. Only urgent rules or focus apps (not in
                // cooldown) may spend model tokens to polish the card.
                val allowModel = BackgroundTokenPolicy.shouldNarrateThread(
                    proposal = classified,
                    urgent = BackgroundTokenPolicy.proposalLooksUrgent(classified),
                    inCooldown = false,
                    focusPackages = com.dallovers.phoneagent.TokenPolicyRuntime.focusApps(),
                )
                if (!allowModel) {
                    if (!quietNow) runCatching { app.proactiveNotifications.notifyProposal(classified) }
                } else {
                    scope.launch {
                        val narrated = runCatching { narrateProposal(app, classified) }.getOrNull()
                        // Quiet hours: still record the reminder (archived), just never ring the phone.
                        if (!quietNow) runCatching { app.proactiveNotifications.notifyProposal(narrated ?: classified) }
                    }
                }
            }
        }
    }

    /** Submits a CALENDAR signal for each event that starts within the lead window. */
    fun submitCalendarSoon(app: AgentApplication, now: Long = System.currentTimeMillis()) {
        val rule = app.proactiveStore.state.value.rules.firstOrNull {
            it.enabled && it.source == SignalSource.CALENDAR
        } ?: return
        val events = CalendarTool.upcoming(app, now, CalendarSoonPlanner.DEFAULT_LEAD_MS)
        CalendarSoonPlanner.due(events, now).forEach { candidate ->
            val start = Instant.ofEpochMilli(candidate.beginAt).atZone(ZoneId.systemDefault()).format(timeFormatter)
            val content = buildString {
                append("将在 ").append(candidate.minutesUntil).append(" 分钟后（").append(start).append("）开始")
                if (candidate.location.isNotBlank()) append(" · 地点：").append(candidate.location.take(60))
            }
            app.proactiveHub.submit(
                source = SignalSource.CALENDAR,
                sourceApp = CALENDAR_APP,
                title = candidate.title,
                content = content,
                now = now,
                cooldownScope = "calendar:${rule.id}",
                dedupMaterial = "${candidate.title}|${candidate.beginAt}",
                cooldownWindowMs = 0L,
            )
        }
    }

    private suspend fun narrateProposal(app: AgentApplication, proposal: ProactiveProposal): ProactiveProposal? {
        val settings = runCatching { app.controller.loadSettings() }.getOrNull() ?: return null
        val narrated = app.proactiveNarrator.narrate(settings, proposal) ?: return null
        val updated = ProactiveNarration.applyTo(proposal, narrated)
        app.proactiveStore.updateProposal(proposal.id) { current ->
            ProactiveNarration.applyTo(current, narrated)
        }
        return updated
    }

    private fun maybeRunAutonomyPass(app: AgentApplication, snapshot: ProactiveSnapshot) {
        val now = System.currentTimeMillis()
        if (now - lastAutonomyPassAt < AUTONOMY_PASS_INTERVAL_MS) return
        lastAutonomyPassAt = now
        scope.launch {
            runCatching {
                val uploadedNames = UserUploadedFilesRegistry(File(app.filesDir, "vela_user_uploads.json"))
                    .list(WorkspacePaths.DEFAULT)
                    .toList()
                val upcomingEvents = CalendarTool.upcoming(app, now, 48L * 60L * 60L * 1000L)
                val profile = app.ownerMemoryStore.profile.value
                val quietNow = ProactiveCategoryClassifier.inQuietHours(now, profile.quietHours)

                // 1. Passive memory observation: silently learn low-risk courses from uploaded files/signals/calendar.
                val passiveCandidates = app.passiveMemoryObserver.observe(
                    uploadedFileNames = uploadedNames,
                    recentSignals = snapshot.signals.take(30),
                    calendarTitles = upcomingEvents.map { it.title },
                    currentProfile = profile,
                )
                passiveCandidates.filter { it.autoApplySafe }.forEach { item ->
                    applyCandidate(
                        app.ownerMemoryStore,
                        MemoryCandidate(
                            field = item.field,
                            proposedValue = item.proposedValue,
                            reason = item.reason,
                            confidence = item.confidence,
                            actionText = item.actionText,
                            appRulePolicy = item.appRulePolicy,
                        ),
                    )
                }
                app.passiveMemoryObserver.observeShortTermMemories(
                    recentSignals = snapshot.signals.take(20),
                    nowMillis = now,
                ).forEach { item -> app.shortTermMemoryStore.add(item) }

                // 2. Cross-source reasoning: surface schedule conflicts & hidden todos without noise.
                if (snapshot.signals.isEmpty() && upcomingEvents.isEmpty()) return@launch
                val context = CrossSourceContext(
                    signals = snapshot.signals.take(15),
                    calendarEvents = upcomingEvents.map {
                        CalendarSlot(it.title, it.beginAt, it.endAt, it.location)
                    },
                    attachments = WorkspaceAttachmentIndex(app).list(),
                    profile = app.ownerMemoryStore.profile.value,
                    shortTermMemories = app.shortTermMemoryStore.all(now),
                    nowMillis = now,
                )
                val nudges = app.crossSourcePlanner.plan(context)
                nudges.forEach { nudge ->
                    val stableId = "cross-${nudge.kind.name.lowercase(Locale.ROOT)}-${nudge.proposal.title.hashCode() and 0x7fffffff}"
                    if (app.proactiveStore.hasProposal(stableId)) return@forEach
                    val draft = nudge.proposal.copy(
                        id = stableId,
                        situation = nudge.proposal.title,
                        assistantPitch = nudge.proposal.summary,
                    )
                    val demoted = app.feedbackLedger.isDemoted(draft.sourceApp, draft.conversationKey)
                    val proposal = when {
                        quietNow || demoted -> draft.copy(category = ProactiveCategory.ARCHIVED)
                        draft.category == ProactiveCategory.ALL ->
                            draft.copy(category = ProactiveCategoryClassifier.classify(draft))
                        else -> draft
                    }
                    app.proactiveStore.upsertProposal(proposal)
                    if (!quietNow && !demoted) runCatching { app.proactiveNotifications.notifyProposal(proposal) }
                }

                // 3. Morning plan (07:30-10:30) / Evening wrap-up (20:00-22:30), at most once per day per kind.
                val zoned = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
                val minuteOfDay = zoned.hour * 60 + zoned.minute
                val digestKind = when (minuteOfDay) {
                    in (7 * 60 + 30)..(10 * 60 + 30) -> DigestKind.MORNING
                    in (20 * 60)..(22 * 60 + 30) -> DigestKind.EVENING
                    else -> null
                }
                if (digestKind != null && !quietNow) {
                    val dayKey = "%04d%02d%02d".format(zoned.year, zoned.monthValue, zoned.dayOfMonth)
                    val digestId = "daily-${digestKind.name.lowercase(Locale.ROOT)}-$dayKey"
                    if (!app.proactiveStore.hasProposal(digestId)) {
                        val todayDate = zoned.toLocalDate()
                        val tomorrowDate = todayDate.plusDays(1)
                        val todaySlots = upcomingEvents
                            .filter { Instant.ofEpochMilli(it.beginAt).atZone(ZoneId.systemDefault()).toLocalDate() == todayDate }
                            .map { CalendarSlot(it.title, it.beginAt, it.endAt, it.location) }
                        val tomorrowSlots = upcomingEvents
                            .filter { Instant.ofEpochMilli(it.beginAt).atZone(ZoneId.systemDefault()).toLocalDate() == tomorrowDate }
                            .map { CalendarSlot(it.title, it.beginAt, it.endAt, it.location) }
                        val digestContext = DailyDigestContext(
                            todayEvents = todaySlots,
                            tomorrowEvents = tomorrowSlots,
                            signals = snapshot.signals.take(15),
                            attachments = WorkspaceAttachmentIndex(app).list(),
                            profile = app.ownerMemoryStore.profile.value,
                            shortTermMemories = app.shortTermMemoryStore.all(now),
                            completedTitles = snapshot.proposals
                                .filter { it.status == ProposalStatus.COMPLETED || it.status == ProposalStatus.APPROVED }
                                .map { it.title },
                            pendingTitles = snapshot.pendingProposals.map { it.title },
                            nowMillis = now,
                        )
                        val digest = app.dailyOwnerDigestEngine.buildDigest(
                            kind = digestKind,
                            context = digestContext,
                        )
                        if (digest != null) {
                            val ready = digest.copy(id = digestId, category = ProactiveCategory.SCHEDULE)
                            app.proactiveStore.upsertProposal(ready)
                            runCatching { app.proactiveNotifications.notifyProposal(ready) }
                            val wxBody = if (digestKind == DigestKind.MORNING) {
                                app.dailyOwnerDigestEngine.generateWeChatDigest(digestContext, maxChars = 260)
                                    ?.takeIf { it.isNotBlank() }
                                    ?: ready.assistantPitch.ifBlank { ready.summary }
                            } else {
                                ready.assistantPitch.ifBlank { ready.summary }
                            }
                            runCatching { pushDigestToWeChatBot(app, ready.title, wxBody) }
                        }
                    }
                }
            }
        }
    }

    /**
     * Watches newly surfaced pending proposals (Member B v5, task 4): only proposals from a
     * recon-whitelisted app that are still incomplete are handed to the read-only secondary
     * display recon. Every proposal is considered at most once so state updates never loop.
     */
    private fun maybeReconNewProposals(app: AgentApplication, snapshot: ProactiveSnapshot) {
        val config = snapshot.recon
        if (!config.enabled) return
        snapshot.pendingProposals
            .filter {
                it.sourceApp in config.reconApps &&
                    it.reconSteps == 0 &&
                    !it.mayHaveClearedOriginUnread &&
                    it.id !in reconConsidered
            }
            .take(MAX_RECON_PER_EMISSION)
            .forEach { proposal ->
                if (!reconConsidered.add(proposal.id)) return@forEach
                scope.launch {
                    runCatching { reconRunnerFor(app).consider(proposal) }
                }
            }
    }

    private fun reconRunnerFor(app: AgentApplication): ProactiveReconRunner =
        reconRunner ?: synchronized(this) {
            reconRunner ?: ProactiveReconRunner(
                store = app.proactiveStore,
                postNotification = { proposal -> runCatching { app.proactiveNotifications.notifyProposal(proposal) } },
                secondaryReady = { runCatching { app.secondaryEngine.currentStatus().available }.getOrDefault(false) },
                batteryPercent = { batteryPercent(app) },
                quietNow = {
                    ProactiveCategoryClassifier.inQuietHours(
                        System.currentTimeMillis(),
                        app.ownerMemoryStore.profile.value.quietHours,
                    )
                },
                execute = { goal, onStep ->
                    app.controller.executeProactivePhoneTask(
                        request = goal,
                        onStep = onStep,
                        forceChannel = ExecutionChannel.SECONDARY_DISPLAY,
                        readOnlyRecon = true,
                        maxSteps = ReconPlanner.MAX_STEPS,
                        reconAllowedPackages = app.proactiveStore.state.value.recon.reconApps,
                    )
                },
                clock = { System.currentTimeMillis() },
            ).also { reconRunner = it }
        }

    private fun batteryPercent(context: Context): Int? = runCatching {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return@runCatching null
        val capacity = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        capacity.takeIf { it in 0..100 }
    }.getOrNull()

    /**
     * One scheduled direct-lookup pass (Member B v5, tasks 2/3): scans the SMS inbox when
     * enabled and fetches the owner's announcement pages plus public links found in recent
     * notifications. Runs from [start]'s 15-minute loop and from [ProactivePatrolWorker].
     * No-op while the master switch is off.
     */
    suspend fun runScheduledRecon(app: AgentApplication, now: Long = System.currentTimeMillis()) {
        val config = app.proactiveStore.state.value.recon
        val mailConfig = app.mailAccountStore.config()
        val mailReady = mailConfig.enabled && mailConfig.host.isNotBlank() && mailConfig.email.isNotBlank()
        if (!config.enabled && !mailReady) return
        if (!reconPassRunning.compareAndSet(false, true)) return
        try {
            val quiet = ProactiveCategoryClassifier.inQuietHours(now, app.ownerMemoryStore.profile.value.quietHours)
            val smsItems = if (config.enabled && config.smsEnabled) {
                runCatching { SmsInboxReader.read(app, now) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (config.enabled && config.smsEnabled) {
                runCatching { ingestSmsItems(app, smsItems, now, quiet) }
            }
            if (config.enabled && config.webLookupEnabled) {
                val smsUrls = smsItems.flatMap { WebSnippetPolicy.extractUrls(it.body) }
                val urls = (config.webSources + recentNotificationUrls(app, config.webSources, now) + smsUrls)
                    .distinct()
                    .take(MAX_URLS_PER_PASS)
                for (url in urls) {
                    runCatching { ingestWebSnippet(app, url, now, quiet) }
                }
            }
            if (mailReady) {
                runCatching { ingestImapMail(app, now, quiet) }
            }
        } finally {
            reconPassRunning.set(false)
        }
        runCatching { runScheduledWatchdogs(app, now) }
    }

    /**
     * Periodic patrol for delegated [WatchdogTask] items.
     * Enforces [SensitiveAppShield] and only uses safe read-only channels (L1 web + L3 whitelisted secondary display).
     */
    suspend fun runScheduledWatchdogs(app: AgentApplication, now: Long = System.currentTimeMillis()) {
        if (!watchdogPassRunning.compareAndSet(false, true)) return
        try {
            val watchdogStore = WatchdogStore(File(app.filesDir, "vela_watchdogs.json"))
            val quiet = ProactiveCategoryClassifier.inQuietHours(now, app.ownerMemoryStore.profile.value.quietHours)
            val runner = WatchdogPatrolRunner(
                store = watchdogStore,
                engine = app.watchdogEngine,
                fetchWebDigest = { url ->
                    val snippet = (WebSnippetFetcher.fetch(url) as? WebFetchResult.Success)?.snippet ?: return@WatchdogPatrolRunner null
                    "${snippet.title}\n${snippet.text.take(300)}".trim()
                },
                secondaryReady = {
                    runCatching { app.secondaryEngine.currentStatus().available }.getOrDefault(false)
                },
                allowedSecondaryPackages = {
                    app.proactiveStore.state.value.recon.reconApps
                        .filterNot { SensitiveAppShield.isProtectedFromAutomation(it) }
                        .toSet()
                },
                fetchSecondaryDigest = { task ->
                    if (SensitiveAppShield.isProtectedFromAutomation(task.targetPackage)) {
                        null
                    } else {
                        val goal = "只读查看「${task.title}」的最新变化，不要点击发送或修改任何内容。"
                        val outcome = runCatching {
                            app.controller.executeProactivePhoneTask(
                                request = goal,
                                forceChannel = ExecutionChannel.SECONDARY_DISPLAY,
                                readOnlyRecon = true,
                                maxSteps = ReconPlanner.MAX_STEPS,
                                reconAllowedPackages = app.proactiveStore.state.value.recon.reconApps
                                    .filterNot { SensitiveAppShield.isProtectedFromAutomation(it) }
                                    .toSet(),
                            )
                        }.getOrNull()
                        (outcome as? com.dallovers.phoneagent.ProactivePhoneOutcome.Done)?.summary
                    }
                },
                onTaskChanged = { task, newDigest, ts ->
                    publishWatchdogChange(app, task, newDigest, ts, quiet)
                },
            )
            runner.runDueTasks(now)
        } finally {
            watchdogPassRunning.set(false)
        }
    }

    private fun publishWatchdogChange(
        app: AgentApplication,
        task: WatchdogTask,
        newDigest: String,
        now: Long,
        quiet: Boolean,
    ) {
        val digestPreview = newDigest.replace('\n', ' ').trim().take(160)
        val stableId = "watchdog-${task.id}-${(digestPreview.hashCode() and 0x7fffffff)}"
        if (app.proactiveStore.hasProposal(stableId)) return
        val situation = "你委托盯梢的「${task.title}」有新变化${if (digestPreview.isNotBlank()) "：$digestPreview" else ""}"
        val base = ProactiveProposal(
            id = stableId,
            source = SignalSource.NOTIFICATION,
            sourceLabel = "委托盯梢",
            title = "「${task.title}」有更新",
            summary = situation.take(220),
            recommendedPrompt = "你帮我盯梢的「${task.title}」有了新变化（${digestPreview.take(120)}），帮我看看具体更新了什么。",
            relatedAttachmentHint = "后台只读巡检 · 未改动原内容",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            createdAt = now,
            situation = situation.take(240),
            assistantPitch = "帮你盯着的「${task.title}」刚刚有动静了" +
                (if (digestPreview.isNotBlank()) "：${digestPreview.take(80)}" else "") +
                "，点一下我帮你把变化理清楚。",
            suggestedActions = listOf(
                ProposalActionOption(
                    label = "帮我看看变化",
                    prompt = "帮我看看「${task.title}」刚刚更新的内容重点：${digestPreview.take(140)}",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            ),
            conversationSeed = "委托盯梢更新：${task.title}。${digestPreview.take(120)}",
            contextSummary = newDigest.take(1600),
            sourceApp = task.targetPackage.ifBlank { "watchdog" },
            conversationKey = "watchdog|${task.id}",
            directSource = "watchdog",
            reconSummary = digestPreview.take(400),
        )
        val proposal = base.copy(
            category = if (quiet) ProactiveCategory.ARCHIVED else ProactiveCategoryClassifier.classify(base),
        )
        app.proactiveStore.recordSignal(
            ProactiveSignal(
                id = stableId,
                source = SignalSource.NOTIFICATION,
                sourceApp = proposal.sourceApp,
                title = proposal.title,
                content = newDigest.take(4000),
                dedupKey = stableId,
                createdAt = now,
                sourceLabel = proposal.sourceLabel,
            ),
            proposal,
        )
        runCatching { VelaMascotOverlay.pulseNewMessage() }
        if (!quiet) {
            runCatching { app.proactiveNotifications.notifyProposal(proposal) }
            runCatching { pushDigestToWeChatBot(app, proposal.title, proposal.assistantPitch) }
        }
    }

    /** "现在帮我看一次" from the rules sheet. Returns false when both recon and read-only mail are off. */
    fun runReconNow(context: Context): Boolean {
        val app = context.applicationContext as? AgentApplication ?: return false
        val mailConfig = app.mailAccountStore.config()
        val mailReady = mailConfig.enabled && mailConfig.host.isNotBlank() && mailConfig.email.isNotBlank()
        if (!app.proactiveStore.state.value.recon.enabled && !mailReady) return false
        scope.launch { runCatching { runScheduledRecon(app) } }
        return true
    }

    /**
     * Read-only IMAP4rev1 patrol (Member C v7): uses EXAMINE + UID FETCH BODY.PEEK[] so the
     * server never sets the \Seen flag and the owner's unread red dot stays intact.
     */
    private fun ingestImapMail(app: AgentApplication, now: Long, quiet: Boolean) {
        val config = app.mailAccountStore.config()
        if (!config.enabled || config.host.isBlank() || config.email.isBlank()) return
        val authCode = app.mailAccountStore.loadAuthCode()?.trim().orEmpty()
        if (authCode.isEmpty()) return
        val result = ImapMailReader().read(
            ImapMailConfig(
                host = config.host,
                port = config.port,
                email = config.email,
                authCode = authCode,
            ),
            nowMillis = now,
        )
        val success = result as? ImapReadResult.Success ?: return
        success.signals.forEach { signal ->
            val id = signal.dedupKey.ifBlank { "mail-${signal.id}" }
            if (app.proactiveStore.hasProposal(id)) return@forEach
            val digest = signal.content.replace('\n', ' ').trim().take(160)
            val title = signal.title.take(60).ifBlank { "新邮件提醒" }
            val situation = "邮箱收到新邮件：$title${if (digest.isNotBlank()) "——$digest" else ""}"
            val base = ProactiveProposal(
                id = id,
                source = SignalSource.NOTIFICATION,
                sourceLabel = "邮箱 · 只看不标记",
                title = title,
                summary = situation.take(220),
                recommendedPrompt = "根据这封新邮件「$title」（${digest.take(120)}），帮我提炼要点、判断有没有截止时间或待办事项。",
                relatedAttachmentHint = "邮箱已帮你看过 · 未动原邮件",
                level = AutonomyLevel.L2_PROPOSE,
                preferSecondaryDisplay = true,
                createdAt = now,
                situation = situation.take(240),
                assistantPitch = "我帮你看了这封新邮件「$title」" +
                    (if (digest.isNotBlank()) "：${digest.take(80)}" else "") +
                    "，原邮箱红点没动。需要我帮你拆待办或记日历吗？",
                suggestedActions = listOf(
                    ProposalActionOption(
                        label = "帮我理一理",
                        prompt = "帮我把这封邮件「$title」的重点和待办列出来：${digest.take(120)}",
                        kind = ProposalActionOption.KIND_CHAT,
                    ),
                ),
                conversationSeed = "新邮件：$title。${digest.take(120)}",
                contextSummary = signal.content.take(1200),
                sourceApp = "邮箱",
                conversationKey = "mail|${config.email}|$id",
                directSource = "mail",
                reconSummary = digest.take(400),
            )
            val categorized = base.copy(
                category = if (quiet) ProactiveCategory.ARCHIVED else ProactiveCategoryClassifier.classify(base),
            )
            app.proactiveStore.recordSignal(signal, categorized)
            if (!quiet) runCatching { app.proactiveNotifications.notifyProposal(categorized) }
        }
    }

    private fun ingestSmsItems(app: AgentApplication, items: List<SmsItem>, now: Long, quiet: Boolean) {
        items.forEach { item ->
            val id = SmsInboxReader.dedupKey(item.recordId)
            if (app.proactiveStore.hasProposal(id)) return@forEach
            val signal = SmsInboxReader.toSignal(item, now)
            val proposal = SmsInboxReader.toProposal(item, now).let {
                if (quiet) it.copy(category = ProactiveCategory.ARCHIVED) else it
            }
            app.proactiveStore.recordSignal(signal, proposal)
            if (!quiet) runCatching { app.proactiveNotifications.notifyProposal(proposal) }
        }
    }

    /** Public links found in the last 24h of notification history (never re-fetches subscribed pages). */
    private fun recentNotificationUrls(app: AgentApplication, subscribed: List<String>, now: Long): List<String> {
        val since = now - URL_LOOKBACK_MS
        return app.notificationHistory.records.value
            .asSequence()
            .filter { it.postedAt >= since }
            .take(30)
            .flatMap { record -> WebSnippetPolicy.extractUrls("${record.title}\n${record.text}").asSequence() }
            .filter { it !in subscribed }
            .distinct()
            .take(MAX_AUTO_URLS_PER_PASS)
            .toList()
    }

    private suspend fun ingestWebSnippet(app: AgentApplication, url: String, now: Long, quiet: Boolean) {
        if (!WebSnippetPolicy.isSafePublicUrl(url)) return
        val id = "web-${WebSnippetPolicy.pageKey(url)}"
        val existing = app.proactiveStore.state.value.proposals.firstOrNull { it.id == id }
        if (existing != null && (existing.status != ProposalStatus.PENDING || existing.directSource != "web")) return
        val snippet = (WebSnippetFetcher.fetch(url) as? WebFetchResult.Success)?.snippet ?: return
        val digest = "${snippet.title}\n${snippet.text.take(300)}".trim()
        if (existing != null && existing.reconSummary == digest.take(400)) return
        val base = webProposal(id, url, snippet, now)
        val proposal = if (quiet) base.copy(category = ProactiveCategory.ARCHIVED) else base
        if (existing == null) {
            app.proactiveStore.recordSignal(
                ProactiveSignal(
                    id = id,
                    source = SignalSource.NOTIFICATION,
                    sourceApp = proposal.sourceApp,
                    title = proposal.title,
                    content = snippet.text.take(8000),
                    dedupKey = "web-${WebSnippetPolicy.pageKey(url)}",
                    createdAt = now,
                    sourceLabel = proposal.sourceLabel,
                ),
                proposal,
            )
        } else {
            app.proactiveStore.upsertProposal(proposal)
            app.proactiveStore.updateProposal(id) { proposal }
        }
        if (!quiet) runCatching { app.proactiveNotifications.notifyProposal(proposal) }
    }

    private fun webProposal(id: String, url: String, snippet: WebSnippet, now: Long): ProactiveProposal {
        val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
        val title = snippet.title.take(60).ifBlank { host.ifBlank { "公告网页更新" } }
        val cleanBody = WebSnippetFetcher.extractHumanSummary(snippet.text, maxChars = 140)
        val digest = cleanBody.ifBlank { snippet.text.replace('\n', ' ').trim().take(120) }
        val situation = if (digest.isNotBlank()) "$title：$digest" else "「$title」页面有更新"
        val base = ProactiveProposal(
            id = id,
            source = SignalSource.NOTIFICATION,
            sourceLabel = "公告网页",
            title = title,
            summary = situation.take(220),
            recommendedPrompt = "根据公告网页「$title」的内容（${digest.take(140)}），帮我用自然中文提炼核心要点和截止时间。",
            relatedAttachmentHint = "网页正文提取 · 仅读取公开页面",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            createdAt = now,
            situation = situation.take(240),
            assistantPitch = if (digest.isNotBlank()) {
                "「$title」核心摘要：$digest"
            } else {
                "「$title」有新内容更新，点下方可以让我帮你整理要点或记进日历。"
            },
            suggestedActions = listOf(
                ProposalActionOption(
                    label = "帮我理一理",
                    prompt = "请根据这个公告页面「$title」帮我梳理重点和下一步：${digest.take(120)}",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
                ProposalActionOption(
                    label = "打开原网页",
                    prompt = "帮我看看这个公告网页的完整内容并总结要点：$url",
                    kind = ProposalActionOption.KIND_LINK,
                ),
            ),
            conversationSeed = "公告网页有更新：$title。${digest.take(120)}",
            contextSummary = "来源：$url\n${snippet.text}".take(2000),
            sourceApp = "web:$host",
            conversationKey = "web|$host|$id",
            directSource = "web",
            reconSummary = digest.take(400),
        )
        return base.copy(category = ProactiveCategoryClassifier.classify(base))
    }

    private const val CALENDAR_APP = "calendar"
    private const val CALENDAR_CHECK_INTERVAL_MS = 60_000L
    private const val AUTONOMY_PASS_INTERVAL_MS = 120_000L
    private const val RECON_INTERVAL_MS = 15L * 60L * 1000L
    private const val WATCHDOG_INITIAL_DELAY_MS = 30_000L
    private const val WATCHDOG_POLL_INTERVAL_MS = 5L * 60L * 1000L
    private const val URL_LOOKBACK_MS = 24L * 60L * 60L * 1000L
    private const val MAX_URLS_PER_PASS = 8
    private const val MAX_AUTO_URLS_PER_PASS = 3
    private const val MAX_RECON_PER_EMISSION = 3
    private const val WXBOT_PROCESSED_IDS_FILE = "wxbot_processed_ids.txt"
    private const val WXBOT_TURNS_FILE = "wxbot_turns.json"
    private const val MAX_PERSISTED_WXBOT_IDS = 250
}

/**
 * Keeps context-dependent follow-ups ("再试一次", "导入日历", URLs, or actions without a named target app)
 * inside the LLM tool loop so persisted chat history + `add_calendar_events` / `fetch_url` / `watch_website`
 * / `run_phone_task` resolve the full intent instead of dispatching a blind "再试一次" phone task.
 */
internal fun shouldRouteOpenClawThroughLlmTools(
    userText: String,
    decision: OpenClawPhoneRouteDecision,
): Boolean {
    if (decision.intent == OpenClawIntent.BLOCKED_BY_SHIELD) return false
    val clean = userText.trim()
    if (clean.isEmpty()) return true
    if (OPENCLAW_LLM_TOOL_HINTS.containsMatchIn(clean)) return true
    if (clean.contains("http://", ignoreCase = true) || clean.contains("https://", ignoreCase = true)) return true
    if (decision.targetApp.isBlank()) return true
    return false
}

private val OPENCLAW_LLM_TOOL_HINTS = Regex(
    "日历|日程|提醒|再试|重试|再来一次|再导|继续|盯.*网站|监控.*网",
    RegexOption.IGNORE_CASE,
)

internal fun encodeWeChatTurnsJson(turnsByUser: Map<String, List<Pair<String, String>>>): String {
    val root = org.json.JSONObject()
    turnsByUser.forEach { (userKey, turns) ->
        val arr = org.json.JSONArray()
        turns.takeLast(12).forEach { (role, content) ->
            arr.put(org.json.JSONObject().put("role", role).put("content", content.take(6000)))
        }
        root.put(userKey, arr)
    }
    return root.toString()
}

internal fun decodeWeChatTurnsJson(raw: String): Map<String, List<Pair<String, String>>> {
    if (raw.isBlank()) return emptyMap()
    val root = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return emptyMap()
    val out = LinkedHashMap<String, List<Pair<String, String>>>()
    val keys = root.keys()
    while (keys.hasNext()) {
        val userKey = keys.next()
        val arr = root.optJSONArray(userKey) ?: continue
        val list = ArrayList<Pair<String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val role = item.optString("role").trim()
            val content = item.optString("content")
            if ((role == "user" || role == "assistant") && content.isNotBlank()) {
                list += role to content.take(6000)
            }
        }
        if (list.isNotEmpty()) out[userKey] = list.takeLast(12)
    }
    return out
}

/** Verifies magic bytes for known binary formats so corrupt/wrong-key WeChat attachments never turn into gibberish. */
internal fun matchesExpectedFileSignature(bytes: ByteArray, fileName: String): Boolean {
    if (bytes.size < 4) return false
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "pdf" -> {
            val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
            head.contains("%PDF-")
        }
        "docx", "xlsx", "pptx", "zip" ->
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
                (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())
        "png" ->
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        "jpg", "jpeg" ->
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        else -> true
    }
}

/** Detects raw binary/wrong-encoding gibberish (e.g. CIDFont PDF Latin-1 or U+FFFD replacement floods). */
internal fun isLikelyGarbledText(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return true
    var total = 0
    var replacementOrCtrl = 0
    var readable = 0
    for (ch in trimmed) {
        if (ch.isWhitespace()) continue
        total++
        val code = ch.code
        when {
            ch == '\uFFFD' || (code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') || code == 0x7F ->
                replacementOrCtrl++
            ch in '\u4E00'..'\u9FFF' || ch in '0'..'9' || ch in 'a'..'z' || ch in 'A'..'Z' ||
                ch in ".,!?;:()[]{}<>/-_+*= '\"，。！？；：（）【】《》、·—…@#%&￥$%" ->
                readable++
        }
    }
    if (total == 0) return true
    val badRatio = replacementOrCtrl.toDouble() / total
    val readableRatio = readable.toDouble() / total
    return badRatio > 0.05 || (total >= 20 && readableRatio < 0.55)
}

/** Maps C's v13 screen preference onto the execution channel used by the phone agent. */
internal fun openClawChannel(preference: OpenClawScreenPreference): ExecutionChannel =
    if (preference == OpenClawScreenPreference.PRIMARY) {
        ExecutionChannel.MAIN_SCREEN
    } else {
        ExecutionChannel.SECONDARY_DISPLAY
    }

private fun channelLabel(channel: ExecutionChannel): String =
    if (channel == ExecutionChannel.SECONDARY_DISPLAY) "副屏" else "主屏"

/** Owner-facing result line pushed back into the WeChat OpenClaw chat after a phone task. */
internal fun formatOpenClawPhoneOutcome(outcome: ProactivePhoneOutcome, channelLabel: String): String = when (outcome) {
    is ProactivePhoneOutcome.Done -> {
        val detail = outcome.summary.trim().take(500)
        if (detail.isBlank()) "已经在${channelLabel}帮你办好了。" else "已经在${channelLabel}帮你办好了：$detail"
    }
    is ProactivePhoneOutcome.Failed -> {
        val reason = outcome.message.trim().take(300).ifBlank { "没有成功" }
        "这次没办成：$reason"
    }
}
