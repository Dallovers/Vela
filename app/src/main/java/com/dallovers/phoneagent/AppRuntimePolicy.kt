package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.ActionRequest
import com.dallovers.phoneagent.autonomy.SafetyVerdict
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.Verdict

/**
 * Owner-facing four-tier per-app access level (v0.6).
 *
 * Wire keys and labels are owner-facing Chinese; no engineering jargon is ever shown.
 */
enum class AppAccessLevel(val key: String, val label: String, val summary: String) {
    UNRESTRICTED("unrestricted", "无限制", "可以帮你看屏幕、读通知，也能自动操作"),
    ASK("ask", "需要询问", "每次自动操作之前都先问你，只读通知不受影响"),
    NOTIFY_ONLY("notify_only", "只监听消息", "只读取通知帮你汇总，不读屏、不截屏、不自动操作"),
    BLOCKED("blocked", "禁止", "完全不读取也不操作这个应用"),
    ;

    companion object {
        fun fromKey(key: String?): AppAccessLevel? = entries.firstOrNull { it.key == key }
    }
}

/** Global three-tier autonomy mode shared by the chat and proactive composers. */
enum class GlobalAutonomyMode(val key: String, val label: String, val summary: String) {
    STRICT("strict", "严格", "每一步自动操作都先问你"),
    DEFAULT("default", "默认", "可能产生后果的操作先问你"),
    FULL("full", "完全", "除安全红线外自动执行，不再逐条确认"),
    ;

