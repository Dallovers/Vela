package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.ActionSafetyGate
import com.dallovers.phoneagent.AgentAction
import com.dallovers.phoneagent.ScreenObservation
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v7 P0: hard read-only recon sandbox locks every write out of background pre-checks. */
class ReadOnlyReconSafetyTest {
    private val profile = OwnerMemoryProfile()
    private val whitelist = setOf("com.chaoxing.mobile", "com.tencent.mm")
    private val recon = RuntimeContext(readOnlyRecon = true, reconAllowedPackages = whitelist)

    private fun assertNaturalChinese(text: String) {
        assertFalse("对外文案出现英文枚举或内部 key：$text", Regex("""[A-Za-z_]{3,}""").containsMatchIn(text))
    }

    private fun gateResult(
        kind: String,
        reason: String = "",
        text: String = "",
        label: String = "",
        packageName: String = "com.tencent.mm",
        readOnly: Boolean = true,
        allowed: Set<String> = whitelist,
    ) = ActionSafetyGate.evaluate(
        action = AgentAction(kind = kind, reason = reason, text = text, targetId = "e1"),
        observed = ScreenObservation(
            id = "scr-1",
            packageName = packageName,
            width = 1080,
            height = 2400,
            keyboardVisible = false,
            targets = if (label.isBlank()) emptyList() else listOf(
                com.dallovers.phoneagent.ScreenTarget(
                    id = "e1",
                    label = label,
                    source = "ui",
                    role = "button",
                    bounds = com.dallovers.phoneagent.TargetBounds(0, 0, 100, 100),
                ),
            ),
        ),
        profile = profile,
        onSecondary = true,
        secondaryReady = true,
        readOnlyRecon = readOnly,
        reconAllowedPackages = allowed,
    )

    @Test
    fun readOnlyReconBlocksTypeTextTool() {
        val verdict = SafetyPolicyEvaluator.evaluate(
            profile,
            ActionRequest(
                kind = ActionKind.OTHER,
                targetPackage = "com.tencent.mm",
                summary = "输入文本",
                toolName = "type_text",
            ),
            recon,
        )
        assertEquals(Verdict.BLOCK, verdict.verdict)
        assertNaturalChinese(verdict.reason)
    }

    @Test
    fun readOnlyReconBlocksAllHighRiskKindsWithoutConfirmation() {
        ActionKind.HIGH_RISK.forEach { kind ->
            val verdict = SafetyPolicyEvaluator.evaluate(
                profile,
                ActionRequest(kind = kind, targetPackage = "com.tencent.mm", summary = "执行这一步"),
                recon,
            )
            assertEquals("$kind 必须硬熔断", Verdict.BLOCK, verdict.verdict)
        }
    }

    @Test
    fun actionSafetyGateHardBlockDoesNotOfferApprovalOption() {
        val gate = gateResult("type_text", reason = "填写回复", text = "我知道了")
        assertEquals(Verdict.BLOCK, gate.verdict.verdict)
        val question = ActionSafetyGate.buildQuestion("t1", gate)
        assertFalse(question.options.contains(ActionSafetyGate.ALLOW_ONCE_OPTION))
        assertFalse(question.options.contains(ActionSafetyGate.APPROVE_ONCE_OPTION))
        assertTrue(question.prompt.contains("拦下"))
        assertNaturalChinese(question.prompt)
    }

    @Test
    fun readOnlyReconBlocksDangerousButtonWords() {
        listOf("发送", "提交", "交卷", "确认支付", "立即下单", "删除", "清空", "退出登录", "修改密码", "同意授权")
            .forEach { word ->
                val verdict = SafetyPolicyEvaluator.evaluate(
                    profile,
                    ActionRequest(
                        kind = ActionKind.OTHER,
                        targetPackage = "com.tencent.mm",
                        summary = "点击「$word」",
                        toolName = "tap_element",
                    ),
                    recon,
                )
                assertEquals("按钮「$word」必须硬拦截", Verdict.BLOCK, verdict.verdict)
            }
    }

