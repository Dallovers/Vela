package com.dallovers.phoneagent.secondary

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.Typeface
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
 * Draggable, non-focusable floating live-stream preview window rendered via AccessibilityService.
 *
 * Visual style ("Midnight Signal"):
 * - Roomy top bar: Live status pill ("● LIVE · 60fps" / "● 手动接管中") + two 34dp circular buttons (resize, close).
 * - Rounded 14dp live viewport supporting both 30-60 FPS hardware Surface streaming (Shizuku)
 *   and non-colliding ~1 FPS continuous polling (external USB scrcpy), plus a brief touch ripple on manual taps.
 * - Thumb-friendly 40dp bottom dock:
 *   - Watching mode: "接管操控" (plus "暂停" while AI runs)
 *   - Takeover mode: "← 返回" + high-contrast "取消接管"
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
    private var statusPillView: TextView? = null
    private var sizeBtnView: TextView? = null
    private var captionView: TextView? = null
    private var viewportContainer: FrameLayout? = null
    private var textureView: TextureView? = null
    private var imageView: ImageView? = null
    private var rippleView: View? = null
    private var watchDockView: LinearLayout? = null
    private var pauseBtnView: TextView? = null
    private var takeoverDockView: LinearLayout? = null

    private var expandedSize = false
    private var manualFeedback: String = ""
    private var pollingJob: Job? = null
    private var rippleJob: Job? = null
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
        rippleJob?.cancel()
        rippleJob = null
        rootView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootView = null
        layoutParams = null
        statusPillView = null
        sizeBtnView = null
        captionView = null
        viewportContainer = null
        textureView = null
        imageView = null
        rippleView = null
        watchDockView = null
        pauseBtnView = null
        takeoverDockView = null
        activeMode = SecondaryStreamMode.IDLE
        takeoverActive = false
        manualFeedback = ""
        boundDisplayId = null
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
                updateViews(engine.snapshot.value)
            } else if (visible && boundDisplayId == displayId) {
                runCatching { surface.release() }
                boundSurface = null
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

        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            elevation = dp(12).toFloat()
        }

        // Roomy top header bar: left status pill + flexible drag handle + two 34dp circular buttons
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val statusPill = TextView(service).apply {
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val dragSpacer = View(service).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        }

        fun circleIconButton(glyph: String, description: String, onClick: () -> Unit): TextView =
            TextView(service).apply {
                text = glyph
                contentDescription = description
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.rgb(222, 234, 246))
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.rgb(30, 48, 68))
                    setStroke(dp(1), Color.argb(95, 130, 165, 196))
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                setOnClickListener { onClick() }
            }

        val sizeBtn = circleIconButton("⤢", "放大副屏窗口") {
            expandedSize = !expandedSize
            applyViewportDimensions()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        }

        val closeBtn = circleIconButton("✕", "收起副屏直播") {
            engine.setMiniPreviewVisible(false)
        }

        header.addView(statusPill)
        header.addView(dragSpacer)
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
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), dp(COMPACT_HEIGHT_DP)).apply {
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
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        card.addView(caption)

        // Bottom Dock A: Watching Mode ("接管操控" + optional "暂停")
        val watchDock = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val takeoverStartBtn = TextView(service).apply {
            text = "接管操控"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(248, 206, 124))
            minHeight = dp(40)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(46, 39, 28))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.argb(170, 212, 155, 68))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.35f)
            setOnClickListener { toggleTakeover(true) }
        }
        val pauseBtn = TextView(service).apply {
            text = "暂停"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(184, 58, 58))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 0.75f).apply {
                marginStart = dp(8)
            }
            visibility = View.GONE
            setOnClickListener { controller.stop("已从直播小窗暂停副屏任务") }
        }
        watchDock.addView(takeoverStartBtn)
        watchDock.addView(pauseBtn)
        card.addView(watchDock)

        // Bottom Dock B: Takeover Mode ("← 返回" + high-contrast "取消接管")
        val takeoverDock = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(COMPACT_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val backBtn = TextView(service).apply {
            text = "← 返回"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(230, 239, 248))
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(31, 51, 71))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), Color.argb(130, 96, 134, 170))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(8)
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
        val cancelTakeoverBtn = TextView(service).apply {
            text = "取消接管"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(22, 18, 10))
            minHeight = dp(40)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(245, 166, 35))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.15f)
            setOnClickListener { toggleTakeover(false) }
        }
        takeoverDock.addView(backBtn)
        takeoverDock.addView(cancelTakeoverBtn)
        card.addView(takeoverDock)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(116)
        }

        // Drag the floating card via status pill or header spacer (without interfering with icon button clicks).
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        val dragListener = View.OnTouchListener { _, event ->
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
        statusPill.setOnTouchListener(dragListener)
        dragSpacer.setOnTouchListener(dragListener)

        val added = runCatching {
            windowManager?.addView(card, params)
            true
        }.getOrDefault(false)
        if (added) {
            rootView = card
            layoutParams = params
            statusPillView = statusPill
            sizeBtnView = sizeBtn
            captionView = caption
            viewportContainer = viewport
            textureView = tv
            imageView = iv
            rippleView = ripple
            watchDockView = watchDock
            pauseBtnView = pauseBtn
            takeoverDockView = takeoverDock
            updateModeStyling()
            val initialMode = SecondaryStreamModeSelector.choose(snapshot.displayStatus, snapshot.shizuku.isConnected)
            switchStreamMode(snapshot, displayId, initialMode)
            updateViews(snapshot)
        }
    }

    private fun updateModeStyling() {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        rootView?.background = GradientDrawable().apply {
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
        watchDockView?.visibility = if (takeoverActive) View.GONE else View.VISIBLE
        takeoverDockView?.visibility = if (takeoverActive) View.VISIBLE else View.GONE
    }

    private fun applyViewportDimensions() {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val w = dp(if (expandedSize) EXPANDED_WIDTH_DP else COMPACT_WIDTH_DP)
        val h = dp(if (expandedSize) EXPANDED_HEIGHT_DP else COMPACT_HEIGHT_DP)
        (statusPillView?.parent as? View)?.let { header ->
            header.layoutParams = (header.layoutParams as? LinearLayout.LayoutParams)?.apply { width = w }
        }
        viewportContainer?.layoutParams = (viewportContainer?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
            height = h
        }
        captionView?.layoutParams = (captionView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
        }
        watchDockView?.layoutParams = (watchDockView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
        }
        takeoverDockView?.layoutParams = (takeoverDockView?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            width = w
        }
        sizeBtnView?.apply {
            text = if (expandedSize) "⤡" else "⤢"
            contentDescription = if (expandedSize) "缩小副屏窗口" else "放大副屏窗口"
        }
        rootView?.let { card ->
            layoutParams?.let { params ->
                runCatching { windowManager?.updateViewLayout(card, params) }
            }
        }
    }

    private fun updateViews(snapshot: SecondaryEngineSnapshot) {
        val displayId = snapshot.displayStatus.displayId
        statusPillView?.text = when {
            takeoverActive -> "● 手动接管中"
            activeMode == SecondaryStreamMode.HARDWARE_SURFACE -> "● LIVE · 60fps"
            else -> "● LIVE · 连续流"
        }
        captionView?.text = when {
            takeoverActive && manualFeedback.isNotBlank() -> manualFeedback
            takeoverActive -> "点/滑画面直接控副屏"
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
    }

    fun destroy() {
        hide()
        scope.cancel()
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1100L
        const val COMPACT_WIDTH_DP = 168
        const val COMPACT_HEIGHT_DP = 298
        const val EXPANDED_WIDTH_DP = 232
        const val EXPANDED_HEIGHT_DP = 412
    }
}
