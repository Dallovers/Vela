package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.ActionRequest
import com.dallovers.phoneagent.autonomy.AppAccessAction
import com.dallovers.phoneagent.autonomy.AppAccessDecision
import com.dallovers.phoneagent.autonomy.AppAccessVerdict
import com.dallovers.phoneagent.autonomy.GlobalAutonomyMode
import com.dallovers.phoneagent.autonomy.SafetyVerdict
import com.dallovers.phoneagent.autonomy.Verdict

/**
 * v0.6 runtime adapter over Member C's v10 [com.dallovers.phoneagent.autonomy.AppAccessPolicyEngine].
 *
 * C's engine owns every rule (4-tier per-app level × 3-tier global mode, WeChat / payment hard
 * shield). This adapter only folds the engine's decision into the existing safety gate verdict:
 * the engine can tighten a base verdict, but can never relax a base BLOCK or a risk-based
 * confirmation. Pure JVM, so every composition rule stays unit-tested.
 */
object RuntimeAccessPolicy {
    const val RULE_APP_BLOCKED = "app_access_blocked"
    const val RULE_APP_NOTIFY_ONLY = "app_access_notify_only"
    const val RULE_APP_ASK = "app_access_ask"
    const val RULE_GLOBAL_STRICT = "global_autonomy_strict"
    const val RULE_GLOBAL_FULL = "global_autonomy_full"

    /** Actions that navigate the phone itself and never touch a third-party app. */
    private val PASSIVE_ACTION_KINDS = setOf("finish", "home", "back", "wait")

    private val SCREEN_READ_KINDS = setOf("read_text", "read_file", "read_copied_link", "capture", "screenshot")
    private val SENSITIVE_WRITE_KINDS = setOf(
        "send_message", "submit_form", "submit", "payment", "pay", "delete", "delete_data",
        "type_text", "input_text", "write_text", "edit_text",
    )

    /** Maps a phone-agent tool name to C's action kind; null means the engine is not consulted. */
    fun accessActionFor(actionKind: String): AppAccessAction? {
        val kind = actionKind.trim()
        if (kind.isEmpty() || kind in PASSIVE_ACTION_KINDS) return null
        return when (kind) {
            in SENSITIVE_WRITE_KINDS -> AppAccessAction.SENSITIVE_WRITE_OR_SEND
            in SCREEN_READ_KINDS -> AppAccessAction.READ_SCREEN
            else -> AppAccessAction.OPEN_AND_ACT
        }
    }

    /** Folds the owner's runtime policy into [base] for the app targeted by [request]. */
    fun adjustVerdict(base: SafetyVerdict, request: ActionRequest, actionKind: String): SafetyVerdict {
        val pkg = request.targetPackage.trim()
        if (pkg.isEmpty()) return base
        val action = accessActionFor(actionKind) ?: return base
        return applyDecision(base, GlobalAutonomyRuntime.decide(pkg, action))
    }

    /**
     * Strictest-wins composition: DENY blocks, ASK_USER upgrades an allow to a confirmation,
     * ALLOW keeps the base safety verdict untouched (never widens a red line).
     */
    fun applyDecision(base: SafetyVerdict, decision: AppAccessDecision): SafetyVerdict {
        if (base.verdict == Verdict.BLOCK) return base
        return when (decision.verdict) {
            AppAccessVerdict.DENY -> SafetyVerdict(
                verdict = Verdict.BLOCK,
                reason = decision.reason,
                ruleId = ruleIdFor(decision, denied = true),
            )
            AppAccessVerdict.ASK_USER -> if (base.verdict == Verdict.REQUIRE_CONFIRM) {
                base
            } else {
                SafetyVerdict(
                    verdict = Verdict.REQUIRE_CONFIRM,
                    reason = decision.reason,
                    ruleId = ruleIdFor(decision, denied = false),
                )
            }
            AppAccessVerdict.ALLOW -> base
        }
    }

    private fun ruleIdFor(decision: AppAccessDecision, denied: Boolean): String = when {
        denied && decision.effectiveLevel == com.dallovers.phoneagent.autonomy.AppAccessLevel.FORBIDDEN -> RULE_APP_BLOCKED
        denied && decision.effectiveLevel == com.dallovers.phoneagent.autonomy.AppAccessLevel.NOTIFY_ONLY -> RULE_APP_NOTIFY_ONLY
        decision.effectiveMode == GlobalAutonomyMode.STRICT -> RULE_GLOBAL_STRICT
        decision.effectiveMode == GlobalAutonomyMode.FULL_AUTO && !denied -> RULE_GLOBAL_FULL
        else -> RULE_APP_ASK
    }

    /** Owner-facing block text for screen capture; C's reason is already plain Chinese. */
    fun screenReadBlockMessage(decision: AppAccessDecision): String = decision.reason

    /** Owner-facing block text before executing a gesture / opening an app. */
    fun automationBlockMessage(decision: AppAccessDecision): String = decision.reason

    /** Short owner-facing label for the composer pill, e.g. 「全局权限 · 默认」. */
    fun modePillLabel(mode: GlobalAutonomyMode): String = "全局权限 · ${mode.label}"
}
