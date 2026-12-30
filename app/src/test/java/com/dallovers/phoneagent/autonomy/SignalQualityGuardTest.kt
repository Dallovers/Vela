package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SignalQualityGuardTest {
    private val now = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 24, 19, 0)
    }.timeInMillis

    private fun signal(
        title: String,
        content: String = "",
        source: SignalSource = SignalSource.SCREENSHOT,
        sourceApp: String = "system:screenshot",
    ) = ProactiveSignal(
        source = source,
        sourceApp = sourceApp,
        title = title,
        content = content,
        dedupKey = title + content,
    )

    @Test
    fun realDeviceScreenshotOneIsRejected() {
        val s = signal(
            title = "主动(• 图意中",
            content = "我看到 system:screenshot 发来「主动(• 图意中」，时间是 12月12日 23:59。要我先帮你整理要点，还是只做个提醒？",
        )
        assertNotNull(SignalQualityGuard.reasonToDrop(s, now))
        assertFalse(SignalQualityGuard.isUsable(s, now))
    }

    @Test
    fun realDeviceScreenshotTwoIsRejected() {
        val s = signal(
            title = "主动(田意中",
            content = "提前处理：主动(田意中 你有一件「主动(田意中」快到期了",
        )
        assertNotNull(SignalQualityGuard.reasonToDrop(s, now))
    }

    @Test
    fun selfUiFeatureWordsAreRejected() {
        val words = listOf(
            "主动中心", "留意中", "田意中", "回到底部", "副屏通道",
            "Vela 副屏", "偷看副屏", "操作服务", "system:screenshot",
        )
        words.forEach { word ->
            val s = signal("作业通知", "高数作业明天截止，$word 已开启")
            assertNotNull("未拦截 $word", SignalQualityGuard.reasonToDrop(s, now))
        }
    }

    @Test
    fun shortBrokenOrGarbledTitlesAreRejected() {
        assertNotNull(SignalQualityGuard.reasonToDrop(signal("??"), now))
        assertNotNull(SignalQualityGuard.reasonToDrop(signal("作业(截止"), now))
        assertNotNull(SignalQualityGuard.reasonToDrop(signal("通知\uFFFD乱码"), now))
        assertNotNull(SignalQualityGuard.reasonToDrop(signal("@@@###%%%", "内容"), now))
    }

    @Test
    fun expiredMonthDayDeadlineIsRejected() {
        val s = signal("高数作业提醒", "12月12日 23:59 截止，请尽快提交", SignalSource.NOTIFICATION, "学习通")
        assertTrue(SignalQualityGuard.reasonToDrop(s, now)!!.contains("过期"))
    }

    @Test
    fun expiredExplicitDateIsRejected() {
        val s = signal("旧通知", "2025-11-10 18:00 活动截止")
        assertTrue(SignalQualityGuard.reasonToDrop(s, now)!!.contains("过期"))
    }

    @Test
    fun recentPastWithinTwoHoursIsNotExpired() {
        val s = signal("课堂签到", "今天 18:00 前签到", SignalSource.NOTIFICATION, "学习通")
        assertNull(SignalQualityGuard.reasonToDrop(s, now))
    }

    @Test
    fun shortTitleWithMeaningfulBodyIsKept() {
        val s = signal("签到", "今天下午3点在图书馆签到，请携带学生证", SignalSource.NOTIFICATION, "学习通")
        assertNull(SignalQualityGuard.reasonToDrop(s, now))
    }

    @Test
    fun genuineNotificationPassesGuard() {
        val s = signal("高等数学作业提醒", "请于12月28日 23:00 前提交第3章习题", SignalSource.NOTIFICATION, "学习通")
        assertNull(SignalQualityGuard.reasonToDrop(s, now))
    }
}
