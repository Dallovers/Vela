package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v13: OpenClaw phone intent, primary/secondary screen preference and shield routing. */
class OpenClawPhoneIntentRouterTest {
    private val router = OpenClawPhoneIntentRouter()

    private fun assertNaturalChinese(text: String) {
        if (text.isBlank()) return
        assertFalse("文案含英文枚举/包名：$text", Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b|com\.[A-Za-z0-9_.]+""").containsMatchIn(text))
        assertFalse("文案含公文词：$text", Regex("""(性质|起因|背景|结论)：""").containsMatchIn(text))
        assertTrue("文案过长：$text", text.length <= 40)
    }

    @Test
    fun pureChatHasNoActionAndNoConfirmation() {
        val r = router.parse("帮我解释一下保研加分规则", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.CHAT_ONLY, r.intent)
        assertFalse(r.canExecuteNow)
        assertFalse(r.mustDeferUntilExitWeChat)
        assertEquals("", r.confirmation)
    }

    @Test
    fun phoneActionDefaultsToSecondaryAndCanExecute() {
        val r = router.parse("帮我打开学习通看一下高数作业", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, r.intent)
        assertEquals(OpenClawScreenPreference.SECONDARY, r.screenPreference)
        assertTrue(r.canExecuteNow)
        assertTrue(r.confirmation.contains("后台"))
        assertEquals("学习通", r.targetApp)
        assertNaturalChinese(r.confirmation)
    }

    @Test
    fun primaryScreenKeywordRoutesToPrimary() {
        val r = router.parse("直接在主屏帮我打开日历加个提醒", weChatInForeground = false, secondaryReady = false)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, r.intent)
        assertEquals(OpenClawScreenPreference.PRIMARY, r.screenPreference)
        assertTrue(r.canExecuteNow)
        assertTrue(r.confirmation.contains("主屏"))
        assertNaturalChinese(r.confirmation)
    }

    @Test
    fun secondaryUnavailableBlocksExecutionWithHint() {
        val r = router.parse("帮我打开教务查一下课表", weChatInForeground = false, secondaryReady = false)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, r.intent)
        assertEquals(OpenClawScreenPreference.SECONDARY, r.screenPreference)
        assertFalse(r.canExecuteNow)
        assertTrue(r.confirmation.contains("副屏"))
        assertNaturalChinese(r.confirmation)
    }

    @Test
    fun weChatInForegroundDefersPhoneAction() {
        val r = router.parse("帮我打开学习通交作业", weChatInForeground = true, secondaryReady = true)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, r.intent)
        assertTrue(r.mustDeferUntilExitWeChat)
        assertFalse(r.canExecuteNow)
        assertTrue(r.confirmation.contains("退出"))
        assertNaturalChinese(r.confirmation)
    }

    @Test
    fun weChatInForegroundAlsoFlagsPureChat() {
        val r = router.parse("帮我总结一下这段话", weChatInForeground = true, secondaryReady = true)
        assertEquals(OpenClawIntent.CHAT_ONLY, r.intent)
        assertTrue(r.mustDeferUntilExitWeChat)
        assertFalse(r.canExecuteNow)
        assertNaturalChinese(r.confirmation)
    }

    @Test
    fun weChatPhoneActionIsAlwaysBlockedByShield() {
        val r = router.parse("帮我打开微信回复消息", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.BLOCKED_BY_SHIELD, r.intent)
        assertFalse(r.canExecuteNow)
        assertEquals("微信", r.targetApp)
        assertTrue(r.blockedReason.contains("微信"))
        assertNaturalChinese(r.blockedReason)
    }

    @Test
    fun financePhoneActionIsAlwaysBlockedByShield() {
        listOf("帮我打开支付宝转账", "用银行应用付款", "去云闪付支付").forEach { msg ->
            val r = router.parse(msg, weChatInForeground = false, secondaryReady = true)
            assertEquals("$msg 应被护盾拦截", OpenClawIntent.BLOCKED_BY_SHIELD, r.intent)
            assertFalse(r.canExecuteNow)
            assertTrue(r.blockedReason.contains("钱"))
            assertNaturalChinese(r.blockedReason)
        }
    }

    @Test
    fun shieldBlockStillHoldsAfterExitingWeChatAndFlagsDefer() {
        val r = router.parse("打开微信发一条消息", weChatInForeground = true, secondaryReady = true)
        assertEquals(OpenClawIntent.BLOCKED_BY_SHIELD, r.intent)
        assertTrue(r.mustDeferUntilExitWeChat)
        assertFalse(r.canExecuteNow)
        val afterExit = router.parse("打开微信发一条消息", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.BLOCKED_BY_SHIELD, afterExit.intent)
        assertFalse(afterExit.mustDeferUntilExitWeChat)
        assertFalse(afterExit.canExecuteNow)
    }

    @Test
    fun mentioningWeChatInPureQuestionIsNotBlocked() {
        val r = router.parse("微信这个转发文件的功能怎么用", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.CHAT_ONLY, r.intent)
        assertFalse(r.canExecuteNow)
        assertEquals("", r.blockedReason)
    }
}
