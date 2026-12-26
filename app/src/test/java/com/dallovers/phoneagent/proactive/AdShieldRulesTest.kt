package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.autonomy.AdFeedbackStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdShieldRulesTest {
    private fun input(pkg: String, title: String, text: String, label: String = "某应用") =
        AdNotificationInput(pkg, label, title, text)

    @Test
    fun obviousMarketingAdsAreBlocked() {
        assertEquals(
            AdDecision.BLOCK,
            ConservativeAdRules.decide(input("com.example.shop", "限时秒杀", "全场满199减50，立即抢购！")),
        )
        assertEquals(
            AdDecision.BLOCK,
            ConservativeAdRules.decide(input("com.example.news", "今日特惠", "优惠券已发放，点击领取，低至3折")),
        )
        assertEquals(
            AdDecision.BLOCK,
            ConservativeAdRules.decide(input("com.example.video", "猜你喜欢", "新品上市 限时福利 0元领会员")),
        )
    }

    @Test
    fun ordinaryNotificationsAreNeverBlocked() {
        assertEquals(AdDecision.ALLOW, ConservativeAdRules.decide(input("com.example.app", "妈妈", "回来吃饭吗")))
        assertEquals(AdDecision.ALLOW, ConservativeAdRules.decide(input("com.chaoxing.mobile", "作业提醒", "实验三 12月25日 截止")))
        assertEquals(AdDecision.ALLOW, ConservativeAdRules.decide(input("com.example.news", "今日天气", "多云转晴 18℃")))
        assertEquals(AdDecision.ALLOW, ConservativeAdRules.decide(input("com.example.app", "限时", "只有一条促销词")))
    }

    @Test
    fun safetyFloorProtectsVerificationCodesBankingParcelsAndSchedules() {
        val protectedCases = listOf(
            input("com.android.mms", "【限时福利】", "您的验证码是 482913，立减活动进行中"),
            input("com.example.bank", "银行优惠", "信用卡立减20元，立即领取"),
            input("com.example.express", "驿站通知", "取件码 8-2-1234，限时特惠寄件"),
            input("com.example.calendar", "会议提醒", "今天 19:00 开会，限时签到抽奖"),
            input("com.example.edu", "课程通知", "作业截止前记得报名，领取优惠券"),
            input("com.example.pay", "支付通知", "付款成功 满减立减", "支付宝"),
            input("com.example.wallet", "账户余额变动", "退款到账 优惠券已发放"),
        )
        protectedCases.forEach { case ->
            assertEquals(
                "should protect: ${case.title} / ${case.text}",
                AdDecision.ALLOW,
                ConservativeAdRules.decide(case),
            )
            assertTrue(ConservativeAdRules.isProtected(case))
        }
    }

    @Test
    fun chatAppsAreNeverClearedEvenForPromotionalMessages() {
        listOf("com.tencent.mm", "com.tencent.mobileqq", "com.android.mms").forEach { pkg ->
            val message = input(pkg, "群聊", "限时秒杀 满199减50 立即抢购 红包 优惠券")
            assertEquals(pkg, AdDecision.ALLOW, ConservativeAdRules.decide(message))
            assertTrue(ConservativeAdRules.isProtected(message))
        }
    }

    @Test
    fun selfAndBlankNotificationsAreProtected() {
        assertTrue(ConservativeAdRules.isProtected(input(ProactiveSignalPolicy.SELF_PACKAGE, "限时秒杀", "立即抢购")))
        assertTrue(ConservativeAdRules.isProtected(input("com.example.app", "", "")))
        assertEquals(AdDecision.ALLOW, ConservativeAdRules.decide(input("com.example.app", "", "")))
        assertFalse(ConservativeAdRules.isProtected(input("com.example.app", "限时秒杀", "立即抢购")))
    }

    @get:org.junit.Rule
    val temp = org.junit.rules.TemporaryFolder()

    @Test
    fun bridgeUsesVisibleAppNameAndHonoursOwnerFeedback() {
        val feedback = AdFeedbackStore(java.io.File(temp.root, "feedback.json"))
        val bridge = NotificationAdBridge(feedback = feedback)
        val ad = input("com.taobao.taobao", "限时秒杀", "全场满199减50，立即抢购！", label = "淘宝")
        assertEquals(AdDecision.BLOCK, bridge.decide(ad))

        // "误拦了，放行并记住" keyed by the visible app name lets that topic through.
        feedback.alwaysAllow("淘宝", "限时秒杀")
        assertEquals(AdDecision.ALLOW, bridge.decide(ad))

        // "这类就是广告，以后自动拦" blocks an otherwise harmless-looking message from that app.
        val plain = input("com.example.news", "今日推荐", "看看这条内容", label = "某新闻")
        assertEquals(AdDecision.ALLOW, bridge.decide(plain))
        feedback.blockAdsFrom("某新闻", "今日推荐")
        assertEquals(AdDecision.BLOCK, bridge.decide(plain))
    }

    @Test
    fun bridgeKeepsVerificationCodesAndChatMessages() {
        val bridge = NotificationAdBridge()
        assertEquals(
            AdDecision.ALLOW,
            bridge.decide(input("com.example.shop", "【限时福利】", "您的验证码是 482913，立减活动进行中", label = "某商城")),
        )
        assertEquals(
            AdDecision.ALLOW,
            bridge.decide(input("com.tencent.mm", "妈妈", "在吗，回来吃饭吗", label = "微信")),
        )
    }
}
