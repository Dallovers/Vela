package com.dallovers.phoneagent.secondary

/** Exit code + trimmed output of one privileged shell command. */
data class QuickPermissionCommandResult(val exitCode: Int, val output: String)

/** Executes one already-allowlisted shell argv (no shell interpolation). */
fun interface QuickPermissionCommandRunner {
    fun run(command: List<String>): QuickPermissionCommandResult
}

/**
 * Pure command builder + tiny state machine that grants Vela's own permission gates from a
 * shell (uid 2000) context: the Shizuku user service ([VelaDisplayShellService]) or the
 * loopback Wireless-ADB daemon ([VelaShellDaemonMain]).
 *
 * Security invariants:
 * - Only [PACKAGE] is ever touched; any other package name is rejected.
 * - Only fixed, non-interpolated argv arrays are produced (no `sh -c`, no user input).
 * - Unknown [kind] values are rejected.
 */
object QuickPermissionGrantPolicy {
    const val PACKAGE = "com.dallovers.phoneagent"

    const val KIND_RUNTIME = "runtime"
    const val KIND_SMS = "sms"
    const val KIND_NOTIFICATION_LISTENER = "notification_listener"
    const val KIND_ACCESSIBILITY = "accessibility"
    const val KIND_ALL_FILES = "all_files"
    const val KIND_BATTERY = "battery"

    val KINDS: Set<String> = setOf(
        KIND_RUNTIME,
        KIND_SMS,
        KIND_NOTIFICATION_LISTENER,
        KIND_ACCESSIBILITY,
        KIND_ALL_FILES,
        KIND_BATTERY,
    )

    /** Runtime permissions asked by the grouped RUNTIME gate (declared in the manifest). */
    val RUNTIME_PERMISSIONS: List<String> = listOf(
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.READ_CALENDAR",
        "android.permission.WRITE_CALENDAR",
        "android.permission.RECORD_AUDIO",
    )

    const val READ_SMS = "android.permission.READ_SMS"
    const val NOTIFICATION_LISTENER_COMPONENT =
        "$PACKAGE/com.dallovers.phoneagent.proactive.VelaNotificationListenerService"
    const val ACCESSIBILITY_COMPONENT =
        "$PACKAGE/com.dallovers.phoneagent.PhoneAccessibilityService"

    /** Folds [component] into a colon-separated secure-settings list, tolerating "null"/empty. */
    fun mergeComponent(existing: String, component: String): String {
        val clean = existing.trim()
        if (clean.isEmpty() || clean == "null") return component
        val parts = clean.split(':').map { it.trim() }.filter { it.isNotEmpty() }
        if (component in parts) return parts.joinToString(":")
        return (parts + component).joinToString(":")
    }

    /**
     * Runs the allowlisted commands for [kind] and returns true when the shell invocation
     * succeeded. Callers must still verify the effective Android permission afterwards.
     */
    fun grant(kind: String, packageName: String, run: QuickPermissionCommandRunner): Boolean {
        if (packageName != PACKAGE) return false
        val pkg = PACKAGE
        return when (kind) {
            KIND_RUNTIME -> grantRuntime(pkg, run)
            KIND_SMS -> run.run(listOf("pm", "grant", pkg, READ_SMS)).exitCode == 0
            KIND_NOTIFICATION_LISTENER -> grantNotificationListener(pkg, run)
            KIND_ACCESSIBILITY -> grantAccessibility(pkg, run)
            KIND_ALL_FILES -> run.run(listOf("appops", "set", pkg, "MANAGE_EXTERNAL_STORAGE", "allow")).exitCode == 0
            KIND_BATTERY -> run.run(listOf("cmd", "deviceidle", "whitelist", "+$pkg")).exitCode == 0
            else -> false
        }
    }

    private fun grantRuntime(pkg: String, run: QuickPermissionCommandRunner): Boolean {
        var anyOk = false
        RUNTIME_PERMISSIONS.forEach { permission ->
            if (run.run(listOf("pm", "grant", pkg, permission)).exitCode == 0) anyOk = true
        }
        return anyOk
    }

    private fun grantNotificationListener(pkg: String, run: QuickPermissionCommandRunner): Boolean {
        val component = "$pkg/com.dallovers.phoneagent.proactive.VelaNotificationListenerService"
        val allow = run.run(listOf("cmd", "notification", "allow_listener", component))
        if (allow.exitCode == 0) return true
        val existing = run.run(listOf("settings", "get", "secure", "enabled_notification_listeners"))
        val merged = mergeComponent(existing.output.takeIf { existing.exitCode == 0 }.orEmpty(), component)
        return run.run(listOf("settings", "put", "secure", "enabled_notification_listeners", merged)).exitCode == 0
    }

    private fun grantAccessibility(pkg: String, run: QuickPermissionCommandRunner): Boolean {
        val component = "$pkg/com.dallovers.phoneagent.PhoneAccessibilityService"
        val existing = run.run(listOf("settings", "get", "secure", "enabled_accessibility_services"))
        val merged = mergeComponent(existing.output.takeIf { existing.exitCode == 0 }.orEmpty(), component)
        val put = run.run(listOf("settings", "put", "secure", "enabled_accessibility_services", merged))
        if (put.exitCode != 0) return false
        return run.run(listOf("settings", "put", "secure", "accessibility_enabled", "1")).exitCode == 0
    }
}
