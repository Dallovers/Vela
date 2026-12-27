package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.ActionKind
import com.dallovers.phoneagent.autonomy.AttachmentMatcher
import com.dallovers.phoneagent.autonomy.IndexedAttachment
import com.dallovers.phoneagent.autonomy.LlmSignalInterpreter
import com.dallovers.phoneagent.autonomy.MemoryField
import com.dallovers.phoneagent.autonomy.MemoryPromptBridge
import com.dallovers.phoneagent.autonomy.ProposalPriority
import com.dallovers.phoneagent.autonomy.SignalToProposalEngine
import com.dallovers.phoneagent.autonomy.StaticAttachmentIndex
import com.dallovers.phoneagent.autonomy.Verdict
import com.dallovers.phoneagent.autonomy.applyCandidate
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveNarration
import com.dallovers.phoneagent.proactive.ProactiveNotifications
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MainLineWiringTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun validSettings() = ModelSettings(
        endpoint = "https://api.example.com/v1",
        model = "gpt-4o-mini",
        apiKey = "sk-test-12345",
        thinking = false,
    )

    private fun sampleObservation(packageName: String, vararg targets: ScreenTarget) = ScreenObservation(
        id = "scr-1",
        packageName = packageName,
        width = 1080,
        height = 2400,
        keyboardVisible = false,
        targets = targets.toList(),
    )

    private fun target(id: String, label: String) = ScreenTarget(
        id = id,
        label = label,
        source = "text",
        role = "button",
        bounds = TargetBounds(100, 100, 300, 200),
    )

    @Test
    fun llmAdapterReturnsNullWhenSettingsMissingOrOnMainThread() {
        var calls = 0
        val emptySettingsAdapter = ChatClientLlmTextAdapter(
            settingsProvider = { ModelSettings() },
            completeFn = { _, _, _ -> calls++; "{}" },
            isMainThread = { false },
        )
        assertNull(emptySettingsAdapter.complete("hello", 5000))
        assertEquals(0, calls)

        val mainThreadAdapter = ChatClientLlmTextAdapter(
            settingsProvider = { validSettings() },
            completeFn = { _, _, _ -> calls++; "{}" },
            isMainThread = { true },
        )
        assertNull(mainThreadAdapter.complete("hello", 5000))
        assertEquals(0, calls)
    }

    @Test
    fun llmAdapterFeedsEngineConversationalPitchAndFallsBackOnError() {
        val fencedReply = """
            ```json
            {
              "title": "高数中值定理作业",
              "assistantPitch": "学习通刚发了高数中值定理作业，周五 23:00 截止。你本地有讲义，要我先帮你整理要点吗？",
              "priority": "URGENT",
              "suggestedOptions": [
                {"label": "副屏整理要点", "followUpPrompt": "先看题并整理要点", "needsSecondaryDisplay": true, "actionKind": "open_app"},
                {"label": "仅加日历提醒", "followUpPrompt": "写个周四提醒", "needsSecondaryDisplay": false, "actionKind": "other"}
              ],
              "conversationSeed": "背景：高数作业",
              "urgent": true
            }
            ```
        """.trimIndent()
        val adapter = ChatClientLlmTextAdapter(
            settingsProvider = { validSettings() },
            completeFn = { _, _, _ -> fencedReply },
            isMainThread = { false },
        )
        val engine = SignalToProposalEngine(
            interpreter = LlmSignalInterpreter(client = adapter),
            attachmentMatcher = AttachmentMatcher(
                StaticAttachmentIndex(listOf(IndexedAttachment("高等数学-第3章中值定理.txt", "微分中值定理讲义"))),
            ),
        )
        val signal = ProactiveSignal(
            source = SignalSource.NOTIFICATION,
            // v0.6 0-Token 策略：学习通是默认重点关注应用（包名），未冷却通知才允许调用模型
            sourceApp = "com.chaoxing.mobile",
            title = "学习通课程公告",
            content = "高等数学中值定理作业通知，周五 23:00 截止",
            dedupKey = "wiring-1",
        )
        val desc = engine.describe(signal, OwnerMemoryProfile(courses = listOf("高等数学")))
        assertEquals("高数中值定理作业", desc.proposal.title)
        assertEquals(ProposalPriority.URGENT, desc.priority)
        assertTrue(desc.assistantPitch.contains("整理要点"))
        assertTrue(desc.proposal.relatedAttachmentHint.contains("高等数学-第3章中值定理.txt"))
        assertEquals(2, desc.suggestedOptions.size)

        val failingAdapter = ChatClientLlmTextAdapter(
            settingsProvider = { validSettings() },
            completeFn = { _, _, _ -> error("timeout") },
            isMainThread = { false },
        )
        val fallbackEngine = SignalToProposalEngine(interpreter = LlmSignalInterpreter(client = failingAdapter))
        val fallbackDesc = fallbackEngine.describe(signal, OwnerMemoryProfile(courses = listOf("高等数学")))
        assertTrue(fallbackDesc.assistantPitch.isNotBlank())
        assertTrue(fallbackDesc.suggestedOptions.isNotEmpty())
    }

    @Test
    fun safetyGateBlocksTapOnSendOrSubmitEvenWithVagueReason() {
        val profile = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK)

        val qqObs = sampleObservation("com.tencent.mobileqq", target("e7", "发送"))
        val tapSend = AgentAction(kind = "tap_element", reason = "点击右下角按钮", targetId = "e7", screenId = "scr-1")
        val sendGate = ActionSafetyGate.evaluate(tapSend, qqObs, profile, onSecondary = false, secondaryReady = true)
        assertEquals(ActionKind.SEND_MESSAGE, sendGate.request.kind)
        assertTrue(sendGate.isBlockedOrNeedsConfirm)
        assertTrue(sendGate.isHardRedLine)
        assertEquals(Verdict.REQUIRE_CONFIRM, sendGate.verdict.verdict)
        val sendQuestion = ActionSafetyGate.buildQuestion("t1", sendGate)
        assertTrue(sendQuestion.options.contains(ActionSafetyGate.APPROVE_ONCE_OPTION))
        assertTrue(sendQuestion.options.contains(ActionSafetyGate.CANCEL_STEP_OPTION))

        // Even on whitelisted Chaoxing secondary display, submitting homework hits the hard red line.
        val chaoxingObs = sampleObservation("com.chaoxing.mobile", target("e12", "提交作业"))
        val tapSubmit = AgentAction(kind = "tap_element", reason = "点击底部按钮", targetId = "e12", screenId = "scr-1")
        val submitGate = ActionSafetyGate.evaluate(tapSubmit, chaoxingObs, profile, onSecondary = true, secondaryReady = true)
        assertEquals(ActionKind.SUBMIT_FORM, submitGate.request.kind)
        assertTrue(submitGate.isBlockedOrNeedsConfirm)
        assertTrue(submitGate.isHardRedLine)
    }

    @Test
    fun safetyGateHardBlocksAlipayAndAsksBeforeTouchingDefaultLevelApps() {
        val profile = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK)

        val openAlipay = AgentAction(kind = "open_app", reason = "打开支付宝查看账单", text = "com.eg.android.AlipayGphone")
        val alipayGate = ActionSafetyGate.evaluate(openAlipay, null, profile, onSecondary = false, secondaryReady = false)
        assertTrue(alipayGate.isBlockedOrNeedsConfirm)
        assertTrue(alipayGate.isHardBlock)
        val alipayQuestion = ActionSafetyGate.buildQuestion("t2", alipayGate)
        assertTrue(alipayQuestion.options.contains(ActionSafetyGate.STOP_TASK_OPTION))

        val chaoxingObs = sampleObservation("com.chaoxing.mobile", target("e3", "查看题目"))
        val safeTap = AgentAction(kind = "tap_element", reason = "打开题目详情", targetId = "e3", screenId = "scr-1")
        val safeGate = ActionSafetyGate.evaluate(safeTap, chaoxingObs, profile, onSecondary = true, secondaryReady = true)
        // v10 engine: an app without an explicit override defaults to 「需要询问」; routine taps ask
        // before acting (the owner can widen it to 无限制 or switch the global mode to 完全).
        assertTrue(safeGate.isBlockedOrNeedsConfirm)
        assertEquals(Verdict.REQUIRE_CONFIRM, safeGate.verdict.verdict)
        assertTrue(safeGate.verdict.reason.isNotBlank())
        assertFalse(safeGate.verdict.reason.contains("com.chaoxing.mobile"))
    }

    @Test
    fun safetyGateRequiresConfirmForWeChatAppRuleAndMatchesApprovalHelpers() {
        val profile = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK)
        val openWechat = AgentAction(kind = "open_app", reason = "打开微信查看老师通知", text = "com.tencent.mm")
        val gate = ActionSafetyGate.evaluate(openWechat, null, profile, onSecondary = false, secondaryReady = false)
        assertTrue(gate.isBlockedOrNeedsConfirm)
        assertTrue(gate.isHardBlock)
        assertEquals(Verdict.BLOCK, gate.verdict.verdict)

        assertTrue(ActionSafetyGate.isApprovalAnswer(ActionSafetyGate.APPROVE_ONCE_OPTION))
        assertTrue(ActionSafetyGate.isApprovalAnswer(ActionSafetyGate.ALLOW_ONCE_OPTION))
        assertFalse(ActionSafetyGate.isApprovalAnswer(ActionSafetyGate.CANCEL_STEP_OPTION))
        assertTrue(ActionSafetyGate.isCancelAnswer(ActionSafetyGate.CANCEL_STEP_OPTION))
        assertTrue(ActionSafetyGate.isCancelAnswer(ActionSafetyGate.STOP_TASK_OPTION))
    }

    @Test
    fun chatMemorySuggestionsExtractsFiltersAndFeedsPromptBridgeEndToEnd() {
        val store = OwnerMemoryStore(File(temp.root, "owner_memory.json"))
        val candidates = ChatMemorySuggestions.extractNew(
            userMessage = "叫我小陈，我这学期有机器学习和操作系统",
            profile = store.profile.value,
        )
        assertEquals(3, candidates.size)
        assertTrue(candidates.any { it.field == MemoryField.IDENTITY_NOTE && it.proposedValue == "小陈" })
        assertTrue(candidates.any { it.field == MemoryField.COURSE && it.proposedValue == "机器学习" })
        assertTrue(candidates.any { it.field == MemoryField.COURSE && it.proposedValue == "操作系统" })
        assertTrue(ChatMemorySuggestions.formatLabel(candidates.first()).contains("："))

        candidates.forEach { assertTrue(applyCandidate(store, it)) }

        // Already-learned facts must not be suggested again.
        val repeated = ChatMemorySuggestions.extractNew(
            userMessage = "叫我小陈，我这学期有机器学习",
            profile = store.profile.value,
        )
        assertTrue(repeated.isEmpty())

        // Learned memory flows straight into chat system prompts via MemoryPromptBridge.
        MemoryPromptBridge.install { store.profile.value }
        try {
            val injected = MemoryPromptBridge.inject("基础系统提示词")
            assertTrue(injected.contains("小陈"))
            assertTrue(injected.contains("机器学习"))
            assertTrue(injected.contains("操作系统"))
        } finally {
            MemoryPromptBridge.install { null }
        }
    }

    @Test
    fun proactiveChatStreamSyncsProposalsPersistsRepliesAndFormatsNotifications() {
        val file = File(temp.root, "proactive_chat.json")
        val store = ProactiveStore(file)
        val proposal = ProactiveProposal(
            source = SignalSource.NOTIFICATION,
            sourceLabel = "QQ · 通知",
            title = "微积分作业提醒",
            summary = "周五截止",
            recommendedPrompt = "整理作业",
            assistantPitch = "我看到金老师在 QQ 群发了微积分作业，周五截止，要我帮你先理一下要点吗？",
            relatedAttachmentHint = "已关联课件：微积分-第3章.txt",
            level = AutonomyLevel.L2_PROPOSE,
        )
        store.addProposal(proposal)
        assertEquals(1, store.state.value.chatMessages.size)
        assertEquals("assistant", store.state.value.chatMessages.first().role)
        assertTrue(store.state.value.chatMessages.first().text.contains("微积分作业"))
        assertEquals("已关联课件：微积分-第3章.txt", store.state.value.chatMessages.first().attachmentHint)

        store.appendChatMessage(ProactiveChatMessage(role = "user", text = "好呀，帮我列一下重点"))
        val reloaded = ProactiveStore(file)
        assertEquals(2, reloaded.state.value.chatMessages.size)
        assertEquals("user", reloaded.state.value.chatMessages.last().role)

        val msgs = ProactiveNarration.chatMessages(
            history = reloaded.state.value.chatMessages,
            userMessage = "明晚前能做完吗",
            ownerSummary = "主人信息：小陈",
            recentProposals = reloaded.state.value.proposals,
        )
        assertTrue(msgs.length() >= 4)
        assertTrue(msgs.getJSONObject(0).getString("content").contains("小陈"))

        assertEquals("Vela · QQ · 通知", ProactiveNotifications.buildNotificationTitle(proposal))
        assertTrue(ProactiveNotifications.buildNotificationBody(proposal).contains("微积分作业"))
    }
}
