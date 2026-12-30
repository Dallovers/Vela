package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsInboxReaderTest {
    private val now = 1_800_000_000_000L

    @Test
    fun skipsLoginVerificationCodes() {
        assertNull(
            SmsInboxReader.classify(
                1L, "10690000", "【某银行】您的验证码是 483920，用于登录手机银行，5 分钟内有效，请勿泄露。", now,
            ),
        )
        assertNull(
            SmsInboxReader.classify(
                2L, "10690001", "【学习通】验证码 123456，您正在登录，如非本人操作请忽略。", now,
            ),
        )
    }

    @Test
    fun skipsMarketingBlasts() {
        assertNull(
            SmsInboxReader.classify(
                3L, "10690002", "【某某商城】双十一大促，全场 5 折，领券立减，回复 T 退订！", now,
            ),
        )
        assertNull(
            SmsInboxReader.classify(
                4L, "10690003", "【某旅行】机票酒店限时抢购，优惠券已到账，回TD退订", now,
            ),
        )
    }

    @Test
    fun extractsCourierPickupCode() {
        val item = SmsInboxReader.classify(
            10L,
            "10655000",
            "【菜鸟驿站】您的包裹已到幸福路驿站，取件码 3-2-1024，请及时领取。",
            now,
        )
        assertNotNull(item)
        assertEquals(SmsCategory.PICKUP_CODE, item!!.category)
        assertEquals("3-2-1024", SmsInboxReader.pickupCodeOf(item.body))
        assertTrue(item.title.contains("快递取件码"))
        assertTrue(item.title.contains("3-2-1024"))
    }

    @Test
    fun extractsBillAndServerExpiry() {
        val item = SmsInboxReader.classify(
            11L,
            "10655001",
            "【腾讯云】您的云服务器实例将于 2026-12-01 到期，请及时续费，避免业务中断。",
            now,
        )
        assertNotNull(item)
        assertEquals(SmsCategory.BILL_DUE, item!!.category)
        assertTrue(item.title.contains("到期"))
        assertEquals("2026-12-01", item.dueHint)
    }

    @Test
    fun extractsCampusNotice() {
        val item = SmsInboxReader.classify(
            12L,
            "10655002",
            "【教务处】关于开展 2026 年大学生数学建模竞赛报名的通知，请于 11 月 30 日前完成报名。",
            now,
        )
        assertNotNull(item)
        assertEquals(SmsCategory.CAMPUS, item!!.category)
        assertTrue(item.title.contains("教务"))
        assertEquals(ProactiveCategory.STUDY, SmsInboxReader.toProposal(item, now).category)
    }

    @Test
    fun extractsTravelItinerary() {
        val item = SmsInboxReader.classify(
            13L,
            "10655003",
            "【12306】您购买的 G102 次列车车票已出票，请提前到站检票候车。",
            now,
        )
        assertNotNull(item)
        assertEquals(SmsCategory.TRAVEL, item!!.category)
    }

    @Test
    fun convertsToSignalAndProposalWithStableSmsId() {
        val item = SmsInboxReader.classify(
            42L,
            "10655000",
            "【菜鸟驿站】您的快递已到站，取件码 8-1-2048，请及时领取。",
            now,
        )!!
        val signal = SmsInboxReader.toSignal(item, now)
        assertEquals("sms-42", signal.dedupKey)
        assertEquals("sms-42", signal.id)
        assertEquals("sms:inbox", signal.sourceApp)
        assertEquals("短信", signal.sourceLabel)

        val proposal = SmsInboxReader.toProposal(item, now)
        assertEquals("sms-42", proposal.id)
        assertEquals("sms", proposal.directSource)
        assertFalse(proposal.mayHaveClearedOriginUnread)
        assertTrue(proposal.assistantPitch.contains("直接读过短信"))
        assertTrue(proposal.reconSummary.contains("取件码"))
        assertEquals(ProactiveCategory.SCHEDULE, proposal.category)
    }

    @Test
    fun irrelevantTextsAreIgnored() {
        assertNull(SmsInboxReader.classify(20L, "10086", "您本月已使用流量 3.2GB。", now))
        assertNull(SmsInboxReader.classify(21L, "10086", "哈", now))
    }
}
