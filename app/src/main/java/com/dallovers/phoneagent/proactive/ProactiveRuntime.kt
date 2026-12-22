package com.dallovers.phoneagent.proactive

import android.content.Context
import com.dallovers.phoneagent.AgentApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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
        val candidates = synthesizer.threadProposals(records, snapshot.pendingProposals, app.feedbackLedger, now)
        candidates.forEach { proposal ->
            if (snapshot.proposals.any { it.id == proposal.id }) return@forEach
            app.proactiveStore.upsertProposal(proposal)
            if (narrationAttempted.add(proposal.id)) {
                scope.launch {
                    val narrated = runCatching { narrateProposal(app, proposal) }.getOrNull()
                    runCatching { app.proactiveNotifications.notifyProposal(narrated ?: proposal) }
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

    private const val CALENDAR_APP = "calendar"
    private const val CALENDAR_CHECK_INTERVAL_MS = 60_000L
}
