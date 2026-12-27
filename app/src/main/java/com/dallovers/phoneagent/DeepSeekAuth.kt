package com.dallovers.phoneagent

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Pure-JVM DeepSeek account sign-in protocol (PKCE S256, browser redirect callback,
 * token exchange and balance parsing). Mirrors the open-source `deepseek-ai/deepseek-harness`
 * DSH flow so the phone only ever holds a short-lived loopback redirect and never sees the
 * account password.
 *
 * No Android imports: every rule here is covered by JVM unit tests.
 */
data class DeepSeekPkce(val verifier: String, val challenge: String)

object DeepSeekAuthProtocol {
    const val AUTHORIZE_URL = "https://platform.deepseek.com/dsh/authorize"
    const val API_BASE = "https://api.deepseek.com"
    const val AUTH_INIT_PATH = "/dsh/auth_init"
    const val AUTH_EXCHANGE_PATH = "/dsh/auth_exchange"
    const val BALANCE_PATH = "/user/balance"
    const val CALLBACK_PATH = "/oauth/callback"
    const val CLIENT_ID = "vela-android"
    const val DSH_TOKEN_HEADER = "x-dsh-auth-token"

    /** Randomized URL-safe code verifier (43..128 chars per RFC 7636). */
    fun newCodeVerifier(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(48)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun newState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** S256 challenge = BASE64URL(SHA-256(ASCII(verifier))) without padding. */
    fun challengeFor(verifier: String): String {
        require(verifier.isNotBlank()) { "登录校验码不能为空" }
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun newPkce(random: SecureRandom = SecureRandom()): DeepSeekPkce {
        val verifier = newCodeVerifier(random)
        return DeepSeekPkce(verifier, challengeFor(verifier))
    }

    /** The URL opened in the system browser: official DeepSeek page does the password entry. */
    fun buildAuthorizeUrl(
        redirectUri: String,
        state: String,
        codeChallenge: String,
        baseUrl: String = AUTHORIZE_URL,
    ): String {
        require(redirectUri.startsWith("http://127.0.0.1:")) { "登录回跳地址必须是本机临时地址" }
        val query = listOf(
            "response_type" to "code",
            "client_id" to CLIENT_ID,
            "redirect_uri" to redirectUri,
            "state" to state,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val sep = if (baseUrl.contains('?')) "&" else "?"
        return baseUrl + sep + query
    }

    fun buildAuthInitBody(session: DeepSeekAuthSession): String = JSONObject()
        .put("client_id", CLIENT_ID)
        .put("redirect_uri", session.redirectUri)
        .put("state", session.state)
        .put("code_challenge", session.codeChallenge)
        .put("code_challenge_method", "S256")
        .toString()

    fun buildAuthExchangeBody(session: DeepSeekAuthSession, code: String): String = JSONObject()
        .put("grant_type", "authorization_code")
        .put("client_id", CLIENT_ID)
        .put("code", code)
        .put("state", session.state)
        .put("code_verifier", session.codeVerifier)
        .put("redirect_uri", session.redirectUri)
        .toString()

    /** Optional server-assigned state / authorize URL inside an `auth_init` response. */
    fun parseAuthInit(payload: String, fallback: DeepSeekAuthSession): DeepSeekAuthSession {
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return fallback
        val body = json.optJSONObject("data") ?: json.optJSONObject("result") ?: json
        val state = body.optString("state").takeIf { it.isNotBlank() } ?: fallback.state
        val authorize = body.optString("authorize_url").takeIf { it.isNotBlank() }
            ?: body.optString("authorizeUrl").takeIf { it.isNotBlank() }
        return fallback.copy(state = state, authorizeUrl = authorize ?: fallback.authorizeUrl)
    }

    sealed class Callback {
        data class Code(val code: String, val state: String) : Callback()
        data class Failure(val message: String) : Callback()
        object Pending : Callback()
    }

    /**
     * Parses the loopback browser callback. `error=access_denied` means the owner cancelled on
     * the official page and is reported in plain Chinese; state mismatch is rejected.
     */
    fun parseCallback(target: String, expectedState: String): Callback {
        val query = target.substringAfter('?', "")
            .substringBefore('#')
        if (query.isBlank()) return Callback.Pending
        val params = runCatching {
            query.split('&').mapNotNull { part ->
                if (part.isBlank()) return@mapNotNull null
                val idx = part.indexOf('=')
                if (idx < 0) part to "" else part.substring(0, idx) to
                    URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }.toMap()
        }.getOrDefault(emptyMap())
        val error = params["error"].orEmpty()
        if (error.isNotBlank()) {
            val description = params["error_description"].orEmpty()
            return Callback.Failure(
                when (error) {
                    "access_denied" -> "已取消登录，没有授权给 Vela。"
                    else -> "DeepSeek 授权没有通过：${description.take(80).ifBlank { "请稍后再试或更新系统浏览器" }}"
                },
            )
        }
        val code = params["code"].orEmpty()
        if (code.isBlank()) return Callback.Pending
        val state = params["state"].orEmpty()
        if (expectedState.isNotBlank() && state != expectedState) {
            return Callback.Failure("登录回跳校验没通过，请重新发起登录。")
        }
        return Callback.Code(code, state)
    }

    /** Extracts the account token from the `auth_exchange` JSON payload. */
    fun extractToken(payload: String): String? {
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        val candidates = listOf(
            json, json.optJSONObject("data"), json.optJSONObject("result"),
            json.optJSONObject("session"), json.optJSONObject("account"),
        ).filterNotNull()
        for (node in candidates) {
            for (key in listOf("token", "access_token", "auth_token", "dsh_token", "session_token")) {
                val value = node.optString(key).trim()
                if (value.isNotBlank()) return value
            }
        }
        return null
    }

    /** Owner-facing error text for an `auth_init` / `auth_exchange` JSON error body. */
    fun exchangeError(payload: String?, httpCode: Int): String {
        val json = payload?.let { runCatching { JSONObject(it) }.getOrNull() }
        val message = json?.optString("error_description")
            ?.ifBlank { json.optJSONObject("error")?.optString("message").orEmpty() }
            ?.ifBlank { json?.optString("message").orEmpty() }
            ?.ifBlank { json?.optString("error").orEmpty() }
            .orEmpty()
            .trim()
            ?.takeIf { it.isNotBlank() && it.all { ch -> ch.code in 32..126 || ch.code > 0x4e00 } }
        return when {
            message != null -> "DeepSeek 登录失败：${message.take(80)}"
            httpCode == 401 || httpCode == 403 -> "DeepSeek 没有通过这次登录授权，请重新试一次。"
            httpCode >= 500 -> "DeepSeek 服务暂时不可用，请稍后再试。"
            else -> "DeepSeek 登录失败（HTTP $httpCode），请稍后再试。"
        }
    }

    fun parseBalance(payload: String): DeepSeekBalance {
        val json = runCatching { JSONObject(payload) }.getOrNull()
            ?: return DeepSeekBalance(null, "")
        val data = json.optJSONObject("data") ?: json
        val available = data.optBoolean("is_available", true)
        val infos = data.optJSONArray("balance_infos") ?: JSONArray()
        val rows = (0 until infos.length()).mapNotNull { index ->
            val item = infos.optJSONObject(index) ?: return@mapNotNull null
            val total = item.optString("total_balance").trim()
            if (total.isBlank()) return@mapNotNull null
            val currency = item.optString("currency").trim().uppercase()
            val symbol = when (currency) {
                "CNY", "RMB" -> "¥"
                "USD" -> "$"
                else -> ""
            }
            "$symbol$total${if (symbol.isEmpty() && currency.isNotEmpty()) " $currency" else ""}"
        }
        return DeepSeekBalance(
            available = available,
            label = rows.joinToString(" / "),
            raw = payload,
        )
    }
}

data class DeepSeekBalance(val available: Boolean?, val label: String, val raw: String = "")

data class DeepSeekAuthSession(
    val state: String,
    val codeVerifier: String,
    val codeChallenge: String,
    val redirectUri: String,
    val authorizeUrl: String,
    val port: Int = 0,
)

/**
 * Chooses the right credential for a model request:
 *  - manual API key → `Authorization: Bearer <key>` (unchanged);
 *  - DeepSeek account sign-in → `x-dsh-auth-token: <token>` only when talking to DeepSeek.
 * Both can be present (key wins for manual providers, DeepSeek also accepts the account token).
 */
object ModelAuth {
    const val DSH_TOKEN_HEADER = DeepSeekAuthProtocol.DSH_TOKEN_HEADER

    fun isDeepSeekHost(host: String): Boolean {
        val clean = host.trim().lowercase()
        return clean == "api.deepseek.com" || clean.endsWith(".deepseek.com")
    }

    fun headers(host: String, apiKey: String, dshToken: String?): List<Pair<String, String>> {
        val headers = ArrayList<Pair<String, String>>(2)
        val key = apiKey.trim()
        val token = dshToken?.trim().orEmpty()
        if (isDeepSeekHost(host) && token.isNotEmpty()) {
            headers += DSH_TOKEN_HEADER to token
        }
        if (key.isNotEmpty()) {
            headers += "Authorization" to "Bearer $key"
        }
        return headers
    }

    fun hasCredential(host: String, apiKey: String, dshToken: String?): Boolean =
        headers(host, apiKey, dshToken).isNotEmpty()
}
