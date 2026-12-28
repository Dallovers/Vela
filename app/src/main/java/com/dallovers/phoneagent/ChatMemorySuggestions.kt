package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.MemoryAutoLearner
import com.dallovers.phoneagent.autonomy.MemoryCandidate
import com.dallovers.phoneagent.autonomy.MemoryField
import com.dallovers.phoneagent.memory.OwnerMemoryProfile

/**
 * Pure-JVM bridge for chat-layer automatic memory learning.
 * Extracts new [MemoryCandidate]s from user messages while skipping anything already
 * saved in [OwnerMemoryProfile] so the owner is never prompted twice for the same fact.
 */
object ChatMemorySuggestions {
    private val learner = MemoryAutoLearner()

    /** Owner switch from「我的资料与偏好」: when off, no new memory candidates are learned from chat. */
    @Volatile
    var learningEnabled: () -> Boolean = { true }

    fun extractNew(
        userMessage: String,
        profile: OwnerMemoryProfile,
        existingPending: List<MemoryCandidate> = emptyList(),
        maxPending: Int = 3,
    ): List<MemoryCandidate> = mergeCandidates(
        extracted = learner.extract(userMessage),
        profile = profile,
        existingPending = existingPending,
        maxPending = maxPending,
    )

    fun mergeCandidates(
        extracted: List<MemoryCandidate>,
        profile: OwnerMemoryProfile,
        existingPending: List<MemoryCandidate> = emptyList(),
        maxPending: Int = 3,
    ): List<MemoryCandidate> {
        if (!runCatching { learningEnabled() }.getOrDefault(true)) return existingPending
        val fresh = extracted.filter { candidate ->
            !isAlreadyKnown(candidate, profile) &&
                existingPending.none { sameCandidate(it, candidate) }
        }
        return (existingPending + fresh).takeLast(maxPending.coerceAtLeast(1))
    }

    fun isAlreadyKnown(candidate: MemoryCandidate, profile: OwnerMemoryProfile): Boolean = when (candidate.field) {
        MemoryField.IDENTITY_NOTE ->
            if (candidate.isUpdate) profile.identityNote.equals(candidate.proposedValue.trim(), ignoreCase = true)
            else profile.identityNote.isNotBlank()
        MemoryField.COURSE -> profile.courses.any { it.equals(candidate.proposedValue.trim(), ignoreCase = true) }
        MemoryField.QUIET_HOURS -> profile.quietHours.trim() == candidate.proposedValue.trim()
        MemoryField.HABIT_RULE -> profile.habitRules.any {
            it.triggerText.equals(candidate.proposedValue.trim(), ignoreCase = true) &&
                it.actionText.equals(candidate.actionText.trim(), ignoreCase = true)
        }
        MemoryField.APP_RULE -> profile.appRules.any { it.appName.equals(candidate.proposedValue.trim(), ignoreCase = true) }
    }

    fun sameCandidate(a: MemoryCandidate, b: MemoryCandidate): Boolean =
        a.field == b.field &&
            a.proposedValue.equals(b.proposedValue, ignoreCase = true) &&
            a.actionText.equals(b.actionText, ignoreCase = true)

    fun formatLabel(candidate: MemoryCandidate): String = when (candidate.field) {
        MemoryField.IDENTITY_NOTE -> "称呼：${candidate.proposedValue}"
        MemoryField.COURSE -> "关注课程：${candidate.proposedValue}"
        MemoryField.QUIET_HOURS -> "免打扰时段：${candidate.proposedValue}"
        MemoryField.HABIT_RULE -> "习惯：${candidate.proposedValue} → ${candidate.actionText}"
        MemoryField.APP_RULE -> "静默规则：${candidate.proposedValue}"
    }
}
