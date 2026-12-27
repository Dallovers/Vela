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
}
