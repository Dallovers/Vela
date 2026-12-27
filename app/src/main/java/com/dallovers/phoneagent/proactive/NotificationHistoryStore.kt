package com.dallovers.phoneagent.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One silently recorded notification (sensitive ones never reach this store). */
data class NotificationRecord(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val threadLabel: String,
    val threadKey: String,
    val title: String,
    val text: String,
    val postedAt: Long,
) {
    /** One-line preview for digest groups and the history timeline. */
    val preview: String get() = text.replace('\n', ' ').trim().ifBlank { title }.take(120)
}

/** Records grouped by app + conversation (thread), newest thread first. */
data class NotificationThread(
    val threadKey: String,
    val packageName: String,
    val appLabel: String,
    val threadLabel: String,
    /** Newest first. */
    val records: List<NotificationRecord>,
) {
    val count: Int get() = records.size
    val latestAt: Long get() = records.firstOrNull()?.postedAt ?: 0L
    val latest: NotificationRecord? get() = records.firstOrNull()

    /** Full text of the newest [limit] records, newest first — used for aggregated reading. */
    fun combinedText(limit: Int = 8): String = records
        .take(limit)
        .joinToString("\n") { record -> record.text.replace('\n', ' ').trim().ifBlank { record.title } }
}

/**
 * Vela's own rolling notification history (Member B, phase 2).
 *
 * Because Android's system notification history is private, Vela records every
 * whitelisted-source notification locally while it holds notification-listener access.
 * Retention: [retentionMs] (48h) or [maxEntries] (500) — whichever cuts first.
 * Sensitive notifications (OTP / bank / payment / login) are skipped before storage.
 */
