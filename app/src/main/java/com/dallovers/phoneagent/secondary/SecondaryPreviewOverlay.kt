package com.dallovers.phoneagent.secondary

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dallovers.phoneagent.AgentController

/**
 * Draggable, non-focusable floating mini-preview window rendered via AccessibilityService.
 * Lets the user peek at what Vela is doing on the secondary display without stealing main-screen focus.
 */
internal class SecondaryPreviewOverlay(
    private val service: AccessibilityService,
    private val engine: SecondaryDisplayEngine,
    private val controller: AgentController,
) {
    private val windowManager get() = service.getSystemService(WindowManager::class.java)
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var imageView: ImageView? = null
    private var stopButtonView: TextView? = null

    val visible: Boolean get() = rootView != null

    fun render(snapshot: SecondaryEngineSnapshot) {
        val shouldShow = snapshot.miniPreviewVisible && snapshot.displayStatus.available
        if (!shouldShow) {
            hide()
            return
        }
        if (rootView == null) {
            attach(snapshot)
        }
        updateViews(snapshot)
    }

    fun hide() {
        rootView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootView = null
        layoutParams = null
        titleView = null
        statusView = null
        imageView = null
        stopButtonView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attach(snapshot: SecondaryEngineSnapshot) {
        val density = service.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(236, 17, 25, 36))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(140, 48, 213, 168))
            }
            elevation = dp(8).toFloat()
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
        val close = TextView(service).apply {
            text = "收起"
            textSize = 11f
            setTextColor(Color.rgb(210, 220, 232))
            setPadding(dp(6), dp(2), dp(2), dp(2))
            setOnClickListener { engine.setMiniPreviewVisible(false) }
        }
        header.addView(title)
        header.addView(close)
        card.addView(header)

        val preview = ImageView(service).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.rgb(10, 14, 20))
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(224)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
        card.addView(preview)

        val status = TextView(service).apply {
            textSize = 10f
            setTextColor(Color.rgb(225, 233, 242))
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(dp(132), LinearLayout.LayoutParams.WRAP_CONTENT)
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
            layoutParams = LinearLayout.LayoutParams(dp(132), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
            setOnClickListener { controller.stop("已从缩略预览暂停副屏任务") }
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
            statusView = status
            imageView = preview
            stopButtonView = stop
            updateViews(snapshot)
        }
    }

    private fun updateViews(snapshot: SecondaryEngineSnapshot) {
        val displayId = snapshot.displayStatus.displayId
        titleView?.text = if (snapshot.runningTask) "● 副屏 #$displayId 执行中" else "● 副屏 #$displayId 待命"
        statusView?.text = when {
            snapshot.stepSummary.isNotBlank() -> snapshot.stepSummary
            snapshot.activePackage.isNotBlank() -> "前台：${snapshot.activePackage}"
            else -> "${snapshot.displayStatus.transport} ${snapshot.displayStatus.resolutionSummary}".trim()
        }
        val bitmap = snapshot.previewBitmap
        if (bitmap != null && !bitmap.isRecycled) {
            imageView?.setImageBitmap(bitmap)
        }
        stopButtonView?.visibility = if (snapshot.runningTask) View.VISIBLE else View.GONE
    }
}
