package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProactiveCategoryClassifierTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun proposal(
        source: SignalSource = SignalSource.NOTIFICATION,
        sourceApp: String = "com.chaoxing.mobile",
        sourceLabel: String = "学习通",
        title: String = "《高等数学》作业提醒",
        summary: String = "第3章习题 12月30日 21:00 截止",
        level: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
        status: ProposalStatus = ProposalStatus.PENDING,
        pitch: String = "要我先帮你整理一下要点吗？",
    ) = ProactiveProposal(
        source = source,
        sourceApp = sourceApp,
        sourceLabel = sourceLabel,
        title = title,
        summary = summary,
        recommendedPrompt = "帮我理一理",
        level = level,
        status = status,
        assistantPitch = pitch,
    )

    @Test
    fun studyNotificationsFromChaoxingGoToStudy() {
        val category = ProactiveCategoryClassifier.classify(proposal())
        assertEquals(ProactiveCategory.STUDY, category)
    }

    @Test
    fun screenshotWithHomeworkDeadlineIsStudy() {
        val category = ProactiveCategoryClassifier.classify(
            proposal(
                source = SignalSource.SCREENSHOT,
                sourceApp = "com.android.screenshot",
                sourceLabel = "截屏识别",
                title = "课程群截图",
                summary = "实验报告 12月28日 截止，记得签到",
            ),
        )
        assertEquals(ProactiveCategory.STUDY, category)
    }

    @Test
    fun qqGroupSignupMessageIsSocial() {
        val category = ProactiveCategoryClassifier.classify(
            proposal(
                source = SignalSource.NOTIFICATION,
                sourceApp = "com.tencent.mobileqq",
                sourceLabel = "QQ",
                title = "攀登杯签到",
                summary = "攀登杯签到开始了，群里还没签到的同学抓紧",
            ),
        )
        assertEquals(ProactiveCategory.SOCIAL, category)
    }

    @Test
    fun wechatGroupActivityIsSocial() {
        val category = ProactiveCategoryClassifier.classify(
            proposal(
                sourceApp = "com.tencent.mm",
                sourceLabel = "微信",
                title = "班级群报名",
                summary = "周末活动报名接龙，想去的同学在群里接龙",
            ),
        )
        assertEquals(ProactiveCategory.SOCIAL, category)
    }

    @Test
    fun calendarSourceIsScheduleEvenForCourseEvents() {
        val category = ProactiveCategoryClassifier.classify(
            proposal(
                source = SignalSource.CALENDAR,
                sourceApp = "calendar",
                sourceLabel = "日历临近",
                title = "高等数学课",
                summary = "将在 30 分钟后（12月21日 10:30）开始 · 地点：教三 201",
            ),
        )
        assertEquals(ProactiveCategory.SCHEDULE, category)
    }

    @Test
    fun smsParcelAndBillMessagesAreSchedule() {
        val parcel = ProactiveCategoryClassifier.classify(
            proposal(
                sourceApp = "com.android.mms",
                sourceLabel = "短信",
                title = "菜鸟驿站",
                summary = "您的快递已到驿站，请凭取件码 3-2-1024 取件",
            ),
        )
        assertEquals(ProactiveCategory.SCHEDULE, parcel)

        val bill = ProactiveCategoryClassifier.classify(
            proposal(
                sourceApp = "com.android.mms",
                sourceLabel = "短信",
                title = "话费提醒",
                summary = "本月账单已出，自动续费将于明日扣费",
            ),
        )
        assertEquals(ProactiveCategory.SCHEDULE, bill)
    }

    @Test
    fun fileChangeSignalDefaultsToStudy() {
        val category = ProactiveCategoryClassifier.classify(
            proposal(
                source = SignalSource.FILE_CHANGE,
                sourceApp = "",
                sourceLabel = "文件变动",
                title = "新课件.pdf",
                summary = "工作区新增课件文件",
            ),
        )
        assertEquals(ProactiveCategory.STUDY, category)
    }

    @Test
    fun archivedStatesOverrideTopicRules() {
        assertEquals(
            ProactiveCategory.ARCHIVED,
            ProactiveCategoryClassifier.classify(proposal(level = AutonomyLevel.L1_SILENT)),
        )
        assertEquals(
            ProactiveCategory.ARCHIVED,
            ProactiveCategoryClassifier.classify(proposal(status = ProposalStatus.DISMISSED)),
        )
        assertEquals(
            ProactiveCategory.ARCHIVED,
            ProactiveCategoryClassifier.classify(proposal(), quietHours = true),
        )
    }

    @Test
    fun classifyRecordUsesPackageAndThreadText() {
        val study = ProactiveCategoryClassifier.classifyRecord(
            NotificationRecord(
                id = "r1",
                packageName = "com.chaoxing.mobile",
                appLabel = "学习通",
                threadLabel = "作业提醒",
                threadKey = "k1",
                title = "作业提醒",
                text = "第3章习题 12月30日 截止",
                postedAt = 0L,
            ),
        )
        assertEquals(ProactiveCategory.STUDY, study)
        val social = ProactiveCategoryClassifier.classifyRecord(
            NotificationRecord(
                id = "r2",
                packageName = "com.tencent.mobileqq",
                appLabel = "QQ",
                threadLabel = "攀登杯通知群",
                threadKey = "k2",
                title = "攀登杯签到",
                text = "群里接龙报名开始了",
                postedAt = 0L,
            ),
        )
        assertEquals(ProactiveCategory.SOCIAL, social)
        val archived = ProactiveCategoryClassifier.classifyRecord(
            NotificationRecord(
                id = "r3",
                packageName = "com.tencent.mobileqq",
                appLabel = "QQ",
                threadLabel = "攀登杯通知群",
                threadKey = "k2",
                title = "攀登杯签到",
                text = "群里接龙报名开始了",
                postedAt = 0L,
            ),
            quietHours = true,
        )
        assertEquals(ProactiveCategory.ARCHIVED, archived)
    }

    @Test
    fun quietHoursWindowWrapsAroundMidnight() {
        fun hour(h: Int): Long = ZonedDateTime.of(2026, 12, 21, h, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertTrue(ProactiveCategoryClassifier.isQuietHour(hour(23), zone))
        assertTrue(ProactiveCategoryClassifier.isQuietHour(hour(0), zone))
        assertTrue(ProactiveCategoryClassifier.isQuietHour(hour(6), zone))
        assertFalse(ProactiveCategoryClassifier.isQuietHour(hour(7), zone))
        assertFalse(ProactiveCategoryClassifier.isQuietHour(hour(14), zone))
        assertFalse(ProactiveCategoryClassifier.isQuietHour(hour(22), zone))
    }

    @Test
    fun inQuietHoursHonoursOwnerWindowAndIgnoresBlankOrMalformed() {
        val localZone = ZoneId.systemDefault()
        fun ts(hour: Int, minute: Int = 0): Long =
            ZonedDateTime.of(2026, 12, 21, hour, minute, 0, 0, localZone).toInstant().toEpochMilli()
        val window = "23:00 - 07:30"
        assertTrue(ProactiveCategoryClassifier.inQuietHours(ts(23, 30), window))
        assertTrue(ProactiveCategoryClassifier.inQuietHours(ts(7, 29), window))
        assertFalse(ProactiveCategoryClassifier.inQuietHours(ts(7, 30), window))
        assertFalse(ProactiveCategoryClassifier.inQuietHours(ts(12, 0), window))
        assertFalse(ProactiveCategoryClassifier.inQuietHours(ts(23, 30), ""))
        assertFalse(ProactiveCategoryClassifier.inQuietHours(ts(23, 30), "not-a-window"))
    }

    @Test
    fun effectiveCategoryPrefersStoredCategoryThenLinkedProposal() {
        val studyProposal = proposal().copy(category = ProactiveCategory.STUDY)
        val explicitSocial = ProactiveChatMessage(
            role = "assistant",
            text = "任意文本",
            proposalId = "p-social",
            category = ProactiveCategory.SOCIAL,
        )
        assertEquals(
            ProactiveCategory.SOCIAL,
            ProactiveCategoryClassifier.effectiveCategory(explicitSocial, studyProposal),
        )

        val unclassified = ProactiveChatMessage(
            role = "assistant",
            text = "我有条作业提醒",
            proposalId = "p-study",
            category = ProactiveCategory.ALL,
        )
        assertEquals(
            ProactiveCategory.STUDY,
            ProactiveCategoryClassifier.effectiveCategory(unclassified, studyProposal.copy(category = ProactiveCategory.ALL)),
        )

        val dismissed = studyProposal.copy(status = ProposalStatus.DISMISSED)
        assertEquals(
            ProactiveCategory.ARCHIVED,
            ProactiveCategoryClassifier.effectiveCategory(unclassified, dismissed),
        )

        val archived = explicitSocial.copy(category = ProactiveCategory.ARCHIVED)
        assertEquals(
            ProactiveCategory.ARCHIVED,
            ProactiveCategoryClassifier.effectiveCategory(archived, studyProposal),
        )
    }
}
