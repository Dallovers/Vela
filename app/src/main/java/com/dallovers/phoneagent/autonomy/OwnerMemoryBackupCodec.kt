package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerHabitRule
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.secondary.ExecutionChannel
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Validated, whitelist-only snapshot of the owner's local memory. */
data class MemoryBackupPayload(
    val profile: OwnerMemoryProfile,
    val shortTermMemories: List<ShortTermMemoryItem>,
)

sealed class BackupResult {
    data class Success(val payload: MemoryBackupPayload) : BackupResult()
    data class Invalid(val reason: String) : BackupResult()
}

/**
 * Local JSON export / import for owner memory. Only explicitly whitelisted
 * profile fields and non-expired short-term items are written: no chat history,
 * no API keys, no raw notification bodies, no device logs.
 */
object OwnerMemoryBackupCodec {
    const val SCHEMA_VERSION = 1
    private const val KIND = "vela_owner_memory_backup"

    fun export(
        profile: OwnerMemoryProfile,
        shortTermMemories: List<ShortTermMemoryItem>,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject().apply {
            put("kind", KIND)
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", nowMillis)
            put("profile", JSONObject().apply {
                put("identityNote", profile.identityNote.take(200))
                put("courses", JSONArray(profile.courses.take(20)))
                put("defaultStudyFolder", profile.defaultStudyFolder.take(120))
                put("quietHours", profile.quietHours.take(40))
                put("quietDuringFullscreen", profile.quietDuringFullscreen)
                put("nightIdleMaintenance", profile.nightIdleMaintenance)
                put("preferredChannel", profile.preferredChannel.wireName)
                put("approvalMode", profile.approvalMode.wireName)
                put("appRules", JSONArray().apply {
                    profile.appRules.take(40).forEach { rule ->
                        put(JSONObject()
                            .put("appName", rule.appName.take(40))
                            .put("packageHint", rule.packageHint.take(80))
                            .put("policy", rule.policy.wireName))
                    }
                })
                put("habitRules", JSONArray().apply {
                    profile.habitRules.take(30).forEach { habit ->
                        put(JSONObject()
                            .put("triggerText", habit.triggerText.take(80))
                            .put("actionText", habit.actionText.take(120))
                            .put("enabled", habit.enabled))
                    }
                })
            })
            put("shortTerm", JSONArray().apply {
                shortTermMemories.filter { !it.isExpired(nowMillis) }.take(20).forEach { item ->
                    put(JSONObject()
                        .put("content", item.content.take(160))
                        .put("topic", item.topic.take(40))
                        .put("createdAt", item.createdAt)
                        .put("expiresAt", item.expiresAt)
                        .put("source", MemorySource.display(item.source)))
                }
            })
        }
        return root.toString(2)
    }

    fun parse(json: String): BackupResult {
        if (json.isBlank()) return BackupResult.Invalid("备份内容为空，没有改动本机记忆")
        val root = runCatching { JSONObject(json) }.getOrElse {
            return BackupResult.Invalid("备份格式不对，没有改动本机记忆")
        }
        if (root.optString("kind") != KIND) {
            return BackupResult.Invalid("这不是 Vela 记忆备份，没有改动本机记忆")
        }
        val version = runCatching { root.optInt("schemaVersion", -1) }.getOrDefault(-1)
        if (version != SCHEMA_VERSION) {
            return BackupResult.Invalid("备份版本不兼容，没有改动本机记忆")
        }
        val p = root.optJSONObject("profile") ?: return BackupResult.Invalid("备份里缺少你的资料，没有改动本机记忆")
        val courses = buildList {
            val arr = p.optJSONArray("courses") ?: JSONArray()
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.take(20)?.let(::add)
        }.distinct().take(20)
        val appRules = buildList {
            val arr = p.optJSONArray("appRules") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("appName").take(40)
                if (name.isBlank()) continue
                add(AppSafetyRule(
                    id = UUID.randomUUID().toString(),
                    appName = name,
                    packageHint = o.optString("packageHint").take(80),
                    policy = AppRulePolicy.fromWire(o.optString("policy")),
                ))
            }
        }.ifEmpty { OwnerMemoryProfile.defaultAppRules() }
        val habitRules = buildList {
            val arr = p.optJSONArray("habitRules") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val trigger = o.optString("triggerText").take(80)
                val action = o.optString("actionText").take(120)
                if (trigger.isBlank() || action.isBlank()) continue
                add(OwnerHabitRule(
                    id = UUID.randomUUID().toString(),
                    triggerText = trigger,
                    actionText = action,
                    enabled = o.optBoolean("enabled", true),
                ))
            }
        }.take(30)
        val profile = OwnerMemoryProfile(
            identityNote = p.optString("identityNote").take(200),
            courses = courses,
            defaultStudyFolder = p.optString("defaultStudyFolder", "Documents/Vela").take(120),
            quietHours = p.optString("quietHours", "23:00 - 07:30").take(40),
            quietDuringFullscreen = p.optBoolean("quietDuringFullscreen", true),
            nightIdleMaintenance = p.optBoolean("nightIdleMaintenance", false),
            preferredChannel = ExecutionChannel.fromWire(p.optString("preferredChannel")),
            approvalMode = ApprovalPolicyMode.fromWire(p.optString("approvalMode")),
            appRules = appRules,
            habitRules = habitRules,
        )
        val shortTerm = buildList {
            val arr = root.optJSONArray("shortTerm") ?: JSONArray()
            val now = System.currentTimeMillis()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val content = o.optString("content").take(160)
                if (content.isBlank()) continue
                val expires = o.optLong("expiresAt", 0L)
                if (expires in 1 until now) continue
                add(ShortTermMemoryItem(
                    content = content,
                    topic = o.optString("topic").take(40),
                    createdAt = o.optLong("createdAt", now),
                    expiresAt = expires,
                    source = MemorySource.display(o.optString("source")),
                ))
            }
        }.distinctBy { it.content }.take(20)
        return BackupResult.Success(MemoryBackupPayload(profile, shortTerm))
    }
}
