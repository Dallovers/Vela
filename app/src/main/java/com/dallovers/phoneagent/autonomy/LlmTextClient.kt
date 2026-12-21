package com.dallovers.phoneagent.autonomy

/**
 * Thin seam over a text-completion model. Kept as an interface so unit tests can
 * inject a fake, and so the main line can wire the real ChatClient in one line.
 *
 * Contract: return the raw assistant text, or null on timeout / no model /
 * transport error. Never throw — callers treat null as "fall back to rules".
 */
interface LlmTextClient {
    fun complete(prompt: String, timeoutMs: Long): String?
}

/** No model configured. Always signals the caller to use the local fallback. */
object NoopLlmTextClient : LlmTextClient {
    override fun complete(prompt: String, timeoutMs: Long): String? = null
}
