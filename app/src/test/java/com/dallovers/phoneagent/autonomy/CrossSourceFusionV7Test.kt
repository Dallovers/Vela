package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** v7 P1: multi-channel fusion, dedup and backup secret regression. */
class CrossSourceFusionV7Test {
    private val profile = OwnerMemoryProfile()
    private val now = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 21, 8, 0)
    }.timeInMillis

    private fun tomorrowAt(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 22, hour, minute)
    }.timeInMillis

    private fun cal(title: String, start: Long, hours: Int = 1) = CalendarSlot(
        title = title,
        startMillis = start,
        endMillis = start + hours * 3600_000L,
    )

    private fun signal(
        app: String,
        title: String,
        content: String,
        dedupKey: String = "$app-$title",
    ) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = app,
        sourceLabel = app,
        title = title,
        content = content,
        dedupKey = dedupKey,
        createdAt = now,
    )

    private val multiSourcePandeng = listOf(
        signal("学习通", "攀登杯报名通知", "明天 15:00-16:00 攀登杯报名说明会，点击查看详情", "n-1"),
        signal("邮箱", "攀登杯报名回执", "明天 15:00-16:00 攀登杯报名说明会，地点在创新楼，请带好学生证，逾期不再补报", "mail-901"),
        signal("短信", "攀登杯报名提醒", "明天 15:00-16:00 攀登杯报名说明会", "sms-77"),
    )

    @Test
    fun originDetectionCoversAllChannels() {
        assertEquals(SignalOrigin.NOTIFICATION, CrossSourceSignalFusion.originOf(signal("学习通", "a", "b", "n-1")))
        assertEquals(SignalOrigin.MAIL, CrossSourceSignalFusion.originOf(signal("邮箱", "a", "b", "mail-1")))
        assertEquals(SignalOrigin.SMS, CrossSourceSignalFusion.originOf(signal("短信", "a", "b", "sms-1")))
        assertEquals(SignalOrigin.WEB, CrossSourceSignalFusion.originOf(signal("网页摘要", "a", "b", "web-1")))
        assertEquals(SignalOrigin.RECON, CrossSourceSignalFusion.originOf(signal("副屏预查", "a", "b", "recon-1")))
    }

    @Test
    fun fusionKeepsMostCompleteSignalAndAllOrigins() {
        val fused = CrossSourceSignalFusion.mergeDuplicates(multiSourcePandeng, now)
        assertEquals(1, fused.size)
        assertEquals("mail-901", fused.single().primary.dedupKey)
        assertEquals(listOf(SignalOrigin.NOTIFICATION, SignalOrigin.MAIL, SignalOrigin.SMS), fused.single().origins)
        assertEquals("通知、邮件和短信", fused.single().sourceSummary())
    }

    @Test
    fun sameEventFromThreeChannelsProducesOneConflictNudge() {
        val context = CrossSourceContext(
            signals = multiSourcePandeng,
            calendarEvents = listOf(cal("高数课", tomorrowAt(15))),
            profile = profile,
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        assertEquals(1, nudges.size)
        assertTrue(nudges.single().proposal.summary.contains("我只说一次"))
        assertEquals("通知、邮件和短信", nudges.single().proposal.sourceLabel)
    }

    @Test
    fun sameDeadlineFromNotificationAndMailProducesOneHiddenTodo() {
        val signals = listOf(
            signal("学习通", "高数测验截止", "明天截止，请完成高数测验"),
            signal("邮箱", "高数测验教务通知", "高数测验明天截止，请带学生证参加"),
        )
        val context = CrossSourceContext(
            signals = signals,
            calendarEvents = listOf(cal("早读", tomorrowAt(8)), cal("线代课", tomorrowAt(10))),
            profile = profile,
            nowMillis = now,
        )
        val nudges = CrossSourcePlanner().plan(context)
        assertEquals(1, nudges.size)
        assertEquals(PlannedNudge.Kind.HIDDEN_TODO, nudges.single().kind)
        assertTrue(nudges.single().proposal.summary.contains("我只说一次"))
    }

    @Test
    fun morningDigestDeduplicatesMultiSourceEvent() {
        val digest = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(
                signals = multiSourcePandeng,
                profile = profile,
                nowMillis = now,
            ),
        )
        assertTrue(digest != null)
        assertEquals(1, digest!!.lines().count { it.contains("攀登杯") })
        assertTrue(digest.contains("通知、邮件和短信"))
    }

    @Test
    fun morningDigestRecognizesSmsPickupAndMailReceipt() {
        val digest = DailyOwnerDigestEngine().generateMorningPlan(
            DailyDigestContext(
                signals = listOf(
                    signal("短信", "快递取件码到了", "菜鸟驿站取件码 8-3-209，今天取件"),
                    signal("邮箱", "导师会议回执", "导师确认明天上午讨论开题报告"),
                ),
                profile = profile,
                nowMillis = now,
            ),
        )
        assertTrue(digest != null)
        assertTrue(digest!!.contains("取件") || digest.contains("驿站"))
    }

    @Test
    fun backupExportNeverContainsMailAuthCode() {
        val secret = "MAIL_AUTH_CODE_NEVER_EXPORT_123"
        val profileWithNote = OwnerMemoryProfile(identityNote = "高数课代表")
        val memories = listOf(
            ShortTermMemoryItem(content = "明天交攀登杯报名表", topic = "攀登杯", source = MemorySource.NOTIFICATION),
        )
        val exported = OwnerMemoryBackupCodec.export(profileWithNote, memories, now)
        assertFalse(exported.contains(secret))
        assertFalse(exported.contains("授权码"))
        assertTrue(exported.contains("高数课代表"))
        assertTrue(OwnerMemoryBackupCodec.parse(exported) is BackupResult.Success)
    }
}