    @Test
    fun readOnlyReconBlocksOutOfWhitelistApp() {
        val verdict = SafetyPolicyEvaluator.evaluate(
            profile,
            ActionRequest(
                kind = ActionKind.OPEN_APP,
                targetPackage = "com.eg.android.AlipayGphone",
                summary = "打开应用",
                toolName = "open_app",
            ),
            recon,
        )
        assertEquals(Verdict.BLOCK, verdict.verdict)
        assertNaturalChinese(verdict.reason)
    }

    @Test
    fun readOnlyReconAllowsWhitelistedOpenAndReadSilently() {
        listOf(ActionKind.OPEN_APP, ActionKind.READ_CONTENT).forEach { kind ->
            val verdict = SafetyPolicyEvaluator.evaluate(
                profile,
                ActionRequest(
                    kind = kind,
                    targetPackage = "com.chaoxing.mobile",
                    summary = "查看待办",
                    toolName = if (kind == ActionKind.OPEN_APP) "open_app" else "read_content",
                ),
                recon,
            )
            assertEquals(Verdict.ALLOW_SILENT, verdict.verdict)
            assertNaturalChinese(verdict.reason)
        }
    }

    @Test
    fun readOnlyReconAllowsBrowsingGesturesSilently() {
        listOf("scroll", "swipe", "back", "home", "wait").forEach { tool ->
            val verdict = SafetyPolicyEvaluator.evaluate(
                profile,
                ActionRequest(
                    kind = ActionKind.OTHER,
                    targetPackage = "com.chaoxing.mobile",
                    summary = "浏览页面",
                    toolName = tool,
                ),
                recon,
            )
            assertEquals("$tool 应静默放行", Verdict.ALLOW_SILENT, verdict.verdict)
        }
    }

    @Test
    fun readOnlyReconBlocksTapOnDangerousLabel() {
        val gate = gateResult("tap_element", label = "立即发送")
        assertEquals(Verdict.BLOCK, gate.verdict.verdict)
        assertNaturalChinese(gate.verdict.reason)
    }

    @Test
    fun readOnlyReconAllowsTapOnSafeLabel() {
        val gate = gateResult("tap_element", label = "查看作业详情", packageName = "com.chaoxing.mobile")
        assertEquals(Verdict.ALLOW_SILENT, gate.verdict.verdict)
    }

    @Test
    fun actionSafetyGateBlocksTypeTextInReconMode() {
        val blocked = gateResult("type_text", reason = "填写回复", text = "我知道了")
        assertEquals(Verdict.BLOCK, blocked.verdict.verdict)
        assertNaturalChinese(blocked.verdict.reason)

        val safe = gateResult("scroll", reason = "向下浏览", packageName = "com.chaoxing.mobile")
        assertEquals(Verdict.ALLOW_SILENT, safe.verdict.verdict)
    }

    @Test
    fun reconDefaultOffKeepsMainlineBehavior() {
        val wechatVerdict = SafetyPolicyEvaluator.evaluate(
            profile,
            ActionRequest(kind = ActionKind.SEND_MESSAGE, targetPackage = "com.tencent.mm"),
            RuntimeContext(),
        )
        assertEquals(Verdict.BLOCK, wechatVerdict.verdict)

        val qqVerdict = SafetyPolicyEvaluator.evaluate(
            profile,
            ActionRequest(kind = ActionKind.SEND_MESSAGE, targetPackage = "com.tencent.mobileqq"),
            RuntimeContext(),
        )
        assertEquals(Verdict.REQUIRE_CONFIRM, qqVerdict.verdict)
    }

    @Test
    fun reconVerdictReasonsArePureNaturalChinese() {
        val samples = listOf(
            ActionRequest(ActionKind.PAYMENT, summary = "确认支付", toolName = "tap_element"),
            ActionRequest(ActionKind.OTHER, targetPackage = "com.alipay", summary = "浏览", toolName = "scroll"),
            ActionRequest(ActionKind.OPEN_APP, targetPackage = "com.chaoxing.mobile", toolName = "open_app"),
            ActionRequest(ActionKind.OTHER, targetPackage = "com.tencent.mm", toolName = "unknown_action"),
        )
        samples.forEach { assertNaturalChinese(SafetyPolicyEvaluator.evaluate(profile, it, recon).reason) }
    }
}
