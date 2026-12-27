package com.dallovers.phoneagent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class DeepSeekSignInStatus { SIGNED_OUT, WAITING_BROWSER, EXCHANGING, SIGNED_IN, FAILED }

data class DeepSeekAccountState(
    val status: DeepSeekSignInStatus = DeepSeekSignInStatus.SIGNED_OUT,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val balanceLabel: String = "",
    val error: String? = null,
)

/**
 * DeepSeek account browser sign-in bridge (DSH Go style, matching the open-source
 * `deepseek-ai/deepseek-harness` flow):
 *
 *  1. [startDeepSeekBrowserSignIn] opens a short-lived loopback server on
 *     `http://127.0.0.1:<port>/oauth/callback` (auto-closed on callback or timeout).
 *  2. PKCE S256 `auth_init` → system browser opens `platform.deepseek.com/dsh/authorize`
 *     so the password is typed only on DeepSeek's official page.
 *  3. The loopback callback's `code` is exchanged via `auth_exchange` and the resulting
 *     token is stored with Android Keystore AES-GCM ([DeepSeekTokenStore]).
 *  4. [refreshDeepSeekAccountAndBalance] reads the account balance; [signOutDeepSeekAccount]
 *     clears the token. [ModelClient]/[ChatClient] attach `x-dsh-auth-token` while signed in.
 */
