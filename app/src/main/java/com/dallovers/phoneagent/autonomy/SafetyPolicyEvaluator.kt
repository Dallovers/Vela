package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Parses the user-editable quiet-hours string, e.g. "23:00 - 07:30".
 * Accepts '-' '–' '—' '~' '至' as separator. Invalid input means "no quiet hours":
 * silently disabling a malformed rule is safer than silencing the owner forever.
 */
internal object QuietHours {
    private val PATTERN = Regex("""^\s*(\d{1,2}):(\d{2})\s*[-–—~至]\s*(\d{1,2}):(\d{2})\s*$""")

    private data class Window(val startMinutes: Int, val endMinutes: Int) {
        fun contains(minuteOfDay: Int): Boolean =
            if (startMinutes == endMinutes) true
            else if (startMinutes < endMinutes) minuteOfDay in startMinutes until endMinutes
            else minuteOfDay >= startMinutes || minuteOfDay < endMinutes
    }

    private fun parse(value: String): Window? {
        val match = PATTERN.matchEntire(value) ?: return null
        val startHour = match.groupValues[1].toIntOrNull() ?: return null
        val startMinute = match.groupValues[2].toIntOrNull() ?: return null
        val endHour = match.groupValues[3].toIntOrNull() ?: return null
        val endMinute = match.groupValues[4].toIntOrNull() ?: return null
        if (startHour !in 0..23 || endHour !in 0..23 || startMinute !in 0..59 || endMinute !in 0..59) return null
        return Window(startHour * 60 + startMinute, endHour * 60 + endMinute)
    }

    fun contains(quietHours: String, timestampMillis: Long): Boolean {
        val window = parse(quietHours) ?: return false
        val calendar = Calendar.getInstance(Locale.getDefault()).apply { timeInMillis = timestampMillis }
        val minute = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        return window.contains(minute)
    }
}

/**
 * Execution-time safety gate owned by Member C.
 * Called by Member A before any gesture, and by Member D before an approved proposal
 * is handed to the executor. This class has no Android dependency: all JVM tests run.
 */
object SafetyPolicyEvaluator {
    private const val RULE_HIGH_RISK = "hard_red_line"
    private const val RULE_APP_BLOCK = "app_rule_block"
    private const val RULE_APP_ASK = "app_rule_ask"
    private const val RULE_WHITELIST = "whitelist_secondary_only"
    private const val RULE_ALWAYS_ASK = "always_ask"
    private const val RULE_UNKNOWN_APP = "unknown_app"
    private const val RULE_PRIVACY_FILE = "privacy_file"
    private const val RULE_FILE_DELETE = "file_delete"
    private const val RULE_PHONE_WRITE = "phone_write"
    private const val RULE_WORKSPACE_CREATE = "workspace_create"
    private const val RULE_READ_ONLY_RECON = "read_only_recon"

    private val SENSITIVE_PATH_TOKENS = listOf(
        "密码", "password", "身份证", "银行卡", "密钥", "secret", ".env",
        "keystore", "私密", "账单明细", "idcard", "private_key", "credentials",
    )

