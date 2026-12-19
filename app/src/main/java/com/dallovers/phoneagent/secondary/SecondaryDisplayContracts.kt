package com.dallovers.phoneagent.secondary

import android.content.Context
import android.hardware.display.DisplayManager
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

/** Live snapshot of secondary virtual display availability on this device. */
data class SecondaryDisplayStatus(
    val available: Boolean = false,
    val displayId: Int? = null,
    val displayName: String = "",
    val transport: String = "未连接",
)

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

object SecondaryDisplayDetector {
    fun inspect(context: Context): SecondaryDisplayStatus {
        val manager = context.getSystemService(DisplayManager::class.java)
            ?: return SecondaryDisplayStatus()
        val secondary = manager.displays.firstOrNull {
            it.displayId != Display.DEFAULT_DISPLAY && it.isValid
        } ?: return SecondaryDisplayStatus()
        val name = secondary.name.orEmpty()
        val transport = when {
            name.contains("scrcpy", ignoreCase = true) -> "USB scrcpy 副屏"
            name.contains("vela", ignoreCase = true) -> "Vela 虚拟副屏"
            else -> "虚拟副屏"
        }
        return SecondaryDisplayStatus(
            available = true,
            displayId = secondary.displayId,
            displayName = name.ifBlank { "Display #${secondary.displayId}" },
            transport = transport,
        )
    }
}
