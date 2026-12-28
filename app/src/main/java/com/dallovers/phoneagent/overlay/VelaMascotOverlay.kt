package com.dallovers.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.MainActivity
import com.dallovers.phoneagent.R
import com.dallovers.phoneagent.autonomy.MascotSkinManifest
import com.dallovers.phoneagent.autonomy.MascotState
import com.dallovers.phoneagent.autonomy.QuietHours
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.SkinKind
import com.dallovers.phoneagent.autonomy.WatchdogCreationResult
import com.dallovers.phoneagent.autonomy.WatchdogEngine
import com.dallovers.phoneagent.proactive.AppLabels
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.CalendarDraft
import com.dallovers.phoneagent.proactive.CalendarTool
import com.dallovers.phoneagent.proactive.CalendarWriteOutcome
import com.dallovers.phoneagent.proactive.DeadlineParser
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import com.dallovers.phoneagent.proactive.ReconConfig
import com.dallovers.phoneagent.proactive.SignalSource
import com.dallovers.phoneagent.proactive.WebSnippetPolicy
import com.dallovers.phoneagent.ui.theme.overlayPalette
import com.dallovers.phoneagent.v05.MascotSettings
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** Mascot moods mapped onto the nailong pack: idle / thinking / working / happy / resting. */
enum class MascotMood { IDLE, THINKING, WORKING, HAPPY, SLEEPING }

/**
 * Desktop floating mascot (v0.5) hosted by [PhoneAccessibilityService].
 *
 * Uses `TYPE_ACCESSIBILITY_OVERLAY`, so it needs no extra overlay permission and a tap can
 * read the current screen straight from the accessibility tree.
 *
 * - Drag anywhere, release → snaps to the nearer side; after a few seconds it tucks half
 *   off-screen so it never blocks text, and peeks back out on touch.
 * - Tap → reads the current screen and shows four solid (no blur) buttons:
 *   总结这一页 / 帮我盯着更新 / 记个提醒 · 加日历 / 直接问 Vela.
 * - Long press → 先藏起来（通知栏随时叫出） / 打开 Vela.
 * - Skin: built-in nailong grid pack (assets/mascot/nailong, 8×11 from pet.json) or a
 *   local GIF / WebP / custom pet.json+spritesheet pack imported via [MascotSkinStore].
 */
class VelaMascotOverlay(private val service: AccessibilityService) {
    private val density = service.resources.displayMetrics.density
    private val wm = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val skinStore = MascotSkinStore(service)

    private var attached = false
    private var mascotView: MascotView? = null
    private var mascotParams: WindowManager.LayoutParams? = null
    private var panelRoot: View? = null
    private var panelOpen = false
    private var screenOn = true
    private var working = false
    private var quiet = false
    private var happyUntil = 0L
    private var dockedLeft = false
    private var halfHidden = false
    private var hiddenByUser = false
    private var suppressedByProtectedApp = false
    private var actionAnimator: ValueAnimator? = null
    private var lastSnapshot = ScreenSnapshot("", "", "", emptyList())
    private var lastPanelKind: String = ""

    private val baseMascotWidth = dp(76)
    private val baseMascotHeight = dp(82)
    private var mascotScale = 1f
    private val mascotWidth: Int get() = (baseMascotWidth * mascotScale).roundToInt().coerceAtLeast(dp(40))
    private val mascotHeight: Int get() = (baseMascotHeight * mascotScale).roundToInt().coerceAtLeast(dp(44))
    private val panelWidth = dp(244)
    /** v0.6 live mascot settings: master switch, size and edge-hide from VelaV05Controller. */
    private var settingsConfigured = false
    private var settingsEnabled = false
    private var edgeHideEnabled = true

    private val halfHideRunnable = Runnable { hideHalf() }
    private val moodRevertRunnable = Runnable { applyMood() }

    fun attach() {
        if (attached) return
        attached = true
        active = this
        if (settingsConfigured && settingsEnabled) showMascot()
    }

    /**
     * Applies the live mascot settings from [com.dallovers.phoneagent.v05.VelaV05Controller.mascot]:
     * master switch shows/hides immediately, size rescales in place, and 贴边自动隐身 toggles
     * the half-hide timer. The protected-app suppression ([setSuppressedByProtectedApp]) always wins.
     */
    fun applyMascotSettings(settings: MascotSettings) {
        handler.post {
            settingsConfigured = true
            settingsEnabled = settings.enabled
            edgeHideEnabled = settings.edgeHide
            val newScale = settings.size.scale
            val scaleChanged = mascotScale != newScale
            mascotScale = newScale
            if (!attached) return@post
            if (!settings.enabled) {
                cancelHalfHide()
                removePanel()
                removeMascotView()
                halfHidden = false
                hiddenByUser = false
                return@post
            }
            if (suppressedByProtectedApp) return@post
            if (mascotView == null) {
                showMascot()
            } else {
                if (scaleChanged) resizeMascot()
                if (!settings.edgeHide) {
                    cancelHalfHide()
                    peekOut()
                } else if (!halfHidden) {
                    scheduleHalfHide()
                }
            }
        }
    }

