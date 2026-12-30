package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.json.JSONArray
import org.json.JSONObject

/** Everything extracted from one natural conversation turn. */
data class MemoryExtraction(
    val candidates: List<MemoryCandidate> = emptyList(),
    val shortTermMemories: List<ShortTermMemoryItem> = emptyList(),
)

/**
 * LLM-first memory extractor with a hard rule-based fallback.
 *
 * Handles natural phrasing, updates to an existing nickname/quiet-hours, and
 * short-term "what I'm busy with" facts that expire. Any failure (no client,
 * timeout via LlmTextClient returning null, exception, blank output, bad JSON)
 * falls back to MemoryAutoLearner + a small set of short-term regexes.
 */
class LlmMemoryLearner(
    private val client: LlmTextClient?,
    private val fallback: MemoryAutoLearner = MemoryAutoLearner(),
    private val timeoutMs: Long = 5_000L,
) {
    fun extract(userMessage: String, profile: OwnerMemoryProfile, nowMillis: Long = System.currentTimeMillis()): MemoryExtraction {
        val base = fallbackExtract(userMessage, profile, nowMillis)
        if (client == null || userMessage.isBlank()) return base

        val raw = try {
            client.complete(buildPrompt(userMessage, profile, nowMillis), timeoutMs)
        } catch (t: Throwable) {
            return base
        }
        if (raw.isNullOrBlank()) return base

        val parsed = try {
            parse(raw, nowMillis)
        } catch (t: Throwable) {
            return base
        }
        if (parsed.candidates.isEmpty() && parsed.shortTermMemories.isEmpty()) return base

        // Model output wins; fall back item-by-item only when the model produced nothing in a category.
        return MemoryExtraction(
            candidates = if (parsed.candidates.isNotEmpty()) parsed.candidates else base.candidates,
            shortTermMemories = if (parsed.shortTermMemories.isNotEmpty()) parsed.shortTermMemories else base.shortTermMemories,
        )
    }

    private fun fallbackExtract(userMessage: String, profile: OwnerMemoryProfile, nowMillis: Long): MemoryExtraction {
        val candidates = fallback.extract(userMessage).toMutableList()
        val shortTerm = mutableListOf<ShortTermMemoryItem>()

        // "别叫我X了，改叫Y" / "以后叫我Y" — update existing nickname.
        // Prefer an explicit new-name pattern anywhere in the message; only fall back
        // to the "别叫我X" pattern when no replacement phrase exists.
        val newName = NEW_NICKNAME.find(userMessage)?.groupValues?.get(1)
        val oldStyle = if (newName.isNullOrBlank()) UPDATE_NICKNAME.find(userMessage)?.groupValues?.get(1) else null
        (newName ?: oldStyle)?.let { raw ->
            val value = raw.trim().take(20)
            if (value.isNotEmpty()) {
                candidates.removeIf { it.field == MemoryField.IDENTITY_NOTE }
                candidates += MemoryCandidate(
                    field = MemoryField.IDENTITY_NOTE,
                    proposedValue = value,
                    reason = "你要求改称呼",
                    confidence = 0.9f,
                    isUpdate = true,
                )
            }
        }

        SHORT_TERM.find(userMessage)?.let { m ->
            val content = m.groupValues[1].trim().take(120)
            if (content.isNotEmpty()) {
                val topic = m.groupValues[2].trim().ifBlank { "近况" }
                shortTerm += ShortTermMemoryItem(
                    content = content,
                    topic = topic,
                    createdAt = nowMillis,
                    expiresAt = nowMillis + DEFAULT_TTL,
                    source = MemorySource.CHAT,
                )
            }
        }
        return MemoryExtraction(candidates, shortTerm)
    }

    private fun buildPrompt(userMessage: String, profile: OwnerMemoryProfile, nowMillis: Long): String = buildString {
        append("你是 Vela 私人助理的记忆抽取器。从用户这句话里抽取可长期记住的偏好/身份/课程/作息/禁用习惯，以及短期近况。只输出 JSON。\n")
        append("JSON 结构：\n")
        append("{\n")
        append("  \"candidates\": [ {\"field\":\"IDENTITY_NOTE|COURSE|QUIET_HOURS|HABIT_RULE|APP_RULE\",\"proposedValue\":\"...\",\"reason\":\"...\",\"confidence\":0.9,\"isUpdate\":false,\"actionText\":\"\",\"appRulePolicy\":\"ASK_BEFORE_ACTION|BLOCK_AUTO\"} ],\n")
        append("  \"shortTerm\": [ {\"content\":\"...\",\"topic\":\"...\",\"ttlDays\":7} ]\n")
        append("}\n")
        append("规则：\n")
        append("- 「别叫我X了改叫Y」「以后叫Y」→ isUpdate=true 的 IDENTITY_NOTE，proposedValue=Y。\n")
        append("- 作息如「晚上10点半后别弹提醒」→ QUIET_HOURS，proposedValue=\"22:00 - 07:30\"。\n")
        append("- 「下周二考高数」「这周赶攀登杯计划书」这类有时效的事 → shortTerm，ttlDays 默认 7。\n")
        append("- 屏蔽某 App 通知 → APP_RULE，appRulePolicy=BLOCK_AUTO。\n")
        append("- 没有可记的就输出空数组，不要编造。\n")
        append("当前称呼：${profile.identityNote.ifBlank { "（未设置）" }}；当前免打扰：${profile.quietHours}\n")
        append("当前时间毫秒：$nowMillis\n")
        append("用户说：$userMessage\n")
    }

    private fun parse(raw: String, nowMillis: Long): MemoryExtraction {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val root = JSONObject(cleaned)
        val candidates = buildList {
            val arr: JSONArray? = root.optJSONArray("candidates")
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val field = runCatching { MemoryField.valueOf(o.optString("field").trim()) }.getOrNull() ?: continue
                val value = o.optString("proposedValue").trim()
                if (value.isEmpty()) continue
                add(MemoryCandidate(
                    field = field,
                    proposedValue = value,
                    reason = o.optString("reason").ifBlank { "从对话中识别" },
                    confidence = o.optDouble("confidence", 0.8).toFloat().coerceIn(0f, 1f),
                    actionText = o.optString("actionText"),
                    appRulePolicy = runCatching { AppRulePolicy.valueOf(o.optString("appRulePolicy")) }
                        .getOrDefault(AppRulePolicy.ASK_BEFORE_ACTION),
                    isUpdate = o.optBoolean("isUpdate", false),
                ))
            }
        }
        val shortTerm = buildList {
            val arr: JSONArray? = root.optJSONArray("shortTerm")
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val content = o.optString("content").trim()
                if (content.isEmpty()) continue
                val ttlDays = o.optInt("ttlDays", DEFAULT_TTL_DAYS).coerceIn(1, 90)
                add(ShortTermMemoryItem(
                    content = content,
                    topic = o.optString("topic"),
                    createdAt = nowMillis,
                    expiresAt = nowMillis + ttlDays * DAY_MS,
                    source = MemorySource.CHAT,
                ))
            }
        }
        return MemoryExtraction(candidates, shortTerm)
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val DEFAULT_TTL_DAYS = 7
        val DEFAULT_TTL = DEFAULT_TTL_DAYS * DAY_MS
        // Fallback short-term regex for "这周在赶X" / "下周二考X".
        val SHORT_TERM = Regex("""(这周|下周|最近|这几天|今天|明天)(?:在|要|准备|正在)?\s*(.{2,60})""")
        // Prefer the NEW name after 改叫/以后叫; only fall back to 别叫我X if no explicit replacement.
        val NEW_NICKNAME = Regex("""(?:改叫|以后叫我|以后叫|新名字叫)\s*([\u4e00-\u9fa5A-Za-z0-9]{1,8})""")
        val UPDATE_NICKNAME = Regex("""别叫我\s*([\u4e00-\u9fa5A-Za-z0-9]{1,8})""")
    }
}
