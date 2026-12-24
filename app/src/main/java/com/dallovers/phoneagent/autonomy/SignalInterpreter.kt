package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveSignal

/** How much a signal deserves to interrupt the owner right now. */
enum class ProposalPriority {
    URGENT,       // top of the hub, allow a gentle nudge
    ACTIONABLE,   // worth a normal proposal card
    DIGEST_ONLY,  // fold into the daily digest, no card
    IGNORE,       // noise, drop silently
    ;

    companion object {
        fun fromWire(value: String?): ProposalPriority =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: ACTIONABLE
    }
}

/** A lightweight branch the owner can pick instead of a one-size-fits-all "run on secondary". */
data class ProposalActionOption(
    val label: String,
    val followUpPrompt: String,
    val needsSecondaryDisplay: Boolean = false,
    val actionKind: ActionKind = ActionKind.OTHER,
)

/** Extra context supplied by the engine so an LLM can sound like it actually understood the signal. */
data class InterpretationContext(
    val attachmentMatch: AttachmentMatch = AttachmentMatch(),
    val recentSignals: List<ProactiveSignal> = emptyList(),
)

/** Structured extraction result, consumed by SignalToProposalEngine. */
data class InterpretedSignal(
    val title: String,
    val summary: String,
    val deadlineText: String = "",
    val courseHint: String = "",
    val levelHint: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
    val recommendedPrompt: String = "",
    val urgent: Boolean = false,
    // v2 fields — all defaulted so v1 callers and tests stay source-compatible.
    val assistantPitch: String = "",
    val suggestedOptions: List<ProposalActionOption> = emptyList(),
    val priority: ProposalPriority = ProposalPriority.ACTIONABLE,
    val conversationSeed: String = "",
)

/**
 * Signal understanding seam. The two-arg method is retained for compatibility;
 * the three-arg overload carries attachment / recent-signal context for LLM-backed
 * interpreters. Implementers that only care about the basic contract override the
 * two-arg method and inherit the context-aware default.
 */
interface SignalInterpreter {
    fun interpret(signal: ProactiveSignal, profile: OwnerMemoryProfile): InterpretedSignal

    fun interpret(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        context: InterpretationContext,
    ): InterpretedSignal = interpret(signal, profile)
}

/**
 * Offline fallback. Produces natural, assistant-like suggestions without a model,
 * so the feature still works with no network / no API key configured.
 */
object LocalRuleInterpreter : SignalInterpreter {
    private val DEADLINE_PATTERNS = listOf(
        Regex("""\d{4}-\d{1,2}-\d{1,2}(?:\s+\d{1,2}:\d{2})?"""),
        Regex("""\d{1,2}月\d{1,2}日(?:\s*(?:上午|下午|晚上)?\s*\d{1,2}[:：]\d{2})?"""),
        Regex("""\d{1,2}/\d{1,2}(?:\s+\d{1,2}:\d{2})?"""),
        Regex("""(?:今天|今晚|明天|后天|下周[一二三四五六日天]|周[一二三四五六日天])(?:\s*(?:上午|下午|晚上)?\s*\d{1,2}[:：]\d{2})?"""),
        Regex("""\d+\s*(?:天|小时|分钟)\s*内"""),
    )
    private val URGENT_WORDS = listOf("今天", "今晚", "立即", "马上", "1小时内", "一小时内", "倒计时")
    private val NOISE_WORDS = listOf("广告", "推广", "红包", "已领取", "促销", "秒杀", "中奖")

    override fun interpret(signal: ProactiveSignal, profile: OwnerMemoryProfile): InterpretedSignal =
        interpret(signal, profile, InterpretationContext())

    override fun interpret(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        context: InterpretationContext,
    ): InterpretedSignal {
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
        val noise = NOISE_WORDS.any { raw.contains(it, ignoreCase = true) }

        val priority = when {
            noise -> ProposalPriority.IGNORE
            urgent -> ProposalPriority.URGENT
            deadline.isNotBlank() || course.isNotBlank() -> ProposalPriority.ACTIONABLE
            else -> ProposalPriority.DIGEST_ONLY
        }

        val hasMatch = context.attachmentMatch.hasMatch
        val prompt = buildString {
            append("帮我核对一下「").append(title).append("」")
            if (deadline.isNotBlank()) append("，原文写的是 ").append(deadline)
            if (hasMatch) append("。本地有《").append(context.attachmentMatch.matchedNames.first()).append("》，请对照这份资料整理要点")
            else append("。请先帮我理清需要做什么")
            append("，涉及发送、支付、删除或提交时先停下来问我确认。")
        }

        val pitch = buildString {
            append("我看到 ").append(signal.sourceApp.ifBlank { signal.source.label })
                .append(" 发来「").append(title).append("」")
            if (deadline.isNotBlank()) append("，时间是 ").append(deadline)
            append("。")
            if (hasMatch) {
                append("你本地有《").append(context.attachmentMatch.matchedNames.first()).append("》，可以一起看。要我先帮你对照整理要点，还是只做个提醒？")
            } else {
                append("要我只做个提醒，还是先聊聊具体怎么安排？")
            }
        }

        val options = buildList {
            add(ProposalActionOption(
                label = "副屏整理要点",
                followUpPrompt = prompt,
                needsSecondaryDisplay = true,
                actionKind = ActionKind.OPEN_APP,
            ))
            add(ProposalActionOption(
                label = "仅写入日历提醒",
                followUpPrompt = "帮我把「$title」${if (deadline.isNotBlank()) "（$deadline）" else ""}写入日历提醒，先不要执行其他操作。",
                needsSecondaryDisplay = false,
                actionKind = ActionKind.OTHER,
            ))
            add(ProposalActionOption(
                label = "先聊聊再定",
                followUpPrompt = "关于「$title」，我想先和你确认几个细节，再决定怎么处理。",
                needsSecondaryDisplay = false,
                actionKind = ActionKind.OTHER,
            ))
        }

        val seed = buildString {
            append("背景信号：").append(summary).append("\n")
            if (context.attachmentMatch.hasMatch) append("命中课件：").append(context.attachmentMatch.matchedNames.joinToString("、")).append("\n")
            append("我的建议：").append(pitch).append("\n")
            append("可选做法：").append(options.joinToString("；") { it.label }).append("\n")
            append("安全边界：涉及发消息、支付、删除、提交时必须先问我确认。")
        }

        return InterpretedSignal(
            title = title,
            summary = summary,
            deadlineText = deadline,
            courseHint = course,
            levelHint = AutonomyLevel.L2_PROPOSE,
            recommendedPrompt = prompt,
            urgent = urgent,
            assistantPitch = pitch,
            suggestedOptions = options,
            priority = priority,
            conversationSeed = seed,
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
