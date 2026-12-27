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
    const val APPROVE_ONCE_OPTION = "确认，继续这一步"
    const val ALLOW_ONCE_OPTION = "只允许这一次"
    const val CANCEL_STEP_OPTION = "不做这一步"
    const val STOP_TASK_OPTION = "停止这个任务"
    const val MANUAL_DONE_OPTION = "我手动做好了，继续核对"

    private val PASSIVE_KINDS = setOf("wait", "back", "home", "scroll", "read_copied_link")

    fun evaluate(
        action: AgentAction,
        observed: ScreenObservation?,
        profile: OwnerMemoryProfile,
        onSecondary: Boolean,
        secondaryReady: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        readOnlyRecon: Boolean = false,
        reconAllowedPackages: Set<String> = emptySet(),
        runtimeConfig: RuntimeAccessConfig = GlobalAutonomyRuntime.config(),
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
        val reconSummary = if (readOnlyRecon) {
            listOf(targetLabel, action.reason).filter { it.isNotBlank() }.joinToString(" ")
        } else ""
        val request = classified.copy(
            kind = normalizedKind,
            targetApp = appLabel,
            targetPackage = targetPackage,
            onSecondary = onSecondary,
            toolName = action.kind,
            summary = if (reconSummary.isNotBlank()) "${classified.summary} $reconSummary" else classified.summary,
        )
        val baseVerdict = SafetyPolicyEvaluator.evaluate(
            profile = profile,
            action = request,
            runtime = RuntimeContext(
                nowMillis = nowMillis,
                secondaryReady = secondaryReady,
                readOnlyRecon = readOnlyRecon,
                reconAllowedPackages = reconAllowedPackages,
            ),
        )
        // Owner's four-tier app access and three-tier global autonomy adjust the base verdict.
        val verdict = if (readOnlyRecon) baseVerdict else RuntimeAccessPolicy.adjustVerdict(
            base = baseVerdict,
            request = request,
            actionKind = action.kind,
            config = runtimeConfig,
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
            prompt = "这一步被安全规则拦下了：${gate.verdict.reason}\n\n拦下的操作：${gate.actionSummary}。你可以切回主屏自己处理，或到「记忆与边界」调整这个应用的规则。",
            reason = "已经拦下了，没有点任何地方，也没有输入内容。",
            options = listOf(MANUAL_DONE_OPTION, STOP_TASK_OPTION),
        )
        gate.isHardRedLine -> UserQuestion(
            taskId = taskId,
            prompt = "需要你确认：${gate.verdict.reason}\n\n准备执行：${gate.actionSummary}\n要让它继续吗？",
            reason = "发消息、付款、删除或提交前，都需要你先确认。",
            options = listOf(APPROVE_ONCE_OPTION, CANCEL_STEP_OPTION),
        )
        else -> UserQuestion(
            taskId = taskId,
            prompt = "先跟你确认一下：${gate.verdict.reason}\n\n准备执行：${gate.actionSummary}\n可以继续吗？",
            reason = "你同意后只对这一次放行。",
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
        // Never show raw package names, tool keys or enum names in owner-facing text.
        val displayApp = if (appLabel.isBlank() || (appLabel.contains('.') && appLabel.none { it > '\u007f' })) {
            ""
        } else appLabel
        val appPart = if (displayApp.isNotBlank()) "[$displayApp] " else ""
        return when (action.kind) {
            "tap_element" -> "${appPart}点击「${targetLabel.ifBlank { action.reason.ifBlank { "界面按钮" } }}」"
            "tap" -> "${appPart}点击屏幕（${action.reason.ifBlank { "按指定位置点击" }}）"
            "long_press" -> "${appPart}长按屏幕（${action.reason.ifBlank { "按指定位置长按" }}）"
            "type_text" -> "${appPart}输入文本「${action.text.take(30)}」"
            "open_app" -> if (displayApp.isNotBlank()) "打开应用「$displayApp」" else "打开应用"
            else -> "${appPart}${humanActionVerb(action.kind)}${if (action.reason.isNotBlank()) "（${action.reason.take(40)}）" else ""}"
        }.trim()
    }

    private fun humanActionVerb(kind: String): String = when (kind) {
        "send_message" -> "发送消息"
        "payment", "pay" -> "完成付款"
        "delete_data", "delete" -> "删除内容"
        "submit_form", "submit" -> "提交表单"
        "read_file", "read_text", "read_copied_link" -> "读取内容"
        "write_text", "edit_text" -> "写入文本"
        "scroll" -> "滑动页面"
        "wait" -> "等待页面加载"
        "back" -> "返回上一页"
        "home" -> "回到主屏"
        else -> "执行这一步"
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
