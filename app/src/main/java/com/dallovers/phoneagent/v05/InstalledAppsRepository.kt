package com.dallovers.phoneagent.v05

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.text.Collator
import java.util.Locale

/**
 * Loads launchable third-party apps with their real Chinese labels so the owner never has to
 * type a package name. Falls back to all launchable apps when a ROM marks third-party apps as
 * system (some preinstalled system apps are still useful to manage).
 */
object InstalledAppsRepository {
    /** All launchable apps except Vela itself, including useful preinstalled system apps. */
    fun loadAll(context: Context): List<InstalledApp> {
        val pm = context.applicationContext.packageManager
        val selfPackage = context.applicationContext.packageName
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())

        val all = resolved.mapNotNull { info ->
            val appInfo = info.activityInfo?.applicationInfo ?: return@mapNotNull null
            val pkg = appInfo.packageName
            if (pkg == selfPackage) return@mapNotNull null
            val label = runCatching { appInfo.loadLabel(pm).toString().trim() }.getOrNull()
                .orEmpty()
                .ifBlank { pkg }
            InstalledApp(
                packageName = pkg,
                label = label,
                isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            )
        }.distinctBy { it.packageName }
            .sortedWith(compareBy(Collator.getInstance(Locale.CHINA)) { it.label })

        return all
    }

    fun load(context: Context): List<InstalledApp> {
        val all = loadAll(context)
        val thirdParty = all.filterNot { it.isSystem }
        return if (thirdParty.isNotEmpty()) thirdParty else all
    }
}
