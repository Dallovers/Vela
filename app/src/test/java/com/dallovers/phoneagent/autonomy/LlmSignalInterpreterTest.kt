package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmSignalInterpreterTest {
    private val signal = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        // v0.6 0-Token 策略：普通通知只走本地，重点关注应用（学习通包名）的未冷却通知才允许调用模型
        sourceApp = "com.chaoxing.mobile",
        title = "高等数学作业提醒",
        content = "请于10月24日18:00前提交第3章习题",
        dedupKey = "llm-1",
    )
    private val profile = OwnerMemoryProfile(courses = listOf("高等数学"))

    private val goodJson = """
        {
          "title": "高数中值定理作业",
          "summary": "学习通发了中值定理作业",
          "deadlineText": "周五 23:00",
          "assistantPitch": "学习通刚发了高数中值定理作业，周五 23:00 截止。要我先帮你看题吗？",
          "priority": "URGENT",
          "suggestedOptions": [
            {"label": "副屏整理要点", "followUpPrompt": "整理要点", "needsSecondaryDisplay": true, "actionKind": "open_app"},
            {"label": "仅写入日历提醒", "followUpPrompt": "加提醒", "needsSecondaryDisplay": false, "actionKind": "other"}
          ],
          "conversationSeed": "背景：高数作业",
          "urgent": true
        }
    """.trimIndent()

    @Test
    fun noClientFallsBackToLocalRules() {
        val interpreter = LlmSignalInterpreter(client = null)
        val result = interpreter.interpret(signal, profile)
        assertTrue(result.title.contains("高等数学"))
        assertTrue(result.assistantPitch.isNotBlank())
        assertEquals(3, result.suggestedOptions.size) // local fallback gives 3 options
    }

    @Test
    fun validJsonUsesModelPitchOptionsAndPriority() {
        val interpreter = LlmSignalInterpreter(client = FakeClient(goodJson))
        val result = interpreter.interpret(signal, profile)
        assertEquals("高数中值定理作业", result.title)
        assertEquals("周五 23:00", result.deadlineText)
        assertTrue(result.assistantPitch.contains("中值定理"))
        assertEquals(ProposalPriority.URGENT, result.priority)
        assertEquals(2, result.suggestedOptions.size)
        assertTrue(result.suggestedOptions[0].needsSecondaryDisplay)
        assertEquals(ActionKind.OPEN_APP, result.suggestedOptions[0].actionKind)
        assertTrue(result.conversationSeed.contains("高数作业"))
        assertTrue(result.urgent)
    }

    @Test
    fun thrownExceptionFallsBackSilently() {
        val interpreter = LlmSignalInterpreter(client = ThrowingClient())
        val result = interpreter.interpret(signal, profile)
        assertTrue(result.title.contains("高等数学"))
        assertTrue(result.assistantPitch.isNotBlank())
    }

    @Test
    fun blankOutputFallsBack() {
        val interpreter = LlmSignalInterpreter(client = FakeClient("   "))
        val result = interpreter.interpret(signal, profile)
        assertTrue(result.title.contains("高等数学"))
    }

    @Test
    fun malformedJsonFallsBack() {
        val interpreter = LlmSignalInterpreter(client = FakeClient("{not json}}}"))
        val result = interpreter.interpret(signal, profile)
        assertTrue(result.title.contains("高等数学"))
        assertTrue(result.suggestedOptions.size >= 2)
    }

    @Test
    fun partialJsonBackfillsMissingFieldsFromLocal() {
        val partial = """{"assistantPitch":"模型的一句话建议","priority":"DIGEST_ONLY"}"""
        val interpreter = LlmSignalInterpreter(client = FakeClient(partial))
        val result = interpreter.interpret(signal, profile)
        assertEquals("模型的一句话建议", result.assistantPitch)
        assertEquals(ProposalPriority.DIGEST_ONLY, result.priority)
        assertTrue(result.title.contains("高等数学")) // backfilled
        assertTrue(result.suggestedOptions.isNotEmpty()) // backfilled
    }

    @Test
    fun invalidPriorityFallsBackToActionableNotCrash() {
        val bad = """{"title":"x","priority":"BOGUS"}"""
        val interpreter = LlmSignalInterpreter(client = FakeClient(bad))
        val result = interpreter.interpret(signal, profile)
        assertEquals(ProposalPriority.ACTIONABLE, result.priority)
    }

    @Test
    fun contextAttachmentIsReflectedInLocalFallbackPitch() {
        val interpreter = LlmSignalInterpreter(client = null)
        val ctx = InterpretationContext(attachmentMatch = AttachmentMatch(
            hint = "已关联课件：高等数学第3章课件.pdf",
            matchedNames = listOf("高等数学第3章课件.pdf"),
        ))
        val result = interpreter.interpret(signal, profile, ctx)
        assertTrue(result.assistantPitch.contains("高等数学第3章课件.pdf"))
    }

    @Test
    fun stripsMarkdownCodeFenceAroundValidJson() {
        val fenced = "```json\n$goodJson\n```"
        val interpreter = LlmSignalInterpreter(client = FakeClient(fenced))
        val result = interpreter.interpret(signal, profile)
        assertEquals("高数中值定理作业", result.title)
        assertEquals(ProposalPriority.URGENT, result.priority)
    }

    private class FakeClient(private val reply: String?) : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = reply
    }

    private class ThrowingClient : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = throw IllegalStateException("boom")
    }
}
