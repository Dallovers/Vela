package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.ActionKind
import com.dallovers.phoneagent.autonomy.ActionRequest
import com.dallovers.phoneagent.autonomy.AppAccessAction
import com.dallovers.phoneagent.autonomy.AppAccessLevel
import com.dallovers.phoneagent.autonomy.AppAccessPolicyEngine
import com.dallovers.phoneagent.autonomy.GlobalAutonomyMode
import com.dallovers.phoneagent.autonomy.SafetyVerdict
import com.dallovers.phoneagent.autonomy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runtime adapter tests for v0.6 → Member C v10 wiring: every rule comes from the real
 * [AppAccessPolicyEngine]; these tests pin the composition with the existing safety gate.
 */
class AppRuntimePolicyTest {
    private val wechat = "com.tencent.mm"
    private val study = "com.chaoxing.mobile"
    private val alipay = "com.eg.android.AlipayGphone"
    private val baseAllow = SafetyVerdict(Verdict.ALLOW, "可以执行", "base")
    private val baseConfirm = SafetyVerdict(Verdict.REQUIRE_CONFIRM, "发送前先问你", "base")
    private val baseBlock = SafetyVerdict(Verdict.BLOCK, "红线", "base")

    private fun decide(pkg: String, action: AppAccessAction, mode: GlobalAutonomyMode, level: AppAccessLevel?) =
        AppAccessPolicyEngine.evaluate(pkg, action, mode, level)

    @Test fun defaultModeAllowsScreenCaptureForNormalAppsWhileBlockingProtectedApps() {
        assertTrue(GlobalAutonomyRuntime.allowsScreenRead(study))
        assertTrue(GlobalAutonomyRuntime.allowsScreenRead("com.dallovers.phoneagent"))
        assertFalse(GlobalAutonomyRuntime.allowsScreenRead(wechat))
        assertFalse(GlobalAutonomyRuntime.allowsScreenRead(alipay))
    }

    @Test fun wechatDefaultsToListenOnlyAndStaysShielded() {
        assertTrue(GlobalAutonomyRuntime.allowsNotificationRead(wechat))
        assertFalse(GlobalAutonomyRuntime.allowsScreenRead(wechat))
        assertFalse(GlobalAutonomyRuntime.allowsAutomation(wechat))
        // Even a hostile override request is clamped by C's engine.
        assertEquals(AppAccessLevel.NOTIFY_ONLY, decide(wechat, AppAccessAction.READ_SCREEN, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED).effectiveLevel)
        assertEquals(Verdict.BLOCK, RuntimeAccessPolicy.applyDecision(
            baseAllow,
            decide(wechat, AppAccessAction.READ_SCREEN, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED),
        ).verdict)
    }

    @Test fun protectedPaymentAppsStayDeniedUnderFullAuto() {
        val verdict = RuntimeAccessPolicy.applyDecision(
            baseAllow,
            decide(alipay, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED),
        )
        assertEquals(Verdict.BLOCK, verdict.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_BLOCKED, verdict.ruleId)
        assertFalse(GlobalAutonomyRuntime.allowsNotificationRead(alipay))
    }

    @Test fun defaultAskLevelAsksBeforeOpeningAnApp() {
        val decision = decide(study, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.DEFAULT, AppAccessLevel.ASK_BEFORE_ACTION)
        val verdict = RuntimeAccessPolicy.applyDecision(baseAllow, decision)
        assertEquals(Verdict.REQUIRE_CONFIRM, verdict.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_ASK, verdict.ruleId)
        assertEquals(decision.reason, verdict.reason)
        assertTrue(verdict.reason.isNotBlank())
    }

    @Test fun fullAutoAllowsRoutineOpenButSensitiveStillAsks() {
        val openDecision = decide(study, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.ASK_BEFORE_ACTION)
        assertSame(baseAllow, RuntimeAccessPolicy.applyDecision(baseAllow, openDecision))
        val sendDecision = decide(study, AppAccessAction.SENSITIVE_WRITE_OR_SEND, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.ASK_BEFORE_ACTION)
        assertEquals(Verdict.REQUIRE_CONFIRM, RuntimeAccessPolicy.applyDecision(baseAllow, sendDecision).verdict)
    }

    @Test fun unlimitedLevelAllowsRoutineOpen() {
        val decision = decide(study, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.DEFAULT, AppAccessLevel.UNLIMITED)
        assertSame(baseAllow, RuntimeAccessPolicy.applyDecision(baseAllow, decision))
    }

