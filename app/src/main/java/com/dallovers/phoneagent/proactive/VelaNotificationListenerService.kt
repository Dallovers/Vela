package com.dallovers.phoneagent.proactive

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.dallovers.phoneagent.AgentApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Whitelisted notification listener (Member B trigger #1, phase 2).
 *
 * Two responsibilities, both on a single background thread:
 * 1. Silently record every whitelisted notification into [NotificationHistoryStore]
 *    (no keyword required; sensitive ones are filtered before storage). On connect it
 *    also pulls [activeNotifications] so unread items that arrived while the process was
 *    dead are backfilled.
 * 2. Forward the same raw fields to [ProactiveSignalHub] so keyword hits still produce a
 *    real-time focus card (rule / dedup / cooldown live in the hub).
 *
 * [ProactiveSignal.content] keeps the full body — nothing is truncated before the hub.
 */
class VelaNotificationListenerService : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())

    private data class Extracted(val packageName: String, val title: String, val text: String, val postedAt: Long)

    override fun onListenerConnected() {
        super.onListenerConnected()
        // The system just bound our process; let the screenshot watcher and the patrol
        // scheduler register even if the UI was never opened in this process.
        runCatching { ProactiveRuntime.start(this) }
        scope.launch { runCatching { backfillActiveNotifications() } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val extracted = extract(posted) ?: return
        scope.launch {
            runCatching {
                val app = application as? AgentApplication ?: return@launch
                app.notificationHistory.ingest(
                    packageName = extracted.packageName,
                    title = extracted.title,
                    text = extracted.text,
                    postedAt = extracted.postedAt,
                    whitelist = app.proactiveStore.whitelistMap(),
                )
                app.proactiveHub.submit(
                    source = SignalSource.NOTIFICATION,
                    sourceApp = extracted.packageName,
                    title = extracted.title,
                    content = extracted.text,
                    cooldownScope = "notification:${extracted.packageName}",
                )
            }
        }
    }

    /** Pulls notifications already sitting in the shade when the listener (re)connects. */
    private fun backfillActiveNotifications() {
        val app = application as? AgentApplication ?: return
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        val whitelist = app.proactiveStore.whitelistMap()
        active.forEach { posted ->
            val extracted = extract(posted) ?: return@forEach
            app.notificationHistory.ingest(
                packageName = extracted.packageName,
                title = extracted.title,
                text = extracted.text,
                postedAt = extracted.postedAt,
                whitelist = whitelist,
            )
        }
    }

    private fun extract(posted: StatusBarNotification): Extracted? {
        val packageName = posted.packageName.orEmpty()
        if (packageName.isBlank() || packageName == ProactiveSignalPolicy.SELF_PACKAGE) return null
        if (posted.isOngoing) return null
        val notification = posted.notification ?: return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = notification.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val body = buildList {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
                ?.let(::addAll)
        }.distinct()
        if (title.isBlank() && body.isEmpty()) return null
        val postedAt = posted.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        return Extracted(packageName, title, body.joinToString("\n"), postedAt)
    }

    override fun onDestroy() {
        scope.cancel()
        executor.shutdown()
        super.onDestroy()
    }
}
