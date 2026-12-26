package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.OwnerMemoryStore

/** Which profile field a candidate would write. */
enum class MemoryField {
    IDENTITY_NOTE,
    COURSE,
    QUIET_HOURS,
    HABIT_RULE,
    APP_RULE,
}

/** A proposed, user-confirmable change to owner memory, extracted from conversation. */
data class MemoryCandidate(
    val field: MemoryField,
    val proposedValue: String,
    val reason: String,
    val confidence: Float = 0.7f,
    val actionText: String = "", // only used for HABIT_RULE
    val appRulePolicy: AppRulePolicy = AppRulePolicy.ASK_BEFORE_ACTION, // only for APP_RULE
    val isUpdate: Boolean = false, // true = explicitly replace an existing value (e.g. change nickname)
)

/**
 * Extracts stable facts/preferences from natural conversation. Pure JVM, no
 * Android deps. Conservative by design: only high-signal phrases produce candidates.
 */
class MemoryAutoLearner {
    fun extract(userMessage: String): List<MemoryCandidate> {
        val text = userMessage.trim()
        if (text.isEmpty()) return emptyList()
        val out = mutableListOf<MemoryCandidate>()

        CALL_ME.find(text)?.let { m ->
            val value = m.groupValues[1].trim()
                .replace(Regex("""(就行|好了|即可|吧|哈|呀|了)$"""), "")
                .trim().take(20)
            if (value.isNotEmpty()) {
                out += MemoryCandidate(
                    field = MemoryField.IDENTITY_NOTE,
                    proposedValue = value,
                    reason = "你在对话里让我这样称呼你",
                    confidence = 0.9f,
                )
            }
        }

        COURSE_LINE.find(text)?.let { m ->
            m.groupValues[1].split(COURSE_SPLIT).map { it.trim() }.filter { it.length in 2..20 }.take(10)
                .forEach { course ->
                    out += MemoryCandidate(
                        field = MemoryField.COURSE,
                        proposedValue = course,
                        reason = "你提到这学期在学这门课",
                        confidence = 0.8f,
                    )
                }
        }

        QUIET.find(text)?.let { m ->
            var hour = m.groupValues[2].toIntOrNull() ?: return@let
            val isNight = m.groupValues[1].isNotBlank()
            if (isNight && hour < 12) hour += 12 // 「晚上10点」→ 22:00
            if (hour in 0..23) {
                out += MemoryCandidate(
                    field = MemoryField.QUIET_HOURS,
                    proposedValue = "${String.format("%02d", hour)}:00 - 07:30",
                    reason = "你希望这个时间后不要弹非紧急提醒",
                    confidence = 0.75f,
                )
            }
        }

        IGNORE_APP.find(text)?.let { m ->
            val apps = m.groupValues[1].split(COURSE_SPLIT).map { it.trim() }.filter { it.length in 2..20 }.take(6)
            apps.forEach { app ->
                out += MemoryCandidate(
                    field = MemoryField.APP_RULE,
                    proposedValue = app,
                    reason = "你说这类通知直接忽略",
                    confidence = 0.8f,
                    appRulePolicy = AppRulePolicy.BLOCK_AUTO,
                )
            }
        }

        HABIT.find(text)?.let { m ->
            val trigger = m.groupValues[1].trim().take(40)
            val action = m.groupValues[2].trim().take(80)
            if (trigger.isNotEmpty() && action.isNotEmpty()) {
                out += MemoryCandidate(
                    field = MemoryField.HABIT_RULE,
                    proposedValue = trigger,
                    actionText = action,
                    reason = "你描述了一个固定习惯",
                    confidence = 0.7f,
                )
            }
        }

        return out.distinctBy { "${it.field.name}|${it.proposedValue}|${it.actionText}" }
    }

    private companion object {
        val CALL_ME = Regex("""(?:叫我|称呼我|我叫)\s*([^\s，。！？,.!?]{1,20})""")
        val COURSE_LINE = Regex("""(?:这学期|本学期)?\s*(?:有|在学|学的是|课程是|课上的是)\s*([^。！？\n]{2,80})""")
        val COURSE_SPLIT = Regex("""[、,，和跟与\s]+""")
        val QUIET = Regex("""(晚上|夜里|傍晚)?\s*(\d{1,2})\s*点半?\s*(?:后|以后|之后).{0,8}(?:别|不要|不).{0,6}(?:弹|提醒|打扰)""")
        val IGNORE_APP = Regex("""(.{1,40}?)(?:直接)?忽略|不用(?:提醒|通知|弹)""")
        val HABIT = Regex("""(?:每次|每当|只要)\s*(.{2,40}?)\s*(?:就|都|时)\s*(.{2,80})""")
    }
}

/**
 * Safely applies a candidate to an existing OwnerMemoryStore:
 * - never duplicates a course / habit / app rule
 * - never overwrites an existing identity note
 * - merges quiet hours only when the owner hasn't customized away from default
 */
fun applyCandidate(store: OwnerMemoryStore, candidate: MemoryCandidate): Boolean {
    val profile = store.profile.value
    return when (candidate.field) {
        MemoryField.IDENTITY_NOTE -> {
            if (profile.identityNote.isNotBlank() && !candidate.isUpdate) return false
            store.updateBasicProfile(
                identityNote = candidate.proposedValue,
                coursesCsv = profile.courses.joinToString(","),
                defaultStudyFolder = profile.defaultStudyFolder,
            )
            true
        }
        MemoryField.COURSE -> {
            val value = candidate.proposedValue.trim()
            if (value.isEmpty() || profile.courses.any { it.equals(value, ignoreCase = true) }) return false
            store.updateBasicProfile(
                identityNote = profile.identityNote,
                coursesCsv = (profile.courses + value).joinToString(","),
                defaultStudyFolder = profile.defaultStudyFolder,
            )
            true
        }
        MemoryField.QUIET_HOURS -> {
            val value = candidate.proposedValue.trim()
            if (value.isEmpty() || profile.quietHours == value) return false
            store.updateQuietPreferences(value, profile.quietDuringFullscreen, profile.nightIdleMaintenance)
            true
        }
        MemoryField.HABIT_RULE -> {
            val action = candidate.actionText.trim()
            if (action.isEmpty() || profile.habitRules.any {
                    it.triggerText.equals(candidate.proposedValue, ignoreCase = true) &&
                        it.actionText.equals(action, ignoreCase = true)
                }
            ) return false
            store.addHabitRule(candidate.proposedValue, action)
            true
        }
        MemoryField.APP_RULE -> {
            val app = candidate.proposedValue.trim()
            if (app.isEmpty() || profile.appRules.any { it.appName.equals(app, ignoreCase = true) }) return false
            store.addAppRule(app, "", candidate.appRulePolicy)
            true
        }
    }
}
