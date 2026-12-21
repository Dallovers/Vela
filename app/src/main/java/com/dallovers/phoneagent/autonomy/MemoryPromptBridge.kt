package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile

/**
 * Opt-in bridge that lets the chat layer inject owner memory with a single line,
 * without Member C touching ModelClient.kt / ChatClient.kt (directory boundary).
 *
 * Usage (owner of the chat layer, one line each):
 *   MemoryPromptBridge.install(profileProvider = { ownerMemoryStore.profile.value })
 *   systemContent = MemoryPromptBridge.inject(systemContent)
 *
 * Nothing is injected until install() is called; an empty/blank profile is a no-op.
 */
object MemoryPromptBridge {
    @Volatile
    private var profileProvider: () -> OwnerMemoryProfile? = { null }

    fun install(profileProvider: () -> OwnerMemoryProfile?) {
        this.profileProvider = profileProvider
    }

    /** Idempotent, null-safe. Callers may pass any base system prompt. */
    fun inject(baseSystemPrompt: String): String {
        val profile = runCatching { profileProvider() }.getOrNull() ?: return baseSystemPrompt
        val summary = profile.toPromptSummary()
        if (summary.isBlank()) return baseSystemPrompt
        return MemoryPrompt.compose(baseSystemPrompt, summary)
    }
}