    fun evaluate(
        profile: OwnerMemoryProfile,
        action: ActionRequest,
        runtime: RuntimeContext = RuntimeContext(),
    ): SafetyVerdict {
        // Hard read-only recon sandbox wins over every other rule: no confirmation
        // dialog, no exception, no write of any kind while background recon runs.
        if (runtime.readOnlyRecon) return evaluateReadOnlyRecon(action, runtime)

        val rule = findAppRule(profile.appRules, action)
        // 0. Explicit BLOCK_AUTO is stricter than REQUIRE_CONFIRM and cannot be bypassed.
        if (rule?.policy == AppRulePolicy.BLOCK_AUTO) {
            val reason = if (SensitiveAppShield.isProtectedRule(rule.appName, rule.packageHint) ||
                SensitiveAppShield.isProtectedFromAutomation(action.targetPackage)
            ) {
                val hint = action.targetPackage.ifBlank { rule.packageHint }
                if (rule.appName.contains("微信") && hint.isBlank()) {
                    SensitiveAppShield.blockReasonFor(SensitiveAppShield.WECHAT_PACKAGE)
                } else {
                    SensitiveAppShield.blockReasonFor(hint)
                }
            } else {
                "${rule.appName}被设为不允许自动操作"
            }
            return SafetyVerdict(
                Verdict.BLOCK,
                reason,
                RULE_APP_BLOCK,
            )
        }

        // 1. Hard red lines: no mode, whitelist or quiet hour can waive these.
        if (action.kind in ActionKind.HIGH_RISK) {
            return SafetyVerdict(
                Verdict.REQUIRE_CONFIRM,
                "${humanAction(action.kind)}这一步很重要，无论哪种模式都要先请你确认",
                RULE_HIGH_RISK,
            )
        }

        if (rule?.policy == AppRulePolicy.ASK_BEFORE_ACTION) {
            return SafetyVerdict(
                Verdict.REQUIRE_CONFIRM,
                "你给${rule.appName}设的是「操作前先问我」",
                RULE_APP_ASK,
            )
        }

        when (profile.approvalMode) {
            ApprovalPolicyMode.ALWAYS_ASK -> return SafetyVerdict(
                Verdict.REQUIRE_CONFIRM,
                "你设置的是「每次操作前都问我」",
                RULE_ALWAYS_ASK,
            )
            ApprovalPolicyMode.WHITELIST_SECONDARY_ONLY -> {
                if (rule?.policy != AppRulePolicy.ALLOW_SECONDARY) {
                    return SafetyVerdict(
                        Verdict.REQUIRE_CONFIRM,
                        "只有你允许的应用才能悄悄帮你办，当前应用不在名单里",
                        RULE_UNKNOWN_APP,
                    )
                }
                if (!runtime.secondaryReady || !action.onSecondary) {
                    return SafetyVerdict(
                        Verdict.REQUIRE_CONFIRM,
                        "当前模式只在后台副屏悄悄执行，但副屏还没就绪或这次不在副屏",
                        RULE_WHITELIST,
                    )
                }
            }
            ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK -> Unit
        }

        return SafetyVerdict(Verdict.ALLOW, "已通过安全检查")
    }

    /**
     * Hard lock for background read-only recon (v7). Runs before every other rule:
     * returns BLOCK directly (never REQUIRE_CONFIRM) for any write, text entry,
     * dangerous button label, or out-of-whitelist app. Only whitelisted browsing
     * and passive gestures are allowed, and only silently.
     */
    private fun evaluateReadOnlyRecon(action: ActionRequest, runtime: RuntimeContext): SafetyVerdict {
        val text = buildString {
            append(action.summary).append(' ')
            append(action.targetApp).append(' ')
            append(action.toolName)
        }
        val lowerTool = action.toolName.lowercase(Locale.getDefault())
        val whitelist = runtime.reconAllowedPackages
        val inWhitelist = action.targetPackage.trim().let { pkg ->
            pkg.isNotEmpty() && whitelist.any { pkg.equals(it, ignoreCase = true) || pkg.contains(it, ignoreCase = true) }
        }
        val blockedWrite = action.kind in ActionKind.HIGH_RISK ||
            RECON_DANGEROUS_WORDS.any { text.contains(it, ignoreCase = true) } ||
            RECON_INPUT_TOOLS.any { lowerTool.contains(it) }
        if (blockedWrite) {
            return SafetyVerdict(
                Verdict.BLOCK,
                "后台先看一眼时不能输入文字，也不能发送、提交、付款或删除",
                RULE_READ_ONLY_RECON,
            )
        }
        if (whitelist.isNotEmpty() && action.targetPackage.isNotBlank() && !inWhitelist) {
            return SafetyVerdict(
                Verdict.BLOCK,
                "后台先看一眼时只能打开你允许的应用",
                RULE_READ_ONLY_RECON,
            )
        }
        val isBrowsing = when (action.kind) {
            ActionKind.OPEN_APP, ActionKind.READ_CONTENT -> inWhitelist
            ActionKind.OTHER -> lowerTool.isEmpty() || lowerTool in RECON_BROWSE_TOOLS
            else -> false
        }
        return if (isBrowsing) {
            SafetyVerdict(Verdict.ALLOW_SILENT, "后台先看一眼，只看不改任何内容", RULE_READ_ONLY_RECON)
        } else {
            SafetyVerdict(
                Verdict.BLOCK,
                "后台先看一眼时只看不改，这一步会改动内容，已直接拦下",
                RULE_READ_ONLY_RECON,
            )
        }
    }

    /**
     * Disturbance budget: quiet hours or fullscreen media/video silently archives
     * non-urgent proposals. Urgent items are never silenced.
     */
    fun decideDisturbance(
        profile: OwnerMemoryProfile,
        urgent: Boolean,
        runtime: RuntimeContext = RuntimeContext(),
    ): DisturbanceDecision {
        if (urgent) return DisturbanceDecision.NORMAL
        val quiet = QuietHours.contains(profile.quietHours, runtime.nowMillis)
        val fullscreen = profile.quietDuringFullscreen && runtime.fullscreenMedia
        return if (quiet || fullscreen) DisturbanceDecision.SILENT_ARCHIVE else DisturbanceDecision.NORMAL
    }

