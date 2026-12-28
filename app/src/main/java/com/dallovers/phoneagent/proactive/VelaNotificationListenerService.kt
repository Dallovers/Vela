package com.dallovers.phoneagent.proactive

import android.app.Notification
import android.app.Person
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.autonomy.NotificationDecision
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * App-wide notification listener (Member B trigger #1, v0.5).
 *
 * v0.5 changes:
 * - Every app is listened to by default; only the owner's muted list (AdBlockShieldStore) is skipped.
 * - Real app names are resolved with PackageManager.getApplicationLabel (cached via [AppLabels]).
 * - Notifications classified as marketing ads by the pluggable [AdShieldDecider]
 *   ([ConservativeAdRules] by default) are silently cleared with cancelNotification(key)
 *   when "自动清理广告通知" is on; cleared ads go to [AdBlockShieldStore]'s 24h inbox.
 *   Verification codes, banking/payment, parcels, calendars and all chat apps are never
 *   cleared (safety floor in [ConservativeAdRules.isProtected]).
 * - Everything else is recorded in [NotificationHistoryStore] and forwarded to
 *   [ProactiveSignalHub] (keyword hits produce proposals; rules/dedup/cooldown live in the hub).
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
        val app = application as? AgentApplication ?: return
        scope.launch {
            runCatching { handlePosted(app, posted) }
        }
    }

    private fun handlePosted(app: AgentApplication, posted: StatusBarNotification) {
        val extracted = extract(posted) ?: return
        // v0.6 four-tier app access: 「禁止」 apps are not even read from notifications.
        if (!com.dallovers.phoneagent.GlobalAutonomyRuntime.allowsNotificationRead(extracted.packageName)) return
        val muted = app.adBlockShield.mutedPackages()
        if (extracted.packageName in muted) return
        val label = AppLabels.get(app, extracted.packageName)
        val input = AdNotificationInput(extracted.packageName, label, extracted.title, extracted.text)
        // Member C's v8 four-tier brain: URGENT_NOTIFY / TODAY_DIGEST / SILENT_ARCHIVE / AD_BLOCK.
        val classification = app.adBridge.classify(input)
        val isAdBlock = if (app.adShieldDecider === app.adBridge) {
            classification.decision == NotificationDecision.AD_BLOCK
        } else {
            app.adShieldDecider.decide(input) == AdDecision.BLOCK
        }
        val blocked = isAdBlock &&
            !SensitiveAppShield.isProtectedFromAutomation(extracted.packageName) &&
            app.adBlockShield.state.value.autoCleanEnabled &&
            !app.adBlockShield.isReleased(extracted.packageName, extracted.title, extracted.text)
        if (blocked) {
            val cleared = runCatching { cancelNotification(posted.key) }.isSuccess
            if (cleared) {
                app.adBlockShield.recordBlocked(extracted.packageName, label, extracted.title, extracted.text)
                return
            }
        }
        // Express pickup codes (Member C's Extractor + Store): any app's courier / locker notice.
        runCatching {
            val parsed = app.expressExtractor.parse("${extracted.title}\n${extracted.text}")
            parsed.pickup?.let {
                app.expressPickupStore.upsert(it)
                app.v05State.refreshPickups()
            }
        }
        app.notificationHistory.ingest(
            packageName = extracted.packageName,
            title = extracted.title,
            text = extracted.text,
            postedAt = extracted.postedAt,
            appLabel = label,
            mutedPackages = muted,
        )
        runCatching { VelaMascotOverlay.pulseNewMessage() }
        // Ads (when auto-clean is off) and silently-archived notifications stay in history only.
        if (isAdBlock || classification.decision == NotificationDecision.SILENT_ARCHIVE) return
        app.proactiveHub.submit(
            source = SignalSource.NOTIFICATION,
            sourceApp = extracted.packageName,
            title = extracted.title,
            content = extracted.text,
            cooldownScope = "notification:${extracted.packageName}",
            appLabel = label,
        )
    }

    /** Pulls notifications already sitting in the shade when the listener (re)connects. */
    private fun backfillActiveNotifications() {
        val app = application as? AgentApplication ?: return
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        val muted = app.adBlockShield.mutedPackages()
        active.forEach { posted ->
            val extracted = extract(posted) ?: return@forEach
            if (!com.dallovers.phoneagent.GlobalAutonomyRuntime.allowsNotificationRead(extracted.packageName)) return@forEach
            if (extracted.packageName in muted) return@forEach
            val label = AppLabels.get(app, extracted.packageName)
            app.notificationHistory.ingest(
                packageName = extracted.packageName,
                title = extracted.title,
                text = extracted.text,
                postedAt = extracted.postedAt,
                appLabel = label,
                mutedPackages = muted,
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
        // Deep parse: classic text extras + folded MessagingStyle messages (WeChat/QQ group chats
        // expose only the newest line in EXTRA_TEXT; the whole conversation lives in EXTRA_MESSAGES).
        val body = NotificationDigest.composeBody(
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty(),
            textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString() }.orEmpty(),
            messages = foldedMessages(extras),
        )
        if (title.isBlank() && body.isBlank()) return null
        val postedAt = posted.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        return Extracted(packageName, title, body, postedAt)
    }

    /**
     * Reads `Notification.EXTRA_MESSAGES` (MessagingStyle) bundles into plain sender/text lines.
     * Reading the notification extras is passive: the shade, the origin app and its unread
     * badge are left untouched.
     */
    @Suppress("DEPRECATION")
    private fun foldedMessages(extras: Bundle): List<NotificationMessageLine> {
        val raw: List<Any?> = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.toList()
            ?: extras.getParcelableArrayList<Bundle>(Notification.EXTRA_MESSAGES).orEmpty()
        return raw.mapNotNull { entry ->
            val bundle = entry as? Bundle ?: return@mapNotNull null
            val text = bundle.getCharSequence(KEY_MESSAGE_TEXT)?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            var sender = bundle.getCharSequence(KEY_MESSAGE_SENDER)?.toString()?.trim().orEmpty()
            if (sender.isEmpty()) {
                val person = bundle.getParcelable<Parcelable>(KEY_MESSAGE_SENDER_PERSON) as? Person
                sender = person?.name?.toString()?.trim().orEmpty()
            }
            NotificationMessageLine(
                sender = sender,
                text = text,
                timestamp = bundle.getLong(KEY_MESSAGE_TIME, 0L),
            )
        }
    }

    override fun onDestroy() {
        scope.cancel()
        executor.shutdown()
        super.onDestroy()
    }

    private companion object {
        // Keys used by Notification.MessagingStyle.Message when stored in EXTRA_MESSAGES bundles.
        const val KEY_MESSAGE_TEXT = "text"
        const val KEY_MESSAGE_SENDER = "sender"
        const val KEY_MESSAGE_SENDER_PERSON = "sender_person"
        const val KEY_MESSAGE_TIME = "time"
    }
}
