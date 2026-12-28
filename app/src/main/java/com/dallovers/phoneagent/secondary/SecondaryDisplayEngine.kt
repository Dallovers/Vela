package com.dallovers.phoneagent.secondary

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

data class SecondaryEngineSnapshot(
    val displayStatus: SecondaryDisplayStatus = SecondaryDisplayStatus(),
    val shizuku: ShizukuBridgeSnapshot = ShizukuBridgeSnapshot(),
    val runningTask: Boolean = false,
    val activeDisplayId: Int? = null,
    val activePackage: String = "",
    val stepSummary: String = "",
    val stepCount: Int = 0,
    val previewBitmap: Bitmap? = null,
    val miniPreviewVisible: Boolean = false,
    val liveStreamMode: SecondaryStreamMode = SecondaryStreamMode.IDLE,
    val selectedProfile: VirtualDisplayProfile = VirtualDisplayProfile.STANDARD_HD,
    val autoDestroyIdle: Boolean = true,
    val queuedTasks: Int = 0,
    val notice: String = "",
)

/**
 * Core coordinator owned by Member A.
 * Implements [SecondaryDisplayExecutor], tracks live display hotplug/removal,
 * manages Shizuku untethered virtual display lifecycle, idle auto-sleep, and live preview frames.
 */
class SecondaryDisplayEngine(context: Context) : SecondaryDisplayExecutor {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("vela_secondary_engine", Context.MODE_PRIVATE)
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val taskQueueMutex = Mutex()
    private var idleDestroyJob: Job? = null
    @Volatile
    private var protectedForegroundActive = false

    val shizukuBridge = ShizukuSecondaryBridge(appContext) { refreshEnvironment() }

    private var onDisplayLostCallback: ((String) -> Unit)? = null
    private var taskRunner: (suspend (goal: String, targetPackage: String?, onStep: (Int, String) -> Unit) -> Result<String>)? = null

    private val initialProfile: VirtualDisplayProfile = run {
        val savedId = prefs.getString(KEY_PROFILE_ID, null)
        if (savedId != null) {
            VirtualDisplayProfile.byId(savedId)
        } else {
            val dm = appContext.resources.displayMetrics
            VirtualDisplayProfile.recommendedForDevice(
                mainWidthPx = dm.widthPixels,
                mainHeightPx = dm.heightPixels,
            )
        }
    }

