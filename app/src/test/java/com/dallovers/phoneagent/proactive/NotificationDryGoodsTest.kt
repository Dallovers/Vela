package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.secondary.ExecutionChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NotificationDryGoodsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    // ---------------- folded detection ----------------

    @Test
    fun foldedNotificationsAreDetectedFromTeasersAndTruncation() {
        assertTrue(NotificationDryGoods.isFolded("[2条] 有人@你"))
        assertTrue(NotificationDryGoods.isFolded("张三 发来一条消息"))
        assertTrue(NotificationDryGoods.isFolded("作业已发布，点击查看详情"))
        assertTrue(NotificationDryGoods.isFolded("李老师：明天交实验报告……"))
        assertFalse(NotificationDryGoods.isFolded("实验三 12月25日 23:59 截止，请按时提交"))
        assertFalse(NotificationDryGoods.isFolded("请参加班会 12月21日 19:00 教室 A101"))
        assertFalse(NotificationDryGoods.isFolded(""))
    }

    // ---------------- highlights ----------------

    @Test
    fun highlightsPickupCodeDeadlineAndLocation() {
        val text = "您的快递已到，取件码 12-3-4567，菜鸟驿站求实店。12月25日 23:59 前取。"
        val labels = NotificationDryGoods.highlights(text).map { it.label }
        assertTrue(labels.contains("取件码"))
        assertTrue(labels.contains("截止"))
        val pickup = NotificationDryGoods.highlights(text).first { it.label == "取件码" }
        assertTrue(text.substring(pickup.start, pickup.end).contains("12-3-4567"))
    }

    @Test
    fun locationIsHighlightedForClassroomWording() {
        val text = "请参加班会 12月21日 19:00 教室 A101"
        val spans = NotificationDryGoods.highlights(text)
        assertTrue(spans.any { it.label == "地点" && text.substring(it.start, it.end).contains("A101") })
        assertTrue(spans.any { it.label == "截止" && text.substring(it.start, it.end).contains("12月21日") })
    }

    @Test
    fun fromTextKeepsSenderRawWordingAndFoldFlag() {
        val excerpt = NotificationDryGoods.fromText("[2条] 有人@你", "班级群")
        assertTrue(excerpt != null)
        assertEquals("班级群", excerpt!!.sender)
        assertEquals("[2条] 有人@你", excerpt.rawText)
        assertTrue(excerpt.folded)
        assertEquals(null, NotificationDryGoods.fromText("   ", "x"))
    }

    // ---------------- dry-goods briefing template ----------------

    private fun record(
        pkg: String = "com.chaoxing.mobile",
        app: String = "学习通",
        thread: String = "作业提醒",
        title: String = "作业提醒",
        text: String,
        at: Long,
    ): NotificationRecord = NotificationRecord(
        id = "dry-${at}-${text.hashCode()}",
        packageName = pkg,
        appLabel = app,
        threadLabel = thread,
        threadKey = ProactiveSignalPolicy.threadKey(pkg, thread),
        title = title,
        text = text,
        postedAt = at,
    )

    @Test
    fun threadProposalShowsRawWordingInsteadOfEmptyBlurb() {
        val records = listOf(
            record(text = "《数据结构》实验三已发布，请尽快完成", at = now - 5 * 60_000L),
            record(text = "实验三 12月25日 23:59 截止，请按时提交", at = now - 3 * 60_000L),
        )
        val proposal = LocalBriefingSynthesizer(zone = zone).threadProposals(records, emptyList(), null, now).single()
        assertFalse(proposal.title.contains("前有事项"))
        assertFalse(proposal.title.contains("值得看一眼"))
        assertTrue(proposal.title.contains("实验三"))
        assertTrue(proposal.situation.contains("原文"))
        assertTrue(proposal.situation.contains("12月25日 23:59"))
        assertTrue(proposal.assistantPitch.contains("12月25日 23:59"))
        // The card can rebuild the dry-goods excerpt from the stored proposal.
        val excerpt = NotificationDryGoods.fromProposal(proposal)
        assertTrue(excerpt != null)
        assertFalse(excerpt!!.folded)
        assertTrue(excerpt.rawText.contains("12月25日 23:59"))
        assertTrue(excerpt.highlights.any { it.label == "截止" })
        assertEquals("学习通 · 作业提醒", excerpt.sender)
    }

    @Test
    fun foldedThreadProposalIsFlaggedHonestly() {
        val records = listOf(
            record(text = "新作业已发布，点击查看详情", at = now - 60_000L),
        )
        val proposal = LocalBriefingSynthesizer(zone = zone).threadProposals(records, emptyList(), null, now).single()
        val excerpt = NotificationDryGoods.fromProposal(proposal)
        assertTrue(excerpt != null)
        assertTrue(excerpt!!.folded)
        assertTrue(proposal.title.contains("原通知未展开正文"))
        assertTrue(proposal.situation.contains("原通知未展开正文"))
    }

    @Test
    fun nonNotificationProposalsHaveNoDryGoodsExcerpt() {
        val calendar = ProactiveProposal(
            id = "cal-1",
            source = SignalSource.CALENDAR,
            sourceLabel = "日历临近",
            title = "班会",
            summary = "快开始了",
            recommendedPrompt = "帮我准备",
            level = AutonomyLevel.L2_PROPOSE,
            contextSummary = "17:00 班会 教室 A101",
        )
        assertEquals(null, NotificationDryGoods.fromProposal(calendar))
    }
}

