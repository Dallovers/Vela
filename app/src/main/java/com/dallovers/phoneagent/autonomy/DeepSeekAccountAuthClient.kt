package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

/**
 * Pure-JVM DeepSeek official browser OAuth + PKCE (S256) client, aligned with
 * `deepseek-ai/deepseek-harness` (`packages/account/deepseek-account/src/protocol.ts`).
 * JDK only: HttpURLConnection + MessageDigest + SecureRandom, zero third-party jars.
 * Tokens and PKCE verifiers are never written to logs or error messages.
 */
object DeepSeekAuthProtocol {
    const val PLATFORM_ORIGIN = "https://platform.deepseek.com"
    const val PATH_AUTH_INIT = "/auth-api/v0/dsh/auth_init"
    const val PATH_AUTH_EXCHANGE = "/auth-api/v0/dsh/auth_exchange"
    const val PATH_AUTH_CANCEL = "/auth-api/v0/dsh/auth_cancel"
    const val PATH_PROFILE = "/auth-api/v0/users/current"
    const val PATH_BALANCE = "/api/v0/users/get_user_summary"
    const val FALLBACK_BALANCE_URL = "https://api.deepseek.com/user/balance"
    const val AUTHORIZE_PATH = "/dsh/authorize"
    const val AUTHORIZED_PATH = "/dsh/authorized"
    const val TOKEN_HEADER = "x-dsh-auth-token"
    const val DEFAULT_CLIENT_VERSION = "0.6.0"
    const val DEFAULT_LOCALE = "zh_CN"
    const val DEFAULT_LOGIN_SOURCE = "web"
    const val DEFAULT_DEVICE_MODEL = "android-arm64"
    const val DEFAULT_OS_VERSION = "Android 14"
    const val INVALID_AUTHORIZATION_CODE = 40003
    const val PKCE_ENTROPY_BYTES = 32
}

interface DeepSeekHttpTransport {
    fun request(request: DeepSeekHttpRequest): DeepSeekHttpResponse
}

data class DeepSeekHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 30_000,
)

data class DeepSeekHttpResponse(
    val statusCode: Int,
    val body: String = "",
)

