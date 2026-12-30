package com.dallovers.phoneagent

import android.content.Context
import android.content.SharedPreferences
import com.dallovers.phoneagent.proactive.BackgroundTokenPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Persistent "focus apps" list used by [BackgroundTokenPolicy] to decide which background
 * notifications may call the model. Stored in the shared `model_settings` preferences so it
 * lives next to the other runtime settings; defaults to the built-in focus set.
 */
object TokenPolicyRuntime {
    private const val PREFS_NAME = "model_settings"
    private const val KEY_FOCUS_APPS = "token_focus_apps"

    private val _focusApps = MutableStateFlow(BackgroundTokenPolicy.DEFAULT_FOCUS_PACKAGES)
    val focusAppsFlow: StateFlow<Set<String>> = _focusApps.asStateFlow()

    @Volatile
    private var installed = false

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == KEY_FOCUS_APPS) _focusApps.value = decode(prefs.getString(key, null))
    }

    @Synchronized
    fun install(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _focusApps.value = decode(prefs.getString(KEY_FOCUS_APPS, null))
        if (!installed) {
            prefs.registerOnSharedPreferenceChangeListener(listener)
            installed = true
        }
    }

    fun focusApps(): Set<String> = _focusApps.value

    fun setFocusApps(context: Context, packages: Set<String>) {
        install(context)
        val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        check(prefs.edit().putString(KEY_FOCUS_APPS, encode(clean)).commit()) { "重点关注应用保存失败，请重试" }
        _focusApps.value = clean
    }

    internal fun decode(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return BackgroundTokenPolicy.DEFAULT_FOCUS_PACKAGES
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index -> array.optString(index).trim().takeIf { it.isNotEmpty() } }.toSet()
        }.getOrDefault(BackgroundTokenPolicy.DEFAULT_FOCUS_PACKAGES)
    }

    internal fun encode(packages: Set<String>): String = JSONArray().apply { packages.sorted().forEach { put(it) } }.toString()
}
