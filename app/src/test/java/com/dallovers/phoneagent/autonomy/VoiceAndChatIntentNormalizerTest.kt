package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v14: 0-Token ASR correction, channel intent and shield pre-check. */
class VoiceAndChatIntentNormalizerTest {
    private val normalizer = VoiceAndChatIntentNormalizer()

    @Test
    fun correctsCommonAsrSlips() {
        val r = normalizer.normalize("学些通和奶拢，用副品看一下美团外买和小红舒")
        assertEquals("学习通和奶龙，用副屏看一下美团外卖和小红书", r.cleanedText)
        assertEquals(5, r.corrections.size)
        assertTrue(r.corrections.contains("副品 → 副屏"))
        assertTrue(r.corrections.contains("奶拢 → 奶龙"))
    }

    @Test
    fun stripsFillerPrefixes() {
        val r = normalizer.normalize("嗯，那个，就是说，提醒我明天下午三点交表")
        assertEquals("提醒我明天下午三点交表", r.cleanedText)
        assertTrue(r.corrections.isEmpty())
    }

    @Test
    fun detectsPrimaryChannelFromNaturalSpeech() {
        listOf("用主屏打开学习通", "直接在屏幕上帮我看", "别用副屏，在手机上弄").forEach { raw ->
            assertEquals("$raw 应为主屏", OpenClawScreenPreference.PRIMARY, normalizer.normalize(raw).preferredChannel)
        }
    }

    @Test
    fun detectsSecondaryChannelFromNaturalSpeech() {
        listOf("用副屏帮我看一下", "后台帮我看课表", "别打扰我，悄悄帮我查").forEach { raw ->
            assertEquals("$raw 应为副屏", OpenClawScreenPreference.SECONDARY, normalizer.normalize(raw).preferredChannel)
        }
    }

    @Test
    fun negationHintsOverridePositiveMentions() {
        assertEquals(OpenClawScreenPreference.SECONDARY, normalizer.normalize("别用主屏，用副屏").preferredChannel)
        assertEquals(OpenClawScreenPreference.PRIMARY, normalizer.normalize("别用副屏，直接用主屏").preferredChannel)
    }

    @Test
    fun unspecifiedChannelReturnsNull() {
        assertEquals(null, normalizer.normalize("明天下午三点提醒我交表").preferredChannel)
    }

    @Test
    fun detectsReminderAndScheduleQuickActions() {
        assertEquals(VoiceQuickAction.SET_REMINDER, normalizer.normalize("提醒我明天下午三点交表").quickAction)
        assertEquals(VoiceQuickAction.CHECK_SCHEDULE, normalizer.normalize("今天有什么事").quickAction)
        assertEquals(VoiceQuickAction.CHECK_SCHEDULE, normalizer.normalize("看下明天日程").quickAction)
    }

    @Test
    fun detectsOpenAppQuickActionForNonShieldedApps() {
        val r = normalizer.normalize("打开学习通看高数作业")
        assertEquals(VoiceQuickAction.OPEN_APP, r.quickAction)
        assertEquals("", r.shieldedReason)
    }

    @Test
    fun weChatAutomationIsShieldedWithGentleCopy() {
        listOf("帮我打开微信回复消息", "用微信发消息给导师", "打开微信给同学发消息").forEach { raw ->
            val r = normalizer.normalize(raw)
            assertTrue("$raw 应被护盾拦截", r.shieldedReason.contains("微信不能自动操作"))
            assertEquals(VoiceQuickAction.NONE, r.quickAction)
            assertTrue("文案过长：${r.shieldedReason}", r.shieldedReason.length <= 40)
            assertFalse(Regex("""com\.[A-Za-z0-9_.]+""").containsMatchIn(r.shieldedReason))
        }
    }

    @Test
    fun financeAutomationIsShieldedWithGentleCopy() {
        listOf("用支付宝转账给房东", "打开云闪付付款", "用银行卡支付", "微信转账给朋友").forEach { raw ->
            val r = normalizer.normalize(raw)
            assertTrue("$raw 应被护盾拦截", r.shieldedReason.contains("钱"))
            assertEquals(VoiceQuickAction.NONE, r.quickAction)
        }
    }

    @Test
    fun pureChatMentioningWeChatIsNotBlocked() {
        listOf("微信这个转发文件的功能怎么用", "微信它是干什么的", "支付宝安全吗").forEach { raw ->
            val r = normalizer.normalize(raw)
            assertEquals("$raw 不应被护盾误拦", "", r.shieldedReason)
        }
    }
}