class OpenClawPhoneTaskRouterTest {
    @Test
    fun ordinaryChatQuestionsStayInChat() {
        assertEquals(OpenClawPhoneRoute.Chat, OpenClawPhoneTaskRouter.route("你好"))
        assertEquals(OpenClawPhoneRoute.Chat, OpenClawPhoneTaskRouter.route("帮我总结一下今天有什么通知"))
        assertEquals(OpenClawPhoneRoute.Chat, OpenClawPhoneTaskRouter.route("今天微信群里说了什么重要的事"))
        assertEquals(OpenClawPhoneRoute.Chat, OpenClawPhoneTaskRouter.route("   "))
    }

    @Test
    fun weChatAndFinanceTargetsAreGentlyRefused() {
        listOf(
            "帮我打开微信给张敬哲发消息",
            "在微信里帮我点一下群公告",
            "帮我打开支付宝转账 100 元",
            "用手机在银行 App 里查一下余额",
            "帮我给妈妈发微信说晚点回",
        ).forEach { text ->
            val route = OpenClawPhoneTaskRouter.route(text)
            assertTrue("应拒绝：$text -> $route", route is OpenClawPhoneRoute.Refuse)
            assertEquals(OpenClawPhoneTaskRouter.REFUSAL_REPLY, (route as OpenClawPhoneRoute.Refuse).reply)
        }
    }

    @Test
    fun normalAppTaskDefaultsToSecondaryAndHonorsExplicitMainScreen() {
        val secondary = OpenClawPhoneTaskRouter.route("帮我打开学习通签到")
        assertEquals(OpenClawPhoneRoute.Run("帮我打开学习通签到", ExecutionChannel.SECONDARY_DISPLAY), secondary)

        val main = OpenClawPhoneTaskRouter.route("用主屏帮我打开学习通签到")
        assertEquals(
            OpenClawPhoneRoute.Run("用主屏帮我打开学习通签到", ExecutionChannel.MAIN_SCREEN),
            main,
        )

        val explicitSecondary = OpenClawPhoneTaskRouter.parseChannel("在副屏上帮我打开学习通")
        assertEquals(ExecutionChannel.SECONDARY_DISPLAY, explicitSecondary)
        assertEquals(ExecutionChannel.MAIN_SCREEN, OpenClawPhoneTaskRouter.parseChannel("别用副屏，在主屏办"))
    }

    @Test
    fun outcomeFormattingIsOwnerFacing() {
        val ok = formatOpenClawPhoneOutcome(
            com.dallovers.phoneagent.ProactivePhoneOutcome.Done("已签到"),
            "副屏",
        )
        assertTrue(ok.contains("副屏"))
        assertTrue(ok.contains("已签到"))
        val failed = formatOpenClawPhoneOutcome(
            com.dallovers.phoneagent.ProactivePhoneOutcome.Failed("没找到按钮"),
            "主屏",
        )
        assertTrue(failed.contains("没办成"))
        assertTrue(failed.contains("没找到按钮"))
    }
}