    /** Re-applies width/height for the new 小/中/大 size without recreating the overlay. */
    private fun resizeMascot() {
        val view = mascotView ?: return
        val params = mascotParams ?: return
        val bounds = wm.currentWindowMetrics.bounds
        params.width = mascotWidth
        params.height = mascotHeight
        val maxX = (bounds.width() - mascotWidth).coerceAtLeast(0)
        val maxY = (bounds.height() - mascotHeight - dp(24)).coerceAtLeast(dp(24))
        params.x = if (halfHidden) halfHiddenX(dockedLeft) else if (dockedLeft) 0 else maxX
        params.y = params.y.coerceIn(dp(24), maxY)
        runCatching { wm.updateViewLayout(view, params) }
    }

    fun detach() {
        attached = false
        if (active === this) active = null
        handler.removeCallbacksAndMessages(null)
        actionAnimator?.cancel()
        removePanel()
        removeMascotView()
        cancelRecallNotification(service)
    }

    // ---------------------------------------------------------------------
    // Public state hooks (Service / Listener / Runtime wire into these)
    // ---------------------------------------------------------------------

    fun pulseHappy() {
        handler.post {
            if (!attached || suppressedByProtectedApp || mascotView == null) return@post
            // While half-hidden only a sliver is on screen, so the laugh would be invisible.
            // Peek fully out for the pulse, then tuck back to the edge once the laugh ends.
            if (halfHidden) peekOut()
            happyUntil = SystemClock.uptimeMillis() + HAPPY_PULSE_MS
            applyMood()
            handler.removeCallbacks(moodRevertRunnable)
            handler.postDelayed(moodRevertRunnable, HAPPY_PULSE_MS + 40L)
            if (!panelOpen) scheduleHalfHide()
        }
    }

    fun setWorking(active: Boolean) {
        if (working == active) return
        working = active
        applyMood()
    }

    fun setScreenOn(on: Boolean) {
        if (screenOn == on) return
        screenOn = on
        if (!on) removePanel()
        applyMood()
    }

    fun setQuietHours(quietHours: String) {
        val nowQuiet = runCatching { QuietHours.contains(quietHours, System.currentTimeMillis()) }.getOrDefault(false)
        if (quiet == nowQuiet) return
        quiet = nowQuiet
        if (nowQuiet) removePanel()
        applyMood()
    }

    /** Auto-hides the mascot over WeChat and payment/banking apps so it never triggers risk controls. */
    fun setSuppressedByProtectedApp(suppressed: Boolean) {
        handler.post {
            if (suppressedByProtectedApp == suppressed) return@post
            suppressedByProtectedApp = suppressed
            if (!attached) return@post
            if (suppressed) {
                cancelHalfHide()
                removePanel()
                removeMascotView()
            } else if (!hiddenByUser && mascotView == null) {
                showMascot()
                applyMood()
            }
        }
    }

    /** Brings the mascot back to the edge (from the notification "叫回奶龙" entry). */
    fun recall() {
        handler.post {
            hiddenByUser = false
            cancelRecallNotification(service)
            if (!attached || suppressedByProtectedApp) return@post
            if (mascotView == null) {
                showMascot()
            } else {
                peekOut()
                scheduleHalfHide()
            }
            applyMood()
        }
    }

    fun reloadSkin() {
        handler.post {
            if (!attached) return@post
            mascotView?.loadSkin(skinStore.currentSkin())
        }
    }

