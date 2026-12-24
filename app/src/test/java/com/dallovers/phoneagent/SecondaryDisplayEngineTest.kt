package com.dallovers.phoneagent

import com.dallovers.phoneagent.secondary.ConflictCheckResult
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryBackPlan
import com.dallovers.phoneagent.secondary.SecondaryConflictGuard
import com.dallovers.phoneagent.secondary.SecondaryCoordinateScaler
import com.dallovers.phoneagent.secondary.SecondaryDisplayCandidate
import com.dallovers.phoneagent.secondary.SecondaryDisplayDetector
import com.dallovers.phoneagent.secondary.SecondaryNavigationPlanner
import com.dallovers.phoneagent.secondary.SecondaryPromptContext
import com.dallovers.phoneagent.secondary.SecondaryResizeCalculator
import com.dallovers.phoneagent.secondary.SecondaryShellCommandPolicy
import com.dallovers.phoneagent.secondary.SecondaryStreamMode
import com.dallovers.phoneagent.secondary.SecondaryStreamModeSelector
import com.dallovers.phoneagent.secondary.SecondaryTouchGesture
import com.dallovers.phoneagent.secondary.SecondaryTouchMapper
import com.dallovers.phoneagent.secondary.SecondaryTransportKind
import com.dallovers.phoneagent.secondary.VelaWirelessAdbClient
import com.dallovers.phoneagent.secondary.VirtualDisplayProfile
import com.dallovers.phoneagent.secondary.WirelessTutorialBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondaryDisplayEngineTest {

    @Test
    fun detectorPrioritizesManagedVelaDisplayOverScrcpyAndIgnoresDefault() {
        val candidates = listOf(
            SecondaryDisplayCandidate(displayId = 0, name = "Built-in Screen", valid = true, width = 1080, height = 2344, densityDpi = 560),
            SecondaryDisplayCandidate(displayId = 2, name = "scrcpy", valid = true, width = 720, height = 1280, densityDpi = 280),
            SecondaryDisplayCandidate(displayId = 5, name = "VelaVirtualDisplay", valid = true, width = 720, height = 1560, densityDpi = 300),
        )
        val status = SecondaryDisplayDetector.selectBest(
            candidates = candidates,
            managedDisplayId = 5,
            shizukuAvailable = true,
            shizukuGranted = true,
        )
        assertTrue(status.available)
        assertEquals(5, status.displayId)
        assertEquals(SecondaryTransportKind.SHIZUKU_VIRTUAL, status.transportKind)
        assertTrue(status.managedByVela)
        assertEquals("720×1560 · 300dpi", status.resolutionSummary)
    }

    @Test
    fun detectorClassifiesUsbScrcpyAndDisconnectedShizukuStates() {
        val scrcpyOnly = SecondaryDisplayDetector.selectBest(
            candidates = listOf(
                SecondaryDisplayCandidate(displayId = 0, name = "内置屏幕", valid = true),
                SecondaryDisplayCandidate(displayId = 3, name = "scrcpy", valid = true, width = 720, height = 1280, densityDpi = 280),
                SecondaryDisplayCandidate(displayId = 4, name = "dead-display", valid = false),
            ),
        )
        assertTrue(scrcpyOnly.available)
        assertEquals(3, scrcpyOnly.displayId)
        assertEquals(SecondaryTransportKind.USB_SCRCPY, scrcpyOnly.transportKind)
        assertFalse(scrcpyOnly.managedByVela)

        val disconnectedWithShizuku = SecondaryDisplayDetector.selectBest(
            candidates = listOf(SecondaryDisplayCandidate(displayId = 0, name = "内置屏幕", valid = true)),
            shizukuAvailable = true,
            shizukuGranted = true,
        )
        assertFalse(disconnectedWithShizuku.available)
        assertNull(disconnectedWithShizuku.displayId)
        assertEquals(SecondaryTransportKind.NONE, disconnectedWithShizuku.transportKind)
        assertTrue(disconnectedWithShizuku.transport.contains("内置无线"))
    }

    @Test
    fun virtualDisplayProfileAdaptsToDeviceVendorAndRatio() {
        assertEquals(VirtualDisplayProfile.STANDARD_HD, VirtualDisplayProfile.recommendedForDevice("OPPO", "OPPO", 1080, 2344))
        assertEquals(VirtualDisplayProfile.TALL_ORIGIN, VirtualDisplayProfile.recommendedForDevice("vivo", "iQOO", 1260, 2800))
        assertEquals(VirtualDisplayProfile.TALL_ORIGIN, VirtualDisplayProfile.recommendedForDevice("Generic", "Generic", 1080, 2400))
        assertEquals(VirtualDisplayProfile.STANDARD_HD, VirtualDisplayProfile.byId("unknown-id"))
        assertEquals("720x1280/280", VirtualDisplayProfile.STANDARD_HD.specString)
    }

    @Test
    fun conflictGuardBlocksSelfLaunchAndSameAppOnMainScreen() {
        val selfLaunch = SecondaryConflictGuard.checkAppLaunch(
            mainDisplayPackage = "com.android.launcher",
            targetPackage = SecondaryConflictGuard.VELA_PACKAGE,
            appLabel = "Vela",
        )
        assertTrue(selfLaunch is ConflictCheckResult.BlockedSelfLaunch)

        val sameApp = SecondaryConflictGuard.checkAppLaunch(
            mainDisplayPackage = "com.tencent.mm",
            targetPackage = "com.tencent.mm",
            appLabel = "微信",
            secondaryCurrentPackage = "com.android.settings",
        )
        assertTrue(sameApp is ConflictCheckResult.SameAppOnMainScreen)
        assertTrue((sameApp as ConflictCheckResult.SameAppOnMainScreen).message.contains("微信"))

        val safeDifferentApp = SecondaryConflictGuard.checkAppLaunch(
            mainDisplayPackage = "com.tencent.mm",
            targetPackage = "com.chaoxing.mobile",
            appLabel = "学习通",
        )
        assertEquals(ConflictCheckResult.Safe, safeDifferentApp)

        val safeAlreadyOnSecondary = SecondaryConflictGuard.checkAppLaunch(
            mainDisplayPackage = "com.android.settings",
            targetPackage = "com.android.settings",
            appLabel = "设置",
            secondaryCurrentPackage = "com.android.settings",
        )
        assertEquals(ConflictCheckResult.Safe, safeAlreadyOnSecondary)
    }

    @Test
    fun navigationPlannerSelectsShizukuThenTopLeftBackThenEdgeSwipe() {
        val topLeftBack = ScreenTarget(
            id = "N1",
            label = "返回",
            source = "native",
            role = "control",
            bounds = TargetBounds(16, 48, 96, 128),
            viewId = "com.android.settings:id/toolbar_back",
        )
        val bottomArticleBack = ScreenTarget(
            id = "N2",
            label = "返回顶部",
            source = "native",
            role = "control",
            bounds = TargetBounds(500, 1100, 680, 1180),
        )
        val ocrTopBack = ScreenTarget(
            id = "V1",
            label = "返回",
            source = "ocr",
            role = "text_region",
            bounds = TargetBounds(20, 50, 90, 110),
        )

        val shizukuPlan = SecondaryNavigationPlanner.planBack(
            displayId = 2,
            shizukuConnected = true,
            targets = listOf(topLeftBack),
            displayWidth = 720,
            displayHeight = 1280,
        )
        assertTrue(shizukuPlan is SecondaryBackPlan.ShizukuKeyEvent)
        assertEquals(SecondaryBackPlan.KEYCODE_BACK, (shizukuPlan as SecondaryBackPlan.ShizukuKeyEvent).keyCode)

        val uiBackPlan = SecondaryNavigationPlanner.planBack(
            displayId = 2,
            shizukuConnected = false,
            targets = listOf(bottomArticleBack, ocrTopBack, topLeftBack),
            displayWidth = 720,
            displayHeight = 1280,
        )
        assertTrue(uiBackPlan is SecondaryBackPlan.TapBackControl)
        assertEquals("N1", (uiBackPlan as SecondaryBackPlan.TapBackControl).target.id)

        val edgeSwipePlan = SecondaryNavigationPlanner.planBack(
            displayId = 2,
            shizukuConnected = false,
            targets = listOf(bottomArticleBack, ocrTopBack),
            displayWidth = 720,
            displayHeight = 1280,
        )
        assertTrue(edgeSwipePlan is SecondaryBackPlan.EdgeSwipeBack)
        val swipe = edgeSwipePlan as SecondaryBackPlan.EdgeSwipeBack
        assertEquals(2, swipe.displayId)
        assertTrue(swipe.endX > swipe.startX)
    }

    @Test
    fun shellCommandPolicyEnforcesStrictAllowlist() {
        val launch = SecondaryShellCommandPolicy.buildLaunchCommand(3, "com.android.settings")
        assertEquals(listOf("am", "start", "--display", "3", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", "com.android.settings"), launch)

        val keyBack = SecondaryShellCommandPolicy.buildKeyEventCommand(3, SecondaryBackPlan.KEYCODE_BACK)
        assertEquals(listOf("input", "-d", "3", "keyevent", "4"), keyBack)

        val overlayCreate = SecondaryShellCommandPolicy.buildOverlayCreateCommand("720x1280/280")
        assertEquals(listOf("settings", "put", "global", "overlay_display_devices", "720x1280/280"), overlayCreate)

        assertThrowsIllegalArgument { SecondaryShellCommandPolicy.buildLaunchCommand(0, "com.android.settings") }
        assertThrowsIllegalArgument { SecondaryShellCommandPolicy.buildLaunchCommand(2, "com.bad;rm -rf /") }
        assertThrowsIllegalArgument { SecondaryShellCommandPolicy.buildKeyEventCommand(2, 26) } // POWER blocked
        assertThrowsIllegalArgument { SecondaryShellCommandPolicy.buildOverlayCreateCommand("720x1280;reboot") }
    }

    @Test
    fun promptContextAndCoordinateScalingWorkAcrossResolutions() {
        val context = SecondaryPromptContext.build(
            displayId = 4,
            transport = "Shizuku 无线虚拟副屏",
            resolution = "720×1560 · 300dpi",
            mainDisplayPackage = "com.tencent.mm",
            shizukuConnected = true,
            inputConnectionReady = true,
        )
        assertTrue(context.contains("displayId=4"))
        assertTrue(context.contains("com.tencent.mm"))
        assertTrue(context.contains("open_app"))
        assertTrue(context.contains("无需再点输入框"))

        val velaMainContext = SecondaryPromptContext.build(
            displayId = 2,
            transport = "USB scrcpy 副屏",
            resolution = "720×1280",
            mainDisplayPackage = SecondaryConflictGuard.VELA_PACKAGE,
            shizukuConnected = false,
        )
        assertFalse(velaMainContext.contains(SecondaryConflictGuard.VELA_PACKAGE))
        assertTrue(velaMainContext.contains("避免使用 home"))

        assertEquals(359.5f, SecondaryCoordinateScaler.normalizedToPixel(0.5, 720), 0.1f)
        assertEquals(0.0, SecondaryCoordinateScaler.pixelToNormalized(-10.0, 720), 0.0001)
        assertEquals(1.0, SecondaryCoordinateScaler.pixelToNormalized(900.0, 720), 0.0001)
        assertEquals(ExecutionChannel.SECONDARY_DISPLAY, ExecutionChannel.fromWire("secondary"))
    }

    @Test
    fun streamModeSelectorUsesLightweightPollingForAvailableSecondaryDisplays() {
        val disconnected = SecondaryDisplayDetector.selectBest(emptyList())
        assertEquals(SecondaryStreamMode.IDLE, SecondaryStreamModeSelector.choose(disconnected, shizukuConnected = false))

        val builtInWirelessDisplay = SecondaryDisplayDetector.selectBest(
            candidates = listOf(SecondaryDisplayCandidate(displayId = 5, name = "VelaVirtualDisplay", valid = true)),
            managedDisplayId = 5,
            shizukuAvailable = true,
            shizukuGranted = true,
        )
        assertEquals(SecondaryStreamMode.LIVE_POLLING, SecondaryStreamModeSelector.choose(builtInWirelessDisplay, shizukuConnected = true))

        val scrcpyDisplay = SecondaryDisplayDetector.selectBest(
            candidates = listOf(SecondaryDisplayCandidate(displayId = 3, name = "scrcpy", valid = true)),
        )
        assertEquals(SecondaryStreamMode.LIVE_POLLING, SecondaryStreamModeSelector.choose(scrcpyDisplay, shizukuConnected = false))

        val cmd = VelaWirelessAdbClient.buildDaemonBootstrapCommand(
            apkPath = "/data/app/base.apk",
            token = "0123456789abcdef0123456789abcdef",
            port = 38941,
        )
        assertTrue(cmd.contains("app_process /system/bin --nice-name=vela_display_daemon"))
        assertTrue(cmd.contains("VelaShellDaemonMain"))
        assertTrue(cmd.contains("38941"))
        assertThrowsIllegalArgument {
            VelaWirelessAdbClient.buildDaemonBootstrapCommand("/data/app/base.apk", "short", 38941)
        }
    }

    @Test
    fun resizeCalculatorClampsAndPreservesAspectRatioOnCornerDrag() {
        val (minW, minH) = SecondaryResizeCalculator.computeViewportSizeDp(80, 720, 1280)
        assertEquals(SecondaryResizeCalculator.MIN_WIDTH_DP, minW)
        assertTrue(minH > minW)

        val (maxW, maxH) = SecondaryResizeCalculator.computeViewportSizeDp(500, 720, 1280)
        assertEquals(SecondaryResizeCalculator.MAX_WIDTH_DP, maxW)
        assertTrue(maxH <= SecondaryResizeCalculator.MAX_HEIGHT_DP)

        val (grownW, grownH) = SecondaryResizeCalculator.applyCornerDrag(
            startWidthDp = 216,
            deltaXPx = 140f,
            deltaYPx = 200f,
            density = 3.5f,
            displayWidth = 720,
            displayHeight = 1280,
            fromLeftCorner = false,
        )
        assertTrue("Dragging bottom-right outward should grow width ($grownW > 216)", grownW > 216)
        assertTrue("Height should scale proportionally ($grownH > 319)", grownH > 319)

        val (leftGrownW, _) = SecondaryResizeCalculator.applyCornerDrag(
            startWidthDp = 216,
            deltaXPx = -160f,
            deltaYPx = 120f,
            density = 3.5f,
            displayWidth = 720,
            displayHeight = 1280,
            fromLeftCorner = true,
        )
        assertTrue("Dragging bottom-left leftward should grow width ($leftGrownW > 216)", leftGrownW > 216)

        // Independent (non-proportional) free resizing: dragging horizontally changes width only; vertically changes height only.
        val (wideW, sameH) = SecondaryResizeCalculator.applyFreeCornerDrag(
            startWidthDp = 200,
            startHeightDp = 280,
            deltaXPx = -210f,
            deltaYPx = 0f,
            density = 3.5f,
            fromLeftCorner = true,
        )
        assertEquals(260, wideW)
        assertEquals(280, sameH)

        val (sameW, shortH) = SecondaryResizeCalculator.applyFreeCornerDrag(
            startWidthDp = 260,
            startHeightDp = 280,
            deltaXPx = 0f,
            deltaYPx = -210f,
            density = 3.5f,
            fromLeftCorner = true,
        )
        assertEquals(260, sameW)
        assertEquals(220, shortH)

        val directPoint = SecondaryTouchMapper.mapPoint(100f, 50f, 200, 100, 720, 1280, fillViewport = true)!!
        assertEquals(359.5f, directPoint.first, 1.5f)
        assertEquals(639.5f, directPoint.second, 1.5f)
    }

    @Test
    fun touchMapperAccountsForLetterboxingAndClassifiesTapLongPressSwipe() {
        // 720x1280 display inside a 200x200 square viewport: content is 112.5x200 centered at x=43.75..156.25.
        val center = SecondaryTouchMapper.mapPoint(100f, 100f, 200, 200, 720, 1280)!!
        assertEquals(359.5f, center.first, 1.5f)
        assertEquals(639.5f, center.second, 1.5f)

        val tap = SecondaryTouchMapper.classifyGesture(100f, 100f, 104f, 103f, 90L, 200, 200, 720, 1280)
        assertTrue(tap is SecondaryTouchGesture.Tap)

        val longPress = SecondaryTouchMapper.classifyGesture(100f, 100f, 102f, 101f, 650L, 200, 200, 720, 1280)
        assertTrue(longPress is SecondaryTouchGesture.LongPress)
        assertEquals(650L, (longPress as SecondaryTouchGesture.LongPress).durationMs)

        val swipe = SecondaryTouchMapper.classifyGesture(100f, 180f, 100f, 40f, 260L, 200, 200, 720, 1280)
        assertTrue(swipe is SecondaryTouchGesture.Swipe)
        val s = swipe as SecondaryTouchGesture.Swipe
        assertTrue("Swipe up should move from lower Y to upper Y", s.startY > s.endY)
    }

    @Test
    fun shellCommandPolicyParsesTopSecondaryRootTaskAndBuildsMoveToMainDisplay() {
        val sampleStackList = """
            RootTask id=10631 bounds=[0,0][1080,2344] displayId=0 userId=0
              configuration={ mActivityType=standard }
              taskId=10631: com.dallovers.phoneagent/.MainActivity visible=true

            RootTask id=10633 bounds=[0,0][720,1280] displayId=11 userId=0
              configuration={ mActivityType=standard }
              taskId=10633: com.android.settings/.Settings${'$'}StorageDashboardActivity visible=true

            RootTask id=10620 bounds=[0,0][720,1280] displayId=11 userId=0
              configuration={ mActivityType=standard }
              taskId=10620: com.tencent.mm/.ui.LauncherUI visible=false
        """.trimIndent()

        assertEquals(10633, SecondaryShellCommandPolicy.parseTopRootTaskIdOnDisplay(sampleStackList, displayId = 11))
        assertNull(SecondaryShellCommandPolicy.parseTopRootTaskIdOnDisplay(sampleStackList, displayId = 99))
        assertNull(SecondaryShellCommandPolicy.parseTopRootTaskIdOnDisplay(sampleStackList, displayId = 0))

        assertEquals(
            listOf("cmd", "activity", "display", "move-stack", "10633", "0"),
            SecondaryShellCommandPolicy.buildMoveStackToMainDisplayCommand(10633),
        )
        assertEquals(
            listOf("input", "-d", "12", "tap", "350", "327"),
            SecondaryShellCommandPolicy.buildTapCommand(12, 350, 327),
        )
        assertEquals(
            listOf("input", "-d", "12", "swipe", "100", "800", "100", "200", "320"),
            SecondaryShellCommandPolicy.buildSwipeCommand(12, 100, 800, 100, 200, 320),
        )
        assertEquals(
            listOf("input", "-d", "12", "keyevent", "279"),
            SecondaryShellCommandPolicy.buildKeyEventCommand(12, 279),
        )
        assertThrowsIllegalArgument {
            SecondaryShellCommandPolicy.buildMoveStackToMainDisplayCommand(0)
        }
        assertThrowsIllegalArgument {
            SecondaryShellCommandPolicy.buildTapCommand(0, 10, 10)
        }
    }

    @Test
    fun wirelessTutorialBrandDetectsVendorFamilies() {
        assertEquals(WirelessTutorialBrand.OPPO_FAMILY, WirelessTutorialBrand.detect("OPPO", "OPPO"))
        assertEquals(WirelessTutorialBrand.OPPO_FAMILY, WirelessTutorialBrand.detect("OnePlus", "OnePlus"))
        assertEquals(WirelessTutorialBrand.XIAOMI_FAMILY, WirelessTutorialBrand.detect("Xiaomi", "Redmi"))
        assertEquals(WirelessTutorialBrand.VIVO_FAMILY, WirelessTutorialBrand.detect("vivo", "iQOO"))
        assertEquals(WirelessTutorialBrand.GENERIC, WirelessTutorialBrand.detect("Google", "Pixel"))
        assertFalse(WirelessTutorialBrand.OPPO_FAMILY.specialSwitchDetail.contains("Shizuku", ignoreCase = true))
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        val threw = try {
            block()
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }
}
