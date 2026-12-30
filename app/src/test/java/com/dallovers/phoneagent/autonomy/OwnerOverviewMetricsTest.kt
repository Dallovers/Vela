package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OwnerOverviewMetricsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_796_400_000_000L

    @Test
    fun fromCountsAggregatesAllSevenMetricsWithExactNumbers() {
        val overview = OwnerOverviewMetrics.fromCounts(
            OwnerOverviewCounts(
                fileCount = 30,
                shortTermMemoryCount = 12,
                autoRememberedCount = 5,
                savedCallsToday = 18,
                estimatedSavedTokensToday = 21_600,
                activeWatchdogs = 2,
                adsBlockedToday = 7,
                pendingPickups = 3,
            ),
        )
        assertEquals(7, overview.metrics.size)
        assertEquals("全部记忆 42", overview.headline.cardText)
        assertEquals(5, overview.byKey(OverviewMetricKey.AUTO_REMEMBERED)!!.value)
        assertEquals(18, overview.byKey(OverviewMetricKey.SAVED_CALLS)!!.value)
        assertEquals(21_600, overview.byKey(OverviewMetricKey.SAVED_TOKENS)!!.value)
        assertEquals(2, overview.byKey(OverviewMetricKey.ACTIVE_WATCHDOGS)!!.value)
        assertEquals(7, overview.byKey(OverviewMetricKey.ADS_BLOCKED)!!.value)
        assertEquals(3, overview.byKey(OverviewMetricKey.PENDING_PICKUPS)!!.value)
    }

    @Test
    fun everyLabelIsTwoToFiveCharsWithNoSubtitleOrEngineeringWord() {
        val overview = OwnerOverviewMetrics.fromCounts(OwnerOverviewCounts())
        overview.metrics.forEach { metric ->
            assertTrue("标签长度不合规：${metric.label}", metric.label.length in 2..5)
            assertFalse("标签含副标题：${metric.label}", Regex("""[A-Za-z0-9_：:，。；\s]""").containsMatchIn(metric.label))
            assertEquals("${metric.label} 0", metric.cardText)
        }
    }

    @Test
    fun negativeCountsAreClampedAndEmptyOverviewIsAllZero() {
        val overview = OwnerOverviewMetrics.fromCounts(
            OwnerOverviewCounts(fileCount = -5, shortTermMemoryCount = -2, savedCallsToday = -1),
        )
        assertTrue(overview.metrics.all { it.value == 0 })
        assertEquals("全部记忆 0", overview.headline.cardText)
    }

    @Test
    fun fromSnapshotsExcludesExpiredMemoriesAndManualSourcesFromAutoCount() {
        val memories = listOf(
            ShortTermMemoryItem("高数作业", "高等数学", now, now + 3_600_000L, MemorySource.NOTIFICATION),
            ShortTermMemoryItem("手动记一条", "手动", now, now + 3_600_000L, MemorySource.MANUAL),
            ShortTermMemoryItem("过期记忆", "旧", now - 10_000L, now - 1L, MemorySource.CHAT),
        )
        val overview = OwnerOverviewMetrics.fromSnapshots(
            attachments = listOf(IndexedAttachment("讲义.pdf"), IndexedAttachment("提纲.md")),
            shortTermMemories = memories,
            nowMillis = now,
        )
        assertEquals("全部记忆 4", overview.headline.cardText)
        assertEquals(1, overview.byKey(OverviewMetricKey.AUTO_REMEMBERED)!!.value)
    }

    @Test
    fun fromSnapshotsCountsOnlyRunningNonExpiredWatchdogsAndPendingPickups() {
        val tasks = listOf(
            WatchdogTask(title = "盯活动", targetContent = "", channel = WatchdogChannel.NOTIFICATION_TOPIC, status = WatchdogStatus.RUNNING, expiresAt = now + 1000L),
            WatchdogTask(title = "已暂停", targetContent = "", channel = WatchdogChannel.NOTIFICATION_TOPIC, status = WatchdogStatus.PAUSED, expiresAt = now + 1000L),
            WatchdogTask(title = "已过期", targetContent = "", channel = WatchdogChannel.NOTIFICATION_TOPIC, status = WatchdogStatus.RUNNING, expiresAt = now - 1L),
        )
        val pickups = listOf(
            ExpressPickup(pickupCode = "12-3-4567"),
            ExpressPickup(pickupCode = "A108", status = ExpressStatus.SIGNED),
        )
        val overview = OwnerOverviewMetrics.fromSnapshots(
            watchdogTasks = tasks,
            pendingPickups = pickups,
            nowMillis = now,
        )
        assertEquals(1, overview.byKey(OverviewMetricKey.ACTIVE_WATCHDOGS)!!.value)
        assertEquals(1, overview.byKey(OverviewMetricKey.PENDING_PICKUPS)!!.value)
    }

    @Test
    fun fromJvmStoresReadsAllFourLocalStores() {
        val shortTerm = ShortTermMemoryStore(File(temp.root, "short.json"))
        shortTerm.add(ShortTermMemoryItem("明天考高数", "高等数学", now, now + 86_400_000L, MemorySource.NOTIFICATION), nowMillis = now)
        shortTerm.add(ShortTermMemoryItem("手动添加", "手动", now, now + 86_400_000L, MemorySource.MANUAL), nowMillis = now)

        val budget = TokenBudgetStore(File(temp.root, "budget.json"))
        budget.recordLocalTemplate(now)
        budget.recordSilentLocal(now)

        val watchdog = WatchdogStore(File(temp.root, "watchdog.json"))
        watchdog.save(WatchdogTask(title = "盯通知", targetContent = "", channel = WatchdogChannel.NOTIFICATION_TOPIC, createdAt = now, expiresAt = now + 1000L))

        val express = ExpressPickupStore(File(temp.root, "express.json"))
        express.upsert(ExpressPickup(pickupCode = "8-3-209", detectedAt = now))

        val overview = OwnerOverviewMetrics.fromJvmStores(
            shortTermStore = shortTerm,
            budgetStore = budget,
            watchdogStore = watchdog,
            expressStore = express,
            attachments = listOf(IndexedAttachment("资料.pdf")),
            adsBlockedToday = 4,
            nowMillis = now,
        )
        assertEquals("全部记忆 3", overview.headline.cardText)
        assertEquals(1, overview.byKey(OverviewMetricKey.AUTO_REMEMBERED)!!.value)
        assertEquals(2, overview.byKey(OverviewMetricKey.SAVED_CALLS)!!.value)
        assertEquals(2400, overview.byKey(OverviewMetricKey.SAVED_TOKENS)!!.value)
        assertEquals(1, overview.byKey(OverviewMetricKey.ACTIVE_WATCHDOGS)!!.value)
        assertEquals(4, overview.byKey(OverviewMetricKey.ADS_BLOCKED)!!.value)
        assertEquals(1, overview.byKey(OverviewMetricKey.PENDING_PICKUPS)!!.value)
    }

    @Test
    fun countAdsBlockedTodayUsesClassifierAndDayWindow() {
        val classifier = NotificationAdClassifier()
        val ctx = AdClassificationContext(nowMillis = now)
        val signals = listOf(
            adSignal("限时秒杀", "领红包秒杀，回T退订", now - 3_600_000L),
            adSignal("优惠券", "领优惠券满减，退订回T", now - 7_200_000L),
            adSignal("昨天的广告", "限时秒杀领红包", now - 25L * 3_600_000L),
            ProactiveSignal(
                source = SignalSource.NOTIFICATION,
                sourceApp = "短信",
                sourceLabel = "短信",
                title = "验证码",
                content = "你的验证码是 123456，限时秒杀活动不适用",
                dedupKey = "code",
                createdAt = now - 1_000L,
            ),
        )
        assertEquals(2, OwnerOverviewMetrics.countAdsBlockedToday(signals, classifier, ctx))
    }

    @Test
    fun overviewCopyHasNoOfficialeseEnumOrPackage() {
        val overview = OwnerOverviewMetrics.fromCounts(OwnerOverviewCounts(savedCallsToday = 9))
        val text = overview.metrics.joinToString(" ") { it.cardText }
        assertFalse(Regex("""(性质|起因|背景|结论|摘要|说明)：""").containsMatchIn(text))
        assertFalse(Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""").containsMatchIn(text))
        assertFalse(Regex("""com\.[A-Za-z0-9_.]+""").containsMatchIn(text))
        assertNotNull(overview.byKey(OverviewMetricKey.ALL_MEMORIES))
    }

    private fun adSignal(title: String, content: String, createdAt: Long) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = "推送",
        sourceLabel = "推送",
        title = title,
        content = content,
        dedupKey = title + createdAt,
        createdAt = createdAt,
    )
}
