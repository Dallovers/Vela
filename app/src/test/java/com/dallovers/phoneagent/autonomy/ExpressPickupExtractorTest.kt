package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v8 P1: domestic pickup-code / courier parsing and deduplicated local ledger. */
class ExpressPickupExtractorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val extractor = ExpressPickupExtractor()
    private val now = 1_800_000_000_000L

    @Test
    fun cainiaoDashCodeWithStation() {
        val result = extractor.parse("【菜鸟驿站】您的取件码 12-3-4567，请到宿舍楼下菜鸟驿站领取", now)
        val pickup = result.pickup ?: throw AssertionError("未解析出取件信息")
        assertEquals("12-3-4567", pickup.pickupCode)
        assertTrue(pickup.station.contains("菜鸟驿站"))
        assertEquals(ExpressStatus.PENDING_PICKUP, pickup.status)
        assertEquals(now, pickup.detectedAt)
    }

    @Test
    fun fengchaoLetterCode() {
        val result = extractor.parse("丰巢快递柜：您的取件码 A108，包裹已入柜，请及时领取", now)
        val pickup = result.pickup ?: throw AssertionError("未解析出取件信息")
        assertEquals("A108", pickup.pickupCode)
        assertTrue(pickup.station.contains("丰巢"))
        assertEquals("丰巢", pickup.company)
        assertEquals(ExpressStatus.PENDING_PICKUP, pickup.status)
    }

    @Test
    fun sfExpressTrackingNumberAndDelivering() {
        val result = extractor.parse("顺丰速运 SF1234567890 正在派送中，请留意电话", now)
        val pickup = result.pickup ?: throw AssertionError("未解析出物流信息")
        assertEquals("顺丰速运", pickup.company)
        assertEquals("SF1234567890", pickup.trackingNumber)
        assertEquals(ExpressStatus.DELIVERING, pickup.status)
    }

    @Test
    fun jdPickupCodeAndCompany() {
        val result = extractor.parse("京东物流：您的包裹已到达自提点，取件码 8-3-209", now)
        val pickup = result.pickup ?: throw AssertionError("未解析出取件信息")
        assertEquals("8-3-209", pickup.pickupCode)
        assertEquals("京东物流", pickup.company)
        assertEquals(ExpressStatus.PENDING_PICKUP, pickup.status)
    }

    @Test
    fun meituanRiderStatus() {
        val result = extractor.parse("美团外卖骑手已取餐，预计 10 分钟送达", now)
        val pickup = result.pickup ?: throw AssertionError("未解析出配送信息")
        assertEquals("美团", pickup.company)
        assertEquals(ExpressStatus.DELIVERING, pickup.status)
    }

    @Test
    fun signedStatusIsRecognized() {
        val result = extractor.parse("您的顺丰包裹已签收，感谢使用", now)
        assertEquals(ExpressStatus.SIGNED, result.pickup?.status)
    }

    @Test
    fun nonExpressMessageIsIgnoredGracefully() {
        val result = extractor.parse("明天下午三点有高等数学课，别忘了带书", now)
        assertNull(result.pickup)
        assertFalse(result.reason.contains("取件码"))
        assertTrue(result.reason.contains("快递"))
    }

    @Test
    fun storeDeduplicatesByPickupCodeAndMergesFields() {
        val file: File = temp.newFile("pickups.json")
        val store = ExpressPickupStore(file)
        val first = extractor.parse("【菜鸟驿站】取件码 12-3-4567，请到驿站领取", now).pickup!!
        val second = extractor.parse("顺丰速运 取件码 12-3-4567，已到宿舍楼下驿站", now + 10_000L).pickup!!
        store.upsert(first)
        store.upsert(second)
        assertEquals(1, store.all().size)
        assertEquals("顺丰速运", store.all().single().company)
        assertEquals(now, store.all().single().detectedAt)
    }

    @Test
    fun markPickedUpRemovesFromPendingList() {
        val store = ExpressPickupStore(temp.newFile("pickups-mark.json"))
        val pickup = extractor.parse("取件码 A108，丰巢快递柜", now).pickup!!
        store.upsert(pickup)
        assertEquals(1, store.pending().size)
        assertTrue(store.markPickedUp("A108", now + 60_000L))
        assertTrue(store.pending().isEmpty())
        assertEquals(ExpressStatus.SIGNED, store.findByPickupCode("A108")?.status)
        assertEquals(now + 60_000L, store.findByPickupCode("A108")?.pickedUpAt)
    }

    @Test
    fun storeUpdatesByTrackingNumberAndSurvivesBadJson() {
        val file: File = temp.newFile("pickups-track.json")
        val store = ExpressPickupStore(file)
        val pickup = extractor.parse("顺丰速运 SF1234567890 正在派送中", now).pickup!!
        store.upsert(pickup)
        assertTrue(store.updateStatusByTrackingNumber("SF1234567890", ExpressStatus.PENDING_PICKUP, now + 1_000L))
        assertNotNull(ExpressPickupStore(file).findByTrackingNumber("SF1234567890"))
        assertEquals(ExpressStatus.PENDING_PICKUP, ExpressPickupStore(file).all().single().status)

        file.writeText("{ not valid", Charsets.UTF_8)
        assertTrue(ExpressPickupStore(file).all().isEmpty())
    }
}
