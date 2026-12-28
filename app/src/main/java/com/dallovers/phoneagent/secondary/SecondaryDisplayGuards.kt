package com.dallovers.phoneagent.secondary

import com.dallovers.phoneagent.ScreenTarget
import com.dallovers.phoneagent.TargetBounds
import com.dallovers.phoneagent.autonomy.SensitiveAppShield

/**
 * Pure JVM-testable guard & navigation rules for secondary display execution.
 * Keeps main-screen isolation invariants explicit and verifiable without Android instrumentation.
 */
sealed interface ConflictCheckResult {
    data object Safe : ConflictCheckResult
    data class BlockedSelfLaunch(val message: String) : ConflictCheckResult
    data class SameAppOnMainScreen(
        val packageName: String,
        val appLabel: String,
        val message: String,
    ) : ConflictCheckResult
}

object SecondaryConflictGuard {
    const val VELA_PACKAGE = "com.dallovers.phoneagent"

    /**
     * Checks whether launching [targetPackage] onto the secondary display risks
     * stealing focus or yanking an active task away from the user's main display.
     */
    fun checkAppLaunch(
        mainDisplayPackage: String?,
        targetPackage: String,
        appLabel: String = targetPackage,
        secondaryCurrentPackage: String? = null,
    ): ConflictCheckResult {
        val cleanTarget = targetPackage.trim()
        if (cleanTarget.isEmpty()) return ConflictCheckResult.Safe
        if (cleanTarget == VELA_PACKAGE) {
            return ConflictCheckResult.BlockedSelfLaunch(
                "不能在后台副屏里再打开 Vela 自己，请直接告诉我要操作哪个应用。"
            )
        }
        val cleanMain = mainDisplayPackage?.trim().orEmpty()
        if (cleanMain.isNotEmpty() && cleanMain == cleanTarget && secondaryCurrentPackage != cleanTarget) {
            val readable = appLabel.ifBlank { cleanTarget }
            return ConflictCheckResult.SameAppOnMainScreen(
                packageName = cleanTarget,
                appLabel = readable,
                message = "你正在主屏用「$readable」，在后台副屏打开同一个应用可能会把主屏画面切走。请先把主屏切到别的页面，或在设置里改用主屏执行。",
            )
        }
        return ConflictCheckResult.Safe
    }
}

/** Explicit navigation plan for secondary displays so GLOBAL_ACTION_BACK/HOME never hit main screen. */
sealed interface SecondaryBackPlan {
    data class ShizukuKeyEvent(val displayId: Int, val keyCode: Int = KEYCODE_BACK) : SecondaryBackPlan
    data class TapBackControl(val target: ScreenTarget) : SecondaryBackPlan
    data class EdgeSwipeBack(
        val displayId: Int,
        val startX: Float,
        val endX: Float,
        val y: Float,
    ) : SecondaryBackPlan

    companion object {
        const val KEYCODE_HOME = 3
        const val KEYCODE_BACK = 4
    }
}

object SecondaryNavigationPlanner {
    private val backLabels = setOf(
        "返回",
        "返回上一页",
        "向上导航",
        "转到上一层级",
        "上一页",
        "后退",
        "关闭",
        "back",
        "navigate up",
        "close",
    )

    private val backViewIdHints = listOf(
        "back",
        "nav_up",
        "home_up",
        "btn_back",
        "iv_back",
        "toolbar_back",
    )

    /**
     * Locates an unambiguous top-left back / navigate-up button on the secondary display.
     * Restricts search to the top 18% and left 30% of the display to avoid mistaking
     * content words (like "返回顶部" in an article) for navigation controls.
     */
    fun findTopLeftBackControl(
        targets: List<ScreenTarget>,
        displayWidth: Int,
        displayHeight: Int,
    ): ScreenTarget? {
        if (displayWidth <= 0 || displayHeight <= 0) return null
        val maxX = displayWidth * 0.32
        val maxY = displayHeight * 0.18
        val candidates = targets.filter { target ->
            target.source == "native" &&
                target.role == "control" &&
                target.bounds.centerX <= maxX &&
                target.bounds.centerY <= maxY &&
                target.bounds.width <= displayWidth * 0.35 &&
                isBackControl(target)
        }
        return candidates.minByOrNull { it.bounds.left + it.bounds.top }
    }

