package com.dallovers.phoneagent.autonomy

import java.util.Locale

/**
 * Hard anti-risk-control shield protecting WeChat and payment/banking apps from
 * automated screen capture, accessibility gesture injection, virtual-display
 * execution, and floating overlay obstruction.
 *
 * Pure JVM so every rule is deterministically unit-tested.
 */
object SensitiveAppShield {
    const val WECHAT_PACKAGE = "com.tencent.mm"

    private val EXACT_PROTECTED_PACKAGES = setOf(
        WECHAT_PACKAGE,
        "com.eg.android.AlipayGphone",
        "com.unionpay",
        "com.icbc",
        "com.icbc.im",
        "com.chinamworld.main",
        "com.chinamworld.bocmbci",
        "cmb.pb",
        "com.abchina.ebank",
        "com.android.bankabc",
        "com.boc.bocsoft.mobile.bocmobile",
        "com.bankcomm.Bankcomm",
        "com.pingan.paces.ccms",
        "com.yitong.mbank.psbc",
        "com.cib.cibmb",
        "com.ecitic.bank.mobile",
        "com.spdbccc.app",
    )

    private val PROTECTED_PACKAGE_KEYWORDS = listOf(
        "tencent.mm",
        "alipay",
        "unionpay",
        "ebank",
        "mbank",
        "bankabc",
        "bankcomm",
        "bocmbci",
        "icbc",
        "cmb.pb",
        "chinamworld",
        "tenpay",
    )

    fun isWeChat(packageName: String): Boolean =
        packageName.trim().equals(WECHAT_PACKAGE, ignoreCase = true)

    fun isProtectedFromAutomation(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return false
        if (EXACT_PROTECTED_PACKAGES.any { pkg.equals(it, ignoreCase = true) }) return true
        val lower = pkg.lowercase(Locale.ROOT)
        return PROTECTED_PACKAGE_KEYWORDS.any { lower.contains(it) }
    }

    /** Floating overlays (mascot, secondary preview) should auto-hide over protected apps. */
    fun shouldAutoHideOverlay(packageName: String): Boolean = isProtectedFromAutomation(packageName)

    fun blockReasonFor(packageName: String): String = when {
        isWeChat(packageName) ->
            "为保护你的微信账号不触发风控或禁止截屏，Vela 不会自动操作、截图或用后台副屏打开微信；消息会通过系统通知安静读取，需要回复时请复制草稿自己发。"
        else ->
            "涉及支付或银行资金安全，Vela 不会自动操作、截图或用后台副屏打开这个应用，请亲自处理。"
    }
}
