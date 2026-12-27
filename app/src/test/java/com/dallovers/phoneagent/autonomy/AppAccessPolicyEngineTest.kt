package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10: 4-level app access × 3-level global autonomy, hard-bottomed by SensitiveAppShield. */
class AppAccessPolicyEngineTest {
    private fun assertNaturalChinese(text: String) {
        assertFalse("人话理由出现英文/包名/工程术语：$text", Regex("""[A-Za-z0-9_]{3,}""").containsMatchIn(text))
        assertFalse("人话理由出现公文前缀：$text", Regex("""(性质|起因|背景|结论)：""").containsMatchIn(text))
    }

    private fun assertDecision(
        pkg: String,
        action: AppAccessAction,
        mode: GlobalAutonomyMode,
        level: AppAccessLevel?,
        expected: AppAccessVerdict,
    ) {
        val decision = AppAccessPolicyEngine.evaluate(pkg, action, mode, level)
        assertEquals("$pkg / $action / $mode / $level", expected, decision.verdict)
        assertNaturalChinese(decision.reason)
    }

    @Test
    fun defaultLevelsMatchWeChatFinanceAndNormalApps() {
        assertEquals(AppAccessLevel.NOTIFY_ONLY, AppAccessPolicyEngine.defaultLevelFor("com.tencent.mm"))
        assertEquals(AppAccessLevel.NOTIFY_ONLY, AppAccessPolicyEngine.defaultLevelFor("微信"))
        val finance = listOf(
            "com.eg.android.AlipayGphone", "com.unionpay", "com.icbc",
            "com.chinamworld.main", "cmb.pb", "com.abchina.ebank", "payment", "支付宝",
        )
        finance.forEach {
            assertEquals("$it should be forbidden", AppAccessLevel.FORBIDDEN, AppAccessPolicyEngine.defaultLevelFor(it))
        }
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, AppAccessPolicyEngine.defaultLevelFor("com.chaoxing.mobile"))
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, AppAccessPolicyEngine.defaultLevelFor(""))
    }

    @Test
    fun weChatCannotBeEscalatedToUnlimitedOrAskBeforeAction() {
        listOf(AppAccessLevel.UNLIMITED, AppAccessLevel.ASK_BEFORE_ACTION).forEach { requested ->
            val (level, locked) = AppAccessPolicyEngine.clampLevelFor("com.tencent.mm", requested)
            assertEquals(AppAccessLevel.NOTIFY_ONLY, level)
            assertTrue(locked)
            for (action in listOf(
                AppAccessAction.READ_SCREEN,
                AppAccessAction.OPEN_AND_ACT,
                AppAccessAction.SENSITIVE_WRITE_OR_SEND,
            )) {
                assertDecision("com.tencent.mm", action, GlobalAutonomyMode.FULL_AUTO, requested, AppAccessVerdict.DENY)
                val decision = AppAccessPolicyEngine.evaluate("com.tencent.mm", action, GlobalAutonomyMode.FULL_AUTO, requested)
                assertTrue(decision.shieldLocked)
            }
        }
    }

    @Test
    fun weChatAllowsOnlyPassiveNotificationListening() {
        assertDecision("com.tencent.mm", AppAccessAction.LISTEN_NOTIFICATION, GlobalAutonomyMode.FULL_AUTO, null, AppAccessVerdict.ALLOW)
        assertDecision("com.tencent.mm", AppAccessAction.LISTEN_NOTIFICATION, GlobalAutonomyMode.STRICT, null, AppAccessVerdict.ALLOW)
        for (action in listOf(
            AppAccessAction.READ_SCREEN,
            AppAccessAction.OPEN_AND_ACT,
            AppAccessAction.SENSITIVE_WRITE_OR_SEND,
        )) {
            assertDecision("com.tencent.mm", action, GlobalAutonomyMode.DEFAULT, null, AppAccessVerdict.DENY)
            assertDecision("微信", action, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED, AppAccessVerdict.DENY)
        }
    }

    @Test
    fun ownerCanMakeWeChatEvenStricterButNotLooser() {
        val decision = AppAccessPolicyEngine.evaluate(
            "com.tencent.mm", AppAccessAction.LISTEN_NOTIFICATION, GlobalAutonomyMode.DEFAULT, AppAccessLevel.FORBIDDEN,
        )
        assertEquals(AppAccessVerdict.DENY, decision.verdict)
        assertEquals(AppAccessLevel.FORBIDDEN, decision.effectiveLevel)
        assertNaturalChinese(decision.reason)
    }

    @Test
    fun financeAppsAreAlwaysForbiddenEvenUnderUnlimited() {
        for (pkg in listOf("com.eg.android.AlipayGphone", "com.unionpay", "com.icbc", "payment")) {
            for (action in AppAccessAction.entries) {
                assertDecision(pkg, action, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED, AppAccessVerdict.DENY)
                val decision = AppAccessPolicyEngine.evaluate(pkg, action, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED)
                assertTrue(decision.shieldLocked)
            }
        }
    }

    @Test
    fun defaultModeMatrixAcrossAllFourLevelsAndActions() {
        val pkg = "com.chaoxing.mobile"
        val mode = GlobalAutonomyMode.DEFAULT
        assertDecision(pkg, AppAccessAction.LISTEN_NOTIFICATION, mode, AppAccessLevel.UNLIMITED, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.READ_SCREEN, mode, AppAccessLevel.UNLIMITED, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, mode, AppAccessLevel.UNLIMITED, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.SENSITIVE_WRITE_OR_SEND, mode, AppAccessLevel.UNLIMITED, AppAccessVerdict.ALLOW)

        assertDecision(pkg, AppAccessAction.LISTEN_NOTIFICATION, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.READ_SCREEN, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ASK_USER)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ASK_USER)
        assertDecision(pkg, AppAccessAction.SENSITIVE_WRITE_OR_SEND, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ASK_USER)

        assertDecision(pkg, AppAccessAction.LISTEN_NOTIFICATION, mode, AppAccessLevel.NOTIFY_ONLY, AppAccessVerdict.ALLOW)
        for (action in listOf(
            AppAccessAction.READ_SCREEN, AppAccessAction.OPEN_AND_ACT, AppAccessAction.SENSITIVE_WRITE_OR_SEND,
        )) {
            assertDecision(pkg, action, mode, AppAccessLevel.NOTIFY_ONLY, AppAccessVerdict.DENY)
        }
        for (action in AppAccessAction.entries) {
            assertDecision(pkg, action, mode, AppAccessLevel.FORBIDDEN, AppAccessVerdict.DENY)
        }
    }

    @Test
    fun strictModeCapsScreenReadingAndAlwaysAsksBeforeActions() {
        val pkg = "com.chaoxing.mobile"
        assertDecision(pkg, AppAccessAction.LISTEN_NOTIFICATION, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.READ_SCREEN, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED, AppAccessVerdict.DENY)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED, AppAccessVerdict.ASK_USER)
        assertDecision(pkg, AppAccessAction.SENSITIVE_WRITE_OR_SEND, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED, AppAccessVerdict.ASK_USER)
        assertDecision(pkg, AppAccessAction.READ_SCREEN, GlobalAutonomyMode.STRICT, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.DENY)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.STRICT, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ASK_USER)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.STRICT, AppAccessLevel.NOTIFY_ONLY, AppAccessVerdict.DENY)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.STRICT, AppAccessLevel.FORBIDDEN, AppAccessVerdict.DENY)
    }

    @Test
    fun fullAutoModeStillAsksBeforeSensitiveWriteForAskLevel() {
        val pkg = "com.chaoxing.mobile"
        val mode = GlobalAutonomyMode.FULL_AUTO
        assertDecision(pkg, AppAccessAction.LISTEN_NOTIFICATION, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.READ_SCREEN, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.SENSITIVE_WRITE_OR_SEND, mode, AppAccessLevel.ASK_BEFORE_ACTION, AppAccessVerdict.ASK_USER)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, mode, AppAccessLevel.UNLIMITED, AppAccessVerdict.ALLOW)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, mode, AppAccessLevel.NOTIFY_ONLY, AppAccessVerdict.DENY)
        assertDecision(pkg, AppAccessAction.OPEN_AND_ACT, mode, AppAccessLevel.FORBIDDEN, AppAccessVerdict.DENY)
    }

    @Test
    fun enumWireNamesAndFriendlyLabelsAreStable() {
        assertEquals("unlimited", AppAccessLevel.UNLIMITED.wireName)
        assertEquals("ask_before_action", AppAccessLevel.ASK_BEFORE_ACTION.wireName)
        assertEquals("notify_only", AppAccessLevel.NOTIFY_ONLY.wireName)
        assertEquals("forbidden", AppAccessLevel.FORBIDDEN.wireName)
        assertEquals("strict", GlobalAutonomyMode.STRICT.wireName)
        assertEquals("default", GlobalAutonomyMode.DEFAULT.wireName)
        assertEquals("full_auto", GlobalAutonomyMode.FULL_AUTO.wireName)
        assertEquals(AppAccessLevel.NOTIFY_ONLY, AppAccessLevel.fromWire("notify_only"))
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, AppAccessLevel.fromWire("garbage"))
        assertEquals(GlobalAutonomyMode.FULL_AUTO, GlobalAutonomyMode.fromWire("full_auto"))
        assertEquals(GlobalAutonomyMode.DEFAULT, GlobalAutonomyMode.fromWire(null))
        assertEquals("严格", GlobalAutonomyMode.STRICT.label)
        assertEquals("只监听消息", AppAccessLevel.NOTIFY_ONLY.label)
    }
}
