package com.dallovers.phoneagent.proactive

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Daily wall-clock time at which a scheduled rule should patrol. */
data class PatrolSpec(val ruleId: String, val hour: Int, val minute: Int) {
    companion object {
        private val TIME = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})")

        /**
         * Reads `HH:mm` from a rule's detail text (e.g. "每晚 20:00 副屏巡检"), defaulting
         * to 20:00 when the owner created a custom rule without a parseable time.
         */
        fun fromRule(rule: ProactiveRule): PatrolSpec {
            val match = TIME.find(rule.detail)
            val hour = match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..23 } ?: 20
            val minute = match?.groupValues?.getOrNull(2)?.toIntOrNull()?.takeIf { it in 0..59 } ?: 0
            return PatrolSpec(rule.id, hour, minute)
        }
    }
}

/** One concrete patrol execution, used for idempotency and offline-delay accounting. */
data class PatrolRun(
    val ruleId: String,
    val bucketKey: String,
    val scheduledAt: Long,
    val startedAt: Long,
) {
    val delayMs: Long get() = (startedAt - scheduledAt).coerceAtLeast(0L)

    companion object {
        const val DELAY_NOTICE_THRESHOLD_MS = 10L * 60L * 1000L
    }
}

/**
 * Pure scheduling math for the nightly patrol rule.
 *
 * WorkManager periodic work can fire late, early, or twice (e.g. after reboot). The
 * planner answers "is this rule due right now, and which occurrence does it belong to?"
 * from a persisted bucket key, so each calendar day runs exactly once no matter how
 * many times the worker is invoked.
 */
class PatrolPlanner(private val zone: ZoneId = ZoneId.systemDefault()) {
    fun mostRecentOccurrence(spec: PatrolSpec, nowMillis: Long): Long {
        val now = at(nowMillis)
        var occurrence = now.toLocalDate().atTime(LocalTime.of(spec.hour, spec.minute)).atZone(zone)
        if (occurrence.isAfter(now)) occurrence = occurrence.minusDays(1)
        return occurrence.toInstant().toEpochMilli()
    }

    fun nextOccurrence(spec: PatrolSpec, nowMillis: Long): Long {
        val now = at(nowMillis)
        var occurrence = now.toLocalDate().atTime(LocalTime.of(spec.hour, spec.minute)).atZone(zone)
        if (!occurrence.isAfter(now)) occurrence = occurrence.plusDays(1)
        return occurrence.toInstant().toEpochMilli()
    }

    fun bucketKey(spec: PatrolSpec, scheduledAtMillis: Long): String {
        val date = at(scheduledAtMillis).toLocalDate()
        return date.format(DateTimeFormatter.ISO_LOCAL_DATE) +
            "@" + String.format(Locale.ROOT, "%02d:%02d", spec.hour, spec.minute)
    }

    fun due(spec: PatrolSpec, nowMillis: Long, lastBucketKey: String?): PatrolRun? {
        val scheduled = mostRecentOccurrence(spec, nowMillis)
        val bucket = bucketKey(spec, scheduled)
        if (bucket == lastBucketKey) return null
        return PatrolRun(spec.ruleId, bucket, scheduled, nowMillis)
    }

    /** Human note when a run happened well after its scheduled time (device was off/offline). */
    fun delayedNote(run: PatrolRun): String? {
        if (run.delayMs < PatrolRun.DELAY_NOTICE_THRESHOLD_MS) return null
        val minutes = run.delayMs / 60_000L
        val span = when {
            minutes < 60L -> "$minutes 分钟"
            minutes % 60L == 0L -> "${minutes / 60} 小时"
            else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        }
        return "手机离线了约 $span，帮看已延后补上"
    }

    private fun at(millis: Long): ZonedDateTime = ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)
}

/**
 * Persisted idempotency ledger: last executed bucket per rule plus recent offline
 * delays so the next patrol summary can mention them. Pure JVM (org.json only).
 */
class PatrolLedger(private val file: File? = null) {
    private val lastBuckets = LinkedHashMap<String, String>()
    private val delays = ArrayList<String>()

    init {
        load()
    }

    @Synchronized
    fun lastBucket(ruleId: String): String? = lastBuckets[ruleId]

    @Synchronized
    fun record(run: PatrolRun, planner: PatrolPlanner) {
        lastBuckets[run.ruleId] = run.bucketKey
        planner.delayedNote(run)?.let { delays.add(0, "$it（${run.bucketKey}）") }
        while (delays.size > MAX_DELAYS) delays.removeAt(delays.size - 1)
        save()
    }

    @Synchronized
    fun pendingDelays(): List<String> = delays.toList()

    @Synchronized
    fun clearDelays() {
        delays.clear()
        save()
    }

    /** Drops buckets of rules that no longer exist or are disabled. */
    @Synchronized
    fun retainRules(ruleIds: Set<String>) {
        val removed = lastBuckets.keys.filterNot { it in ruleIds }
        if (removed.isNotEmpty()) {
            removed.forEach(lastBuckets::remove)
            save()
        }
    }

    private fun load() {
        val target = file ?: return
        if (!target.isFile) return
        runCatching {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            root.optJSONObject("lastBuckets")?.let { obj ->
                for (key in obj.keys()) {
                    val bucket = obj.optString(key)
                    if (bucket.isNotBlank()) lastBuckets[key] = bucket
                }
            }
            root.optJSONArray("delays")?.let { array ->
                for (i in 0 until array.length()) {
                    val note = array.optString(i)
                    if (note.isNotBlank()) delays += note
                }
            }
        }
    }

    private fun save() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("lastBuckets", JSONObject().apply { lastBuckets.forEach { (key, value) -> put(key, value) } })
                put("delays", JSONArray().apply { delays.forEach(::put) })
            }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private companion object {
        const val MAX_DELAYS = 20
    }
}
