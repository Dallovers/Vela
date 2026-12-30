package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.BackgroundTokenPolicy
import com.dallovers.phoneagent.proactive.ProactiveSignal
import org.json.JSONArray
import org.json.JSONObject

/**
 * LLM-first interpreter with a hard rule-based fallback.
 *
 * Any failure — missing client, timeout, thrown exception, blank output, malformed
 * JSON — returns the LocalRuleInterpreter result unchanged. The owner is never
 * left without a proposal just because the model misbehaved.
 */
class LlmSignalInterpreter(
    private val client: LlmTextClient?,
    private val fallback: SignalInterpreter = LocalRuleInterpreter,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    /** v0.6 0-Token policy: apps the owner follows closely. */
    private val focusPackages: () -> Set<String> = { BackgroundTokenPolicy.DEFAULT_FOCUS_PACKAGES },
    /** Optional cooldown probe from the hub; cooled-down signals never spend tokens. */
    private val inCooldown: (ProactiveSignal) -> Boolean = { false },
) : SignalInterpreter {

    override fun interpret(signal: ProactiveSignal, profile: OwnerMemoryProfile): InterpretedSignal =
        interpret(signal, profile, InterpretationContext())

    override fun interpret(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        context: InterpretationContext,
    ): InterpretedSignal {
        val base = fallback.interpret(signal, profile, context)
        if (client == null) return base
        // v0.6 local-first: ordinary background signals stay on the local template (0 tokens).
        val decision = BackgroundTokenPolicy.decideSignal(
            source = signal.source,
            sourceApp = signal.sourceApp,
            localUrgent = base.urgent || base.priority == ProposalPriority.URGENT ||
                BackgroundTokenPolicy.textLooksUrgent(signal.title + " " + signal.content),
            localPriority = base.priority,
            inCooldown = runCatching { inCooldown(signal) }.getOrDefault(false),
            focusPackages = runCatching { focusPackages() }.getOrDefault(BackgroundTokenPolicy.DEFAULT_FOCUS_PACKAGES),
        )
        if (decision !is BackgroundTokenPolicy.Decision.AllowModel) return base

        val raw = try {
            client.complete(buildPrompt(signal, profile, context, base), timeoutMs)
        } catch (t: Throwable) {
            return base
        }
        if (raw.isNullOrBlank()) return base

        val parsed = try {
            parse(raw)
        } catch (t: Throwable) {
            return base
        } ?: return base

        // Fill from model, but never let a blank model field erase a good local value.
        return base.copy(
            title = parsed.title.ifBlank { base.title },
            summary = parsed.summary.ifBlank { base.summary },
            deadlineText = parsed.deadlineText.ifBlank { base.deadlineText },
            courseHint = parsed.courseHint.ifBlank { base.courseHint },
            recommendedPrompt = parsed.recommendedPrompt.ifBlank { base.recommendedPrompt },
            assistantPitch = parsed.assistantPitch.ifBlank { base.assistantPitch },
            suggestedOptions = parsed.suggestedOptions.ifEmpty { base.suggestedOptions },
            priority = parsed.priority ?: base.priority,
            conversationSeed = parsed.conversationSeed.ifBlank { base.conversationSeed },
            urgent = parsed.urgent ?: base.urgent,
            levelHint = parsed.levelHint ?: base.levelHint,
        )
    }

    private fun buildPrompt(
        signal: ProactiveSignal,
        profile: OwnerMemoryProfile,
        context: InterpretationContext,
        base: InterpretedSignal,
    ): String {
        val attachments = context.attachmentMatch.matchedNames.joinToString("、")
        val recent = context.recentSignals.take(3).joinToString("\n") { "- ${it.title}: ${it.content.take(120)}" }
        return buildString {
            append("你是 Vela 私人助理，读懂手机信号后给用户一个克制、自然的建议。只输出一个 JSON 对象，不要输出多余文字。\n")
            append("JSON 字段：title, summary, deadlineText, courseHint, recommendedPrompt, assistantPitch, ")
            append("priority(URGENT|ACTIONABLE|DIGEST_ONLY|IGNORE), ")
            append("suggestedOptions(数组，每项 label/followUpPrompt/needsSecondaryDisplay/actionKind), ")
            append("conversationSeed, urgent(true/false)。\n")
            append("assistantPitch 要一句话说清「我看到什么 + 建议做什么」，像私人助理，不要机械模板。\n")
            append("本机关键词抽取结果（供参考，可修正）：标题=${base.title}；截止=${base.deadlineText}；课程=${base.courseHint}\n")
            append("主人课程：${profile.courses.joinToString("、")}\n")
            append("信号来源：${signal.sourceApp}（${signal.source.label}）\n标题：${signal.title}\n内容：${signal.content.take(800)}\n")
            if (attachments.isNotBlank()) append("命中本地课件：$attachments\n")
            if (recent.isNotBlank()) append("近期相关信号：\n$recent\n")
            append("涉及发消息、支付、删除、提交时必须先问用户确认，不得直接执行。\n")
        }
    }

    /** Strict parse; strips optional ```json fences and backfills missing fields from local rules. */
    private fun parse(raw: String): Parsed? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val root = JSONObject(cleaned)
        val options: JSONArray? = root.optJSONArray("suggestedOptions")

        val parsedOptions = buildList {
            if (options == null) return@buildList
            for (i in 0 until options.length()) {
                val o = options.optJSONObject(i) ?: continue
                val label = o.optString("label").trim()
                if (label.isEmpty()) continue
                add(ProposalActionOption(
                    label = label,
                    followUpPrompt = o.optString("followUpPrompt").trim().ifEmpty { label },
                    needsSecondaryDisplay = o.optBoolean("needsSecondaryDisplay", false),
                    actionKind = ActionKind.fromWire(o.optString("actionKind")),
                ))
            }
        }

        val priorityRaw = root.optString("priority")
        val levelRaw = root.optString("levelHint")
        return Parsed(
            title = root.optString("title"),
            summary = root.optString("summary"),
            deadlineText = root.optString("deadlineText"),
            courseHint = root.optString("courseHint"),
            recommendedPrompt = root.optString("recommendedPrompt"),
            assistantPitch = root.optString("assistantPitch"),
            suggestedOptions = parsedOptions,
            priority = if (priorityRaw.isBlank()) null else ProposalPriority.fromWire(priorityRaw),
            conversationSeed = root.optString("conversationSeed"),
            urgent = if (root.has("urgent")) root.optBoolean("urgent") else null,
            levelHint = if (levelRaw.isBlank()) null else runCatching { AutonomyLevel.fromWire(levelRaw) }.getOrNull(),
        )
    }

    private data class Parsed(
        val title: String,
        val summary: String,
        val deadlineText: String,
        val courseHint: String,
        val recommendedPrompt: String,
        val assistantPitch: String,
        val suggestedOptions: List<ProposalActionOption>,
        val priority: ProposalPriority?,
        val conversationSeed: String,
        val urgent: Boolean?,
        val levelHint: AutonomyLevel?,
    )

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 7_000L
    }
}
