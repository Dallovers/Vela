package com.dallovers.phoneagent.secondary

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display

/** Execution channel chosen for phone automation tasks. */
enum class ExecutionChannel(val wireName: String, val label: String) {
    MAIN_SCREEN("main", "主屏操控"),
    SECONDARY_DISPLAY("secondary", "副屏不打扰");

    companion object {
        fun fromWire(value: String?): ExecutionChannel =
            entries.firstOrNull { it.wireName == value } ?: MAIN_SCREEN
    }
}

/** Transport backend backing the active secondary virtual display. */
enum class SecondaryTransportKind(val wireName: String, val label: String) {
    NONE("none", "未连接"),
    USB_SCRCPY("usb_scrcpy", "USB scrcpy 副屏"),
    SHIZUKU_VIRTUAL("shizuku_virtual", "Shizuku 无线虚拟副屏"),
    WIRELESS_ADB("wireless_adb", "无线调试虚拟副屏"),
    SYSTEM_OVERLAY("system_overlay", "系统模拟副屏"),
    EXTERNAL_OR_OTHER("other", "虚拟副屏");

    companion object {
        fun fromWire(value: String?): SecondaryTransportKind =
            entries.firstOrNull { it.wireName == value } ?: NONE
    }
}

/** Adaptive virtual display resolution / DPI preset for cross-OEM compatibility. */
data class VirtualDisplayProfile(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int,
    val densityDpi: Int,
    val note: String = "",
) {
    val specString: String get() = "${width}x${height}/$densityDpi"

    companion object {
        val STANDARD_HD = VirtualDisplayProfile(
            id = "standard_720p",
            label = "标准 720×1280",
            width = 720,
            height = 1280,
            densityDpi = 280,
            note = "通用均衡，OPPO ColorOS 已实测",
        )
        val COMPACT_FAST = VirtualDisplayProfile(
            id = "compact_540p",
            label = "省电 540×960",
            width = 540,
            height = 960,
            densityDpi = 240,
            note = "更低显存与更快截图识别",
        )
        val TALL_ORIGIN = VirtualDisplayProfile(
            id = "tall_origin",
            label = "长屏 720×1560",
            width = 720,
            height = 1560,
            densityDpi = 300,
            note = "贴近 20:9 现代手机比例（OPPO/vivo/iQOO）",
        )
        val HIGH_CLARITY = VirtualDisplayProfile(
            id = "fhd_1080p",
            label = "高清 1080×1920",
            width = 1080,
            height = 1920,
            densityDpi = 420,
            note = "小字网页/课表更清晰",
        )

        val presets: List<VirtualDisplayProfile> = listOf(
            STANDARD_HD,
            TALL_ORIGIN,
            COMPACT_FAST,
            HIGH_CLARITY,
        )

        fun byId(id: String?): VirtualDisplayProfile =
            presets.firstOrNull { it.id == id } ?: STANDARD_HD

        /** Pick a safe default preset tuned for the host device brand and screen ratio. */
        fun recommendedForDevice(
            manufacturer: String = Build.MANUFACTURER.orEmpty(),
            brand: String = Build.BRAND.orEmpty(),
            mainWidthPx: Int = 0,
            mainHeightPx: Int = 0,
        ): VirtualDisplayProfile {
            val vendor = "$manufacturer $brand".lowercase()
            val aspect = if (mainWidthPx > 0 && mainHeightPx > 0) {
                maxOf(mainWidthPx, mainHeightPx).toDouble() / minOf(mainWidthPx, mainHeightPx).toDouble()
            } else 0.0
            return when {
                vendor.contains("vivo") || vendor.contains("iqoo") -> TALL_ORIGIN
                vendor.contains("oppo") || vendor.contains("oneplus") || vendor.contains("realme") -> STANDARD_HD
                aspect >= 2.05 -> TALL_ORIGIN
                else -> STANDARD_HD
            }
        }
    }
}

/** Live snapshot of secondary virtual display availability on this device. */
data class SecondaryDisplayStatus(
    val available: Boolean = false,
    val displayId: Int? = null,
    val displayName: String = "",
    val transport: String = "未连接",
    val transportKind: SecondaryTransportKind = SecondaryTransportKind.NONE,
    val width: Int = 0,
    val height: Int = 0,
    val densityDpi: Int = 0,
    val rotation: Int = 0,
    val managedByVela: Boolean = false,
    val shizukuAvailable: Boolean = false,
    val shizukuGranted: Boolean = false,
) {
    val resolutionSummary: String
        get() = if (width > 0 && height > 0) {
            if (densityDpi > 0) "${width}×${height} · ${densityDpi}dpi" else "${width}×${height}"
        } else ""
}

/**
 * Shared contract owned by Member A (Secondary Display Execution Engine).
 * Proactive triggers and UI approve flows call through this contract without
 * coupling to scrcpy, Shizuku, or AccessibilityService internals.
 */
interface SecondaryDisplayExecutor {
    fun currentStatus(): SecondaryDisplayStatus
    suspend fun runTaskOnSecondary(
        goal: String,
        targetPackage: String? = null,
        onStep: (Int, String) -> Unit = { _, _ -> },
    ): Result<String>
}

data class SecondaryDisplayCandidate(
    val displayId: Int,
    val name: String,
    val valid: Boolean,
    val width: Int = 0,
    val height: Int = 0,
    val densityDpi: Int = 0,
    val rotation: Int = 0,
)

