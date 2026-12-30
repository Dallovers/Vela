package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveAppShieldTest {
    @Test
    fun wechatAndFinanceAppsAreProtectedFromAutomation() {
        assertTrue(SensitiveAppShield.isWeChat("com.tencent.mm"))
        assertTrue(SensitiveAppShield.isProtectedFromAutomation("com.tencent.mm"))
        assertTrue(SensitiveAppShield.isProtectedFromAutomation("com.eg.android.AlipayGphone"))
        assertTrue(SensitiveAppShield.isProtectedFromAutomation("com.unionpay"))
        assertTrue(SensitiveAppShield.isProtectedFromAutomation("com.icbc"))
        assertTrue(SensitiveAppShield.isProtectedFromAutomation("cmb.pb"))
        assertTrue(SensitiveAppShield.shouldAutoHideOverlay("com.tencent.mm"))
        assertTrue(SensitiveAppShield.isProtectedRule("微信", "com.tencent.mm"))
        assertTrue(SensitiveAppShield.isProtectedRule("支付宝 / 银行支付类", "payment"))
        assertTrue(SensitiveAppShield.ruleExplanationFor("微信", "com.tencent.mm").contains("风控"))
        assertTrue(SensitiveAppShield.blockReasonFor("com.tencent.mm").contains("保护你的微信账号"))
    }

    @Test
    fun ordinaryLearningAndUtilityAppsRemainAllowed() {
        assertFalse(SensitiveAppShield.isProtectedFromAutomation("com.chaoxing.mobile"))
        assertFalse(SensitiveAppShield.isProtectedFromAutomation("com.coloros.calculator"))
        assertFalse(SensitiveAppShield.isProtectedFromAutomation("com.android.chrome"))
        assertFalse(SensitiveAppShield.isProtectedFromAutomation("com.dallovers.phoneagent"))
        assertFalse(SensitiveAppShield.isProtectedFromAutomation(""))
    }

    @Test
    fun transientSystemAndImePackagesNeverClearWeChatProtectionLatch() {
        assertTrue(SensitiveAppShield.isTransientSystemPackage(""))
        assertTrue(SensitiveAppShield.isTransientSystemPackage("com.android.systemui"))
        assertTrue(SensitiveAppShield.isTransientSystemPackage("android"))
        assertTrue(SensitiveAppShield.isTransientSystemPackage("com.sohu.inputmethod.sogou"))
        assertTrue(SensitiveAppShield.isTransientSystemPackage("com.baidu.input_oppo"))
        assertTrue(SensitiveAppShield.isTransientSystemPackage("com.google.android.inputmethod.latin"))
        assertTrue(SensitiveAppShield.isTransientSystemPackage("com.oplus.keyboard"))
        assertFalse(SensitiveAppShield.isTransientSystemPackage("com.dallovers.phoneagent"))
        assertFalse(SensitiveAppShield.isTransientSystemPackage("com.chaoxing.mobile"))
        assertFalse(SensitiveAppShield.isTransientSystemPackage("com.tencent.mm"))
    }

    @Test
    fun protectedScreenshotFilenamesAreSkippedByWatcher() {
        assertTrue(SensitiveAppShield.isProtectedScreenshotFilename("Screenshot_2026-12-27-19-54-00-12_com.tencent.mm.jpg"))
        assertTrue(SensitiveAppShield.isProtectedScreenshotFilename("Screenshot_2026-12-27_com.eg.android.AlipayGphone.png"))
        assertTrue(SensitiveAppShield.isProtectedScreenshotFilename("微信聊天截图.png"))
        assertTrue(SensitiveAppShield.isProtectedScreenshotFilename("Screenshot_icbc_bill.jpg"))
        assertFalse(SensitiveAppShield.isProtectedScreenshotFilename("Screenshot_2026-12-27_com.chaoxing.mobile.jpg"))
        assertFalse(SensitiveAppShield.isProtectedScreenshotFilename("Screenshot_2026-12-27_com.android.chrome.png"))
        assertFalse(SensitiveAppShield.isProtectedScreenshotFilename(""))
    }

    @Test
    fun shellLaunchCommandRefusesWeChatAndFinancialApps() {
        val weChatBlocked = runCatching {
            com.dallovers.phoneagent.secondary.SecondaryShellCommandPolicy.buildLaunchCommand(2, "com.tencent.mm")
        }.isFailure
        val alipayComponentBlocked = runCatching {
            com.dallovers.phoneagent.secondary.SecondaryShellCommandPolicy.buildLaunchCommand(
                2,
                "com.example.safe",
                "com.eg.android.AlipayGphone/.AlipayLogin",
            )
        }.isFailure
        val safeAllowed = runCatching {
            com.dallovers.phoneagent.secondary.SecondaryShellCommandPolicy.buildLaunchCommand(2, "com.chaoxing.mobile")
        }.isSuccess
        assertTrue(weChatBlocked)
        assertTrue(alipayComponentBlocked)
        assertTrue(safeAllowed)
    }
}
