package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v8 P0: four-tier notification decision + hard no-block red lines + feedback ledger. */
class NotificationAdClassifierTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val classifier = NotificationAdClassifier()

    private fun signal(
        app: String = "通知",
        title: String = "",
        content: String = "",
        createdAt: Long = 1_800_000_000_000L,
    ) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = app,
        sourceLabel = app,
        title = title,
        content = content,
        dedupKey = "$app-$title",
        createdAt = createdAt,
    )

    private fun assertNaturalChinese(text: String) {
        assertFalse("对外文案出现英文枚举/包名/技术词：$text", Regex("""[A-Za-z_]{3,}""").containsMatchIn(text))
    }

    @Test
    fun verificationCodesNeverBlocked() {
        listOf(
            "验证码" to "你的验证码是 482910，5 分钟内有效，请勿泄露",
            "登录验证" to "登录验证码 8821，如非本人操作请忽略",
            "安全验证" to "安全验证动态码 445566，用于确认身份",
        ).forEach { (title, body) ->
            val result = classifier.classify(signal("短信", title, body))
            assertNotEquals("验证码红线：$title", NotificationDecision.AD_BLOCK, result.decision)
            assertEquals(NotificationDecision.URGENT_NOTIFY, result.decision)
            assertNaturalChinese(result.reason)
        }
    }

    @Test
    fun bankAndPaymentMovementsNeverBlocked() {
        listOf(
            "银行动账提醒" to "尾号 1234 银行卡支出 88.00 元",
            "支付扣款通知" to "已向食堂扣款 15 元，余额 240 元",
            "到账提醒" to "奖学金 2000 元已转入账户",
        ).forEach { (title, body) ->
            val result = classifier.classify(signal("银行", title, body))
            assertNotEquals("资金红线：$title", NotificationDecision.AD_BLOCK, result.decision)
            assertEquals(NotificationDecision.URGENT_NOTIFY, result.decision)
        }
    }

    @Test
    fun deliveryAndPickupNeverBlocked() {
        listOf(
            "取件提醒" to "取件码 12-3-4567，请到菜鸟驿站领取",
            "外卖骑手" to "骑手已取餐，预计 10 分钟送达",
            "物流派送" to "顺丰快递正在派送，请注意查收",
        ).forEach { (title, body) ->
            val result = classifier.classify(signal("短信", title, body))
            assertNotEquals("物流红线：$title", NotificationDecision.AD_BLOCK, result.decision)
            assertEquals(NotificationDecision.URGENT_NOTIFY, result.decision)
        }
    }

    @Test
    fun studyAndScheduleItemsNeverBlocked() {
        listOf(
            "高数作业" to "明天截止，请及时提交",
            "考试通知" to "明天下午 3 点高等数学考试",
            "课表更新" to "周一上午线性代数上课地点变更",
            "面试邀请" to "明天 10 点参加实验室面试",
            "日程会议" to "下午 3 点课题组会议",
            "导师消息" to "导师请你下午到办公室讨论论文",
        ).forEach { (title, body) ->
            val result = classifier.classify(signal("学习通", title, body))
            assertNotEquals("学业红线：$title", NotificationDecision.AD_BLOCK, result.decision)
            assertTrue(
                result.decision == NotificationDecision.URGENT_NOTIFY ||
                    result.decision == NotificationDecision.TODAY_DIGEST,
            )
        }
    }

    @Test
    fun realContactChatNeverBlockedEvenWithPromoWordsAround() {
        val ctx = AdClassificationContext(contactNames = setOf("张三", "李教授"))
        val result = classifier.classify(
            signal("微信", "张三发来消息", "在吗？下午一起吃饭，顺便把资料给你"),
            ctx,
        )
        assertNotEquals(NotificationDecision.AD_BLOCK, result.decision)
        val withNoise = classifier.classify(
            signal("微信", "李教授", "在吗？限时优惠看的别当真，下午讨论论文"),
            ctx,
        )
        assertNotEquals(NotificationDecision.AD_BLOCK, withNoise.decision)
    }

    @Test
    fun personalChatWithoutContactListNeverBlocked() {
        val result = classifier.classify(
            signal("微信", "王同学发来消息", "在吗，明天一起去图书馆吗？"),
        )
        assertNotEquals(NotificationDecision.AD_BLOCK, result.decision)
    }

    @Test
    fun marketingNotificationIsBlocked() {
        val result = classifier.classify(
            signal("拼多多", "限时秒杀", "领红包啦，金币签到兑好礼，点击领取特惠券立即下单"),
        )
        assertEquals(NotificationDecision.AD_BLOCK, result.decision)
        assertNaturalChinese(result.reason)
    }

    @Test
    fun fourTierDecisionsAreDistinguishable() {
        val urgent = classifier.classify(signal("短信", "验证码", "登录验证码 9931，5 分钟内有效"))
        val digest = classifier.classify(signal("学习通", "导师消息", "导师请你下午到办公室讨论论文"))
        val silent = classifier.classify(signal("微博", "互动消息", "有人赞了你的动态"))
        val ad = classifier.classify(
            signal("拼多多", "新人专享", "限时秒杀领红包，猜你喜欢特惠券，立即下单"),
        )
        assertEquals(NotificationDecision.URGENT_NOTIFY, urgent.decision)
        assertEquals(NotificationDecision.TODAY_DIGEST, digest.decision)
        assertEquals(NotificationDecision.SILENT_ARCHIVE, silent.decision)
        assertEquals(NotificationDecision.AD_BLOCK, ad.decision)
        listOf(urgent, digest, silent, ad).forEach { assertNaturalChinese(it.reason) }
    }

    @Test
    fun shortTermBurstRaisesDecision() {
        val now = 1_800_000_000_000L
        val recent = (1..5).map { i ->
            signal("某购物", "上架提醒 $i", "新货上架，快来看看", now - i * 30_000L)
        }
        val result = classifier.classify(
            signal("某购物", "上架提醒 6", "新货上架，快来看看", now),
            AdClassificationContext(nowMillis = now, recentSignals = recent),
        )
        assertTrue("短时间轰炸应升级处置", result.decision != NotificationDecision.URGENT_NOTIFY)
        assertTrue(result.score >= 2)
    }

    @Test
    fun feedbackRulesOverrideHeuristics() {
        val store = AdFeedbackStore(temp.newFile("ad-feedback.json"))
        store.blockAdsFrom("拼多多")
        val blocked = classifier.classify(
            signal("拼多多", "普通消息", "有一件商品想问问"),
            AdClassificationContext(feedback = store),
        )
        assertEquals(NotificationDecision.AD_BLOCK, blocked.decision)

        store.alwaysAllow("拼多多")
        val allowed = classifier.classify(
            signal("拼多多", "限时秒杀", "领红包金币签到立即下单"),
            AdClassificationContext(feedback = store),
        )
        assertNotEquals(NotificationDecision.AD_BLOCK, allowed.decision)
        assertTrue(
            allowed.decision == NotificationDecision.URGENT_NOTIFY ||
                allowed.decision == NotificationDecision.TODAY_DIGEST,
        )
    }

    @Test
    fun feedbackStorePersistsAtomicallyAndSurvivesBadJson() {
        val file: File = temp.newFile("feedback-persist.json")
        val store = AdFeedbackStore(file)
        val key = store.alwaysAllow("微信", "班级群")
        assertEquals(FeedbackVerdict.ALWAYS_ALLOW, AdFeedbackStore(file).ruleFor("微信", "班级群"))
        assertEquals(1, AdFeedbackStore(file).rules().size)
        store.remove(key)
        assertTrue(AdFeedbackStore(file).rules().isEmpty())

        file.writeText("{ broken json", Charsets.UTF_8)
        assertTrue(AdFeedbackStore(file).rules().isEmpty())
    }

    @Test
    fun multiKeywordAdScoreIsHigherThanSingleHint() {
        val weak = classifier.classify(signal("某应用", "优惠提醒", "今天有一点优惠"))
        val strong = classifier.classify(
            signal("某应用", "大促", "限时秒杀领红包金币签到立即下单猜你喜欢特惠券"),
        )
        assertTrue(strong.score > weak.score)
        assertEquals(NotificationDecision.AD_BLOCK, strong.decision)
    }
}
