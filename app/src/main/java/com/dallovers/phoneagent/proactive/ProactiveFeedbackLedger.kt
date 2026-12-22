package com.dallovers.phoneagent.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One piece of owner feedback on a proactive card. */
data class FeedbackEvent(
    val kind: String,
    val sourceApp: String,
    val conversationKey: String,
    val timestamp: Long,
) {
    val dismissed: Boolean get() = kind == KIND_DISMISS

    companion object {
        const val KIND_DISMISS = "dismiss"
        const val KIND_ACCEPT = "accept"
    }
}

/**
 * Learns from "暂不需要" / "聊一聊／采纳" so the assistant gets quieter where it was
 * unwelcome. Pure JVM, persisted locally.
 *
 * Demotion rules (all windowed, clock-injectable for tests):
 * - same conversation thread dismissed within [SAME_THREAD_WINDOW_MS] (12h) → demoted;
 * - same app dismissed at least [APP_DISMISS_THRESHOLD] (2) times within [APP_WINDOW_MS]
 *   (24h) and not accepted since → the whole app is demoted for that window;
 * - accepting a suggestion from the app clears the app-level demotion.
 */
class ProactiveFeedbackLedger(private val file: File? = null) {
    private val _events = MutableStateFlow<List<FeedbackEvent>>(emptyList())
    val events: StateFlow<List<FeedbackEvent>> = _events.asStateFlow()

    init {
        load()
    }

    @Synchronized
    fun recordDismissal(sourceApp: String, conversationKey: String, now: Long = System.currentTimeMillis()) {
        record(FeedbackEvent(FeedbackEvent.KIND_DISMISS, sourceApp.trim(), conversationKey.trim(), now))
    }

    @Synchronized
    fun recordAcceptance(sourceApp: String, conversationKey: String, now: Long = System.currentTimeMillis()) {
        record(FeedbackEvent(FeedbackEvent.KIND_ACCEPT, sourceApp.trim(), conversationKey.trim(), now))
    }

    @Synchronized
    fun isDemoted(sourceApp: String, conversationKey: String, now: Long = System.currentTimeMillis()): Boolean {
        val app = sourceApp.trim()
        val thread = conversationKey.trim()
        val recentDismissals = _events.value.filter {
            it.dismissed && it.timestamp in (now - APP_WINDOW_MS)..now
        }
        if (thread.isNotEmpty() && recentDismissals.any { it.conversationKey == thread && now - it.timestamp < SAME_THREAD_WINDOW_MS }) {
            return true
        }
        if (app.isNotEmpty()) {
            val latestDismiss = recentDismissals.filter { it.sourceApp == app }.maxOfOrNull { it.timestamp } ?: return false
            val dismissals = recentDismissals.count { it.sourceApp == app }
            val latestAccept = _events.value.filter {
                !it.dismissed && it.sourceApp == app && it.timestamp in (now - APP_WINDOW_MS)..now
            }.maxOfOrNull { it.timestamp } ?: Long.MIN_VALUE
            if (latestAccept > latestDismiss) return false
            if (dismissals >= APP_DISMISS_THRESHOLD) return true
        }
        return false
    }

    @Synchronized
    fun dismissCount(sourceApp: String, now: Long = System.currentTimeMillis()): Int =
        _events.value.count { it.dismissed && it.sourceApp == sourceApp.trim() && it.timestamp in (now - APP_WINDOW_MS)..now }

    @Synchronized
    fun clear() {
        _events.value = emptyList()
        persist()
    }

    private fun record(event: FeedbackEvent) {
        if (event.conversationKey.isEmpty() && event.sourceApp.isEmpty()) return
        val cutoff = event.timestamp - APP_WINDOW_MS
        _events.value = (listOf(event) + _events.value)
            .filter { it.timestamp >= cutoff }
            .take(MAX_EVENTS)
        persist()
    }

    private fun load() {
        val target = file ?: return
        if (!target.isFile) return
        runCatching {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            val array = root.optJSONArray("events") ?: return
            val rows = ArrayList<FeedbackEvent>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                rows += FeedbackEvent(
                    kind = obj.optString("kind").ifBlank { FeedbackEvent.KIND_DISMISS },
                    sourceApp = obj.optString("sourceApp"),
                    conversationKey = obj.optString("conversationKey"),
                    timestamp = obj.optLong("timestamp", 0L),
                )
            }
            _events.value = rows.sortedByDescending { it.timestamp }.take(MAX_EVENTS)
        }
    }

    private fun persist() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("events", JSONArray().apply {
                    _events.value.forEach { event ->
                        put(JSONObject().apply {
                            put("kind", event.kind)
                            put("sourceApp", event.sourceApp)
                            put("conversationKey", event.conversationKey)
                            put("timestamp", event.timestamp)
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
        const val APP_WINDOW_MS = 24L * 60L * 60L * 1000L
        const val SAME_THREAD_WINDOW_MS = 12L * 60L * 60L * 1000L
        const val APP_DISMISS_THRESHOLD = 2
        private const val MAX_EVENTS = 200
    }
}
