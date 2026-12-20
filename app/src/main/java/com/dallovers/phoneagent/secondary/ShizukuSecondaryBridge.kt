package com.dallovers.phoneagent.secondary

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuBridgeStatus(val label: String) {
    NOT_INSTALLED("未安装 Shizuku"),
    NOT_RUNNING("Shizuku 未启动"),
    PERMISSION_REQUIRED("等待授权 Shizuku"),
    READY("Shizuku 已授权"),
    CONNECTED("无线通道已连接"),
}

data class ShizukuBridgeSnapshot(
    val status: ShizukuBridgeStatus = ShizukuBridgeStatus.NOT_INSTALLED,
    val managedDisplayId: Int? = null,
    val detail: String = "未检测到 Shizuku，可先用 USB scrcpy 建屏，或安装 Shizuku 开启无线调试拔线运行。",
) {
    val isAvailable: Boolean
        get() = status in setOf(
            ShizukuBridgeStatus.PERMISSION_REQUIRED,
            ShizukuBridgeStatus.READY,
            ShizukuBridgeStatus.CONNECTED,
        )
    val isGranted: Boolean
        get() = status in setOf(ShizukuBridgeStatus.READY, ShizukuBridgeStatus.CONNECTED)
    val isConnected: Boolean
        get() = status == ShizukuBridgeStatus.CONNECTED
}

/**
 * Manages the optional Shizuku UserService lifecycle safely without crashing when Shizuku is absent.
 */
