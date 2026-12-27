package com.dallovers.phoneagent.v05

import android.content.Context
import com.dallovers.phoneagent.autonomy.AppAccessPolicySnapshot
import com.dallovers.phoneagent.autonomy.AppAccessPolicyStore
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.proactive.WhitelistApp
import java.io.File

/** Android-side loader / one-time legacy migration for the 4-level app permission center. */
object AppAccessCenter {
    private const val PREFS = "vela_v06_access_center"
    private const val KEY_MIGRATED = "legacy_migrated_v1"

    fun store(context: Context): AppAccessPolicyStore =
        AppAccessPolicyStore(File(context.applicationContext.filesDir, AppAccessUiLogic.POLICY_FILE))

    fun installedApps(context: Context): List<InstalledApp> = InstalledAppsRepository.loadAll(context)

    /** Runs once per install: old notification whitelist + app rules become 4-level overrides. */
    fun ensureLegacyMigrated(
        context: Context,
        store: AppAccessPolicyStore,
        whitelist: List<WhitelistApp>,
        appRules: List<AppSafetyRule>,
        approvalMode: ApprovalPolicyMode?,
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        runCatching {
            store.migrateFromLegacy(whitelist, appRules, approvalMode)
            prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
        }
    }

    fun rows(context: Context, snapshot: AppAccessPolicySnapshot): List<AppAccessRow> =
        AppAccessUiLogic.buildRows(installedApps(context), snapshot)
}
