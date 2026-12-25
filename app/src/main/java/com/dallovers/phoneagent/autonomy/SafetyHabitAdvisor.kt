package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import org.json.JSONObject
import java.io.File

/** One adaptive, owner-confirmable suggestion about an app's safety boundary. */
data class SafetyHabitSuggestion(
    val id: String,
    val ruleId: String,
    val appName: String,
    val kind: Kind,
    val reason: String,
    val actionLabel: String,
) {
    enum class Kind { RELAX_TO_SECONDARY, TIGHTEN_TO_ASK }
}

/**
 * Turns repeated ordinary allow/cancel choices into a gentle, one-tap suggestion.
 * High-risk red lines never enter [SafetyDecisionTracker], so they can never be
 * proposed for auto-relaxation. Ignored suggestions cool down for 7 days.
 */
class SafetyHabitAdvisor(
    private val tracker: SafetyDecisionTracker,
    private val storageFile: File? = null,
    private val ignoreCooldownDays: Int = 7,
) {
    private val cooldowns = linkedMapOf<String, Long>()

    init {
        load()
    }

    fun suggestions(
        profile: OwnerMemoryProfile,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<SafetyHabitSuggestion> {
        val out = mutableListOf<SafetyHabitSuggestion>()
        for (rule in profile.appRules) {
            val streaks = tracker.streaks(rule.appName)
            val relaxId = "${rule.id}|relax"
            if (streaks.consecutiveAllow >= ALLOW_THRESHOLD &&
                rule.policy != AppRulePolicy.ALLOW_SECONDARY &&
                !isInCooldown(relaxId, nowMillis)
            ) {
                out += SafetyHabitSuggestion(
                    id = relaxId,
                    ruleId = rule.id,
                    appName = rule.appName,
                    kind = SafetyHabitSuggestion.Kind.RELAX_TO_SECONDARY,
                    reason = "你已经连续 ${streaks.consecutiveAllow} 次放行「${rule.appName}」操作，要不要设为副屏自动执行？",
                    actionLabel = "设为副屏自动",
                )
            }
            val tightenId = "${rule.id}|tighten"
            if (streaks.consecutiveDeny >= DENY_THRESHOLD &&
                rule.policy != AppRulePolicy.ASK_BEFORE_ACTION &&
                !isInCooldown(tightenId, nowMillis)
            ) {
                out += SafetyHabitSuggestion(
                    id = tightenId,
                    ruleId = rule.id,
                    appName = rule.appName,
                    kind = SafetyHabitSuggestion.Kind.TIGHTEN_TO_ASK,
                    reason = "你已经连续 ${streaks.consecutiveDeny} 次取消「${rule.appName}」操作，要不要设为每次操作前先问你？",
                    actionLabel = "每次先问我",
                )
            }
        }
        return out.take(2)
    }

    fun apply(suggestion: SafetyHabitSuggestion, memoryStore: OwnerMemoryStore) {
        val policy = when (suggestion.kind) {
            SafetyHabitSuggestion.Kind.RELAX_TO_SECONDARY -> AppRulePolicy.ALLOW_SECONDARY
            SafetyHabitSuggestion.Kind.TIGHTEN_TO_ASK -> AppRulePolicy.ASK_BEFORE_ACTION
        }
        memoryStore.setAppRulePolicy(suggestion.ruleId, policy)
        dismiss(suggestion)
    }

    fun dismiss(suggestion: SafetyHabitSuggestion, nowMillis: Long = System.currentTimeMillis()) {
        cooldowns[suggestion.id] = nowMillis + ignoreCooldownDays.coerceAtLeast(1) * DAY_MS
        persist()
    }

    private fun isInCooldown(id: String, nowMillis: Long): Boolean =
        (cooldowns[id] ?: 0L) > nowMillis

    private fun load() {
        val file = storageFile ?: return
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return
            val obj = root.optJSONObject("cooldowns") ?: return
            obj.keys().forEach { key -> cooldowns[key] = obj.optLong(key) }
        }
    }

    private fun persist() {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("cooldowns", JSONObject().apply { cooldowns.forEach { (k, v) -> put(k, v) } })
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val ALLOW_THRESHOLD = 3
        const val DENY_THRESHOLD = 2
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
