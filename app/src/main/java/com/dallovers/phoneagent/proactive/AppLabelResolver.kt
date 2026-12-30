package com.dallovers.phoneagent.proactive

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves a package to its real, usually Chinese app name via
 * `PackageManager.getApplicationLabel`, caching results in memory so the notification
 * listener never queries the package manager repeatedly. Falls back to the built-in label
 * map / [ProactiveSignalPolicy.fallbackLabel] instead of ever showing a raw package name.
 */
object AppLabels {
    private val cache = ConcurrentHashMap<String, String>()

    fun get(context: Context, packageName: String): String {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return ProactiveSignalPolicy.fallbackLabel(pkg)
        cache[pkg]?.let { return it }
        val label = runCatching {
            val pm = context.applicationContext.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(info).toString().trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        val resolved = label ?: ProactiveSignalPolicy.appLabel(pkg)
        cache[pkg] = resolved
        return resolved
    }

    /** Test / diagnostics hook. */
    fun peek(packageName: String): String? = cache[packageName]

    fun clear() = cache.clear()
}
