package com.dallovers.phoneagent.v05

import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogCreationResult
import com.dallovers.phoneagent.autonomy.WatchdogEngine
import com.dallovers.phoneagent.autonomy.WatchdogStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class V05UiLogicTest {
    @Test
    fun channelLabelsMatchProductCopy() {
        assertEquals("网页直连", V05UiLogic.channelLabel(WatchdogChannel.WEB_URL))
        assertEquals("后台副屏看", V05UiLogic.channelLabel(WatchdogChannel.SECONDARY_SAFE_APP))
        assertEquals("仅盯通知·不消红点", V05UiLogic.channelLabel(WatchdogChannel.NOTIFICATION_TOPIC))
    }

    @Test
    fun bannerCopySwitchesOnActiveCount() {
        assertEquals("有等结果的事？让 Vela 帮我盯着更新 →", V05UiLogic.watchdogBannerText(0))
        assertEquals("正在帮你盯着 · 3 件事", V05UiLogic.watchdogBannerText(3))
    }

    @Test
    fun remainingDaysIsFriendlyAtBoundaries() {
        val now = 1_700_000_000_000L
        val day = V05UiLogic.DAY_MS
        assertEquals("已到期", V05UiLogic.remainingDaysLabel(now, now))
        assertEquals("已到期", V05UiLogic.remainingDaysLabel(now - 1, now))
        assertEquals("不到 1 天", V05UiLogic.remainingDaysLabel(now + 1, now))
        assertEquals("还剩 1 天", V05UiLogic.remainingDaysLabel(now + V05UiLogic.HOUR_MS * 12, now))
        assertEquals("还剩 7 天", V05UiLogic.remainingDaysLabel(now + 7 * day, now))
        assertEquals("还剩 7 天", V05UiLogic.remainingDaysLabel(now + 7 * day + 1, now))
        assertEquals("还剩 7 天", V05UiLogic.remainingDaysLabel(now + 7 * day - 31_000, now))
        assertEquals("还剩 8 天", V05UiLogic.remainingDaysLabel(now + 8 * day, now))
    }

    @Test
    fun followUpPromptIsNaturalAndCarriesUrl() {
        val prompt = V05UiLogic.buildFollowUpPrompt(
            title = "线代作业更新",
            sourceLabel = "学习通",
            messageText = "线代作业更新了，详情见 https://jwc.example.edu.cn/notice?id=2",
        )
        assertTrue(prompt.startsWith("帮我盯着学习通"))
        assertFalse(prompt.contains("更新更新"))
        assertTrue(prompt.contains("https://jwc.example.edu.cn/notice?id=2"))
    }

    @Test
    fun followUpPromptDoesNotRepeatSourceInTitle() {
        val prompt = V05UiLogic.buildFollowUpPrompt(
            title = "学习通线代作业",
            sourceLabel = "学习通",
            messageText = "学习通线代作业有新要求",
        )
        assertEquals("帮我盯着学习通线代作业的更新", prompt)
    }

    @Test
    fun followUpPromptSanitizesDrillSourcePrefix() {
        val prompt = V05UiLogic.buildFollowUpPrompt(
            title = "《数据结构》实验三明晚截止",
            sourceLabel = "演练信号 · 学习通",
            messageText = "本地演练通知",
        )
        assertEquals("帮我盯着学习通的《数据结构》实验三明晚截止的更新", prompt)
    }

    @Test
    fun normalizeWatchRequestAddsDefaultDaysOnlyWhenMissing() {
        assertEquals("帮我盯着教务公告，盯 3 天", V05UiLogic.normalizeWatchRequest("帮我盯着教务公告", 3))
        assertEquals("帮我盯着教务公告，每 2 小时，盯 5 天", V05UiLogic.normalizeWatchRequest("帮我盯着教务公告，每 2 小时，盯 5 天", 14))
        assertEquals("帮我盯着教务公告，盯 30 天", V05UiLogic.normalizeWatchRequest("帮我盯着教务公告", 99))
    }

    @Test
    fun followUpTextCreatesWatchdogThroughEngine() {
        val dir = File(System.getProperty("java.io.tmpdir"), "vela-v05-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val engine = WatchdogEngine(WatchdogStore(File(dir, "watchdogs.json")))
            val now = 1_700_000_000_000L
            val webPrompt = V05UiLogic.buildFollowUpPrompt(
                title = "教务处公告",
                sourceLabel = "教务",
                messageText = "教务处刚发了新通知 https://jwc.example.edu.cn/notice",
            )
            val web = engine.createFromNaturalText(webPrompt, now)
            assertTrue(web is WatchdogCreationResult.Created)
            web as WatchdogCreationResult.Created
            assertEquals(WatchdogChannel.WEB_URL, web.task.channel)
            assertEquals("https://jwc.example.edu.cn/notice", web.task.url)
            assertTrue(web.confirmation.contains("不会打开应用消掉红点") || web.confirmation.contains("盯着"))

            val chatPrompt = V05UiLogic.buildFollowUpPrompt(
                title = "小组作业",
                sourceLabel = "微信",
                messageText = "群里发了新的分工",
            )
            val chat = engine.createFromNaturalText(chatPrompt, now)
            assertTrue(chat is WatchdogCreationResult.Created)
            chat as WatchdogCreationResult.Created
            assertEquals(WatchdogChannel.NOTIFICATION_TOPIC, chat.task.channel)
            assertFalse(chat.task.mayClearOriginUnread)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun recentBlockedKeepsOnlyLast24HoursNewestFirst() {
        val now = 1_700_100_000_000L
        val records = listOf(
            AdShieldRecord("old", "pkg.old", "旧应用", "旧广告", "", now - 25 * V05UiLogic.HOUR_MS),
            AdShieldRecord("new", "pkg.new", "新应用", "新广告", "详情", now - 2 * V05UiLogic.HOUR_MS),
            AdShieldRecord("mid", "pkg.mid", "中间应用", "中间广告", "", now - 10 * V05UiLogic.HOUR_MS),
            AdShieldRecord("future", "pkg.f", "未来应用", "时间异常", "", now + 2 * V05UiLogic.HOUR_MS),
        )
        val recent = V05UiLogic.recentBlocked(records, now)
        assertEquals(listOf("new", "mid"), recent.map { it.id })
    }

    @Test
    fun weeklyRankingGroupsByAppAndUsesMondayStart() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 12, 23, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val previousSunday = ZonedDateTime.of(2026, 12, 20, 23, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val monday = ZonedDateTime.of(2026, 12, 21, 0, 1, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val events = listOf(
            AdShieldEvent("pkg.shop", "某购物", previousSunday),
            AdShieldEvent("pkg.shop", "某购物", monday),
            AdShieldEvent("pkg.shop", "某购物", now - 1000),
            AdShieldEvent("pkg.video", "某视频", now - 2000),
            AdShieldEvent("pkg.video", "某视频", now - 3000),
            AdShieldEvent("pkg.news", "某资讯", now - 4000),
        )
        val ranking = V05UiLogic.weeklyAdRanking(events, now, zone)
        assertEquals(
            mapOf("pkg.shop" to 2, "pkg.video" to 2, "pkg.news" to 1),
            ranking.associate { it.packageName to it.count },
        )
        assertEquals(2, ranking.first().count)
        assertEquals(5, V05UiLogic.weeklyAdCount(events, now, zone))
    }

    @Test
    fun installedAppFilterSearchesChineseNameAndSplitsAllowedBlocked() {
        val apps = listOf(
            InstalledApp("com.chaoxing.mobile", "学习通"),
            InstalledApp("com.tencent.mm", "微信"),
            InstalledApp("com.example.shop", "某某购物"),
            InstalledApp("com.example.video", "哔哩视频"),
        )
        val allowed = setOf("com.chaoxing.mobile", "com.tencent.mm")
        assertEquals(
            listOf("com.chaoxing.mobile"),
            V05UiLogic.filterInstalledApps(apps, "学习", AppFilter.ALL, allowed).map { it.packageName },
        )
        assertEquals(
            setOf("com.chaoxing.mobile", "com.tencent.mm"),
            V05UiLogic.filterInstalledApps(apps, "", AppFilter.ALLOWED, allowed).map { it.packageName }.toSet(),
        )
        assertEquals(
            setOf("com.example.video", "com.example.shop"),
            V05UiLogic.filterInstalledApps(apps, "", AppFilter.BLOCKED, allowed).map { it.packageName }.toSet(),
        )
        assertEquals(
            listOf("com.tencent.mm"),
            V05UiLogic.filterInstalledApps(apps, "tencent", AppFilter.ALL, allowed).map { it.packageName },
        )
    }

    @Test
    fun adTimeIsFriendlyTodayYesterdayAndDate() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 27, 9, 30, 0, 0, zone).toInstant().toEpochMilli()
        val today = ZonedDateTime.of(2026, 12, 27, 8, 5, 0, 0, zone).toInstant().toEpochMilli()
        val yesterday = ZonedDateTime.of(2026, 12, 26, 22, 15, 0, 0, zone).toInstant().toEpochMilli()
        val earlier = ZonedDateTime.of(2026, 12, 24, 7, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("今天 08:05", V05UiLogic.formatAdTime(today, now, zone))
        assertEquals("昨天 22:15", V05UiLogic.formatAdTime(yesterday, now, zone))
        assertEquals("12月24日 07:00", V05UiLogic.formatAdTime(earlier, now, zone))
    }
}
