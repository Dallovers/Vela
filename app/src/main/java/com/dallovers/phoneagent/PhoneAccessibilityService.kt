package com.dallovers.phoneagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.secondary.ConflictCheckResult
import com.dallovers.phoneagent.secondary.SecondaryBackPlan
import com.dallovers.phoneagent.secondary.SecondaryConflictGuard
import com.dallovers.phoneagent.secondary.SecondaryCoordinateScaler
import com.dallovers.phoneagent.secondary.SecondaryNavigationPlanner
import com.dallovers.phoneagent.secondary.SecondaryPreviewOverlay
import com.dallovers.phoneagent.secondary.SecondaryTouchGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ScreenFrame(
    val bitmap: Bitmap,
    val rotation: Int,
    val observation: ScreenObservation? = null,
    val editorIdentity: String? = null,
    val displayId: Int = Display.DEFAULT_DISPLAY,
)

// Only raised before an action has been dispatched. The agent can safely choose another action.
open class InputActionUnavailableException(message: String) : IllegalStateException(message)
class TextInputUnavailableException(message: String) : InputActionUnavailableException(message)

class PhoneAccessibilityService : AccessibilityService() {
    private val controller get() = (application as AgentApplication).controller
    private val secondaryEngine get() = (application as AgentApplication).secondaryEngine
    private val mascotOverlay by lazy { VelaMascotOverlay(this) }
    private var stopButton: View? = null
    private val overlayScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val questionOverlay by lazy { QuestionOverlay(this, controller) }
    private val previewOverlay by lazy { SecondaryPreviewOverlay(this, secondaryEngine, controller) }
    @Volatile
    private var inProtectedForeground: Boolean = false
    private var receiverRegistered = false
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                questionOverlay.conceal()
                previewOverlay.hide()
                secondaryEngine.onScreenLocked()
                mascotOverlay.setScreenOn(false)
            } else {
                questionOverlay.screenAvailable()
                mascotOverlay.setScreenOn(true)
            }
        }
    }
    private var lastInputDiagnostic = "尚未执行文字输入"
    private val screenReader = ScreenReader()
    private var screenSequence = 0L
    private var lastScreenshotAtMs = 0L
    private val screenshotMutex = Mutex()
    private val lastSecondaryTapByDisplay = mutableMapOf<Int, Pair<Int, Int>>()
    private var lastObservation: ScreenObservation? = null
    private var lastTargetDiagnostic = "尚未执行目标点击"
    private val windowManager get() = getSystemService(WindowManager::class.java)
    private val displayManager get() = getSystemService(DisplayManager::class.java)

    companion object {
        @Volatile
        private var instance: PhoneAccessibilityService? = null

        /** Recreates the mascot on request from the "呼叫奶龙" notification entry. */
        fun recallMascot(): Boolean = instance?.mascotOverlay?.let { overlay ->
            runCatching { overlay.attach() }
            overlay.recall()
            true
        } ?: false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (Build.VERSION.SDK_INT >= 33) {
            serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR }
        }
        controller.attach(this)
        instance = this
        runCatching { mascotOverlay.attach() }
        runCatching {
            mascotOverlay.setQuietHours((application as AgentApplication).ownerMemoryStore.profile.value.quietHours)
            val snapshot = secondaryEngine.snapshot.value
            mascotOverlay.setWorking(snapshot.runningTask || snapshot.queuedTasks > 0)
        }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(lockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(lockReceiver, filter)
            receiverRegistered = true
            overlayScope.launch { controller.state.collect { questionOverlay.render(it) } }
            overlayScope.launch {
                secondaryEngine.snapshot.collect {
                    previewOverlay.render(it)
                    runCatching { mascotOverlay.setWorking(it.runningTask || it.queuedTasks > 0) }
                }
            }
            overlayScope.launch {
                val app = application as AgentApplication
                mascotOverlay.applyMascotSettings(app.v05State.mascot.value)
                app.v05State.mascot.collect { settings ->
                    runCatching { mascotOverlay.applyMascotSettings(settings) }
                }
            }
        }
        questionOverlay.screenAvailable()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (SensitiveAppShield.shouldAutoHideOverlay(pkg)) {
            inProtectedForeground = true
            runCatching { mascotOverlay.setSuppressedByProtectedApp(true) }
            previewOverlay.hide()
            questionOverlay.clear()
            secondaryEngine.onSensitiveForegroundAppEntered(pkg)
            return
        }
        // Transient system UI / soft keyboard events while inside WeChat must NEVER re-show overlays.
        if (inProtectedForeground) {
            val isRealAppSwitch = event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                !SensitiveAppShield.isTransientSystemPackage(pkg)
            if (!isRealAppSwitch) return
            inProtectedForeground = false
            secondaryEngine.onNonSensitiveForegroundAppEntered(pkg)
            controller.onProtectedForegroundExited(pkg)
        } else if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            !SensitiveAppShield.isTransientSystemPackage(pkg)
        ) {
            secondaryEngine.onNonSensitiveForegroundAppEntered(pkg)
            controller.onProtectedForegroundExited(pkg)
        }
        runCatching { mascotOverlay.setSuppressedByProtectedApp(false) }
        questionOverlay.render(controller.state.value)
        runCatching {
            mascotOverlay.setQuietHours((application as AgentApplication).ownerMemoryStore.profile.value.quietHours)
        }
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        questionOverlay.render(controller.state.value, rebuild = true)
        runCatching { mascotOverlay.refreshPosition() }
    }
    fun hideQuestionControl() { questionOverlay.clear() }
    fun refreshQuestionControl() { questionOverlay.render(controller.state.value, rebuild = true) }

    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>?) {
        controller.dump(writer)
        writer.println("questionOverlayVisible=${questionOverlay.visible}")
        writer.println("secondaryPreviewVisible=${previewOverlay.visible}")
        writer.println("secondaryStreamMode=${previewOverlay.activeMode}")
        writer.println("secondaryTakeover=${previewOverlay.takeoverActive}")
        writer.println("secondaryStatus=${secondaryEngine.currentStatus()}")
        writer.println("input=$lastInputDiagnostic")
        writer.println("observation=${screenReader.diagnostic}")
        writer.println("target=$lastTargetDiagnostic")
        val findIndex = args?.indexOf("--find-target") ?: -1
        if (findIndex >= 0) {
            val label = args?.getOrNull(findIndex + 1)
            lastObservation?.targets?.filter { it.label == label }?.forEach {
                writer.println("matchedTarget=${it.id} source=${it.source} bounds=${it.bounds}")
            }
        }
        if (args?.contains("--keypad") == true) {
            val keys = applicationRoot()?.let(::numericKeypad)
            writer.println("keypad=${keys?.mapValues { it.value.toShortString() }}")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val editor = inputMethod?.currentInputEditorInfo
            writer.println("inputConnection=${inputMethod?.currentInputConnection != null} inputStarted=${inputMethod?.currentInputStarted} editorPackage=${editor?.packageName} inputType=${editor?.inputType}")
        }
    }
    override fun onInterrupt() { controller.interruptPhoneOperation("操作服务被系统中断，请核对当前页面。") }

    override fun onUnbind(intent: Intent?): Boolean {
        questionOverlay.clear()
        previewOverlay.hide()
        runCatching { mascotOverlay.detach() }
        if (instance === this) instance = null
        controller.detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        questionOverlay.clear()
        runCatching { mascotOverlay.detach() }
        if (instance === this) instance = null
        previewOverlay.destroy()
        hideStopControl()
        if (receiverRegistered) { unregisterReceiver(lockReceiver); receiverRegistered = false }
        overlayScope.cancel()
        controller.detach(this)
        screenReader.close()
        super.onDestroy()
    }

    fun isDisplayValid(displayId: Int): Boolean {
        if (displayId == Display.DEFAULT_DISPLAY) return true
        return displayManager?.getDisplay(displayId)?.isValid == true
    }

    fun rotation(displayId: Int = Display.DEFAULT_DISPLAY): Int {
        val display = displayManager?.getDisplay(displayId)
        if (display == null || !display.isValid) {
            if (displayId != Display.DEFAULT_DISPLAY) error("副屏已断开，任务已安全暂停")
            return Surface.ROTATION_0
        }
        return display.rotation
    }

    fun isProtectedForegroundActive(): Boolean =
        inProtectedForeground || SensitiveAppShield.isProtectedFromAutomation(foregroundPackage().orEmpty())

    fun foregroundPackage(displayId: Int = Display.DEFAULT_DISPLAY): String? =
        applicationRoot(displayId)?.packageName?.toString()

    suspend fun capture(targetDisplayId: Int = Display.DEFAULT_DISPLAY): ScreenFrame {
        val isSecondary = targetDisplayId != Display.DEFAULT_DISPLAY
        if (!isSecondary) {
            check(!questionOverlay.visible) { "请先回答浮层中的问题，再继续读取屏幕" }
        }
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            if (isSecondary) "手机已锁屏，副屏任务已安全暂停" else "手机已锁屏，请解锁后重新开始"
        }
        if (isSecondary) {
            check(isDisplayValid(targetDisplayId)) { "副屏已断开，任务已安全暂停" }
        } else {
            stopButton?.visibility = View.INVISIBLE
        }
        val activePkgBeforeCapture = foregroundPackage(targetDisplayId).orEmpty()
        assertNotProtectedForCapture(targetDisplayId, activePkgBeforeCapture)
        // v0.6 four-tier app access: 「只监听消息」/「禁止」 never allows screen reading.
        if (activePkgBeforeCapture.isNotBlank() && !GlobalAutonomyRuntime.allowsScreenRead(activePkgBeforeCapture)) {
            error(
                RuntimeAccessPolicy.screenReadBlockMessage(
                    GlobalAutonomyRuntime.decide(
                        activePkgBeforeCapture,
                        com.dallovers.phoneagent.autonomy.AppAccessAction.READ_SCREEN,
                    ),
                ),
            )
        }
        try {
            delay(if (isSecondary) 90 else 120)
            // Re-check right after delay to eliminate TOCTOU race if user switched into WeChat.
            assertNotProtectedForCapture(targetDisplayId)
            val rotationBefore = rotation(targetDisplayId)
            val bitmap = try {
                readDisplayBitmap(targetDisplayId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isSecondary && !isDisplayValid(targetDisplayId)) {
                    error("副屏已断开，任务已安全暂停")
                }
                throw failure
            }
            if (rotationBefore != rotation(targetDisplayId)) {
                bitmap.recycle()
                error(if (isSecondary) "副屏截图期间方向发生变化，任务已暂停" else "截图期间屏幕方向发生变化，请重新开始")
            }
            val root = applicationRoot(targetDisplayId)
            val packageName = root?.packageName?.toString().orEmpty()
            if (inProtectedForeground || SensitiveAppShield.isProtectedFromAutomation(packageName)) {
                bitmap.recycle()
                error(SensitiveAppShield.blockReasonFor(packageName.ifBlank { SensitiveAppShield.WECHAT_PACKAGE }))
            }
            val prefix = if (isSecondary) "d$targetDisplayId-" else "s"
            val screenId = "$prefix${SystemClock.elapsedRealtime().toString(36)}-${++screenSequence}"
            // The image has already been captured; keep the stop control available during OCR.
            if (!isSecondary) stopButton?.visibility = View.VISIBLE
            val dWindows = displayWindows(targetDisplayId)
            val imeWindowVisible = dWindows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val inputReady = isSecondary && hasActiveInputConnectionFor(packageName)
            val observation = screenReader.observe(
                bitmap = bitmap,
                root = root,
                area = contentArea(targetDisplayId, bitmap),
                packageName = packageName,
                keyboardVisible = imeWindowVisible || inputReady,
                id = screenId,
            )
            lastObservation = observation
            return ScreenFrame(bitmap, rotationBefore, observation, editorIdentity(targetDisplayId), targetDisplayId)
        } finally {
            if (!isSecondary) stopButton?.visibility = View.VISIBLE
        }
    }

    internal suspend fun captureDisplayBitmap(displayId: Int): Bitmap {
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "手机已锁屏" }
        assertNotProtectedForCapture(displayId)
        if (displayId != Display.DEFAULT_DISPLAY) {
            check(isDisplayValid(displayId)) { "副屏已断开" }
        }
        return readDisplayBitmap(displayId)
    }

    /**
     * Non-intrusive frame grabber for external secondary display live polling (~1 FPS).
     * Immediately yields if an AI step screenshot is already running, within the throttle window,
     * or while WeChat / banking apps are in foreground.
     */
    internal suspend fun tryCapturePreviewBitmap(displayId: Int): Bitmap? {
        if (displayId == Display.DEFAULT_DISPLAY || !isDisplayValid(displayId)) return null
        if (inProtectedForeground) return null
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return null
        val targetPkg = foregroundPackage(displayId).orEmpty()
        val mainPkg = foregroundPackage(Display.DEFAULT_DISPLAY).orEmpty()
        if (SensitiveAppShield.isProtectedFromAutomation(targetPkg) ||
            SensitiveAppShield.isProtectedFromAutomation(mainPkg)
        ) {
            return null
        }
        if (!screenshotMutex.tryLock()) return null
        return try {
            val elapsed = SystemClock.elapsedRealtime() - lastScreenshotAtMs
            if (lastScreenshotAtMs > 0L && elapsed in 0L..1049L) return null
            runCatching {
                readDisplayBitmapOnce(displayId).also {
                    lastScreenshotAtMs = SystemClock.elapsedRealtime()
                }
            }.getOrNull()
        } finally {
            screenshotMutex.unlock()
        }
    }

    internal suspend fun dispatchUserSecondaryGesture(displayId: Int, gesture: SecondaryTouchGesture) {
        check(displayId != Display.DEFAULT_DISPLAY) { "仅支持向副屏转发接管手势" }
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "手机已锁屏" }
        check(isDisplayValid(displayId)) { "副屏已断开" }
        val shizukuGranted = secondaryEngine.shizukuBridge.snapshot.value.isGranted
        when (gesture) {
            is SecondaryTouchGesture.Tap -> {
                val tx = gesture.x.toInt()
                val ty = gesture.y.toInt()
                lastSecondaryTapByDisplay[displayId] = tx to ty
                if (shizukuGranted && secondaryEngine.shizukuBridge.injectTapOnDisplay(displayId, tx, ty)) {
                    return
                }
            }
            is SecondaryTouchGesture.Swipe -> {
                if (shizukuGranted && secondaryEngine.shizukuBridge.injectSwipeOnDisplay(
                        displayId,
                        gesture.startX.toInt(),
                        gesture.startY.toInt(),
                        gesture.endX.toInt(),
                        gesture.endY.toInt(),
                        gesture.durationMs.toInt(),
                    )
                ) {
                    return
                }
            }
            is SecondaryTouchGesture.LongPress -> {
                val tx = gesture.x.toInt()
                val ty = gesture.y.toInt()
                lastSecondaryTapByDisplay[displayId] = tx to ty
                if (shizukuGranted && secondaryEngine.shizukuBridge.injectSwipeOnDisplay(
                        displayId, tx, ty, tx, ty, gesture.durationMs.toInt(),
                    )
                ) {
                    return
                }
            }
        }
        val path = Path()
        val durationMs = when (gesture) {
            is SecondaryTouchGesture.Tap -> {
                path.moveTo(gesture.x, gesture.y)
                80L
            }
            is SecondaryTouchGesture.LongPress -> {
                path.moveTo(gesture.x, gesture.y)
                gesture.durationMs
            }
            is SecondaryTouchGesture.Swipe -> {
                path.moveTo(gesture.startX, gesture.startY)
                path.lineTo(gesture.endX, gesture.endY)
                gesture.durationMs
            }
        }
        val description = GestureDescription.Builder()
            .setDisplayId(displayId)
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        dispatchGestureAwaited(description, isSecondary = true)
    }

    internal suspend fun dispatchUserSecondaryBack(displayId: Int) {
        check(displayId != Display.DEFAULT_DISPLAY) { "仅支持副屏返回" }
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "手机已锁屏" }
        check(isDisplayValid(displayId)) { "副屏已断开" }
        performSecondaryBack(displayId, frame = null)
    }

    internal suspend fun runSecondaryCalculator(calculation: SecondaryCalculation, onStep: (Int, Int) -> Unit): Int =
        SecondaryCalculatorPractice(this, screenReader, ::readDisplayBitmap).run(calculation, onStep)

    private suspend fun readDisplayBitmap(displayId: Int): Bitmap = screenshotMutex.withLock {
        repeat(3) { attempt ->
            val elapsed = SystemClock.elapsedRealtime() - lastScreenshotAtMs
            if (lastScreenshotAtMs > 0L && elapsed in 0L..349L) {
                delay(350L - elapsed)
            }
            try {
                return@withLock readDisplayBitmapOnce(displayId).also {
                    lastScreenshotAtMs = SystemClock.elapsedRealtime()
                }
            } catch (throttled: ScreenshotIntervalShortException) {
                if (attempt == 2) throw IllegalStateException(throttled.message)
                delay(650L)
            }
        }
        error("截图间隔过短，请稍后重试")
    }

    private class ScreenshotIntervalShortException : IllegalStateException("截图间隔过短，请稍后重试")

    /** Hard anti-risk-control chokepoint before any Accessibility takeScreenshot / gesture call. */
    private fun assertNotProtectedForCapture(displayId: Int, precheckedPkg: String = "") {
        if (inProtectedForeground) {
            error(SensitiveAppShield.blockReasonFor(SensitiveAppShield.WECHAT_PACKAGE))
        }
        if (SensitiveAppShield.isProtectedFromAutomation(precheckedPkg)) {
            error(SensitiveAppShield.blockReasonFor(precheckedPkg))
        }
        val mainPkg = foregroundPackage(Display.DEFAULT_DISPLAY).orEmpty()
        if (SensitiveAppShield.isProtectedFromAutomation(mainPkg)) {
            inProtectedForeground = true
            secondaryEngine.onSensitiveForegroundAppEntered(mainPkg)
            error(SensitiveAppShield.blockReasonFor(mainPkg))
        }
        if (displayId != Display.DEFAULT_DISPLAY) {
            val secPkg = foregroundPackage(displayId).orEmpty()
            if (SensitiveAppShield.isProtectedFromAutomation(secPkg)) {
                error(SensitiveAppShield.blockReasonFor(secPkg))
            }
        }
    }

    private suspend fun readDisplayBitmapOnce(displayId: Int): Bitmap = suspendCancellableCoroutine { continuation ->
        val blockError = runCatching { assertNotProtectedForCapture(displayId) }.exceptionOrNull()
        if (blockError != null) {
            if (continuation.isActive) continuation.resumeWithException(blockError)
            return@suspendCancellableCoroutine
        }
        takeScreenshot(displayId, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val buffer = result.hardwareBuffer
                try {
                    if (continuation.isActive) {
                        val wrapped = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            ?: error("截图解码失败，请重试")
                        val copy = try { wrapped.copy(Bitmap.Config.ARGB_8888, false) } finally { wrapped.recycle() }
                        checkNotNull(copy) { "截图内存不足，请结束其他应用后重试" }
                        continuation.resume(copy)
                    }
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                } finally { buffer.close() }
            }

            // API 34 adds the secure-window code, which the callback's IntDef omits.
            @SuppressLint("SwitchIntDef")
            override fun onFailure(errorCode: Int) {
                if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                    if (continuation.isActive) continuation.resumeWithException(ScreenshotIntervalShortException())
                    return
                }
                val message = when (errorCode) {
                    ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "请重新启用无障碍操作服务"
                    ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "当前页面受到系统保护，请切换到普通界面后重试"
                    else -> if (displayId != Display.DEFAULT_DISPLAY && !isDisplayValid(displayId)) {
                        "副屏已断开，任务已安全暂停"
                    } else {
                        "截图失败，错误码 $errorCode，请重新启用操作服务后重试"
                    }
                }
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(message))
            }
        })
    }

    suspend fun execute(
        action: AgentAction,
        frame: ScreenFrame? = null,
        targetDisplayId: Int = frame?.displayId ?: Display.DEFAULT_DISPLAY,
        skipCoordinateRecheck: Boolean = false,
    ) {
        val isSecondary = targetDisplayId != Display.DEFAULT_DISPLAY
        check(controller.state.value.sessions.none { it.status == SessionStatus.NEEDS_USER && it.question != null }) { "正在等待你的答复，手机操作已暂停" }
        check(!questionOverlay.visible) { "确认浮层还没收起，手机操作没有执行" }
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            if (isSecondary) "手机已锁屏，副屏任务已安全暂停" else "手机已锁屏，请解锁后继续"
        }
        if (isSecondary) {
            check(isDisplayValid(targetDisplayId)) { "副屏已断开，任务已安全暂停" }
        }
        if (action.kind == "open_app" && SensitiveAppShield.isProtectedFromAutomation(action.text)) {
            error(SensitiveAppShield.blockReasonFor(action.text))
        }
        if (action.kind == "open_app" && action.text.isNotBlank() && !GlobalAutonomyRuntime.allowsAutomation(action.text)) {
            error(
                RuntimeAccessPolicy.automationBlockMessage(
                    GlobalAutonomyRuntime.decide(
                        action.text,
                        com.dallovers.phoneagent.autonomy.AppAccessAction.OPEN_AND_ACT,
                    ),
                ),
            )
        }
        if (action.kind !in setOf("home", "back")) {
            val activePkg = foregroundPackage(targetDisplayId).orEmpty()
            if (SensitiveAppShield.isProtectedFromAutomation(activePkg)) {
                error(SensitiveAppShield.blockReasonFor(activePkg))
            }
            if (activePkg.isNotBlank() && !GlobalAutonomyRuntime.allowsAutomation(activePkg)) {
                error(
                    RuntimeAccessPolicy.automationBlockMessage(
                        GlobalAutonomyRuntime.decide(
                            activePkg,
                            com.dallovers.phoneagent.autonomy.AppAccessAction.OPEN_AND_ACT,
                        ),
                    ),
                )
            }
        }

        currentCoroutineContext().ensureActive()
        if (frame != null) check(frame.rotation == rotation(targetDisplayId)) {
            if (isSecondary) "副屏方向已变化，任务已暂停" else "屏幕方向已变化，请重新开始任务"
        }
        frame?.observation?.let { observed ->
            val exemptActions = if (isSecondary) {
                setOf("home", "back", "open_settings", "open_app", "wait", "finish")
            } else {
                setOf("home", "back", "open_settings", "wait", "finish")
            }
            if (action.kind !in exemptActions && observed.packageName.isNotEmpty() &&
                applicationRoot(targetDisplayId)?.packageName?.toString() != observed.packageName) {
                throw InputActionUnavailableException(
                    if (isSecondary) "副屏前台应用已变化，动作尚未执行，请重新观察副屏"
                    else "前台应用已变化，动作尚未执行，请重新观察屏幕"
                )
            }
        }
        when (action.kind) {
            "tap", "long_press", "swipe" -> {
                if (frame != null && !skipCoordinateRecheck) verifyCoordinateFrame(frame, action, targetDisplayId)
                val bounds = displayBounds(targetDisplayId, frame?.bitmap)
                val width = frame?.bitmap?.width ?: bounds.width()
                val height = frame?.bitmap?.height ?: bounds.height()
                val startPx = SecondaryCoordinateScaler.normalizedToPixel(action.x, width)
                val startPy = SecondaryCoordinateScaler.normalizedToPixel(action.y, height)
                val endPx = SecondaryCoordinateScaler.normalizedToPixel(action.endX, width)
                val endPy = SecondaryCoordinateScaler.normalizedToPixel(action.endY, height)
                val path = Path().apply {
                    moveTo(startPx, startPy)
                    if (action.kind == "swipe") {
                        lineTo(endPx, endPy)
                    }
                }
                val duration = when (action.kind) {
                    "tap" -> 80L
                    "long_press" -> maxOf(action.duration, ViewConfiguration.getLongPressTimeout().toLong() + 100)
                    else -> action.duration
                }
                val builder = GestureDescription.Builder()
                if (isSecondary) builder.setDisplayId(targetDisplayId)
                val gesture = builder.addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
                if (!isSecondary) stopButton?.visibility = View.INVISIBLE
                try {
                    delay(if (isSecondary) 40 else 80)
                    currentCoroutineContext().ensureActive()
                    if (isSecondary && !isDisplayValid(targetDisplayId)) {
                        error("副屏已断开，任务已安全暂停")
                    }
                    if (frame != null && frame.rotation != rotation(targetDisplayId)) {
                        throw InputActionUnavailableException("手势提交前屏幕方向已变化，未执行")
                    }
                    if (frame?.observation != null && frame.observation.packageName.isNotEmpty() &&
                        applicationRoot(targetDisplayId)?.packageName?.toString() != frame.observation.packageName) {
                        throw InputActionUnavailableException(
                            if (isSecondary) "手势提交前副屏应用已变化，未执行" else "手势提交前应用已变化，未执行"
                        )
                    }
                    if (isSecondary) {
                        if (action.kind != "swipe") {
                            lastSecondaryTapByDisplay[targetDisplayId] = startPx.toInt() to startPy.toInt()
                        }
                        val shizukuInjected = if (secondaryEngine.shizukuBridge.snapshot.value.isGranted) {
                            when (action.kind) {
                                "tap" -> secondaryEngine.shizukuBridge.injectTapOnDisplay(
                                    targetDisplayId, startPx.toInt(), startPy.toInt(),
                                )
                                "swipe" -> secondaryEngine.shizukuBridge.injectSwipeOnDisplay(
                                    targetDisplayId, startPx.toInt(), startPy.toInt(), endPx.toInt(), endPy.toInt(), duration.toInt(),
                                )
                                "long_press" -> secondaryEngine.shizukuBridge.injectSwipeOnDisplay(
                                    targetDisplayId, startPx.toInt(), startPy.toInt(), startPx.toInt(), startPy.toInt(), duration.toInt(),
                                )
                                else -> false
                            }
                        } else false
                        if (!shizukuInjected) {
                            dispatchGestureAwaited(gesture, isSecondary = true)
                        }
                    } else {
                        dispatchGestureAwaited(gesture, isSecondary = false)
                    }
                } finally {
                    if (!isSecondary) stopButton?.visibility = View.VISIBLE
                }
            }
            "back" -> {
                if (!isSecondary) {
                    check(performGlobalAction(GLOBAL_ACTION_BACK)) { "系统未接受返回动作" }
                } else {
                    performSecondaryBack(targetDisplayId, frame)
                }
            }
            "home" -> {
                if (!isSecondary) {
                    check(performGlobalAction(GLOBAL_ACTION_HOME)) { "系统未接受回桌面动作" }
                } else {
                    performSecondaryHome(targetDisplayId)
                }
            }
            "open_settings" -> openSettings(targetDisplayId)
            "open_app" -> openApp(action.text, targetDisplayId)
            "type_text" -> {
                if (!isSecondary && frame != null && frame.editorIdentity != editorIdentity(targetDisplayId)) {
                    throw TextInputUnavailableException("观察之后输入焦点已变化，未填写文字，请重新点击输入框")
                }
                typeText(action.text, targetDisplayId)
            }
            "tap_element" -> tapElement(action, frame, targetDisplayId)
            "scroll" -> scroll(action, frame, targetDisplayId)
            "tap_key" -> {
                val bounds = applicationRoot(targetDisplayId)?.let(::numericKeypad)?.get(action.text)
                    ?: throw InputActionUnavailableException("没有找到可唯一定位的数字键 ${action.text}，请根据截图使用 tap 点击对应按键")
                val screen = displayBounds(targetDisplayId, frame?.bitmap)
                controller.log("按键定位 · ${action.text} · ${bounds.toShortString()}")
                execute(
                    AgentAction(
                        kind = "tap",
                        reason = action.reason,
                        x = SecondaryCoordinateScaler.pixelToNormalized(bounds.exactCenterX().toDouble(), screen.width()),
                        y = SecondaryCoordinateScaler.pixelToNormalized(bounds.exactCenterY().toDouble(), screen.height()),
                    ),
                    frame = frame,
                    targetDisplayId = targetDisplayId,
                )
            }
            "wait" -> delay(action.duration)
            "finish" -> Unit
        }
    }

    private suspend fun dispatchGestureAwaited(gesture: GestureDescription, isSecondary: Boolean) {
        if (inProtectedForeground) {
            error(SensitiveAppShield.blockReasonFor(SensitiveAppShield.WECHAT_PACKAGE))
        }
        val mainPkg = foregroundPackage(Display.DEFAULT_DISPLAY).orEmpty()
        if (SensitiveAppShield.isProtectedFromAutomation(mainPkg)) {
            inProtectedForeground = true
            secondaryEngine.onSensitiveForegroundAppEntered(mainPkg)
            error(SensitiveAppShield.blockReasonFor(mainPkg))
        }
        val timeoutMs = if (isSecondary) 4000L else 10000L
        try {
            withTimeout(timeoutMs) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(
                                    IllegalStateException(if (isSecondary) "副屏手势被系统中断" else "手势被中断，请重新开始")
                                )
                            }
                        }
                    }, null)
                    if (!accepted && continuation.isActive) {
                        continuation.resumeWithException(
                            IllegalStateException(if (isSecondary) "系统未接受副屏手势，请检查副屏连接" else "系统暂时无法执行手势，请重试")
                        )
                    }
                }
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            error(if (isSecondary) "副屏手势未收到系统回执，任务已暂停" else "手势未收到系统回执，请重试")
        }
    }

    private suspend fun performSecondaryBack(displayId: Int, frame: ScreenFrame?) {
        val bounds = displayBounds(displayId, frame?.bitmap)
        val targets = frame?.observation?.targets.orEmpty()
        val plan = SecondaryNavigationPlanner.planBack(
            displayId = displayId,
            shizukuConnected = secondaryEngine.shizukuBridge.snapshot.value.isConnected,
            targets = targets,
            displayWidth = bounds.width(),
            displayHeight = bounds.height(),
        )
        when (plan) {
            is SecondaryBackPlan.ShizukuKeyEvent -> {
                if (secondaryEngine.shizukuBridge.sendKeyEventOnDisplay(plan.displayId, plan.keyCode)) {
                    controller.log("副屏 #$displayId 已发送独立返回键（内置无线通道，不影响主屏）")
                    return
                }
                // Fallback to UI back control or secondary edge swipe without touching main display.
                val fallback = SecondaryNavigationPlanner.planBack(
                    displayId = displayId,
                    shizukuConnected = false,
                    targets = targets,
                    displayWidth = bounds.width(),
                    displayHeight = bounds.height(),
                )
                executeNonShellBackPlan(displayId, fallback)
            }
            else -> executeNonShellBackPlan(displayId, plan)
        }
    }

    private suspend fun executeNonShellBackPlan(displayId: Int, plan: SecondaryBackPlan) {
        when (plan) {
            is SecondaryBackPlan.TapBackControl -> {
                val root = applicationRoot(displayId)
                val node = screenReader.nativeNode(root, plan.target)
                if (node != null && node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    controller.log("副屏 #$displayId 已点击应用内返回控件「${plan.target.label}」")
                    return
                }
                val path = Path().apply {
                    moveTo(plan.target.bounds.centerX.toFloat(), plan.target.bounds.centerY.toFloat())
                }
                val gesture = GestureDescription.Builder()
                    .setDisplayId(displayId)
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 80L))
                    .build()
                dispatchGestureAwaited(gesture, isSecondary = true)
                controller.log("副屏 #$displayId 已点击顶部返回位置（保护主屏）")
            }
            is SecondaryBackPlan.EdgeSwipeBack -> {
                val path = Path().apply {
                    moveTo(plan.startX, plan.y)
                    lineTo(plan.endX, plan.y)
                }
                val gesture = GestureDescription.Builder()
                    .setDisplayId(displayId)
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 220L))
                    .build()
                dispatchGestureAwaited(gesture, isSecondary = true)
                controller.log("副屏 #$displayId 已执行副屏左边缘返回手势（保护主屏）")
            }
            is SecondaryBackPlan.ShizukuKeyEvent -> Unit
        }
    }

    private suspend fun performSecondaryHome(displayId: Int) {
        if (secondaryEngine.shizukuBridge.snapshot.value.isConnected &&
            secondaryEngine.shizukuBridge.sendKeyEventOnDisplay(displayId, SecondaryBackPlan.KEYCODE_HOME)) {
            controller.log("副屏 #$displayId 已发送副屏桌面键（内置无线通道，不影响主屏）")
            return
        }
        throw InputActionUnavailableException("副屏模式下为保护主屏不调用全局回桌面；请直接使用 open_app 打开目标应用，或使用 back 返回上一页")
    }

    private fun displayWindows(displayId: Int): List<AccessibilityWindowInfo> {
        val byDisplay = windowsOnAllDisplays.get(displayId)
        if (!byDisplay.isNullOrEmpty()) return byDisplay
        return if (displayId == Display.DEFAULT_DISPLAY) {
            windows.filter { it.displayId == Display.DEFAULT_DISPLAY }
        } else {
            emptyList()
        }
    }

    private fun displayBounds(displayId: Int, fallbackBitmap: Bitmap? = null): Rect {
        if (displayId == Display.DEFAULT_DISPLAY) {
            return windowManager.maximumWindowMetrics.bounds
        }
        if (fallbackBitmap != null && fallbackBitmap.width > 0 && fallbackBitmap.height > 0) {
            return Rect(0, 0, fallbackBitmap.width, fallbackBitmap.height)
        }
        val display = displayManager?.getDisplay(displayId)
        if (display != null && display.isValid) {
            runCatching {
                val ctx = createDisplayContext(display)
                val wmBounds = ctx.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
                if (wmBounds != null && !wmBounds.isEmpty) return wmBounds
            }
            runCatching {
                val mode = display.mode
                if (mode != null && mode.physicalWidth > 0 && mode.physicalHeight > 0) {
                    val swapped = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
                    return if (swapped) Rect(0, 0, mode.physicalHeight, mode.physicalWidth)
                    else Rect(0, 0, mode.physicalWidth, mode.physicalHeight)
                }
            }
        }
        return Rect(0, 0, 720, 1280)
    }

    private fun contentArea(displayId: Int = Display.DEFAULT_DISPLAY, bitmap: Bitmap? = null): Rect {
        if (displayId == Display.DEFAULT_DISPLAY) {
            val metrics = windowManager.maximumWindowMetrics
            val screen = metrics.bounds
            val insets = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars())
            val area = Rect(
                screen.left + insets.left, screen.top + insets.top,
                screen.right - insets.right, screen.bottom - insets.bottom,
            )
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.let {
                val app = Rect().also(it::getBoundsInScreen)
                if (!app.isEmpty) check(area.intersect(app)) { "当前应用不在可操作区域" }
            }
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let {
                val ime = Rect().also(it::getBoundsInScreen)
                if (ime.top > area.top && ime.top < area.bottom) area.bottom = ime.top
            }
            return area
        }
        val screen = displayBounds(displayId, bitmap)
        val area = Rect(screen)
        val dWindows = displayWindows(displayId)
        val appWindow = dWindows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?: dWindows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
            ?: dWindows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        appWindow?.let {
            val app = Rect().also(it::getBoundsInScreen)
            if (!app.isEmpty && Rect.intersects(area, app)) {
                area.intersect(app)
            }
        }
        dWindows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let {
            val ime = Rect().also(it::getBoundsInScreen)
            if (ime.top > area.top && ime.top < area.bottom) area.bottom = ime.top
        }
        return area
    }

    private suspend fun tapElement(action: AgentAction, frame: ScreenFrame?, displayId: Int) {
        val expected = frame?.observation ?: throw InputActionUnavailableException("缺少目标所属的屏幕观察")
        if (action.screenId != expected.id) throw InputActionUnavailableException("目标来自旧屏幕，已拒绝点击，请重新观察")
        val target = expected.targets.singleOrNull { it.id == action.targetId }
            ?: throw InputActionUnavailableException("本次屏幕没有这个目标编号，请使用当前列表中的编号")
        if (target.source == "native" && target.role == "control") {
            val root = applicationRoot(displayId)
            val freshKeyboard = displayWindows(displayId).any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val current = screenReader.nativeTargets(root, contentArea(displayId, frame.bitmap)).singleOrNull(target::matches)
            if (root?.packageName?.toString() != expected.packageName || freshKeyboard != expected.keyboardVisible || current == null) {
                throw InputActionUnavailableException("原生控件、前台窗口或键盘已变化，未点击")
            }
            val node = screenReader.nativeNode(root, current)
                ?: throw InputActionUnavailableException("原生控件已失效或不唯一，未点击")
            currentCoroutineContext().ensureActive()
            if (node.isClickable) {
                if (displayId != Display.DEFAULT_DISPLAY) {
                    lastSecondaryTapByDisplay[displayId] = current.bounds.centerX.toInt() to current.bounds.centerY.toInt()
                }
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    lastTargetDiagnostic = "display=$displayId screen=${expected.id} id=${target.id} source=native rechecked=true"
                    controller.log("目标点击已复核 · ${target.id} · 原生控件方式" + if (displayId != Display.DEFAULT_DISPLAY) "（副屏 #$displayId）" else "")
                    return
                }
                // performAction 返回 false 表示系统没有执行该动作。部分控件（如设置页搜索框）
                // 标记了 clickable 却拒绝 ACTION_CLICK，此时降级为坐标点击，避免整条路径不可用。
                // 若刚才那下其实已生效，重新观察时会因目标或画面已变化被拒绝，不会重复点击。
                controller.log("原生点击未确认 · ${target.id} · 已降级为坐标点击")
            }
        }
        val fresh = capture(displayId)
        try {
            val current = fresh.observation?.let { expected.findUnchangedTarget(target, it) }
                ?: throw InputActionUnavailableException("目标文字、位置或输入法状态已变化，已拒绝旧位置点击，请重新观察")
            lastTargetDiagnostic = "display=$displayId screen=${expected.id} id=${target.id} source=${current.source} bounds=${current.bounds} rechecked=true"
            controller.log("目标点击已复核 · ${target.id} · ${current.source} · (${current.bounds.centerX.toInt()},${current.bounds.centerY.toInt()})" +
                if (displayId != Display.DEFAULT_DISPLAY) " · 副屏 #$displayId" else "")
            currentCoroutineContext().ensureActive()
            if (applicationRoot(displayId)?.packageName?.toString() != expected.packageName) {
                throw InputActionUnavailableException("点击前应用已变化，未执行")
            }
            if (current.source == "native") {
                val node = screenReader.nativeNode(applicationRoot(displayId), current)
                    ?: throw InputActionUnavailableException("原生控件已失效或不唯一，未点击")
                if (node.isClickable) {
                    if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        controller.log("目标点击已提交 · 原生控件方式")
                        return
                    }
                    controller.log("原生点击未确认 · ${target.id} · 已降级为坐标点击")
                }
            }
            execute(
                AgentAction(
                    kind = "tap",
                    reason = action.reason,
                    x = SecondaryCoordinateScaler.pixelToNormalized(current.bounds.centerX, fresh.bitmap.width),
                    y = SecondaryCoordinateScaler.pixelToNormalized(current.bounds.centerY, fresh.bitmap.height),
                ),
                frame = fresh,
                targetDisplayId = displayId,
                skipCoordinateRecheck = true,
            )
        } finally { fresh.bitmap.recycle() }
    }

    private suspend fun verifyCoordinateFrame(frame: ScreenFrame, action: AgentAction, displayId: Int) {
        val expected = frame.observation ?: return
        val fresh = capture(displayId)
        try {
            val current = fresh.observation
            if (current == null || expected.packageName != current.packageName ||
                expected.keyboardVisible != current.keyboardVisible || !similarPixels(frame.bitmap, fresh.bitmap) ||
                (action.kind != "swipe" && !sameTapRegion(frame.bitmap, fresh.bitmap, action.x, action.y))) {
                throw InputActionUnavailableException("画面或键盘布局已变化，旧坐标未执行，请重新观察并优先选择目标编号")
            }
        } finally { fresh.bitmap.recycle() }
    }

    private fun sameTapRegion(before: Bitmap, after: Bitmap, normalizedX: Double, normalizedY: Double): Boolean {
        if (before.width != after.width || before.height != after.height) return false
        val x = (normalizedX * (before.width - 1)).toInt()
        val y = (normalizedY * (before.height - 1)).toInt()
        var difference = 0L
        var count = 0
        for (dx in -30..30 step 6) for (dy in -30..30 step 6) {
            val px = (x + dx).coerceIn(0, before.width - 1)
            val py = (y + dy).coerceIn(0, before.height - 1)
            val a = before.getPixel(px, py); val b = after.getPixel(px, py)
            difference += kotlin.math.abs(Color.red(a) - Color.red(b)) + kotlin.math.abs(Color.green(a) - Color.green(b)) + kotlin.math.abs(Color.blue(a) - Color.blue(b))
            count += 3
        }
        return difference.toDouble() / count < 12.0
    }

    private fun similarPixels(before: Bitmap, after: Bitmap): Boolean {
        if (before.width != after.width || before.height != after.height) return false
        var difference = 0L
        var count = 0
        for (row in 5..45) for (column in 1..23) {
            val x = column * (before.width - 1) / 24
            val y = row * (before.height - 1) / 48
            val a = before.getPixel(x, y)
            val b = after.getPixel(x, y)
            difference += kotlin.math.abs(Color.red(a) - Color.red(b)) +
                kotlin.math.abs(Color.green(a) - Color.green(b)) + kotlin.math.abs(Color.blue(a) - Color.blue(b))
            count += 3
        }
        return difference.toDouble() / count < 5.0
    }

    private suspend fun scroll(action: AgentAction, frame: ScreenFrame?, displayId: Int) {
        val screen = displayBounds(displayId, frame?.bitmap)
        val area = contentArea(displayId, frame?.bitmap)
        check(area.width() > 100 && area.height() > 200) { "当前可滑动区域过小，请先关闭键盘或弹窗" }
        val centerX = area.exactCenterX().toDouble()
        val centerY = area.exactCenterY().toDouble()
        val lowX = area.left + area.width() * .2
        val highX = area.left + area.width() * .8
        val lowY = area.top + area.height() * .28
        val highY = area.top + area.height() * .78
        val points = when (action.direction) {
            "down" -> doubleArrayOf(centerX, highY, centerX, lowY)
            "up" -> doubleArrayOf(centerX, lowY, centerX, highY)
            "right" -> doubleArrayOf(highX, centerY, lowX, centerY)
            "left" -> doubleArrayOf(lowX, centerY, highX, centerY)
            else -> error("翻页方向无效")
        }
        execute(
            AgentAction(
                kind = "swipe",
                reason = action.reason,
                x = SecondaryCoordinateScaler.pixelToNormalized(points[0], screen.width()),
                y = SecondaryCoordinateScaler.pixelToNormalized(points[1], screen.height()),
                endX = SecondaryCoordinateScaler.pixelToNormalized(points[2], screen.width()),
                endY = SecondaryCoordinateScaler.pixelToNormalized(points[3], screen.height()),
                duration = 500,
            ),
            frame = frame,
            targetDisplayId = displayId,
        )
        controller.log("翻页手势已完成 · ${action.direction}" + if (displayId != Display.DEFAULT_DISPLAY) "（副屏 #$displayId）" else "")
    }

    private fun applicationRoot(displayId: Int = Display.DEFAULT_DISPLAY): AccessibilityNodeInfo? {
        val dWindows = displayWindows(displayId)
        val appWindow = dWindows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
        } ?: dWindows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
        } ?: dWindows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        if (appWindow != null) return appWindow.root
        if (displayId == Display.DEFAULT_DISPLAY) {
            val active = rootInActiveWindow
            if (active != null && active.window?.displayId == Display.DEFAULT_DISPLAY) {
                return active
            }
        }
        return null
    }

    private suspend fun typeText(text: String, displayId: Int) {
        val isSecondary = displayId != Display.DEFAULT_DISPLAY
        val root = applicationRoot(displayId)
        val input = root?.let(::editableInput)
        lastInputDiagnostic = "display=$displayId package=${root?.packageName} children=${root?.childCount} editable=${input != null}"
        if (input != null) {
            // On a secondary display, the user may currently focus an app on the main screen;
            // request accessibility focus on the secondary editable node before ACTION_SET_TEXT.
            if (!input.isFocused) {
                if (isSecondary) {
                    input.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    delay(80)
                    input.refresh()
                } else {
                    throw TextInputUnavailableException("输入框尚未获得焦点，先点击实际输入框再填写")
                }
            }
            val originalPackage = root.packageName?.toString()
            val arguments = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (input.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) {
                if (!input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
                    error("系统未确认控件输入，可能已产生效果；已暂停，请核对，不要自动换方式重填")
                }
                lastInputDiagnostic += " method=ACTION_SET_TEXT"
                repeat(5) {
                    delay(100)
                    if (applicationRoot(displayId)?.packageName?.toString() != originalPackage) {
                        error("文字已提交，但前台应用发生变化；请核对，不要自动重填")
                    }
                    val refreshed = input.refresh()
                    val matched = refreshed && input.text?.toString() == text && (isSecondary || input.isFocused)
                    if (matched) {
                        lastInputDiagnostic += " verified=true"
                        controller.log("文字填写已验证 · 控件方式" + if (isSecondary) "（副屏 #$displayId）" else "")
                        return
                    }
                }
                error("文字已提交但未能读回确认；已暂停，请核对输入框，不要重复输入")
            }
        }
        if (Build.VERSION.SDK_INT < 33) {
            throw TextInputUnavailableException("当前页面没有可编辑控件；可点击屏幕上的按键输入，输入连接方式需要 Android 13 或更新版本")
        }
        // An app can expose a working editor without exposing an accessibility node.
        // On secondary displays, if InputDispatcher focus stayed on Display #0 (e.g. user touched main screen),
        // re-tap the last secondary input point via Shizuku so AccessibilityInputMethod binds to the secondary editor.
        val targetPackage = root?.packageName?.toString()
        var method = inputMethod
        var editor = method?.currentInputEditorInfo
        var connection = method?.currentInputConnection
        val needsSecondaryRefocus = isSecondary && targetPackage != null && (
            method?.currentInputStarted != true ||
                editor == null ||
                connection == null ||
                editor.inputType == InputType.TYPE_NULL ||
                editor.packageName != targetPackage
            )
        if (needsSecondaryRefocus && secondaryEngine.shizukuBridge.snapshot.value.isGranted) {
            val lastTap = lastSecondaryTapByDisplay[displayId]
            if (lastTap != null && secondaryEngine.shizukuBridge.injectTapOnDisplay(displayId, lastTap.first, lastTap.second)) {
                delay(280)
                method = inputMethod
                editor = method?.currentInputEditorInfo
                connection = method?.currentInputConnection
            }
        }
        val inputConnectionReady = method?.currentInputStarted == true &&
            editor != null &&
            connection != null &&
            editor.inputType != InputType.TYPE_NULL &&
            targetPackage != null &&
            editor.packageName == targetPackage
        if (!inputConnectionReady && isSecondary && secondaryEngine.shizukuBridge.snapshot.value.isGranted) {
            // Tier 3 fallback for apps (e.g. WeChat search / WebView) that expose neither editable
            // AccessibilityNodeInfo nor AccessibilityInputMethod on a virtual display: paste UTF-8
            // directly via Shizuku shell ClipboardManager + KEYCODE_PASTE (279).
            val pasted = secondaryEngine.shizukuBridge.pasteTextOnDisplay(displayId, text)
            if (pasted) {
                lastInputDiagnostic += " method=shizuku_paste"
                delay(320)
                lastInputDiagnostic += " verified=submitted"
                controller.log("文字已通过副屏剪贴板输入（副屏 #$displayId）")
                return
            }
        }
        if (method?.currentInputStarted != true || editor == null || connection == null || editor.inputType == InputType.TYPE_NULL) {
            throw TextInputUnavailableException("当前页面没有文字输入连接；若有拨号盘或数字键盘，请点击对应按键；普通输入框需先点击编辑区域")
        }
        if (targetPackage == null || editor.packageName != targetPackage) {
            throw TextInputUnavailableException("输入焦点与前台应用不一致，请重新点击目标输入区域")
        }
        if (isSecondary && foregroundPackage(Display.DEFAULT_DISPLAY) == targetPackage) {
            throw TextInputUnavailableException("主屏与副屏同为该应用，为防止误输入到主屏已暂停，请使用控件输入或切换主屏页面")
        }
        lastInputDiagnostic += " method=input_connection editorPackage=${editor.packageName}"
        val before = connection.getSurroundingText(8192, 8192, 0)
            ?: throw TextInputUnavailableException("输入框没有返回文字状态，请重新点击输入区域，或使用画面中的按键")
        if (before.text.isNotEmpty()) {
            connection.performContextMenuAction(android.R.id.selectAll)
            delay(100)
            val selected = connection.getSurroundingText(8192, 8192, 0)
            if (selected == null || selected.offset > 0 || selected.text.length >= 8192 || selected.selectionStart != 0 || selected.selectionEnd != selected.text.length) {
                throw TextInputUnavailableException("输入框未接受全选，尚未填写文字；可用画面中的清除或删除按键处理后再输入")
            }
        }
        if (applicationRoot(displayId)?.packageName?.toString() != targetPackage || method.currentInputEditorInfo?.fieldId != editor.fieldId) {
            throw TextInputUnavailableException("输入期间焦点已变化，尚未填写文字，请根据当前画面重新选择输入区域")
        }
        connection.commitText(text, 1, null)
        // commitText has no success return value. Check the editor before reporting success.
        repeat(5) {
            delay(100)
            if (applicationRoot(displayId)?.packageName?.toString() != targetPackage || method.currentInputEditorInfo?.fieldId != editor.fieldId) {
                error("文字已提交，但输入焦点发生变化；请核对，不要自动重填")
            }
            val after = connection.getSurroundingText(8192, 8192, 0)
            lastInputDiagnostic = lastInputDiagnostic.substringBefore(" readBackOffset=") +
                " readBackOffset=${after?.offset} readBackLength=${after?.text?.length}"
            // Legacy InputConnection implementations return -1 for an unknown absolute offset.
            if (after != null && after.offset <= 0 && after.text.toString() == text) {
                lastInputDiagnostic += " verified=true"
                controller.log("文字填写已验证 · 输入连接方式")
                return
            }
        }
        error("文字已提交但未能确认写入，请核对当前输入框后重试")
    }

    internal fun hasActiveInputConnectionFor(packageName: String): Boolean {
        if (Build.VERSION.SDK_INT < 33 || packageName.isBlank()) return false
        val method = inputMethod ?: return false
        val editor = method.currentInputEditorInfo ?: return false
        return method.currentInputStarted &&
            method.currentInputConnection != null &&
            editor.inputType != InputType.TYPE_NULL &&
            editor.packageName == packageName
    }

    private fun editorIdentity(displayId: Int = Display.DEFAULT_DISPLAY): String? {
        if (Build.VERSION.SDK_INT < 33 || inputMethod?.currentInputStarted != true) return null
        val editor = inputMethod?.currentInputEditorInfo ?: return null
        if (displayId != Display.DEFAULT_DISPLAY && editor.packageName != foregroundPackage(displayId)) return null
        return "${editor.packageName}|${editor.fieldId}|${editor.inputType}|${editor.imeOptions}"
    }

    fun isLauncher(packageName: String): Boolean = packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
    )?.activityInfo?.packageName == packageName

    fun launchableApps(): List<Pair<String, String>> = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
    ).map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }.distinct().sortedBy { it.first }

    private suspend fun openSettings(displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        when (val conflict = SecondaryConflictGuard.checkAppLaunch(
            mainDisplayPackage = foregroundPackage(Display.DEFAULT_DISPLAY),
            targetPackage = "com.android.settings",
            appLabel = "系统设置",
            secondaryCurrentPackage = foregroundPackage(displayId),
        )) {
            is ConflictCheckResult.Safe -> Unit
            is ConflictCheckResult.BlockedSelfLaunch -> throw InputActionUnavailableException(conflict.message)
            is ConflictCheckResult.SameAppOnMainScreen -> throw InputActionUnavailableException(conflict.message)
        }
        val intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        val nativeStarted = runCatching {
            startActivity(intent, options)
            true
        }.getOrDefault(false)
        if (nativeStarted) {
            delay(500)
            if (foregroundPackage(displayId) == "com.android.settings") {
                controller.log("已在副屏 #$displayId 打开系统设置（ActivityOptions）")
                return
            }
        }
        if (secondaryEngine.shizukuBridge.snapshot.value.isConnected) {
            val result = secondaryEngine.shizukuBridge.launchSettingsOnDisplay(displayId)
            if (result.isSuccess) {
                controller.log("已通过 Shizuku 通道在副屏 #$displayId 打开系统设置")
                return
            }
        }
        if (!nativeStarted) {
            throw InputActionUnavailableException("系统限制从后台向副屏 #$displayId 启动设置，请启动 Vela 内置无线通道或手动在副屏打开目标应用")
        }
        controller.log("已向副屏 #$displayId 提交打开系统设置，下一帧核对前台")
    }

    internal suspend fun openApp(packageName: String, displayId: Int = Display.DEFAULT_DISPLAY) {
        val appEntry = launchableApps().firstOrNull { it.second == packageName }
            ?: throw InputActionUnavailableException("该应用不在可启动列表，未打开")
        val intent = packageManager.getLaunchIntentForPackage(packageName)
            ?: throw InputActionUnavailableException("应用没有可用的启动入口")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (displayId == Display.DEFAULT_DISPLAY) {
            startActivity(intent)
            controller.log("已提交打开应用，下一帧核对前台")
            return
        }
        when (val conflict = SecondaryConflictGuard.checkAppLaunch(
            mainDisplayPackage = foregroundPackage(Display.DEFAULT_DISPLAY),
            targetPackage = packageName,
            appLabel = appEntry.first,
            secondaryCurrentPackage = foregroundPackage(displayId),
        )) {
            is ConflictCheckResult.Safe -> Unit
            is ConflictCheckResult.BlockedSelfLaunch -> throw InputActionUnavailableException(conflict.message)
            is ConflictCheckResult.SameAppOnMainScreen -> throw InputActionUnavailableException(conflict.message)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        val nativeStarted = runCatching {
            startActivity(intent, options)
            true
        }.getOrDefault(false)
        if (nativeStarted) {
            repeat(4) {
                delay(200)
                if (foregroundPackage(displayId) == packageName) {
                    controller.log("已在副屏 #$displayId 打开「${appEntry.first}」（ActivityOptions）")
                    return
                }
            }
        }
        if (secondaryEngine.shizukuBridge.snapshot.value.isConnected) {
            val component = intent.component?.flattenToShortString()
            val result = secondaryEngine.shizukuBridge.launchPackageOnDisplay(displayId, packageName, component)
            if (result.isSuccess) {
                controller.log("已通过 Shizuku 通道在副屏 #$displayId 打开「${appEntry.first}」")
                return
            }
        }
        if (!nativeStarted) {
            throw InputActionUnavailableException("未能向副屏 #$displayId 启动「${appEntry.first}」，请启动 Vela 内置无线通道或检查副屏状态")
        }
        controller.log("已向副屏 #$displayId 提交打开「${appEntry.first}」，下一帧核对前台")
    }

    private fun editableInput(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }?.let { return it }
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val editable = mutableListOf<AccessibilityNodeInfo>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            if (node.isEditable && node.isVisibleToUser && node.isEnabled) editable.add(node)
            for (index in 0 until node.childCount) node.getChild(index)?.let { pending.add(it) }
        }
        return editable.singleOrNull()
    }

    private data class KeyTarget(val bounds: Rect, val priority: Int)

    // Find a complete keypad subtree so an entered number such as "2" is not mistaken for the 2 key.
    // This uses visible labels and geometry, without application IDs or device-specific coordinates.
    private fun numericKeypad(root: AccessibilityNodeInfo): Map<String, Rect>? {
        var bestDepth = -1
        var best: Map<String, Rect>? = null
        var visited = 0
        val keyLabel = Regex("^([0-9*#])(?:[\\s,，:：]+[a-zA-Z+\\s]+)?$")
        fun scan(node: AccessibilityNodeInfo, depth: Int): MutableMap<String, MutableList<KeyTarget>> {
            val targets = mutableMapOf<String, MutableList<KeyTarget>>()
            if (++visited > 4000 || depth > 60) return targets
            if (node.isVisibleToUser && node.isEnabled) {
                listOf(node.text, node.contentDescription).forEachIndexed { index, label ->
                    val value = label?.toString()?.trim().orEmpty()
                    keyLabel.matchEntire(value)?.let { match ->
                        val bounds = Rect().also(node::getBoundsInScreen)
                        if (!bounds.isEmpty) {
                            val priority = if (value.length == 1) index else index + 2
                            targets.getOrPut(match.groupValues[1]) { mutableListOf() }.add(KeyTarget(bounds, priority))
                        }
                    }
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { child ->
                    scan(child, depth + 1).forEach { (key, found) ->
                        targets.getOrPut(key) { mutableListOf() }.addAll(found)
                    }
                }
            }
            if (depth > bestDepth && ('0'..'9').all { it.toString() in targets }) {
                val unique = targets.mapNotNull { (key, found) ->
                    val priority = found.minOf { it.priority }
                    found.filter { it.priority == priority }.map { it.bounds }.distinct().singleOrNull()?.let { key to it }
                }.toMap()
                if (('0'..'9').all { it.toString() in unique } && unique.values.map { it.centerX() to it.centerY() }.distinct().size == unique.size) {
                    bestDepth = depth
                    best = unique
                }
            }
            return targets
        }
        scan(root, 0)
        return best
    }

    fun showStopControl() {
        if (stopButton != null) return
        val button = Button(this).apply {
            text = "停止任务"
            contentDescription = "立即停止 Vela 任务"
            textSize = 14f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(153, 44, 44))
            setOnClickListener { controller.stop() }
        }
        val density = resources.displayMetrics.density
        val parameters = WindowManager.LayoutParams(
            (112 * density).toInt(), (52 * density).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (12 * density).toInt()
            y = (96 * density).toInt()
        }
        windowManager.addView(button, parameters)
        stopButton = button
    }

    fun hideStopControl() {
        stopButton?.let { windowManager.removeView(it) }
        stopButton = null
    }
}
