package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v13: original notification excerpt, structured key facts and shield-gated peek. */
class NotificationExcerptFormatterTest {
    private val formatter = NotificationExcerptFormatter()

    @Test
    fun keepsSenderAndOriginalCoreSentence() {
        val r = formatter.format(
            appName = "学习通",
            packageName = "com.chaoxing.mobile",
            title = "高数作业提醒",
            content = "王老师发来通知：高等数学第3章习题要在12月28日23:59前提交，纸质版交到教学楼的作业箱，别忘了带学生证。点击查看详情",
            sender = "王老师",
        )
        assertTrue(r.headline.contains("王老师"))
        assertTrue(r.headline.contains("高数作业提醒"))
        assertTrue(r.excerpt.contains("高等数学第3章习题"))
        assertTrue(r.excerpt.length <= 80)
        assertFalse(r.excerpt.contains("点击查看详情"))
        assertFalse(r.isCollapsedNotice)
        assertTrue(r.canOfferSecondaryPeek)
    }

    @Test
    fun extractsDeadlinePickupCodeVerificationAndLocation() {
        val r = formatter.format(
            appName = "短信",
            packageName = "com.android.messaging",
            title = "取件和验证码",
            content = "您的快递已到，取件码 12-3-4567，在菜鸟驿站求实店；登录验证码 482910，12月28日 23:59 前有效。",
        )
        assertTrue(r.keyFacts.any { it.startsWith("截止") && it.contains("12月28日") })
        assertTrue(r.keyFacts.contains("取件码 12-3-4567"))
        assertTrue(r.keyFacts.contains("验证码 482910"))
        assertTrue(r.keyFacts.any { it.startsWith("地点") && it.contains("菜鸟驿站求实店") })
    }

    @Test
    fun stripsBoilerplateTailAndUrls() {
        val r = formatter.format(
            appName = "教务",
            packageName = "com.edu.affairs",
            title = "选课通知",
            content = "本学期选课从12月28日开始，详见 https://edu.example.com/notice ，回T退订",
        )
        assertFalse(r.excerpt.contains("https://"))
        assertFalse(r.excerpt.contains("回T退订"))
        assertFalse(r.excerpt.contains("详见"))
        assertTrue(r.excerpt.contains("选课从12月28日开始"))
    }

    @Test
    fun collapsedShellNotificationsAreFlagged() {
        val samples = listOf(
            "微信" to "[2条]",
            "群聊" to "有人@你",
            "短信" to "张三发来一条消息",
            "通知" to "你有3条未读消息",
        )
        samples.forEach { (title, content) ->
            val r = formatter.format(appName = "通知", packageName = "com.chaoxing.mobile", title = title, content = content)
            assertTrue("$title/$content 应识别为折叠通知", r.isCollapsedNotice)
            assertTrue(r.keyFacts.isEmpty())
            assertTrue(r.excerpt.contains("折叠"))
        }
    }

    @Test
    fun shieldedAppsNeverOfferSecondaryPeek() {
        listOf(SensitiveAppShield.WECHAT_PACKAGE, "com.eg.android.AlipayGphone", "com.icbc").forEach { pkg ->
            val r = formatter.format(appName = "应用", packageName = pkg, title = "提醒", content = "请打开应用查看详细内容，明天下午两点截止")
            assertFalse("$pkg 不能提供副屏预查", r.canOfferSecondaryPeek)
        }
    }

    @Test
    fun nonShieldedAppsOfferSecondaryPeek() {
        listOf("com.chaoxing.mobile", "com.android.calendar", "com.example.study").forEach { pkg ->
            val r = formatter.format(appName = "学习通", packageName = pkg, title = "提醒", content = "明天下午两点交作业")
            assertTrue("$pkg 应允许副屏预查", r.canOfferSecondaryPeek)
        }
    }

    @Test
    fun longNotificationIsTrimmedWithin80Chars() {
        val long = "这是一条很长的通知正文，".repeat(30)
        val r = formatter.format(appName = "教务", packageName = "com.edu.affairs", title = "长通知", content = long)
        assertTrue(r.excerpt.length <= 80)
        assertTrue(r.excerpt.endsWith("…"))
    }

    @Test
    fun cleanCopyStripsPackageNamesEnumsAndOfficialese() {
        val r = formatter.format(
            appName = "com.tencent.mm",
            packageName = "com.chaoxing.mobile",
            title = "NOTIFY_ONLY 通知",
            content = "性质：结论：这里包含 BLOCK_AUTO 和 com.eg.android.AlipayGphone，明天下午两点开会。",
        )
        val all = r.headline + r.excerpt
        assertFalse(all.contains("com.tencent.mm"))
        assertFalse(all.contains("com.eg.android.AlipayGphone"))
        assertFalse(all.contains("NOTIFY_ONLY"))
        assertFalse(all.contains("BLOCK_AUTO"))
        assertFalse(all.contains("性质："))
        assertFalse(all.contains("结论："))
    }

    @Test
    fun templateRendererPrefersRealExcerptOverGenericCopy() {
        val signal = ProactiveSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = "com.chaoxing.mobile",
            sourceLabel = "学习通",
            title = "高数作业提醒",
            content = "王老师发来通知：高等数学第3章习题要在12月28日23:59前提交，纸质版交到教学楼的作业箱，别忘了带学生证。",
            dedupKey = "真实的作业正文",
        )
        val card = NotificationTemplateRenderer().render(signal)
        assertTrue("应填入原文而非套话：${card.body}", card.body.contains("高等数学第3章习题"))
        assertTrue(card.body.contains("12月28日"))
        assertTrue(card.body.length <= 60)
        assertFalse(card.body.contains("有空看一眼"))
    }

    @Test
    fun shortNotificationIsNotPaddedTo45Chars() {
        val r = formatter.format(appName = "日历", packageName = "com.android.calendar", title = "开会", content = "下午三点开会")
        assertTrue(r.excerpt.contains("下午三点开会"))
        assertFalse(r.excerpt.contains("…"))
        assertTrue(r.excerpt.length <= 80)
    }
}
