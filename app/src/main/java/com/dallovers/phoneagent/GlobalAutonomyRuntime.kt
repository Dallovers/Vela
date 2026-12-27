package com.dallovers.phoneagent

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Process-wide live view of the owner's global autonomy mode and per-app access levels,
 * persisted inside [SettingsStore]'s `model_settings` preferences so every page and every
 * runtime service reads the same values.
 *
 * Chat and proactive composers observe [mode] / [config] directly, so a change made on one
 * page is reflected on the other immediately.
 */
object GlobalAutonomyRuntime {
    private const val PREFS_NAME = "model_settings"
    const val KEY_GLOBAL_MODE = "global_autonomy_mode"
    const val KEY_APP_ACCESS = "app_access_overrides"

    private val _mode = MutableStateFlow(GlobalAutonomyMode.DEFAULT)
    val mode: StateFlow<GlobalAutonomyMode> = _mode.asStateFlow()

    private val _overrides = MutableStateFlow<Map<String, AppAccessLevel>>(emptyMap())
    val overrides: StateFlow<Map<String, AppAccessLevel>> = _overrides.asStateFlow()

    @Volatile
    private var installed = false

    @Volatile
    private var appContext: Context? = null

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        when (key) {
            KEY_GLOBAL_MODE -> _mode.value = GlobalAutonomyMode.fromKey(prefs.getString(key, null))
            KEY_APP_ACCESS -> _overrides.value = decodeOverrides(prefs.getString(key, null))
        }
    }

    @Synchronized
    fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _mode.value = GlobalAutonomyMode.fromKey(prefs.getString(KEY_GLOBAL_MODE, null))
        _overrides.value = decodeOverrides(prefs.getString(KEY_APP_ACCESS, null))
        if (!installed) {
            prefs.registerOnSharedPreferenceChangeListener(listener)
            installed = true
        }
    }

    fun config(): RuntimeAccessConfig = RuntimeAccessConfig(_mode.value, _overrides.value)

    fun levelFor(packageName: String): AppAccessLevel = config().levelFor(packageName)

    fun allowsNotificationRead(packageName: String): Boolean = config().allowsNotificationRead(packageName)

    fun allowsScreenRead(packageName: String): Boolean = config().allowsScreenRead(packageName)

    fun allowsAutomation(packageName: String): Boolean = config().allowsAutomation(packageName)

    fun setMode(context: Context, mode: GlobalAutonomyMode) {
        install(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        check(prefs.edit().putString(KEY_GLOBAL_MODE, mode.key).commit()) { "全局权限保存失败，请重试" }
        _mode.value = mode
    }

    fun setAppAccessLevel(context: Context, packageName: String, level: AppAccessLevel?) {
        install(context)
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val next = _overrides.value.toMutableMap()
        val existingKey = next.keys.firstOrNull { it.equals(pkg, ignoreCase = true) }
        if (existingKey != null) next.remove(existingKey)
        if (level != null && level != RuntimeAccessConfig().defaultLevelFor(pkg)) next[pkg] = level
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        check(prefs.edit().putString(KEY_APP_ACCESS, encodeOverrides(next)).commit()) { "应用权限保存失败，请重试" }
        _overrides.value = next
    }

    /** Drops explicit per-app overrides (back to the safe defaults). */
    fun resetAppAccessOverrides(context: Context) {
        install(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        check(prefs.edit().remove(KEY_APP_ACCESS).commit()) { "应用权限保存失败，请重试" }
        _overrides.value = emptyMap()
    }

    internal fun decodeOverrides(raw: String?): Map<String, AppAccessLevel> = runCatching {
        if (raw.isNullOrBlank()) return@runCatching emptyMap()
        val json = JSONObject(raw)
        buildMap {
            json.keys().forEach { pkg ->
                AppAccessLevel.fromKey(json.optString(pkg, null))?.let { put(pkg, it) }
            }
        }
    }.getOrDefault(emptyMap())

    internal fun encodeOverrides(overrides: Map<String, AppAccessLevel>): String =
        JSONObject().apply { overrides.forEach { (pkg, level) -> put(pkg, level.key) } }.toString()
}
