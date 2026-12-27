package com.dallovers.phoneagent.v05

import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.autonomy.WatchdogTask
import com.dallovers.phoneagent.proactive.WebSnippetPolicy
import java.text.Collator
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One launchable app shown in the all-app notification manager. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean = false,
)

enum class AppFilter(val label: String) {
    ALL("全部"),
    ALLOWED("已允许"),
    BLOCKED("已屏蔽"),
}

enum class MascotSize(val key: String, val label: String, val scale: Float) {
    SMALL("small", "小", 0.82f),
    MEDIUM("medium", "中", 1f),
    LARGE("large", "大", 1.24f);

    companion object {
        fun fromKey(key: String?): MascotSize = entries.firstOrNull { it.key == key } ?: MEDIUM
    }
}

data class MascotSettings(
    val enabled: Boolean = false,
    val size: MascotSize = MascotSize.MEDIUM,
    val edgeHide: Boolean = true,
    val customSkinUri: String = "",
    val customSkinName: String = "",
    val customSkinKind: String = "",
) {
    val hasCustomSkin: Boolean get() = customSkinUri.isNotBlank()
}

/** One cleared ad notification kept for the 24h review inbox. */
data class AdShieldRecord(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val blockedAt: Long,
) {
    val preview: String
        get() = listOf(title.trim(), text.trim()).filter { it.isNotBlank() }.joinToString(" · ")
}

data class AdShieldEvent(
    val packageName: String,
    val appLabel: String,
    val at: Long,
)

data class AdShieldSnapshot(
    val autoCleanEnabled: Boolean = true,
    val blocked: List<AdShieldRecord> = emptyList(),
    val events: List<AdShieldEvent> = emptyList(),
)

data class AdAppRank(
    val packageName: String,
    val appLabel: String,
    val count: Int,
)

data class WatchdogCheckResult(
    val ok: Boolean,
    val changed: Boolean = false,
    val message: String,
)

/**
 * Pure presentation + policy helpers for the v0.5 front-end surfaces. No Android imports so
 * every rule (watchdog channel labels, remaining days, weekly ad ranking, installed-app
 * filtering, natural follow-up wording) stays unit-testable on the JVM.
 */
object V05UiLogic {
    const val DAY_MS = 24L * 60L * 60L * 1000L
    const val HOUR_MS = 60L * 60L * 1000L

    fun channelLabel(channel: WatchdogChannel): String = when (channel) {
        WatchdogChannel.WEB_URL -> "网页直连"
        WatchdogChannel.SECONDARY_SAFE_APP -> "后台副屏看"
        WatchdogChannel.NOTIFICATION_TOPIC -> "仅盯通知·不消红点"
    }

    fun channelHint(channel: WatchdogChannel): String = when (channel) {
        WatchdogChannel.WEB_URL -> "到点直接看公开网页，不打开别的应用"
        WatchdogChannel.SECONDARY_SAFE_APP -> "在后台副屏看一眼，不抢你正在用的屏幕"
        WatchdogChannel.NOTIFICATION_TOPIC -> "只留意后续新消息，绝不打开聊天消红点"
    }

    fun remainingDaysLabel(expiresAt: Long, now: Long): String {
        val left = expiresAt - now
        if (left <= 0L) return "已到期"
        val days = (left + DAY_MS / 2) / DAY_MS
        return if (days <= 0L) "不到 1 天" else "还剩 $days 天"
    }

    fun watchdogStatusLabel(task: WatchdogTask, now: Long): String = when (task.status) {
        WatchdogStatus.RUNNING -> remainingDaysLabel(task.expiresAt, now)
        WatchdogStatus.PAUSED -> if (task.expiresAt <= now) "已暂停 · 已到期" else "已暂停 · ${remainingDaysLabel(task.expiresAt, now)}"
        WatchdogStatus.EXPIRED -> "已到期"
        WatchdogStatus.COMPLETED -> "已完成"
    }

    fun watchdogBannerText(activeCount: Int): String =
        if (activeCount > 0) "正在帮你盯着 · $activeCount 件事" else "有等结果的事？让 Vela 帮我盯着更新 →"

    fun watchdogBannerHint(activeCount: Int): String =
        if (activeCount > 0) "有变化会第一时间告诉你，点这里查看或调整" else "网页、作业通知、公告更新都能帮你留意"