object SecondaryDisplayDetector {
    fun inspect(
        context: Context,
        managedDisplayId: Int? = null,
        shizukuAvailable: Boolean = false,
        shizukuGranted: Boolean = false,
    ): SecondaryDisplayStatus {
        val manager = context.getSystemService(DisplayManager::class.java)
            ?: return SecondaryDisplayStatus(
                shizukuAvailable = shizukuAvailable,
                shizukuGranted = shizukuGranted,
            )
        val candidates = manager.displays.map { display ->
            val metrics = readDisplayMetrics(context, display)
            SecondaryDisplayCandidate(
                displayId = display.displayId,
                name = display.name.orEmpty(),
                valid = display.isValid,
                width = metrics.width,
                height = metrics.height,
                densityDpi = metrics.densityDpi,
                rotation = display.rotation,
            )
        }
        return selectBest(
            candidates = candidates,
            managedDisplayId = managedDisplayId,
            shizukuAvailable = shizukuAvailable,
            shizukuGranted = shizukuGranted,
        )
    }

    /** Pure JVM-testable selector that prioritizes Vela-managed, scrcpy, then other valid secondary displays. */
    fun selectBest(
        candidates: List<SecondaryDisplayCandidate>,
        managedDisplayId: Int? = null,
        shizukuAvailable: Boolean = false,
        shizukuGranted: Boolean = false,
    ): SecondaryDisplayStatus {
        val validSecondary = candidates.filter { it.displayId != Display.DEFAULT_DISPLAY && it.valid }
        if (validSecondary.isEmpty()) {
            return SecondaryDisplayStatus(
                available = false,
                transport = when {
                    shizukuGranted -> "Shizuku 就绪（可一键建屏）"
                    shizukuAvailable -> "Shizuku 待授权"
                    else -> "未连接"
                },
                transportKind = SecondaryTransportKind.NONE,
                shizukuAvailable = shizukuAvailable,
                shizukuGranted = shizukuGranted,
            )
        }
        val chosen = validSecondary.maxBy { candidate ->
            when {
                managedDisplayId != null && candidate.displayId == managedDisplayId -> 100
                candidate.name.contains("vela", ignoreCase = true) -> 90
                candidate.name.contains("scrcpy", ignoreCase = true) -> 80
                candidate.name.contains("overlay", ignoreCase = true) || candidate.name.contains("重叠") -> 60
                else -> 40
            }
        }
        return classifyDisplay(
            candidate = chosen,
            managedDisplayId = managedDisplayId,
            shizukuAvailable = shizukuAvailable,
            shizukuGranted = shizukuGranted,
        )
    }

    fun classifyDisplay(
        candidate: SecondaryDisplayCandidate,
        managedDisplayId: Int? = null,
        shizukuAvailable: Boolean = false,
        shizukuGranted: Boolean = false,
    ): SecondaryDisplayStatus {
        val name = candidate.name
        val isManaged = (managedDisplayId != null && candidate.displayId == managedDisplayId) ||
            name.contains("vela", ignoreCase = true)
        val kind = when {
            isManaged && shizukuGranted -> SecondaryTransportKind.SHIZUKU_VIRTUAL
            isManaged -> SecondaryTransportKind.WIRELESS_ADB
            name.contains("scrcpy", ignoreCase = true) -> SecondaryTransportKind.USB_SCRCPY
            name.contains("overlay", ignoreCase = true) || name.contains("重叠") -> SecondaryTransportKind.SYSTEM_OVERLAY
            name.contains("adb", ignoreCase = true) || name.contains("wireless", ignoreCase = true) -> SecondaryTransportKind.WIRELESS_ADB
            else -> SecondaryTransportKind.EXTERNAL_OR_OTHER
        }
        return SecondaryDisplayStatus(
            available = true,
            displayId = candidate.displayId,
            displayName = name.ifBlank { "Display #${candidate.displayId}" },
            transport = kind.label,
            transportKind = kind,
            width = candidate.width,
            height = candidate.height,
            densityDpi = candidate.densityDpi,
            rotation = candidate.rotation,
            managedByVela = isManaged,
            shizukuAvailable = shizukuAvailable,
            shizukuGranted = shizukuGranted,
        )
    }

    private data class DisplaySizeSpec(val width: Int, val height: Int, val densityDpi: Int)

    private fun readDisplayMetrics(context: Context, display: Display): DisplaySizeSpec {
        return runCatching {
            val mode = display.mode
            val displayContext = context.createDisplayContext(display)
            val density = displayContext.resources.displayMetrics.densityDpi
            if (mode != null && mode.physicalWidth > 0 && mode.physicalHeight > 0) {
                val swapped = display.rotation == android.view.Surface.ROTATION_90 ||
                    display.rotation == android.view.Surface.ROTATION_270
                val w = if (swapped) mode.physicalHeight else mode.physicalWidth
                val h = if (swapped) mode.physicalWidth else mode.physicalHeight
                DisplaySizeSpec(w, h, density)
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(dm)
                DisplaySizeSpec(dm.widthPixels, dm.heightPixels, dm.densityDpi)
            }
        }.getOrElse { DisplaySizeSpec(0, 0, 0) }
    }
}