    /** Rotation / window-size change: drop any open panel and keep the mascot on screen. */
    fun refreshPosition() {
        handler.post {
            removePanel()
            val view = mascotView ?: return@post
            val params = mascotParams ?: return@post
            val bounds = wm.currentWindowMetrics.bounds
            val maxX = (bounds.width() - mascotWidth).coerceAtLeast(0)
            val maxY = (bounds.height() - mascotHeight - dp(24)).coerceAtLeast(dp(24))
            params.x = if (halfHidden) halfHiddenX(dockedLeft) else if (dockedLeft) 0 else maxX
            params.y = params.y.coerceIn(dp(24), maxY)
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    fun isVisible(): Boolean = mascotView != null

    // ---------------------------------------------------------------------
    // Mascot window
    // ---------------------------------------------------------------------

    private fun showMascot() {
        if (!attached || mascotView != null || !settingsEnabled || suppressedByProtectedApp) return
        val view = MascotView(service)
        val bounds = wm.currentWindowMetrics.bounds
        val params = WindowManager.LayoutParams(
            mascotWidth,
            mascotHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bounds.width() - mascotWidth
            y = (bounds.height() * 0.58f).toInt().coerceIn(dp(48), bounds.height() - mascotHeight - dp(72))
        }
        val added = runCatching { wm.addView(view, params) }.isSuccess
        if (!added) return
        mascotParams = params
        mascotView = view
        dockedLeft = false
        halfHidden = false
        view.loadSkin(skinStore.currentSkin())
        scheduleHalfHide()
        applyMood()
    }

    private fun removeMascotView() {
        val view = mascotView ?: return
        mascotView = null
        runCatching { wm.removeView(view) }
        view.release()
    }

    private fun edgeX(left: Boolean): Int {
        val screenW = wm.currentWindowMetrics.bounds.width()
        return if (left) 0 else (screenW - mascotWidth).coerceAtLeast(0)
    }

    private fun halfHiddenX(left: Boolean): Int {
        val screenW = wm.currentWindowMetrics.bounds.width()
        return if (left) -(mascotWidth * 0.56f).toInt() else (screenW - mascotWidth * 0.44f).toInt()
    }

    private fun animateTo(targetX: Int, duration: Long, onEnd: (() -> Unit)? = null) {
        val view = mascotView ?: return
        val params = mascotParams ?: return
        actionAnimator?.cancel()
        val startX = params.x
        if (startX == targetX || duration <= 0L) {
            params.x = targetX
            runCatching { wm.updateViewLayout(view, params) }
            onEnd?.invoke()
            return
        }
        var wasCancelled = false
        val animator = ValueAnimator.ofInt(startX, targetX).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                params.x = animation.animatedValue as Int
                runCatching { wm.updateViewLayout(view, params) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!wasCancelled) onEnd?.invoke()
                }
            })
        }
        actionAnimator = animator
        animator.start()
    }

    private fun snapToNearestEdge() {
        val params = mascotParams ?: return
        val screenW = wm.currentWindowMetrics.bounds.width()
        val center = params.x + mascotWidth / 2
        dockedLeft = center < screenW / 2
        halfHidden = false
        animateTo(edgeX(dockedLeft), 180L) { scheduleHalfHide() }
    }

    private fun scheduleHalfHide() {
        handler.removeCallbacks(halfHideRunnable)
        if (!attached || panelOpen || !edgeHideEnabled || !settingsEnabled) return
        handler.postDelayed(halfHideRunnable, HALF_HIDE_DELAY_MS)
    }

    private fun cancelHalfHide() {
        handler.removeCallbacks(halfHideRunnable)
    }

    private fun hideHalf() {
        if (!attached || panelOpen || mascotView == null || !edgeHideEnabled) return
        val view = mascotView as? MascotView ?: return
        if (view.isDraggingNow()) return
        halfHidden = true
        animateTo(halfHiddenX(dockedLeft), 280L)
    }

    private fun peekOut() {
        if (!halfHidden) return
        halfHidden = false
        actionAnimator?.cancel()
        animateTo(edgeX(dockedLeft), 200L)
    }

    private fun applyMood() {
        val mood = effectiveMood()
        mascotView?.setMood(mood)
    }

    private fun effectiveMood(): MascotMood = when {
        SystemClock.uptimeMillis() < happyUntil -> MascotMood.HAPPY
        !screenOn || quiet -> MascotMood.SLEEPING
        working -> MascotMood.WORKING
        panelOpen -> MascotMood.THINKING
        else -> MascotMood.IDLE
    }

    // ---------------------------------------------------------------------
    // Reading the current screen (from the accessibility tree, no OCR needed)
    // ---------------------------------------------------------------------

    private data class ScreenSnapshot(
        val text: String,
        val packageName: String,
        val appLabel: String,
        val urls: List<String>,
    ) {
        fun titleCandidate(): String {
            val line = text.split('\n').map { it.trim() }
                .firstOrNull { it.length in 2..30 && it.any { ch -> ch.isLetter() } }
            return line ?: "提醒"
        }
    }

    private fun readScreen(): ScreenSnapshot {
        val roots = ArrayList<AccessibilityNodeInfo>()
        val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull()
        val initialPkg = activeRoot?.packageName?.toString().orEmpty()
        if (SensitiveAppShield.isProtectedFromAutomation(initialPkg)) {
            return ScreenSnapshot("", initialPkg, AppLabels.get(service, initialPkg), emptyList())
        }
        if (activeRoot != null) roots += activeRoot
        // rootInActiveWindow only exposes the top-most window; in browsers / apps with a
        // bottom sheet (e.g. "设为默认浏览器") the page behind it is a sibling application
        // window of the same package, so collect those too (never our own overlay).
        runCatching {
            val activePkg = activeRoot?.packageName?.toString().orEmpty()
            val activeWindowId = activeRoot?.windowId ?: -1
            service.windows.orEmpty().forEach { window ->
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@forEach
                if (window.id == activeWindowId) return@forEach
                val root = window.root ?: return@forEach
                val pkg = root.packageName?.toString().orEmpty()
                if (SensitiveAppShield.isProtectedFromAutomation(pkg)) return@forEach
                if (activePkg.isNotEmpty() && pkg != activePkg) return@forEach
                roots += root
            }
        }
        if (roots.isEmpty()) return ScreenSnapshot("", "", "", emptyList())
        val collector = ScreenTextCollector()
        roots.forEach { collector.collect(it) }
        val text = collector.text()
        val pkg = collector.packageName
        val label = if (pkg.isBlank()) "" else AppLabels.get(service, pkg)
        return ScreenSnapshot(text, pkg, label, collector.urls())
    }

    /** Collects visible text / content descriptions from the window tree in order. */
    private class ScreenTextCollector {
        private val pieces = ArrayList<String>()
        private val rawUrls = LinkedHashSet<String>()
        var packageName: String = ""
            private set

        fun collect(root: AccessibilityNodeInfo) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 600 && pieces.size < 220) {
                val node = queue.removeFirst()
                visited++
                if (packageName.isEmpty()) {
                    packageName = node.packageName?.toString().orEmpty()
                }
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val line = text.ifEmpty { desc }
                if (line.isNotEmpty() && (pieces.isEmpty() || pieces.last() != line)) {
                    pieces += line
                    URL_PATTERN.findAll(line).forEach { match -> rawUrls += match.value.trimEnd('.', ',', '。', '）', ')', '，') }
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.add(it) }
                }
            }
        }

        fun text(): String = pieces.joinToString("\n").take(MAX_SCREEN_CHARS)

        fun urls(): List<String> = rawUrls.toList()

        companion object {
            private const val MAX_SCREEN_CHARS = 2800
            private val URL_PATTERN = Regex("https?://[^\\s，。；、）)】\\]\"'<>]+")
        }
    }

    // ---------------------------------------------------------------------
    // Panels — minimal paper-white / obsidian Liquid Glass styling (de-greened)
    // ---------------------------------------------------------------------

    private fun overlayDark(): Boolean =
        (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun panelColumn(): LinearLayout {
        val dark = overlayDark()
        val palette = overlayPalette(dark)
        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                colors = intArrayOf(
                    if (dark) 0xF21E1E21.toInt() else 0xF7FFFFFF.toInt(),
                    if (dark) 0xE6141416.toInt() else 0xEBF3F4F6.toInt(),
                )
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                setStroke(dp(1).coerceAtLeast(1), if (dark) 0x45FFFFFF else 0xFFFFFFFF.toInt())
            }
            elevation = dp(10).toFloat()
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
    }

    private fun panelHeader(title: String): LinearLayout {
        val palette = overlayPalette(overlayDark())
        return LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(service).apply {
                text = title
                textSize = 14f
                setTextColor(palette.textPrimary)
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(service).apply {
                text = "收起"
                textSize = 12f
                setTextColor(palette.textSecondary)
                setPadding(dp(10), dp(4), dp(2), dp(4))
                setOnClickListener { removePanel() }
            })
        }
    }

    private fun panelBody(message: String): TextView = TextView(service).apply {
        val palette = overlayPalette(overlayDark())
        text = message
        textSize = 13f
        setTextColor(palette.textSecondary)
        setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(0, dp(8), 0, dp(2))
    }

    private fun panelButton(label: String, emphasized: Boolean = false, onClick: () -> Unit): TextView {
        val dark = overlayDark()
        val palette = overlayPalette(dark)
        val onPrimary = if (dark) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        return TextView(service).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(if (emphasized) onPrimary else palette.textPrimary)
            if (emphasized) setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(if (emphasized) palette.brandPrimary else palette.surfaceElevated)
                if (!emphasized) setStroke(dp(1).coerceAtLeast(1), palette.outlineSubtle)
            }
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
        }
    }

    private fun showPanel(column: LinearLayout, kind: String) {
        removePanel()
        lastPanelKind = kind
        val bounds = wm.currentWindowMetrics.bounds
        val mascotY = mascotParams?.y ?: (bounds.height() / 2)
        val estimatedHeight = dp(250)
        val y = if (mascotY > bounds.height() / 2) {
            (mascotY - estimatedHeight).coerceAtLeast(dp(40))
        } else {
            (mascotY + mascotHeight + dp(8)).coerceAtMost((bounds.height() - estimatedHeight).coerceAtLeast(dp(40)))
        }
        val x = if (dockedLeft || mascotParams == null) dp(12) else (bounds.width() - panelWidth - dp(12)).coerceAtLeast(dp(12))
        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
        val added = runCatching { wm.addView(column, params) }.isSuccess
        if (!added) return
        panelRoot = column
        panelOpen = true
        cancelHalfHide()
        applyMood()
    }

    private fun removePanel() {
        val root = panelRoot ?: return
        panelRoot = null
        panelOpen = false
        lastPanelKind = ""
        runCatching { wm.removeView(root) }
        if (attached) {
            applyMood()
            scheduleHalfHide()
        }
    }

    private fun onMascotTapped() {
        peekOut()
        if (panelOpen) {
            removePanel()
            return
        }
        cancelHalfHide()
        val snapshot = readScreen()
        lastSnapshot = snapshot
        if (SensitiveAppShield.isProtectedFromAutomation(snapshot.packageName)) {
            val column = panelColumn()
            column.addView(panelHeader("当前页面已开启保护"))
            column.addView(panelBody(SensitiveAppShield.blockReasonFor(snapshot.packageName)))
            column.addView(panelButton("知道了", emphasized = true) { removePanel() })
            showPanel(column, KIND_ACTION)
            return
        }
        showActionPanel(snapshot)
    }

    private fun showActionPanel(snapshot: ScreenSnapshot) {
        val column = panelColumn()
        column.addView(panelHeader(if (snapshot.text.isBlank()) "先打开想让我看的页面，再点我" else "看到这一页了，想让我做什么？"))
        column.addView(panelButton("总结这一页", emphasized = true) { summarizePage(snapshot) })
        column.addView(panelButton("帮我盯着更新") { requestWatch(snapshot) })
        column.addView(panelButton("记个提醒 / 加日历") { requestReminder(snapshot) })
        column.addView(panelButton("直接问 Vela") { askVela(snapshot) })
        showPanel(column, KIND_ACTION)
    }

    private fun showConfirm(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit, kind: String) {
        val column = panelColumn()
        column.addView(panelHeader(title))
        column.addView(panelBody(message))
        column.addView(panelButton(confirmLabel, emphasized = true) { onConfirm() })
        column.addView(panelButton("算了") { removePanel() })
        showPanel(column, kind)
    }

    private fun showLongPressMenu() {
        if (!attached || mascotView == null) return
        peekOut()
        cancelHalfHide()
        val column = panelColumn()
        column.addView(panelHeader("要我怎么待着？"))
        column.addView(panelButton("先藏起来（通知栏随时叫出）", emphasized = true) {
            hideToNotification()
        })
        column.addView(panelButton("打开 Vela") {
            removePanel()
            openVela()
        })
        showPanel(column, KIND_LONG_PRESS)
    }

    private fun hideToNotification() {
        hiddenByUser = true
        removePanel()
        removeMascotView()
        handler.removeCallbacks(halfHideRunnable)
        val posted = postRecallNotification()
        toast(if (posted) "我先躲到通知栏啦，点一下就回来" else "我先躲起来了，打开 Vela 就能叫回来")
    }

    // ---------------------------------------------------------------------
    // The four actions
    // ---------------------------------------------------------------------

    private fun summarizePage(snapshot: ScreenSnapshot) {
        removePanel()
        if (snapshot.text.isBlank()) {
            toast("这一页没读到文字，先打开想让我看的内容")
            return
        }
        val prompt = buildString {
            append("帮我总结一下这一页的要点")
            if (snapshot.appLabel.isNotBlank()) append("（在${snapshot.appLabel}里看到的）")
            append("；如果有截止时间、要交的东西或要做的事，也一起列出来。\n\n这一页的文字：\n")
            append(snapshot.text)
        }
        launchChat(prompt, autoSend = true)
    }

    private fun askVela(snapshot: ScreenSnapshot) {
        removePanel()
        val prompt = if (snapshot.text.isBlank()) {
            "我想问一下："
        } else {
            "我想问一下这一页的内容：\n${snapshot.text}\n\n我的问题："
        }
        launchChat(prompt, autoSend = false)
        toast("已经把这页的内容带到对话里了")
    }

    private fun requestWatch(snapshot: ScreenSnapshot) {
        val app = service.application as? AgentApplication
        if (app == null) {
            toast("Vela 还没准备好，稍后再试一下")
            removePanel()
            return
        }
        // Never let the mascot watch Vela's own screen (the snapshot would just be this app's
        // UI text and the "update" would be meaningless). Ask the owner to switch first.
        if (snapshot.packageName == service.packageName || snapshot.packageName.isBlank()) {
            toast("这是 Vela 自己的页面，先打开想让我盯着的内容再点我")
            removePanel()
            return
        }
        val engine: WatchdogEngine = app.watchdogEngine
        val url = snapshot.urls.firstOrNull { WebSnippetPolicy.isSafePublicUrl(it) }.orEmpty()
        val result = runCatching {
            engine.createFromScreen(
                packageName = snapshot.packageName,
                appLabel = snapshot.appLabel,
                screenText = snapshot.text,
                detectedUrl = url,
            )
        }.getOrNull()
        val column = panelColumn()
        when (result) {
            is WatchdogCreationResult.Created -> {
                runCatching { app.v05State.refreshWatchdogs() }
                column.addView(panelHeader("已经帮你盯着了"))
                column.addView(panelBody(result.confirmation))
            }
            is WatchdogCreationResult.Rejected -> {
                column.addView(panelHeader("这个没法盯"))
                column.addView(panelBody(result.reason))
            }
            null -> {
                toast("刚才没看明白这一页，再点我试一下")
                removePanel()
                return
            }
        }
        column.addView(panelButton("好，知道了", emphasized = true) { removePanel() })
        showPanel(column, KIND_WATCH_CONFIRM)
    }

    private fun requestReminder(snapshot: ScreenSnapshot) {
        if (snapshot.text.isBlank()) {
            toast("这一页没读到文字，先打开想让我记的内容")
            removePanel()
            return
        }
        val title = snapshot.titleCandidate()
        val deadline = runCatching { DeadlineParser.find(snapshot.text, ZonedDateTime.now()) }.getOrNull()
        if (deadline != null) {
            showConfirm(
                title = "记到日历",
                message = "帮你记一条：\n「$title」\n${deadline.dateLabel}\n写进系统日历，并提前半小时提醒你？",
                confirmLabel = "好，写进日历",
                onConfirm = {
                    removePanel()
                    val draft = deadline.toCalendarDraft(title, snapshot.text.take(500))
                    writeCalendar(draft)
                },
                kind = KIND_REMIND_CONFIRM,
            )
        } else {
            showConfirm(
                title = "没找到明确时间",
                message = "这一页没看到具体的时间点。我先把标题「$title」填好，打开日历你自己挑个时间就行。",
                confirmLabel = "打开日历",
                onConfirm = {
                    removePanel()
                    val start = System.currentTimeMillis() + 3_600_000L
                    writeCalendar(
                        CalendarDraft(
                            title = title,
                            startAtMillis = start,
                            endAtMillis = start + 1_800_000L,
                            description = snapshot.text.take(500),
                            reminderMinutes = 15,
                        ),
                    )
                },
                kind = KIND_REMIND_CONFIRM,
            )
        }
    }

    private fun writeCalendar(draft: CalendarDraft) {
        val outcome = runCatching { CalendarTool.write(service, draft) }.getOrNull()
        when (outcome) {
            is CalendarWriteOutcome.Inserted -> toast("已写进日历，提前半小时提醒你")
            is CalendarWriteOutcome.NeedPermission -> openCalendarEditor(outcome.fallbackIntent)
            is CalendarWriteOutcome.NoCalendar -> openCalendarEditor(outcome.fallbackIntent)
            is CalendarWriteOutcome.Failed -> openCalendarEditor(outcome.fallbackIntent)
            null -> toast("日历没打开，稍后再试一下")
        }
    }

    private fun openCalendarEditor(intent: Intent) {
        val ok = runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            service.startActivity(intent)
        }.isSuccess
        toast(if (ok) "已打开日历，确认一下就能保存" else "没找到日历应用")
    }

    private fun launchChat(prompt: String, autoSend: Boolean) {
        val ok = runCatching {
            service.startActivity(
                Intent(service, MainActivity::class.java)
                    .putExtra(EXTRA_MASCOT_PROMPT, prompt)
                    .putExtra(EXTRA_MASCOT_AUTO_SEND, autoSend)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }.isSuccess
        if (!ok) toast("打不开 Vela，稍后再试一下")
    }

    private fun openVela() {
        val ok = runCatching {
            service.startActivity(
                Intent(service, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }.isSuccess
        if (!ok) toast("打不开 Vela，稍后再试一下")
    }

    // ---------------------------------------------------------------------
    // "先藏起来" notification to call the mascot back
    // ---------------------------------------------------------------------

    private fun postRecallNotification(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 33 &&
            service.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = service.getSystemService(android.app.NotificationManager::class.java) ?: return false
        // IMPORTANCE_DEFAULT (not LOW): phone ROMs (vivo/OriginOS etc.) hide LOW channels inside a
        // collapsed "silent notifications" group, so the owner could not find the recall entry.
        // Sound is still explicitly cleared below, so it shows quietly in the normal shade.
        val channel = android.app.NotificationChannel(
            RECALL_CHANNEL_ID,
            "桌面奶龙",
            android.app.NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "把藏在通知栏里的奶龙叫回屏幕"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
        val intent = Intent(service, MainActivity::class.java)
            .putExtra(EXTRA_RECALL_MASCOT, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = android.app.PendingIntent.getActivity(
            service,
            RECALL_NOTIFICATION_ID,
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = android.app.Notification.Builder(service, RECALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_agent)
            .setContentTitle("奶龙在通知栏等你")
            .setContentText("点一下把我叫回屏幕")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(RECALL_NOTIFICATION_ID, notification)
        true
    }.getOrDefault(false)

    private fun toast(message: String) {
        if (message.isBlank()) return
        runCatching { Toast.makeText(service, message, Toast.LENGTH_SHORT).show() }
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    // ---------------------------------------------------------------------
    // The draggable, animated mascot view
    // ---------------------------------------------------------------------

    private inner class MascotView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val srcRect = Rect()
        private val dstRect = RectF()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

        private var skinEntry: MascotSkinEntry? = null
        private var manifest: MascotSkinManifest? = null
        private var spriteBitmap: Bitmap? = null
        private var animated: Drawable? = null
        private var mood: MascotMood = MascotMood.IDLE
        private var dragging = false
        private var longPressed = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var downParamX = 0
        private var downParamY = 0
        private val longPressRunnable = Runnable {
            if (!dragging && !halfHidden) {
                longPressed = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                showLongPressMenu()
            }
        }

        fun isDraggingNow(): Boolean = dragging

        fun loadSkin(newSkin: MascotSkinEntry) {
            recycleGraphics()
            skinEntry = newSkin
            manifest = newSkin.manifest
            if (newSkin.isSingleImage) {
                val file = skinStore.animatedFile(newSkin)
                val drawable = file?.let { source ->
                    runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(source)) }.getOrNull()
                }
                animated = drawable
                if (drawable != null) {
                    drawable.setCallback(this)
                    if (drawable is AnimatedImageDrawable) {
                        drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        runCatching { drawable.start() }
                    }
                }
            } else {
                spriteBitmap = skinStore.loadBitmap(newSkin)
            }
            invalidate()
        }

        fun release() {
            recycleGraphics()
        }

        private fun recycleGraphics() {
            val drawable = animated
            if (drawable is AnimatedImageDrawable) runCatching { drawable.stop() }
            animated = null
            spriteBitmap?.let { if (!it.isRecycled) it.recycle() }
            spriteBitmap = null
        }

        fun setMood(newMood: MascotMood) {
            if (mood == newMood) return
            mood = newMood
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            (animated as? AnimatedImageDrawable)?.start()
            invalidate()
        }

        override fun onDetachedFromWindow() {
            (animated as? AnimatedImageDrawable)?.stop()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val currentManifest = manifest ?: return
            when (currentManifest.kind) {
                SkinKind.SPRITESHEET -> drawGrid(canvas, currentManifest)
                SkinKind.SINGLE_IMAGE -> drawAnimated(canvas)
            }
        }

        private fun drawGrid(canvas: Canvas, skin: MascotSkinManifest) {
            val bitmap = spriteBitmap ?: return
            if (bitmap.isRecycled) return
            val state = mascotStateFor(mood)
            val action = skin.actionFor(state)
            val frames = action.frameCount.coerceAtLeast(1)
            val sleeping = mood == MascotMood.SLEEPING
            val tick = if (sleeping || action.fps <= 0) 0 else {
                ((SystemClock.uptimeMillis() * action.fps / 1000L) % frames).toInt()
            }
            val frame = action.frameAt(tick)
            var cellW = skin.cellWidth
            var cellH = skin.cellHeight
            if (cellW <= 0 || cellH <= 0 ||
                frame.column * cellW + cellW > bitmap.width || frame.row * cellH + cellH > bitmap.height
            ) {
                // Manifest cell size does not match this bitmap: fall back to an even grid.
                cellW = bitmap.width / skin.columns.coerceAtLeast(1)
                cellH = bitmap.height / skin.rows.coerceAtLeast(1)
            }
            if (cellW <= 0 || cellH <= 0) return
            val col = (frame.column % skin.columns.coerceAtLeast(1)).coerceAtLeast(0)
            val row = (frame.row % skin.rows.coerceAtLeast(1)).coerceAtLeast(0)
            val left = col * cellW
            val top = row * cellH
            if (left + cellW > bitmap.width || top + cellH > bitmap.height) return
            srcRect.set(left, top, left + cellW, top + cellH)
            val vw = width.toFloat()
            val vh = height.toFloat()
            if (vw <= 0f || vh <= 0f) return
            val scale = minOf(vw / cellW, vh / cellH)
            val dw = cellW * scale
            val dh = cellH * scale
            dstRect.set((vw - dw) / 2f, (vh - dh) / 2f, (vw + dw) / 2f, (vh + dh) / 2f)
            canvas.drawBitmap(bitmap, srcRect, dstRect, paint)
            if (!sleeping && action.fps > 0) {
                postInvalidateDelayed((1000L / action.fps).coerceAtLeast(33L))
            }
        }

        private fun drawAnimated(canvas: Canvas) {
            val drawable = animated ?: return
            val iw = drawable.intrinsicWidth.takeIf { it > 0 } ?: width
            val ih = drawable.intrinsicHeight.takeIf { it > 0 } ?: height
            val vw = width.toFloat()
            val vh = height.toFloat()
            if (iw <= 0 || ih <= 0 || vw <= 0f || vh <= 0f) return
            val scale = minOf(vw / iw, vh / ih)
            val dw = (iw * scale).toInt()
            val dh = (ih * scale).toInt()
            val left = ((vw - dw) / 2f).toInt()
            val top = ((vh - dh) / 2f).toInt()
            drawable.setBounds(left, top, left + dw, top + dh)
            drawable.draw(canvas)
        }

        private fun mascotStateFor(current: MascotMood): MascotState = when (current) {
            MascotMood.IDLE -> MascotState.IDLE
            MascotMood.THINKING -> MascotState.THINKING
            MascotMood.WORKING -> MascotState.WORKING
            MascotMood.HAPPY -> MascotState.HAPPY
            MascotMood.SLEEPING -> MascotState.SLEEPING
        }

        // Drawable.Callback — AnimatedImageDrawable asks us to redraw on every frame.
        override fun invalidateDrawable(who: Drawable) {
            postInvalidateOnAnimation()
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            // The animated drawable drives its own frame clock; nothing to schedule here.
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            // No-op for the same reason.
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val params = mascotParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    if (halfHidden) {
                        actionAnimator?.cancel()
                        halfHidden = false
                        params.x = edgeX(dockedLeft)
                        runCatching { wm.updateViewLayout(this, params) }
                    }
                    downParamX = params.x
                    downParamY = params.y
                    dragging = false
                    longPressed = false
                    cancelHalfHide()
                    removeCallbacks(longPressRunnable)
                    postDelayed(longPressRunnable, LONG_PRESS_MS)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                        removeCallbacks(longPressRunnable)
                    }
                    if (dragging) {
                        val bounds = wm.currentWindowMetrics.bounds
                        val minX = -mascotWidth / 2
                        val maxX = (bounds.width() - mascotWidth / 2).coerceAtLeast(minX)
                        val maxY = (bounds.height() - dp(24)).coerceAtLeast(0)
                        params.x = (downParamX + dx.toInt()).coerceIn(minX, maxX)
                        params.y = (downParamY + dy.toInt()).coerceIn(0, maxY)
                        runCatching { wm.updateViewLayout(this, params) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    val wasDragging = dragging
                    dragging = false
                    if (longPressed) {
                        longPressed = false
                        return true
                    }
                    if (wasDragging) {
                        snapToNearestEdge()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        onMascotTapped()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    companion object {
        const val EXTRA_MASCOT_PROMPT = "vela_mascot_prompt"
        const val EXTRA_MASCOT_AUTO_SEND = "vela_mascot_auto_send"
        const val EXTRA_RECALL_MASCOT = "vela_recall_mascot"
        const val RECALL_NOTIFICATION_ID = 4310

        private const val RECALL_CHANNEL_ID = "vela_mascot_recall"
        private const val HAPPY_PULSE_MS = 2600L
        private const val HALF_HIDE_DELAY_MS = 4200L
        private const val LONG_PRESS_MS = 460L
        private const val KIND_ACTION = "action"
        private const val KIND_LONG_PRESS = "long_press"
        private const val KIND_WATCH_CONFIRM = "watch_confirm"
        private const val KIND_REMIND_CONFIRM = "remind_confirm"

        @Volatile
        private var active: VelaMascotOverlay? = null

        /** Called by the notification listener when a new notification arrives (happy hop). */
        fun pulseNewMessage() {
            active?.pulseHappy()
        }

        /** Called after importing / selecting a skin so the visible mascot refreshes instantly. */
        fun reloadCurrentSkin() {
            active?.reloadSkin()
        }

        fun cancelRecallNotification(context: Context) {
            runCatching {
                context.getSystemService(android.app.NotificationManager::class.java)?.cancel(RECALL_NOTIFICATION_ID)
            }
        }
    }
}
