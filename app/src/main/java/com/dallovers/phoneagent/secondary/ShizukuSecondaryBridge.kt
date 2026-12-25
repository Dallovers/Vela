package com.dallovers.phoneagent.secondary

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

enum class ShizukuBridgeStatus(val label: String) {
    NOT_PAIRED("待配对无线调试"),
    PAIRING_LISTENING("等待输入配对码"),
    PAIRED_STOPPED("已配对 · 待启动"),
    STARTING("正在启动无线通道"),
    CONNECTED("内置无线通道已连接"),
}

data class ShizukuBridgeSnapshot(
    val status: ShizukuBridgeStatus = ShizukuBridgeStatus.NOT_PAIRED,
    val managedDisplayId: Int? = null,
    val paired: Boolean = false,
    val discoveredPairHost: String = "127.0.0.1",
    val discoveredPairPort: Int? = null,
    val detail: String = "在 Vela 内通过手机「无线调试」配对一次即可后台建屏。",
) {
    val isAvailable: Boolean
        get() = paired || status == ShizukuBridgeStatus.CONNECTED
    val isGranted: Boolean
        get() = status == ShizukuBridgeStatus.CONNECTED
    val isConnected: Boolean
        get() = status == ShizukuBridgeStatus.CONNECTED
}

/**
 * Dual-channel secondary display shell bridge:
 * 1. Silent Shizuku fast-path: if Shizuku is already running on a demo/dev phone, Vela silently
 *    binds [VelaDisplayShellService] with zero extra pairing or Wi-Fi requirement, without ever
 *    exposing Shizuku prompts or onboarding UI to regular users.
 * 2. Built-in zero-Shizuku Wireless Debugging ADB client ([VelaWirelessAdbClient]) + loopback
 *    [VelaShellDaemonMain] (`127.0.0.1:38941`) authenticated with a 256-bit random token.
 */
