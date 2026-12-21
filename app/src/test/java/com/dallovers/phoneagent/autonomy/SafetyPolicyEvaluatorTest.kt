package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SafetyPolicyEvaluatorTest {
    private fun at(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear()
        set(Calendar.YEAR, 2026)
        set(Calendar.MONTH, Calendar.DECEMBER)
        set(Calendar.DAY_OF_MONTH, 20)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
    }.timeInMillis

    @Test
    fun highRiskActionsAlwaysRequireConfirmInEveryMode() {
        val modes = ApprovalPolicyMode.entries
        val actions = ActionKind.HIGH_RISK.map { ActionRequest(kind = it, targetPackage = "com.chaoxing.mobile") }
        for (mode in modes) {
            val profile = OwnerMemoryProfile(
                approvalMode = mode,
                appRules = listOf(AppSafetyRule(appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY)),
            )
            for (action in actions) {
                val verdict = SafetyPolicyEvaluator.evaluate(
                    profile,
                    action,
                    RuntimeContext(nowMillis = at(10), fullscreenMedia = false, secondaryReady = true),
                )
                assertEquals("${mode.wireName}/${action.kind.wireName} 未锁死确认", Verdict.REQUIRE_CONFIRM, verdict.verdict)
                assertTrue(verdict.ruleId.isNotBlank())
            }
        }
    }

    @Test
    fun whitelistAllowsOnlyKnownAppOnReadySecondary() {
        val rule = AppSafetyRule(appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY)
        val profile = OwnerMemoryProfile(
            approvalMode = ApprovalPolicyMode.WHITELIST_SECONDARY_ONLY,
            appRules = listOf(rule),
        )
        val action = ActionRequest(ActionKind.OPEN_APP, targetApp = "学习通", targetPackage = "com.chaoxing.mobile", onSecondary = true)
        assertEquals(
            Verdict.ALLOW,
            SafetyPolicyEvaluator.evaluate(profile, action, RuntimeContext(nowMillis = at(10), secondaryReady = true)).verdict,
        )
        assertEquals(
            Verdict.REQUIRE_CONFIRM,
            SafetyPolicyEvaluator.evaluate(profile, action, RuntimeContext(nowMillis = at(10), secondaryReady = false)).verdict,
        )
        assertEquals(
            Verdict.REQUIRE_CONFIRM,
            SafetyPolicyEvaluator.evaluate(profile, action.copy(onSecondary = false), RuntimeContext(nowMillis = at(10), secondaryReady = true)).verdict,
        )
    }

    @Test
    fun appRulesBlockAndAskAreHonored() {
        val profile = OwnerMemoryProfile(
            approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK,
            appRules = listOf(
                AppSafetyRule(appName = "支付类", packageHint = "payment", policy = AppRulePolicy.BLOCK_AUTO),
                AppSafetyRule(appName = "微信", packageHint = "com.tencent.mm", policy = AppRulePolicy.ASK_BEFORE_ACTION),
            ),
        )
        val blocked = SafetyPolicyEvaluator.evaluate(
            profile,
            ActionRequest(ActionKind.READ_CONTENT, targetApp = "支付宝", targetPackage = "com.eg.android.AlipayGphone"),
            RuntimeContext(nowMillis = at(10)),
        )
        assertEquals(Verdict.BLOCK, blocked.verdict)

        val asked = SafetyPolicyEvaluator.evaluate(
            profile,
            ActionRequest(ActionKind.READ_CONTENT, targetApp = "微信", targetPackage = "com.tencent.mm"),
            RuntimeContext(nowMillis = at(10)),
        )
        assertEquals(Verdict.REQUIRE_CONFIRM, asked.verdict)
    }

    @Test
    fun unknownAppIsStrictInWhitelistModeAndAlwaysAskMode() {
        val whitelist = OwnerMemoryProfile(
            approvalMode = ApprovalPolicyMode.WHITELIST_SECONDARY_ONLY,
            appRules = listOf(AppSafetyRule(appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY)),
        )
        val action = ActionRequest(ActionKind.READ_CONTENT, targetApp = "未知应用", targetPackage = "com.unknown.app", onSecondary = true)
        assertEquals(
            Verdict.REQUIRE_CONFIRM,
            SafetyPolicyEvaluator.evaluate(whitelist, action, RuntimeContext(nowMillis = at(10), secondaryReady = true)).verdict,
        )

        val alwaysAsk = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.ALWAYS_ASK)
        assertEquals(
            Verdict.REQUIRE_CONFIRM,
            SafetyPolicyEvaluator.evaluate(alwaysAsk, action, RuntimeContext(nowMillis = at(10))).verdict,
        )
        val autoSafe = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK)
        assertEquals(
            Verdict.ALLOW,
            SafetyPolicyEvaluator.evaluate(autoSafe, action, RuntimeContext(nowMillis = at(10))).verdict,
        )
    }

    @Test
    fun quietHoursCrossMidnightAndFullscreenDowngradeToSilent() {
        val profile = OwnerMemoryProfile(quietHours = "23:00 - 07:30", quietDuringFullscreen = true)
        assertEquals(DisturbanceDecision.SILENT_ARCHIVE, SafetyPolicyEvaluator.decideDisturbance(profile, false, RuntimeContext(nowMillis = at(23, 30))))
        assertEquals(DisturbanceDecision.SILENT_ARCHIVE, SafetyPolicyEvaluator.decideDisturbance(profile, false, RuntimeContext(nowMillis = at(2))))
        assertEquals(DisturbanceDecision.NORMAL, SafetyPolicyEvaluator.decideDisturbance(profile, false, RuntimeContext(nowMillis = at(12))))
        assertEquals(DisturbanceDecision.SILENT_ARCHIVE, SafetyPolicyEvaluator.decideDisturbance(profile, false, RuntimeContext(nowMillis = at(12), fullscreenMedia = true)))
        assertEquals(DisturbanceDecision.NORMAL, SafetyPolicyEvaluator.decideDisturbance(profile, true, RuntimeContext(nowMillis = at(23, 30))))
        val noFullscreen = profile.copy(quietDuringFullscreen = false)
        assertEquals(DisturbanceDecision.NORMAL, SafetyPolicyEvaluator.decideDisturbance(noFullscreen, false, RuntimeContext(nowMillis = at(12), fullscreenMedia = true)))
    }

    @Test
    fun malformedQuietHoursAreIgnoredInsteadOfSilencingForever() {
        val broken = OwnerMemoryProfile(quietHours = "晚上", quietDuringFullscreen = false)
        assertEquals(DisturbanceDecision.NORMAL, SafetyPolicyEvaluator.decideDisturbance(broken, false, RuntimeContext(nowMillis = at(23, 30))))
    }
}
