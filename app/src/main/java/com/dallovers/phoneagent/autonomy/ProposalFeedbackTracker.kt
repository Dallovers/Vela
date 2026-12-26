package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The three reactions the owner can have to a proposal. */
enum class FeedbackKind { APPROVED, DISMISSED, CHATTED }

/** One class of signals the owner keeps reacting to the same way. */
data class FeedbackBucket(
    val sourceApp: String,
    val topic: String,
    var approved: Int = 0,
    var dismissed: Int = 0,
    var chatted: Int = 0,
) {
    val total: Int get() = approved + dismissed + chatted
}

/** A proactive question to ask the owner after a stable ignore pattern. */
data class NoiseInsight(
    val sourceApp: String,
    val topic: String,
    val dismissedInARow: Int,
    val suggestedPrompt: String,
)

/**
 * Tracks how the owner reacts to each (sourceApp, topic) class and detects a
 * stable "I keep ignoring these" pattern.
 *
 * v3: optional storageFile persists counts + consecutive-ignore streaks to JSON,
 * so killing the process no longer resets noise learning. No-arg construction
 * stays fully backward compatible (in-memory only).
 */
class ProposalFeedbackTracker(
    private val ignoreThreshold: Int = 3,
    private val storageFile: File? = null,
) {
    private val buckets = linkedMapOf<String, FeedbackBucket>()
    private val lastDismissalStreak = linkedMapOf<String, Int>()

    init {
        if (storageFile != null) load()
    }

    @Synchronized
    fun record(sourceApp: String, topic: String, kind: FeedbackKind) {
        val key = keyOf(sourceApp, topic)
        val bucket = buckets.getOrPut(key) { FeedbackBucket(sourceApp, topic) }
        when (kind) {
            FeedbackKind.APPROVED -> {
                bucket.approved++
                lastDismissalStreak[key] = 0
            }
            FeedbackKind.DISMISSED -> {
                bucket.dismissed++
                lastDismissalStreak[key] = (lastDismissalStreak[key] ?: 0) + 1
            }
            FeedbackKind.CHATTED -> {
                bucket.chatted++
                lastDismissalStreak[key] = 0
            }
        }
        persist()
    }

    /** Fires once per class as soon as the consecutive-ignore threshold is reached. */
    fun detectNoiseInsights(): List<NoiseInsight> = lastDismissalStreak
        .filter { (_, streak) -> streak >= ignoreThreshold && streak == ignoreThreshold }
        .mapNotNull { (key, streak) ->
            val bucket = buckets[key] ?: return@mapNotNull null
            NoiseInsight(
                sourceApp = bucket.sourceApp,
                topic = bucket.topic,
                dismissedInARow = streak,
                suggestedPrompt = "你最近连续忽略了 $streak 次「${bucket.sourceApp}」的${if (bucket.topic.isBlank()) "主动建议" else "「${bucket.topic}」相关建议"}，" +
                    "要不要以后这类消息我只收进今日简报、不再置顶打扰？",
            )
        }

    fun bucketOf(sourceApp: String, topic: String): FeedbackBucket? = buckets[keyOf(sourceApp, topic)]

    @Synchronized
    fun clear() {
        buckets.clear()
        lastDismissalStreak.clear()
        persist()
    }

    private fun keyOf(sourceApp: String, topic: String): String =
        "${sourceApp.trim().lowercase()}|${topic.trim().lowercase().take(24)}"

    private fun load() {
        val file = storageFile ?: return
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("buckets") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val app = o.optString("sourceApp")
                val topic = o.optString("topic")
                if (app.isEmpty() && topic.isEmpty()) continue
                buckets[keyOf(app, topic)] = FeedbackBucket(
                    sourceApp = app,
                    topic = topic,
                    approved = o.optInt("approved"),
                    dismissed = o.optInt("dismissed"),
                    chatted = o.optInt("chatted"),
                )
            }
            val streaks = root.optJSONObject("streaks") ?: JSONObject()
            streaks.keys().forEach { key -> lastDismissalStreak[key] = streaks.optInt(key) }
        }
    }

    private fun persist() {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("buckets", JSONArray().apply {
                    buckets.values.forEach { b ->
                        put(JSONObject().apply {
                            put("sourceApp", b.sourceApp)
                            put("topic", b.topic)
                            put("approved", b.approved)
                            put("dismissed", b.dismissed)
                            put("chatted", b.chatted)
                        })
                    }
                })
                put("streaks", JSONObject().apply {
                    lastDismissalStreak.forEach { (k, v) -> put(k, v) }
                })
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
