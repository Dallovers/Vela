package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v7 P0: red-dot tiering, skip rules and 30-minute cooldown persistence. */
class ReconPolicyEngineTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val readyState = ReconState(secondaryReady = true, batteryPercent = 80, nowMillis = now)

    private fun signal(
        app: String = "学习通",
        title: String = "课程新通知",
        content: String = "你有一条新的课程通知，点击查看详情",
        dedupKey: String = "notification-$app",
    ) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = app,
        sourceLabel = app,
        title = title,
        content = content,
        dedupKey = dedupKey,
        createdAt = now,
    )

    @Test
    fun safeListTierProceedsWithinMaxSteps() {
        val decision = ReconPolicyEngine().decide(signal("学习通"), readyState)
        assertTrue(decision is ReconDecision.Proceed)
        decision as ReconDecision.Proceed
        assertEquals(8, decision.maxSteps)
        assertFalse(decision.mayClearOriginUnread)
        assertEquals("com.chaoxing.mobile", decision.allowedPackage)
    }

    @Test
    fun wechatAndOtherSensitiveAppsDefaultBlocked() {
        listOf("微信", "QQ", "TIM", "钉钉", "飞书", "QQ 邮箱").forEach { app ->
            val decision = ReconPolicyEngine().decide(signal(app), readyState)
            assertTrue("$app 默认必须拦截", decision is ReconDecision.Skip)
            decision as ReconDecision.Skip
            assertTrue(decision.reason.contains("红点"))
        }
    }

    @Test
    fun financeAndSettingsAreAlwaysBlocked() {
        listOf("支付宝", "工商银行", "云闪付", "系统设置").forEach { app ->
            val decision = ReconPolicyEngine().decide(
                signal(app),
                readyState.copy(allowedPackages = setOf(app, "com.eg.android.AlipayGphone", "com.android.settings")),
            )
            assertTrue("$app 永远禁止后台预查", decision is ReconDecision.Skip)
            decision as ReconDecision.Skip
            assertTrue(decision.reason.contains("不允许"))
        }
    }

    @Test
    fun completeNotificationSkipsWithoutOpeningApp() {
        val complete = signal(
            title = "高等数学测验安排",
            content = "明天下午3点高等数学测验，地点在理科楼301，请带好学生证和计算器，迟到不予补考",
        )
        val decision = ReconPolicyEngine().decide(complete, readyState)
        assertEquals(ReconDecision.Skip("通知里已经说清楚了，不用再打开应用看"), decision)
    }

    @Test
    fun truncatedNotificationDoesNotCountAsComplete() {
        val truncated = signal(
            title = "高数作业提醒",
            content = "明天下午3点之前要交高等数学作业，点击查看详情并完成提交确认",
        )
        val decision = ReconPolicyEngine().decide(truncated, readyState)
        assertTrue(decision is ReconDecision.Proceed)
    }

    @Test
    fun secondaryNotReadySkips() {
        val decision = ReconPolicyEngine().decide(signal(), readyState.copy(secondaryReady = false))
        assertTrue(decision is ReconDecision.Skip)
        assertTrue((decision as ReconDecision.Skip).reason.contains("副屏"))
    }

    @Test
    fun quietHoursAndDisabledSwitchSkip() {
        val quiet = ReconPolicyEngine().decide(signal(), readyState.copy(quietHours = true))
        assertTrue(quiet is ReconDecision.Skip)
        assertTrue((quiet as ReconDecision.Skip).reason.contains("免打扰"))
        val off = ReconPolicyEngine().decide(signal(), readyState.copy(reconEnabled = false))
        assertTrue(off is ReconDecision.Skip)
    }

    @Test
    fun lowBatterySkips() {
        val decision = ReconPolicyEngine().decide(signal(), readyState.copy(batteryPercent = 19))
        assertTrue(decision is ReconDecision.Skip)
        assertTrue((decision as ReconDecision.Skip).reason.contains("电量"))
        val ok = ReconPolicyEngine().decide(signal(), readyState.copy(batteryPercent = 20))
        assertTrue(ok is ReconDecision.Proceed)
    }

    @Test
    fun cooldownPersistsAndExpiresAfterThirtyMinutes() {
        val file: File = temp.newFile("recon-cooldown.json")
        val engine = ReconPolicyEngine(file)
        engine.recordCooldown("学习通", now)
        val blocked = engine.decide(signal("学习通"), readyState)
        assertTrue(blocked is ReconDecision.Skip)
        assertTrue((blocked as ReconDecision.Skip).reason.contains("半小时"))

        val reloaded = ReconPolicyEngine(file)
        assertTrue(reloaded.decide(signal("学习通"), readyState) is ReconDecision.Skip)
        val later = readyState.copy(nowMillis = now + 31L * 60L * 1000L)
        assertTrue(reloaded.decide(signal("学习通"), later) is ReconDecision.Proceed)
    }

    @Test
    fun explicitlyAllowedSensitiveAppProceedsWithRedDotWarning() {
        val decision = ReconPolicyEngine().decide(
            signal("微信"),
            readyState.copy(allowedPackages = setOf("com.tencent.mm")),
        )
        assertTrue(decision is ReconDecision.Proceed)
        decision as ReconDecision.Proceed
        assertTrue(decision.mayClearOriginUnread)
        assertEquals("com.tencent.mm", decision.allowedPackage)
    }

    @Test
    fun tierClassificationCoversAllGroups() {
        assertEquals(AppReadReceiptTier.SAFE_LIST, AppReadReceiptTier.of("学习通", "com.chaoxing.mobile"))
        assertEquals(AppReadReceiptTier.SAFE_LIST, AppReadReceiptTier.of("教务系统", "edu.cn"))
        assertEquals(AppReadReceiptTier.SAFE_LIST, AppReadReceiptTier.of("快递助手"))
        assertEquals(AppReadReceiptTier.READ_RECEIPT_SENSITIVE, AppReadReceiptTier.of("微信", "com.tencent.mm"))
        assertEquals(AppReadReceiptTier.READ_RECEIPT_SENSITIVE, AppReadReceiptTier.of("邮箱"))
        assertEquals(AppReadReceiptTier.BLOCKED, AppReadReceiptTier.of("支付宝", "com.eg.android.AlipayGphone"))
        assertEquals(AppReadReceiptTier.BLOCKED, AppReadReceiptTier.of("设置", "com.android.settings"))
        // Unknown apps are never assumed safe.
        assertEquals(AppReadReceiptTier.READ_RECEIPT_SENSITIVE, AppReadReceiptTier.of("未知应用"))
    }
}
