package com.dallovers.phoneagent.proactive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dallovers.phoneagent.AgentApplication
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Scheduled patrol (Member B trigger #3).
 *
 * Runs as unique periodic work every 15 minutes, but only produces a proposal when a
 * time-based rule is actually due for its daily bucket (see [PatrolPlanner]). Repeats,
 * reboots and late wake-ups therefore never duplicate the nightly brief, and a run that
 * happens well after 20:00 explicitly says it was delayed.
 *
 * The same worker also re-registers the screenshot watcher (in case media permission was
 * granted after the process started) and performs a catch-up screenshot scan.
 */
class ProactivePatrolWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? AgentApplication ?: return Result.success()
        ProactiveRuntime.start(applicationContext)
        runCatching { app.notificationHistory.prune(System.currentTimeMillis()) }
        runCatching { ProactiveRuntime.submitCalendarSoon(app) }
        runCatching { ProactiveRuntime.runScheduledRecon(app) }
        runCatching { ScreenshotWatcher.scanNow(applicationContext) }
        return try {
            runPatrol(app)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    private fun runPatrol(app: AgentApplication) {
        val now = System.currentTimeMillis()
        val snapshot = app.proactiveStore.state.value
        val planner = PatrolPlanner()
        val ledger = PatrolLedger(File(app.filesDir, PATROL_LEDGER_FILE))
        val scheduleRules = snapshot.rules.filter { it.enabled && it.source == SignalSource.SCHEDULE }
        ledger.retainRules(scheduleRules.map { it.id }.toSet())
        for (rule in scheduleRules) {
            val spec = PatrolSpec.fromRule(rule)
            val run = planner.due(spec, now, ledger.lastBucket(rule.id)) ?: continue
            val summary = buildSummary(snapshot, planner.delayedNote(run))
            val stamp = String.format(Locale.ROOT, "%02d:%02d", spec.hour, spec.minute)
            app.proactiveHub.submit(
                source = SignalSource.SCHEDULE,
                sourceApp = ProactiveSignalPolicy.SCHEDULE_APP,
                title = "${rule.title} · $stamp 巡检",
                content = summary,
                now = now,
                cooldownScope = "schedule:${rule.id}",
                dedupMaterial = "${run.bucketKey}|$summary",
                cooldownWindowMs = 0L,
            )
            ledger.record(run, planner)
            ledger.clearDelays()
        }
    }

    private fun buildSummary(snapshot: ProactiveSnapshot, delayNote: String?): String = buildString {
        delayNote?.let { append(it).append('\n') }
        val pending = snapshot.pendingProposals.size
        val enabledRules = snapshot.rules.count { it.enabled }
        append("当前有 $pending 项待确认建议、$enabledRules 条主动规则启用中。")
        val top = snapshot.pendingProposals.take(3).joinToString("；") { it.title }
        if (top.isNotBlank()) append("待确认：").append(top).append('。')
    }

    companion object {
        const val PATROL_LEDGER_FILE = "vela_proactive_patrol.json"
        private const val MAX_RETRIES = 3
    }
}

/**
 * Keeps WorkManager in sync with the owner's time-based rules: periodic patrol work is
 * scheduled only while at least one SCHEDULE rule is enabled and cancelled otherwise.
 */
object ProactiveScheduler {
    private const val PERIODIC_WORK = "vela-proactive-patrol-periodic"
    private const val PATROL_INTERVAL_MINUTES = 15L

    fun hasScheduledRule(snapshot: ProactiveSnapshot): Boolean =
        snapshot.rules.any { it.enabled && it.source == SignalSource.SCHEDULE }

    /** Periodic work also carries the v5 SMS / announcement lookup pass while its master switch is on. */
    fun needsPeriodicWork(snapshot: ProactiveSnapshot): Boolean =
        hasScheduledRule(snapshot) || snapshot.recon.enabled

    fun sync(context: Context, snapshot: ProactiveSnapshot) {
        val app = context.applicationContext
        val workManager = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        if (!needsPeriodicWork(snapshot)) {
            runCatching { workManager.cancelUniqueWork(PERIODIC_WORK) }
            return
        }
        val request = PeriodicWorkRequestBuilder<ProactivePatrolWorker>(
            PATROL_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        ).build()
        runCatching {
            workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