class DeepSeekAccountBridge(
    context: Context,
    private val baseUrl: String = DeepSeekAuthProtocol.API_BASE,
    private val tokenStore: DeepSeekTokenStore = DeepSeekTokenStore(context),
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
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    @Volatile
    private var tokenCache: String? = tokenStore.loadToken()

    @Volatile
    private var activeServer: LoopbackCallbackServer? = null

    @Volatile
    private var signInJob: Job? = null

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

    /** Step 1-3: loopback callback + PKCE auth_init + browser authorize + auth_exchange. */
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
                server = LoopbackCallbackServer()
                server.start()
                activeServer = server
                val redirectUri = "http://127.0.0.1:${server.port}${DeepSeekAuthProtocol.CALLBACK_PATH}"
                val pkce = DeepSeekAuthProtocol.newPkce()
                val state = DeepSeekAuthProtocol.newState()
                val initial = DeepSeekAuthSession(
                    state = state,
                    codeVerifier = pkce.verifier,
                    codeChallenge = pkce.challenge,
                    redirectUri = redirectUri,
                    authorizeUrl = DeepSeekAuthProtocol.AUTHORIZE_URL,
                    port = server.port,
                )
                val initPayload = runCatching {
                    postJson(
                        "$baseUrl${DeepSeekAuthProtocol.AUTH_INIT_PATH}",
                        DeepSeekAuthProtocol.buildAuthInitBody(initial),
                    )
                }.getOrElse { failure ->
                    if (failure is CancellationException) throw failure
                    fail("连不上 DeepSeek（${failure.message?.take(60) ?: "网络不可用"}），请检查网络后再试。")
                    return@launch
                }
                if (initPayload.code !in 200..299) {
                    fail(DeepSeekAuthProtocol.exchangeError(initPayload.body, initPayload.code))
                    return@launch
                }
                val session = DeepSeekAuthProtocol.parseAuthInit(initPayload.body, initial)
                val authorizeUrl = session.authorizeUrl.ifBlank {
                    DeepSeekAuthProtocol.buildAuthorizeUrl(
                        redirectUri = session.redirectUri,
                        state = session.state,
                        codeChallenge = session.codeChallenge,
                    )
                }
                withContextMain {
                    runCatching { launchBrowser(authorizeUrl) }.onFailure {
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
                when (val callback = DeepSeekAuthProtocol.parseCallback(target, session.state)) {
                    is DeepSeekAuthProtocol.Callback.Failure -> {
                        fail(callback.message)
                        return@launch
                    }
                    DeepSeekAuthProtocol.Callback.Pending -> {
                        fail("登录回跳里没有拿到授权码，请重新试一次。")
                        return@launch
                    }
                    is DeepSeekAuthProtocol.Callback.Code -> {
                        _state.value = _state.value.copy(status = DeepSeekSignInStatus.EXCHANGING, busy = true, error = null)
                        val exchange = runCatching {
                            postJson(
                                "$baseUrl${DeepSeekAuthProtocol.AUTH_EXCHANGE_PATH}",
                                DeepSeekAuthProtocol.buildAuthExchangeBody(session, callback.code),
                            )
                        }.getOrElse { failure ->
                            if (failure is CancellationException) throw failure
                            fail("换取登录凭证失败（${failure.message?.take(60) ?: "网络不可用"}），请重新试一次。")
                            return@launch
                        }
                        val token = if (exchange.code in 200..299) DeepSeekAuthProtocol.extractToken(exchange.body) else null
                        if (token.isNullOrBlank()) {
                            fail(DeepSeekAuthProtocol.exchangeError(exchange.body, exchange.code))
                            return@launch
                        }
                        runCatching { tokenStore.saveToken(token) }.onFailure {
                            fail("登录凭证没能安全保存，请重试。")
                            return@launch
                        }
                        tokenCache = token
                        _state.value = DeepSeekAccountState(
                            status = DeepSeekSignInStatus.SIGNED_IN,
                            signedIn = true,
                            busy = false,
                        )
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

    /** Reads the current DeepSeek account balance for the signed-in token. */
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
        runCatching {
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}${DeepSeekAuthProtocol.BALANCE_PATH}")
                .header("Authorization", "Bearer $token")
                .header(DeepSeekAuthProtocol.DSH_TOKEN_HEADER, token)
                .get()
                .build()
            client.newCall(request).await()
        }.onSuccess { response ->
            if (response.code == 401 || response.code == 403) {
                signOutInternal()
                _state.value = DeepSeekAccountState(
                    status = DeepSeekSignInStatus.FAILED,
                    error = "DeepSeek 登录已过期，请重新登录。",
                )
                return
            }
            if (response.code !in 200..299) {
                _state.value = _state.value.copy(
                    signedIn = true,
                    status = DeepSeekSignInStatus.SIGNED_IN,
                    busy = false,
                    error = "余额暂时没查到（HTTP ${response.code}），稍后再试。",
                )
                return
            }
            val balance = DeepSeekAuthProtocol.parseBalance(response.body)
            _state.value = DeepSeekAccountState(
                status = DeepSeekSignInStatus.SIGNED_IN,
                signedIn = true,
                busy = false,
                balanceLabel = balance.label.ifBlank { "余额暂未返回" },
                error = if (balance.available == false) "账户余额不足，模型可能暂时不可用。" else null,
            )
        }.onFailure { failure ->
            if (failure is CancellationException) throw failure
            _state.value = _state.value.copy(
                signedIn = true,
                status = DeepSeekSignInStatus.SIGNED_IN,
                busy = false,
                error = "余额暂时没查到，请检查网络后再试。",
            )
        }
    }

    /** Cancels an in-progress browser sign-in without touching an existing signed-in token. */
    fun cancelDeepSeekSignIn() {
        val wasSignedIn = hasAccountSession()
        cancelActiveSignIn()
        _state.value = if (wasSignedIn) DeepSeekAccountState(
            status = DeepSeekSignInStatus.SIGNED_IN,
            signedIn = true,
        ) else DeepSeekAccountState()
    }

    /** Signs out and wipes the encrypted token from memory and Keystore-backed storage. */
    fun signOutDeepSeekAccount() {
        cancelActiveSignIn()
        signOutInternal()
        _state.value = DeepSeekAccountState()
    }

    private fun signOutInternal() {
        tokenCache = null
        runCatching { tokenStore.clear() }
    }

    private fun cancelActiveSignIn() {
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

    private suspend fun <T> withContextMain(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(Dispatchers.Main.immediate) { block() }

    private data class HttpResult(val code: Int, val body: String)

    private suspend fun postJson(url: String, body: String): HttpResult {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val response = client.newCall(request).await()
        return HttpResult(response.code, response.body)
    }

    private data class SimpleResponse(val code: Int, val body: String)

    private suspend fun Call.await(): SimpleResponse = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    if (continuation.isActive) continuation.resume(SimpleResponse(response.code, text))
                }
            }
        })
    }

    private companion object {
        const val CALLBACK_TIMEOUT_MS = 180_000L
    }
}

/**
 * Minimal one-shot loopback HTTP listener bound to [InetAddress.getLoopbackAddress] on an
 * ephemeral port. Waits for `GET /oauth/callback?...`, answers a small solid page and closes.
 */
internal class LoopbackCallbackServer(
    private val path: String = DeepSeekAuthProtocol.CALLBACK_PATH,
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