/** JDK-only TLS transport. Redirects are disabled so tokens never leave the platform origin. */
class JdkDeepSeekHttpTransport : DeepSeekHttpTransport {
    override fun request(request: DeepSeekHttpRequest): DeepSeekHttpResponse {
        require(request.url.startsWith("https://", ignoreCase = true)) { "账号连接只走安全通道" }
        val connection = URL(request.url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = request.method
            connection.connectTimeout = request.connectTimeoutMs
            connection.readTimeout = request.readTimeoutMs
            connection.instanceFollowRedirects = false
            request.headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            val payload = request.body?.toByteArray(StandardCharsets.UTF_8)
            if (payload != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val stream = try {
                connection.inputStream
            } catch (_: IOException) {
                connection.errorStream
            }
            val text = stream?.use { it.readBytes().toString(StandardCharsets.UTF_8) } ?: ""
            DeepSeekHttpResponse(connection.responseCode, text)
        } finally {
            connection.disconnect()
        }
    }
}

data class DeepSeekPkceChallenge(
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
) {
    override fun toString(): String = "DeepSeekPkceChallenge(codeVerifier=***, codeChallenge=$codeChallenge, state=***)"
}

data class DeepSeekAuthInitRequest(
    val codeChallenge: String,
    val state: String,
    val redirectUri: String,
    val locale: String = DeepSeekAuthProtocol.DEFAULT_LOCALE,
    val loginSource: String = DeepSeekAuthProtocol.DEFAULT_LOGIN_SOURCE,
)

data class DeepSeekAuthInitResult(
    val authorizeUrl: String,
    val authorizeId: String,
    val expiresInSeconds: Long,
    val expiresAtMillis: Long,
)

data class DeepSeekAuthExchangeRequest(
    val code: String,
    val codeVerifier: String,
    val redirectUri: String,
    val deviceId: String,
    val deviceModel: String = DeepSeekAuthProtocol.DEFAULT_DEVICE_MODEL,
    val osVersion: String = DeepSeekAuthProtocol.DEFAULT_OS_VERSION,
)

data class DeepSeekUserProfile(
    val id: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val phone: String = "",
    val email: String = "",
    val normalWallets: Map<String, String> = emptyMap(),
    val bonusWallets: Map<String, String> = emptyMap(),
)

data class DeepSeekAuthExchangeResult(
    val token: String,
    val authorizedUrl: String,
    val user: DeepSeekUserProfile? = null,
) {
    override fun toString(): String = "DeepSeekAuthExchangeResult(token=***, authorizedUrl=$authorizedUrl, user=$user)"
}

data class DeepSeekBalance(
    val normalWallets: Map<String, String> = emptyMap(),
    val bonusWallets: Map<String, String> = emptyMap(),
)

sealed class DeepSeekAuthResult<out T> {
    data class Success<T>(val data: T) : DeepSeekAuthResult<T>()
    data class Failure(
        val reason: String,
        val code: Int = 0,
        val unauthorized: Boolean = false,
    ) : DeepSeekAuthResult<Nothing>()
}

private fun DeepSeekBalance.hasWallets(): Boolean =
    normalWallets.isNotEmpty() || bonusWallets.isNotEmpty()

/** Builds the DeepSeek account OAuth/PKCE flow on an injectable HTTP boundary. */
class DeepSeekAccountAuthClient(
    private val transport: DeepSeekHttpTransport = JdkDeepSeekHttpTransport(),
    private val platformOrigin: String = DeepSeekAuthProtocol.PLATFORM_ORIGIN,
    private val clientVersion: String = DeepSeekAuthProtocol.DEFAULT_CLIENT_VERSION,
    private val locale: String = DeepSeekAuthProtocol.DEFAULT_LOCALE,
    private val timezoneOffsetSeconds: Int = 0,
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    init {
        require(originOf(platformOrigin) == platformOrigin.trim().trimEnd('/')) { "账号服务地址不安全" }
        require(platformOrigin.startsWith("https://", ignoreCase = true)) { "账号服务地址不安全" }
    }

    /** 32-byte random base64url verifier + state, and S256 challenge = base64url(SHA-256(verifier)). */
    fun generatePkce(): DeepSeekPkceChallenge {
        val verifier = randomBase64Url()
        val state = randomBase64Url()
        val challenge = s256(verifier)
        return DeepSeekPkceChallenge(verifier, challenge, state)
    }

    /** Constant-time comparison of UTF-8 bytes for callback `state`. */
    fun constantTimeEquals(expected: String, actual: String): Boolean {
        val a = expected.toByteArray(StandardCharsets.UTF_8)
        val b = actual.toByteArray(StandardCharsets.UTF_8)
        var diff = kotlin.math.abs(a.size - b.size)
        val length = maxOf(a.size, b.size)
        for (i in 0 until length) {
            diff += kotlin.math.abs(a.getOrElse(i) { 0 }.toInt() - b.getOrElse(i) { 0 }.toInt())
        }
        return diff == 0
    }

    /** Validates a browser callback URL: single `state` (timing-safe) and a nonblank `code`. */
    fun verifyCallbackState(expected: String, callbackUrl: String): Boolean {
        if (expected.isBlank()) return false
        val uri = runCatching { URI(callbackUrl) }.getOrNull() ?: return false
        val query = uri.rawQuery ?: return false
        var state: String? = null
        var code: String? = null
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq < 1) continue
            val key = decodeQuery(pair.substring(0, eq))
            val value = decodeQuery(pair.substring(eq + 1))
            when (key) {
                "state" -> {
                    if (state != null) return false
                    state = value
                }
                "code" -> {
                    if (code != null) return false
                    code = value
                }
            }
        }
        return !state.isNullOrBlank() && !code.isNullOrBlank() && constantTimeEquals(expected, state)
    }

    /** The five Platform client identity headers derived from client metadata. */
    fun clientHeaders(): Map<String, String> = mapOf(
        "x-client-platform" to "web",
        "x-client-version" to clientVersion,
        "x-client-bundle-id" to "",
        "x-client-locale" to locale,
        "x-client-timezone-offset" to timezoneOffsetSeconds.toString(),
    )

    /** Minimal header map for B's ModelClient to authenticate inference with the account token. */
    fun authHeadersForInference(token: String): Map<String, String> =
        mapOf(DeepSeekAuthProtocol.TOKEN_HEADER to token)

    /** Step 1: `POST /auth-api/v0/dsh/auth_init` with S256 challenge and state. */
    fun authInit(
        pkce: DeepSeekPkceChallenge,
        redirectUri: String,
        loginSource: String = DeepSeekAuthProtocol.DEFAULT_LOGIN_SOURCE,
    ): DeepSeekAuthResult<DeepSeekAuthInitResult> {
        if (pkce.codeChallenge.isBlank() || pkce.state.isBlank() || redirectUri.isBlank()) {
            return DeepSeekAuthResult.Failure("登录准备没做好，请重新点一次连接")
        }
        val body = JSONObject().apply {
            put("code_challenge", pkce.codeChallenge)
            put("code_challenge_method", "S256")
            put("state", pkce.state)
            put("redirect_uri", redirectUri)
            put("locale", locale)
            put("login_source", loginSource)
        }
        val response = post(DeepSeekAuthProtocol.PATH_AUTH_INIT, body.toString(), clientHeaders())
        val bizData = when (response) {
            is DeepSeekAuthResult.Failure -> return response
            is DeepSeekAuthResult.Success -> response.data
        }
        val authorizeUrl = bizData.optString("authorize_url").trim()
        val authorizeId = bizData.optString("authorize_id").trim()
        val expiresIn = bizData.optLong("expires_in", 0L)
        if (authorizeId.isEmpty() || expiresIn <= 0L || !isAllowedBrowserUrl(authorizeUrl, DeepSeekAuthProtocol.AUTHORIZE_PATH)) {
            return DeepSeekAuthResult.Failure("登录地址不对，为了安全先停下了")
        }
        return DeepSeekAuthResult.Success(
            DeepSeekAuthInitResult(
                authorizeUrl = authorizeUrl,
                authorizeId = authorizeId,
                expiresInSeconds = expiresIn,
                expiresAtMillis = clock() + expiresIn.coerceAtMost(3_600_000L) * 1000L,
            ),
        )
    }

    /** Step 2: `POST /auth-api/v0/dsh/auth_exchange` with the one-time code and verifier. */
    fun authExchange(request: DeepSeekAuthExchangeRequest): DeepSeekAuthResult<DeepSeekAuthExchangeResult> {
        if (request.code.isBlank() || request.codeVerifier.isBlank() || request.redirectUri.isBlank() || request.deviceId.isBlank()) {
            return DeepSeekAuthResult.Failure("这次登录没完成，请重新连一次")
        }
        val body = JSONObject().apply {
            put("code", request.code)
            put("code_verifier", request.codeVerifier)
            put("redirect_uri", request.redirectUri)
            put("device_id", request.deviceId)
            put("device_model", request.deviceModel)
            put("os_version", request.osVersion)
        }
        val response = post(DeepSeekAuthProtocol.PATH_AUTH_EXCHANGE, body.toString(), clientHeaders())
        val bizData = when (response) {
            is DeepSeekAuthResult.Failure -> return response
            is DeepSeekAuthResult.Success -> response.data
        }
        val token = bizData.optString("token").trim()
        val authorizedUrl = bizData.optString("authorized_url").trim()
        if (!token.matches(Regex("""^[\x21-\x7e]+$""")) ||
            !isAllowedBrowserUrl(authorizedUrl, DeepSeekAuthProtocol.AUTHORIZED_PATH)
        ) {
            return DeepSeekAuthResult.Failure("登录结果不对，请重新连一次")
        }
        val user = runCatching {
            val raw = bizData.optJSONObject("user") ?: return@runCatching null
            parseProfile(raw)
        }.getOrNull()
        return DeepSeekAuthResult.Success(DeepSeekAuthExchangeResult(token, withLoginSource(authorizedUrl), user))
    }

    /** Step 3: `POST /auth-api/v0/dsh/auth_cancel`. Never surfaces verifier in diagnostics. */
    fun authCancel(authorizeId: String, codeVerifier: String): Boolean {
        if (authorizeId.isBlank() || codeVerifier.isBlank()) return false
        val body = JSONObject().apply {
            put("authorize_id", authorizeId)
            put("code_verifier", codeVerifier)
        }
        return runCatching {
            post(DeepSeekAuthProtocol.PATH_AUTH_CANCEL, body.toString(), clientHeaders()) is DeepSeekAuthResult.Success
        }.getOrDefault(false)
    }

    /** `GET /auth-api/v0/users/current` with `x-dsh-auth-token`. */
    fun fetchProfile(token: String): DeepSeekAuthResult<DeepSeekUserProfile> {
        if (token.isBlank()) return DeepSeekAuthResult.Failure("账号还没连上，请先登录", unauthorized = true)
        val response = get(DeepSeekAuthProtocol.PATH_PROFILE, token)
        val bizData = when (response) {
            is DeepSeekAuthResult.Failure -> return response
            is DeepSeekAuthResult.Success -> response.data
        }
        return runCatching {
            DeepSeekAuthResult.Success(parseProfile(bizData))
        }.getOrElse { DeepSeekAuthResult.Failure("账号资料读不出来，稍后再试") }
    }

    /**
     * `GET /api/v0/users/get_user_summary` with automatic fallback to
     * `https://api.deepseek.com/user/balance`. Wallet decimal strings are kept verbatim.
     * Distinguishes expired login, empty balance response and network failure.
     */
    fun fetchBalance(token: String): DeepSeekAuthResult<DeepSeekBalance> {
        if (token.isBlank()) return DeepSeekAuthResult.Failure("账号还没连上，请先登录", unauthorized = true)
        return when (val primary = get(DeepSeekAuthProtocol.PATH_BALANCE, token)) {
            is DeepSeekAuthResult.Failure -> {
                if (primary.unauthorized) primary else tryFallbackBalance(token)
            }
            is DeepSeekAuthResult.Success -> {
                val parsed = parseBalanceFromSummary(primary.data)
                if (parsed.hasWallets()) DeepSeekAuthResult.Success(parsed) else tryFallbackBalance(token)
            }
        }
    }

    private fun tryFallbackBalance(token: String): DeepSeekAuthResult<DeepSeekBalance> {
        val response = runCatching {
            transport.request(
                DeepSeekHttpRequest(
                    method = "GET",
                    url = DeepSeekAuthProtocol.FALLBACK_BALANCE_URL,
                    headers = clientHeaders() + (DeepSeekAuthProtocol.TOKEN_HEADER to token),
                ),
            )
        }.getOrElse { return DeepSeekAuthResult.Failure("暂时连不上账号服务，稍后再试") }
        if (response.statusCode == 401) {
            return DeepSeekAuthResult.Failure("登录已经过期，请重新连一下", unauthorized = true)
        }
        if (response.statusCode !in 200..299) {
            return DeepSeekAuthResult.Failure("暂未返回余额，稍后再试")
        }
        val root = runCatching { JSONObject(response.body) }.getOrNull()
            ?: return DeepSeekAuthResult.Failure("暂未返回余额，稍后再试")
        if (root.optInt("code", -1) == DeepSeekAuthProtocol.INVALID_AUTHORIZATION_CODE) {
            return DeepSeekAuthResult.Failure("登录已经过期，请重新连一下", unauthorized = true)
        }
        val parsed = parseBalanceFromSummary(root)
        return if (parsed.hasWallets()) DeepSeekAuthResult.Success(parsed)
        else DeepSeekAuthResult.Failure("暂未返回余额，稍后再试")
    }

    private fun post(path: String, body: String, headers: Map<String, String>): DeepSeekAuthResult<JSONObject> =
        execute("POST", path, body, headers)

    private fun get(path: String, token: String): DeepSeekAuthResult<JSONObject> =
        execute("GET", path, null, clientHeaders() + (DeepSeekAuthProtocol.TOKEN_HEADER to token))

    private fun execute(
        method: String,
        path: String,
        body: String?,
        headers: Map<String, String>,
    ): DeepSeekAuthResult<JSONObject> {
        val url = platformOrigin.trimEnd('/') + path
        val wireHeaders = if (method == "POST") headers + ("content-type" to "application/json") else headers
        val response = runCatching {
            transport.request(
                DeepSeekHttpRequest(
                    method = method,
                    url = url,
                    headers = wireHeaders,
                    body = body,
                ),
            )
        }.getOrElse { return DeepSeekAuthResult.Failure("暂时连不上账号服务，稍后再试") }
        if (response.statusCode == 401) {
            return DeepSeekAuthResult.Failure("登录已经过期，请重新连一下", unauthorized = true)
        }
        if (response.statusCode !in 200..299) {
            return DeepSeekAuthResult.Failure("账号服务暂时没回应，稍后再试")
        }
        val root = runCatching { JSONObject(response.body) }.getOrElse {
            return DeepSeekAuthResult.Failure("账号服务这次没回明白，稍后再试")
        }
        if (root.optInt("code", -1) == DeepSeekAuthProtocol.INVALID_AUTHORIZATION_CODE &&
            headers.containsKey(DeepSeekAuthProtocol.TOKEN_HEADER)
        ) {
            return DeepSeekAuthResult.Failure("登录已经过期，请重新连一下", unauthorized = true)
        }
        if (root.optInt("code", -1) != 0) {
            return DeepSeekAuthResult.Failure("账号服务没答应这次请求，稍后再试")
        }
        val data = root.optJSONObject("data") ?: return DeepSeekAuthResult.Failure("账号服务这次没回明白，稍后再试")
        val bizCode = data.optInt("biz_code", -1)
        if (bizCode != 0) {
            return DeepSeekAuthResult.Failure("这次操作没成功，请稍后再试", code = bizCode)
        }
        val bizData = data.optJSONObject("biz_data") ?: JSONObject()
        return DeepSeekAuthResult.Success(bizData)
    }

    private fun isAllowedBrowserUrl(value: String, expectedPath: String): Boolean {
        if (value.isBlank()) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme?.lowercase(Locale.ROOT) == "https" &&
            uri.userInfo == null &&
            uri.fragment == null &&
            originOf(value) == platformOrigin.trim().trimEnd('/') &&
            uri.path == expectedPath
    }

    private fun withLoginSource(url: String): String {
        val uri = URI(url)
        val query = uri.rawQuery.orEmpty()
        if (query.split("&").any { it.startsWith("login_source=") }) return url
        val separator = if (query.isEmpty()) "" else "&"
        return "$url?$query${separator}login_source=${DeepSeekAuthProtocol.DEFAULT_LOGIN_SOURCE}".replace("?&", "?")
    }

    private fun randomBase64Url(): String {
        val bytes = ByteArray(DeepSeekAuthProtocol.PKCE_ENTROPY_BYTES)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun s256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun decodeQuery(value: String): String =
        java.net.URLDecoder.decode(value.replace("+", " "), StandardCharsets.UTF_8.name())

    companion object {
        fun originOf(value: String): String {
            val uri = URI(value)
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return ""
            val host = uri.host ?: return ""
            val port = uri.port
            return if (port == -1) "$scheme://$host" else "$scheme://$host:$port"
        }

        private val DECIMAL_REGEX = Regex("""^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$""")

        private fun findWrappers(root: JSONObject): List<JSONObject> {
            val wrappers = mutableListOf(root)
            val outerKeys = listOf(
                "data", "biz_data", "user", "profile", "id_profile", "account",
                "user_info", "wallet_info", "summary", "balance", "result",
            )
            val innerKeys = listOf(
                "data", "biz_data", "profile", "id_profile", "user",
                "user_info", "wallet_info", "wallets", "summary",
            )
            for (key in outerKeys) {
                val nested = root.optJSONObject(key) ?: continue
                wrappers.add(nested)
                for (inner in innerKeys) {
                    nested.optJSONObject(inner)?.let { wrappers.add(it) }
                }
            }
            return wrappers
        }

        private fun findString(root: JSONObject, vararg keys: String): String {
            for (wrapper in findWrappers(root)) {
                for (key in keys) {
                    val value = wrapper.optString(key).trim()
                    if (value.isNotEmpty()) return value
                }
            }
            return ""
        }

        private fun findWallets(root: JSONObject, key: String): Map<String, String> {
            for (wrapper in findWrappers(root)) {
                val obj = wrapper.optJSONObject(key) ?: continue
                val result = mutableMapOf<String, String>()
                for (currency in obj.keys()) {
                    val raw = obj.optString(currency).trim()
                    if (DECIMAL_REGEX.matches(raw)) result[currency] = raw
                }
                return result
            }
            return emptyMap()
        }

        private fun putDecimal(target: MutableMap<String, String>, currency: String, raw: String, overwrite: Boolean) {
            val code = currency.trim()
            val value = raw.trim()
            if (code.isEmpty() || !DECIMAL_REGEX.matches(value)) return
            if (overwrite || !target.containsKey(code)) target[code] = value
        }

        private fun putWalletMap(
            obj: JSONObject?,
            target: MutableMap<String, String>,
            overwrite: Boolean,
        ) {
            if (obj == null) return
            for (currency in obj.keys()) {
                putDecimal(target, currency, obj.optString(currency), overwrite)
            }
        }

        /** Tolerates platform summary envelopes and the plain api.deepseek.com/user/balance shape. */
        private fun parseBalanceFromSummary(root: JSONObject): DeepSeekBalance {
            val normal = LinkedHashMap<String, String>()
            val bonus = LinkedHashMap<String, String>()
            val wrappers = findWrappers(root)

            // 1. Explicit normal_wallets / bonus_wallets objects (highest priority).
            for (wrapper in wrappers) {
                putWalletMap(wrapper.optJSONObject("normal_wallets"), normal, overwrite = true)
                putWalletMap(wrapper.optJSONObject("bonus_wallets"), bonus, overwrite = true)
            }
            // 2. Generic wallets object: nested normal/bonus buckets or direct currency values.
            for (wrapper in wrappers) {
                val wallets = wrapper.optJSONObject("wallets") ?: continue
                putWalletMap(wallets.optJSONObject("normal"), normal, overwrite = false)
                putWalletMap(wallets.optJSONObject("normal_wallets"), normal, overwrite = false)
                putWalletMap(wallets.optJSONObject("bonus"), bonus, overwrite = false)
                putWalletMap(wallets.optJSONObject("bonus_wallets"), bonus, overwrite = false)
                putWalletMap(wallets, normal, overwrite = false)
            }
            // 3. balance_infos array with currency / total_balance / granted_balance / topped_up_balance.
            for (wrapper in wrappers) {
                val infos = wrapper.optJSONArray("balance_infos") ?: continue
                for (i in 0 until infos.length()) {
                    val item = infos.optJSONObject(i) ?: continue
                    val currency = item.optString("currency").ifBlank { item.optString("currency_unit") }
                    if (currency.isBlank()) continue
                    val toppedUp = item.optString("topped_up_balance").trim()
                    val total = item.optString("total_balance").trim()
                    val granted = item.optString("granted_balance").trim()
                    val normalValue = listOf(toppedUp, total).firstOrNull { DECIMAL_REGEX.matches(it) }.orEmpty()
                    putDecimal(normal, currency, normalValue, overwrite = false)
                    putDecimal(bonus, currency, granted, overwrite = false)
                }
            }
            return DeepSeekBalance(normalWallets = normal, bonusWallets = bonus)
        }

        private fun parseProfile(root: JSONObject): DeepSeekUserProfile = DeepSeekUserProfile(
            id = findString(root, "id", "user_id", "uid", "account_id"),
            name = findString(root, "name", "nickname", "display_name", "user_name"),
            avatarUrl = findString(root, "avatar_url", "avatarUrl", "picture"),
            phone = findString(root, "phone", "masked_phone", "mobile"),
            email = findString(root, "email", "masked_email"),
            normalWallets = findWallets(root, "normal_wallets"),
            bonusWallets = findWallets(root, "bonus_wallets"),
        )
    }
}
