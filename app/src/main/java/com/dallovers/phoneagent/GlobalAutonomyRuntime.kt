package com.dallovers.phoneagent

import android.content.Context
import com.dallovers.phoneagent.autonomy.AppAccessAction
import com.dallovers.phoneagent.autonomy.AppAccessDecision
import com.dallovers.phoneagent.autonomy.AppAccessLevel
import com.dallovers.phoneagent.autonomy.AppAccessPolicyEngine
import com.dallovers.phoneagent.autonomy.AppAccessPolicyStore
import com.dallovers.phoneagent.autonomy.AppAccessVerdict
import com.dallovers.phoneagent.autonomy.GlobalAutonomyMode
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide live view over Member C's v10 [AppAccessPolicyStore] / [AppAccessPolicyEngine].
 *
 * The JSON store (`app_access_policy.json`, owned by C) is the single source of truth for the
 * 4-tier per-app levels and the 3-tier global mode. This object mirrors the store into
 * [StateFlow]s so the chat and proactive composers update each other live, and exposes
 * [decide] to the runtime services (safety gate, accessibility capture, notification listener).
 */
object GlobalAutonomyRuntime {
    const val STORE_FILE_NAME = "app_access_policy.json"
    private const val SELF_PACKAGE = "com.dallovers.phoneagent"

    private val _mode = MutableStateFlow(GlobalAutonomyMode.DEFAULT)
    val mode: StateFlow<GlobalAutonomyMode> = _mode.asStateFlow()

    /** Explicit per-app overrides exactly as saved in C's store (already shield-clamped). */
    private val _overrides = MutableStateFlow<Map<String, AppAccessLevel>>(emptyMap())
    val overrides: StateFlow<Map<String, AppAccessLevel>> = _overrides.asStateFlow()

    @Volatile
    private var store: AppAccessPolicyStore? = null

    @Synchronized
    fun install(context: Context) {
        val file = File(context.applicationContext.filesDir, STORE_FILE_NAME)
        val created = AppAccessPolicyStore(file)
        store = created
        refresh(created)
    }

    private fun refresh(source: AppAccessPolicyStore) {
        val snapshot = runCatching { source.snapshot() }.getOrNull() ?: return
        _mode.value = snapshot.globalMode
        _overrides.value = snapshot.levels
    }

    /** Runs C's engine for [packageName] with the live global mode and saved override. */
    fun decide(packageName: String, action: AppAccessAction): AppAccessDecision {
        val pkg = packageName.trim()
        val appLevel = _overrides.value[pkg]
        return AppAccessPolicyEngine.evaluate(pkg, action, _mode.value, appLevel)
    }

    fun levelFor(packageName: String): AppAccessLevel =
        decide(packageName, AppAccessAction.LISTEN_NOTIFICATION).effectiveLevel

    fun allowsNotificationRead(packageName: String): Boolean =
        decide(packageName, AppAccessAction.LISTEN_NOTIFICATION).allowed

    /**
     * Hard service-side gate before reading a screen. Only a hard DENY (WeChat/finance shield,
     * FORBIDDEN, NOTIFY_ONLY, or STRICT global mode) blocks capture here; ASK_USER for normal
     * apps in DEFAULT mode is confirmed by the safety gate instead of crashing step 0.
     * Vela's own package is always exempt so transitioning out of Vela never self-blocks.
     */
    fun allowsScreenRead(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg == SELF_PACKAGE) return true
        return decide(pkg, AppAccessAction.READ_SCREEN).verdict != AppAccessVerdict.DENY
    }

    /**
     * Hard service-side gate before executing a gesture. Only a DENY blocks here; ASK_USER is
     * handled by the safety gate's confirmation flow ([RuntimeAccessPolicy.applyDecision]).
     */
    fun allowsAutomation(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg == SELF_PACKAGE) return true
        return decide(pkg, AppAccessAction.OPEN_AND_ACT).verdict != AppAccessVerdict.DENY
    }

    fun setMode(context: Context, mode: GlobalAutonomyMode) {
        install(context)
        val active = store ?: return
        active.setGlobalMode(mode)
        refresh(active)
    }

    /** Sets (or clears with `null`) an explicit per-app level; C's store clamps the result. */
    fun setAppAccessLevel(context: Context, packageName: String, level: AppAccessLevel?) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        install(context)
        val active = store ?: return
        if (level == null) active.removeLevel(pkg) else active.setLevel(pkg, level)
        refresh(active)
    }

    /** Drops explicit per-app overrides while keeping the owner's global mode. */
    fun resetAppAccessOverrides(context: Context) {
        install(context)
        val active = store ?: return
        active.snapshot().levels.keys.forEach { active.removeLevel(it) }
        refresh(active)
    }
}
