package com.dallovers.phoneagent.proactive

import android.content.Context
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.UserUploadedFilesRegistry
import com.dallovers.phoneagent.WorkspacePaths
import com.dallovers.phoneagent.autonomy.CalendarSlot
import com.dallovers.phoneagent.autonomy.CrossSourceContext
import com.dallovers.phoneagent.autonomy.DailyDigestContext
import com.dallovers.phoneagent.autonomy.DigestKind
import com.dallovers.phoneagent.autonomy.MemoryCandidate
import com.dallovers.phoneagent.autonomy.WorkspaceAttachmentIndex
import com.dallovers.phoneagent.autonomy.applyCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
                scope.launch {
                    val narrated = runCatching { narrateProposal(app, classified) }.getOrNull()
                    // Quiet hours: still record the reminder (archived), just never ring the phone.
                    if (!quietNow) runCatching { app.proactiveNotifications.notifyProposal(narrated ?: classified) }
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
                        }
                    }
                }
            }
        }
    }

    private const val CALENDAR_APP = "calendar"
    private const val CALENDAR_CHECK_INTERVAL_MS = 60_000L
    private const val AUTONOMY_PASS_INTERVAL_MS = 120_000L
}
