package com.dallovers.phoneagent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.dallovers.phoneagent.autonomy.DeepSeekAccountAuthClient
import com.dallovers.phoneagent.autonomy.DeepSeekAuthExchangeRequest
import com.dallovers.phoneagent.autonomy.DeepSeekAuthProtocol
import com.dallovers.phoneagent.autonomy.DeepSeekAuthResult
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
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class DeepSeekSignInStatus { SIGNED_OUT, WAITING_BROWSER, EXCHANGING, SIGNED_IN, FAILED }

data class DeepSeekAccountState(
    val status: DeepSeekSignInStatus = DeepSeekSignInStatus.SIGNED_OUT,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val balanceLabel: String = "",
    val error: String? = null,
    /** True while [DeepSeekAccountBridge.refreshDeepSeekAccountAndBalance] is fetching the wallet. */
    val balanceRefreshing: Boolean = false,
)

internal const val DEEPSEEK_CALLBACK_PATH = "/oauth/callback"

/** Result of checking the loopback OAuth callback target against the pending PKCE state. */
internal sealed class DeepSeekCallbackOutcome {
    data class Code(val code: String) : DeepSeekCallbackOutcome()
    data object Pending : DeepSeekCallbackOutcome()
    data class Failure(val message: String) : DeepSeekCallbackOutcome()
}

/**
 * Validates the browser's loopback callback target: friendly message when the owner denied
 * access, CSRF state check through C's v10 [DeepSeekAccountAuthClient.verifyCallbackState],
 * and code extraction. Pure string logic so it is unit-tested on the JVM.
 */
internal fun parseDeepSeekCallback(
    target: String,
    expectedState: String,
    authClient: DeepSeekAccountAuthClient,
): DeepSeekCallbackOutcome {
    val fullUrl = if (target.startsWith("/")) "http://127.0.0.1$target" else target
    val uri = runCatching { URI(fullUrl) }.getOrNull()
        ?: return DeepSeekCallbackOutcome.Failure("登录回跳地址不对，请重新试一次。")
    val rawQuery = uri.rawQuery.orEmpty()
    val error = firstQueryParam(rawQuery, "error")
    if (error == "access_denied") {
        return DeepSeekCallbackOutcome.Failure("已取消登录，需要时再点一次「用浏览器登录 DeepSeek 账号」就好。")
    }
    val code = firstQueryParam(rawQuery, "code").orEmpty().trim()
    if (code.isEmpty()) {
        return if (error.isNullOrBlank()) DeepSeekCallbackOutcome.Pending
        else DeepSeekCallbackOutcome.Failure("登录没有完成，请重新试一次。")
    }
    if (!authClient.verifyCallbackState(expectedState, fullUrl)) {
        return DeepSeekCallbackOutcome.Failure("登录回跳校验没通过，请重新试一次。")
    }
    return DeepSeekCallbackOutcome.Code(code)
}

private fun firstQueryParam(rawQuery: String, name: String): String? {
    if (rawQuery.isBlank()) return null
    for (pair in rawQuery.split('&')) {
        val eq = pair.indexOf('=')
        if (eq < 1) continue
        val key = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrNull() ?: continue
        if (key != name) continue
        return runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault("")
    }
    return null
}

/** Formats C's v10 wallet maps into a calm owner-facing label, e.g. 「¥12.34 / 赠金 ¥2.00」. */
internal fun formatDeepSeekBalance(
    normalWallets: Map<String, String>,
    bonusWallets: Map<String, String> = emptyMap(),
): String {
    fun render(wallets: Map<String, String>, bonus: Boolean): List<String> = wallets.mapNotNull { (currency, raw) ->
        val amount = raw.trim()
        if (amount.isEmpty()) return@mapNotNull null
        val code = currency.trim().uppercase(Locale.ROOT)
        val symbol = when (code) {
            "CNY", "RMB" -> "¥"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            "JPY" -> "JP¥"
            "HKD" -> "HK$"
            else -> ""
        }
        val shown = if (symbol.isNotEmpty()) "$symbol$amount" else listOf(amount, code).filter { it.isNotEmpty() }.joinToString(" ")
        if (bonus) "赠金 $shown" else shown
    }
    return (render(normalWallets, false) + render(bonusWallets, true))
        .distinct()
        .joinToString(" / ")
}

