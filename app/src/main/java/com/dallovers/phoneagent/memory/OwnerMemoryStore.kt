package com.dallovers.phoneagent.memory

import com.dallovers.phoneagent.secondary.ExecutionChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** DSH-aligned safety confirmation policy for autonomous phone execution. */
enum class ApprovalPolicyMode(val wireName: String, val title: String, val subtitle: String) {
    ALWAYS_ASK(
        wireName = "always_ask",
        title = "每次动作前询问",
        subtitle = "最稳妥，适合刚上手或第一次用的应用",
    ),
    AUTO_SAFE_ASK_HIGH_RISK(
        wireName = "auto_safe",
        title = "常规自动，高危必须确认",
        subtitle = "发消息、付款、删除和提交表单前一定会先问你（推荐）",
    ),
    WHITELIST_SECONDARY_ONLY(
        wireName = "whitelist_secondary",
        title = "只让允许的应用在后台悄悄执行",
        subtitle = "只在允许名单里、且后台副屏就绪时自动运行，不打扰你当前屏幕",
    );

    companion object {
        fun fromWire(value: String?): ApprovalPolicyMode =
            entries.firstOrNull { it.wireName == value } ?: AUTO_SAFE_ASK_HIGH_RISK
    }
}

enum class AppRulePolicy(val wireName: String, val label: String) {
    ALLOW_SECONDARY("allow_secondary", "允许后台执行"),
    ASK_BEFORE_ACTION("ask", "操作前先问"),
    BLOCK_AUTO("block", "不允许自动");

    companion object {
        fun fromWire(value: String?): AppRulePolicy =
            entries.firstOrNull { it.wireName == value } ?: ASK_BEFORE_ACTION
    }
}

data class AppSafetyRule(
    val id: String = UUID.randomUUID().toString(),
    val appName: String,
    val packageHint: String = "",
    val policy: AppRulePolicy = AppRulePolicy.ASK_BEFORE_ACTION,
)

data class OwnerHabitRule(
    val id: String = UUID.randomUUID().toString(),
    val triggerText: String,
    val actionText: String,
    val enabled: Boolean = true,
)

/** Shared contract owned by Member C (Owner Memory & Autonomy Brain). */
data class OwnerMemoryProfile(
    val identityNote: String = "",
    val courses: List<String> = emptyList(),
    val defaultStudyFolder: String = "Documents/Vela",
    val quietHours: String = "23:00 - 07:30",
    val quietDuringFullscreen: Boolean = true,
    val nightIdleMaintenance: Boolean = false,
    val preferredChannel: ExecutionChannel = ExecutionChannel.MAIN_SCREEN,
    val approvalMode: ApprovalPolicyMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK,
    val appRules: List<AppSafetyRule> = defaultAppRules(),
    val habitRules: List<OwnerHabitRule> = emptyList(),
) {
    /** Compact, user-controlled summary safe to inject into model context when non-blank. */
    fun toPromptSummary(): String {
        val lines = mutableListOf<String>()
        if (identityNote.isNotBlank()) lines += "主人信息：$identityNote"
        if (courses.isNotEmpty()) lines += "关注课程/主题：${courses.joinToString("、")}"
        if (defaultStudyFolder.isNotBlank()) lines += "默认学习资料目录：$defaultStudyFolder"
        val activeHabits = habitRules.filter { it.enabled }
        if (activeHabits.isNotEmpty()) {
            lines += "主人偏好习惯：" + activeHabits.joinToString("；") { "${it.triggerText} -> ${it.actionText}" }
        }
        return lines.joinToString("\n")
    }

    companion object {
        fun defaultAppRules(): List<AppSafetyRule> = listOf(
            AppSafetyRule(id = "app-chaoxing", appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY),
            AppSafetyRule(id = "app-calculator", appName = "计算器", packageHint = "com.coloros.calculator", policy = AppRulePolicy.ALLOW_SECONDARY),
            AppSafetyRule(id = "app-wechat", appName = "微信", packageHint = "com.tencent.mm", policy = AppRulePolicy.ASK_BEFORE_ACTION),
            AppSafetyRule(id = "app-alipay", appName = "支付宝 / 银行支付类", packageHint = "payment", policy = AppRulePolicy.BLOCK_AUTO),
        )
    }
}

class OwnerMemoryStore(private val storageFile: File) {
    private val _profile = MutableStateFlow(load())
    val profile: StateFlow<OwnerMemoryProfile> = _profile.asStateFlow()

