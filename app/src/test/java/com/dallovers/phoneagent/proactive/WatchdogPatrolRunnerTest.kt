package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogEngine
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.WatchdogTask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WatchdogPatrolRunnerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createStoreAndEngine(): Pair<WatchdogStore, WatchdogEngine> {
        val file = File(tempFolder.root, "watchdogs.json")
        val store = WatchdogStore(file)
        return store to WatchdogEngine(store)
    }

    @Test
    fun `web watchdog records baseline first then notifies only on meaningful change`() = runBlocking {
        val (store, engine) = createStoreAndEngine()
        val t0 = 1_700_000_000_000L
        val task = WatchdogTask(
            id = "w-web-1",
            title = "教务处考试通知",
            targetContent = "期末考试安排",
            channel = WatchdogChannel.WEB_URL,
            url = "https://example.edu.cn/notice",
            intervalMinutes = 30,
            createdAt = t0,
            expiresAt = t0 + WatchdogTask.DAY_MS,
        )
        store.save(task)

        var currentContent = "2026秋季期末考试安排暂未发布"
        val notified = mutableListOf<Pair<String, String>>()
        val runner = WatchdogPatrolRunner(
            store = store,
            engine = engine,
            fetchWebDigest = { currentContent },
            secondaryReady = { false },
            allowedSecondaryPackages = { emptySet() },
            fetchSecondaryDigest = { null },
            onTaskChanged = { t, digest, _ -> notified += t.id to digest },
        )

        // 1st run: baseline capture, no alert
        val r1 = runner.runDueTasks(t0 + 1_000L)
        assertEquals(1, r1.dueCount)
        assertEquals(1, r1.baselineRecordedCount)
        assertEquals(0, r1.changedCount)
        assertTrue(notified.isEmpty())

        // 2nd run before interval: not due, skipped
        val r2 = runner.runDueTasks(t0 + 10 * 60_000L)
        assertEquals(0, r2.dueCount)
        assertTrue(notified.isEmpty())

        // 3rd run after interval with identical content: no alert
        val r3 = runner.runDueTasks(t0 + 35 * 60_000L)
        assertEquals(1, r3.dueCount)
        assertEquals(0, r3.changedCount)
        assertTrue(notified.isEmpty())

        // 4th run after interval with meaningful change: alerts once
        currentContent = "2026秋季期末考试时间表已正式公布，请登录查看"
        val r4 = runner.runDueTasks(t0 + 70 * 60_000L)
        assertEquals(1, r4.dueCount)
        assertEquals(1, r4.changedCount)
        assertEquals(1, notified.size)
        assertEquals("w-web-1", notified.first().first)
    }

    @Test
    fun `shield strictly blocks WeChat and financial apps from active polling`() = runBlocking {
        val (store, engine) = createStoreAndEngine()
        val t0 = 1_700_000_000_000L
        store.save(
            WatchdogTask(
                id = "w-wx",
                title = "微信群消息",
                targetContent = "群公告",
                channel = WatchdogChannel.SECONDARY_SAFE_APP,
                targetPackage = SensitiveAppShield.WECHAT_PACKAGE,
                intervalMinutes = 15,
                createdAt = t0,
                expiresAt = t0 + WatchdogTask.DAY_MS,
            ),
        )
        store.save(
            WatchdogTask(
                id = "w-alipay",
                title = "账单变动",
                targetContent = "账单",
                channel = WatchdogChannel.SECONDARY_SAFE_APP,
                targetPackage = "com.eg.android.AlipayGphone",
                intervalMinutes = 15,
                createdAt = t0,
                expiresAt = t0 + WatchdogTask.DAY_MS,
            ),
        )

        var secondaryCalled = false
        val runner = WatchdogPatrolRunner(
            store = store,
            engine = engine,
            fetchWebDigest = { null },
            secondaryReady = { true },
            allowedSecondaryPackages = { setOf(SensitiveAppShield.WECHAT_PACKAGE, "com.eg.android.AlipayGphone") },
            fetchSecondaryDigest = {
                secondaryCalled = true
                "should never run"
            },
            onTaskChanged = { _, _, _ -> },
        )

        val report = runner.runDueTasks(t0 + 1_000L)
        assertEquals(2, report.blockedByShieldCount)
        assertEquals(0, report.checkedCount)
        assertFalse(secondaryCalled)
    }

    @Test
    fun `whitelisted secondary app runs read-only check when secondary display is ready`() = runBlocking {
        val (store, engine) = createStoreAndEngine()
        val t0 = 1_700_000_000_000L
        store.save(
            WatchdogTask(
                id = "w-chaoxing",
                title = "学习通作业",
                targetContent = "操作系统作业",
                channel = WatchdogChannel.SECONDARY_SAFE_APP,
                targetPackage = "com.chaoxing.mobile",
                intervalMinutes = 20,
                lastDigest = "当前无新作业",
                lastCheckedAt = t0,
                createdAt = t0,
                expiresAt = t0 + WatchdogTask.DAY_MS,
            ),
        )

        val notified = mutableListOf<String>()
        val runner = WatchdogPatrolRunner(
            store = store,
            engine = engine,
            fetchWebDigest = { null },
            secondaryReady = { true },
            allowedSecondaryPackages = { setOf("com.chaoxing.mobile") },
            fetchSecondaryDigest = { "新增作业：实验三进程调度，周五截止" },
            onTaskChanged = { task, _, _ -> notified += task.id },
        )

        val report = runner.runDueTasks(t0 + 25 * 60_000L)
        assertEquals(1, report.checkedCount)
        assertEquals(1, report.changedCount)
        assertEquals(listOf("w-chaoxing"), notified)
    }

    @Test
    fun `expired tasks are marked expired and never polled`() = runBlocking {
        val (store, engine) = createStoreAndEngine()
        val t0 = 1_700_000_000_000L
        store.save(
            WatchdogTask(
                id = "w-exp",
                title = "过期任务",
                targetContent = "测试",
                channel = WatchdogChannel.WEB_URL,
                url = "https://example.edu.cn/old",
                intervalMinutes = 10,
                createdAt = t0 - 2 * WatchdogTask.DAY_MS,
                expiresAt = t0 - 1_000L,
            ),
        )

        val runner = WatchdogPatrolRunner(
            store = store,
            engine = engine,
            fetchWebDigest = { "updated" },
            secondaryReady = { false },
            allowedSecondaryPackages = { emptySet() },
            fetchSecondaryDigest = { null },
            onTaskChanged = { _, _, _ -> },
        )

        val report = runner.runDueTasks(t0)
        assertEquals(0, report.dueCount)
        assertEquals(WatchdogStatus.EXPIRED, store.find("w-exp")?.status)
    }
}