/** True when wallets were returned but every balance is zero (model may be unavailable). */
internal fun deepSeekBalanceEmpty(normalWallets: Map<String, String>, bonusWallets: Map<String, String> = emptyMap()): Boolean {
    val amounts = (normalWallets.values + bonusWallets.values).map { it.trim() }.filter { it.isNotEmpty() }
    if (amounts.isEmpty()) return false
    return amounts.all { (it.toDoubleOrNull() ?: 0.0) <= 0.0 }
}

/**
 * DeepSeek account browser sign-in bridge on top of Member C's v10 official
 * [DeepSeekAccountAuthClient] (same protocol as `deepseek-ai/deepseek-harness`):
 *
 *  1. [startDeepSeekBrowserSignIn] opens a short-lived loopback server on
 *     `http://127.0.0.1:<port>/oauth/callback` (auto-closed after callback or timeout).
 *  2. PKCE S256 `auth_init` returns the official authorize URL; the system browser opens it so
 *     the password is only ever typed on DeepSeek's page.
 *  3. The callback `code` goes through `auth_exchange`; the token is saved with Android
 *     Keystore AES-GCM ([DeepSeekTokenStore]).
 *  4. [refreshDeepSeekAccountAndBalance] reads the account wallets through
 *     [DeepSeekAccountAuthClient.fetchBalance]; [signOutDeepSeekAccount] clears the token.
 *     [ModelClient]/[ChatClient] attach C's `x-dsh-auth-token` header while signed in.
 */
