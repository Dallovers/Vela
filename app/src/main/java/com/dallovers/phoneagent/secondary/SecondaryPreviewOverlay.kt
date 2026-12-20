package com.dallovers.phoneagent.secondary

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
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
 * Draggable, freely corner-resizable, non-focusable floating live-stream preview window.
 *
 * Highlights:
 * - Custom Canvas vector icons (crisp diagonal expand/shrink arrows, geometric close X, glowing corner resize arc)
 *   with zero reliance on inconsistent Unicode font glyphs.
 * - Free drag-to-resize from the bottom-right corner grip (140dp..300dp width, aspect-ratio locked, persisted).
 * - Serialized 30-60 FPS hardware Surface streaming for Shizuku Vela displays (survives language/config changes),
 *   with automatic ~1 FPS non-colliding polling fallback for external USB scrcpy displays.
 * - Thumb-friendly bottom dock: Watch mode ("接管操控" + "暂停") / Takeover mode ("← 返回" + "取消接管").
 */
internal class SecondaryPreviewOverlay(
    private val service: AccessibilityService,
    private val engine: SecondaryDisplayEngine,
    private val controller: AgentController,
) {
    private val windowManager get() = service.getSystemService(WindowManager::class.java)
    private val phoneService get() = service as? PhoneAccessibilityService
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var rootFrame: FrameLayout? = null
    private var cardView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var headerView: LinearLayout? = null
    private var statusPillView: TextView? = null
    private var sizeIconView: ImageView? = null
    private var resizeFooterView: LinearLayout? = null
    private var leftGripView: View? = null
    private var rightGripView: View? = null
    private var captionView: TextView? = null
    private var viewportContainer: FrameLayout? = null
    private var textureView: FullFrameTextureView? = null
    private var imageView: ImageView? = null
    private var rippleView: View? = null
    private var watchDockView: LinearLayout? = null
    private var watchSwitchMainBtnView: TextView? = null
    private var pauseBtnView: TextView? = null
    private var takeoverDockView: LinearLayout? = null

    private var currentWidthDp: Int = SecondaryResizeCalculator.COMPACT_WIDTH_DP
    private var currentHeightDp: Int = 312
    private var manualFeedback: String = ""
    private var pollingJob: Job? = null
    private var rippleJob: Job? = null
    private var surfaceBindJob: Job? = null
    private var boundDisplayId: Int? = null
    private var boundSurface: Surface? = null
    private var hardwareSurfaceAttached = false
    private var hardwareFallbackDisplayId: Int? = null
    private var reclaimedOrphanDisplayId: Int? = null

    val visible: Boolean get() = rootFrame != null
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
        if (rootFrame == null) {
            val (savedW, savedH) = engine.getPreferredOverlaySizeDp(
                snapshot.displayStatus.width,
                snapshot.displayStatus.height,
            )
            currentWidthDp = savedW
            currentHeightDp = savedH
            attach(snapshot, displayId)
        }
        if (boundDisplayId != displayId) {
            hardwareFallbackDisplayId = null
        }
        val rawDesiredMode = SecondaryStreamModeSelector.choose(
            status = snapshot.displayStatus,
            shizukuConnected = snapshot.shizuku.isConnected,
            shizukuGranted = snapshot.shizuku.isGranted,
        )
        val desiredMode = if (rawDesiredMode == SecondaryStreamMode.HARDWARE_SURFACE && hardwareFallbackDisplayId == displayId) {
            SecondaryStreamMode.LIVE_POLLING
        } else {
            rawDesiredMode
        }
        if (boundDisplayId != displayId || activeMode != desiredMode) {
            switchStreamMode(snapshot, displayId, desiredMode)
        }
        updateViews(snapshot)
    }

    fun hide() {
        stopStreaming()
        rippleJob?.cancel()
        rippleJob = null
        rootFrame?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootFrame = null
        cardView = null
        layoutParams = null
        headerView = null
        statusPillView = null
        sizeIconView = null
        resizeFooterView = null
        leftGripView = null
        rightGripView = null
        captionView = null
        viewportContainer = null
        textureView = null
        imageView = null
        rippleView = null
        watchDockView = null
        watchSwitchMainBtnView = null
        pauseBtnView = null
        takeoverDockView = null
        activeMode = SecondaryStreamMode.IDLE
        takeoverActive = false
        manualFeedback = ""
        boundDisplayId = null
        hardwareFallbackDisplayId = null
        reclaimedOrphanDisplayId = null
    }

    private fun toggleTakeover(enable: Boolean) {
        takeoverActive = enable
        manualFeedback = if (enable) "点/滑画面直接控副屏" else ""
        if (enable && engine.snapshot.value.runningTask) {
            controller.stop("你已手动接管副屏操作")
        }
        updateModeStyling()
        updateViews(engine.snapshot.value)
    }

    private fun stopStreaming() {
        pollingJob?.cancel()
        pollingJob = null
        surfaceBindJob?.cancel()
        surfaceBindJob = null
        val prevId = boundDisplayId
        val prevSurface = boundSurface
        boundSurface = null
        if (hardwareSurfaceAttached && prevId != null) {
            hardwareSurfaceAttached = false
            scope.launch {
                engine.shizukuBridge.detachPreviewSurface(prevId)
                runCatching { prevSurface?.release() }
            }
        } else {
            runCatching { prevSurface?.release() }
        }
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
        textureView?.setSourceBufferSize(w, h)
        runCatching { surfaceTexture.setDefaultBufferSize(w, h) }
        textureView?.setTransform(Matrix())
        val surface = Surface(surfaceTexture)
        runCatching { boundSurface?.release() }
        boundSurface = surface
        surfaceBindJob?.cancel()
        surfaceBindJob = scope.launch {
            val ok = engine.shizukuBridge.attachPreviewSurface(displayId, surface)
            if (!isActive || !visible || boundDisplayId != displayId) {
                runCatching { surface.release() }
                return@launch
            }
            if (ok) {
                hardwareFallbackDisplayId = null
                hardwareSurfaceAttached = true
                activeMode = SecondaryStreamMode.HARDWARE_SURFACE
                textureView?.visibility = View.VISIBLE
                imageView?.visibility = View.GONE
                updateViews(engine.snapshot.value)
            } else {
                runCatching { surface.release() }
                boundSurface = null
                val latest = engine.snapshot.value
                val isOrphanManagedDisplay = status.managedByVela &&
                    latest.shizuku.isGranted &&
                    latest.shizuku.managedDisplayId != displayId &&
                    reclaimedOrphanDisplayId != displayId
                if (isOrphanManagedDisplay) {
                    reclaimedOrphanDisplayId = displayId
                    hardwareFallbackDisplayId = displayId
                    captionView?.text = "正在重连 60fps 无线副屏通道…"
                    engine.requestReclaimOrphanedWirelessDisplay(displayId)
                    return@launch
                }
                hardwareFallbackDisplayId = displayId
                activeMode = SecondaryStreamMode.LIVE_POLLING
                textureView?.visibility = View.GONE
                imageView?.visibility = View.VISIBLE
                updateViews(engine.snapshot.value)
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

    private fun showTouchRipple(x: Float, y: Float) {
        val ripple = rippleView ?: return
        val density = service.resources.displayMetrics.density
        val size = (34 * density).toInt()
        val lp = (ripple.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(size, size)
        lp.width = size
        lp.height = size
        lp.leftMargin = (x - size / 2f).toInt().coerceAtLeast(0)
        lp.topMargin = (y - size / 2f).toInt().coerceAtLeast(0)
        ripple.layoutParams = lp
        ripple.visibility = View.VISIBLE
        rippleJob?.cancel()
        rippleJob = scope.launch {
            delay(260L)
            rippleView?.visibility = View.GONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attach(snapshot: SecondaryEngineSnapshot, displayId: Int) {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val (initialWidthDp, initialHeightDp) = SecondaryResizeCalculator.clampSizeDp(currentWidthDp, currentHeightDp)
        currentWidthDp = initialWidthDp
        currentHeightDp = initialHeightDp
        val initialW = dp(initialWidthDp)
        val initialH = dp(initialHeightDp)

        val outerFrame = FrameLayout(service).apply {
            clipChildren = false
            clipToPadding = false
        }

        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(6))
            elevation = dp(12).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        // Roomy top header bar: flexible weighted status pill + two ALWAYS-VISIBLE 32dp custom vector icon buttons
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(initialW, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val statusPill = TextView(service).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }

        fun vectorCircleButton(drawable: Drawable, description: String, onClick: () -> Unit): ImageView =
            ImageView(service).apply {
                contentDescription = description
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(6), dp(6), dp(6), dp(6))
                setImageDrawable(drawable)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.rgb(30, 48, 68))
                    setStroke(dp(1), Color.argb(105, 130, 165, 196))
                }
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                setOnClickListener { onClick() }
            }

        val isExpanded = currentWidthDp >= (SecondaryResizeCalculator.COMPACT_WIDTH_DP + SecondaryResizeCalculator.EXPANDED_WIDTH_DP) / 2
        val sizeBtn = vectorCircleButton(
            ExpandArrowsDrawable(isExpanded = isExpanded, tint = Color.rgb(222, 234, 246)),
            if (isExpanded) "缩小副屏窗口" else "放大副屏窗口",
        ) {
            val mid = (SecondaryResizeCalculator.COMPACT_WIDTH_DP + SecondaryResizeCalculator.EXPANDED_WIDTH_DP) / 2
            val nextWidth = if (currentWidthDp >= mid) {
                SecondaryResizeCalculator.COMPACT_WIDTH_DP
            } else {
                SecondaryResizeCalculator.EXPANDED_WIDTH_DP
            }
            val status = engine.snapshot.value.displayStatus
            val (snapW, snapH) = SecondaryResizeCalculator.computeViewportSizeDp(nextWidth, status.width, status.height)
            applySizeDp(snapW, snapH, persist = true)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
        }

        val closeBtn = vectorCircleButton(
            CloseCrossDrawable(tint = Color.rgb(222, 234, 246)),
            "收起副屏直播",
        ) {
            engine.setMiniPreviewVisible(false)
        }

        header.addView(statusPill)
        header.addView(sizeBtn)
        header.addView(closeBtn)
        card.addView(header)

        // Rounded 14dp inner live viewport
        val viewportRadius = dp(14).toFloat()
        val viewport = FrameLayout(service).apply {
            setBackgroundColor(Color.rgb(8, 12, 18))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, viewportRadius)
                }
            }
            layoutParams = LinearLayout.LayoutParams(initialW, initialH).apply {
                topMargin = dp(8)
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
                    showTouchRipple(event.x, event.y)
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
                        fillViewport = true,
                    )
                    if (gesture != null) {
                        scope.launch {
                            val result = runCatching { phoneService?.dispatchUserSecondaryGesture(targetId, gesture) }
                            manualFeedback = if (result.isSuccess) {
                                when (gesture) {
                                    is SecondaryTouchGesture.Tap -> "已点击 (${gesture.x.toInt()},${gesture.y.toInt()})"
                                    is SecondaryTouchGesture.LongPress -> "已长按 (${gesture.x.toInt()},${gesture.y.toInt()})"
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

        val initialDispW = snapshot.displayStatus.width.takeIf { it > 0 } ?: 720
        val initialDispH = snapshot.displayStatus.height.takeIf { it > 0 } ?: 1280
        val tv = FullFrameTextureView(service, initialDispW, initialDispH).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    val currentId = boundDisplayId ?: return
                    val status = engine.snapshot.value.displayStatus
                    val dispW = status.width.takeIf { it > 0 } ?: 720
                    val dispH = status.height.takeIf { it > 0 } ?: 1280
                    setSourceBufferSize(dispW, dispH)
                    runCatching { surface.setDefaultBufferSize(dispW, dispH) }
                    setTransform(Matrix())
                    if (activeMode == SecondaryStreamMode.HARDWARE_SURFACE) {
                        bindHardwareTexture(currentId, surface, status)
                    }
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    // Re-pin SurfaceTexture BufferQueue to VirtualDisplay's native resolution so
                    // SurfaceFlinger never crops the 720x1280 stream when the user resizes the overlay.
                    val status = engine.snapshot.value.displayStatus
                    val dispW = status.width.takeIf { it > 0 } ?: 720
                    val dispH = status.height.takeIf { it > 0 } ?: 1280
                    setSourceBufferSize(dispW, dispH)
                    runCatching { surface.setDefaultBufferSize(dispW, dispH) }
                    setTransform(Matrix())
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    val currentId = boundDisplayId
                    val prevSurface = boundSurface
                    boundSurface = null
                    if (hardwareSurfaceAttached && currentId != null) {
                        hardwareSurfaceAttached = false
                        scope.launch {
                            engine.shizukuBridge.detachPreviewSurface(currentId)
                            runCatching { prevSurface?.release() }
                        }
                    } else {
                        runCatching { prevSurface?.release() }
                    }
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
        val iv = ImageView(service).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        val ripple = View(service).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(115, 245, 166, 35))
                setStroke(dp(2), Color.argb(220, 255, 210, 120))
            }
            layoutParams = FrameLayout.LayoutParams(dp(34), dp(34))
        }
        viewport.addView(tv)
        viewport.addView(iv)
        viewport.addView(ripple)
        card.addView(viewport)

        // Subtle centered status caption
        val caption = TextView(service).apply {
            textSize = 11f
            setTextColor(Color.rgb(162, 184, 206))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(initialW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        card.addView(caption)

        fun triggerSwitchToMainScreen() {
            manualFeedback = if (engine.snapshot.value.runningTask) {
                "正在切到主屏（AI 不中断）…"
            } else {
                "正在切到主屏…"
            }
            updateViews(engine.snapshot.value)
            controller.switchSecondaryToMainDisplay()
        }

        // Bottom Dock A: Watching Mode ("接管操控" + ALWAYS-VISIBLE "切到主屏")
        val watchDock = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(initialW, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val takeoverStartBtn = TextView(service).apply {
            text = "接管操控"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(248, 206, 124))
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(46, 39, 28))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.argb(170, 212, 155, 68))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener { toggleTakeover(true) }
        }
        val watchSwitchMainBtn = TextView(service).apply {
            text = "切到主屏"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(122, 245, 200))
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(21, 56, 54))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.argb(160, 46, 229, 165))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = dp(8)
            }
            setOnClickListener { triggerSwitchToMainScreen() }
        }
        watchDock.addView(takeoverStartBtn)
        watchDock.addView(watchSwitchMainBtn)
        card.addView(watchDock)

        // Slim secondary row shown only while AI is running in Watch mode so "切到主屏" stays ALWAYS visible
        val pauseBtn = TextView(service).apply {
            text = "暂停 AI 任务"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            minHeight = dp(34)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.rgb(184, 58, 58))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(initialW, dp(34)).apply {
                topMargin = dp(6)
            }
            visibility = View.GONE
            setOnClickListener { controller.stop("已从直播小窗暂停副屏任务") }
        }
        card.addView(pauseBtn)

        // Bottom Dock B: Takeover Mode ("切到主屏" + high-contrast "取消接管")
        val takeoverDock = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(initialW, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val switchMainBtn = TextView(service).apply {
            text = "切到主屏"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(122, 245, 200))
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(21, 56, 54))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.argb(165, 46, 229, 165))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { triggerSwitchToMainScreen() }
        }
        val cancelTakeoverBtn = TextView(service).apply {
            text = "取消接管"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(22, 18, 10))
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(245, 166, 35))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.05f)
            setOnClickListener { toggleTakeover(false) }
        }
        takeoverDock.addView(switchMainBtn)
        takeoverDock.addView(cancelTakeoverBtn)
        card.addView(takeoverDock)

        // Dedicated bottom resize bar (zero touch collision with action pills; works on both left & right screen edges!)
        val resizeFooter = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(initialW, dp(26)).apply {
                topMargin = dp(4)
            }
        }
        val leftGrip = View(service).apply {
            contentDescription = "拖动左下角自由调节大小"
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(26))
        }
        val resizeHint = TextView(service).apply {
            text = "拖两角调大小"
            textSize = 9.5f
            setTextColor(Color.argb(150, 162, 184, 206))
            gravity = Gravity.CENTER
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val rightGrip = View(service).apply {
            contentDescription = "拖动右下角自由调节大小"
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(26))
        }
        resizeFooter.addView(leftGrip)
        resizeFooter.addView(resizeHint)
        resizeFooter.addView(rightGrip)
        card.addView(resizeFooter)

        outerFrame.addView(card)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(10)
            y = dp(116)
        }

        // Move window via header status pill or bottom center hint
        var moveDownX = 0f
        var moveDownY = 0f
        var moveStartX = 0
        var moveStartY = 0
        val dragMoveListener = View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    moveDownX = event.rawX
                    moveDownY = event.rawY
                    moveStartX = params.x
                    moveStartY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (moveStartX - (event.rawX - moveDownX).toInt()).coerceAtLeast(0)
                    params.y = (moveStartY + (event.rawY - moveDownY).toInt()).coerceAtLeast(0)
                    runCatching { windowManager?.updateViewLayout(outerFrame, params) }
                    true
                }
                else -> false
            }
        }
        statusPill.setOnTouchListener(dragMoveListener)
        resizeHint.setOnTouchListener(dragMoveListener)

        // Free INDEPENDENT (non-proportional) width × height resize via BOTH bottom-left and bottom-right corner grips!
        fun attachCornerResize(view: View, fromLeftCorner: Boolean) {
            var rDownX = 0f
            var rDownY = 0f
            var rStartWidthDp = currentWidthDp
            var rStartHeightDp = currentHeightDp
            var rStartParamsX = 0
            view.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        rDownX = event.rawX
                        rDownY = event.rawY
                        rStartWidthDp = currentWidthDp
                        rStartHeightDp = currentHeightDp
                        rStartParamsX = params.x
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val (newW, newH) = SecondaryResizeCalculator.applyFreeCornerDrag(
                            startWidthDp = rStartWidthDp,
                            startHeightDp = rStartHeightDp,
                            deltaXPx = event.rawX - rDownX,
                            deltaYPx = event.rawY - rDownY,
                            density = density,
                            fromLeftCorner = fromLeftCorner,
                        )
                        if (newW != currentWidthDp || newH != currentHeightDp) {
                            if (!fromLeftCorner) {
                                // Keep left edge anchored when dragging bottom-right corner.
                                val deltaPx = ((newW - rStartWidthDp) * density).toInt()
                                params.x = (rStartParamsX - deltaPx).coerceAtLeast(0)
                            }
                            applySizeDp(newW, newH, persist = false)
                            captionView?.text = "自由尺寸 ${newW}×${newH}dp"
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        engine.savePreferredOverlaySizeDp(currentWidthDp, currentHeightDp)
                        updateViews(engine.snapshot.value)
                        true
                    }
                    else -> false
                }
            }
        }
        attachCornerResize(leftGrip, fromLeftCorner = true)
        attachCornerResize(rightGrip, fromLeftCorner = false)

        val added = runCatching {
            windowManager?.addView(outerFrame, params)
            true
        }.getOrDefault(false)
        if (added) {
            rootFrame = outerFrame
            cardView = card
            layoutParams = params
            headerView = header
            statusPillView = statusPill
            sizeIconView = sizeBtn
            resizeFooterView = resizeFooter
            leftGripView = leftGrip
            rightGripView = rightGrip
            captionView = caption
            viewportContainer = viewport
            textureView = tv
            imageView = iv
            rippleView = ripple
            watchDockView = watchDock
            watchSwitchMainBtnView = watchSwitchMainBtn
            pauseBtnView = pauseBtn
            takeoverDockView = takeoverDock
            updateModeStyling()
            val initialMode = SecondaryStreamModeSelector.choose(
                status = snapshot.displayStatus,
                shizukuConnected = snapshot.shizuku.isConnected,
                shizukuGranted = snapshot.shizuku.isGranted,
            )
            switchStreamMode(snapshot, displayId, initialMode)
            updateViews(snapshot)
        }
    }

    private fun updateModeStyling() {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        cardView?.background = GradientDrawable().apply {
            setColor(Color.argb(244, 17, 30, 45))
            cornerRadius = dp(22).toFloat()
            val strokeColor = if (takeoverActive) Color.argb(235, 245, 166, 35) else Color.argb(195, 46, 229, 165)
            setStroke(dp(if (takeoverActive) 2 else 1), strokeColor)
        }
        statusPillView?.apply {
            setTextColor(if (takeoverActive) Color.rgb(255, 202, 107) else Color.rgb(108, 243, 196))
            background = GradientDrawable().apply {
                setColor(if (takeoverActive) Color.argb(56, 245, 166, 35) else Color.argb(46, 46, 229, 165))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), if (takeoverActive) Color.argb(130, 245, 166, 35) else Color.argb(115, 46, 229, 165))
            }
        }
        val gripColor = if (takeoverActive) Color.rgb(245, 166, 35) else Color.rgb(46, 229, 165)
        leftGripView?.background = CornerResizeGripDrawable(gripColor, isLeftCorner = true)
        rightGripView?.background = CornerResizeGripDrawable(gripColor, isLeftCorner = false)
        watchDockView?.visibility = if (takeoverActive) View.GONE else View.VISIBLE
        takeoverDockView?.visibility = if (takeoverActive) View.VISIBLE else View.GONE
    }

    private fun applySizeDp(widthDp: Int, heightDp: Int, persist: Boolean) {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val (clampedW, clampedH) = SecondaryResizeCalculator.clampSizeDp(widthDp, heightDp)
        currentWidthDp = clampedW
        currentHeightDp = clampedH
        if (persist) engine.savePreferredOverlaySizeDp(clampedW, clampedH)

        val w = dp(clampedW)
        val h = dp(clampedH)
        headerView?.layoutParams = (headerView?.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }
        viewportContainer?.layoutParams = (viewportContainer?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
            height = h
        }
        captionView?.layoutParams = (captionView?.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }
        watchDockView?.layoutParams = (watchDockView?.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }
        pauseBtnView?.layoutParams = (pauseBtnView?.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }
        takeoverDockView?.layoutParams = (takeoverDockView?.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }
        resizeFooterView?.layoutParams = (resizeFooterView?.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }

        val mid = (SecondaryResizeCalculator.COMPACT_WIDTH_DP + SecondaryResizeCalculator.EXPANDED_WIDTH_DP) / 2
        val expanded = clampedW >= mid
        sizeIconView?.apply {
            setImageDrawable(ExpandArrowsDrawable(isExpanded = expanded, tint = Color.rgb(222, 234, 246)))
            contentDescription = if (expanded) "缩小副屏窗口" else "放大副屏窗口"
        }
        rootFrame?.let { frame ->
            frame.requestLayout()
            layoutParams?.let { params ->
                runCatching { windowManager?.updateViewLayout(frame, params) }
            }
        }
        val status = engine.snapshot.value.displayStatus
        val dispW = status.width.takeIf { it > 0 } ?: 720
        val dispH = status.height.takeIf { it > 0 } ?: 1280
        textureView?.let { tv ->
            tv.setSourceBufferSize(dispW, dispH)
            tv.post {
                runCatching { tv.surfaceTexture?.setDefaultBufferSize(dispW, dispH) }
                tv.setTransform(Matrix())
            }
        }
    }

    private fun updateViews(snapshot: SecondaryEngineSnapshot) {
        val displayId = snapshot.displayStatus.displayId
        statusPillView?.text = when {
            takeoverActive -> "● 接管中"
            activeMode == SecondaryStreamMode.HARDWARE_SURFACE -> "● LIVE · 60fps"
            else -> "● LIVE · 连续流"
        }
        captionView?.text = when {
            takeoverActive && manualFeedback.isNotBlank() -> manualFeedback
            takeoverActive -> "点/滑画面控副屏 · 拖底角调大小"
            snapshot.stepSummary.isNotBlank() -> snapshot.stepSummary
            activeMode == SecondaryStreamMode.HARDWARE_SURFACE -> "副屏 #$displayId · 硬件直播中"
            snapshot.activePackage.isNotBlank() -> "副屏 #$displayId · ${snapshot.activePackage.substringAfterLast('.')}"
            else -> "副屏 #$displayId · ${snapshot.displayStatus.transport}"
        }
        if (activeMode == SecondaryStreamMode.LIVE_POLLING) {
            val bitmap = snapshot.previewBitmap
            if (bitmap != null && !bitmap.isRecycled) {
                imageView?.setImageBitmap(bitmap)
            }
        }
        pauseBtnView?.visibility = if (snapshot.runningTask && !takeoverActive) View.VISIBLE else View.GONE
        watchSwitchMainBtnView?.visibility = View.VISIBLE
    }

    fun destroy() {
        hide()
        scope.cancel()
    }

    /** Crisp custom vector diagonal expand/shrink arrows (independent of system fonts). */
    private class ExpandArrowsDrawable(
        private val isExpanded: Boolean,
        tint: Int,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = maxOf(2f, minOf(w, h) * 0.11f)
            val pad = minOf(w, h) * 0.16f
            val l = b.left + pad
            val t = b.top + pad
            val r = b.right - pad
            val bt = b.bottom - pad
            val head = (r - l) * 0.34f
            val midX = (l + r) / 2f
            val midY = (t + bt) / 2f
            val gap = (r - l) * 0.12f

            val path = Path()
            if (!isExpanded) {
                // Outward expand arrows (top-right & bottom-left)
                path.moveTo(midX + gap, midY - gap)
                path.lineTo(r, t)
                path.moveTo(r - head, t)
                path.lineTo(r, t)
                path.lineTo(r, t + head)

                path.moveTo(midX - gap, midY + gap)
                path.lineTo(l, bt)
                path.moveTo(l, bt - head)
                path.lineTo(l, bt)
                path.lineTo(l + head, bt)
            } else {
                // Inward shrink arrows (pointing toward center)
                val ix1 = midX + gap * 0.8f
                val iy1 = midY - gap * 0.8f
                path.moveTo(r, t)
                path.lineTo(ix1, iy1)
                path.moveTo(ix1, iy1 - head * 0.85f)
                path.lineTo(ix1, iy1)
                path.lineTo(ix1 + head * 0.85f, iy1)

                val ix2 = midX - gap * 0.8f
                val iy2 = midY + gap * 0.8f
                path.moveTo(l, bt)
                path.lineTo(ix2, iy2)
                path.moveTo(ix2 - head * 0.85f, iy2)
                path.lineTo(ix2, iy2)
                path.lineTo(ix2, iy2 + head * 0.85f)
            }
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Crisp custom vector geometric close X icon. */
    private class CloseCrossDrawable(tint: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = maxOf(2f, minOf(w, h) * 0.12f)
            val pad = minOf(w, h) * 0.24f
            canvas.drawLine(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad, paint)
            canvas.drawLine(b.right - pad, b.top + pad, b.left + pad, b.bottom - pad, paint)
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Sleek glowing bottom-left or bottom-right curved corner resize arc. */
    private class CornerResizeGripDrawable(
        tint: Int,
        private val isLeftCorner: Boolean = false,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = maxOf(3f, h * 0.14f)
            val pad = paint.strokeWidth * 0.9f
            val r = minOf(w, h) * 0.55f
            val path = Path()
            if (isLeftCorner) {
                val x0 = b.left + pad
                val y0 = b.bottom - pad
                path.moveTo(x0, y0 - r)
                path.quadTo(x0, y0, x0 + r * 1.4f, y0)
            } else {
                val x0 = b.right - pad
                val y0 = b.bottom - pad
                path.moveTo(x0, y0 - r)
                path.quadTo(x0, y0, x0 - r * 1.4f, y0)
            }
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * TextureView subclass that pins its SurfaceTexture BufferQueue to the VirtualDisplay's native
     * resolution (e.g. 720x1280) across every layout/resize pass so SurfaceFlinger always renders
     * 100% of the virtual screen and GPU texture scaling maps the entire frame with zero cropping.
     */
    private class FullFrameTextureView(
        context: android.content.Context,
        private var sourceWidth: Int,
        private var sourceHeight: Int,
    ) : TextureView(context) {
        fun setSourceBufferSize(width: Int, height: Int) {
            sourceWidth = width.coerceAtLeast(1)
            sourceHeight = height.coerceAtLeast(1)
            runCatching { surfaceTexture?.setDefaultBufferSize(sourceWidth, sourceHeight) }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            runCatching { surfaceTexture?.setDefaultBufferSize(sourceWidth, sourceHeight) }
            setTransform(Matrix())
        }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1100L
    }
}