class NotificationHistoryStore(
    private val file: File? = null,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val retentionMs: Long = DEFAULT_RETENTION_MS,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val _records = MutableStateFlow<List<NotificationRecord>>(emptyList())
    val records: StateFlow<List<NotificationRecord>> = _records.asStateFlow()

    init {
        load()
    }

    /**
     * Ingests one notification from a listener callback (or [activeNotifications] pull).
     * Returns the stored record, or null when filtered out (self / muted / empty / sensitive).
     * [appLabel] should be the real app name resolved from PackageManager. Identical content
     * replaces the existing record (updates move to the top instead of duplicating).
     */
    @Synchronized
    fun ingest(
        packageName: String,
        title: String,
        text: String,
        postedAt: Long,
        appLabel: String? = null,
        threadLabel: String? = null,
        mutedPackages: Set<String> = emptySet(),
    ): NotificationRecord? {
        if (SensitiveNotificationFilter.decide(packageName, title, text, mutedPackages) != IngestDecision.RECORD) {
            return null
        }
        val resolvedLabel = appLabel?.trim()?.takeIf { it.isNotEmpty() }
            ?: ProactiveSignalPolicy.appLabel(packageName)
        val cleanTitle = title.trim().replace(WHITESPACE, " ").take(MAX_TITLE_CHARS).ifBlank { resolvedLabel }
        val cleanText = SensitiveNotificationFilter.redact(text.trim()).take(MAX_TEXT_CHARS)
        val label = threadLabel?.trim()?.take(40)?.ifBlank { null }
            ?: cleanTitle.take(40).ifBlank { resolvedLabel }
        val threadKey = ProactiveSignalPolicy.threadKey(packageName, label)
        val record = NotificationRecord(
            id = stableId(packageName, threadKey, cleanTitle, cleanText),
            packageName = packageName,
            appLabel = resolvedLabel.ifBlank { ProactiveSignalPolicy.appLabel(packageName) },
            threadLabel = label,
            threadKey = threadKey,
            title = cleanTitle,
            text = cleanText,
            postedAt = postedAt,
        )
        val current = _records.value.filterNot { it.id == record.id }
        val next = (listOf(record) + current)
            .sortedByDescending { it.postedAt }
            .let { prune(it, record.postedAt) }
        _records.value = next
        persist()
        return record
    }

    @Synchronized
    fun prune(now: Long) {
        val next = prune(_records.value, now)
        if (next.size != _records.value.size) {
            _records.value = next
            persist()
        }
    }

    /** Records newer than or equal to [sinceMillis], newest first. */
    @Synchronized
    fun since(sinceMillis: Long): List<NotificationRecord> =
        _records.value.filter { it.postedAt >= sinceMillis }.sortedByDescending { it.postedAt }

    /** Records from the last [windowMs] before [now], newest first. */
    fun recent(windowMs: Long, now: Long = System.currentTimeMillis()): List<NotificationRecord> =
        since(now - windowMs).filter { it.postedAt <= now }

    /** All records in the last 24h starting at local midnight of [now]. */
    fun today(now: Long = System.currentTimeMillis()): List<NotificationRecord> {
        val startOfDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .atStartOfDay(zone).toInstant().toEpochMilli()
        return since(startOfDay).filter { it.postedAt <= now }
    }

    /**
     * Batch feed for Member C's AmbientBriefingSynthesizer: original body and time stay
     * intact in [ProactiveSignal.content] (nothing is truncated here), newest first.
     */
    @Synchronized
    fun signals(sinceMillis: Long = 0L): List<ProactiveSignal> =
        since(sinceMillis).map { record ->
            ProactiveSignal(
                id = "hist-${record.id}",
                source = SignalSource.NOTIFICATION,
                sourceApp = record.packageName,
                title = record.title,
                content = buildString {
                    append(formatTime(record.postedAt)).append(" · ").append(record.appLabel).append('\n')
                    if (record.title.isNotBlank()) append(record.title).append('\n')
                    append(record.text)
                }.trim(),
                dedupKey = record.id,
                createdAt = record.postedAt,
            )
        }

    /** Groups records newer than [sinceMillis] by app + conversation thread. */
    @Synchronized
    fun threads(sinceMillis: Long = 0L): List<NotificationThread> =
        since(sinceMillis)
            .groupBy { it.threadKey }
            .map { (key, rows) ->
                val newest = rows.maxByOrNull { it.postedAt }!!
                NotificationThread(
                    threadKey = key,
                    packageName = newest.packageName,
                    appLabel = newest.appLabel,
                    threadLabel = newest.threadLabel,
                    records = rows.sortedByDescending { it.postedAt },
                )
            }
            .sortedByDescending { it.latestAt }

    @Synchronized
    fun count(): Int = _records.value.size

    @Synchronized
    fun clear() {
        _records.value = emptyList()
        persist()
    }

    private fun prune(records: List<NotificationRecord>, now: Long): List<NotificationRecord> {
        val cutoff = now - retentionMs
        return records
            .filter { it.postedAt >= cutoff && it.postedAt <= now + CLOCK_SKEW_ALLOWANCE_MS }
            .sortedByDescending { it.postedAt }
            .take(maxEntries)
    }

    private fun formatTime(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone).format(DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA))

    private fun stableId(packageName: String, threadKey: String, title: String, text: String): String {
        val canonical = "$packageName|$threadKey|$title|$text"
        val digest = MessageDigest.getInstance("SHA-1").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun load() {
        val target = file ?: return
        if (!target.isFile) return
        runCatching {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            val array = root.optJSONArray("records") ?: return
            val rows = ArrayList<NotificationRecord>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                rows += NotificationRecord(
                    id = id,
                    packageName = obj.optString("packageName"),
                    appLabel = obj.optString("appLabel"),
                    threadLabel = obj.optString("threadLabel"),
                    threadKey = obj.optString("threadKey"),
                    title = obj.optString("title"),
                    text = obj.optString("text"),
                    postedAt = obj.optLong("postedAt", 0L),
                )
            }
            _records.value = rows.sortedByDescending { it.postedAt }.take(maxEntries)
        }
    }

    private fun persist() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("records", JSONArray().apply {
                    _records.value.forEach { record ->
                        put(JSONObject().apply {
                            put("id", record.id)
                            put("packageName", record.packageName)
                            put("appLabel", record.appLabel)
                            put("threadLabel", record.threadLabel)
                            put("threadKey", record.threadKey)
                            put("title", record.title)
                            put("text", record.text)
                            put("postedAt", record.postedAt)
                        })
                    }
                })
            }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 500
        const val DEFAULT_RETENTION_MS = 48L * 60L * 60L * 1000L
        private const val MAX_TITLE_CHARS = 160
        private const val MAX_TEXT_CHARS = 4000
        private const val CLOCK_SKEW_ALLOWANCE_MS = 5L * 60L * 1000L
        private val WHITESPACE = Regex("\\s+")
    }
}
