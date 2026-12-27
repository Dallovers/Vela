package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.proactive.WhitelistApp
import org.json.JSONObject
import java.io.File

/** Result of an owner attempt to change an app's access level. */
sealed class AppAccessSetResult {
    data class Accepted(
        val level: AppAccessLevel,
        val message: String,
        val clamped: Boolean = false,
    ) : AppAccessSetResult()

    data class Rejected(val reason: String) : AppAccessSetResult()
}

data class AppAccessPolicySnapshot(
    val globalMode: GlobalAutonomyMode = GlobalAutonomyMode.DEFAULT,
    val levels: Map<String, AppAccessLevel> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val migratedFromLegacy: Boolean = false,
    val globalModeExplicit: Boolean = false,
)

/**
 * Persists only the 4-level per-app overrides, friendly labels and the 3-level
 * global mode. Every write is clamped by [AppAccessPolicyEngine] so WeChat and
 * payment/banking apps can never be escalated to automation.
 */
class AppAccessPolicyStore(private val storageFile: File) {
    fun snapshot(): AppAccessPolicySnapshot {
        if (!storageFile.isFile) return AppAccessPolicySnapshot()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return AppAccessPolicySnapshot()
            val levels = mutableMapOf<String, AppAccessLevel>()
            val labels = mutableMapOf<String, String>()
            val rawLevels = root.optJSONObject("levels")
            val rawLabels = root.optJSONObject("labels")
            if (rawLevels != null) {
                for (key in rawLevels.keys()) {
                    val clean = key.trim().take(120)
                    if (clean.isEmpty()) continue
                    val level = AppAccessLevel.fromWire(rawLevels.optString(key))
                    levels[clean] = AppAccessPolicyEngine.clampLevelFor(clean, level).first
                    val label = rawLabels?.optString(key).orEmpty().trim().take(60)
                    if (label.isNotEmpty()) labels[clean] = label
                }
            }
            AppAccessPolicySnapshot(
                globalMode = GlobalAutonomyMode.fromWire(root.optString("globalMode")),
                levels = levels,
                labels = labels,
                migratedFromLegacy = root.optBoolean("migratedFromLegacy", false),
                globalModeExplicit = root.optBoolean("globalModeExplicit", false),
            )
        }.getOrDefault(AppAccessPolicySnapshot())
    }

    fun levelFor(packageName: String): AppAccessLevel =
        snapshot().levels[packageName.trim()] ?: AppAccessPolicyEngine.defaultLevelFor(packageName)

    fun labelFor(identifier: String): String = snapshot().labels[identifier.trim()].orEmpty()

    fun setGlobalMode(mode: GlobalAutonomyMode) {
        val current = snapshot()
        persist(current.copy(globalMode = mode, globalModeExplicit = true))
    }

    /** Fail-closed: shield-protected apps are clamped rather than escalated. */
    fun setLevel(identifier: String, requested: AppAccessLevel, label: String = ""): AppAccessSetResult {
        val key = identifier.trim().take(120)
        if (key.isEmpty()) return AppAccessSetResult.Rejected("还没选好要设置的应用")
        val (effective, clamped) = AppAccessPolicyEngine.clampLevelFor(key, requested)
        val message = when {
            AppAccessPolicyEngine.isWeChatIdentifier(key) ->
                "为保护你的微信账号安全，这里固定只留意消息，不会自动打开或操作。"
            clamped ->
                "涉及资金安全，这里固定禁止自动操作，请亲自处理。"
            else -> "已经按你的选择保存好了。"
        }
        val current = snapshot()
        val labels = current.labels.toMutableMap()
        if (label.trim().isNotEmpty()) labels[key] = label.trim().take(60)
        persist(current.copy(levels = current.levels + (key to effective), labels = labels))
        return AppAccessSetResult.Accepted(effective, message, clamped)
    }

    /** Removes a saved override; shield defaults still apply. */
    fun removeLevel(identifier: String): Boolean {
        val key = identifier.trim()
        val current = snapshot()
        if (!current.levels.containsKey(key)) return false
        persist(current.copy(levels = current.levels - key, labels = current.labels - key))
        return true
    }

    /**
     * Lossless one-time migration from the old notification whitelist + app rules
     * + approval mode. Existing explicit levels are never overwritten.
     * @return number of newly migrated app entries.
     */
    fun migrateFromLegacy(
        notificationWhitelist: List<WhitelistApp> = emptyList(),
        appRules: List<AppSafetyRule> = emptyList(),
        approvalMode: ApprovalPolicyMode? = null,
    ): Int {
        val current = snapshot()
        var migrated = 0
        val levels = current.levels.toMutableMap()
        val labels = current.labels.toMutableMap()
        val fromWhitelist = mutableSetOf<String>()

        fun putFromWhitelist(key: String, candidate: AppAccessLevel, label: String) {
            val clean = key.trim().take(120)
            if (clean.isEmpty() || levels.containsKey(clean)) return
            levels[clean] = AppAccessPolicyEngine.clampLevelFor(clean, candidate).first
            if (label.trim().isNotEmpty()) labels[clean] = label.trim().take(60)
            fromWhitelist.add(clean)
            migrated++
        }

        fun putFromRule(key: String, candidate: AppAccessLevel, label: String) {
            val clean = key.trim().take(120)
            if (clean.isEmpty()) return
            // Explicit owner settings always win; whitelist-derived defaults may be refined by rules.
            if (levels.containsKey(clean) && clean !in fromWhitelist) return
            levels[clean] = AppAccessPolicyEngine.clampLevelFor(clean, candidate).first
            if (label.trim().isNotEmpty()) labels[clean] = label.trim().take(60)
            if (clean !in fromWhitelist) migrated++
        }

        // Notification listener whitelist => passive observation only.
        notificationWhitelist.forEach { app ->
            putFromWhitelist(app.packageName, AppAccessLevel.NOTIFY_ONLY, app.displayName)
        }

        // App safety rules override whitelist defaults.
        appRules.forEach { rule ->
            val key = rule.packageHint.takeIf { it.contains(".") || it == "payment" }
                ?: rule.appName
            val candidate = when (rule.policy) {
                AppRulePolicy.ALLOW_SECONDARY -> AppAccessLevel.UNLIMITED
                AppRulePolicy.ASK_BEFORE_ACTION -> AppAccessLevel.ASK_BEFORE_ACTION
                AppRulePolicy.BLOCK_AUTO ->
                    if (AppAccessPolicyEngine.isWeChatIdentifier(key) || rule.appName.contains("微信")) {
                        AppAccessLevel.NOTIFY_ONLY
                    } else {
                        AppAccessLevel.FORBIDDEN
                    }
            }
            putFromRule(key, candidate, rule.appName)
        }

        val migratedMode = current.migratedFromLegacy || migrated > 0
        val globalMode = if (current.migratedFromLegacy || current.globalModeExplicit) {
            current.globalMode
        } else {
            when (approvalMode) {
                ApprovalPolicyMode.ALWAYS_ASK -> GlobalAutonomyMode.STRICT
                else -> GlobalAutonomyMode.DEFAULT
            }
        }
        persist(AppAccessPolicySnapshot(globalMode, levels, labels, migratedMode, current.globalModeExplicit))
        return migrated
    }

    fun clear() {
        runCatching { if (storageFile.isFile) storageFile.delete() }
    }

    private fun persist(snapshot: AppAccessPolicySnapshot) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("globalMode", snapshot.globalMode.wireName)
                put("migratedFromLegacy", snapshot.migratedFromLegacy)
                put("globalModeExplicit", snapshot.globalModeExplicit)
                put("levels", JSONObject().apply {
                    snapshot.levels.forEach { (key, level) -> put(key, level.wireName) }
                })
                put("labels", JSONObject().apply {
                    snapshot.labels.forEach { (key, label) -> put(key, label) }
                })
            }
            val text = root.toString()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}
