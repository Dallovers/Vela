package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveSignal

/** Structured extraction result, consumed by SignalToProposalEngine. */
data class InterpretedSignal(
    val title: String,
    val summary: String,
    val deadlineText: String = "",
    val courseHint: String = "",
    val levelHint: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
    val recommendedPrompt: String = "",
    val urgent: Boolean = false,
)

/**
 * Local rules first. An LLM-backed interpreter can be injected later without
 * changing the engine or its tests; failure falls back to LocalRuleInterpreter.
 */
interface SignalInterpreter {
    fun interpret(signal: ProactiveSignal, profile: OwnerMemoryProfile): InterpretedSignal
}

object LocalRuleInterpreter : SignalInterpreter {
    private val DEADLINE_PATTERNS = listOf(
        Regex("""\d{4}-\d{1,2}-\d{1,2}(?:\s+\d{1,2}:\d{2})?"""),
        Regex("""\d{1,2}月\d{1,2}日(?:\s*(?:上午|下午|晚上)?\s*\d{1,2}[:：]\d{2})?"""),
        Regex("""\d{1,2}/\d{1,2}(?:\s+\d{1,2}:\d{2})?"""),
        Regex("""(?:今天|今晚|明天|后天|下周[一二三四五六日天]|周[一二三四五六日天])(?:\s*(?:上午|下午|晚上)?\s*\d{1,2}[:：]\d{2})?"""),
        Regex("""\d+\s*(?:天|小时|分钟)\s*内"""),
    )
    private val URGENT_WORDS = listOf("今天", "今晚", "立即", "马上", "1小时内", "一小时内", "倒计时")

    override fun interpret(signal: ProactiveSignal, profile: OwnerMemoryProfile): InterpretedSignal {
        val raw = listOf(signal.title, signal.content)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val title = cleanTitle(signal.title, signal.sourceApp)
        val summary = raw.take(240).ifEmpty { "来自 ${signal.source.label} 的新信号，内容为空，请核对原通知。" }
        val deadline = DEADLINE_PATTERNS.firstNotNullOfOrNull { it.find(raw)?.value }.orEmpty()
        val course = profile.courses.firstOrNull { it.length >= 2 && raw.contains(it, ignoreCase = true) }.orEmpty()
        val urgent = URGENT_WORDS.any { raw.contains(it, ignoreCase = true) }
        val prompt = buildString {
            append("帮我处理「").append(title).append("」：")
            append("先核对要求和截止时间")
            if (deadline.isNotBlank()) append("（原文：").append(deadline).append("）")
            append("，再结合主人记忆里的课程与资料目录整理一份执行清单；涉及发送、支付、删除或提交时先停下来问我确认。")
        }
        return InterpretedSignal(
            title = title,
            summary = summary,
            deadlineText = deadline,
            courseHint = course,
            levelHint = AutonomyLevel.L2_PROPOSE,
            recommendedPrompt = prompt,
            urgent = urgent,
        )
    }

    private fun cleanTitle(title: String, sourceApp: String): String {
        val cleaned = title.trim().ifBlank { sourceApp.trim().ifBlank { "新主动信号" } }
        val withoutPrefix = cleaned
            .replace(Regex("""^(?:【[^】]{1,20}】|\[[^\]]{1,20}\])"""), "")
            .replace(sourceApp, "", ignoreCase = true)
            .trim(' ', '：', ':', '-', '—')
        return withoutPrefix.take(80).ifBlank { cleaned.take(80) }
    }
}