    private fun isBackControl(target: ScreenTarget): Boolean {
        val normalized = target.label.trim().lowercase()
        if (normalized in backLabels) return true
        if (normalized.startsWith("返回") && normalized.length <= 6) return true
        val viewId = target.viewId.substringAfterLast('/').lowercase()
        return viewId.isNotEmpty() && backViewIdHints.any { viewId.contains(it) }
    }

    /**
     * Plans a secondary-display-only Back operation. Never falls back to GLOBAL_ACTION_BACK.
     */
    fun planBack(
        displayId: Int,
        shizukuConnected: Boolean,
        targets: List<ScreenTarget>,
        displayWidth: Int,
        displayHeight: Int,
    ): SecondaryBackPlan {
        if (shizukuConnected) {
            return SecondaryBackPlan.ShizukuKeyEvent(displayId, SecondaryBackPlan.KEYCODE_BACK)
        }
        val uiBack = findTopLeftBackControl(targets, displayWidth, displayHeight)
        if (uiBack != null) {
            return SecondaryBackPlan.TapBackControl(uiBack)
        }
        val safeWidth = displayWidth.coerceAtLeast(320)
        val safeHeight = displayHeight.coerceAtLeast(480)
        return SecondaryBackPlan.EdgeSwipeBack(
            displayId = displayId,
            startX = (safeWidth * 0.015f).coerceIn(4f, 18f),
            endX = (safeWidth * 0.28f).coerceIn(120f, 320f),
            y = safeHeight * 0.48f,
        )
    }
}

/** Validates shell command allowlist inside Shizuku UserService to prevent arbitrary execution. */
object SecondaryShellCommandPolicy {
    private val safePackageRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val safeComponentRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+/[a-zA-Z0-9_.\\$]+$")
    private val safeDisplaySpecRegex = Regex("^\\d{3,4}x\\d{3,4}/\\d{2,3}$")

    fun buildLaunchCommand(displayId: Int, packageName: String, componentName: String? = null): List<String> {
        require(displayId > 0) { "副屏 displayId 必须大于 0" }
        require(safePackageRegex.matches(packageName)) { "无效的包名: $packageName" }
        require(!SensitiveAppShield.isProtectedFromAutomation(packageName)) {
            SensitiveAppShield.blockReasonFor(packageName)
        }
        return if (!componentName.isNullOrBlank()) {
            require(safeComponentRegex.matches(componentName)) { "无效的组件名: $componentName" }
            val componentPkg = componentName.substringBefore('/')
            require(!SensitiveAppShield.isProtectedFromAutomation(componentPkg)) {
                SensitiveAppShield.blockReasonFor(componentPkg)
            }
            listOf("am", "start", "--display", displayId.toString(), "-n", componentName)
        } else {
            listOf(
                "am", "start",
                "--display", displayId.toString(),
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-p", packageName,
            )
        }
    }

    fun buildSettingsLaunchCommand(displayId: Int): List<String> {
        require(displayId > 0) { "副屏 displayId 必须大于 0" }
        return listOf("am", "start", "--display", displayId.toString(), "-a", "android.settings.SETTINGS")
    }

    fun buildKeyEventCommand(displayId: Int, keyCode: Int): List<String> {
        require(displayId > 0) { "副屏 displayId 必须大于 0" }
        require(keyCode in setOf(3, 4, 66, 67, 82, 279)) { "仅允许导航与基础按键 keyCode=$keyCode" }
        return listOf("input", "-d", displayId.toString(), "keyevent", keyCode.toString())
    }

    fun buildTapCommand(displayId: Int, x: Int, y: Int): List<String> {
        require(displayId > 0) { "副屏 displayId 必须大于 0" }
        require(x in 0..4096 && y in 0..4096) { "副屏点击坐标越界: ($x,$y)" }
        return listOf("input", "-d", displayId.toString(), "tap", x.toString(), y.toString())
    }

