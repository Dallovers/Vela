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
    val chatTourDone: Boolean = false,
    val proactiveTourDone: Boolean = false,
    val filesTourDone: Boolean = false,
    val settingsTourDone: Boolean = false,
) {
    val allTabToursDone: Boolean
        get() = chatTourDone && proactiveTourDone && filesTourDone && settingsTourDone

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
            chatTourDone = current.chatTourDone || clamped >= SPOTLIGHT_STEPS,
        )
        return persist(next, nowMillis)
    }

    fun markSpotlightDone(nowMillis: Long = System.currentTimeMillis()): OnboardingProgress {
        val next = load().copy(lastStepIndex = SPOTLIGHT_STEPS, spotlightDone = true, chatTourDone = true)
        return persist(next, nowMillis)
    }

    /** Marks one of the 4 main tabs' guided tour as finished; unknown keys are ignored. */
    fun markTabTourDone(tabKey: String, nowMillis: Long = System.currentTimeMillis()): OnboardingProgress {
        val current = load()
        val next = when (tabKey.trim().lowercase()) {
            "chat", "对话", "对话页" -> current.copy(chatTourDone = true, spotlightDone = true)
            "proactive", "主动", "主动页" -> current.copy(proactiveTourDone = true)
            "files", "file", "文件", "记忆", "文件与记忆" -> current.copy(filesTourDone = true)
            "settings", "setting", "设置", "设置页" -> current.copy(settingsTourDone = true)
            else -> current
        }
        return if (next == current) current else persist(next, nowMillis)
    }

    /** Replays all 4 tab tours and the chat spotlight from the Settings page. */
    fun resetAllTours(nowMillis: Long = System.currentTimeMillis()): OnboardingProgress =
        persist(
            OnboardingProgress(dismissedAtMillis = nowMillis.coerceAtLeast(0L)),
            nowMillis,
        )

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
            val spotlightDone = root.optBoolean("spotlightDone", false)
            val legacySpotlightOnly = spotlightDone &&
                !root.has("chatTourDone") && !root.has("proactiveTourDone") &&
                !root.has("filesTourDone") && !root.has("settingsTourDone")
            OnboardingProgress(
                completedVersion = root.optInt("completedVersion", 0).coerceAtLeast(0),
                lastStepIndex = root.optInt("lastStepIndex", 0).coerceIn(0, SPOTLIGHT_STEPS),
                spotlightDone = spotlightDone,
                skippedSecondaryGuide = root.optBoolean("skippedSecondaryGuide", false),
                dismissedAtMillis = root.optLong("dismissedAtMillis", 0L).coerceAtLeast(0L),
                chatTourDone = root.optBoolean("chatTourDone", legacySpotlightOnly),
                proactiveTourDone = root.optBoolean("proactiveTourDone", false),
                filesTourDone = root.optBoolean("filesTourDone", false),
                settingsTourDone = root.optBoolean("settingsTourDone", false),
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
                .put("chatTourDone", value.chatTourDone)
                .put("proactiveTourDone", value.proactiveTourDone)
                .put("filesTourDone", value.filesTourDone)
                .put("settingsTourDone", value.settingsTourDone)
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
            "spotlightDone", "skippedSecondaryGuide", "dismissedAtMillis",
            "chatTourDone", "proactiveTourDone", "filesTourDone", "settingsTourDone",
            "updatedAt",
        )
    }
}
