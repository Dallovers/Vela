package com.dallovers.phoneagent.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.dallovers.phoneagent.autonomy.DeepSeekAccountAuthClient
import com.dallovers.phoneagent.autonomy.DeepSeekAuthExchangeRequest
import com.dallovers.phoneagent.autonomy.DeepSeekAuthProtocol
import com.dallovers.phoneagent.autonomy.DeepSeekAuthResult
import com.dallovers.phoneagent.autonomy.DeepSeekBalance
import com.dallovers.phoneagent.autonomy.DeepSeekPkceChallenge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class DeepSeekAccountUiState(
    val signedIn: Boolean = false,
    val waitingBrowser: Boolean = false,
    val busy: Boolean = false,
    val accountLabel: String = "",
    val rechargedBalance: String = "",
    val bonusBalance: String = "",
    val error: String? = null,
)

/**
 * UI-local DeepSeek account bridge for the v0.6 model page. It speaks Member C's official
 * [DeepSeekAccountAuthClient] (PKCE S256 + loopback browser callback) and exposes the exact
 * callbacks B's `DeepSeekAccountBridge` provides (start / refresh / sign-out) so MainActivity can
 * swap in B's bridge later without touching [ModelConfigScreen].
 */
class DeepSeekAccountUiBridge(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authClient = DeepSeekAccountAuthClient()
    private val tokenStore = UiTokenStore(appContext)

    @Volatile
    private var tokenCache: String? = tokenStore.load()

    @Volatile
    private var activeServer: ServerSocket? = null

    @Volatile
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(
        if (!tokenCache.isNullOrBlank()) {
            DeepSeekAccountUiState(signedIn = true, busy = false, accountLabel = "DeepSeek 账号")
        } else {
            DeepSeekAccountUiState()
        },
    )
    val state: StateFlow<DeepSeekAccountUiState> = _state.asStateFlow()

    fun startDeepSeekBrowserSignIn() {
        if (activeJob?.isActive == true) return
        cancelActiveSignIn()
        _state.value = DeepSeekAccountUiState(waitingBrowser = true, busy = true, error = null)
        activeJob = scope.launch {
            var server: ServerSocket? = null
            try {
                server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
                activeServer = server
                val redirectUri = "http://127.0.0.1:${server.localPort}/oauth/callback"
                val pkce = authClient.generatePkce()
                val init = when (val result = runCatching { authClient.authInit(pkce, redirectUri) }.getOrElse { failure ->
                    if (failure is CancellationException) throw failure
                    DeepSeekAuthResult.Failure("网络不可用")
                }) {
                    is DeepSeekAuthResult.Failure -> {
                        fail("连不上 DeepSeek，请检查网络后再试。")
                        return@launch
                    }
                    is DeepSeekAuthResult.Success -> result.data
                }
                val opened = withContext(Dispatchers.Main.immediate) {
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(init.authorizeUrl)).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appContext.startActivity(intent)
                        true
                    }.getOrDefault(false)
                }
                if (!opened) {
                    runCatching { authClient.authCancel(init.authorizeId, pkce.codeVerifier) }
                    fail("打不开系统浏览器，请先在手机上设置一个默认浏览器。")
                    return@launch
                }
                val target = awaitCallback(server) ?: run {
                    fail("等待登录超时了，请重新点一次登录。")
                    return@launch
                }
                val fullUrl = "http://127.0.0.1:${server.localPort}$target"
                val callback = parseOAuthCallback(fullUrl, pkce, authClient)
                if (callback.startsWith("ERROR:")) {
                    fail(callback.removePrefix("ERROR:"))
                    return@launch
                }
                _state.value = _state.value.copy(waitingBrowser = false, busy = true, error = null)
                val exchanged = when (
                    val result = runCatching {
                        authClient.authExchange(
                            DeepSeekAuthExchangeRequest(
                                code = callback,
                                codeVerifier = pkce.codeVerifier,
                                redirectUri = redirectUri,
                                deviceId = resolveDeviceId(),
                                deviceModel = Build.MODEL.takeIf { it.isNotBlank() } ?: DeepSeekAuthProtocol.DEFAULT_DEVICE_MODEL,
                                osVersion = "Android ${Build.VERSION.RELEASE}",
                            ),
                        )
                    }.getOrElse { failure ->
                        if (failure is CancellationException) throw failure
                        DeepSeekAuthResult.Failure("网络不可用")
                    }
                ) {
                    is DeepSeekAuthResult.Failure -> {
                        fail("登录没有完成，请重新试一次。")
                        return@launch
                    }
                    is DeepSeekAuthResult.Success -> result.data
                }
                runCatching { tokenStore.save(exchanged.token) }.onFailure {
                    fail("登录凭证没能安全保存，请重试。")
                    return@launch
                }
                tokenCache = exchanged.token
                val initialLabel = exchanged.user?.let { profileLabel(it.name, it.phone, it.email) }.orEmpty().ifBlank { "DeepSeek 账号" }
                _state.value = DeepSeekAccountUiState(
                    signedIn = true,
                    waitingBrowser = false,
                    busy = true,
                    accountLabel = initialLabel,
                    error = null,
                )
                refreshDeepSeekAccountAndBalance()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail("登录没有完成，请稍后再试。")
            } finally {
                runCatching { server?.close() }
                if (activeServer === server) activeServer = null
            }
        }
    }

    suspend fun refreshDeepSeekAccountAndBalance() {
        val token = tokenOrNull()
        if (token.isNullOrBlank()) {
            _state.value = DeepSeekAccountUiState(signedIn = false, error = "还没有登录 DeepSeek 账号。")
            return
        }
        _state.value = _state.value.copy(busy = true, error = null)
        val profileResult = withContext(Dispatchers.IO) {
            runCatching { authClient.fetchProfile(token) }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                DeepSeekAuthResult.Failure("网络不可用")
            }
        }
        if (profileResult is DeepSeekAuthResult.Failure && profileResult.unauthorized) {
            signOutInternal()
            _state.value = DeepSeekAccountUiState(error = "DeepSeek 登录已过期，请重新登录。")
            return
        }
        val balanceResult = withContext(Dispatchers.IO) {
            runCatching { authClient.fetchBalance(token) }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                DeepSeekAuthResult.Failure("网络不可用")
            }
        }
        if (balanceResult is DeepSeekAuthResult.Failure && balanceResult.unauthorized) {
            signOutInternal()
            _state.value = DeepSeekAccountUiState(error = "DeepSeek 登录已过期，请重新登录。")
            return
        }
        val profileLabel = (profileResult as? DeepSeekAuthResult.Success)?.data?.let {
            profileLabel(it.name, it.phone, it.email)
        }.orEmpty().ifBlank { _state.value.accountLabel.ifBlank { "DeepSeek 账号" } }
        when (balanceResult) {
            is DeepSeekAuthResult.Success -> {
                _state.value = DeepSeekAccountUiState(
                    signedIn = true,
                    busy = false,
                    accountLabel = profileLabel,
                    rechargedBalance = formatWallet(balanceResult.data, bonus = false),
                    bonusBalance = formatWallet(balanceResult.data, bonus = true),
                    error = null,
                )
            }
            is DeepSeekAuthResult.Failure -> {
                _state.value = DeepSeekAccountUiState(
                    signedIn = true,
                    busy = false,
                    accountLabel = profileLabel,
                    rechargedBalance = _state.value.rechargedBalance,
                    bonusBalance = _state.value.bonusBalance,
                    error = "余额暂时没查到，请稍后再试。",
                )
            }
        }
    }

    fun cancelDeepSeekSignIn() {
        val signedIn = tokenOrNull() != null
        cancelActiveSignIn()
        _state.value = if (signedIn) {
            DeepSeekAccountUiState(signedIn = true, accountLabel = "DeepSeek 账号")
        } else {
            DeepSeekAccountUiState()
        }
    }

    fun signOutDeepSeekAccount() {
        cancelActiveSignIn()
        signOutInternal()
        _state.value = DeepSeekAccountUiState()
    }

    fun openRechargePage() {
        val opened = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.deepseek.com/top_up")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!opened) {
            _state.value = _state.value.copy(error = "打不开浏览器，请先设置一个默认浏览器。")
        }
    }

    private fun tokenOrNull(): String? {
        val cached = tokenCache
        if (!cached.isNullOrBlank()) return cached
        val loaded = tokenStore.load()
        if (!loaded.isNullOrBlank()) tokenCache = loaded
        return loaded?.takeIf { it.isNotBlank() }
    }

    private fun signOutInternal() {
        tokenCache = null
        runCatching { tokenStore.clear() }
    }

    private fun cancelActiveSignIn() {
        activeJob?.cancel()
        activeJob = null
        runCatching { activeServer?.close() }
        activeServer = null
    }

    private fun fail(message: String) {
        val hasToken = tokenOrNull() != null
        _state.value = DeepSeekAccountUiState(
            signedIn = hasToken,
            waitingBrowser = false,
            busy = false,
            accountLabel = if (hasToken) _state.value.accountLabel.ifBlank { "DeepSeek 账号" } else "",
            rechargedBalance = _state.value.rechargedBalance,
            bonusBalance = _state.value.bonusBalance,
            error = message,
        )
    }

    private fun resolveDeviceId(): String {
        val raw = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().trim()
        return raw.ifBlank { "vela-android" }
    }

    private fun profileLabel(name: String, phone: String, email: String): String = when {
        name.isNotBlank() -> name.trim().take(40)
        phone.isNotBlank() -> maskPhone(phone)
        email.isNotBlank() -> maskEmail(email)
        else -> "DeepSeek 账号"
    }

    private fun maskPhone(raw: String): String {
        val clean = raw.trim()
        return if (clean.length >= 7) "${clean.take(3)}****${clean.takeLast(4)}" else clean
    }

    private fun maskEmail(raw: String): String {
        val clean = raw.trim()
        val at = clean.indexOf('@')
        if (at <= 1) return clean
        return "${clean.take(1)}***${clean.substring(at)}"
    }

    private fun formatWallet(balance: DeepSeekBalance, bonus: Boolean): String {
        val wallets = if (bonus) balance.bonusWallets else balance.normalWallets
        val parts = wallets.mapNotNull { (currency, raw) ->
            val amount = raw.trim()
            if (amount.isEmpty()) return@mapNotNull null
            val symbol = when (currency.trim().uppercase(Locale.ROOT)) {
                "CNY", "RMB" -> "¥"
                "USD" -> "$"
                "EUR" -> "€"
                "GBP" -> "£"
                "JPY" -> "JP¥"
                "HKD" -> "HK$"
                else -> ""
            }
            if (symbol.isNotEmpty()) "$symbol$amount" else "$amount ${currency.trim().uppercase(Locale.ROOT)}".trim()
        }
        return parts.joinToString(" / ").ifBlank { "--" }
    }

    private fun awaitCallback(server: ServerSocket): String? {
        server.soTimeout = 180_000
        var attempts = 0
        while (attempts < 4) {
            attempts++
            try {
                val socket = server.accept()
                socket.use { s ->
                    s.soTimeout = 5_000
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    val target = requestLine.split(' ').getOrNull(1).orEmpty()
                    val isCallback = target.startsWith("/oauth/callback")
                    val body = if (isCallback) {
                        "登录流程已完成，可以关闭这个页面回到 Vela。"
                    } else {
                        "页面不存在。"
                    }
                    val html = "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Vela</title></head>" +
                        "<body style=\"font-family:sans-serif;padding:40px;text-align:center;color:#111\"><h3>$body</h3></body></html>"
                    val bytes = html.toByteArray(Charsets.UTF_8)
                    val status = if (isCallback) "200 OK" else "404 Not Found"
                    val out = s.getOutputStream()
                    out.write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                    out.write(bytes)
                    out.flush()
                    if (isCallback) return target
                }
            } catch (_: SocketTimeoutException) {
                return null
            }
        }
        return null
    }

    private fun parseOAuthCallback(fullUrl: String, pkce: DeepSeekPkceChallenge, client: DeepSeekAccountAuthClient): String {
        val query = runCatching { URI(fullUrl).rawQuery }.getOrNull().orEmpty()
        val params = mutableMapOf<String, String>()
        query.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq < 1) return@forEach
            val key = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrNull() ?: return@forEach
            val value = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull().orEmpty()
            params.putIfAbsent(key, value)
        }
        if (params["error"] == "access_denied") return "ERROR:已取消登录，需要时再点一次就好。"
        val code = params["code"].orEmpty().trim()
        if (code.isEmpty()) return "ERROR:登录没有完成，请重新试一次。"
        if (!client.verifyCallbackState(pkce.state, fullUrl)) return "ERROR:登录校验没通过，请重新试一次。"
        return code
    }
}

/** Minimal Android Keystore AES-GCM storage so the account token never lands in plain text. */
private class UiTokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("vela_deepseek_ui_account", Context.MODE_PRIVATE)
    private val alias = "vela_deepseek_ui_account_token"

    fun load(): String? {
        val encrypted = prefs.getString("token", "").orEmpty()
        if (encrypted.isBlank()) return null
        return runCatching {
            val parts = encrypted.split('.', limit = 2)
            require(parts.size == 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val bytes = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(bytes, Base64.NO_WRAP)
        check(prefs.edit().putString("token", encoded).commit()) { "无法保存登录凭证" }
    }

    fun clear() {
        prefs.edit().remove("token").apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }
}