    fun buildSwipeCommand(displayId: Int, startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int): List<String> {
        require(displayId > 0) { "副屏 displayId 必须大于 0" }
        require(startX in 0..4096 && startY in 0..4096 && endX in 0..4096 && endY in 0..4096) {
            "副屏滑动坐标越界: ($startX,$startY)->($endX,$endY)"
        }
        val safeDuration = durationMs.coerceIn(50, 3000)
        return listOf(
            "input", "-d", displayId.toString(),
            "swipe", startX.toString(), startY.toString(), endX.toString(), endY.toString(), safeDuration.toString(),
        )
    }

    fun buildOverlayCreateCommand(spec: String): List<String> {
        require(safeDisplaySpecRegex.matches(spec)) { "无效的虚拟副屏规格: $spec" }
        return listOf("settings", "put", "global", "overlay_display_devices", spec)
    }

    fun buildOverlayDestroyCommand(): List<String> =
        listOf("settings", "delete", "global", "overlay_display_devices")

    fun buildStackListCommand(): List<String> =
        listOf("cmd", "activity", "stack", "list")

    fun buildMoveStackToMainDisplayCommand(rootTaskId: Int): List<String> {
        require(rootTaskId > 0) { "无效的副屏任务栈编号: $rootTaskId" }
        return listOf("cmd", "activity", "display", "move-stack", rootTaskId.toString(), "0")
    }

    /**
     * Parses `cmd activity stack list` output and returns the top-most RootTask/Stack id on [displayId],
     * preserving the exact live activity page when teleported to Display #0.
     */
    fun parseTopRootTaskIdOnDisplay(stackListOutput: String, displayId: Int): Int? {
        if (displayId <= 0 || stackListOutput.isBlank()) return null
        val headerRegex = Regex("""(?:RootTask|Stack)\s+id=(\d+)\b.*\bdisplayId=$displayId\b""")
        var pendingCandidateId: Int? = null
        var firstFallbackId: Int? = null
        for (rawLine in stackListOutput.lineSequence()) {
            val line = rawLine.trim()
            val headerMatch = headerRegex.find(line)
            if (headerMatch != null) {
                val id = headerMatch.groupValues[1].toIntOrNull()
                if (id != null && id > 0) {
                    if (firstFallbackId == null) firstFallbackId = id
                    pendingCandidateId = id
                }
                continue
            }
            if (pendingCandidateId != null) {
                if (line.startsWith("RootTask ") || line.startsWith("Stack ")) {
                    pendingCandidateId = null
                    continue
                }
                if (line.contains("mActivityType=home")) {
                    pendingCandidateId = null
                    continue
                }
                if (line.contains("taskId=")) {
                    return pendingCandidateId
                }
            }
        }
        return firstFallbackId
    }
}

/** Formats concise secondary display prompt context injected into the AI decision loop. */
object SecondaryPromptContext {
    fun build(
        displayId: Int,
        transport: String,
        resolution: String,
        mainDisplayPackage: String?,
        shizukuConnected: Boolean,
        inputConnectionReady: Boolean = false,
    ): String = buildString {
        append("【副屏不打扰执行模式】当前运行在独立虚拟副屏 displayId=").append(displayId)
        if (transport.isNotBlank()) append("（").append(transport).append("）")
        if (resolution.isNotBlank()) append("，分辨率 ").append(resolution)
        append("。主人正在独立使用主屏，你的所有读屏、点击、滑动和输入仅作用于该虚拟副屏。")
        if (!mainDisplayPackage.isNullOrBlank() && mainDisplayPackage != SecondaryConflictGuard.VELA_PACKAGE) {
            append("当前主屏前台应用为 ").append(mainDisplayPackage)
            append("，切勿在副屏启动同一应用以免抢占主屏焦点。")
        }
        append("如需打开应用，请直接使用 open_app（优先于回桌面查找）；")
        if (shizukuConnected) {
            append("返回与切应用均已绑定到当前副屏通道。")
        } else {
            append("避免使用 home 动作；需要返回时优先点击页面内返回按钮或使用 back。")
        }
        if (inputConnectionReady) {
            append("当前副屏输入框已建立无障碍文字输入连接（虚拟副屏不弹出可见软键盘属正常现象），无需再点输入框或等待键盘画面，可直接调用 type_text 填写文字。")
        } else {
            append("注意：虚拟副屏可能不弹出可见软键盘，点击输入框后若键盘状态显示为 true 即可直接调用 type_text 填写文字。")
        }
    }
}

