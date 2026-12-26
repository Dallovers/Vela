package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v8 P0: delegated watchdog + red-dot safe routing (100% tier coverage). */
class WatchdogEngineTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private fun engine(file: File = temp.newFile("watchdog.json")) =
        WatchdogEngine(WatchdogStore(file)) to file

    private fun assertNaturalChinese(text: String) {
        assertFalse("对外文案出现英文枚举/包名/技术词：$text", Regex("""[A-Za-z_]{3,}""").containsMatchIn(text))
    }

    @Test
    fun publicUrlAlwaysRoutesToWebUrlWithZeroRedDot() {
        val (e, _) = engine()
        val result = e.createFromScreen(
            "com.tencent.mm", "微信", "攀登杯公示页已更新",
            "https://contest.example.edu.cn/results", now,
        )
        assertTrue(result is WatchdogCreationResult.Created)
        result as WatchdogCreationResult.Created
        assertEquals(WatchdogChannel.WEB_URL, result.task.channel)
        assertEquals("https://contest.example.edu.cn/results", result.task.url)
        assertFalse(result.task.mayClearOriginUnread)
        assertTrue(result.confirmation.contains("默认盯 7 天"))
        assertNaturalChinese(result.confirmation)
    }

    @Test
    fun safeListAppRoutesToSecondarySafeApp() {
        val (e, _) = engine()
        val result = e.createFromScreen("com.chaoxing.mobile", "学习通", "线代作业已发布", "", now)
        assertTrue(result is WatchdogCreationResult.Created)
        result as WatchdogCreationResult.Created
        assertEquals(WatchdogChannel.SECONDARY_SAFE_APP, result.task.channel)
        assertEquals("com.chaoxing.mobile", result.task.targetPackage)
    }

    @Test
    fun wechatIsDowngradedToNotificationTopicNeverOpensChat() {
        val (e, _) = engine()
        val result = e.createFromScreen("com.tencent.mm", "微信", "班级群新消息", "", now)
        assertTrue(result is WatchdogCreationResult.Created)
        result as WatchdogCreationResult.Created
        assertEquals(WatchdogChannel.NOTIFICATION_TOPIC, result.task.channel)
        assertFalse(result.task.mayClearOriginUnread)
        assertTrue(result.confirmation.contains("不会打开应用消掉红点"))
        assertNaturalChinese(result.confirmation)
    }

    @Test
    fun allReadReceiptSensitiveAppsAreDowngraded() {
        val (e, _) = engine()
        listOf(
            "com.tencent.mm" to "微信",
            "com.tencent.mobileqq" to "QQ",
            "com.alibaba.android.rimet" to "钉钉",
            "com.ss.android.lark" to "飞书",
            "com.mail.client" to "邮箱",
        ).forEach { (pkg, label) ->
            val result = e.createFromScreen(pkg, label, "有新通知", "", now)
            assertTrue("$label 必须降级", result is WatchdogCreationResult.Created)
            result as WatchdogCreationResult.Created
            assertEquals(label, WatchdogChannel.NOTIFICATION_TOPIC, result.task.channel)
            assertEquals(label, false, result.task.mayClearOriginUnread)
        }
    }

    @Test
    fun financeAndSystemSettingsAreRejectedWithPlainReason() {
        val (e, _) = engine()
        listOf(
            "com.eg.android.AlipayGphone" to "支付宝",
            "com.icbc" to "工商银行",
            "com.android.settings" to "系统设置",
        ).forEach { (pkg, label) ->
            val result = e.createFromScreen(pkg, label, "账单更新", "", now)
            assertTrue("$label 必须拒绝", result is WatchdogCreationResult.Rejected)
            result as WatchdogCreationResult.Rejected
            assertTrue(result.reason.contains("钱") || result.reason.contains("系统设置"))
            assertNaturalChinese(result.reason)
        }
    }

    @Test
    fun createFromNaturalTextWithPublicUrlAndInterval() {
        val (e, _) = engine()
        val result = e.createFromNaturalText(
            "帮我盯着 https://example.edu.cn/notice 的更新，每 2 小时看一次", now,
        )
        assertTrue(result is WatchdogCreationResult.Created)
        result as WatchdogCreationResult.Created
        assertEquals(WatchdogChannel.WEB_URL, result.task.channel)
        assertEquals(120, result.task.intervalMinutes)
    }

    @Test
    fun createFromNaturalTextRecognizesSafeStudyApp() {
        val (e, _) = engine()
        val result = e.createFromNaturalText("帮我盯着学习通线代作业", now)
        assertTrue(result is WatchdogCreationResult.Created)
        result as WatchdogCreationResult.Created
        assertEquals(WatchdogChannel.SECONDARY_SAFE_APP, result.task.channel)
        assertEquals("线代", result.task.keyword)
        assertNaturalChinese(result.confirmation)
    }

    @Test
    fun createFromNaturalTextDowngradesSensitiveApp() {
        val (e, _) = engine()
        val result = e.createFromNaturalText("帮我盯着微信班级通知", now)
        assertTrue(result is WatchdogCreationResult.Created)
        result as WatchdogCreationResult.Created
        assertEquals(WatchdogChannel.NOTIFICATION_TOPIC, result.task.channel)
        assertTrue(result.confirmation.contains("不会打开应用消掉红点"))
    }

    @Test
    fun createFromNaturalTextRejectsFinance() {
        val (e, _) = engine()
        val result = e.createFromNaturalText("帮我盯着支付宝账单", now)
        assertTrue(result is WatchdogCreationResult.Rejected)
        assertNaturalChinese((result as WatchdogCreationResult.Rejected).reason)
    }

    @Test
    fun defaultTtlIsSevenDaysAndCustomTtlIsRespected() {
        val (e, _) = engine()
        val def = e.createFromNaturalText("帮我盯着教务通知", now) as WatchdogCreationResult.Created
        assertEquals(now + 7 * WatchdogTask.DAY_MS, def.task.expiresAt)
        val custom = e.createFromNaturalText("帮我盯着教务通知，盯 3 天", now) as WatchdogCreationResult.Created
        assertEquals(now + 3 * WatchdogTask.DAY_MS, custom.task.expiresAt)
        assertTrue(custom.confirmation.contains("盯 3 天"))
    }

    @Test
    fun hasMeaningfulChangeIgnoresTimestampsAndAdNoise() {
        val e = engine().first
        assertFalse(e.hasMeaningfulChange("作业已发布 12:30", "作业已发布 12:45"))
        assertFalse(e.hasMeaningfulChange("公示名单已更新", "公示名单已更新，点击查看详情 限时优惠"))
        assertFalse(e.hasMeaningfulChange("浏览量 1024 待取", "浏览量 2048 待取"))
        assertTrue(e.hasMeaningfulChange("作业尚未发布", "作业已发布"))
        assertTrue(e.hasMeaningfulChange("攀登杯初审名单", "攀登杯复审名单"))
    }

    @Test
    fun recordDigestUpdatesFingerprintAndDetectsOnlyRealChange() {
        val (e, file) = engine()
        val created = e.createFromNaturalText("帮我盯着攀登杯公示页", now) as WatchdogCreationResult.Created
        val id = created.task.id
        // First check establishes the baseline without disturbing the owner.
        assertFalse(e.recordDigest(id, "公示名单 09:00", now + 60_000L))
        assertFalse(e.recordDigest(id, "公示名单 10:30", now + 120_000L))
        assertTrue(e.recordDigest(id, "公示名单已更新为入围结果", now + 180_000L))
        assertEquals("公示名单已更新为入围结果", WatchdogStore(file).find(id)?.lastDigest)
    }

    @Test
    fun storePersistsPauseResumeCompleteAndExpiration() {
        val (e, file) = engine()
        val created = e.createFromScreen(
            "com.chaoxing.mobile", "学习通", "线代作业", "", now,
        ) as WatchdogCreationResult.Created
        val id = created.task.id
        assertTrue(e.pause(id))
        assertEquals(WatchdogStatus.PAUSED, WatchdogStore(file).find(id)?.status)
        assertTrue(e.resume(id, now + 1_000L))
        assertEquals(WatchdogStatus.RUNNING, WatchdogStore(file).find(id)?.status)
        assertTrue(e.complete(id))
        assertNull(WatchdogStore(file).active(now + 2_000L).firstOrNull { it.id == id })

        val fresh = WatchdogStore(temp.newFile("watchdog-expire.json"))
        fresh.save(created.task.copy(expiresAt = now + 1_000L))
        fresh.refreshExpirations(now + 5_000L)
        assertEquals(WatchdogStatus.EXPIRED, fresh.find(id)?.status)
    }

    @Test
    fun emptyNaturalTextIsRejectedGently() {
        val (e, _) = engine()
        val result = e.createFromNaturalText("   ", now)
        assertTrue(result is WatchdogCreationResult.Rejected)
        assertNaturalChinese((result as WatchdogCreationResult.Rejected).reason)
    }
}
