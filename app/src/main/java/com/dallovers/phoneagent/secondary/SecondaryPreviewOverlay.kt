package com.dallovers.phoneagent.secondary

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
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
    private var sizeToggleView: TextView? = null
    private var statusView: TextView? = null
    private var viewportContainer: FrameLayout? = null
    private var textureView: TextureView? = null
    private var imageView: ImageView? = null
    private var stopButtonView: TextView? = null

    private var expandedSize = false
    private var pollingJob: Job? = null
    private var boundDisplayId: Int? = null
    private var boundSurface: Surface? = null
    private var hardwareSurfaceAttached = false

    val visible: Boolean get() = rootView != null
    var activeMode: SecondaryStreamMode = SecondaryStreamMode.IDLE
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
        sizeToggleView = null
        statusView = null
        viewportContainer = null
        textureView = null
        imageView = null
        stopButtonView = null
        activeMode = SecondaryStreamMode.IDLE
        boundDisplayId = null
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
                // Gracefully degrade to continuous polling if OEM rejects live surface swap.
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
                val frame = phoneService?.tryCapturePreviewBitmap(displayId)
                if (frame != null) {
                    try {
                        engine.updatePreviewFrameOnly(displayId, frame)
                    } finally {
                        frame.recycle()
                    }
                }
                delay(POLL_INTERVAL_MS)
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
            background = GradientDrawable().apply {
                setColor(Color.argb(240, 15, 23, 34))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(175, 48, 213, 168))
            }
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
        val sizeBtn = TextView(service).apply {
            text = "放大"
            textSize = 11f
            setTextColor(Color.rgb(190, 212, 230))
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener {
                expandedSize = !expandedSize
                applyViewportDimensions()
            }
        }
        val close = TextView(service).apply {
            text = "收起"
            textSize = 11f
            setTextColor(Color.rgb(225, 233, 242))
            setPadding(dp(4), dp(2), dp(2), dp(2))
            setOnClickListener { engine.setMiniPreviewVisible(false) }
        }
        header.addView(title)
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
            sizeToggleView = sizeBtn
            statusView = status
            viewportContainer = viewport
            textureView = tv
            imageView = iv
            stopButtonView = stop
            val initialMode = SecondaryStreamModeSelector.choose(snapshot.displayStatus, snapshot.shizuku.isConnected)
            switchStreamMode(snapshot, displayId, initialMode)
            updateViews(snapshot)
        }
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
        titleView?.text = if (snapshot.runningTask) "● 副屏 #$displayId 执行中" else "● 副屏 #$displayId LIVE"
        modeBadgeView?.text = activeMode.badge
        statusView?.text = when {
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
        stopButtonView?.visibility = if (snapshot.runningTask) View.VISIBLE else View.GONE
    }

    fun destroy() {
        hide()
        scope.cancel()
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1100L
        const val COMPACT_WIDTH_DP = 144
        const val COMPACT_HEIGHT_DP = 256
        const val EXPANDED_WIDTH_DP = 210
        const val EXPANDED_HEIGHT_DP = 374
    }
}
