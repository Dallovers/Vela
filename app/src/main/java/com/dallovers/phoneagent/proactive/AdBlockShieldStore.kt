package com.dallovers.phoneagent.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** One ad notification that Vela silently cleared (kept 24h so it can be reviewed / restored). */
data class AdBlockedRecord(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val blockedAt: Long,
)

/** An app whose notifications should be ignored completely (never stored, never surfaced). */
data class MutedApp(
    val packageName: String,
    val label: String = "",
) {
    val displayName: String get() = label.trim().ifBlank { ProactiveSignalPolicy.appLabel(packageName) }
}

/** One blocked-ad event, kept longer than the inbox records so weekly per-app stats stay accurate. */
data class AdBlockEvent(
    val packageName: String,
    val appLabel: String,
    val at: Long,
)

/** Per-app blocked count for the current week. */
data class AppBlockStat(
    val packageName: String,
    val appLabel: String,
    val count: Int,
)

data class AdBlockShieldSnapshot(
    /** "自动清理广告通知" switch. On by default so the shield works out of the box. */
    val autoCleanEnabled: Boolean = true,
    /** Apps the owner muted: all their notifications are ignored. */
    val mutedApps: List<MutedApp> = emptyList(),
    /** Last 24h of cleared ad notifications (newest first). */
    val blocked: List<AdBlockedRecord> = emptyList(),
    /** Content keys the owner marked "误拦了，放行并记住"; these are never cleared again. */
    val releasedKeys: List<String> = emptyList(),
    /** Blocked events of the last week, used for per-app weekly stats. */
    val events: List<AdBlockEvent> = emptyList(),
) {
    fun mutedPackages(): Set<String> = mutedApps.mapTo(HashSet()) { it.packageName }
}

/**
 * Persistent store for the v0.5 notification shield: the "自动清理广告通知" switch, the
 * owner-editable muted-app list, the 24h inbox of cleared ads, remembered false positives
 * ("误拦了，放行并记住") and weekly per-app counters. Pure JVM (org.json + java.io.File),
 * so every rule is unit-tested without Android.
 */
