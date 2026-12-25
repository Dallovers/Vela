package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Consecutive non-red-line decisions for one app. */
data class SafetyDecisionStreaks(
    val consecutiveAllow: Int = 0,
    val consecutiveDeny: Int = 0,
)

/**
 * Local-only counter of the owner's "allow this once" / "cancel or stop" choices
 * on low- and medium-risk operations.
 *
 * Hard red lines (send message, payment, delete data, submit form, sensitive file
 * read) are never recorded, so they can never feed an auto-relax suggestion.
 */
class SafetyDecisionTracker(private val storageFile: File) {
    private val records = mutableListOf<DecisionRecord>()

    init {
        load()
    }

    /** Returns true when the decision was counted; false for red lines or blank apps. */
    @Synchronized
    fun record(
        appName: String,
        kind: ActionKind,
        allowed: Boolean,
        sensitiveFile: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (appName.isBlank() || isRedLine(kind, sensitiveFile)) return false
        records += DecisionRecord(appName.trim().take(40), allowed, nowMillis)
        while (records.size > MAX_RECORDS) records.removeAt(0)
        persist()
        return true
    }

    @Synchronized
    fun streaks(appName: String): SafetyDecisionStreaks {
        var allow = 0
        var deny = 0
        for (record in records) {
            if (!record.appName.equals(appName.trim(), ignoreCase = true)) continue
            if (record.allowed) {
                allow++
                deny = 0
            } else {
                deny++
                allow = 0
            }
        }
        return SafetyDecisionStreaks(allow, deny)
    }

    @Synchronized
    fun clear() {
        records.clear()
        persist()
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private const val MAX_RECORDS = 200

        fun isRedLine(kind: ActionKind, sensitiveFile: Boolean = false): Boolean =
            kind in ActionKind.HIGH_RISK || sensitiveFile
    }

    private data class DecisionRecord(
        val appName: String,
        val allowed: Boolean,
        val atMillis: Long,
    )

    private fun load() {
        if (!storageFile.isFile) return
        runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return
            val arr = root.optJSONArray("events") ?: return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val app = o.optString("appName")
                if (app.isBlank()) continue
                records += DecisionRecord(
                    appName = app.take(40),
                    allowed = o.optBoolean("allowed"),
                    atMillis = o.optLong("at", 0L),
                )
            }
        }
    }

    private fun persist() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("events", JSONArray().apply {
                    records.forEach { r ->
                        put(JSONObject()
                            .put("appName", r.appName)
                            .put("allowed", r.allowed)
                            .put("at", r.atMillis))
                    }
                })
            }
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
