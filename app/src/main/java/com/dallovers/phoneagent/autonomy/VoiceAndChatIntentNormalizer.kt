package com.dallovers.phoneagent.autonomy

/** Zero-token quick action inferred from spoken or typed owner input. */
enum class VoiceQuickAction {
    NONE,
    SET_REMINDER,
    CHECK_SCHEDULE,
    OPEN_APP,
}

data class NormalizedUtterance(
    val cleanedText: String,
    val corrections: List<String> = emptyList(),
    val preferredChannel: OpenClawScreenPreference? = null,
    val quickAction: VoiceQuickAction = VoiceQuickAction.NONE,
    val shieldedReason: String = "",
)

/**
 * 0-Token ASR slip correction, channel intent extraction and safety pre-check
 * before any model call. Reads [SensitiveAppShield] without modifying it.
 */
class VoiceAndChatIntentNormalizer {
    fun normalize(rawText: String): NormalizedUtterance {
        var text = rawText.trim().replace(WHITESPACE_REGEX, " ")
        val corrections = mutableListOf<String>()
        ASR_CORRECTIONS.forEach { (wrong, right) ->
            if (text.contains(wrong, ignoreCase = true)) {
                text = text.replace(wrong, right)
                corrections.add("$wrong → $right")
            }
        }
        var previous: String
        do {
            previous = text
            text = FILLER_PREFIX_REGEX.replace(text, "").trimStart('，', ',', '。', ' ', '、', '：', ':')
        } while (text != previous)

        val channel = detectChannel(text)
        val quickAction = detectQuickAction(text)
        val shieldedReason = detectShieldedReason(text)
        return NormalizedUtterance(
            cleanedText = text,
            corrections = corrections,
            preferredChannel = channel,
            quickAction = if (shieldedReason.isNotBlank()) VoiceQuickAction.NONE else quickAction,
            shieldedReason = shieldedReason,
        )
    }

    private fun detectChannel(text: String): OpenClawScreenPreference? {
        if (NEGATIVE_SECONDARY_HINTS.any { text.contains(it) }) return OpenClawScreenPreference.PRIMARY
        if (NEGATIVE_PRIMARY_HINTS.any { text.contains(it) }) return OpenClawScreenPreference.SECONDARY
        val primary = PRIMARY_HINTS.any { text.contains(it) }
        val secondary = SECONDARY_HINTS.any { text.contains(it) }
        return when {
            primary && !secondary -> OpenClawScreenPreference.PRIMARY
            secondary && !primary -> OpenClawScreenPreference.SECONDARY
            primary && secondary -> lastHintWins(text, PRIMARY_HINTS, SECONDARY_HINTS)
            else -> null
        }
    }

    private fun lastHintWins(
        text: String,
        primary: List<String>,
        secondary: List<String>,
    ): OpenClawScreenPreference {
        val lastPrimary = primary.mapNotNull { text.lastIndexOf(it).takeIf { idx -> idx >= 0 } }.maxOrNull()
        val lastSecondary = secondary.mapNotNull { text.lastIndexOf(it).takeIf { idx -> idx >= 0 } }.maxOrNull()
        return if ((lastSecondary ?: -1) > (lastPrimary ?: -1)) {
            OpenClawScreenPreference.SECONDARY
        } else {
            OpenClawScreenPreference.PRIMARY
        }
    }

    private fun detectQuickAction(text: String): VoiceQuickAction = when {
        REMINDER_HINTS.any { text.contains(it) } -> VoiceQuickAction.SET_REMINDER
        SCHEDULE_HINTS.any { text.contains(it) } -> VoiceQuickAction.CHECK_SCHEDULE
        OPEN_APP_PATTERN.containsMatchIn(text) -> VoiceQuickAction.OPEN_APP
        else -> VoiceQuickAction.NONE
    }

    private fun detectShieldedReason(text: String): String {
        if (isPureQuestion(text)) return ""
        val weChatProtected = SensitiveAppShield.isProtectedFromAutomation(SensitiveAppShield.WECHAT_PACKAGE)
        val financeProtected = SensitiveAppShield.isProtectedFromAutomation("com.eg.android.AlipayGphone")
        if (financeProtected && FINANCE_ACTION_PATTERNS.any { it.containsMatchIn(text) }) {
            return "涉及钱的应用，需要你自己操作。"
        }
        if (weChatProtected && WECHAT_ACTION_PATTERNS.any { it.containsMatchIn(text) }) {
            return "微信不能自动操作，可以帮你写好内容自己发。"
        }
        return ""
    }

    private fun isPureQuestion(text: String): Boolean =
        QUESTION_HINTS.any { text.contains(it) } &&
            STRONG_ACTION_HINTS.none { text.contains(it) }

    private companion object {
        val WHITESPACE_REGEX = Regex("""\s+""")
        val FILLER_PREFIX_REGEX = Regex("""^(?:嗯|那个|就是说|就是|然后|额|呃|啊)(?=[，,。、：:\s]|$)""")

        val ASR_CORRECTIONS = listOf(
            "学习同" to "学习通",
            "学些通" to "学习通",
            "副品" to "副屏",
            "付屏" to "副屏",
            "美团外买" to "美团外卖",
            "小红舒" to "小红书",
            "奶拢" to "奶龙",
        )

        val PRIMARY_HINTS = listOf("主屏", "直接在屏幕上", "本机屏幕", "在手机上弄")
        val SECONDARY_HINTS = listOf("副屏", "后台帮我看", "后台帮我", "别打扰我", "悄悄帮我")
        val NEGATIVE_SECONDARY_HINTS = listOf("别用副屏", "不用副屏", "不要副屏", "不走副屏")
        val NEGATIVE_PRIMARY_HINTS = listOf("别用主屏", "不用主屏", "不要主屏", "别在主屏")

        val REMINDER_HINTS = listOf("提醒我", "记个提醒", "定个提醒", "设个提醒", "定个闹钟", "记一下")
        val SCHEDULE_HINTS = listOf("今天安排", "今天有什么事", "明天安排", "日程", "有什么待办", "几点截止")
        val OPEN_APP_PATTERN = Regex("""(?:打开|点开|启动|切到)\s*(?!微信|支付宝|云闪付|银行)[A-Za-z0-9\u4e00-\u9fa5]{2,12}""")

        val QUESTION_HINTS = listOf("怎么用", "什么意思", "解释一下", "是什么", "为什么", "能不能", "安全吗")
        val STRONG_ACTION_HINTS = listOf("打开", "点开", "回复", "发消息", "转账", "付款", "支付", "删除", "清空")

        val WECHAT_ACTION_PATTERNS = listOf(
            Regex("""(?:打开|点开|进入|切到|登录|操作|回复|发消息|自动发|转发|消红点)[^\s，。；;]{0,8}微信"""),
            Regex("""微信[^\s，。；;]{0,8}(?:发消息|回消息|回复|转账|付款|消红点|自动操作)"""),
        )
        val FINANCE_ACTION_PATTERNS = listOf(
            Regex("""(?:支付宝|云闪付|银行|银行卡|信用卡|微信)[^\s，。；;]{0,8}(?:转账|付款|支付|付钱|打钱|扣款)"""),
            Regex("""(?:转账|付款|支付|付钱)[^\s，。；;]{0,8}(?:支付宝|云闪付|银行|银行卡|信用卡|微信)"""),
        )
    }
}
