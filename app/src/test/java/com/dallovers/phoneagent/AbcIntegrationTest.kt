package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.*
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.*
import com.dallovers.phoneagent.secondary.ExecutionChannel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** End-to-end JVM integration check across Member A (channel/safety), Member B (signal hub), and Member C (brain/memory). */
class AbcIntegrationTest {
    @get:Rule
    val temp = TemporaryFolder()

    @After
    fun tearDown() {
        MemoryPromptBridge.install { null }
    }

    @Test
    fun memberBSignalFlowsThroughMemberCBrainAndMatchesCoursewareForSecondaryExecution() {
        val proactiveStore = ProactiveStore(File(temp.root, "proactive.json"))
        proactiveStore.toggleRule("rule-chaoxing-notify", true)
        val memoryStore = OwnerMemoryStore(File(temp.root, "memory.json"))
        memoryStore.updateBasicProfile("大一计算机专业", "高等数学、数据结构", "Documents/Study")
        memoryStore.setPreferredChannel(ExecutionChannel.SECONDARY_DISPLAY)
        memoryStore.updateQuietPreferences("23:00 - 07:30", quietDuringFullscreen = true, nightIdleMaintenance = false)

        val courseware = StaticAttachmentIndex(
            listOf(
                IndexedAttachment("数据结构-第4章树与图.pdf", "二叉树 遍历 最小生成树 实验三要求"),
                IndexedAttachment("英语演讲稿.docx", "演讲 开头 过渡句"),
            )
        )
        val brain = SignalToProposalEngine(
            attachmentMatcher = AttachmentMatcher(courseware),
            store = proactiveStore,
        )
        val noonMillis = ZonedDateTime.of(2026, 12, 21, 14, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val hub = ProactiveSignalHub(
            store = proactiveStore,
            ledger = SignalDedupLedger(File(temp.root, "dedup.json")),
            engine = SignalProposalEngine { signal, _ ->
                brain.propose(
                    signal = signal,
                    profile = memoryStore.profile.value,
                    runtime = RuntimeContext(nowMillis = noonMillis, secondaryReady = true),
                ).copy(sourceLabel = "${ProactiveSignalPolicy.appLabel(signal.sourceApp)} · 通知")
            },
        )

        val outcome = hub.submit(
            source = SignalSource.NOTIFICATION,
            sourceApp = "com.chaoxing.mobile",
            title = "数据结构作业提醒",
            content = "《数据结构》实验三将于 12月25日 23:59 截止，请按时提交。",
            now = noonMillis,
        )
        assertTrue(outcome is SignalOutcome.Accepted)
        val proposal = (outcome as SignalOutcome.Accepted).proposal
        assertNotNull(proposal)
        assertEquals("学习通 · 通知", proposal!!.sourceLabel)
        assertTrue("Expected matched courseware hint, got: ${proposal.relatedAttachmentHint}", proposal.relatedAttachmentHint.contains("数据结构-第4章树与图.pdf"))
        assertTrue(proposal.preferSecondaryDisplay)
        assertEquals(AutonomyLevel.L2_PROPOSE, proposal.level)

        // Quiet hours downgrade check (23:30 inside 23:00 - 07:30)
        val lateNight = ZonedDateTime.of(2026, 12, 21, 23, 30, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val quietProposal = brain.propose(
            signal = ProactiveSignal(
                source = SignalSource.NOTIFICATION,
                sourceApp = "com.chaoxing.mobile",
                title = "课表更新通知",
                content = "下周三教室调整为教学楼 302",
                dedupKey = "quiet-test",
            ),
            profile = memoryStore.profile.value,
            runtime = RuntimeContext(nowMillis = lateNight, secondaryReady = true),
        )
        assertEquals(AutonomyLevel.L1_SILENT, quietProposal.level)
    }

    @Test
    fun ownerMemoryBridgeInjectsProfileIntoChatProtocolAndSafetyBlocksHighRisk() {
        val profile = OwnerMemoryProfile(
            identityNote = "大一学生，开发 Vela 项目",
            courses = listOf("高等数学", "数据结构"),
            approvalMode = ApprovalPolicyMode.WHITELIST_SECONDARY_ONLY,
        )
        MemoryPromptBridge.install { profile }

        val task = SessionTask(title = "帮我规划今晚复习")
        val session = TaskSession(title = "复习", goal = "", tasks = listOf(task), mode = ConversationMode.CHAT)
        val messages = ChatProtocol.messages(session, task)
        val systemText = messages.getJSONObject(0).getString("content")
        assertTrue(systemText.contains("高等数学"))
        assertTrue(systemText.contains("数据结构"))

        val paymentVerdict = SafetyPolicyEvaluator.evaluate(
            profile = profile,
            action = ActionRequest(kind = ActionKind.PAYMENT, targetApp = "学习通", onSecondary = true),
            runtime = RuntimeContext(secondaryReady = true),
        )
        assertTrue(paymentVerdict.mustAsk)
    }
}
