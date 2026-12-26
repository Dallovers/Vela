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
 *
 * v3 addition: optionally install a short-term-memory line provider so "what the
 * owner is busy with" is injected too (expired items filtered by the store).
 */
object MemoryPromptBridge {
    @Volatile
    private var profileProvider: () -> OwnerMemoryProfile? = { null }

    @Volatile
    private var shortTermProvider: () -> List<String> = { emptyList() }

    fun install(profileProvider: () -> OwnerMemoryProfile?) {
        this.profileProvider = profileProvider
    }

    /** v3: optional. Pass a provider returning compact prompt lines (e.g. store.promptLines()). */
    fun installShortTerm(shortTermProvider: () -> List<String>) {
        this.shortTermProvider = shortTermProvider
    }

    /** Idempotent, null-safe. Callers may pass any base system prompt. */
    fun inject(baseSystemPrompt: String): String {
        val profile = runCatching { profileProvider() }.getOrNull()
        val shortLines = runCatching { shortTermProvider() }.getOrDefault(emptyList())
        var result = baseSystemPrompt

        if (profile != null) {
            val summary = profile.toPromptSummary()
            if (summary.isNotBlank()) result = MemoryPrompt.compose(result, summary)
        }
        if (shortLines.isNotEmpty()) {
            result = MemoryPrompt.compose(
                result,
                "【主人近期在忙（有时效，过期自动遗忘）】\n" + shortLines.joinToString("\n"),
            )
        }
        return result
    }

    /** Test-only reset so cases don't leak providers across each other. */
    internal fun resetForTest() {
        profileProvider = { null }
        shortTermProvider = { emptyList() }
    }
}