class DeepSeekAccountBridge(
    context: Context,
    private val tokenStore: DeepSeekTokenStore = DeepSeekTokenStore(context),
    private val authClient: DeepSeekAccountAuthClient = DeepSeekAccountAuthClient(),
    private val deviceId: String = resolveDeviceId(context),
    private val deviceModel: String = Build.MODEL.takeIf { it.isNotBlank() } ?: DeepSeekAuthProtocol.DEFAULT_DEVICE_MODEL,
    private val osVersion: String = "Android ${Build.VERSION.RELEASE}",
    private val launchBrowser: (String) -> Unit = { url ->
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.applicationContext.startActivity(intent)
    },
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var tokenCache: String? = tokenStore.loadToken()

    @Volatile
    private var activeServer: LoopbackCallbackServer? = null

    @Volatile
    private var activeAuthorizeId: String? = null

    @Volatile
    private var activeVerifier: String? = null

    @Volatile
    private var signInJob: Job? = null

    private val refreshInFlight = AtomicBoolean(false)

    private val _state = MutableStateFlow(
        if (!tokenCache.isNullOrBlank()) {
            DeepSeekAccountState(status = DeepSeekSignInStatus.SIGNED_IN, signedIn = true)
        } else DeepSeekAccountState(),
    )
    val state: StateFlow<DeepSeekAccountState> = _state.asStateFlow()

    /** Current DeepSeek account token, or null when not signed in. */
    fun tokenOrNull(): String? {
        val cached = tokenCache
        if (!cached.isNullOrBlank()) return cached
        val loaded = tokenStore.loadToken()
        if (!loaded.isNullOrBlank()) tokenCache = loaded
        return loaded?.takeIf { it.isNotBlank() }
    }

    fun hasAccountSession(): Boolean = !tokenOrNull().isNullOrBlank()

    /** Step 1-3: loopback callback + C's PKCE auth_init + browser authorize + auth_exchange. */
    fun startDeepSeekBrowserSignIn() {
        if (signInJob?.isActive == true) return
        cancelActiveSignIn()
        _state.value = DeepSeekAccountState(
            status = DeepSeekSignInStatus.WAITING_BROWSER,
            signedIn = false,
            busy = true,
        )
        signInJob = scope.launch {
            var server: LoopbackCallbackServer? = null
            try {
                server = LoopbackCallbackServer(DEEPSEEK_CALLBACK_PATH)
                server.start()
                activeServer = server
                val redirectUri = "http://127.0.0.1:${server.port}$DEEPSEEK_CALLBACK_PATH"
                val pkce = authClient.generatePkce()
                activeVerifier = pkce.codeVerifier
                val initData = when (val init = runCatching { authClient.authInit(pkce, redirectUri) }
                    .getOrElse { failure ->
                        if (failure is CancellationException) throw failure
                        DeepSeekAuthResult.Failure(failure.message?.take(60) ?: "网络不可用")
                    }) {
                    is DeepSeekAuthResult.Failure -> {
                        fail("连不上 DeepSeek（${init.reason}），请检查网络后再试。")
                        return@launch
                    }
                    is DeepSeekAuthResult.Success -> init.data
                }
                activeAuthorizeId = initData.authorizeId
                withContext(Dispatchers.Main.immediate) {
                    runCatching { launchBrowser(initData.authorizeUrl) }.onFailure {
                        fail("打不开系统浏览器，请先在手机上设置一个默认浏览器。")
                        closeQuietly(server)
                    }
                }
                if (_state.value.status == DeepSeekSignInStatus.FAILED) return@launch
                val target = server.awaitCallback(CALLBACK_TIMEOUT_MS)
                closeQuietly(server)
                activeServer = null
                if (target == null) {
                    fail("等待登录超时了，请重新点一次登录。")
                    return@launch
                }
                when (val callback = parseDeepSeekCallback(target, pkce.state, authClient)) {
                    is DeepSeekCallbackOutcome.Failure -> {
                        fail(callback.message)
                        return@launch
                    }
                    DeepSeekCallbackOutcome.Pending -> {
                        fail("登录回跳里没有拿到授权码，请重新试一次。")
                        return@launch
                    }
                    is DeepSeekCallbackOutcome.Code -> {
                        _state.value = _state.value.copy(
                            status = DeepSeekSignInStatus.EXCHANGING,
                            busy = true,
                            error = null,
                        )
                        val exchange = runCatching {
                            authClient.authExchange(
                                DeepSeekAuthExchangeRequest(
                                    code = callback.code,
                                    codeVerifier = pkce.codeVerifier,
                                    redirectUri = redirectUri,
                                    deviceId = deviceId,
                                    deviceModel = deviceModel,
                                    osVersion = osVersion,
                                ),
                            )
                        }.getOrElse { failure ->
                            if (failure is CancellationException) throw failure
                            DeepSeekAuthResult.Failure(failure.message?.take(60) ?: "网络不可用")
                        }
                        val token = when (exchange) {
                            is DeepSeekAuthResult.Failure -> {
                                fail("换取登录凭证失败（${exchange.reason}），请重新试一次。")
                                return@launch
                            }
                            is DeepSeekAuthResult.Success -> exchange.data.token
                        }
                        runCatching { tokenStore.saveToken(token) }.onFailure {
                            fail("登录凭证没能安全保存，请重试。")
                            return@launch
                        }
                        tokenCache = token
                        activeAuthorizeId = null
                        activeVerifier = null
                        ensureDefaultDeepSeekSettings()
                        _state.value = DeepSeekAccountState(
                            status = DeepSeekSignInStatus.SIGNED_IN,
                            signedIn = true,
                            busy = false,
                            balanceRefreshing = true,
                        )
                        // Login success → immediately pull the real wallet so the sheet shows the balance.
                        refreshDeepSeekAccountAndBalance()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail("登录没有完成：${failure.message?.take(60) ?: "请稍后再试"}")
            } finally {
                closeQuietly(server)
                if (activeServer === server) activeServer = null
            }
        }
    }

    /** Reads the current DeepSeek account balance through C's official endpoint. */
    suspend fun refreshDeepSeekAccountAndBalance() {
        val token = tokenOrNull()
        if (token.isNullOrBlank()) {
            _state.value = DeepSeekAccountState(
                status = DeepSeekSignInStatus.SIGNED_OUT,
                signedIn = false,
                error = "还没有登录 DeepSeek 账号。",
            )
            return
        }
        if (!refreshInFlight.compareAndSet(false, true)) return
        _state.value = _state.value.copy(balanceRefreshing = true)
        try {
            val result = withContext(Dispatchers.IO) {
                runCatching { authClient.fetchBalance(token) }.getOrElse { failure ->
                    if (failure is CancellationException) throw failure
                    DeepSeekAuthResult.Failure(failure.message?.take(60) ?: "网络不可用")
                }
            }
            // Signed out (or re-logged in) while the request was in flight: never resurrect the old state.
            if (tokenOrNull() != token) return
            when (result) {
                is DeepSeekAuthResult.Failure -> {
                    if (result.unauthorized) {
                        signOutInternal()
                        _state.value = DeepSeekAccountState(
                            status = DeepSeekSignInStatus.FAILED,
                            error = "DeepSeek 登录已过期，请重新登录。",
                        )
                    } else {
                        val reason = result.reason.trim().take(80).ifBlank { "请稍后重试" }
                        _state.value = DeepSeekAccountState(
                            status = DeepSeekSignInStatus.SIGNED_IN,
                            signedIn = true,
                            busy = false,
                            balanceLabel = _state.value.balanceLabel,
                            error = "余额查询失败：$reason",
                        )
                    }
                }
                is DeepSeekAuthResult.Success -> {
                    val balance = result.data
                    val label = formatDeepSeekBalance(balance.normalWallets, balance.bonusWallets)
                    _state.value = DeepSeekAccountState(
                        status = DeepSeekSignInStatus.SIGNED_IN,
                        signedIn = true,
                        busy = false,
                        balanceLabel = label.ifBlank { "余额暂未返回" },
                        error = if (deepSeekBalanceEmpty(balance.normalWallets, balance.bonusWallets)) {
                            "账户余额不足，模型可能暂时不可用。"
                        } else null,
                    )
                }
            }
        } finally {
            refreshInFlight.set(false)
            _state.value = _state.value.copy(balanceRefreshing = false)
        }
    }

    /** Cancels an in-progress browser sign-in without touching an existing signed-in token. */
    fun cancelDeepSeekSignIn() {
        val wasSignedIn = hasAccountSession()
        cancelActiveSignIn()
        _state.value = if (wasSignedIn) {
            DeepSeekAccountState(status = DeepSeekSignInStatus.SIGNED_IN, signedIn = true)
        } else DeepSeekAccountState()
    }

    /** Signs out and wipes the encrypted token from memory and Keystore-backed storage. */
    fun signOutDeepSeekAccount() {
        cancelActiveSignIn()
        signOutInternal()
        _state.value = DeepSeekAccountState()
    }

    /**
     * When the owner signs in with a DeepSeek account without manually configuring an API key
     * first, auto-fill the official DeepSeek endpoint and default chat model so they can chat
     * immediately without filling any form.
     */
    fun ensureDefaultDeepSeekSettings() {
        runCatching {
            val store = SettingsStore(appContext)
            val current = store.load()
            if (current.endpoint.isBlank() || current.model.isBlank()) {
                store.save(
                    current.copy(
                        endpoint = current.endpoint.ifBlank { DEFAULT_DEEPSEEK_ENDPOINT },
                        model = current.model.ifBlank { DEFAULT_DEEPSEEK_MODEL },
                    ),
                )
            }
        }
    }

    private fun signOutInternal() {
        tokenCache = null
        runCatching { tokenStore.clear() }
    }

    private fun cancelActiveSignIn() {
        val authorizeId = activeAuthorizeId
        val verifier = activeVerifier
        activeAuthorizeId = null
        activeVerifier = null
        if (!authorizeId.isNullOrBlank() && !verifier.isNullOrBlank()) {
            // Best-effort server-side cancel; never blocks UI or throws.
            runCatching { scope.launch { authClient.authCancel(authorizeId, verifier) } }
        }
        signInJob?.cancel()
        signInJob = null
        closeQuietly(activeServer)
        activeServer = null
    }

    private fun fail(message: String) {
        _state.value = DeepSeekAccountState(
            status = DeepSeekSignInStatus.FAILED,
            signedIn = hasAccountSession(),
            busy = false,
            error = message,
        )
    }

    private fun closeQuietly(server: LoopbackCallbackServer?) {
        runCatching { server?.close() }
    }

    companion object {
        private const val CALLBACK_TIMEOUT_MS = 180_000L
        const val DEFAULT_DEEPSEEK_ENDPOINT = "https://api.deepseek.com/v1"
        const val DEFAULT_DEEPSEEK_MODEL = "deepseek-chat"

        private fun resolveDeviceId(context: Context): String {
            val raw = runCatching {
                Settings.Secure.getString(context.applicationContext.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull().orEmpty().trim()
            return raw.ifBlank { "vela-android" }
        }
    }
}

/**
 * Minimal one-shot loopback HTTP listener bound to [InetAddress.getLoopbackAddress] on an
 * ephemeral port. Waits for `GET /oauth/callback?...`, answers a small solid page and closes.
 */
internal class LoopbackCallbackServer(
    private val path: String = DEEPSEEK_CALLBACK_PATH,
) {
    private val serverSocket: ServerSocket = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
    val port: Int = serverSocket.localPort

    @Volatile
    private var closed = false

    fun start() {
        // Bound in the constructor; accept happens in awaitCallback on the calling worker thread.
    }

    /**
     * Blocks until one callback request arrives or [timeoutMs] passes. Returns the raw
     * request target (e.g. `/oauth/callback?code=...`) or null on timeout / close.
     */
    fun awaitCallback(timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!closed) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (remaining <= 0) return null
            val socket = try {
                serverSocket.soTimeout = remaining
                serverSocket.accept()
            } catch (timeout: java.net.SocketTimeoutException) {
                return null
            } catch (closedError: java.io.IOException) {
                return null
            }
            val target = handle(socket)
            if (target != null && target.startsWith(path)) return target
        }
        return null
    }

    private fun handle(socket: Socket): String? = runCatching {
        socket.use { s ->
            s.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine().orEmpty()
            val target = requestLine.split(' ').getOrNull(1).orEmpty()
            val ok = target.startsWith(path)
            val title = if (ok) "登录完成" else "Vela"
            val message = if (ok) "可以回到 Vela 继续了。" else "没有找到登录回调。"
            val html = "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>$title</title><style>body{font-family:sans-serif;background:#f6f5f1;color:#222;" +
                "display:flex;align-items:center;justify-content:center;height:100vh;margin:0}" +
                ".card{background:#fff;border:1px solid #e5e2d9;border-radius:20px;padding:28px 32px;" +
                "text-align:center}h1{font-size:20px;margin:0 0 8px}p{margin:0;color:#666}</style></head>" +
                "<body><div class=\"card\"><h1>$title</h1><p>$message</p></div></body></html>"
            val bytes = html.toByteArray(Charsets.UTF_8)
            val header = "HTTP/1.1 ${if (ok) "200 OK" else "404 Not Found"}\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
            s.getOutputStream().apply {
                write(header.toByteArray(Charsets.US_ASCII))
                write(bytes)
                flush()
            }
            target
        }
    }.getOrNull()

    fun close() {
        closed = true
        runCatching { serverSocket.close() }
    }
}
