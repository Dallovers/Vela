package com.dallovers.phoneagent.autonomy

import java.util.Locale

/**
 * Unified 4-level per-app access + 3-level global autonomy decision engine.
 * Pure JVM, zero Android dependencies. Hard-bottomed by [SensitiveAppShield]
 * so WeChat and payment/banking apps can never be opened to automation.
 */

enum class AppAccessLevel(val wireName: String, val label: String) {
    UNLIMITED("unlimited", "无限制"),
    ASK_BEFORE_ACTION("ask_before_action", "需要询问"),
    NOTIFY_ONLY("notify_only", "只监听消息"),
    FORBIDDEN("forbidden", "禁止"),
    ;

    companion object {
        fun fromWire(value: String?): AppAccessLevel =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: ASK_BEFORE_ACTION
    }
}

enum class GlobalAutonomyMode(val wireName: String, val label: String) {
    STRICT("strict", "严格"),
    DEFAULT("default", "默认"),
    FULL_AUTO("full_auto", "完全"),
    ;

    companion object {
        fun fromWire(value: String?): GlobalAutonomyMode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class AppAccessAction {
    LISTEN_NOTIFICATION,
    READ_SCREEN,
    OPEN_AND_ACT,
    SENSITIVE_WRITE_OR_SEND,
}

enum class AppAccessVerdict { ALLOW, ASK_USER, DENY }

data class AppAccessDecision(
    val verdict: AppAccessVerdict,
    val reason: String,
    val effectiveLevel: AppAccessLevel,
    val effectiveMode: GlobalAutonomyMode,
    val shieldLocked: Boolean = false,
) {
    val allowed: Boolean get() = verdict == AppAccessVerdict.ALLOW
    val mustAsk: Boolean get() = verdict == AppAccessVerdict.ASK_USER
}

object AppAccessPolicyEngine {
    /** Accepts either a real package name or a friendly app identifier from legacy rules. */
    fun isWeChatIdentifier(identifier: String): Boolean =
        SensitiveAppShield.isWeChat(identifier) || identifier.trim().contains("微信")

    fun isProtectedIdentifier(identifier: String): Boolean {
        val lower = identifier.trim().lowercase(Locale.ROOT)
        return SensitiveAppShield.isProtectedFromAutomation(identifier) ||
            SensitiveAppShield.isProtectedRule(identifier, "") ||
            lower.contains("payment") || lower.contains("alipay") || lower.contains("bank")
    }

    private fun shieldBlockReason(identifier: String): String =
        if (isWeChatIdentifier(identifier)) {
            SensitiveAppShield.blockReasonFor(SensitiveAppShield.WECHAT_PACKAGE)
        } else {
            SensitiveAppShield.blockReasonFor(identifier)
        }

    /** Default level for an app with no saved override. */
    fun defaultLevelFor(packageName: String): AppAccessLevel = when {
        isWeChatIdentifier(packageName) -> AppAccessLevel.NOTIFY_ONLY
        isProtectedIdentifier(packageName) -> AppAccessLevel.FORBIDDEN
        else -> AppAccessLevel.ASK_BEFORE_ACTION
    }

    /** Hard shield clamp: overrides any saved level for WeChat and payment/banking apps. */
    fun clampLevelFor(packageName: String, requested: AppAccessLevel): Pair<AppAccessLevel, Boolean> = when {
        isWeChatIdentifier(packageName) ->
            if (requested == AppAccessLevel.FORBIDDEN) AppAccessLevel.FORBIDDEN to true
            else AppAccessLevel.NOTIFY_ONLY to (requested != AppAccessLevel.NOTIFY_ONLY)
        isProtectedIdentifier(packageName) ->
            AppAccessLevel.FORBIDDEN to (requested != AppAccessLevel.FORBIDDEN)
        else -> requested to false
    }

    /** Unified decision covering all four action kinds and all 3 × 4 mode/level combinations. */
    fun evaluate(
        packageName: String,
        actionKind: AppAccessAction,
        globalMode: GlobalAutonomyMode = GlobalAutonomyMode.DEFAULT,
        appLevel: AppAccessLevel? = null,
    ): AppAccessDecision {
        val rawLevel = appLevel ?: defaultLevelFor(packageName)
        val (level, locked) = clampLevelFor(packageName, rawLevel)
        val reason = decideReason(packageName, actionKind, globalMode, level)
        return AppAccessDecision(
            verdict = reason.first,
            reason = reason.second,
            effectiveLevel = level,
            effectiveMode = globalMode,
            shieldLocked = locked,
        )
    }

    private fun decideReason(
        packageName: String,
        action: AppAccessAction,
        mode: GlobalAutonomyMode,
        level: AppAccessLevel,
    ): Pair<AppAccessVerdict, String> {
        // 1. Hard shield first — never allow/ask automation on protected apps.
        if (isWeChatIdentifier(packageName)) {
            if (action == AppAccessAction.LISTEN_NOTIFICATION && level != AppAccessLevel.FORBIDDEN) {
                return AppAccessVerdict.ALLOW to "只会安静留意新消息，不会打开微信、截图或替你点按，也不会消掉红点。"
            }
            return AppAccessVerdict.DENY to shieldBlockReason(packageName)
        }
        if (isProtectedIdentifier(packageName)) {
            return AppAccessVerdict.DENY to shieldBlockReason(packageName)
        }

        // 2. Owner explicitly forbade this app.
        if (level == AppAccessLevel.FORBIDDEN) {
            return AppAccessVerdict.DENY to "已设为禁止"
        }

        // 3. Notification-only apps: passive listening is fine, anything else is denied.
        if (level == AppAccessLevel.NOTIFY_ONLY) {
            return if (action == AppAccessAction.LISTEN_NOTIFICATION) {
                AppAccessVerdict.ALLOW to "只留意消息，不消红点"
            } else {
                AppAccessVerdict.DENY to "只允许留意消息"
            }
        }

        // 4. Strict global mode caps automation: read-screen never allowed, actions always ask.
        if (mode == GlobalAutonomyMode.STRICT) {
            return when (action) {
                AppAccessAction.LISTEN_NOTIFICATION ->
                    AppAccessVerdict.ALLOW to "只留意消息"
                AppAccessAction.READ_SCREEN ->
                    AppAccessVerdict.DENY to "严格模式，不读屏"
                AppAccessAction.OPEN_AND_ACT, AppAccessAction.SENSITIVE_WRITE_OR_SEND ->
                    AppAccessVerdict.ASK_USER to "严格模式，操作前先问"
            }
        }

        // 5. Default / full-auto × ask-before-action / unlimited.
        if (level == AppAccessLevel.UNLIMITED) {
            return AppAccessVerdict.ALLOW to "已允许"
        }

        // level == ASK_BEFORE_ACTION
        return when (action) {
            AppAccessAction.LISTEN_NOTIFICATION ->
                AppAccessVerdict.ALLOW to "只留意消息"
            AppAccessAction.READ_SCREEN ->
                if (mode == GlobalAutonomyMode.FULL_AUTO) {
                    AppAccessVerdict.ALLOW to "完全模式，可以看"
                } else {
                    AppAccessVerdict.ASK_USER to "看之前先问你"
                }
            AppAccessAction.OPEN_AND_ACT ->
                if (mode == GlobalAutonomyMode.FULL_AUTO) {
                    AppAccessVerdict.ALLOW to "完全模式，可以操作"
                } else {
                    AppAccessVerdict.ASK_USER to "操作前先问你"
                }
            AppAccessAction.SENSITIVE_WRITE_OR_SEND ->
                AppAccessVerdict.ASK_USER to "发送或改动前先问你"
        }
    }
}