    @Synchronized
    fun updateBasicProfile(identityNote: String, coursesCsv: String, defaultStudyFolder: String) {
        val courses = coursesCsv
            .split(',', '，', '、', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(20)
        update {
            it.copy(
                identityNote = identityNote.trim().take(200),
                courses = courses,
                defaultStudyFolder = defaultStudyFolder.trim().take(120),
            )
        }
    }

    @Synchronized
    fun updateQuietPreferences(quietHours: String, quietDuringFullscreen: Boolean, nightIdleMaintenance: Boolean) {
        update {
            it.copy(
                quietHours = quietHours.trim().take(40),
                quietDuringFullscreen = quietDuringFullscreen,
                nightIdleMaintenance = nightIdleMaintenance,
            )
        }
    }

    @Synchronized
    fun setPreferredChannel(channel: ExecutionChannel) {
        update { it.copy(preferredChannel = channel) }
    }

    @Synchronized
    fun setApprovalMode(mode: ApprovalPolicyMode) {
        update { it.copy(approvalMode = mode) }
    }

    @Synchronized
    fun cycleAppRulePolicy(ruleId: String) {
        update { current ->
            val order = AppRulePolicy.entries
            val updated = current.appRules.map { rule ->
                if (rule.id == ruleId) {
                    val next = order[(order.indexOf(rule.policy) + 1) % order.size]
                    rule.copy(policy = next)
                } else rule
            }
            current.copy(appRules = updated)
        }
    }

    @Synchronized
    fun setAppRulePolicy(ruleId: String, policy: AppRulePolicy) {
        update { current ->
            current.copy(appRules = current.appRules.map { if (it.id == ruleId) it.copy(policy = policy) else it })
        }
    }

    @Synchronized
    fun replaceFromBackup(backup: OwnerMemoryProfile) {
        update { backup }
    }

    @Synchronized
    fun addAppRule(appName: String, packageHint: String, policy: AppRulePolicy) {
        val cleanName = appName.trim().take(40)
        if (cleanName.isEmpty()) return
        update { current ->
            val next = (current.appRules + AppSafetyRule(appName = cleanName, packageHint = packageHint.trim().take(80), policy = policy)).take(40)
            current.copy(appRules = next)
        }
    }

    @Synchronized
    fun removeAppRule(ruleId: String) {
        update { current -> current.copy(appRules = current.appRules.filterNot { it.id == ruleId }) }
    }

    @Synchronized
    fun addHabitRule(triggerText: String, actionText: String) {
        val t = triggerText.trim().take(80)
        val a = actionText.trim().take(120)
        if (t.isEmpty() || a.isEmpty()) return
        update { current ->
            val next = (listOf(OwnerHabitRule(triggerText = t, actionText = a)) + current.habitRules).take(30)
            current.copy(habitRules = next)
        }
    }

    @Synchronized
    fun toggleHabitRule(ruleId: String, enabled: Boolean) {
        update { current ->
            current.copy(habitRules = current.habitRules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it })
        }
    }

    @Synchronized
    fun removeHabitRule(ruleId: String) {
        update { current -> current.copy(habitRules = current.habitRules.filterNot { it.id == ruleId }) }
    }

    private fun update(transform: (OwnerMemoryProfile) -> OwnerMemoryProfile) {
        val next = transform(_profile.value)
        _profile.value = next
        persist(next)
    }

    private fun load(): OwnerMemoryProfile {
        if (!storageFile.isFile) return OwnerMemoryProfile()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val courses = buildList {
                val arr = root.optJSONArray("courses")
                if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
            }
            val appRules = buildList {
                val arr = root.optJSONArray("appRules")
                if (arr != null) for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        AppSafetyRule(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            appName = o.optString("appName"),
                            packageHint = o.optString("packageHint"),
                            policy = AppRulePolicy.fromWire(o.optString("policy")),
                        )
                    )
                }
            }.ifEmpty { OwnerMemoryProfile.defaultAppRules() }
            val habitRules = buildList {
                val arr = root.optJSONArray("habitRules")
                if (arr != null) for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        OwnerHabitRule(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            triggerText = o.optString("triggerText"),
                            actionText = o.optString("actionText"),
                            enabled = o.optBoolean("enabled", true),
                        )
                    )
                }
            }
            OwnerMemoryProfile(
                identityNote = root.optString("identityNote"),
                courses = courses,
                defaultStudyFolder = root.optString("defaultStudyFolder", "Documents/Vela"),
                quietHours = root.optString("quietHours", "23:00 - 07:30"),
                quietDuringFullscreen = root.optBoolean("quietDuringFullscreen", true),
                nightIdleMaintenance = root.optBoolean("nightIdleMaintenance", false),
                preferredChannel = ExecutionChannel.fromWire(root.optString("preferredChannel")),
                approvalMode = ApprovalPolicyMode.fromWire(root.optString("approvalMode")),
                appRules = appRules,
                habitRules = habitRules,
            )
        }.getOrElse { OwnerMemoryProfile() }
    }

    private fun persist(profile: OwnerMemoryProfile) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("identityNote", profile.identityNote)
                put("courses", JSONArray(profile.courses))
                put("defaultStudyFolder", profile.defaultStudyFolder)
                put("quietHours", profile.quietHours)
                put("quietDuringFullscreen", profile.quietDuringFullscreen)
                put("nightIdleMaintenance", profile.nightIdleMaintenance)
                put("preferredChannel", profile.preferredChannel.wireName)
                put("approvalMode", profile.approvalMode.wireName)
                put("appRules", JSONArray().apply {
                    profile.appRules.forEach { r ->
                        put(JSONObject().apply {
                            put("id", r.id)
                            put("appName", r.appName)
                            put("packageHint", r.packageHint)
                            put("policy", r.policy.wireName)
                        })
                    }
                })
                put("habitRules", JSONArray().apply {
                    profile.habitRules.forEach { h ->
                        put(JSONObject().apply {
                            put("id", h.id)
                            put("triggerText", h.triggerText)
                            put("actionText", h.actionText)
                            put("enabled", h.enabled)
                        })
                    }
                })
            }
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
