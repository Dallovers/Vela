package com.dallovers.phoneagent.proactive

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.dallovers.phoneagent.MainActivity
import com.dallovers.phoneagent.R

/**
 * Posts Android system notifications whenever Vela proactively sends a message to the owner.
 *
 * Respects silent/quiet proposals ([AutonomyLevel.L1_SILENT] never posts a banner), checks
 * Android 13+ [Manifest.permission.POST_NOTIFICATIONS] defensively, and deep-links taps
 * straight into the Proactive Chat tab.
 */
class ProactiveNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun notifyProposal(proposal: ProactiveProposal): String {
        if (proposal.level == AutonomyLevel.L1_SILENT) return "silent"
        val body = buildNotificationBody(proposal)
        val title = buildNotificationTitle(proposal)
        return post(
            title = title,
            body = body,
            notificationId = notificationIdFor(proposal.id),
            proposalId = proposal.id,
        )
    }

    fun notifyTestMessage(body: String = "你好呀，我是 Vela。以后有重要作业、通知或截屏线索，我会像这样直接给你发消息提醒你。"): String =
        post(
            title = "Vela · 主动消息",
            body = body,
            notificationId = TEST_NOTIFICATION_ID,
            proposalId = "",
        )

    private fun post(
        title: String,
        body: String,
        notificationId: Int,
        proposalId: String,
    ): String {
        if (!hasPostPermission(context)) return "permission_denied"
        if (!manager.areNotificationsEnabled()) return "notifications_disabled"
        ensureChannel()
        if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return "channel_disabled"
        }
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_OPEN_ROUTE, ROUTE_PROACTIVE)
            .putExtra(EXTRA_PROPOSAL_ID, proposalId)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return try {
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_agent)
                .setContentTitle(title.take(48))
                .setContentText(body.take(120))
                .setStyle(Notification.BigTextStyle().bigText(body.take(360)))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            manager.notify(notificationId, notification)
            "posted"
        } catch (_: SecurityException) {
            "permission_denied"
        }
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Vela 主动消息",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Vela 发现重要通知、截屏或日程线索时主动给你发消息提醒"
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "vela_proactive_messages"
        const val EXTRA_OPEN_ROUTE = "openRoute"
        const val EXTRA_PROPOSAL_ID = "proactiveProposalId"
        const val ROUTE_PROACTIVE = "proactive"
        private const val TEST_NOTIFICATION_ID = 1099

        fun hasPostPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun buildNotificationTitle(proposal: ProactiveProposal): String {
            val source = proposal.sourceLabel.trim()
            return if (source.isBlank()) "Vela" else "Vela · $source"
        }

        fun buildNotificationBody(proposal: ProactiveProposal): String {
            val primary = proposal.assistantPitch.ifBlank { proposal.situation.ifBlank { proposal.summary } }.trim()
            // Strip chat markup (**重点**, bullets, backticks) so the notification stays plain text.
            val plain = ProactiveMarkup.plain(primary).replace('\n', ' ').trim()
            return plain.ifBlank { proposal.title.ifBlank { "我有条新消息想跟你说，点进来看看吧。" } }
        }

        fun notificationIdFor(proposalId: String): Int =
            1000 + ((proposalId.hashCode() and 0x7fff) % 40)
    }
}
