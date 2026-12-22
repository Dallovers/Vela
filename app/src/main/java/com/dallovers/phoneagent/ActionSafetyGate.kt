package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.ActionKind
import com.dallovers.phoneagent.autonomy.ActionRequest
import com.dallovers.phoneagent.autonomy.RuntimeContext
import com.dallovers.phoneagent.autonomy.SafetyPolicyEvaluator
import com.dallovers.phoneagent.autonomy.SafetyVerdict
import com.dallovers.phoneagent.autonomy.Verdict
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import org.json.JSONObject

/** Result of evaluating a phone [AgentAction] through Member C's [SafetyPolicyEvaluator]. */
data class ActionGateResult(
    val request: ActionRequest,
    val verdict: SafetyVerdict,
    val fingerprint: String,
    val actionSummary: String,
) {
    val isBlockedOrNeedsConfirm: Boolean get() = verdict.mustAsk
    val isHardBlock: Boolean get() = verdict.verdict == Verdict.BLOCK
    val isHardRedLine: Boolean get() = request.kind in ActionKind.HIGH_RISK
}

/**
 * Main-line bridge between Member A's [AgentAction] execution loop and Member C's
 * [SafetyPolicyEvaluator]. Pure JVM so every high-risk interception rule is unit-tested.
 */
object ActionSafetyGate {
    const val APPROVE_ONCE_OPTION = "确认执行这一步"
    const val ALLOW_ONCE_OPTION = "允许本次执行"
    const val CANCEL_STEP_OPTION = "取消这一步"
    const val STOP_TASK_OPTION = "停止当前任务"
    const val MANUAL_DONE_OPTION = "我已手动完成，继续核对"

    private val PASSIVE_KINDS = setOf("wait", "back", "home", "scroll", "read_copied_link")

    fun evaluate(
        action: AgentAction,
        observed: ScreenObservation?,
        profile: OwnerMemoryProfile,
        onSecondary: Boolean,
        secondaryReady: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): ActionGateResult {
        val targetLabel = resolveTargetLabel(action, observed)
        val targetPackage = resolveTargetPackage(action, observed)
        val appLabel = resolveAppLabel(targetPackage)
        val argsJson = JSONObject()
            .put("reason", action.reason)
            .put("text", action.text)
            .put("targetLabel", targetLabel)
            .put("packageName", targetPackage)
            .put("channel", if (onSecondary) "secondary" else "main")
            .toString()

        val classified = SafetyPolicyEvaluator.classifyActionFromTool(
            toolName = action.kind,
            argsJson = argsJson,
            currentApp = appLabel,
        )
        val normalizedKind = if (action.kind in PASSIVE_KINDS && classified.kind !in ActionKind.HIGH_RISK) {
            if (action.kind == "read_copied_link") ActionKind.READ_CONTENT else ActionKind.OTHER
        } else {
            classified.kind
        }
        val request = classified.copy(
            kind = normalizedKind,
            targetApp = appLabel,
            targetPackage = targetPackage,
            onSecondary = onSecondary,
        )
        val verdict = SafetyPolicyEvaluator.evaluate(
            profile = profile,
            action = request,
            runtime = RuntimeContext(nowMillis = nowMillis, secondaryReady = secondaryReady),
        )
        return ActionGateResult(
            request = request,
            verdict = verdict,
            fingerprint = fingerprintOf(action, request),
            actionSummary = describeAction(action, targetLabel, appLabel),
        )
    }

    fun isApprovalAnswer(answer: String): Boolean {
        val clean = answer.trim()
        return clean == APPROVE_ONCE_OPTION || clean == ALLOW_ONCE_OPTION
    }

    fun isCancelAnswer(answer: String): Boolean {
        val clean = answer.trim()
        return clean == CANCEL_STEP_OPTION || clean == STOP_TASK_OPTION
    }

    fun buildQuestion(taskId: String, gate: ActionGateResult): UserQuestion = when {
        gate.isHardBlock -> UserQuestion(
            taskId = taskId,
            prompt = "安全策略已拦截：${gate.verdict.reason}\n\n已阻止操作：${gate.actionSummary}。请切回主屏自行处理，或到「记忆与边界」调整该应用规则。",
            reason = "命中安全闸门 [${gate.verdict.ruleId}]，未执行任何点击或输入。",
            options = listOf(MANUAL_DONE_OPTION, STOP_TASK_OPTION),
        )
        gate.isHardRedLine -> UserQuestion(
            taskId = taskId,
            prompt = "高危操作确认：${gate.verdict.reason}\n\n即将执行：${gate.actionSummary}\n确认要继续执行这一步吗？",
            reason = "命中安全闸门 [${gate.verdict.ruleId}]，涉及发送/支付/删除/提交前必须主人确认。",
            options = listOf(APPROVE_ONCE_OPTION, CANCEL_STEP_OPTION),
        )
        else -> UserQuestion(
            taskId = taskId,
            prompt = "安全确认：${gate.verdict.reason}\n\n即将执行：${gate.actionSummary}\n是否允许继续？",
            reason = "命中安全闸门 [${gate.verdict.ruleId}]，确认后仅放行本次动作。",
            options = listOf(ALLOW_ONCE_OPTION, CANCEL_STEP_OPTION),
        )
    }

    private fun resolveTargetLabel(action: AgentAction, observed: ScreenObservation?): String {
        if (observed == null || action.targetId.isBlank()) return ""
        return observed.targets.firstOrNull { it.id == action.targetId }?.label.orEmpty()
    }

    private fun resolveTargetPackage(action: AgentAction, observed: ScreenObservation?): String =
        if (action.kind == "open_app" && action.text.isNotBlank()) action.text.trim()
        else observed?.packageName.orEmpty().trim()

    private fun resolveAppLabel(packageName: String): String {
        if (packageName.isBlank()) return ""
        val known = EXTRA_APP_LABELS[packageName] ?: ProactiveSignalPolicy.WHITELIST_APPS[packageName]
        return known ?: packageName
    }

    private fun fingerprintOf(action: AgentAction, request: ActionRequest): String {
        val coordBucket = if (action.kind in setOf("tap", "long_press")) {
            "${(action.x * 20).toInt()},${(action.y * 20).toInt()}"
        } else ""
        return listOf(
            action.kind,
            request.kind.wireName,
            request.targetPackage,
            action.targetId,
            action.text.take(40),
            coordBucket,
        ).joinToString("|")
    }

    private fun describeAction(action: AgentAction, targetLabel: String, appLabel: String): String {
        val appPart = if (appLabel.isNotBlank()) "[$appLabel] " else ""
        return when (action.kind) {
            "tap_element" -> "${appPart}点击「${targetLabel.ifBlank { action.reason.ifBlank { action.targetId } }}」"
            "tap" -> "${appPart}点击屏幕（${action.reason.ifBlank { "坐标点击" }}）"
            "long_press" -> "${appPart}长按屏幕（${action.reason.ifBlank { "坐标长按" }}）"
            "type_text" -> "${appPart}输入文本「${action.text.take(30)}」"
            "open_app" -> "打开应用 $appPart"
            else -> "${appPart}${action.kind}（${action.reason.take(40)}）"
        }.trim()
    }

    private val EXTRA_APP_LABELS = mapOf(
        "com.eg.android.AlipayGphone" to "支付宝",
        "com.unionpay" to "云闪付",
        "com.icbc" to "工商银行",
        "com.chinamworld.main" to "建设银行",
        "com.coloros.calculator" to "计算器",
        "com.android.calculator2" to "计算器",
    )
}