class ShizukuSecondaryBridge(
    private val context: Context,
    private val onStateChanged: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val _snapshot = MutableStateFlow(ShizukuBridgeSnapshot())
    val snapshot: StateFlow<ShizukuBridgeSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var remote: IVelaDisplayShellService? = null
    @Volatile
    private var pendingBind: CompletableDeferred<IVelaDisplayShellService?>? = null
    private val surfaceMutex = Mutex()
    private var listenersRegistered = false

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(appContext, VelaDisplayShellService::class.java))
            .daemon(false)
            .processNameSuffix("vela_display_shell")
            .debuggable(false)
            .version(1)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
        onStateChanged()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        remote = null
        pendingBind?.complete(null)
        pendingBind = null
        refreshStatus()
        onStateChanged()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            refreshStatus()
            onStateChanged()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = binder?.let(IVelaDisplayShellService.Stub::asInterface)
            remote = service
            val activeId = runCatching { service?.activeVirtualDisplayId ?: -1 }.getOrDefault(-1)
                .takeIf { it > 0 }
            pendingBind?.complete(service)
            pendingBind = null
            _snapshot.value = ShizukuBridgeSnapshot(
                status = if (service != null) ShizukuBridgeStatus.CONNECTED else ShizukuBridgeStatus.READY,
                managedDisplayId = activeId,
                detail = if (activeId != null) {
                    "已连接 Shizuku 无线通道，当前托管虚拟副屏 #$activeId"
                } else {
                    "已连接 Shizuku 无线通道，可一键创建独立虚拟副屏"
                },
            )
            onStateChanged()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            pendingBind?.complete(null)
            pendingBind = null
            refreshStatus()
            onStateChanged()
        }
    }

    fun start() {
        if (!listenersRegistered) {
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
                listenersRegistered = true
            }
        }
        refreshStatus()
    }

    fun stop() {
        if (listenersRegistered) {
            runCatching {
                Shizuku.removeBinderReceivedListener(binderReceivedListener)
                Shizuku.removeBinderDeadListener(binderDeadListener)
                Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            }
            listenersRegistered = false
        }
        runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        remote = null
    }

    fun refreshStatus(): ShizukuBridgeSnapshot {
        val installed = isShizukuInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val next = when {
            !binderAlive && !installed -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.NOT_INSTALLED,
                detail = "未安装 Shizuku。可继续用 USB scrcpy 副屏，或安装 Shizuku 并通过手机无线调试启动以拔线运行。",
            )
            !binderAlive -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.NOT_RUNNING,
                detail = "已检测到 Shizuku，但服务尚未启动。请打开 Shizuku 并通过无线调试启动后刷新。",
            )
            !hasShizukuPermission() -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.PERMISSION_REQUIRED,
                detail = "Shizuku 已运行，点击“授权 Shizuku”后即可在手机本地一键创建无线虚拟副屏。",
            )
            remote != null -> {
                val activeId = runCatching { remote?.activeVirtualDisplayId ?: -1 }.getOrDefault(-1)
                    .takeIf { it > 0 }
                ShizukuBridgeSnapshot(
                    status = ShizukuBridgeStatus.CONNECTED,
                    managedDisplayId = activeId,
                    detail = if (activeId != null) {
                        "无线通道已连接 · 正在托管虚拟副屏 #$activeId"
                    } else {
                        "无线通道已连接 · 可一键创建独立虚拟副屏"
                    },
                )
            }
            else -> ShizukuBridgeSnapshot(
                status = ShizukuBridgeStatus.READY,
                detail = "Shizuku 已授权就绪，点击“一键创建无线副屏”或发起副屏任务时自动建立通道。",
            )
        }
        _snapshot.value = next
        return next
    }

    fun requestPermission(): Boolean {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            refreshStatus()
            return false
        }
        if (hasShizukuPermission()) {
            refreshStatus()
            return true
        }
        return runCatching {
            if (Shizuku.isPreV11()) false
            else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }
        }.getOrDefault(false)
    }

    suspend fun ensureConnected(): IVelaDisplayShellService? {
        remote?.let { existing ->
            if (runCatching { existing.asBinder().isBinderAlive }.getOrDefault(false)) return existing
            remote = null
        }
        val state = refreshStatus()
        if (!state.isGranted) return null
        val deferred = CompletableDeferred<IVelaDisplayShellService?>()
        pendingBind = deferred
        val bound = runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
            true
        }.getOrDefault(false)
        if (!bound) {
            pendingBind = null
            return null
        }
        return withTimeoutOrNull(4500L) { deferred.await() }
    }

    suspend fun createVirtualDisplay(profile: VirtualDisplayProfile): Result<Int> = withContext(Dispatchers.IO) {
        val service = ensureConnected()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku 无线通道未就绪，请先启动并授权 Shizuku。"))
        val displayId = runCatching {
            service.createVirtualDisplay(
                "VelaVirtualDisplay",
                profile.width,
                profile.height,
                profile.densityDpi,
            )
        }.getOrElse { error ->
            return@withContext Result.failure(IllegalStateException("创建无线虚拟副屏失败：${error.message ?: "未知错误"}"))
        }
        if (displayId <= 0) {
            return@withContext Result.failure(IllegalStateException("系统未返回有效的虚拟副屏编号，请确认无线调试/Shizuku 权限正常。"))
        }
        refreshStatus()
        onStateChanged()
        Result.success(displayId)
    }

    suspend fun destroyVirtualDisplay(displayId: Int = -1): Boolean = withContext(Dispatchers.IO) {
        val service = ensureConnected() ?: return@withContext false
        val ok = runCatching { service.destroyVirtualDisplay(displayId) }.getOrDefault(false)
        refreshStatus()
        onStateChanged()
        ok
    }

    suspend fun launchPackageOnDisplay(displayId: Int, packageName: String, componentName: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            val service = ensureConnected()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 通道未连接"))
            val reply = runCatching {
                service.launchPackageOnDisplay(displayId, packageName, componentName)
            }.getOrElse { error ->
                return@withContext Result.failure(error)
            }
            if (reply.startsWith("OK:")) Result.success(reply.removePrefix("OK:"))
            else Result.failure(IllegalStateException(reply))
        }

    suspend fun launchSettingsOnDisplay(displayId: Int): Result<String> =
        withContext(Dispatchers.IO) {
            val service = ensureConnected()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 通道未连接"))
            val reply = runCatching {
                service.launchSettingsOnDisplay(displayId)
            }.getOrElse { error ->
                return@withContext Result.failure(error)
            }
            if (reply.startsWith("OK:")) Result.success(reply.removePrefix("OK:"))
            else Result.failure(IllegalStateException(reply))
        }

    suspend fun sendKeyEventOnDisplay(displayId: Int, keyCode: Int): Boolean =
        withContext(Dispatchers.IO) {
            val service = ensureConnected() ?: return@withContext false
            runCatching { service.sendKeyEventOnDisplay(displayId, keyCode) }.getOrDefault(false)
        }

    suspend fun injectTapOnDisplay(displayId: Int, x: Int, y: Int): Boolean =
        withContext(Dispatchers.IO) {
            val service = ensureConnected() ?: return@withContext false
            runCatching { service.injectTapOnDisplay(displayId, x, y) }.getOrDefault(false)
        }

    suspend fun injectSwipeOnDisplay(
        displayId: Int,
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        durationMs: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        val service = ensureConnected() ?: return@withContext false
        runCatching { service.injectSwipeOnDisplay(displayId, startX, startY, endX, endY, durationMs) }.getOrDefault(false)
    }

    suspend fun pasteTextOnDisplay(displayId: Int, text: String): Boolean =
        withContext(Dispatchers.IO) {
            val service = ensureConnected() ?: return@withContext false
            runCatching { service.pasteTextOnDisplay(displayId, text) }.getOrDefault(false)
        }

    suspend fun moveTopTaskToMainDisplay(sourceDisplayId: Int): Result<String> =
        withContext(Dispatchers.IO) {
            val service = ensureConnected()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 通道未连接"))
            val reply = runCatching {
                service.moveTopTaskToMainDisplay(sourceDisplayId)
            }.getOrElse { error ->
                return@withContext Result.failure(error)
            }
            if (reply.startsWith("OK:")) Result.success(reply.removePrefix("OK:"))
            else Result.failure(IllegalStateException(reply))
        }

    suspend fun attachPreviewSurface(displayId: Int, surface: Surface): Boolean =
        withContext(Dispatchers.IO) {
            surfaceMutex.withLock {
                repeat(2) { attempt ->
                    val service = ensureConnected()
                    if (service != null && surface.isValid) {
                        val ok = runCatching { service.attachPreviewSurface(displayId, surface) }.getOrDefault(false)
                        if (ok) return@withLock true
                    }
                    if (attempt == 0) delay(180L)
                }
                false
            }
        }

    suspend fun detachPreviewSurface(displayId: Int): Boolean =
        withContext(Dispatchers.IO) {
            surfaceMutex.withLock {
                val service = remote ?: return@withLock false
                runCatching { service.detachPreviewSurface(displayId) }.getOrDefault(false)
            }
        }

    private fun hasShizukuPermission(): Boolean = runCatching {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun isShizukuInstalled(): Boolean = runCatching {
        appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201
    }
}
