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
import java.time.ZoneId

class NotificationHistoryStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_800_000_000_000L

    private fun store(file: File? = null, maxEntries: Int = 500, retentionMs: Long = NotificationHistoryStore.DEFAULT_RETENTION_MS) =
        NotificationHistoryStore(file, maxEntries = maxEntries, retentionMs = retentionMs, zone = zone)

    @Test
    fun ingestsWhitelistedNotificationWithoutKeyword() {
        val history = store()
        val record = history.ingest("com.tencent.mm", "妈妈", "晚上回来吃饭吗", now)
        assertNotNull(record)
        assertEquals("微信", record!!.appLabel)
        assertEquals("妈妈", record.threadLabel)
        assertEquals(now, record.postedAt)
        assertTrue(record.text.contains("回来吃饭"))
        assertEquals(1, history.count())
    }

    @Test
    fun sensitiveNotificationsNeverEnterHistory() {
        assertNull(historyIngest("com.android.mms", "验证码", "您的验证码是 482913，5 分钟内有效"))
        assertNull(historyIngest("com.android.mms", "银行卡", "您尾号 1234 的储蓄卡支出 100.00 元"))
        assertNull(historyIngest("com.tencent.mm", "支付", "微信支付凭证：转账给张三 50 元"))
        assertNull(historyIngest("com.tencent.qq", "登录提醒", "你的账号在新的设备登录，请修改密码"))
        // A normal notification that happens to contain a 16-digit number is stored with the number masked.
        val masked = historyIngest("com.chaoxing.mobile", "课程通知", "订单号 6222021234567890123 已受理")
        assertNotNull(masked)
        assertFalse(masked!!.text.contains("6222021234567890123"))
        assertTrue(masked.text.contains("****"))
    }

    @Test
    fun allAppsAreRecordedUnlessMutedSelfSensitiveOrEmpty() {
        assertEquals(
            IngestDecision.SKIP_SELF,
            SensitiveNotificationFilter.decide(ProactiveSignalPolicy.SELF_PACKAGE, "作业", "12月25日截止"),
        )
        // v0.5: any app is recorded by default — no whitelist required.
        assertEquals(
            IngestDecision.RECORD,
            SensitiveNotificationFilter.decide("com.example.game", "作业", "12月25日截止"),
        )
        assertEquals(
            IngestDecision.SKIP_MUTED,
            SensitiveNotificationFilter.decide("com.example.game", "作业", "12月25日截止", setOf("com.example.game")),
        )
        assertEquals(
            IngestDecision.SKIP_EMPTY,
            SensitiveNotificationFilter.decide("com.chaoxing.mobile", "  ", ""),
        )
        assertEquals(
            IngestDecision.SKIP_SENSITIVE,
            SensitiveNotificationFilter.decide("com.android.mms", "学习通", "验证码 123456，请勿泄露"),
        )
        val history = store()
        val record = history.ingest("com.example.game", "活动提醒", "12月25日 开放领取", now)
        assertNotNull(record)
        // Unknown app without a resolved label never shows the raw package name.
        assertEquals("其他应用", record!!.appLabel)
        assertEquals(1, history.count())
        assertNull(history.ingest("com.example.game", "活动提醒", "12月26日 开放领取", now, mutedPackages = setOf("com.example.game")))
        assertNull(history.ingest(ProactiveSignalPolicy.SELF_PACKAGE, "主动中心", "通知历史", now))
        assertEquals(1, history.count())
    }

    @Test
    fun duplicateContentUpdatesExistingRecordInsteadOfStacking() {
        val history = store()
        val first = history.ingest("com.chaoxing.mobile", "作业提醒", "实验三 12月25日 截止", now - 60_000L)!!
        val second = history.ingest("com.chaoxing.mobile", "作业提醒", "实验三 12月25日 截止", now)!!
        assertEquals(first.id, second.id)
        assertEquals(1, history.count())
        assertEquals(now, history.records.value.first().postedAt)
    }

    @Test
    fun retentionAndMaxEntriesPruneOldRecords() {
        val capped = store(maxEntries = 3, retentionMs = 24L * 3_600_000L)
        capped.ingest("com.tencent.mm", "A", "第一条", now - 40_000L)
        capped.ingest("com.tencent.mm", "B", "第二条", now - 30_000L)
        capped.ingest("com.tencent.mm", "C", "第三条", now - 20_000L)
        capped.ingest("com.tencent.mm", "D", "第四条", now - 10_000L)
        assertEquals(listOf("D", "C", "B"), capped.records.value.map { it.threadLabel })

        val shortLived = store(maxEntries = 500, retentionMs = 60_000L)
        shortLived.ingest("com.tencent.mm", "A", "较早的一条", now - 40_000L)
        shortLived.ingest("com.tencent.mm", "B", "较新的一条", now - 10_000L)
        assertEquals(2, shortLived.count())
        // Advancing the clock past the 60s retention drops only the older record.
        shortLived.prune(now + 35_000L)
        assertEquals(listOf("较新的一条"), shortLived.records.value.map { it.text })
    }

    @Test
    fun threadsAggregateByAppAndConversationNewestFirst() {
        val history = store()
        history.ingest("com.tencent.mm", "班级群", "第一条", now - 300_000L)
        history.ingest("com.tencent.mm", "班级群", "第二条", now - 200_000L)
        history.ingest("com.tencent.mm", "妈妈", "晚上回来吃饭吗", now - 100_000L)
        history.ingest("com.chaoxing.mobile", "作业提醒", "实验三 12月25日 截止", now - 50_000L)

        val threads = history.threads(now - 3_600_000L)
        assertEquals(3, threads.size)
        val group = threads.first { it.threadLabel == "班级群" }
        assertEquals(2, group.count)
        assertEquals("班级群", group.latest?.title)
        assertEquals("第二条", group.latest?.text)
        assertTrue(group.combinedText().startsWith("第二条"))
        assertTrue(group.combinedText().contains("第一条"))
        assertEquals("妈妈", threads[1].threadLabel)
    }

    @Test
    fun signalsExposeOriginalBodyAndTimeNewestFirst() {
        val history = store()
        val longBody = "作业要求：" + "请完成实验报告并提交到学习通。".repeat(400)
        history.ingest("com.chaoxing.mobile", "作业提醒", "第一条 12月25日 截止", now - 10_000L)
        history.ingest("com.chaoxing.mobile", "作业提醒", longBody, now)
        val signals = history.signals(now - 3_600_000L)
        assertEquals(2, signals.size)
        assertEquals(now, signals.first().createdAt)
        assertEquals(SignalSource.NOTIFICATION, signals.first().source)
        assertEquals("com.chaoxing.mobile", signals.first().sourceApp)
        // Body stays intact (nothing is cut to 200 chars) — only the store's 4000-char guard applies.
        assertTrue(signals.first().content.length > 2000)
        assertTrue(signals.first().content.contains("请完成实验报告"))
        assertTrue(signals.first().content.contains("学习通"))
        assertTrue(signals.first().content.contains("作业提醒"))
        assertTrue(Regex("\\d+月\\d+日 \\d{2}:\\d{2}").containsMatchIn(signals.first().content))
        assertTrue(signals[1].createdAt < signals.first().createdAt)
    }

    @Test
    fun todayAndRecentFilterByWindow() {
        val history = store()
        val midnight = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), zone)
            .atStartOfDay(zone).toInstant().toEpochMilli()
        history.ingest("com.tencent.mm", "妈妈", "昨天", midnight - 3_600_000L)
        history.ingest("com.tencent.mm", "妈妈", "今天", midnight + 60_000L)
        val today = history.today(midnight + 120_000L)
        assertEquals(listOf("今天"), today.map { it.text })
        assertEquals(2, history.recent(48L * 3_600_000L, midnight + 120_000L).size)
    }

    @Test
    fun historySurvivesReloadFromDisk() {
        val file = File(temp.root, "history.json")
        val history = store(file)
        history.ingest("com.chaoxing.mobile", "作业提醒", "实验三 12月25日 截止", now)
        history.ingest("com.tencent.mm", "班级群", "明天上课带书", now - 1_000L)
        val reloaded = store(file)
        assertEquals(2, reloaded.count())
        assertEquals(listOf("作业提醒", "班级群"), reloaded.records.value.map { it.threadLabel })
        assertEquals(now, reloaded.records.value.first().postedAt)
        reloaded.clear()
        assertEquals(0, reloaded.count())
        assertEquals(0, store(file).count())
    }

    @Test
    fun resolvedLabelAndMutedListAreUsedForIngest() {
        val history = store()
        val record = history.ingest(
            "com.example.campus", "教务通知", "选课 12月25日 开始", now,
            appLabel = "校园助手", mutedPackages = setOf("com.example.locked"),
        )
        assertNotNull(record)
        assertEquals("校园助手", record!!.appLabel)
        assertEquals("教务通知", record.threadLabel)
        // Muting a different app does not affect this one.
        assertNotNull(history.ingest("com.example.locked", "快递", "取件码 1234", now + 1_000))
        assertNull(
            history.ingest(
                "com.example.locked", "快递", "取件码 1234", now + 2_000,
                mutedPackages = setOf("com.example.locked"),
            ),
        )
        // Explicit label wins over the built-in label.
        val named = history.ingest("com.chaoxing.mobile", "作业提醒", "实验三 12月25日 截止", now, appLabel = "学习通（教务）")
        assertEquals("学习通（教务）", named!!.appLabel)
        assertEquals("校园助手", history.threads(now - 60_000L).first { it.packageName == "com.example.campus" }.appLabel)
        // Without an explicit label a known app still uses its built-in Chinese name.
        val builtIn = history.ingest("com.tencent.mm", "妈妈", "到家了", now)
        assertEquals("微信", builtIn!!.appLabel)
    }

    @Test
    fun packageNameValidation() {
        listOf("com.chaoxing.mobile", "com.tencent.mm", "a.b", "com.example_1.app2").forEach {
            assertTrue(it, ProactiveSignalPolicy.isValidPackageName(it))
        }
        listOf("", "single", "com.", ".com", "com..x", "com.1x", "com.x-y", "com.x y", "  com.x.y", "com.x.y ").forEach {
            assertFalse(it, ProactiveSignalPolicy.isValidPackageName(it))
        }
        assertFalse(ProactiveSignalPolicy.isValidPackageName("com." + "a".repeat(130)))
    }

    private fun historyIngest(pkg: String, title: String, text: String): NotificationRecord? =
        store().ingest(pkg, title, text, now)
}
