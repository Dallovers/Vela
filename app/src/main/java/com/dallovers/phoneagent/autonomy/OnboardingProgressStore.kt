package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import java.io.File

/**
 * Onboarding / 3-step spotlight progress, persisted as pure numbers and booleans.
 * Stores zero personal data, zero notification text, zero credentials.
 */
data class OnboardingProgress(
    val completedVersion: Int = 0,
    val lastStepIndex: Int = 0,
    val spotlightDone: Boolean = false,
    val skippedSecondaryGuide: Boolean = false,
    val dismissedAtMillis: Long = 0L,
) {
    val isCompleted: Boolean get() = completedVersion >= OnboardingProgressStore.CURRENT_VERSION
    val spotlightStepCount: Int get() = OnboardingProgressStore.SPOTLIGHT_STEPS
}

class OnboardingProgressStore(private val storageFile: File) {
    fun state(): OnboardingProgress = load()

    /** Records the furthest spotlight step reached (0..3); never moves backwards. */
    fun markStep(index: Int, nowMillis: Long = System.currentTimeMillis()): OnboardingProgress {
        val current = load()
        val clamped = index.coerceIn(0, SPOTLIGHT_STEPS)
        val next = current.copy(
            lastStepIndex = maxOf(current.lastStepIndex, clamped),
            spotlightDone = current.spotlightDone || clamped >= SPOTLIGHT_STEPS,
        )
        return persist(next, nowMillis)
    }

    fun markSpotlightDone(nowMillis: Long = System.currentTimeMillis()): OnboardingProgress {
        val next = load().copy(lastStepIndex = SPOTLIGHT_STEPS, spotlightDone = true)
        return persist(next, nowMillis)
    }

    fun skipSecondaryGuide(nowMillis: Long = System.currentTimeMillis()): OnboardingProgress =
        persist(load().copy(skippedSecondaryGuide = true), nowMillis)

    fun complete(version: Int = CURRENT_VERSION, nowMillis: Long = System.currentTimeMillis()): OnboardingProgress =
        persist(load().copy(completedVersion = version.coerceAtLeast(0)), nowMillis)

    fun dismiss(nowMillis: Long = System.currentTimeMillis()): OnboardingProgress =
        persist(load().copy(dismissedAtMillis = nowMillis.coerceAtLeast(0L)), nowMillis)

    fun reset() {
        runCatching {
            if (storageFile.exists()) storageFile.delete()
        }
    }

    private fun load(): OnboardingProgress {
        if (!storageFile.isFile) return OnboardingProgress()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return OnboardingProgress()
            OnboardingProgress(
                completedVersion = root.optInt("completedVersion", 0).coerceAtLeast(0),
                lastStepIndex = root.optInt("lastStepIndex", 0).coerceIn(0, SPOTLIGHT_STEPS),
                spotlightDone = root.optBoolean("spotlightDone", false),
                skippedSecondaryGuide = root.optBoolean("skippedSecondaryGuide", false),
                dismissedAtMillis = root.optLong("dismissedAtMillis", 0L).coerceAtLeast(0L),
            )
        }.getOrDefault(OnboardingProgress())
    }

    private fun persist(value: OnboardingProgress, nowMillis: Long): OnboardingProgress {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject()
                .put("schemaVersion", SCHEMA_VERSION)
                .put("completedVersion", value.completedVersion)
                .put("lastStepIndex", value.lastStepIndex)
                .put("spotlightDone", value.spotlightDone)
                .put("skippedSecondaryGuide", value.skippedSecondaryGuide)
                .put("dismissedAtMillis", value.dismissedAtMillis)
                .put("updatedAt", nowMillis.coerceAtLeast(0L))
            val text = root.toString()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
        return value
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val CURRENT_VERSION = 1
        const val SPOTLIGHT_STEPS = 3
        val ALLOWED_KEYS = setOf(
            "schemaVersion", "completedVersion", "lastStepIndex",
            "spotlightDone", "skippedSecondaryGuide", "dismissedAtMillis", "updatedAt",
        )
    }
}