/** Computes scaled target coordinates cleanly across differing virtual display resolutions. */
object SecondaryCoordinateScaler {
    fun normalizedToPixel(normalized: Double, dimension: Int): Float {
        if (dimension <= 1) return 0f
        return (normalized.coerceIn(0.0, 1.0) * (dimension - 1)).toFloat()
    }

    fun pixelToNormalized(pixel: Double, dimension: Int): Double {
        if (dimension <= 1) return 0.0
        return (pixel / (dimension - 1)).coerceIn(0.0, 1.0)
    }

    fun isInsideBounds(x: Int, y: Int, bounds: TargetBounds): Boolean =
        x in bounds.left..bounds.right && y in bounds.top..bounds.bottom
}

/** Preview transport chosen for the floating secondary preview window (lightweight 1 FPS polling). */
enum class SecondaryStreamMode(val badge: String, val detail: String) {
    IDLE("未开启", "尚未开启副屏小窗"),
    HARDWARE_SURFACE("副屏预览 · 硬件", "硬件直通实时画面"),
    LIVE_POLLING("副屏预览 · 1fps", "轻量连续预览（约 1 FPS，低功耗不干扰 AI 截屏）"),
}

object SecondaryStreamModeSelector {
    fun choose(
        status: SecondaryDisplayStatus,
        shizukuConnected: Boolean = false,
        shizukuGranted: Boolean = status.shizukuGranted,
    ): SecondaryStreamMode {
        if (!status.available || status.displayId == null) return SecondaryStreamMode.IDLE
        return SecondaryStreamMode.LIVE_POLLING
    }
}

/** Pure free-resize math for the floating secondary live window (supports both proportional snap and independent W×H drag). */
object SecondaryResizeCalculator {
    const val MIN_WIDTH_DP = 188
    const val MAX_WIDTH_DP = 336
    const val MIN_HEIGHT_DP = 180
    const val MAX_HEIGHT_DP = 460
    const val COMPACT_WIDTH_DP = 216
    const val EXPANDED_WIDTH_DP = 272
    private const val MAX_SNAP_ASPECT = 1.48f

    fun clampWidthDp(widthDp: Int): Int = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
    fun clampHeightDp(heightDp: Int): Int = heightDp.coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
    fun clampSizeDp(widthDp: Int, heightDp: Int): Pair<Int, Int> = clampWidthDp(widthDp) to clampHeightDp(heightDp)

    fun computeViewportSizeDp(
        widthDp: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): Pair<Int, Int> {
        val clampedW = clampWidthDp(widthDp)
        val aspect = if (displayWidth > 0 && displayHeight > 0) {
            (displayHeight.toFloat() / displayWidth.toFloat()).coerceIn(1.20f, MAX_SNAP_ASPECT)
        } else {
            MAX_SNAP_ASPECT
        }
        val heightDp = (clampedW * aspect).toInt().coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
        return clampedW to heightDp
    }

    /**
     * Independent (non-proportional) free resizing from either bottom corner.
     * Dragging horizontally adjusts width only; dragging vertically adjusts height only.
     */
    fun applyFreeCornerDrag(
        startWidthDp: Int,
        startHeightDp: Int,
        deltaXPx: Float,
        deltaYPx: Float,
        density: Float,
        fromLeftCorner: Boolean = false,
    ): Pair<Int, Int> {
        val safeDensity = density.coerceAtLeast(1f)
        val signedDeltaX = if (fromLeftCorner) -deltaXPx else deltaXPx
        val nextW = clampWidthDp((startWidthDp + signedDeltaX / safeDensity).toInt())
        val nextH = clampHeightDp((startHeightDp + deltaYPx / safeDensity).toInt())
        return nextW to nextH
    }