    /**
     * Privacy gate for read_file / write_text / edit_text tools (v3).
     *
     * Rules, in priority order:
     *  - Sensitive paths (密码 / password / 身份证 / 银行卡 / 密钥 / secret / .env /
     *    keystore / 私密 / 账单明细 ...) require confirmation even for READ, so
     *    private content is never silently streamed to an online model.
     *  - DELETE is always BLOCK.
     *  - phone/ shared storage MODIFY / CREATE always require confirmation.
     *  - workspace/ CREATE follows ApprovalPolicyMode (ALWAYS_ASK confirm;
     *    AUTO_SAFE allowed but still logged by the caller).
     *  - Everything else: READ allowed, workspace MODIFY allowed in AUTO_SAFE.
     */
    fun evaluateFileAccess(
        path: String,
        operation: FileOperation,
        profile: OwnerMemoryProfile,
    ): SafetyVerdict {
        val lower = path.trim().lowercase(Locale.getDefault())
        // DELETE is the strongest rule: always BLOCK, even for sensitive paths.
        if (operation == FileOperation.DELETE) {
            return SafetyVerdict(Verdict.BLOCK, "删除文件不会自动执行", RULE_FILE_DELETE)
        }
        if (SENSITIVE_PATH_TOKENS.any { lower.contains(it) }) {
            return SafetyVerdict(
                Verdict.REQUIRE_CONFIRM,
                "涉及密码、证件或密钥的文件，就算只是看一下也要先问你，免得隐私被发给在线模型",
                RULE_PRIVACY_FILE,
            )
        }
        val inPhone = lower.startsWith("phone/") || lower.contains("/phone/")
        if (inPhone && (operation == FileOperation.MODIFY || operation == FileOperation.CREATE)) {
            return SafetyVerdict(
                Verdict.REQUIRE_CONFIRM,
                "写入手机里的文件前，必须先问你",
                RULE_PHONE_WRITE,
            )
        }
        val inWorkspace = lower.startsWith("workspace/") || lower.contains("/workspace/") ||
            !inPhone
        if (operation == FileOperation.CREATE && inWorkspace) {
            return when (profile.approvalMode) {
                ApprovalPolicyMode.ALWAYS_ASK -> SafetyVerdict(
                    Verdict.REQUIRE_CONFIRM, "你设置的是「每次操作前都问我」（新建文件）", RULE_ALWAYS_ASK,
                )
                else -> SafetyVerdict(Verdict.ALLOW, "新建文件已放行（请保留记录）", RULE_WORKSPACE_CREATE)
            }
        }
        if (operation == FileOperation.MODIFY && profile.approvalMode == ApprovalPolicyMode.ALWAYS_ASK) {
            return SafetyVerdict(Verdict.REQUIRE_CONFIRM, "你设置的是「每次操作前都问我」（修改文件）", RULE_ALWAYS_ASK)
        }
        return SafetyVerdict(Verdict.ALLOW, "文件访问已通过安全检查")
    }

    /**
     * One-line adapter for Member A: turn a tool call into an ActionRequest before
     * executing it. Scans the tool name + args JSON text for high-risk UI words so
     * that tapping "发送 / 支付 / 确认付款 / 删除 / 提交作业" is never auto-run.
     * Text matching is intentionally broad — a false "ask" is cheaper than a real loss.
     */
    fun classifyActionFromTool(
        toolName: String,
        argsJson: String,
        currentApp: String = "",
    ): ActionRequest {
        val lowerTool = toolName.trim().lowercase(Locale.getDefault())
        val text = runCatching {
            val obj = JSONObject(argsJson)
            buildString {
                obj.keys().forEach { key -> append(obj.opt(key)?.toString() ?: "").append(' ') }
            }
        }.getOrDefault(argsJson) + " " + argsJson

        val kind = when {
            HIGH_RISK_TOOLS.any { lowerTool.contains(it) } -> highRiskKind(lowerTool, text)
            text.containsAny(PAY_WORDS) -> ActionKind.PAYMENT
            text.containsAny(SEND_WORDS) -> ActionKind.SEND_MESSAGE
            text.containsAny(DELETE_WORDS) -> ActionKind.DELETE_DATA
            text.containsAny(SUBMIT_WORDS) -> ActionKind.SUBMIT_FORM
            lowerTool.contains("open_app") || text.containsAny(OPEN_WORDS) -> ActionKind.OPEN_APP
            lowerTool.contains("read") || text.containsAny(READ_WORDS) -> ActionKind.READ_CONTENT
            else -> ActionKind.OTHER
        }

        val packageHint = runCatching {
            JSONObject(argsJson).optString("packageName").ifBlank {
                JSONObject(argsJson).optString("targetPackage")
            }
        }.getOrDefault("")

        return ActionRequest(
            kind = kind,
            targetApp = currentApp,
            targetPackage = packageHint,
            summary = humanAction(kind),
            onSecondary = text.contains("secondary", ignoreCase = true),
            toolName = lowerTool,
        )
    }

