package com.dallovers.phoneagent.autonomy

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
 * stable "I keep ignoring these" pattern. Pure JVM; the caller owns persistence.
 */
class ProposalFeedbackTracker(
    private val ignoreThreshold: Int = 3,
) {
    private val buckets = linkedMapOf<String, FeedbackBucket>()
    private val lastDismissalStreak = linkedMapOf<String, Int>()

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

    fun clear() {
        buckets.clear()
        lastDismissalStreak.clear()
    }

    private fun keyOf(sourceApp: String, topic: String): String =
        "${sourceApp.trim().lowercase()}|${topic.trim().lowercase().take(24)}"
}