class ShizukuSecondaryBridge(
    context: Context,
    private val onStateChanged: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("vela_wireless_shell", Context.MODE_PRIVATE)
    private val adbClient = VelaWirelessAdbClient(appContext)
    private val _snapshot = MutableStateFlow(ShizukuBridgeSnapshot())
    val snapshot: StateFlow<ShizukuBridgeSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var pairingListening = false
    @Volatile
    private var starting = false
    @Volatile
    private var lastDiscoveredHost: String = "127.0.0.1"
    @Volatile
    private var lastDiscoveredPort: Int? = null
    @Volatile
    private var lastPingConnected: Boolean = false
    @Volatile
    private var lastManagedDisplayId: Int? = null

    // Silent Shizuku fast-path state (never advertised in regular-user UI)
    @Volatile
    private var shizukuService: IVelaDisplayShellService? = null
    @Volatile
    private var shizukuBindInFlight = false
    @Volatile
    private var shizukuPendingDeferred: CompletableDeferred<IVelaDisplayShellService?>? = null
    @Volatile
    private var shizukuPermissionRequested = false

    private val shizukuServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, VelaDisplayShellService::class.java.name),
        )
            .daemon(true)
            .processNameSuffix("vela_display_shell")
            .debuggable(false)
            .version(4)
    }

    private val shizukuServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val bound = service?.let { IVelaDisplayShellService.Stub.asInterface(it) }
            shizukuService = bound
            shizukuBindInFlight = false
            if (bound != null) {
                runCatching {
                    val activeId = bound.activeVirtualDisplayId
                    if (activeId > 0) lastManagedDisplayId = activeId
                }
            }
            shizukuPendingDeferred?.complete(bound)
            shizukuPendingDeferred = null
            refreshStatus()
            onStateChanged()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shizukuService = null
            shizukuBindInFlight = false
            shizukuPendingDeferred?.complete(null)
            shizukuPendingDeferred = null
            refreshStatus()
            onStateChanged()
        }
    }

    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener {
        if (isShizukuGranted()) {
            ensureShizukuBoundAsync()
        } else if (isShizukuBinderAlive() && !shizukuPermissionRequested) {
            shizukuPermissionRequested = true
            runCatching { Shizuku.requestPermission(REQUEST_CODE_SHIZUKU) }
        }
        refreshStatus()
        onStateChanged()
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        shizukuService = null
        shizukuBindInFlight = false
        shizukuPendingDeferred?.complete(null)
        shizukuPendingDeferred = null
        refreshStatus()
        onStateChanged()
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != REQUEST_CODE_SHIZUKU) return@OnRequestPermissionResultListener
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            ensureShizukuBoundAsync()
        }
        refreshStatus()
        onStateChanged()
    }

    private val authToken: String by lazy {
        val existing = prefs.getString(KEY_DAEMON_TOKEN, null)
        if (!existing.isNullOrBlank() && existing.length >= 32) {
            existing
        } else {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            val generated = bytes.joinToString("") { "%02x".format(it) }
            prefs.edit().putString(KEY_DAEMON_TOKEN, generated).apply()
            generated
        }
    }

    fun start() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener)
            Shizuku.addBinderDeadListener(shizukuBinderDeadListener)
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        }
        if (isShizukuGranted()) {
            ensureShizukuBoundAsync()
        }
        refreshStatus()
    }

    fun stop() {
        stopPairingDiscovery()
        runCatching {
            Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener)
            Shizuku.removeBinderDeadListener(shizukuBinderDeadListener)
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        }
    }

    fun isPaired(): Boolean = prefs.getBoolean(KEY_PAIRED, false)

    private fun isShizukuBinderAlive(): Boolean =
        runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /** Requests a fresh Shizuku binder when shizuku_server restarted while Vela stayed alive. */
    private suspend fun ensureShizukuBinderPolled() {
        if (isShizukuBinderAlive()) return
        val requested = runCatching {
            ShizukuProvider.requestBinderForNonProviderProcess(appContext)
            true
        }.getOrDefault(false)
        if (requested) {
            repeat(5) {
                if (isShizukuBinderAlive()) return
                delay(80)
            }
        }
    }

    private fun isShizukuGranted(): Boolean =
        isShizukuBinderAlive() && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    private fun isShizukuReady(): Boolean = isShizukuGranted()

    private fun ensureShizukuBoundAsync() {
        if (!isShizukuGranted()) return
        val existing = shizukuService
        if (existing != null && runCatching { existing.asBinder().isBinderAlive }.getOrDefault(false)) {
            return
        }
        if (shizukuBindInFlight) return
        shizukuBindInFlight = true
        runCatching {
            Shizuku.bindUserService(shizukuServiceArgs, shizukuServiceConnection)
        }.onFailure {
            shizukuBindInFlight = false
        }
    }

    private suspend fun awaitShizukuService(): IVelaDisplayShellService? {
        if (!isShizukuGranted()) return null
        val existing = shizukuService
        if (existing != null && runCatching { existing.asBinder().isBinderAlive }.getOrDefault(false)) {
            return existing
        }
        val deferred = CompletableDeferred<IVelaDisplayShellService?>()
        shizukuPendingDeferred = deferred
        shizukuBindInFlight = true
        val bindAttempt = runCatching {
            Shizuku.bindUserService(shizukuServiceArgs, shizukuServiceConnection)
        }
        if (bindAttempt.isFailure) {
            shizukuBindInFlight = false
            shizukuPendingDeferred = null
            return null
        }
        return withTimeoutOrNull(4500L) { deferred.await() }
    }

    fun startPairingDiscovery() {
        pairingListening = true
        lastDiscoveredPort = null
        adbClient.startPairingDiscovery { host, port ->
            lastDiscoveredHost = host
            lastDiscoveredPort = port
            refreshStatus()
            onStateChanged()
        }
        refreshStatus()
        onStateChanged()
    }

    fun stopPairingDiscovery() {
        pairingListening = false
        adbClient.stopPairingDiscovery()
        refreshStatus()
        onStateChanged()
    }

    /** Fast non-blocking status snapshot refresh (never blocks UI thread with socket I/O). */
    fun refreshStatus(): ShizukuBridgeSnapshot {
        val paired = isPaired()
        val shizukuReady = isShizukuReady()
        val connected = shizukuReady || lastPingConnected
        val next = when {
            connected -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.CONNECTED,
                managedDisplayId = lastManagedDisplayId,
                paired = true,
                discoveredPairHost = lastDiscoveredHost,
                discoveredPairPort = lastDiscoveredPort,
                detail = if (lastManagedDisplayId != null) {
                    "后台无线通道已连接 · 正在托管隐藏虚拟副屏 #$lastManagedDisplayId"
                } else {
                    "后台无线通道已连接 · 可一键创建后台隐藏虚拟副屏"
                },
            )
            starting -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.STARTING,
                paired = paired,
                discoveredPairHost = lastDiscoveredHost,
                discoveredPairPort = lastDiscoveredPort,
                detail = "正在连接本机无线调试并启动 Vela 后台守护进程…",
            )
            pairingListening -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.PAIRING_LISTENING,
                paired = paired,
                discoveredPairHost = lastDiscoveredHost,
                discoveredPairPort = lastDiscoveredPort,
                detail = if (lastDiscoveredPort != null) {
                    "已自动发现配对端口 $lastDiscoveredPort · 可在通知栏或下方直接输入 6 位配对码"
                } else {
                    "正在监听无线调试配对服务 · 请在系统「开发者选项 → 无线调试」点「使用配对码配对设备」"
                },
            )
            paired -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.PAIRED_STOPPED,
                paired = true,
                discoveredPairHost = lastDiscoveredHost,
                discoveredPairPort = lastDiscoveredPort,
                detail = "本机已完成配对（无需再配对）。确保「无线调试」开启后点「一键启动无线通道」即可。",
            )
            else -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.NOT_PAIRED,
                paired = false,
                discoveredPairHost = lastDiscoveredHost,
                discoveredPairPort = lastDiscoveredPort,
                detail = "首次在 Vela 内通过手机「无线调试」配对一次，即可启用后台隐藏副屏。",
            )
        }
        _snapshot.value = next
        return next
    }

    /** Probes silent Shizuku fast-path first, then local loopback daemon (`127.0.0.1:38941`). */
    suspend fun probeDaemon(): Boolean = withContext(Dispatchers.IO) {
        ensureShizukuBinderPolled()
        if (isShizukuGranted()) {
            val svc = awaitShizukuService()
            if (svc != null) {
                lastManagedDisplayId = runCatching { svc.activeVirtualDisplayId }.getOrDefault(-1).takeIf { it > 0 }
                refreshStatus()
                onStateChanged()
                return@withContext true
            }
        } else if (isShizukuBinderAlive() && !shizukuPermissionRequested) {
            shizukuPermissionRequested = true
            runCatching { Shizuku.requestPermission(REQUEST_CODE_SHIZUKU) }
        }
        val resp = sendRpc("ping")
        val alive = resp?.optBoolean("ok", false) == true
        lastPingConnected = alive
        lastManagedDisplayId = if (alive) resp?.optInt("activeDisplayId", -1)?.takeIf { it > 0 } else null
        refreshStatus()
        onStateChanged()
        alive
    }

    /** Pairs with Android Wireless Debugging once, then immediately starts Vela's local daemon. */
    suspend fun pairAndActivate(host: String, port: Int, pairingCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val pairResult = adbClient.pair(host, port, pairingCode)
        if (pairResult.isFailure) {
            val err = pairResult.exceptionOrNull()?.message ?: "无线调试配对失败"
            adbClient.postPairingStatusNotification("无线调试配对未通过", err)
            refreshStatus()
            onStateChanged()
            return@withContext Result.failure(IllegalStateException(err))
        }
        prefs.edit().putBoolean(KEY_PAIRED, true).apply()
        pairingListening = false
        adbClient.stopPairingDiscovery()
        adbClient.postPairingStatusNotification("无线调试配对成功", "正在自动启动 Vela 内置副屏通道…")

        val activateResult = activateDaemon()
        if (activateResult.isSuccess) {
            adbClient.postPairingStatusNotification("Vela 内置无线通道已就绪", "可回到 Vela 一键创建后台隐藏虚拟副屏")
        } else {
            val msg = activateResult.exceptionOrNull()?.message ?: "请回到 Vela 点“一键启动无线通道”"
            adbClient.postPairingStatusNotification("配对成功，待启动通道", msg)
        }
        activateResult
    }

    /** Connects via silent Shizuku fast-path if running, otherwise built-in Wireless ADB daemon. */
    suspend fun activateDaemon(
        explicitHost: String? = null,
        explicitPort: Int? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        ensureShizukuBinderPolled()
        if (isShizukuGranted()) {
            val svc = awaitShizukuService()
            if (svc != null) {
                lastManagedDisplayId = runCatching { svc.activeVirtualDisplayId }.getOrDefault(-1).takeIf { it > 0 }
                refreshStatus()
                onStateChanged()
                return@withContext Result.success(Unit)
            }
        } else if (isShizukuBinderAlive()) {
            shizukuPermissionRequested = true
            runCatching { Shizuku.requestPermission(REQUEST_CODE_SHIZUKU) }
            return@withContext Result.failure(IllegalStateException("请在弹出的授权框中点击允许后重试"))
        }

        if (probeDaemon()) return@withContext Result.success(Unit)
        starting = true
        refreshStatus()
        onStateChanged()
        try {
            val launched = adbClient.connectAndLaunchDaemon(
                token = authToken,
                daemonPort = VelaShellDaemonMain.DEFAULT_PORT,
                explicitHost = explicitHost,
                explicitPort = explicitPort,
            )
            if (launched.isFailure) {
                val raw = launched.exceptionOrNull()
                val rawMsg = raw?.message.orEmpty()
                val looksUnpaired = raw?.javaClass?.simpleName?.contains("Pairing", ignoreCase = true) == true ||
                    rawMsg.contains("BAD_CERTIFICATE", ignoreCase = true) ||
                    rawMsg.contains("certificate", ignoreCase = true) ||
                    rawMsg.contains("SSLHandshake", ignoreCase = true) ||
                    rawMsg.contains("pairing", ignoreCase = true)
                if (looksUnpaired) {
                    prefs.edit().putBoolean(KEY_PAIRED, false).apply()
                    return@withContext Result.failure(
                        IllegalStateException("本机无线调试尚未信任 Vela 证书（或配对已失效），请先点「开始配对 · 去无线调试」完成一次 6 位配对码配对。")
                    )
                }
                return@withContext Result.failure(
                    raw ?: IllegalStateException("连接本机无线调试失败")
                )
            }
            prefs.edit().putBoolean(KEY_PAIRED, true).apply()
            repeat(16) {
                if (probeDaemon()) {
                    return@withContext Result.success(Unit)
                }
                delay(220)
            }
            Result.failure(IllegalStateException("无线调试命令已发送，但守护进程尚未响应；OPPO/一加机型请确认已在开发者选项开启「禁止权限监控」"))
        } finally {
            starting = false
            refreshStatus()
            onStateChanged()
        }
    }

    suspend fun createVirtualDisplay(profile: VirtualDisplayProfile): Result<Int> = withContext(Dispatchers.IO) {
        awaitShizukuService()?.let { svc ->
            val displayId = runCatching {
                svc.createVirtualDisplay("VelaVirtualDisplay", profile.width, profile.height, profile.densityDpi)
            }.getOrDefault(-1)
            if (displayId > 0) {
                lastManagedDisplayId = displayId
                refreshStatus()
                onStateChanged()
                return@withContext Result.success(displayId)
            }
        }
        if (!lastPingConnected && !probeDaemon()) {
            return@withContext Result.failure(IllegalStateException("后台无线通道尚未启动，请先在副屏设置里配对或一键启动。"))
        }
        val resp = sendRpc(
            op = "create_display",
            params = mapOf(
                "name" to "VelaVirtualDisplay",
                "width" to profile.width,
                "height" to profile.height,
                "dpi" to profile.densityDpi,
            ),
        )
        val displayId = resp?.optInt("displayId", -1) ?: -1
        if (resp?.optBoolean("ok", false) != true || displayId <= 0) {
            val err = resp?.optString("error").orEmpty().ifBlank { "系统未返回有效虚拟副屏编号，请检查无线调试权限" }
            return@withContext Result.failure(IllegalStateException(err))
        }
        lastManagedDisplayId = displayId
        refreshStatus()
        onStateChanged()
        Result.success(displayId)
    }

    suspend fun destroyVirtualDisplay(displayId: Int = -1): Boolean = withContext(Dispatchers.IO) {
        awaitShizukuService()?.let { svc ->
            val ok = runCatching { svc.destroyVirtualDisplay(displayId) }.getOrDefault(false)
            if (ok) {
                lastManagedDisplayId = null
                refreshStatus()
                onStateChanged()
                return@withContext true
            }
        }
        if (!lastPingConnected && !probeDaemon()) return@withContext false
        val resp = sendRpc("destroy_display", mapOf("displayId" to displayId))
        val ok = resp?.optBoolean("destroyed", false) == true
        if (ok) lastManagedDisplayId = null
        refreshStatus()
        onStateChanged()
        ok
    }

    suspend fun launchPackageOnDisplay(displayId: Int, packageName: String, componentName: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            awaitShizukuService()?.let { svc ->
                val out = runCatching { svc.launchPackageOnDisplay(displayId, packageName, componentName) }
                    .getOrElse { "ERR:${it.message}" }
                return@withContext if (out.startsWith("OK:")) Result.success(out)
                else Result.failure(IllegalStateException(out))
            }
            if (!lastPingConnected && !probeDaemon()) {
                return@withContext Result.failure(IllegalStateException("后台无线通道未连接"))
            }
            val resp = sendRpc(
                "launch_package",
                buildMap {
                    put("displayId", displayId)
                    put("packageName", packageName)
                    if (!componentName.isNullOrBlank()) put("componentName", componentName)
                },
            )
            if (resp?.optBoolean("ok", false) == true) {
                Result.success(resp.optString("output", ""))
            } else {
                Result.failure(IllegalStateException(resp?.optString("error").orEmpty().ifBlank { "启动应用失败" }))
            }
        }

    suspend fun launchSettingsOnDisplay(displayId: Int): Result<String> =
        withContext(Dispatchers.IO) {
            awaitShizukuService()?.let { svc ->
                val out = runCatching { svc.launchSettingsOnDisplay(displayId) }
                    .getOrElse { "ERR:${it.message}" }
                return@withContext if (out.startsWith("OK:")) Result.success(out)
                else Result.failure(IllegalStateException(out))
            }
            if (!lastPingConnected && !probeDaemon()) {
                return@withContext Result.failure(IllegalStateException("后台无线通道未连接"))
            }
            val resp = sendRpc("launch_settings", mapOf("displayId" to displayId))
            if (resp?.optBoolean("ok", false) == true) {
                Result.success(resp.optString("output", ""))
            } else {
                Result.failure(IllegalStateException(resp?.optString("error").orEmpty().ifBlank { "打开设置失败" }))
            }
        }

    suspend fun sendKeyEventOnDisplay(displayId: Int, keyCode: Int): Boolean =
        withContext(Dispatchers.IO) {
            awaitShizukuService()?.let { svc ->
                return@withContext runCatching { svc.sendKeyEventOnDisplay(displayId, keyCode) }.getOrDefault(false)
            }
            if (!lastPingConnected && !probeDaemon()) return@withContext false
            sendRpc("key_event", mapOf("displayId" to displayId, "keyCode" to keyCode))?.optBoolean("ok", false) == true
        }

    suspend fun injectTapOnDisplay(displayId: Int, x: Int, y: Int): Boolean =
        withContext(Dispatchers.IO) {
            awaitShizukuService()?.let { svc ->
                return@withContext runCatching { svc.injectTapOnDisplay(displayId, x, y) }.getOrDefault(false)
            }
            if (!lastPingConnected && !probeDaemon()) return@withContext false
            sendRpc("tap", mapOf("displayId" to displayId, "x" to x, "y" to y))?.optBoolean("ok", false) == true
        }

    suspend fun injectSwipeOnDisplay(
        displayId: Int,
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        durationMs: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        awaitShizukuService()?.let { svc ->
            return@withContext runCatching {
                svc.injectSwipeOnDisplay(displayId, startX, startY, endX, endY, durationMs)
            }.getOrDefault(false)
        }
        if (!lastPingConnected && !probeDaemon()) return@withContext false
        sendRpc(
            "swipe",
            mapOf(
                "displayId" to displayId,
                "startX" to startX,
                "startY" to startY,
                "endX" to endX,
                "endY" to endY,
                "durationMs" to durationMs,
            ),
        )?.optBoolean("ok", false) == true
    }

    suspend fun pasteTextOnDisplay(displayId: Int, text: String): Boolean =
        withContext(Dispatchers.IO) {
            awaitShizukuService()?.let { svc ->
                return@withContext runCatching { svc.pasteTextOnDisplay(displayId, text) }.getOrDefault(false)
            }
            if (!lastPingConnected && !probeDaemon()) return@withContext false
            sendRpc("paste_text", mapOf("displayId" to displayId, "text" to text))?.optBoolean("ok", false) == true
        }

    suspend fun moveTopTaskToMainDisplay(sourceDisplayId: Int): Result<String> =
        withContext(Dispatchers.IO) {
            awaitShizukuService()?.let { svc ->
                val out = runCatching { svc.moveTopTaskToMainDisplay(sourceDisplayId) }
                    .getOrElse { "ERR:${it.message}" }
                return@withContext if (out.startsWith("OK:")) Result.success(out)
                else Result.failure(IllegalStateException(out))
            }
            if (!lastPingConnected && !probeDaemon()) {
                return@withContext Result.failure(IllegalStateException("后台无线通道未连接"))
            }
            val resp = sendRpc("move_top_task_to_main", mapOf("displayId" to sourceDisplayId))
            if (resp?.optBoolean("ok", false) == true) {
                Result.success(resp.optString("output", ""))
            } else {
                Result.failure(IllegalStateException(resp?.optString("error").orEmpty().ifBlank { "切回主屏失败" }))
            }
        }

    /**
     * Grants one of Vela's own permission gates ([QuickPermissionGrantPolicy.KINDS]) through the
     * privileged shell channel: the silent Shizuku user service first, then the loopback
     * Wireless-ADB daemon. Returns true when the shell invocation succeeded; callers still verify
     * the effective permission with `isQuickPermissionReady`.
     */
    suspend fun grantQuickPermission(kind: String): Boolean = withContext(Dispatchers.IO) {
        if (kind !in QuickPermissionGrantPolicy.KINDS) return@withContext false
        awaitShizukuService()?.let { svc ->
            val out = runCatching { svc.grantQuickPermission(kind) }.getOrNull()
            if (out != null) return@withContext out.startsWith("OK")
        }
        val params = mapOf("kind" to kind, "packageName" to appContext.packageName)
        var resp = sendRpc("grant_permission", params)
        if (resp?.optString("error", "").orEmpty().startsWith("unknown_op") == true) {
            // The daemon may still be running code from an older APK build: restart it once so the
            // new grant op becomes available, then retry.
            sendRpc("shutdown")
            delay(350)
            activateDaemon()
            resp = sendRpc("grant_permission", params)
        }
        resp?.optBoolean("ok", false) == true
    }

    private fun sendRpc(op: String, params: Map<String, Any> = emptyMap()): JSONObject? {
        return runCatching {
            val payload = JSONObject().apply {
                put("token", authToken)
                put("op", op)
                params.forEach { (k, v) -> put(k, v) }
            }
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", VelaShellDaemonMain.DEFAULT_PORT), 900)
                // Runtime grants run several `pm grant` commands back to back; give them headroom.
                socket.soTimeout = if (op == "grant_permission") 20_000 else 7_000
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                writer.write(payload.toString())
                writer.newLine()
                writer.flush()
                val reply = reader.readLine() ?: return null
                JSONObject(reply)
            }
        }.onFailure {
            if (op != "ping") {
                lastPingConnected = false
            }
        }.getOrNull()
    }

    companion object {
        private const val REQUEST_CODE_SHIZUKU = 20481
        private const val KEY_PAIRED = "wireless_adb_paired"
        private const val KEY_DAEMON_TOKEN = "daemon_auth_token"
    }
}
