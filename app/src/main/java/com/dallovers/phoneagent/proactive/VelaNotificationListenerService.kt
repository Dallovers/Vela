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
 * Whitelisted notification listener (Member B trigger #1).
 *
 * It only extracts raw title/text fields; every policy decision (rule enabled, app
 * whitelist, keyword pre-filter, dedup, cooldown, proposal creation) lives in
 * [ProactiveSignalHub] so it is unit-tested and shared with the other triggers.
 */
class VelaNotificationListenerService : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())

    override fun onListenerConnected() {
        super.onListenerConnected()
        // The system just bound our process; let the screenshot watcher and the patrol
        // scheduler register even if the UI was never opened in this process.
        runCatching { ProactiveRuntime.start(this) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val packageName = posted.packageName.orEmpty()
        if (packageName == ProactiveSignalPolicy.SELF_PACKAGE) return
        if (posted.isOngoing) return
        val notification = posted.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val body = buildList {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
                ?.let(::addAll)
        }.distinct()
        if (title.isBlank() && body.isEmpty()) return
        val content = body.joinToString("\n").take(2000)

        scope.launch {
            runCatching {
                val app = application as? AgentApplication ?: return@launch
                app.proactiveHub.submit(
                    source = SignalSource.NOTIFICATION,
                    sourceApp = packageName,
                    title = title,
                    content = content,
                    cooldownScope = "notification:$packageName",
                )
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        executor.shutdown()
        super.onDestroy()
    }
}
