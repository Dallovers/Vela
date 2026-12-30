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
    /** Human-readable target shown in the "提醒偏好" list (e.g. "学习通 · 作业提醒"). */
    val label: String = "",
) {
    val dismissed: Boolean get() = kind == KIND_DISMISS
    val muted: Boolean get() = kind == KIND_MUTE

    companion object {
        const val KIND_DISMISS = "dismiss"
        const val KIND_ACCEPT = "accept"
        /** Explicit "以后少提醒这类": permanent until the owner restores it. */
        const val KIND_MUTE = "mute"
    }
}

/** One active "以后少提醒这类" rule: [appOnly] mutes the whole app, otherwise just one thread. */
data class MutePreference(
    val sourceApp: String,
    val conversationKey: String,
    val label: String,
    val timestamp: Long,
) {
    val appOnly: Boolean get() = conversationKey.isBlank()
}

/**
 * Learns from "暂不需要" / "聊一聊／采纳" so the assistant gets quieter where it was
 * unwelcome. Pure JVM, persisted locally.
 *
 * Demotion rules (all windowed, clock-injectable for tests):
 * - same conversation thread dismissed within [SAME_THREAD_WINDOW_MS] (12h) → demoted;
 * - same app dismissed at least [APP_DISMISS_THRESHOLD] (2) times within [APP_WINDOW_MS]
 *   (24h) and not accepted since → the whole app is demoted for that window;
 * - accepting a suggestion from the app clears the app-level demotion;
 * - an explicit mute ("以后少提醒这类" / "少提醒这个应用") keeps the thread or app demoted
 *   until [restoreMute] removes it — mutes never expire with the windows above.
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

    /** "以后少提醒这类": permanently demotes one conversation thread until restored. */
    @Synchronized
    fun muteThread(
        sourceApp: String,
        conversationKey: String,
        label: String = "",
        now: Long = System.currentTimeMillis(),
    ) {
        val app = sourceApp.trim()
        val thread = conversationKey.trim()
        if (thread.isEmpty()) {
            muteApp(app, label, now)
            return
        }
        record(FeedbackEvent(FeedbackEvent.KIND_MUTE, app, thread, now, label.trim().take(60)))
    }

    /** "少提醒这个应用": permanently demotes everything from one app until restored. */
    @Synchronized
    fun muteApp(sourceApp: String, label: String = "", now: Long = System.currentTimeMillis()) {
        val app = sourceApp.trim()
        if (app.isEmpty()) return
        record(FeedbackEvent(FeedbackEvent.KIND_MUTE, app, "", now, label.trim().take(60)))
    }

    /**
     * Removes the explicit mute for [conversationKey] (blank = app-level) and the dismissals
     * that led to the same target, so reminders start flowing again right away.
     */
    @Synchronized
    fun restoreMute(sourceApp: String, conversationKey: String) {
        val app = sourceApp.trim()
        val thread = conversationKey.trim()
        val next = _events.value.filterNot { event ->
            if (event.sourceApp != app) return@filterNot false
            if (thread.isEmpty()) {
                (event.muted && event.conversationKey.isEmpty()) || event.dismissed
            } else {
                event.conversationKey == thread && (event.muted || event.dismissed)
            }
        }
        if (next.size == _events.value.size) return
        _events.value = next
        persist()
    }

    /** Active "以后少提醒这类" rules, newest first. */
    @Synchronized
    fun mutePreferences(): List<MutePreference> = _events.value
        .filter { it.muted }
        .distinctBy { it.sourceApp to it.conversationKey }
        .map { MutePreference(it.sourceApp, it.conversationKey, it.label, it.timestamp) }

    @Synchronized
    fun isDemoted(sourceApp: String, conversationKey: String, now: Long = System.currentTimeMillis()): Boolean {
        val app = sourceApp.trim()
        val thread = conversationKey.trim()
        if (isExplicitlyMuted(app, thread)) return true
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

    private fun isExplicitlyMuted(app: String, thread: String): Boolean =
        _events.value.any { event ->
            event.muted && (
                (thread.isNotEmpty() && event.conversationKey == thread) ||
                    (app.isNotEmpty() && event.conversationKey.isEmpty() && event.sourceApp == app)
                )
        }

    private fun record(event: FeedbackEvent) {
        if (event.conversationKey.isEmpty() && event.sourceApp.isEmpty()) return
        val cutoff = event.timestamp - APP_WINDOW_MS
        _events.value = (listOf(event) + _events.value)
            // Explicit mutes never expire; dismissals/acceptances stay windowed.
            .filter { it.muted || it.timestamp >= cutoff }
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
                    label = obj.optString("label").take(60),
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
                            if (event.label.isNotBlank()) put("label", event.label)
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