    /** Proportional helper retained for backward-compatible snap/tests. */
    fun applyCornerDrag(
        startWidthDp: Int,
        deltaXPx: Float,
        deltaYPx: Float,
        density: Float,
        displayWidth: Int,
        displayHeight: Int,
        fromLeftCorner: Boolean = false,
    ): Pair<Int, Int> {
        val safeDensity = density.coerceAtLeast(1f)
        val aspect = if (displayWidth > 0 && displayHeight > 0) {
            (displayHeight.toFloat() / displayWidth.toFloat()).coerceIn(1.25f, 2.25f)
        } else {
            16f / 9f
        }
        val signedDeltaX = if (fromLeftCorner) -deltaXPx else deltaXPx
        val deltaWFromX = signedDeltaX / safeDensity
        val deltaWFromY = (deltaYPx / safeDensity) / aspect
        val combinedDelta = deltaWFromX * 0.65f + deltaWFromY * 0.35f
        return computeViewportSizeDp((startWidthDp + combinedDelta).toInt(), displayWidth, displayHeight)
    }
}

/** Manual user gesture forwarded from the floating live-preview window onto the secondary display. */
sealed interface SecondaryTouchGesture {
    data class Tap(val x: Float, val y: Float) : SecondaryTouchGesture
    data class LongPress(val x: Float, val y: Float, val durationMs: Long) : SecondaryTouchGesture
    data class Swipe(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val durationMs: Long,
    ) : SecondaryTouchGesture
}

/**
 * Maps touch coordinates inside the floating preview viewport (with FIT_CENTER letterboxing)
 * into exact pixel coordinates on the target virtual secondary display.
 */
object SecondaryTouchMapper {
    fun mapPoint(
        touchX: Float,
        touchY: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
        fillViewport: Boolean = false,
    ): Pair<Float, Float>? {
        if (viewportWidth <= 1 || viewportHeight <= 1 || displayWidth <= 1 || displayHeight <= 1) return null
        if (fillViewport) {
            val normX = (touchX / viewportWidth.toFloat()).coerceIn(0f, 1f)
            val normY = (touchY / viewportHeight.toFloat()).coerceIn(0f, 1f)
            return (normX * (displayWidth - 1)) to (normY * (displayHeight - 1))
        }
        val scale = minOf(
            viewportWidth.toFloat() / displayWidth.toFloat(),
            viewportHeight.toFloat() / displayHeight.toFloat(),
        )
        val contentWidth = displayWidth * scale
        val contentHeight = displayHeight * scale
        val offsetX = (viewportWidth - contentWidth) / 2f
        val offsetY = (viewportHeight - contentHeight) / 2f
        val normX = ((touchX - offsetX) / contentWidth).coerceIn(0f, 1f)
        val normY = ((touchY - offsetY) / contentHeight).coerceIn(0f, 1f)
        return (normX * (displayWidth - 1)) to (normY * (displayHeight - 1))
    }

    fun classifyGesture(
        downX: Float,
        downY: Float,
        upX: Float,
        upY: Float,
        durationMs: Long,
        viewportWidth: Int,
        viewportHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
        touchSlopPx: Float = 16f,
        longPressThresholdMs: Long = 450L,
        fillViewport: Boolean = false,
    ): SecondaryTouchGesture? {
        val start = mapPoint(downX, downY, viewportWidth, viewportHeight, displayWidth, displayHeight, fillViewport) ?: return null
        val end = mapPoint(upX, upY, viewportWidth, viewportHeight, displayWidth, displayHeight, fillViewport) ?: return null
        val dx = upX - downX
        val dy = upY - downY
        val distanceSq = dx * dx + dy * dy
        return if (distanceSq < touchSlopPx * touchSlopPx) {
            if (durationMs >= longPressThresholdMs) {
                SecondaryTouchGesture.LongPress(start.first, start.second, durationMs.coerceIn(500L, 1500L))
            } else {
                SecondaryTouchGesture.Tap(start.first, start.second)
            }
        } else {
            SecondaryTouchGesture.Swipe(
                startX = start.first,
                startY = start.second,
                endX = end.first,
                endY = end.second,
                durationMs = durationMs.coerceIn(140L, 900L),
            )
        }
    }
}
