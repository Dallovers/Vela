package com.dallovers.phoneagent.v05

import com.dallovers.phoneagent.autonomy.AppAccessLevel
import com.dallovers.phoneagent.autonomy.AppAccessPolicySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAccessUiLogicTest {
    private val apps = listOf(
        InstalledApp("com.tencent.mm", "微信"),
        InstalledApp("com.tencent.mobileqq", "QQ"),
        InstalledApp("com.chaoxing.mobile", "学习通"),
        InstalledApp("com.example.notes", "随手记"),
        InstalledApp("com.example.game", "消消乐"),
        InstalledApp("com.eg.android.AlipayGphone", "支付宝"),
    )

    private val snapshot = AppAccessPolicySnapshot(
        levels = mapOf("com.example.notes" to AppAccessLevel.UNLIMITED),
    )

    @Test
    fun commonListPutsWeChatFirstThenManuallyAdjustedApps() {
        val rows = AppAccessUiLogic.buildRows(apps, snapshot)
        val common = AppAccessUiLogic.commonRows(rows)
        assertEquals("com.tencent.mm", common.first().packageName)
        assertTrue(common.any { it.packageName == "com.example.notes" && it.manuallySet })
        assertTrue(common.any { it.packageName == "com.chaoxing.mobile" })
        assertFalse(common.any { it.packageName == "com.example.game" })
        assertTrue(AppAccessUiLogic.moreRows(rows).any { it.packageName == "com.example.game" })
        assertTrue(AppAccessUiLogic.moreRows(rows).any { it.packageName == "com.eg.android.AlipayGphone" })
    }

    @Test
    fun levelsAndStatsUseDefaultsAndOverrides() {
        val rows = AppAccessUiLogic.buildRows(apps, snapshot)
        val byPkg = rows.associateBy { it.packageName }
        assertEquals(AppAccessLevel.NOTIFY_ONLY, byPkg.getValue("com.tencent.mm").level)
        assertEquals(AppAccessLevel.UNLIMITED, byPkg.getValue("com.example.notes").level)
        assertEquals(AppAccessLevel.FORBIDDEN, byPkg.getValue("com.eg.android.AlipayGphone").level)
        val stats = AppAccessUiLogic.stats(rows)
        assertEquals(6, stats.total)
        assertEquals(1, stats.forbidden)
        assertEquals(1, stats.unlimited)
        assertEquals(1, stats.notifyOnly)
        assertEquals(3, stats.ask)
        assertEquals(5, stats.monitored)
    }

    @Test
    fun searchPenetratesMoreAppsAndFilterCountsMatch() {
        val rows = AppAccessUiLogic.buildRows(apps, snapshot)
        val counts = AppAccessUiLogic.countByFilter(rows)
        assertEquals(6, counts[AppAccessFilter.ALL])
        assertEquals(1, counts[AppAccessFilter.FORBIDDEN])
        assertEquals(1, counts[AppAccessFilter.UNLIMITED])
        assertEquals(listOf("com.example.game"), AppAccessUiLogic.filterRows(rows, "消消", AppAccessFilter.ALL).map { it.packageName })
        assertEquals(listOf("com.eg.android.AlipayGphone"), AppAccessUiLogic.filterRows(rows, "", AppAccessFilter.FORBIDDEN).map { it.packageName })
        assertEquals(listOf("com.chaoxing.mobile"), AppAccessUiLogic.filterRows(rows, "学习", AppAccessFilter.ALL).map { it.packageName })
    }

    @Test
    fun weChatAndPaymentAppsStayShielded() {
        val rows = AppAccessUiLogic.buildRows(apps, snapshot)
        val byPkg = rows.associateBy { it.packageName }
        val weChat = byPkg.getValue("com.tencent.mm")
        val alipay = byPkg.getValue("com.eg.android.AlipayGphone")
        assertEquals(listOf(AppAccessLevel.NOTIFY_ONLY, AppAccessLevel.FORBIDDEN), AppAccessUiLogic.selectableLevels(weChat))
        assertEquals(listOf(AppAccessLevel.FORBIDDEN), AppAccessUiLogic.selectableLevels(alipay))
        assertEquals(4, AppAccessUiLogic.selectableLevels(byPkg.getValue("com.example.game")).size)
        assertEquals("仅监听消息 · 防风控保护", AppAccessUiLogic.rowSubtitle(weChat))
        assertEquals(
            "已禁止 · 防风控保护",
            AppAccessUiLogic.rowSubtitle(weChat.copy(level = AppAccessLevel.FORBIDDEN)),
        )
        assertEquals("资金安全保护 · 禁止自动操作", AppAccessUiLogic.rowSubtitle(alipay))
    }
}
