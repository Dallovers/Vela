package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.ActionSafetyGate
import com.dallovers.phoneagent.AgentAction
import com.dallovers.phoneagent.ScreenObservation
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.SignalSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

class V5QualityAndPrivacyTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 24, 19, 0)
    }.timeInMillis

    private fun ocrSignal(title: String, content: String) = ProactiveSignal(
        source = SignalSource.SCREENSHOT,
        sourceApp = "system:screenshot",
        title = title,
        content = content,
        dedupKey = title + content,
    )

    @Test
    fun engineDropsRealDeviceScreenshotOne() {
        val desc = SignalToProposalEngine().describe(
            signal = ocrSignal(
                "主动(• 图意中",
                "我看到 system:screenshot 发来「主动(• 图意中」，时间是 12月12日 23:59。要我先帮你整理要点，还是只做个提醒？",
            ),
            profile = OwnerMemoryProfile(),
            runtime = RuntimeContext(nowMillis = now),
        )
        assertEquals(ProposalPriority.IGNORE, desc.priority)
        assertEquals("", desc.assistantPitch)
        assertTrue(desc.suggestedOptions.isEmpty())
    }

    @Test
    fun engineDropsExpiredDeadlineSignal() {
        val desc = SignalToProposalEngine().describe(
            signal = ProactiveSignal(
                source = SignalSource.NOTIFICATION,
                sourceApp = "学习通",
                title = "高数作业提醒",
                content = "12月12日 23:59 截止",
                dedupKey = "stale-1",
            ),
            profile = OwnerMemoryProfile(courses = listOf("高等数学")),
            runtime = RuntimeContext(nowMillis = now),
        )
        assertEquals(ProposalPriority.IGNORE, desc.priority)
    }

    @Test
    fun proposeAndStoreNeverPersistsJunkSignal() {
        val store = ProactiveStore(File(temp.root, "p.json"))
        val engine = SignalToProposalEngine(store = store)
        assertNull(engine.proposeAndStore(ocrSignal("主动(田意中", "快到期了"), OwnerMemoryProfile(), RuntimeContext(nowMillis = now)))
        assertTrue(store.state.value.proposals.isEmpty())
    }

    @Test
    fun briefingSynthesizerIgnoresJunkBatch() {
        val briefing = AmbientBriefingSynthesizer().synthesize(
            signals = listOf(ocrSignal("主动(田意中", "明天排了1件事")),
            profile = OwnerMemoryProfile(),
            runtime = RuntimeContext(nowMillis = now),
        )
        assertTrue(briefing.focusProposals.isEmpty())
        assertTrue(briefing.digestGroups.isEmpty())
    }

    @Test
    fun oldShortTermJsonWithoutSourceLoadsBackwardCompatibly() {
        val file = File(temp.root, "old.json")
        file.writeText(
            JSONObject().put("items", JSONArray().put(JSONObject()
                .put("content", "下周二考高数")
                .put("topic", "高等数学")
                .put("createdAt", now)
                .put("expiresAt", now + 5 * 24 * 3600_000L))).toString(),
            Charsets.UTF_8,
        )
        val items = ShortTermMemoryStore(file).all(now)
        assertEquals(1, items.size)
        assertEquals("", items[0].source)
        assertEquals(MemorySource.CHAT, MemorySource.display(items[0].source))
    }

    @Test
    fun shortTermSourceRoundTripsAndUpdatePreservesIt() {
        val file = File(temp.root, "source.json")
        val store = ShortTermMemoryStore(file)
        store.add(ShortTermMemoryItem("线性代数作业", "线性代数", now, now + 5 * 24 * 3600_000L, MemorySource.NOTIFICATION))
        assertEquals(MemorySource.NOTIFICATION, ShortTermMemoryStore(file).all(now).first().source)

        store.update("线性代数作业", ShortTermMemoryItem("线性代数第2章作业", "线性代数", now, now + 10 * 24 * 3600_000L))
        val updated = ShortTermMemoryStore(file).all(now).first()
        assertEquals("线性代数第2章作业", updated.content)
        assertEquals(MemorySource.NOTIFICATION, updated.source)
    }

    @Test
    fun manualAndChatSourceLabelsAreNaturalChinese() {
        assertEquals("从聊天记下", MemorySource.display(MemorySource.CHAT))
        assertEquals("从通知留意", MemorySource.display(MemorySource.NOTIFICATION))
        assertEquals("手动添加", MemorySource.display(MemorySource.MANUAL))
        assertEquals("从聊天记下", MemorySource.display(""))
        assertEquals("从聊天记下", MemorySource.display("chat"))
        assertEquals("从通知留意", MemorySource.display("notification"))
        assertEquals("手动添加", MemorySource.display("manual"))
    }

    @Test
    fun llmMemoryLearnerTagsChatSource() {
        val fallback = LlmMemoryLearner(null).extract("这周在赶模电报告", OwnerMemoryProfile(), now)
        assertTrue(fallback.shortTermMemories.isNotEmpty())
        assertEquals(MemorySource.CHAT, fallback.shortTermMemories.first().source)
    }

    @Test
    fun passiveObserverTagsNotificationSourceAndSkipsJunk() {
        val learner = PassiveMemoryObserver()
        val items = learner.observeShortTermMemories(
            recentSignals = listOf(
                ocrSignal("主动(田意中", "12月12日 23:59 截止"),
                ProactiveSignal(
                    source = SignalSource.NOTIFICATION,
                    sourceApp = "学习通",
                    title = "线性代数作业截止",
                    content = "线性代数作业明天截止",
                    dedupKey = "real-1",
                ),
            ),
            nowMillis = now,
        )
        assertEquals(1, items.size)
        assertEquals(MemorySource.NOTIFICATION, items.first().source)
        assertEquals("线性代数作业截止", items.first().content)
    }

    @Test
    fun safetyVerdictsNeverLeakEnglishEnumOrKeyNames() {
        val profile = OwnerMemoryProfile()
        ActionKind.entries.forEach { kind ->
            val verdict = SafetyPolicyEvaluator.evaluate(profile, ActionRequest(kind = kind))
            assertNoCodeNames(verdict.reason)
        }
        listOf(FileOperation.READ, FileOperation.CREATE, FileOperation.MODIFY, FileOperation.DELETE).forEach { op ->
            val verdict = SafetyPolicyEvaluator.evaluateFileAccess("phone/私密/密码.txt", op, profile)
            assertNoCodeNames(verdict.reason)
        }
        assertNoCodeNames(SafetyPolicyEvaluator.classifyActionFromTool("send_message", """{"text":"hi"}""", "微信").summary)
    }

    @Test
    fun actionSafetyGateQuestionIsPureNaturalChinese() {
        val profile = OwnerMemoryProfile()
        val action = AgentAction(kind = "send_message", reason = "发送消息")
        val gate = ActionSafetyGate.evaluate(
            action = action,
            observed = ScreenObservation(
                id = "scr-1",
                packageName = "com.chaoxing.mobile",
                width = 1080,
                height = 2400,
                keyboardVisible = false,
                targets = emptyList(),
            ),
            profile = profile,
            onSecondary = false,
            secondaryReady = false,
            nowMillis = now,
        )
        val question = ActionSafetyGate.buildQuestion("t1", gate)
        assertNoCodeNames(question.prompt)
        assertNoCodeNames(question.reason)
        assertNoCodeNames(gate.actionSummary)
        assertTrue(gate.verdict.reason.contains("确认"))
    }

    private fun assertNoCodeNames(text: String) {
        assertFalse("对外文案出现英文枚举或内部 key：$text", Regex("""[A-Za-z_]{3,}""").containsMatchIn(text))
        assertFalse("对外文案出现方括号内部 key：$text", Regex("""\[[A-Za-z0-9_]+\]""").containsMatchIn(text))
    }
}
