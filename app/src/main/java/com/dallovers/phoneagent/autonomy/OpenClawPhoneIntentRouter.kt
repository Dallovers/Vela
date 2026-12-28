package com.dallovers.phoneagent.autonomy

/** What an OpenClaw inbound message is asking Vela to do on the phone. */
enum class OpenClawIntent {
    CHAT_ONLY,
    EXECUTE_PHONE,
    BLOCKED_BY_SHIELD,
}

/** Which screen the owner wants the action to run on. */
enum class OpenClawScreenPreference {
    PRIMARY,
    SECONDARY,
}

data class OpenClawPhoneRouteDecision(
    val intent: OpenClawIntent,
    val screenPreference: OpenClawScreenPreference = OpenClawScreenPreference.SECONDARY,
    val canExecuteNow: Boolean = false,
    val mustDeferUntilExitWeChat: Boolean = false,
    val confirmation: String = "",
    val blockedReason: String = "",
    val targetApp: String = "",
)

/**
 * Pure-JVM intent and screen router for OpenClaw phone tasks.
 * Never relaxes [SensitiveAppShield]: WeChat and finance are hard-blocked for
 * automated screen actions, and any message received while WeChat is in the
 * foreground is deferred until the owner exits WeChat.
 */
class OpenClawPhoneIntentRouter {
    fun parse(
        message: String,
        weChatInForeground: Boolean,
        secondaryReady: Boolean,
    ): OpenClawPhoneRouteDecision {
        val text = message.trim()
        val screen = if (PRIMARY_HINTS.any { text.contains(it, ignoreCase = true) }) {
            OpenClawScreenPreference.PRIMARY
        } else {
            OpenClawScreenPreference.SECONDARY
        }
        val shield = detectShieldedTarget(text)
        val wantsAction = hasPhoneAction(text) && !isPureQuestion(text)

        if (shield != null && wantsAction) {
            return OpenClawPhoneRouteDecision(
                intent = OpenClawIntent.BLOCKED_BY_SHIELD,
                screenPreference = screen,
                canExecuteNow = false,
                mustDeferUntilExitWeChat = weChatInForeground,
                confirmation = shieldConfirmation(shield),
                blockedReason = shieldConfirmation(shield),
                targetApp = shield,
            )
        }

        val intent = if (wantsAction) OpenClawIntent.EXECUTE_PHONE else OpenClawIntent.CHAT_ONLY
        val defer = weChatInForeground
        val secondaryMissing = intent == OpenClawIntent.EXECUTE_PHONE &&
            screen == OpenClawScreenPreference.SECONDARY && !secondaryReady
        val canExecute = intent == OpenClawIntent.EXECUTE_PHONE && !defer && !secondaryMissing

        val confirmation = when {
            defer -> if (intent == OpenClawIntent.CHAT_ONLY) {
                "你现在在微信里，我先陪你聊，退出微信后再帮你动手。"
            } else {
                "你现在在微信里，我先不碰屏幕，等你退出再帮你办。"
            }
            secondaryMissing -> "后台副屏还没连上，先等一下或改在主屏做。"
            intent == OpenClawIntent.EXECUTE_PHONE -> if (screen == OpenClawScreenPreference.PRIMARY) {
                "这就帮你在主屏处理。"
            } else {
                "这就帮你在后台处理。"
            }
            else -> ""
        }
        return OpenClawPhoneRouteDecision(
            intent = intent,
            screenPreference = screen,
            canExecuteNow = canExecute,
            mustDeferUntilExitWeChat = defer,
            confirmation = confirmation,
            targetApp = detectFriendlyApp(text),
        )
    }

    private fun detectShieldedTarget(text: String): String? {
        if (WECHAT_HINTS.any { text.contains(it, ignoreCase = true) } &&
            SensitiveAppShield.isProtectedFromAutomation(SensitiveAppShield.WECHAT_PACKAGE)
        ) {
            return "微信"
        }
        if (FINANCE_HINTS.any { text.contains(it, ignoreCase = true) } &&
            SensitiveAppShield.isProtectedFromAutomation("com.eg.android.AlipayGphone")
        ) {
            return "金融应用"
        }
        return null
    }

    private fun shieldConfirmation(target: String): String =
        if (target == "微信") {
            "微信不能自动操作，可以帮你写好内容自己发。"
        } else {
            "涉及钱的应用，需要你自己操作。"
        }

    private fun isPureQuestion(text: String): Boolean =
        QUESTION_HINTS.any { text.contains(it, ignoreCase = true) } &&
            STRONG_ACTION_VERBS.none { text.contains(it, ignoreCase = true) }

    private fun hasPhoneAction(text: String): Boolean =
        ACTION_VERBS.any { text.contains(it, ignoreCase = true) } ||
            ACTION_PATTERNS.any { it.containsMatchIn(text) }

    private fun detectFriendlyApp(text: String): String =
        APP_NAMES.firstOrNull { text.contains(it, ignoreCase = true) }.orEmpty()

    private companion object {
        val PRIMARY_HINTS = listOf("主屏", "主界面", "直接在手机上", "本机屏幕", "不用后台")
        val WECHAT_HINTS = listOf("微信", "wechat", "com.tencent.mm")
        val FINANCE_HINTS = listOf(
            "支付宝", "云闪付", "银行", "转账", "付款", "支付", "信用卡", "银行卡",
            "alipay", "unionpay", "bank", "payment", "cmb", "icbc", "ccb",
        )
        val ACTION_VERBS = listOf(
            "打开", "启动", "点开", "切到", "进入", "截屏", "截图", "发送", "发消息",
            "回复", "填写", "提交", "下单", "付款", "支付", "转账", "设置", "关闭", "开启",
            "删除", "清空", "整理", "盯着", "留意", "拨", "打电话", "录屏", "读一下",
            "翻一下", "看一下", "查一下", "帮我办", "帮我做", "帮我点", "替我",
        )
        val QUESTION_HINTS = listOf("怎么用", "什么意思", "解释一下", "翻译一下", "总结一下", "为什么", "是什么", "帮我想", "起草")
        val STRONG_ACTION_VERBS = listOf("打开", "点开", "启动", "发送", "发消息", "截屏", "截图", "转账", "付款", "支付", "删除", "清空", "提交", "下单", "拨")
        val ACTION_PATTERNS = listOf(
            Regex("""(?:在|到|去)(?:学习通|教务|日历|短信|邮箱|备忘录|设置|浏览器|淘宝|美团|微信|支付宝|云闪付|银行|应用)"""),
            Regex("""(?:打开|点开|发给|发到|写到|存到|加到)\S+"""),
        )
        val APP_NAMES = listOf(
            "微信", "支付宝", "云闪付", "银行", "学习通", "教务", "日历", "短信",
            "邮箱", "备忘录", "浏览器", "地图", "淘宝", "美团", "设置",
        )
    }
}
