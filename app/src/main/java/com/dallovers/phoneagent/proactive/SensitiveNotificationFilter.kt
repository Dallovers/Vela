package com.dallovers.phoneagent.proactive

/** What should happen to an incoming notification before it enters the local history. */
enum class IngestDecision {
    RECORD,
    SKIP_SELF,
    SKIP_MUTED,
    SKIP_EMPTY,
    SKIP_SENSITIVE,
}

/**
 * Pure filter for local notification history (v0.5: all apps by default + muted list).
 *
 * Every app's notifications are eligible unless the owner muted that app. Sensitive content
 * (verification codes, bank/payment/login messages, long card numbers) never enters the
 * rolling history at all; other long digit sequences are masked before storage. Everything
 * stays on-device.
 */
object SensitiveNotificationFilter {
    private val OTP_PATTERN = Regex(
        "(验证码|校验码|动态码|安全码|验证代码|校验码|otp|verification code|one-time code)[^\\n]{0,16}?\\d{4,8}" +
            "|\\d{4,8}[^\\n]{0,10}?(验证码|校验码|动态码|安全码)",
        RegexOption.IGNORE_CASE,
    )
    private val SENSITIVE_WORDS = listOf(
        "验证码", "校验码", "动态码", "安全码", "银行", "储蓄卡", "信用卡", "账户余额", "支付验证",
        "付款", "转账", "还款", "密码", "pin码", "登录异常", "账号异常", "身份验证", "短信验证",
    )
    private val CARD_NUMBER = Regex("(?<!\\d)\\d{16,19}(?!\\d)")

    fun decide(
        packageName: String,
        title: String,
        text: String,
        mutedPackages: Set<String> = emptySet(),
    ): IngestDecision = when {
        packageName == ProactiveSignalPolicy.SELF_PACKAGE -> IngestDecision.SKIP_SELF
        packageName in mutedPackages -> IngestDecision.SKIP_MUTED
        title.isBlank() && text.isBlank() -> IngestDecision.SKIP_EMPTY
        isSensitive(title, text) -> IngestDecision.SKIP_SENSITIVE
        else -> IngestDecision.RECORD
    }

    /** True when the notification should not be stored at all (OTP / bank / payment / login). */
    fun isSensitive(title: String, text: String): Boolean {
        val merged = "$title\n$text"
        if (merged.isBlank()) return false
        if (OTP_PATTERN.containsMatchIn(merged)) return true
        return SENSITIVE_WORDS.any { merged.contains(it, ignoreCase = true) }
    }

    /** Masks 16-19 digit card/account numbers that survived [isSensitive]. */
    fun redact(text: String): String = CARD_NUMBER.replace(text) { match ->
        val digits = match.value
        digits.take(4) + " **** " + digits.takeLast(2)
    }
}