    /** Natural sentence handed to [com.dallovers.phoneagent.autonomy.WatchdogEngine.createFromNaturalText]. */
    fun buildFollowUpPrompt(title: String, sourceLabel: String, messageText: String): String {
        val rawTitle = title.trim().ifBlank { messageText.trim().take(24) }
        val cleanTitle = rawTitle
            .removeSuffix("的更新")
            .removeSuffix("更新")
            .trim()
            .ifBlank { "这件事" }
        val rawSource = sourceLabel.trim()
        val src = rawSource.substringAfterLast('·').trim().ifBlank { rawSource }
        val url = WebSnippetPolicy.extractUrls(messageText).firstOrNull().orEmpty()
        val subject = if (src.isNotBlank() && !cleanTitle.contains(src)) {
            "${src}的${cleanTitle}"
        } else {
            cleanTitle
        }
        val base = "帮我盯着${subject.take(36)}的更新"
        return if (url.isNotBlank()) "$base $url" else base
    }

    fun normalizeWatchRequest(text: String, days: Int): String {
        val clean = text.trim()
        if (clean.isEmpty()) return ""
        val safeDays = days.coerceIn(1, 30)
        val hasTtl = Regex("""(?:盯|持续|保留)\s*\d+\s*天""").containsMatchIn(clean)
        return if (hasTtl) clean else "$clean，盯 $safeDays 天"
    }

    /** Cleared ads inside the 24h review window, newest first. */
    fun recentBlocked(records: List<AdShieldRecord>, now: Long): List<AdShieldRecord> =
        records
            .filter { it.blockedAt >= now - DAY_MS && it.blockedAt <= now + 5 * 60_000L }
            .sortedByDescending { it.blockedAt }

    fun weekStartMillis(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val monday = date.minusDays(((date.dayOfWeek.value - DayOfWeek.MONDAY.value) + 7) % 7L)
        return monday.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** Per-app blocked count for the current calendar week (Monday 00:00 local). */
    fun weeklyAdRanking(
        events: List<AdShieldEvent>,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<AdAppRank> {
        val start = weekStartMillis(now, zone)
        return events
            .filter { it.at >= start && it.at <= now + 5 * 60_000L }
            .groupBy { it.packageName }
            .map { (pkg, rows) ->
                AdAppRank(
                    packageName = pkg,
                    appLabel = rows.lastOrNull { it.appLabel.isNotBlank() }?.appLabel ?: pkg,
                    count = rows.size,
                )
            }
            .sortedWith(compareByDescending<AdAppRank> { it.count }.thenBy { it.appLabel.lowercase(Locale.CHINA) })
    }

    fun weeklyAdCount(events: List<AdShieldEvent>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int =
        events.count { it.at >= weekStartMillis(now, zone) && it.at <= now + 5 * 60_000L }

    fun formatAdTime(timestamp: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochMilli(timestamp).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val day = time.toLocalDate()
        val clock = time.format(DateTimeFormatter.ofPattern("HH:mm"))
        return when (day) {
            today -> "今天 $clock"
            today.minusDays(1) -> "昨天 $clock"
            else -> "${day.monthValue}月${day.dayOfMonth}日 $clock"
        }
    }

    /** Filters + sorts installed apps for the all-app notification manager. */
    fun filterInstalledApps(
        apps: List<InstalledApp>,
        query: String,
        filter: AppFilter,
        allowedPackages: Set<String>,
    ): List<InstalledApp> {
        val q = query.trim().lowercase(Locale.ROOT)
        val collator = Collator.getInstance(Locale.CHINA)
        return apps
            .filter { app ->
                when (filter) {
                    AppFilter.ALL -> true
                    AppFilter.ALLOWED -> app.packageName in allowedPackages
                    AppFilter.BLOCKED -> app.packageName !in allowedPackages
                }
            }
            .filter { app ->
                q.isEmpty() || app.label.lowercase(Locale.ROOT).contains(q) ||
                    app.packageName.lowercase(Locale.ROOT).contains(q)
            }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    fun pickupStationLine(station: String, company: String): String =
        listOf(station.trim(), company.trim()).filter { it.isNotBlank() }.distinct().joinToString(" · ")

    fun pickupCardSummary(count: Int): String =
        if (count > 0) "今日待取快递 · $count 件" else "今日待取快递"
}