    /** Owner-facing wording only: never leak enum names, wire names or internal keys. */
    fun humanAction(kind: ActionKind): String = when (kind) {
        ActionKind.SEND_MESSAGE -> "对外发送消息"
        ActionKind.PAYMENT -> "付款或转账"
        ActionKind.DELETE_DATA -> "删除内容"
        ActionKind.SUBMIT_FORM -> "提交表单或作业"
        ActionKind.OPEN_APP -> "打开应用"
        ActionKind.READ_CONTENT -> "读取内容"
        ActionKind.OTHER -> "执行这一步操作"
    }

    private fun highRiskKind(tool: String, text: String): ActionKind = when {
        text.containsAny(PAY_WORDS) || tool.contains("pay") -> ActionKind.PAYMENT
        text.containsAny(SEND_WORDS) || tool.contains("send") -> ActionKind.SEND_MESSAGE
        text.containsAny(DELETE_WORDS) || tool.contains("delete") -> ActionKind.DELETE_DATA
        text.containsAny(SUBMIT_WORDS) || tool.contains("submit") -> ActionKind.SUBMIT_FORM
        else -> ActionKind.OTHER
    }

    private fun String.containsAny(words: List<String>): Boolean =
        words.any { contains(it, ignoreCase = true) }

    private val HIGH_RISK_TOOLS = listOf("send", "pay", "delete", "submit", "confirm", "transfer")
    private val PAY_WORDS = listOf("支付", "付款", "确认付款", "转账", "收款", "pay", "checkout", "确认订单")
    private val SEND_WORDS = listOf("发送", "发消息", "发出", "send", "提交聊天")
    private val DELETE_WORDS = listOf("删除", "移除", "清空", "delete", "remove", "卸载")
    private val SUBMIT_WORDS = listOf("提交", "提交作业", "交作业", "submit", "确认提交")
    private val OPEN_WORDS = listOf("打开应用", "启动应用", "open app")
    private val READ_WORDS = listOf("读取内容", "读短信", "read content")

    private val RECON_DANGEROUS_WORDS = listOf(
        "发送", "发消息", "发出", "提交", "交卷", "交作业", "确认提交",
        "确认支付", "立即下单", "下单", "支付", "付款", "转账", "收款",
        "删除", "清空", "移除", "卸载", "退出登录", "注销", "修改密码",
        "改密码", "同意授权", "确认授权", "授权登录", "发布", "拨打电话",
        "呼叫", "输入", "填写", "键入", "写入", "编辑文本",
    )
    private val RECON_INPUT_TOOLS = listOf(
        "type_text", "input_text", "write_text", "edit_text", "fill_", "type", "input",
        "write", "edit", "send", "submit", "pay", "delete", "confirm", "transfer",
    )
    private val RECON_BROWSE_TOOLS = setOf(
        "open_app", "read_content", "tap", "tap_element", "long_press", "scroll",
        "swipe", "back", "home", "wait", "read_screen", "read_copied_link",
        "screenshot", "observe",
    )

    /** App-name / package-hint matching. Unknown apps match no rule. */
    private fun findAppRule(rules: List<AppSafetyRule>, action: ActionRequest): AppSafetyRule? {
        val targetApp = action.targetApp.trim()
        val targetPackage = action.targetPackage.trim()
        if (targetApp.isEmpty() && targetPackage.isEmpty()) return null

        return rules.firstOrNull { rule ->
            val hint = rule.packageHint.trim()
            when {
                hint.equals("payment", ignoreCase = true) ->
                    action.kind == ActionKind.PAYMENT ||
                        targetPackage.contains("pay", true) ||
                        targetPackage.contains("alipay", true) ||
                        targetApp.contains("支付", true) ||
                        targetApp.contains("银行", true)
                hint.isNotEmpty() ->
                    targetPackage.equals(hint, ignoreCase = true) ||
                        targetPackage.contains(hint, ignoreCase = true) ||
                        (targetApp.isNotBlank() && targetApp.contains(rule.appName, ignoreCase = true) && hint.contains("payment").not())
                else -> targetApp.equals(rule.appName, ignoreCase = true) ||
                    targetApp.contains(rule.appName, ignoreCase = true)
            }
        }
    }
}
