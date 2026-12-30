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

    /**
     * Transient system/IME windows (status bar, notification shade, soft keyboard, volume UI)
     * that frequently fire AccessibilityEvents while the user is still inside WeChat or a banking app.
     * These must never clear the protected-foreground latch or re-show overlays over WeChat.
     */
    fun isTransientSystemPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        if (pkg.isEmpty()) return true
        if (pkg == "com.android.systemui" || pkg == "android") return true
        return pkg.contains("inputmethod") ||
            pkg.contains("keyboard") ||
            pkg.contains(".ime") ||
            pkg.endsWith("ime") ||
            pkg.contains("gboard") ||
            pkg.contains("sogou") ||
            pkg.contains("baidu.input") ||
            pkg.contains("iflytek.inputmethod")
    }

    /**
     * Detects screenshots taken inside WeChat or payment/banking apps from OEM screenshot filenames
     * (e.g. ColorOS `Screenshot_2026-12-27-19-54-00-12_com.tencent.mm.jpg`), so ScreenshotWatcher
     * never decodes, OCRs, or uploads them to remote vision APIs.
     */
    fun isProtectedScreenshotFilename(displayName: String): Boolean {
        val name = displayName.trim()
        if (name.isEmpty()) return false
        val lower = name.lowercase(Locale.ROOT)
        if (PROTECTED_PACKAGE_KEYWORDS.any { lower.contains(it) }) return true
        return lower.contains("wechat") ||
            name.contains("微信") ||
            name.contains("支付宝") ||
            name.contains("云闪付") ||
            name.contains("银行")
    }

    /** Matches a saved [com.dallovers.phoneagent.memory.AppSafetyRule] for WeChat or payment/banking apps. */
    fun isProtectedRule(appName: String, packageHint: String): Boolean {
        if (isProtectedFromAutomation(packageHint)) return true
        val hint = packageHint.trim().lowercase(Locale.ROOT)
        if (hint == "payment" || hint.contains("bank") || hint.contains("pay")) return true
        return appName.contains("微信") || appName.contains("支付宝") || appName.contains("银行") || appName.contains("支付")
    }

    /** Plain-Chinese explanation shown in app safety rules so the owner understands why it is locked. */
    fun ruleExplanationFor(appName: String, packageHint: String): String = when {
        isWeChat(packageHint) || appName.contains("微信") ->
            "微信对第三方自动点击、截屏和后台副屏风控较严，容易触发限制截屏或账号异常。为保护你的微信账号安全，这里固定不自动操控微信；消息仍会通过系统通知安静汇总（不消红点），需要回复时可以帮你写好草稿自己发。"
        else ->
            "涉及支付与银行资金安全，始终由你亲自操作，不会自动点击、截图或用后台副屏打开。"
    }

    fun blockReasonFor(packageName: String): String = when {
        isWeChat(packageName) ->
            "为保护你的微信账号不触发风控或限制截屏，不会自动操作、截图或用后台副屏打开微信；消息仍会通过系统通知安静汇总给你，需要回复时请复制草稿自己发。"
        else ->
            "涉及支付或银行资金安全，不会自动操作、截图或用后台副屏打开这个应用，请亲自处理。"
    }
}
