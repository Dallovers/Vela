package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.ActionKind
import com.dallovers.phoneagent.autonomy.ActionRequest
import com.dallovers.phoneagent.autonomy.SafetyVerdict
import com.dallovers.phoneagent.autonomy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRuntimePolicyTest {
    private val wechat = "com.tencent.mm"
    private val alipay = "com.eg.android.AlipayGphone"
    private val study = "com.chaoxing.mobile"

    @Test fun defaultLevelsLockWeChatToNotifyOnlyAndPaymentsToBlocked() {
        val config = RuntimeAccessConfig()
        assertEquals(AppAccessLevel.NOTIFY_ONLY, config.levelFor(wechat))
        assertEquals(AppAccessLevel.BLOCKED, config.levelFor(alipay))
        assertEquals(AppAccessLevel.UNRESTRICTED, config.levelFor(study))
        assertEquals(AppAccessLevel.UNRESTRICTED, config.levelFor(""))
    }

    @Test fun weChatCannotBeWidenedByAnOverride() {
        val widened = RuntimeAccessConfig(appOverrides = mapOf(wechat to AppAccessLevel.UNRESTRICTED))
        assertEquals(AppAccessLevel.NOTIFY_ONLY, widened.levelFor(wechat))
        assertFalse(widened.allowsScreenRead(wechat))
        assertFalse(widened.allowsAutomation(wechat))
        assertTrue(widened.allowsNotificationRead(wechat))

        val blocked = RuntimeAccessConfig(appOverrides = mapOf(wechat to AppAccessLevel.BLOCKED))
        assertEquals(AppAccessLevel.BLOCKED, blocked.levelFor(wechat))
        assertFalse(blocked.allowsNotificationRead(wechat))
    }

    @Test fun perAppOverridesToggleScreenReadAndAutomation() {
        val strictApp = RuntimeAccessConfig(appOverrides = mapOf(study to AppAccessLevel.ASK))
        assertTrue(strictApp.allowsScreenRead(study))
        assertTrue(strictApp.allowsAutomation(study))

        val listenOnly = RuntimeAccessConfig(appOverrides = mapOf(study to AppAccessLevel.NOTIFY_ONLY))
        assertFalse(listenOnly.allowsScreenRead(study))
        assertFalse(listenOnly.allowsAutomation(study))
        assertTrue(listenOnly.allowsNotificationRead(study))

        val forbidden = RuntimeAccessConfig(appOverrides = mapOf(study to AppAccessLevel.BLOCKED))
        assertFalse(forbidden.allowsNotificationRead(study))
        assertFalse(forbidden.allowsScreenRead(study))
        assertFalse(forbidden.allowsAutomation(study))
    }

    @Test fun notifyOnlyBlocksTapsOnWeChatButAllowsNavigation() {
        val config = RuntimeAccessConfig()
        val baseAllow = SafetyVerdict(Verdict.ALLOW, "ok")
        val tap = ActionRequest(kind = ActionKind.OTHER, targetPackage = wechat, summary = "tap")
        val blocked = RuntimeAccessPolicy.adjustVerdict(baseAllow, tap, "tap", config)
        assertEquals(Verdict.BLOCK, blocked.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_NOTIFY_ONLY, blocked.ruleId)
        assertTrue(blocked.reason.contains("只监听消息"))

        val back = RuntimeAccessPolicy.adjustVerdict(baseAllow, tap, "back", config)
        assertEquals(Verdict.ALLOW, back.verdict)
    }

    @Test fun blockedAppVerdictCannotBeOverriddenByFullMode() {
        val config = RuntimeAccessConfig(globalMode = GlobalAutonomyMode.FULL)
        val baseAllow = SafetyVerdict(Verdict.ALLOW, "ok")
        val request = ActionRequest(kind = ActionKind.OTHER, targetPackage = alipay, summary = "tap")
        val verdict = RuntimeAccessPolicy.adjustVerdict(baseAllow, request, "tap", config)
        assertEquals(Verdict.BLOCK, verdict.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_BLOCKED, verdict.ruleId)
    }

    @Test fun askLevelUpgradesAllowToConfirmation() {
        val config = RuntimeAccessConfig(appOverrides = mapOf(study to AppAccessLevel.ASK))
        val baseAllow = SafetyVerdict(Verdict.ALLOW_SILENT, "ok")
        val request = ActionRequest(kind = ActionKind.OTHER, targetPackage = study, summary = "tap")
        val verdict = RuntimeAccessPolicy.adjustVerdict(baseAllow, request, "tap", config)
        assertEquals(Verdict.REQUIRE_CONFIRM, verdict.verdict)
        assertEquals(RuntimeAccessPolicy.RULE_APP_ASK, verdict.ruleId)
    }

    @Test fun strictModeAsksForActiveActionsButNotPassiveOnes() {
        val config = RuntimeAccessConfig(globalMode = GlobalAutonomyMode.STRICT)
        val request = ActionRequest(kind = ActionKind.OTHER, targetPackage = study, summary = "tap")
        val baseAllow = SafetyVerdict(Verdict.ALLOW, "ok")
        assertEquals(Verdict.REQUIRE_CONFIRM,
            RuntimeAccessPolicy.adjustVerdict(baseAllow, request, "tap", config).verdict)
        assertEquals(Verdict.ALLOW,
            RuntimeAccessPolicy.adjustVerdict(baseAllow, request, "wait", config).verdict)
        // Strict never turns a block into a confirm.
        val baseBlock = SafetyVerdict(Verdict.BLOCK, "red line")
        assertEquals(Verdict.BLOCK,
            RuntimeAccessPolicy.adjustVerdict(baseBlock, request, "tap", config).verdict)
    }

    @Test fun fullModeReleasesOnlyConfirmationsAndKeepsBlocks() {
        val config = RuntimeAccessConfig(globalMode = GlobalAutonomyMode.FULL)
        val request = ActionRequest(kind = ActionKind.SEND_MESSAGE, targetPackage = study, summary = "send")
        val confirm = SafetyVerdict(Verdict.REQUIRE_CONFIRM, "confirm me")
        assertEquals(Verdict.ALLOW,
            RuntimeAccessPolicy.adjustVerdict(confirm, request, "tap", config).verdict)
        val blocked = SafetyVerdict(Verdict.BLOCK, "red line")
        assertEquals(Verdict.BLOCK,
            RuntimeAccessPolicy.adjustVerdict(blocked, request, "tap", config).verdict)
    }

    @Test fun defaultModeKeepsBaseVerdictUnchanged() {
        val config = RuntimeAccessConfig()
        val request = ActionRequest(kind = ActionKind.OTHER, targetPackage = study, summary = "tap")
        val base = SafetyVerdict(Verdict.ALLOW_SILENT, "ok")
        assertEquals(base, RuntimeAccessPolicy.adjustVerdict(base, request, "tap", config))
    }

    @Test fun globalModeParsingFallsBackToDefault() {
        assertEquals(GlobalAutonomyMode.STRICT, GlobalAutonomyMode.fromKey("strict"))
        assertEquals(GlobalAutonomyMode.FULL, GlobalAutonomyMode.fromKey("full"))
        assertEquals(GlobalAutonomyMode.DEFAULT, GlobalAutonomyMode.fromKey("garbage"))
        assertEquals(GlobalAutonomyMode.DEFAULT, GlobalAutonomyMode.fromKey(null))
        assertEquals(AppAccessLevel.NOTIFY_ONLY, AppAccessLevel.fromKey("notify_only"))
        assertEquals(null, AppAccessLevel.fromKey("unknown"))
    }

    @Test fun pillLabelNeverUsesEngineeringWords() {
        GlobalAutonomyMode.entries.forEach { mode ->
            val label = RuntimeAccessPolicy.modePillLabel(mode)
            assertTrue(label.startsWith("全局权限 · "))
            assertFalse(label.contains("AUTO", ignoreCase = true))
        }
        assertEquals("全局权限 · 默认", RuntimeAccessPolicy.modePillLabel(GlobalAutonomyMode.DEFAULT))
    }
}
