package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.DeepSeekAccountAuthClient
import com.dallovers.phoneagent.autonomy.DeepSeekAuthProtocol

/**
 * Chooses the inference credential for model requests: while the owner is signed in with a
 * DeepSeek account, DeepSeek hosts receive C's v10 account header
 * ([DeepSeekAccountAuthClient.authHeadersForInference]); otherwise a manually entered API
 * key is sent as a standard bearer token.
 */
object ModelAuth {
    private val accountClient = DeepSeekAccountAuthClient()

    fun isDeepSeekHost(host: String): Boolean {
        val clean = host.trim().lowercase()
        return clean == "api.deepseek.com" || clean.endsWith(".deepseek.com")
    }

    fun headers(host: String, apiKey: String, dshToken: String?): Map<String, String> {
        val token = dshToken?.trim().orEmpty()
        if (isDeepSeekHost(host) && token.isNotEmpty()) {
            return accountClient.authHeadersForInference(token)
        }
        val key = apiKey.trim()
        return if (key.isNotEmpty()) mapOf("Authorization" to "Bearer $key") else emptyMap()
    }

    fun hasCredential(host: String, apiKey: String, dshToken: String?): Boolean =
        (isDeepSeekHost(host) && !dshToken.isNullOrBlank()) || apiKey.isNotBlank()

    /** Header name used by the platform account token (kept as one constant from C's contract). */
    val tokenHeader: String get() = DeepSeekAuthProtocol.TOKEN_HEADER
}