    companion object {
        fun fromKey(key: String?): GlobalAutonomyMode = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * Pure-JVM snapshot of the owner's runtime access choices. Android storage lives in
 * [GlobalAutonomyRuntime] / [SettingsStore]; every decision rule here is unit-tested.
 */
data class RuntimeAccessConfig(
    val globalMode: GlobalAutonomyMode = GlobalAutonomyMode.DEFAULT,
    val appOverrides: Map<String, AppAccessLevel> = emptyMap(),
) {
    /** Default level before the owner's explicit override. */
    fun defaultLevelFor(packageName: String): AppAccessLevel {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return AppAccessLevel.UNRESTRICTED
        return when {
            SensitiveAppShield.isWeChat(pkg) -> AppAccessLevel.NOTIFY_ONLY
            SensitiveAppShield.isProtectedFromAutomation(pkg) -> AppAccessLevel.BLOCKED
            else -> AppAccessLevel.UNRESTRICTED
        }
    }

    /**
     * Effective level for [packageName]. WeChat is clamped at 「只监听消息」 even if an
     * override tries to widen it: reading WeChat's screen or driving it stays impossible.
     */
    fun levelFor(packageName: String): AppAccessLevel {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return AppAccessLevel.UNRESTRICTED
        val chosen = appOverrides.entries.firstOrNull { it.key.equals(pkg, ignoreCase = true) }?.value
            ?: defaultLevelFor(pkg)
        if (SensitiveAppShield.isWeChat(pkg) &&
            (chosen == AppAccessLevel.UNRESTRICTED || chosen == AppAccessLevel.ASK)
        ) {
            return AppAccessLevel.NOTIFY_ONLY
        }
        return chosen
    }

    /** Whether the app's notifications may be read at all (「禁止」 means don't even peek). */
    fun allowsNotificationRead(packageName: String): Boolean =
        levelFor(packageName) != AppAccessLevel.BLOCKED

    /** Whether Vela may read this app's screen (read-only use never needs confirmation). */
    fun allowsScreenRead(packageName: String): Boolean = when (levelFor(packageName)) {
        AppAccessLevel.UNRESTRICTED, AppAccessLevel.ASK -> true
        AppAccessLevel.NOTIFY_ONLY, AppAccessLevel.BLOCKED -> false
    }

    /** Whether the phone agent may touch this app (ASK still asks through the safety gate). */
    fun allowsAutomation(packageName: String): Boolean = when (levelFor(packageName)) {
        AppAccessLevel.UNRESTRICTED, AppAccessLevel.ASK -> true
        AppAccessLevel.NOTIFY_ONLY, AppAccessLevel.BLOCKED -> false
    }
}

/** Owner-facing explanations for runtime access decisions (no package names, no enums). */
object RuntimeAccessPolicy {
    const val RULE_APP_BLOCKED = "app_access_blocked"
    const val RULE_APP_NOTIFY_ONLY = "app_access_notify_only"
    const val RULE_APP_ASK = "app_access_ask"
    const val RULE_GLOBAL_STRICT = "global_autonomy_strict"
    const val RULE_GLOBAL_FULL = "global_autonomy_full"

    private val PASSIVE_ACTION_KINDS = setOf("finish", "home", "back", "wait")

    /**
     * Adjusts Member C's base safety verdict with the owner's runtime choices.
     * The base evaluator stays authoritative for the red lines: 「完全」 never overrides BLOCK.
     */
    fun adjustVerdict(
        base: SafetyVerdict,
        request: ActionRequest,
        actionKind: String,
        config: RuntimeAccessConfig,
    ): SafetyVerdict {
        val pkg = request.targetPackage.trim()
        if (pkg.isNotEmpty()) {
            when (config.levelFor(pkg)) {
                AppAccessLevel.BLOCKED -> return SafetyVerdict(
                    verdict = Verdict.BLOCK,
                    reason = "这个应用你设成了「禁止」，Vela 不会看它也不会操作它。",
                    ruleId = RULE_APP_BLOCKED,
                )
                AppAccessLevel.NOTIFY_ONLY -> if (actionKind !in PASSIVE_ACTION_KINDS) return SafetyVerdict(
                    verdict = Verdict.BLOCK,
                    reason = "这个应用你设成了「只监听消息」，Vela 只会帮你收通知，不会打开它或自动操作它。",
                    ruleId = RULE_APP_NOTIFY_ONLY,
                )
                AppAccessLevel.ASK -> if (base.verdict == Verdict.ALLOW || base.verdict == Verdict.ALLOW_SILENT) {
                    return SafetyVerdict(
                        verdict = Verdict.REQUIRE_CONFIRM,
                        reason = "这个应用你设成了「需要询问」，做这一步之前先问你。",
                        ruleId = RULE_APP_ASK,
                    )
                }
                AppAccessLevel.UNRESTRICTED -> Unit
            }
        }
        return when (config.globalMode) {
            GlobalAutonomyMode.STRICT -> {
                if (base.verdict == Verdict.BLOCK) base
                else if (base.verdict == Verdict.ALLOW || base.verdict == Verdict.ALLOW_SILENT) {
                    if (actionKind in PASSIVE_ACTION_KINDS) base
                    else SafetyVerdict(
                        verdict = Verdict.REQUIRE_CONFIRM,
                        reason = "现在是「严格」模式，每一步自动操作都先问你。",
                        ruleId = RULE_GLOBAL_STRICT,
                    )
                } else base
            }
            GlobalAutonomyMode.DEFAULT -> base
            GlobalAutonomyMode.FULL -> if (base.verdict == Verdict.REQUIRE_CONFIRM) {
                SafetyVerdict(
                    verdict = Verdict.ALLOW,
                    reason = "已按「完全」模式自动放行（安全红线仍然保留）。",
                    ruleId = RULE_GLOBAL_FULL,
                )
            } else base
        }
    }

    fun screenReadBlockMessage(packageName: String, level: AppAccessLevel): String = when (level) {
        AppAccessLevel.NOTIFY_ONLY -> "这个应用你设成了「只监听消息」，Vela 只会帮你收通知，不会读取屏幕内容。"
        AppAccessLevel.BLOCKED -> "这个应用你设成了「禁止」，Vela 不会读取屏幕，也不会操作它。"
        AppAccessLevel.ASK -> "这个应用你设成了「需要询问」，读屏幕之前要先问你。"
        AppAccessLevel.UNRESTRICTED -> ""
    }

    fun automationBlockMessage(packageName: String, level: AppAccessLevel): String = when (level) {
        AppAccessLevel.NOTIFY_ONLY -> "这个应用你设成了「只监听消息」，Vela 只会帮你收通知，不会自动操作它。"
        AppAccessLevel.BLOCKED -> "这个应用你设成了「禁止」，Vela 不会操作它。"
        AppAccessLevel.ASK -> "这个应用你设成了「需要询问」，操作前要先问你。"
        AppAccessLevel.UNRESTRICTED -> ""
    }

    /** Short owner-facing label for the composer pill, e.g. 「全局权限 · 默认」. */
    fun modePillLabel(mode: GlobalAutonomyMode): String = "全局权限 · ${mode.label}"
}
