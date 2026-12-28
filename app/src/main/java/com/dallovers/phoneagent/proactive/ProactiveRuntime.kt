package com.dallovers.phoneagent.proactive

import android.content.Context
import android.os.BatteryManager
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.UserUploadedFilesRegistry
import com.dallovers.phoneagent.WorkspacePaths
import com.dallovers.phoneagent.autonomy.CalendarSlot
import com.dallovers.phoneagent.autonomy.ClawBotInboundMessage
import com.dallovers.phoneagent.autonomy.CrossSourceContext
import com.dallovers.phoneagent.autonomy.DailyDigestContext
import com.dallovers.phoneagent.autonomy.DigestKind
import com.dallovers.phoneagent.autonomy.ImapMailConfig
import com.dallovers.phoneagent.autonomy.ImapMailReader
import com.dallovers.phoneagent.autonomy.ImapReadResult
import com.dallovers.phoneagent.autonomy.MemoryCandidate
import com.dallovers.phoneagent.autonomy.toProactiveSignal
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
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

    private fun startWeChatBotPolling(app: AgentApplication) {
        if (!weChatBotPollingStarted.compareAndSet(false, true)) return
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
                val now = System.currentTimeMillis()
                val quiet = ProactiveCategoryClassifier.inQuietHours(now, app.ownerMemoryStore.profile.value.quietHours)
                updates.messages.forEach { msg ->
                    app.weChatBotAccountStore.updateLastConversation(msg.fromUserId, msg.contextToken)
                    // v10: decrypt WeChat CDN attachments into the workspace before building the card.
                    val attachedName = ingestWeChatAttachment(app, msg)
                    val rawSignal = msg.toProactiveSignal(nowMillis = now)
                    val signal = if (attachedName != null) {
                        rawSignal.copy(content = (rawSignal.content + "\n【微信附件：$attachedName】").take(4000))
                    } else rawSignal
                    val id = signal.dedupKey
                    if (!app.proactiveStore.hasProposal(id)) {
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
                        runCatching { VelaMascotOverlay.pulseNewMessage() }
                        if (!quiet) runCatching { app.proactiveNotifications.notifyProposal(categorized) }
                        if (msg.fromUserId.isNotBlank() && msg.contextToken.isNotBlank()) {
                            runCatching {
                                app.weChatBotClient.sendMessage(
                                    botToken = token,
                                    baseUrl = cfg.baseUrl,
                                    toUserId = msg.fromUserId,
                                    contextToken = msg.contextToken,
                                    text = "收到啦，已经记进 Vela 主动中心并帮你留好记录，点开即可梳理要点或加日历～",
                                )
                            }
                        }
                    }
                }
                if (updates.cursor.isNotBlank()) {
                    app.weChatBotAccountStore.updateCursor(updates.cursor)
                }
                delay(600L)
            }
        }
    }

    /**
     * v10 WeChat CDN attachment decryption: downloads + decrypts the inbound media through
     * C's [com.dallovers.phoneagent.autonomy.WeChatClawBotClient.fetchAttachment], saves it in
     * the default workspace and registers it so attachment matching and files page see it.
     * Returns the saved file name, or null when the message has no downloadable attachment.
     */
    private fun ingestWeChatAttachment(app: AgentApplication, msg: ClawBotInboundMessage): String? {
        if (msg.media == null) return null
        val result = runCatching { app.weChatBotClient.fetchAttachment(msg) }.getOrNull() ?: return null
        if (!result.success) return null
        val attachment = result.attachment ?: return null
        if (attachment.bytes.isEmpty()) return null
        return runCatching {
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
        }.getOrNull()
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
                        val digest = app.dailyOwnerDigestEngine.buildDigest(
                            kind = digestKind,
                            context = DailyDigestContext(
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
                            ),
                        )
                        if (digest != null) {
                            val ready = digest.copy(id = digestId, category = ProactiveCategory.SCHEDULE)
                            app.proactiveStore.upsertProposal(ready)
                            runCatching { app.proactiveNotifications.notifyProposal(ready) }
                            runCatching { pushDigestToWeChatBot(app, ready.title, ready.assistantPitch.ifBlank { ready.summary }) }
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
        if (!quiet) runCatching { app.proactiveNotifications.notifyProposal(proposal) }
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
        val digest = snippet.text.replace('\n', ' ').trim().take(160)
        val situation = "公告网页有更新：$title${if (digest.isNotBlank()) "——$digest" else ""}"
        val base = ProactiveProposal(
            id = id,
            source = SignalSource.NOTIFICATION,
            sourceLabel = "公告网页",
            title = title,
            summary = situation.take(220),
            recommendedPrompt = "根据公告网页「$title」的内容（${digest.take(120)}），帮我提炼要点、判断有没有需要马上处理的事项，并列成待办清单。",
            relatedAttachmentHint = "网页直抓摘要 · 仅读取公开页面",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            createdAt = now,
            situation = situation.take(240),
            assistantPitch = "我已经把页面「$title」读了一遍" +
                (if (digest.isNotBlank()) "：${digest.take(80)}" else "") +
                "。需要的话我帮你提炼要点、标出截止时间，或记进日历。",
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
}