    private val _snapshot = MutableStateFlow(
        SecondaryEngineSnapshot(
            selectedProfile = initialProfile,
            autoDestroyIdle = prefs.getBoolean(KEY_AUTO_DESTROY_IDLE, true),
        )
    )
    val snapshot: StateFlow<SecondaryEngineSnapshot> = _snapshot.asStateFlow()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            refreshEnvironment()
        }

        override fun onDisplayChanged(displayId: Int) {
            refreshEnvironment()
        }

        override fun onDisplayRemoved(displayId: Int) {
            val active = _snapshot.value
            val lostRunningDisplay = active.runningTask && active.activeDisplayId == displayId
            refreshEnvironment()
            if (lostRunningDisplay) {
                val msg = "副屏 #$displayId 已断开，任务已安全暂停，进度已保留。"
                _snapshot.update { it.copy(notice = msg, runningTask = false, activeDisplayId = null) }
                onDisplayLostCallback?.invoke(msg)
            }
        }
    }

    init {
        shizukuBridge.start()
        displayManager?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        refreshEnvironment()
        scope.launch { shizukuBridge.probeDaemon() }
    }

    fun bindControllerHooks(
        onDisplayLost: (String) -> Unit,
        runner: suspend (goal: String, targetPackage: String?, onStep: (Int, String) -> Unit) -> Result<String>,
    ) {
        onDisplayLostCallback = onDisplayLost
        taskRunner = runner
    }

    override fun currentStatus(): SecondaryDisplayStatus = refreshEnvironment()

    override suspend fun runTaskOnSecondary(
        goal: String,
        targetPackage: String?,
        onStep: (Int, String) -> Unit,
    ): Result<String> {
        val runner = taskRunner
            ?: return Result.failure(IllegalStateException("副屏执行引擎尚未绑定控制器"))
        if (protectedForegroundActive) {
            val msg = "当前正在使用微信或金融应用，为保护账号安全已暂停后台副屏任务"
            _snapshot.update { it.copy(notice = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        if (!targetPackage.isNullOrBlank() && SensitiveAppShield.isProtectedFromAutomation(targetPackage)) {
            val msg = SensitiveAppShield.blockReasonFor(targetPackage)
            _snapshot.update { it.copy(notice = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        _snapshot.update { it.copy(queuedTasks = it.queuedTasks + 1) }
        return try {
            taskQueueMutex.withLock {
                runner(goal, targetPackage, onStep)
            }
        } finally {
            _snapshot.update { it.copy(queuedTasks = (it.queuedTasks - 1).coerceAtLeast(0)) }
        }
    }

    fun refreshEnvironment(): SecondaryDisplayStatus {
        val shizuku = shizukuBridge.refreshStatus()
        val status = SecondaryDisplayDetector.inspect(
            context = appContext,
            managedDisplayId = shizuku.managedDisplayId,
            shizukuAvailable = shizuku.isAvailable,
            shizukuGranted = shizuku.isGranted,
        )
        _snapshot.update { current ->
            val visible = current.miniPreviewVisible && status.available
            val streamMode = if (visible) {
                SecondaryStreamModeSelector.choose(status, shizuku.isConnected, shizuku.isGranted)
            } else SecondaryStreamMode.IDLE
            current.copy(
                displayStatus = status,
                shizuku = shizuku,
                miniPreviewVisible = visible,
                liveStreamMode = streamMode,
            )
        }
        return status
    }

    fun selectProfile(profile: VirtualDisplayProfile) {
        prefs.edit().putString(KEY_PROFILE_ID, profile.id).apply()
        _snapshot.update { it.copy(selectedProfile = profile, notice = "已选择副屏规格：${profile.label}（${profile.densityDpi}dpi）") }
    }

    fun setAutoDestroyIdle(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DESTROY_IDLE, enabled).apply()
        _snapshot.update { it.copy(autoDestroyIdle = enabled) }
        if (!enabled) idleDestroyJob?.cancel()
    }

    fun setMiniPreviewVisible(visible: Boolean) {
        val status = refreshEnvironment()
        if (visible && !status.available) {
            _snapshot.update {
                it.copy(
                    miniPreviewVisible = false,
                    liveStreamMode = SecondaryStreamMode.IDLE,
                    notice = "当前没有已连接的副屏，无法开启实时直播小窗",
                )
            }
            return
        }
        val mode = if (visible) {
            SecondaryStreamModeSelector.choose(status, _snapshot.value.shizuku.isConnected, _snapshot.value.shizuku.isGranted)
        } else SecondaryStreamMode.IDLE
        _snapshot.update { it.copy(miniPreviewVisible = visible, liveStreamMode = mode) }
    }

    fun probeWirelessDaemonAsync() {
        scope.launch {
            shizukuBridge.probeDaemon()
            refreshEnvironment()
        }
    }

    fun startWirelessPairingDiscovery() {
        shizukuBridge.startPairingDiscovery()
        _snapshot.update { it.copy(notice = "已开启无线调试配对监听，请到「开发者选项 → 无线调试」点「使用配对码配对设备」") }
        refreshEnvironment()
    }

    fun stopWirelessPairingDiscovery() {
        shizukuBridge.stopPairingDiscovery()
        refreshEnvironment()
    }

    suspend fun pairAndActivateWirelessChannel(host: String, port: Int, pairingCode: String): Result<Unit> {
        _snapshot.update { it.copy(notice = "正在用手机自带的无线调试配对，马上就好…") }
        val result = shizukuBridge.pairAndActivate(host, port, pairingCode)
        refreshEnvironment()
        result.onSuccess {
            _snapshot.update { it.copy(notice = "配对成功！现在可以一键创建后台副屏了。") }
        }.onFailure { err ->
            _snapshot.update { it.copy(notice = err.message ?: "无线调试配对或启动失败") }
        }
        return result
    }

    suspend fun activateWirelessChannel(explicitHost: String? = null, explicitPort: Int? = null): Result<Unit> {
        _snapshot.update { it.copy(notice = "正在准备后台副屏…") }
        val result = shizukuBridge.activateDaemon(explicitHost, explicitPort)
        refreshEnvironment()
        result.onSuccess {
            _snapshot.update { it.copy(notice = "后台副屏已就绪，不用连电脑也能用") }
        }.onFailure { err ->
            _snapshot.update { it.copy(notice = err.message ?: "后台副屏没启动成功") }
        }
        return result
    }

    suspend fun createWirelessDisplay(): Result<SecondaryDisplayStatus> {
        if (protectedForegroundActive) {
            val msg = "当前正在使用微信或金融应用，为保护账号安全已暂停创建后台副屏"
            _snapshot.update { it.copy(notice = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        idleDestroyJob?.cancel()
        val profile = _snapshot.value.selectedProfile
        _snapshot.update { it.copy(notice = "正在创建后台副屏（${profile.specString}）…") }
        val created = shizukuBridge.createVirtualDisplay(profile)
        val displayId = created.getOrElse { error ->
            val msg = error.message ?: "创建后台副屏失败"
            _snapshot.update { it.copy(notice = msg) }
            return Result.failure(error)
        }
        repeat(15) {
            val status = refreshEnvironment()
            if (status.available && status.displayId == displayId) {
                _snapshot.update { it.copy(notice = "后台副屏 #$displayId 已建好（${profile.label}），不用连数据线") }
                return Result.success(status)
            }
            delay(150)
        }
        val status = refreshEnvironment()
        return if (status.available) {
            _snapshot.update { it.copy(notice = "后台副屏 #${status.displayId} 已就绪") }
            Result.success(status)
        } else {
            val err = IllegalStateException("虚拟副屏已申请但系统暂未上报，请点“刷新检测”确认。")
            _snapshot.update { it.copy(notice = err.message.orEmpty()) }
            Result.failure(err)
        }
    }

    suspend fun destroyWirelessDisplay(): Boolean {
        idleDestroyJob?.cancel()
        val activeId = _snapshot.value.shizuku.managedDisplayId ?: _snapshot.value.displayStatus.displayId ?: -1
        val ok = shizukuBridge.destroyVirtualDisplay(activeId)
        delay(200)
        refreshEnvironment()
        _snapshot.update {
            it.copy(
                previewBitmap = if (ok) null else it.previewBitmap,
                miniPreviewVisible = if (ok) false else it.miniPreviewVisible,
                notice = if (ok) "已关闭后台副屏，内存也释放了" else "当前副屏不是 Vela 建的（比如用电脑连接的），请在那边关闭",
            )
        }
        return ok
    }

    private var reclaimJob: Job? = null

    /**
     * Reclaims an orphaned VelaVirtualDisplay left behind by a previous shell service process
     * (e.g. after app update/restart) so 60 FPS hardware Surface streaming attaches cleanly.
     * Runs on engine scope so temporary display removal during handover never cancels recreation.
     */
    fun requestReclaimOrphanedWirelessDisplay(orphanDisplayId: Int): Boolean {
        if (protectedForegroundActive) {
            scope.launch { runCatching { shizukuBridge.destroyVirtualDisplay(orphanDisplayId) } }
            return false
        }
        if (reclaimJob?.isActive == true) return true
        idleDestroyJob?.cancel()
        reclaimJob = scope.launch {
            val wasPreviewVisible = _snapshot.value.miniPreviewVisible
            _snapshot.update { it.copy(notice = "发现上次没关掉的副屏 #$orphanDisplayId，正在自动接回（60fps）…") }
            shizukuBridge.destroyVirtualDisplay(orphanDisplayId)
            delay(280)
            val created = createWirelessDisplay()
            if (created.isSuccess && wasPreviewVisible) {
                setMiniPreviewVisible(true)
            }
        }
        return true
    }

    /**
     * Teleports the active task stack on [sourceDisplayId] directly to Display #0 (preserving
     * exact subpage/scroll/draft state via Shizuku `cmd activity display move-stack`), falling
     * back to launching [fallbackPackage] on Display #0 when Shizuku is unavailable.
     */
    suspend fun moveTopAppToMainDisplay(
        sourceDisplayId: Int,
        fallbackPackage: String = "",
        keepRunningTask: Boolean = false,
    ): Result<String> {
        if (sourceDisplayId <= Display.DEFAULT_DISPLAY) {
            return Result.failure(IllegalStateException("当前没有可切换的副屏"))
        }
        val moved = shizukuBridge.moveTopTaskToMainDisplay(sourceDisplayId)
        if (moved.isSuccess) {
            if (keepRunningTask) {
                onTaskMigratedToMainDisplay()
            } else {
                setMiniPreviewVisible(false)
                _snapshot.update { it.copy(notice = "已将副屏当前页面切到主屏，可直接操作") }
            }
            return Result.success("已将副屏当前页面切到主屏（${moved.getOrDefault("")}）")
        }
        val pkg = fallbackPackage.ifBlank { _snapshot.value.activePackage }.trim()
        if (pkg.isNotEmpty() && pkg != appContext.packageName) {
            val launchIntent = appContext.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                val launched = runCatching {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    val opts = ActivityOptions.makeBasic().apply {
                        launchDisplayId = Display.DEFAULT_DISPLAY
                    }
                    appContext.startActivity(launchIntent, opts.toBundle())
                    true
                }.getOrDefault(false)
                if (launched) {
                    if (keepRunningTask) {
                        onTaskMigratedToMainDisplay()
                    } else {
                        setMiniPreviewVisible(false)
                        _snapshot.update { it.copy(notice = "已在主屏打开副屏应用，可直接操作") }
                    }
                    return Result.success("已在主屏打开 $pkg")
                }
            }
        }
        val reason = moved.exceptionOrNull()?.message.orEmpty()
        val msg = if (reason.contains("no_task_on_display")) {
            "副屏当前暂无打开的应用页面"
        } else {
            "未能将副屏页面切到主屏：$reason"
        }
        _snapshot.update { it.copy(notice = msg) }
        return Result.failure(IllegalStateException(msg))
    }

    /**
     * Detaches the active task from the secondary display after the user teleports it to Display #0,
     * so secondary overlay hides cleanly and secondary idle/disconnect never interrupts the continuing AI task.
     */
    fun onTaskMigratedToMainDisplay() {
        idleDestroyJob?.cancel()
        _snapshot.update {
            it.copy(
                runningTask = false,
                activeDisplayId = null,
                miniPreviewVisible = false,
                liveStreamMode = SecondaryStreamMode.IDLE,
                notice = "已将副屏页面切到主屏，AI 任务未中断并继续在主屏执行",
            )
        }
    }

    /**
     * Ensures a valid secondary display is ready before running a secondary task.
     * Automatically provisions a hidden Vela virtual display via the built-in wireless daemon when ready.
     */
    suspend fun ensureSecondaryDisplayReady(): Result<SecondaryDisplayStatus> {
        idleDestroyJob?.cancel()
        val status = refreshEnvironment()
        if (status.available && status.displayId != null && status.displayId != Display.DEFAULT_DISPLAY) {
            return Result.success(status)
        }
        if (shizukuBridge.probeDaemon()) {
            return createWirelessDisplay()
        }
        if (shizukuBridge.isPaired()) {
            val activated = activateWirelessChannel()
            if (activated.isSuccess) {
                return createWirelessDisplay()
            }
        }
        val reason = when {
            shizukuBridge.isPaired() -> "后台副屏还没连上：到「手机操控」点“一键启动后台副屏”，或改用主屏操控。"
            else -> "后台副屏还没连上：到「手机操控 → 副屏引擎」用手机自带的「无线调试」配对一次，就能不用电脑；也可以改用主屏操控。"
        }
        _snapshot.update { it.copy(notice = reason) }
        return Result.failure(IllegalStateException(reason))
    }

    fun onTaskStarted(displayId: Int, title: String) {
        idleDestroyJob?.cancel()
        _snapshot.update {
            it.copy(
                runningTask = true,
                activeDisplayId = displayId,
                stepCount = 0,
                stepSummary = "副屏 #$displayId 启动：$title",
                notice = "",
            )
        }
    }

    fun updateLiveFrame(displayId: Int, sourceBitmap: Bitmap, packageName: String, step: Int, summary: String) {
        val thumbnail = scaleThumbnail(sourceBitmap)
        _snapshot.update { current ->
            current.copy(
                activeDisplayId = displayId,
                activePackage = packageName,
                stepCount = step,
                stepSummary = summary,
                previewBitmap = thumbnail,
            )
        }
    }

    /** Updates only the live preview thumbnail from the continuous polling loop without altering step logs. */
    fun updatePreviewFrameOnly(displayId: Int, sourceBitmap: Bitmap) {
        val thumbnail = scaleThumbnail(sourceBitmap, maxWidth = 420f)
        _snapshot.update { current ->
            if (current.displayStatus.displayId != displayId) current
            else current.copy(previewBitmap = thumbnail)
        }
    }

    fun onTaskEnded(summary: String = "") {
        val current = _snapshot.value
        _snapshot.update {
            it.copy(
                runningTask = false,
                activeDisplayId = null,
                stepSummary = summary.ifBlank { it.stepSummary },
            )
        }
        if (current.autoDestroyIdle && current.displayStatus.managedByVela) {
            scheduleIdleAutoDestroy()
        }
    }

    fun onScreenLocked() {
        val current = _snapshot.value
        if (current.runningTask) {
            val msg = "手机已锁屏，副屏任务已安全暂停，解锁后可核对继续。"
            _snapshot.update { it.copy(notice = msg, runningTask = false, activeDisplayId = null) }
            onDisplayLostCallback?.invoke(msg)
        }
    }

    /**
     * Unconditionally tears down any Vela-managed virtual display when the user enters
     * WeChat or a payment/banking app — even if a background task is running or queued —
     * so no active VirtualDisplay can ever trigger WeChat FLAG_SECURE / risk control.
     */
    fun onSensitiveForegroundAppEntered(packageName: String) {
        if (!SensitiveAppShield.isProtectedFromAutomation(packageName)) return
        protectedForegroundActive = true
        idleDestroyJob?.cancel()
        val snap = _snapshot.value
        if (snap.runningTask) {
            val msg = "检测到你切换到了微信或金融应用，为保护账号安全已立即暂停并关闭后台副屏。"
            _snapshot.update { it.copy(notice = msg, runningTask = false, activeDisplayId = null, miniPreviewVisible = false) }
            onDisplayLostCallback?.invoke(msg)
        }
        if (snap.displayStatus.managedByVela || snap.shizuku.managedDisplayId != null) {
            scope.launch {
                runCatching { destroyWirelessDisplay() }
            }
        }
    }

    /** Clears the protected-foreground latch only when a real non-system, non-IME app enters foreground. */
    fun onNonSensitiveForegroundAppEntered(packageName: String) {
        if (SensitiveAppShield.isProtectedFromAutomation(packageName)) return
        if (SensitiveAppShield.isTransientSystemPackage(packageName)) return
        protectedForegroundActive = false
    }

    fun isProtectedForegroundActive(): Boolean = protectedForegroundActive

    fun getPreferredOverlayWidthDp(): Int =
        SecondaryResizeCalculator.clampWidthDp(prefs.getInt(KEY_OVERLAY_WIDTH_DP, SecondaryResizeCalculator.COMPACT_WIDTH_DP))

    fun getPreferredOverlaySizeDp(displayWidth: Int, displayHeight: Int): Pair<Int, Int> {
        val savedW = prefs.getInt(KEY_OVERLAY_WIDTH_DP, -1)
        val savedH = prefs.getInt(KEY_OVERLAY_HEIGHT_DP, -1)
        return if (savedW > 0 && savedH > 0) {
            SecondaryResizeCalculator.clampSizeDp(savedW, savedH)
        } else {
            val baseW = if (savedW > 0) savedW else SecondaryResizeCalculator.COMPACT_WIDTH_DP
            SecondaryResizeCalculator.computeViewportSizeDp(baseW, displayWidth, displayHeight)
        }
    }

    fun savePreferredOverlaySizeDp(widthDp: Int, heightDp: Int) {
        val (clampedW, clampedH) = SecondaryResizeCalculator.clampSizeDp(widthDp, heightDp)
        prefs.edit()
            .putInt(KEY_OVERLAY_WIDTH_DP, clampedW)
            .putInt(KEY_OVERLAY_HEIGHT_DP, clampedH)
            .apply()
    }

    fun savePreferredOverlayWidthDp(widthDp: Int) {
        prefs.edit().putInt(KEY_OVERLAY_WIDTH_DP, SecondaryResizeCalculator.clampWidthDp(widthDp)).apply()
    }

    fun clearNotice() {
        _snapshot.update { it.copy(notice = "") }
    }

    private fun scheduleIdleAutoDestroy() {
        idleDestroyJob?.cancel()
        idleDestroyJob = scope.launch {
            delay(IDLE_AUTO_DESTROY_MS)
            val snap = _snapshot.value
            if (!snap.runningTask && snap.queuedTasks == 0 && snap.autoDestroyIdle && snap.displayStatus.managedByVela) {
                destroyWirelessDisplay()
                _snapshot.update { it.copy(notice = "后台副屏闲置了一会儿，已自动关闭省电") }
            }
        }
    }

    private fun scaleThumbnail(source: Bitmap, maxWidth: Float = 360f): Bitmap {
        val scale = minOf(1f, maxWidth / source.width.coerceAtLeast(1))
        val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    companion object {
        private const val KEY_PROFILE_ID = "profile_id"
        private const val KEY_AUTO_DESTROY_IDLE = "auto_destroy_idle"
        private const val KEY_OVERLAY_WIDTH_DP = "overlay_width_dp_v2"
        private const val KEY_OVERLAY_HEIGHT_DP = "overlay_height_dp_v2"
        private const val IDLE_AUTO_DESTROY_MS = 15_000L
    }
}
