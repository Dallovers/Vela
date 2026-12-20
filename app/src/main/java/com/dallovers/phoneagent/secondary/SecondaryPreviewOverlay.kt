package com.dallovers.phoneagent.secondary

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.PhoneAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Draggable, non-focusable floating live-stream preview window rendered via AccessibilityService.
 *
 * Dual-mode live streaming:
 * - [SecondaryStreamMode.HARDWARE_SURFACE]: For Vela-managed Shizuku virtual displays, attaches the
 *   TextureView's Surface directly to VirtualDisplay.setSurface() across AIDL for zero-copy 30-60 FPS live video.
 * - [SecondaryStreamMode.LIVE_POLLING]: For externally owned displays (e.g. USB scrcpy), runs a
 *   non-colliding ~1 FPS live frame polling loop that yields whenever AI step screenshots run.
 *
 * Manual Takeover Mode:
 * - When enabled by the user, pauses any active AI run and forwards taps, long-presses, swipes,
 *   and secondary-only Back directly onto the target secondary display without stealing main-screen focus.
 */
internal class SecondaryPreviewOverlay(
    private val service: AccessibilityService,
    private val engine: SecondaryDisplayEngine,
    private val controller: AgentController,
) {
    private val windowManager get() = service.getSystemService(WindowManager::class.java)
    private val phoneService get() = service as? PhoneAccessibilityService
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var titleView: TextView? = null
    private var modeBadgeView: TextView? = null
    private var takeoverToggleView: TextView? = null
    private var sizeToggleView: TextView? = null
    private var statusView: TextView? = null
    private var viewportContainer: FrameLayout? = null
    private var textureView: TextureView? = null
    private var imageView: ImageView? = null
    private var takeoverBarView: LinearLayout? = null
    private var stopButtonView: TextView? = null

    private var expandedSize = false
    private var manualFeedback: String = ""
    private var pollingJob: Job? = null
    private var boundDisplayId: Int? = null
    private var boundSurface: Surface? = null
    private var hardwareSurfaceAttached = false

    val visible: Boolean get() = rootView != null
    var activeMode: SecondaryStreamMode = SecondaryStreamMode.IDLE
        private set
    var takeoverActive: Boolean = false
        private set

    fun render(snapshot: SecondaryEngineSnapshot) {
        val shouldShow = snapshot.miniPreviewVisible && snapshot.displayStatus.available && snapshot.displayStatus.displayId != null
        if (!shouldShow) {
            hide()
            return
        }
        val displayId = snapshot.displayStatus.displayId!!
        if (rootView == null) {
            attach(snapshot, displayId)
        }
        val desiredMode = SecondaryStreamModeSelector.choose(snapshot.displayStatus, snapshot.shizuku.isConnected)
        if (boundDisplayId != displayId || activeMode != desiredMode) {
            switchStreamMode(snapshot, displayId, desiredMode)
        }
        updateViews(snapshot)
    }

    fun hide() {
        stopStreaming()
        rootView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootView = null
        layoutParams = null
        titleView = null
        modeBadgeView = null
        takeoverToggleView = null
        sizeToggleView = null
        statusView = null
        viewportContainer = null
        textureView = null
        imageView = null
        takeoverBarView = null
        stopButtonView = null
        activeMode = SecondaryStreamMode.IDLE
        takeoverActive = false
        manualFeedback = ""
        boundDisplayId = null
    }

    private fun toggleTakeover(enable: Boolean) {
        takeoverActive = enable
        manualFeedback = if (enable) "已接管 · 点/滑画面直接操控副屏" else ""
        if (enable && engine.snapshot.value.runningTask) {
            controller.stop("你已手动接管副屏操作")
        }
        updateTakeoverStyling()
        updateViews(engine.snapshot.value)
    }

    private fun stopStreaming() {
        pollingJob?.cancel()
        pollingJob = null
        val prevId = boundDisplayId
        if (hardwareSurfaceAttached && prevId != null) {
            hardwareSurfaceAttached = false
            scope.launch { engine.shizukuBridge.detachPreviewSurface(prevId) }
        }
        runCatching { boundSurface?.release() }
        boundSurface = null
    }

    private fun switchStreamMode(snapshot: SecondaryEngineSnapshot, displayId: Int, mode: SecondaryStreamMode) {
        stopStreaming()
        boundDisplayId = displayId
        activeMode = mode

        when (mode) {
            SecondaryStreamMode.HARDWARE_SURFACE -> {
                textureView?.visibility = View.VISIBLE
                imageView?.visibility = View.GONE
                val tv = textureView ?: return
                if (tv.isAvailable && tv.surfaceTexture != null) {
                    bindHardwareTexture(displayId, tv.surfaceTexture!!, snapshot.displayStatus)
                }
            }
            SecondaryStreamMode.LIVE_POLLING -> {
                textureView?.visibility = View.GONE
                imageView?.visibility = View.VISIBLE
                startPollingLoop(displayId)
            }
            SecondaryStreamMode.IDLE -> {
                textureView?.visibility = View.GONE
                imageView?.visibility = View.GONE
            }
        }
    }

    private fun bindHardwareTexture(displayId: Int, surfaceTexture: SurfaceTexture, status: SecondaryDisplayStatus) {
        val w = status.width.takeIf { it > 0 } ?: 720
        val h = status.height.takeIf { it > 0 } ?: 1280
        runCatching { surfaceTexture.setDefaultBufferSize(w, h) }
        val surface = Surface(surfaceTexture)
        runCatching { boundSurface?.release() }
        boundSurface = surface
        scope.launch {
            val ok = engine.shizukuBridge.attachPreviewSurface(displayId, surface)
            if (ok && visible && boundDisplayId == displayId) {
                hardwareSurfaceAttached = true
                activeMode = SecondaryStreamMode.HARDWARE_SURFACE
                modeBadgeView?.text = "LIVE · 硬件直播"
            } else if (visible && boundDisplayId == displayId) {
                runCatching { surface.release() }
                boundSurface = null
                activeMode = SecondaryStreamMode.LIVE_POLLING
                textureView?.visibility = View.GONE
                imageView?.visibility = View.VISIBLE
                modeBadgeView?.text = "LIVE · 连续流"
                startPollingLoop(displayId)
            }
        }
    }

    private fun startPollingLoop(displayId: Int) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive && visible && boundDisplayId == displayId && activeMode == SecondaryStreamMode.LIVE_POLLING) {
                refreshFrameOnce(displayId)
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private suspend fun refreshFrameOnce(displayId: Int) {
        val frame = phoneService?.tryCapturePreviewBitmap(displayId)
        if (frame != null) {
            try {
                engine.updatePreviewFrameOnly(displayId, frame)
            } finally {
                frame.recycle()
            }
        }
    }

    private fun scheduleQuickRefresh(displayId: Int) {
        if (activeMode != SecondaryStreamMode.LIVE_POLLING) return
        scope.launch {
            delay(320L)
            if (visible && boundDisplayId == displayId) {
                refreshFrameOnce(displayId)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attach(snapshot: SecondaryEngineSnapshot, displayId: Int) {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            elevation = dp(10).toFloat()
        }

        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(service).apply {
            textSize = 11f
            setTextColor(Color.rgb(154, 240, 212))
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val takeoverBtn = TextView(service).apply {
            text = "接管"
            textSize = 10.5f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener { toggleTakeover(!takeoverActive) }
        }
        val sizeBtn = TextView(service).apply {
            text = "放大"
            textSize = 10.5f
            setTextColor(Color.rgb(190, 212, 230))
            setPadding(dp(5), dp(2), dp(5), dp(2))
            setOnClickListener {
                expandedSize = !expandedSize
                applyViewportDimensions()
            }
        }
        val close = TextView(service).apply {
            text = "收起"
            textSize = 10.5f
            setTextColor(Color.rgb(225, 233, 242))
            setPadding(dp(4), dp(2), dp(2), dp(2))
            setOnClickListener { engine.setMiniPreviewVisible(false) }
        }
        header.addView(title)
        header.addView(takeoverBtn)
        header.addView(sizeBtn)
        header.addView(close)
        card.addView(header)

        val modeBadge = TextView(service).apply {
            textSize = 10f
            setTextColor(Color.rgb(255, 198, 128))
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        }
        card.addView(modeBadge)

        val viewport = FrameLayout(service).apply {
            setBackgroundColor(Color.rgb(8, 12, 18))
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), dp(COMPACT_HEIGHT_DP)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }

        // Manual touch forwarding inside viewport when takeover mode is active.
        var downX = 0f
        var downY = 0f
        var downAt = 0L
        viewport.setOnTouchListener { view, event ->
            if (!takeoverActive) return@setOnTouchListener false
            val targetId = boundDisplayId ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downAt = SystemClock.uptimeMillis()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val elapsed = (SystemClock.uptimeMillis() - downAt).coerceAtLeast(40L)
                    val displayStatus = engine.snapshot.value.displayStatus
                    val dispW = displayStatus.width.takeIf { it > 0 } ?: 720
                    val dispH = displayStatus.height.takeIf { it > 0 } ?: 1280
                    val gesture = SecondaryTouchMapper.classifyGesture(
                        downX = downX,
                        downY = downY,
                        upX = event.x,
                        upY = event.y,
                        durationMs = elapsed,
                        viewportWidth = view.width,
                        viewportHeight = view.height,
                        displayWidth = dispW,
                        displayHeight = dispH,
                    )
                    if (gesture != null) {
                        scope.launch {
                            val result = runCatching { phoneService?.dispatchUserSecondaryGesture(targetId, gesture) }
                            manualFeedback = if (result.isSuccess) {
                                when (gesture) {
                                    is SecondaryTouchGesture.Tap -> "已点副屏 (${gesture.x.toInt()},${gesture.y.toInt()})"
                                    is SecondaryTouchGesture.LongPress -> "已长按副屏 (${gesture.x.toInt()},${gesture.y.toInt()})"
                                    is SecondaryTouchGesture.Swipe -> "已滑动副屏"
                                }
                            } else {
                                "手势未执行：${result.exceptionOrNull()?.message.orEmpty()}"
                            }
                            updateViews(engine.snapshot.value)
                            scheduleQuickRefresh(targetId)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }

        val tv = TextureView(service).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    val currentId = boundDisplayId ?: return
                    if (activeMode == SecondaryStreamMode.HARDWARE_SURFACE) {
                        bindHardwareTexture(currentId, surface, engine.snapshot.value.displayStatus)
                    }
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    val currentId = boundDisplayId
                    if (hardwareSurfaceAttached && currentId != null) {
                        hardwareSurfaceAttached = false
                        scope.launch { engine.shizukuBridge.detachPreviewSurface(currentId) }
                    }
                    runCatching { boundSurface?.release() }
                    boundSurface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
        val iv = ImageView(service).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        viewport.addView(tv)
        viewport.addView(iv)
        card.addView(viewport)

        val status = TextView(service).apply {
            textSize = 10f
            setTextColor(Color.rgb(225, 233, 242))
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        card.addView(status)

        // Manual takeover action bar: Secondary Back + Hand back to AI
        val takeoverBar = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        val backBtn = TextView(service).apply {
            text = "副屏返回"
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.rgb(44, 72, 102))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
            setOnClickListener {
                val targetId = boundDisplayId ?: return@setOnClickListener
                scope.launch {
                    val ok = runCatching { phoneService?.dispatchUserSecondaryBack(targetId) }.isSuccess
                    manualFeedback = if (ok) "已向副屏 #$targetId 返回" else "副屏返回未执行"
                    updateViews(engine.snapshot.value)
                    scheduleQuickRefresh(targetId)
                }
            }
        }
        val doneBtn = TextView(service).apply {
            text = "完成接管"
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(12, 30, 24))
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.rgb(66, 214, 164))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
            setOnClickListener { toggleTakeover(false) }
        }
        takeoverBar.addView(backBtn)
        takeoverBar.addView(doneBtn)
        card.addView(takeoverBar)

        val stop = TextView(service).apply {
            text = "暂停副屏任务"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.rgb(176, 52, 52))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
            setOnClickListener { controller.stop("已从直播小窗暂停副屏任务") }
        }
        card.addView(stop)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(128)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (startX - (event.rawX - downRawX).toInt()).coerceAtLeast(0)
                    params.y = (startY + (event.rawY - downRawY).toInt()).coerceAtLeast(0)
                    runCatching { windowManager?.updateViewLayout(card, params) }
                    true
                }
                else -> false
            }
        }

        val added = runCatching {
            windowManager?.addView(card, params)
            true
        }.getOrDefault(false)
        if (added) {
            rootView = card
            layoutParams = params
            titleView = title
            modeBadgeView = modeBadge
            takeoverToggleView = takeoverBtn
            sizeToggleView = sizeBtn
            statusView = status
            viewportContainer = viewport
            textureView = tv
            imageView = iv
            takeoverBarView = takeoverBar
            stopButtonView = stop
            updateTakeoverStyling()
            val initialMode = SecondaryStreamModeSelector.choose(snapshot.displayStatus, snapshot.shizuku.isConnected)
            switchStreamMode(snapshot, displayId, initialMode)
            updateViews(snapshot)
        }
    }

    private fun updateTakeoverStyling() {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        rootView?.background = GradientDrawable().apply {
            setColor(Color.argb(242, 15, 23, 34))
            cornerRadius = dp(16).toFloat()
            val strokeColor = if (takeoverActive) Color.argb(230, 245, 166, 35) else Color.argb(175, 48, 213, 168)
            setStroke(dp(if (takeoverActive) 2 else 1), strokeColor)
        }
        takeoverToggleView?.apply {
            text = if (takeoverActive) "接管中" else "接管"
            setTextColor(if (takeoverActive) Color.rgb(25, 18, 8) else Color.rgb(255, 206, 130))
            background = GradientDrawable().apply {
                setColor(if (takeoverActive) Color.rgb(245, 166, 35) else Color.argb(70, 245, 166, 35))
                cornerRadius = dp(999).toFloat()
            }
        }
        takeoverBarView?.visibility = if (takeoverActive) View.VISIBLE else View.GONE
    }

    private fun applyViewportDimensions() {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val w = dp(if (expandedSize) EXPANDED_WIDTH_DP else COMPACT_WIDTH_DP)
        val h = dp(if (expandedSize) EXPANDED_HEIGHT_DP else COMPACT_HEIGHT_DP)
        viewportContainer?.layoutParams = (viewportContainer?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
            height = h
        }
        statusView?.layoutParams = (statusView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
        }
        takeoverBarView?.layoutParams = (takeoverBarView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
        }
        stopButtonView?.layoutParams = (stopButtonView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
        }
        sizeToggleView?.text = if (expandedSize) "缩小" else "放大"
        rootView?.let { card ->
            layoutParams?.let { params ->
                runCatching { windowManager?.updateViewLayout(card, params) }
            }
        }
    }

    private fun updateViews(snapshot: SecondaryEngineSnapshot) {
        val displayId = snapshot.displayStatus.displayId
        titleView?.text = when {
            takeoverActive -> "● 副屏 #$displayId 手动接管"
            snapshot.runningTask -> "● 副屏 #$displayId 执行中"
            else -> "● 副屏 #$displayId LIVE"
        }
        modeBadgeView?.text = if (takeoverActive) {
            "${activeMode.badge} · 点/滑画面控副屏"
        } else {
            activeMode.badge
        }
        statusView?.text = when {
            takeoverActive && manualFeedback.isNotBlank() -> manualFeedback
            snapshot.stepSummary.isNotBlank() -> snapshot.stepSummary
            snapshot.activePackage.isNotBlank() -> "前台：${snapshot.activePackage}"
            else -> "${snapshot.displayStatus.transport} ${snapshot.displayStatus.resolutionSummary}".trim()
        }
        if (activeMode == SecondaryStreamMode.LIVE_POLLING) {
            val bitmap = snapshot.previewBitmap
            if (bitmap != null && !bitmap.isRecycled) {
                imageView?.setImageBitmap(bitmap)
            }
        }
        stopButtonView?.visibility = if (snapshot.runningTask && !takeoverActive) View.VISIBLE else View.GONE
    }

    fun destroy() {
        hide()
        scope.cancel()
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1100L
        const val COMPACT_WIDTH_DP = 152
        const val COMPACT_HEIGHT_DP = 270
        const val EXPANDED_WIDTH_DP = 216
        const val EXPANDED_HEIGHT_DP = 384
    }
}