    @Test fun strictModeAsksBeforeOpenAndDeniesScreenRead() {
        val openDecision = decide(study, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED)
        val openVerdict = RuntimeAccessPolicy.applyDecision(baseAllow, openDecision)
        assertEquals(Verdict.REQUIRE_CONFIRM, openVerdict.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_GLOBAL_STRICT, openVerdict.ruleId)
        val readDecision = decide(study, AppAccessAction.READ_SCREEN, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED)
        assertEquals(Verdict.BLOCK, RuntimeAccessPolicy.applyDecision(baseAllow, readDecision).verdict)
    }

    @Test fun notifyOnlyBlocksActionsButKeepsListening() {
        val listening = decide(study, AppAccessAction.LISTEN_NOTIFICATION, GlobalAutonomyMode.DEFAULT, AppAccessLevel.NOTIFY_ONLY)
        assertTrue(listening.allowed)
        val blocking = RuntimeAccessPolicy.applyDecision(
            baseAllow,
            decide(study, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.DEFAULT, AppAccessLevel.NOTIFY_ONLY),
        )
        assertEquals(Verdict.BLOCK, blocking.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_NOTIFY_ONLY, blocking.ruleId)
    }

    @Test fun adapterNeverLoosensABaseRedLineOrRiskConfirmation() {
        val fullUnlimited = decide(study, AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.UNLIMITED)
        assertSame(baseBlock, RuntimeAccessPolicy.applyDecision(baseBlock, fullUnlimited))
        assertSame(baseConfirm, RuntimeAccessPolicy.applyDecision(baseConfirm, fullUnlimited))
        assertSame(baseConfirm, RuntimeAccessPolicy.applyDecision(baseConfirm, fullUnlimited.copy(verdict = com.dallovers.phoneagent.autonomy.AppAccessVerdict.ALLOW)))
    }

    @Test fun actionKindsMapToCEnumAndPassiveOnesSkipEngine() {
        listOf("home", "back", "wait", "finish").forEach { assertTrue(RuntimeAccessPolicy.accessActionFor(it) == null) }
        assertEquals(AppAccessAction.OPEN_AND_ACT, RuntimeAccessPolicy.accessActionFor("tap"))
        assertEquals(AppAccessAction.OPEN_AND_ACT, RuntimeAccessPolicy.accessActionFor("open_app"))
        assertEquals(AppAccessAction.OPEN_AND_ACT, RuntimeAccessPolicy.accessActionFor("tap_element"))
        listOf("type_text", "send_message", "submit_form", "payment", "delete").forEach {
            assertEquals(AppAccessAction.SENSITIVE_WRITE_OR_SEND, RuntimeAccessPolicy.accessActionFor(it))
        }
        assertEquals(AppAccessAction.READ_SCREEN, RuntimeAccessPolicy.accessActionFor("read_text"))
        val request = ActionRequest(kind = ActionKind.OTHER, targetPackage = wechat)
        assertSame(baseAllow, RuntimeAccessPolicy.adjustVerdict(baseAllow, request, "home"))
    }

    @Test fun adjustVerdictUsesLiveRuntimeAndNaturalReason() {
        val verdict = RuntimeAccessPolicy.adjustVerdict(
            baseAllow,
            ActionRequest(kind = ActionKind.OTHER, targetPackage = wechat),
            "tap",
        )
        assertEquals(Verdict.BLOCK, verdict.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_NOTIFY_ONLY, verdict.ruleId)
        assertFalse(verdict.reason.contains("com.tencent.mm"))
        assertFalse(verdict.reason.contains("NOTIFY_ONLY"))
    }

    @Test fun modePillLabelUsesOwnerFacingChinese() {
        assertEquals("全局权限 · 严格", RuntimeAccessPolicy.modePillLabel(GlobalAutonomyMode.STRICT))
        assertEquals("全局权限 · 默认", RuntimeAccessPolicy.modePillLabel(GlobalAutonomyMode.DEFAULT))
        assertEquals("全局权限 · 完全", RuntimeAccessPolicy.modePillLabel(GlobalAutonomyMode.FULL_AUTO))
        GlobalAutonomyMode.entries.forEach { mode ->
            val label = RuntimeAccessPolicy.modePillLabel(mode)
            assertTrue(label.startsWith("全局权限 · "))
            assertTrue(label.none { it in 'A'..'Z' || it in 'a'..'z' })
        }
        assertFalse(RuntimeAccessPolicy.modePillLabel(GlobalAutonomyMode.DEFAULT).contains("DEFAULT"))
    }
}