class AdBlockShieldStore(
    private val file: File? = null,
    private val retentionMs: Long = DEFAULT_RETENTION_MS,
    private val statsRetentionMs: Long = DEFAULT_STATS_RETENTION_MS,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val _state = MutableStateFlow(AdBlockShieldSnapshot())
    val state: StateFlow<AdBlockShieldSnapshot> = _state.asStateFlow()

    init {
        load()
    }

    @Synchronized
    fun setAutoCleanEnabled(enabled: Boolean) {
        if (_state.value.autoCleanEnabled == enabled) return
        _state.value = _state.value.copy(autoCleanEnabled = enabled)
        persist()
    }

    @Synchronized
    fun muteApp(packageName: String, label: String = "") {
        val pkg = packageName.trim()
        if (!ProactiveSignalPolicy.isValidPackageName(pkg) || pkg == ProactiveSignalPolicy.SELF_PACKAGE) return
        val cleanLabel = label.trim().take(ProactiveSignalPolicy.MAX_APP_LABEL_CHARS)
        val current = _state.value.mutedApps
        if (current.any { it.packageName == pkg }) return
        if (current.size >= MAX_MUTED_APPS) return
        _state.value = _state.value.copy(mutedApps = current + MutedApp(pkg, cleanLabel))
        persist()
    }

    @Synchronized
    fun unmuteApp(packageName: String) {
        val pkg = packageName.trim()
        val next = _state.value.mutedApps.filterNot { it.packageName == pkg }
        if (next.size == _state.value.mutedApps.size) return
        _state.value = _state.value.copy(mutedApps = next)
        persist()
    }

    fun mutedPackages(): Set<String> = _state.value.mutedPackages()

    @Synchronized
    fun isMuted(packageName: String): Boolean = _state.value.mutedApps.any { it.packageName == packageName }

    /** Stable key of one notification's readable content (used for ids and release memory). */
    fun contentKey(packageName: String, title: String, text: String): String {
        val canonical = "$packageName|${title.trim()}|${text.trim()}"
        val digest = MessageDigest.getInstance("SHA-1").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** True when the owner already told Vela "误拦了，放行并记住" for this exact content. */
    @Synchronized
    fun isReleased(packageName: String, title: String, text: String): Boolean =
        contentKey(packageName, title, text) in _state.value.releasedKeys

    /**
     * Records a cleared ad notification into the 24h inbox and bumps the weekly counter.
     * Returns null when the content was previously released or is too empty to show.
     */
    @Synchronized
    fun recordBlocked(
        packageName: String,
        appLabel: String,
        title: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ): AdBlockedRecord? {
        if (title.isBlank() && text.isBlank()) return null
        val key = contentKey(packageName, title, text)
        if (key in _state.value.releasedKeys) return null
        val label = appLabel.trim().ifBlank { ProactiveSignalPolicy.appLabel(packageName) }
            .take(ProactiveSignalPolicy.MAX_APP_LABEL_CHARS)
        val record = AdBlockedRecord(
            id = key,
            packageName = packageName,
            appLabel = label,
            title = title.trim().take(120),
            text = text.trim().take(600),
            blockedAt = now,
        )
        val current = _state.value
        // Prune against the newest timestamp seen so far, never against an older notification
        // that happens to be recorded late (e.g. a backfilled or out-of-order post time).
        val reference = maxOf(
            now,
            current.blocked.firstOrNull()?.blockedAt ?: now,
            current.events.lastOrNull()?.at ?: now,
        )
        val blocked = (listOf(record) + current.blocked.filterNot { it.id == key })
            .filter { it.blockedAt >= reference - retentionMs && it.blockedAt <= reference + CLOCK_SKEW_ALLOWANCE_MS }
            .sortedByDescending { it.blockedAt }
            .take(MAX_BLOCKED_RECORDS)
        val events = (current.events + AdBlockEvent(packageName, label, now))
            .filter { it.at >= reference - statsRetentionMs && it.at <= reference + CLOCK_SKEW_ALLOWANCE_MS }
            .takeLast(MAX_EVENTS)
        _state.value = current.copy(blocked = blocked, events = events)
        persist()
        return record
    }

    /** Cleared ads of the last 24h, newest first. */
    @Synchronized
    fun recentBlocked(now: Long = System.currentTimeMillis()): List<AdBlockedRecord> =
        _state.value.blocked
            .filter { it.blockedAt >= now - retentionMs && it.blockedAt <= now + CLOCK_SKEW_ALLOWANCE_MS }
            .sortedByDescending { it.blockedAt }

    /**
     * "误拦了，放行并记住": removes the record from the 24h inbox and remembers its content
     * so the same notification is never cleared again. Returns true when a record was found.
     */
    @Synchronized
    fun release(recordId: String, remember: Boolean = true): Boolean {
        val target = _state.value.blocked.firstOrNull { it.id == recordId } ?: return false
        val keys = if (remember) {
            (listOf(target.id) + _state.value.releasedKeys.filterNot { it == target.id }).take(MAX_RELEASED_KEYS)
        } else {
            // Owner confirmed it really is an ad: drop it from the inbox without whitelisting it.
            _state.value.releasedKeys
        }
        _state.value = _state.value.copy(
            blocked = _state.value.blocked.filterNot { it.id == target.id },
            releasedKeys = keys,
        )
        persist()
        return true
    }

    /** Blocked count per app for the current calendar week (Monday 00:00 local time). */
    @Synchronized
    fun weeklyStats(now: Long = System.currentTimeMillis()): List<AppBlockStat> {
        val weekStart = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .atStartOfDay(zone).toInstant().toEpochMilli()
        return _state.value.events
            .filter { it.at >= weekStart && it.at <= now + CLOCK_SKEW_ALLOWANCE_MS }
            .groupBy { it.packageName }
            .map { (pkg, rows) ->
                AppBlockStat(
                    packageName = pkg,
                    appLabel = rows.lastOrNull { it.appLabel.isNotBlank() }?.appLabel
                        ?: ProactiveSignalPolicy.appLabel(pkg),
                    count = rows.size,
                )
            }
            .sortedWith(compareByDescending<AppBlockStat> { it.count }.thenBy { it.appLabel.lowercase(Locale.CHINA) })
    }

    private fun load() {
        val target = file ?: return
        if (!target.isFile) return
        runCatching {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            val muted = root.optJSONArray("mutedApps").let { array ->
                buildList<MutedApp> {
                    if (array != null) {
                        for (i in 0 until array.length()) {
                            val obj = array.optJSONObject(i) ?: continue
                            val pkg = obj.optString("packageName").trim()
                            if (!ProactiveSignalPolicy.isValidPackageName(pkg) || pkg == ProactiveSignalPolicy.SELF_PACKAGE) continue
                            if (any { it.packageName == pkg }) continue
                            add(MutedApp(pkg, obj.optString("label").trim().take(ProactiveSignalPolicy.MAX_APP_LABEL_CHARS)))
                        }
                    }
                }.take(MAX_MUTED_APPS)
            }
            val blocked = root.optJSONArray("blocked").let { array ->
                buildList {
                    if (array != null) {
                        for (i in 0 until array.length()) {
                            val obj = array.optJSONObject(i) ?: continue
                            val id = obj.optString("id")
                            val pkg = obj.optString("packageName")
                            if (id.isBlank() || pkg.isBlank()) continue
                            add(
                                AdBlockedRecord(
                                    id = id,
                                    packageName = pkg,
                                    appLabel = obj.optString("appLabel").ifBlank { ProactiveSignalPolicy.appLabel(pkg) },
                                    title = obj.optString("title"),
                                    text = obj.optString("text"),
                                    blockedAt = obj.optLong("blockedAt", 0L),
                                ),
                            )
                        }
                    }
                }.sortedByDescending { it.blockedAt }.take(MAX_BLOCKED_RECORDS)
            }
            val released = root.optJSONArray("releasedKeys").let { array ->
                buildList<String> {
                    if (array != null) {
                        for (i in 0 until array.length()) {
                            val key = array.optString(i).trim()
                            if (key.isNotBlank() && key !in this) add(key)
                        }
                    }
                }.take(MAX_RELEASED_KEYS)
            }
            val events = root.optJSONArray("events").let { array ->
                buildList {
                    if (array != null) {
                        for (i in 0 until array.length()) {
                            val obj = array.optJSONObject(i) ?: continue
                            val pkg = obj.optString("packageName")
                            if (pkg.isBlank()) continue
                            add(AdBlockEvent(pkg, obj.optString("appLabel"), obj.optLong("at", 0L)))
                        }
                    }
                }.takeLast(MAX_EVENTS)
            }
            _state.value = AdBlockShieldSnapshot(
                autoCleanEnabled = root.optBoolean("autoCleanEnabled", true),
                mutedApps = muted,
                blocked = blocked,
                releasedKeys = released,
                events = events,
            )
        }
    }

    private fun persist() {
        val target = file ?: return
        runCatching {
            val snapshot = _state.value
            val root = JSONObject().apply {
                put("schema", 1)
                put("autoCleanEnabled", snapshot.autoCleanEnabled)
                put("mutedApps", JSONArray().apply {
                    snapshot.mutedApps.forEach { app ->
                        put(JSONObject().apply {
                            put("packageName", app.packageName)
                            put("label", app.label)
                        })
                    }
                })
                put("blocked", JSONArray().apply {
                    snapshot.blocked.forEach { record ->
                        put(JSONObject().apply {
                            put("id", record.id)
                            put("packageName", record.packageName)
                            put("appLabel", record.appLabel)
                            put("title", record.title)
                            put("text", record.text)
                            put("blockedAt", record.blockedAt)
                        })
                    }
                })
                put("releasedKeys", JSONArray().apply { snapshot.releasedKeys.forEach { put(it) } })
                put("events", JSONArray().apply {
                    snapshot.events.forEach { event ->
                        put(JSONObject().apply {
                            put("packageName", event.packageName)
                            put("appLabel", event.appLabel)
                            put("at", event.at)
                        })
                    }
                })
            }
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val DEFAULT_RETENTION_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_STATS_RETENTION_MS = 8L * 24L * 60L * 60L * 1000L
        const val MAX_MUTED_APPS = 60
        const val MAX_BLOCKED_RECORDS = 100
        const val MAX_RELEASED_KEYS = 200
        const val MAX_EVENTS = 2000
        private const val CLOCK_SKEW_ALLOWANCE_MS = 5L * 60L * 1000L
    }
}
