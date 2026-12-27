package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

class AdBlockShieldStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    // Wednesday 2026-12-23 12:00 local; the week starts Monday 2026-12-21 00:00.
    private val now = LocalDateTime.of(2026, 12, 23, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private val hour = 3_600_000L

    private fun store(file: File? = null) = AdBlockShieldStore(file, zone = zone)

    @Test
    fun recordsBlockedAdsAndKeepsOnlyLast24Hours() {
        val shield = store()
        val first = shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now - 2 * hour)
        val second = shield.recordBlocked("com.example.shop", "某商城", "今日特惠", "优惠券已到账", now)
        val expired = shield.recordBlocked("com.example.news", "某新闻", "昨日推荐", "秒杀", now - 25 * hour)
        assertNotNull(first)
        assertNotNull(second)
        assertNotNull(expired)
        val recent = shield.recentBlocked(now)
        assertEquals(listOf("今日特惠", "限时秒杀"), recent.map { it.title })
        assertFalse(recent.any { it.packageName == "com.example.news" })
        // Same content again updates instead of duplicating.
        shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now)
        assertEquals(2, shield.recentBlocked(now).size)
    }

    @Test
    fun releaseRemovesRecordAndRemembersToAllowItAgain() {
        val shield = store()
        val blocked = shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now)!!
        assertTrue(shield.isReleased("com.example.shop", "限时秒杀", "满199减50").not())
        assertTrue(shield.release(blocked.id))
        assertTrue(shield.recentBlocked(now).isEmpty())
        assertTrue(shield.isReleased("com.example.shop", "限时秒杀", "满199减50"))
        // Re-posting the same content is never blocked again.
        assertNull(shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now + 1_000))
        // A different ad from the same app is still recorded.
        assertNotNull(shield.recordBlocked("com.example.shop", "某商城", "今日特惠", "满100减30", now + 2_000))
        assertFalse(shield.release("missing-id"))
    }

    @Test
    fun confirmingAsAdDismissesWithoutRememberingToAllow() {
        val shield = store()
        val blocked = shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now)!!
        assertTrue(shield.release(blocked.id, remember = false))
        assertTrue(shield.recentBlocked(now).isEmpty())
        assertFalse(shield.isReleased("com.example.shop", "限时秒杀", "满199减50"))
        // The same content is still treated as an ad next time it arrives.
        assertNotNull(shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now + 1_000))
    }

    @Test
    fun muteListAndSwitchPersistAcrossReload() {
        val file = File(temp.root, "shield.json")
        val shield = store(file)
        assertTrue(shield.state.value.autoCleanEnabled)
        shield.setAutoCleanEnabled(false)
        shield.muteApp("com.example.shop", " 某商城 ")
        shield.muteApp("com.example.shop", "重复")
        shield.muteApp(ProactiveSignalPolicy.SELF_PACKAGE, "Vela")
        shield.muteApp("not a package", "坏")
        shield.recordBlocked("com.other.app", "别的应用", "限时抢购", "立即抢购", now)
        val released = shield.recordBlocked("com.example.news", "新闻", "特惠", "限时折扣", now)!!
        shield.release(released.id)
        val reloaded = store(file)
        assertFalse(reloaded.state.value.autoCleanEnabled)
        assertEquals(listOf("com.example.shop" to "某商城"), reloaded.state.value.mutedApps.map { it.packageName to it.label })
        assertEquals(setOf("com.example.shop"), reloaded.mutedPackages())
        assertTrue(reloaded.isReleased("com.example.news", "特惠", "限时折扣"))
        assertEquals(1, reloaded.recentBlocked(now).size)
        reloaded.unmuteApp("com.example.shop")
        assertTrue(store(file).mutedPackages().isEmpty())
    }

    @Test
    fun weeklyStatsCountPerAppWithinCurrentWeekOnly() {
        val shield = store()
        // This week: shop x2, video x1.
        shield.recordBlocked("com.example.shop", "某商城", "限时秒杀", "满199减50", now - 3 * hour)
        shield.recordBlocked("com.example.shop", "某商城", "今日特惠", "优惠券已到账", now - 1 * hour)
        shield.recordBlocked("com.example.video", "某视频", "新品上市", "免费领会员", now)
        // Last week (Sunday 2026-12-20 23:00): excluded from this week's stats.
        shield.recordBlocked("com.example.video", "某视频", "上周活动", "限时折扣", now - 61 * hour)
        val stats = shield.weeklyStats(now)
        assertEquals(listOf("某商城" to 2, "某视频" to 1), stats.map { it.appLabel to it.count })
        // Next Monday everything from this week is out of range.
        val nextWeek = now + 6 * 24 * hour
        assertTrue(shield.weeklyStats(nextWeek).isEmpty())
    }

    @Test
    fun mutedAppsDisplayFriendlyLabelAndNeverRawPackage() {
        val muted = MutedApp("com.example.unknown")
        assertEquals("其他应用", muted.displayName)
        assertEquals("学习通", MutedApp("com.chaoxing.mobile").displayName)
        assertEquals("某商城", MutedApp("com.example.shop", "某商城").displayName)
        assertEquals("学习通", ProactiveSignalPolicy.appLabel("com.chaoxing.mobile"))
        assertEquals("其他应用", ProactiveSignalPolicy.appLabel("com.unknown.pkg"))
        assertEquals("系统", ProactiveSignalPolicy.appLabel("system:schedule"))
        assertEquals("Vela", ProactiveSignalPolicy.appLabel(ProactiveSignalPolicy.SELF_PACKAGE))
    }
}
