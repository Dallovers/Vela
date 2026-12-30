package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal

/**
 * Labels are 2–5 natural Chinese characters, with no subtitles, no engineering
 * words and no explanatory filler. Designed for a minimal large-number header card.
 */
enum class OverviewMetricKey(val label: String) {
    ALL_MEMORIES("全部记忆"),
    AUTO_REMEMBERED("自动记住"),
    SAVED_CALLS("今日省调用"),
    SAVED_TOKENS("省额度"),
    ACTIVE_WATCHDOGS("盯梢中"),
    ADS_BLOCKED("拦广告"),
    PENDING_PICKUPS("待取件"),
}

data class OverviewMetric(
    val key: OverviewMetricKey,
    val value: Int,
) {
    val label: String get() = key.label
    val displayValue: String get() = value.toString()
    /** Minimal header-card text: short label + exact number, never a subtitle. */
    val cardText: String get() = "$label $value"
}

data class OwnerOverviewCounts(
    val fileCount: Int = 0,
    val shortTermMemoryCount: Int = 0,
    val autoRememberedCount: Int = 0,
    val savedCallsToday: Int = 0,
    val estimatedSavedTokensToday: Int = 0,
    val activeWatchdogs: Int = 0,
    val adsBlockedToday: Int = 0,
    val pendingPickups: Int = 0,
    val nowMillis: Long = System.currentTimeMillis(),
)

data class OwnerOverview(
    val metrics: List<OverviewMetric>,
    val headline: OverviewMetric,
) {
    fun byKey(key: OverviewMetricKey): OverviewMetric? = metrics.firstOrNull { it.key == key }
}

/**
 * Pure-JVM aggregator turning scattered local store snapshots into a clean,
 * minimal header-card metric list. No Android dependency, no subtitle strings.
 */
object OwnerOverviewMetrics {
    fun fromCounts(counts: OwnerOverviewCounts): OwnerOverview {
        val metrics = listOf(
            OverviewMetric(OverviewMetricKey.ALL_MEMORIES, nonNegative(counts.fileCount) + nonNegative(counts.shortTermMemoryCount)),
            OverviewMetric(OverviewMetricKey.AUTO_REMEMBERED, nonNegative(counts.autoRememberedCount)),
            OverviewMetric(OverviewMetricKey.SAVED_CALLS, nonNegative(counts.savedCallsToday)),
            OverviewMetric(OverviewMetricKey.SAVED_TOKENS, nonNegative(counts.estimatedSavedTokensToday)),
            OverviewMetric(OverviewMetricKey.ACTIVE_WATCHDOGS, nonNegative(counts.activeWatchdogs)),
            OverviewMetric(OverviewMetricKey.ADS_BLOCKED, nonNegative(counts.adsBlockedToday)),
            OverviewMetric(OverviewMetricKey.PENDING_PICKUPS, nonNegative(counts.pendingPickups)),
        )
        return OwnerOverview(metrics = metrics, headline = metrics.first())
    }

    /** Aggregates from already-loaded snapshots; caller supplies adsBlockedToday from its ad ledger. */
    fun fromSnapshots(
        attachments: List<IndexedAttachment> = emptyList(),
        shortTermMemories: List<ShortTermMemoryItem> = emptyList(),
        budget: TokenBudgetSnapshot = TokenBudgetSnapshot(),
        watchdogTasks: List<WatchdogTask> = emptyList(),
        pendingPickups: List<ExpressPickup> = emptyList(),
        adsBlockedToday: Int = 0,
        nowMillis: Long = System.currentTimeMillis(),
    ): OwnerOverview = fromCounts(
        OwnerOverviewCounts(
            fileCount = attachments.size,
            shortTermMemoryCount = shortTermMemories.count { !it.isExpired(nowMillis) },
            autoRememberedCount = shortTermMemories.count { !it.isExpired(nowMillis) && isAutoSource(it.source) },
            savedCallsToday = budget.savedCallsToday,
            estimatedSavedTokensToday = budget.estimatedSavedTokensToday,
            activeWatchdogs = watchdogTasks.count { it.status == WatchdogStatus.RUNNING && (it.expiresAt <= 0L || it.expiresAt > nowMillis) },
            adsBlockedToday = adsBlockedToday,
            pendingPickups = pendingPickups.count { it.status == ExpressStatus.PENDING_PICKUP },
            nowMillis = nowMillis,
        ),
    )

    /** Convenience entry point for the four pure-JVM local stores. */
    fun fromJvmStores(
        shortTermStore: ShortTermMemoryStore? = null,
        budgetStore: TokenBudgetStore? = null,
        watchdogStore: WatchdogStore? = null,
        expressStore: ExpressPickupStore? = null,
        attachments: List<IndexedAttachment> = emptyList(),
        adsBlockedToday: Int = 0,
        nowMillis: Long = System.currentTimeMillis(),
    ): OwnerOverview = fromSnapshots(
        attachments = attachments,
        shortTermMemories = shortTermStore?.all(nowMillis).orEmpty(),
        budget = budgetStore?.snapshot(nowMillis) ?: TokenBudgetSnapshot(),
        watchdogTasks = watchdogStore?.all().orEmpty(),
        pendingPickups = expressStore?.pending().orEmpty(),
        adsBlockedToday = adsBlockedToday,
        nowMillis = nowMillis,
    )

    /** Counts owner-facing notifications that the v8 four-tier classifier blocked today. */
    fun countAdsBlockedToday(
        signals: List<ProactiveSignal>,
        classifier: NotificationAdClassifier = NotificationAdClassifier(),
        ctx: AdClassificationContext = AdClassificationContext(),
    ): Int = signals.count { signal ->
        signal.createdAt <= ctx.nowMillis &&
            ctx.nowMillis - signal.createdAt < DAY_MS &&
            classifier.classify(signal, ctx).decision == NotificationDecision.AD_BLOCK
    }

    internal fun isAutoSource(source: String): Boolean =
        MemorySource.display(source) != MemorySource.MANUAL

    private fun nonNegative(value: Int): Int = value.coerceAtLeast(0)

    private const val DAY_MS = 24L * 60L * 60L * 1000L
}
