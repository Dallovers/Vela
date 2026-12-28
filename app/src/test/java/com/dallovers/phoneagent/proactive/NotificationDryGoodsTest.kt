package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.ProactivePhoneOutcome
import com.dallovers.phoneagent.autonomy.OpenClawIntent
import com.dallovers.phoneagent.autonomy.OpenClawPhoneIntentRouter
import com.dallovers.phoneagent.autonomy.OpenClawScreenPreference
import com.dallovers.phoneagent.secondary.ExecutionChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * v0.8 + v13: [NotificationDryGoods] is a thin glue over Member C's
 * NotificationExcerptFormatter — these tests pin the glue contract (raw excerpt,
 * structured key facts, honest folded flag, shield-gated secondary peek, dry-goods
 * thread card wording) without duplicating C's own formatter tests.
 */
class NotificationDryGoodsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    // ---------------- folded detection (delegated to C) ----------------

    @Test
    fun foldedFlagsFollowCFormattersCollapsedPatterns() {
        assertTrue(NotificationDryGoods.fromText("[2条] 有人@你", "班级群")!!.folded)
        assertTrue(NotificationDryGoods.fromText("张三 发来一条消息", "张三")!!.folded)
        assertTrue(NotificationDryGoods.fromText("作业已发布，点击查看全部", "学习通")!!.folded)
        assertFalse(NotificationDryGoods.fromText("实验三 12月25日 23:59 截止，请按时提交", "学习通")!!.folded)
        assertFalse(NotificationDryGoods.fromText("请参加班会 12月21日 19:00 教室 A101", "学习通")!!.folded)
        assertNull(NotificationDryGoods.fromText("   ", "x"))
    }

    // ---------------- raw excerpt + structured key facts (delegated to C) ----------------

    @Test
    fun excerptKeepsOriginalSentenceAndHighlightsStructuredKeyFacts() {
        val text = "您的快递已到，取件码 12-3-4567，在菜鸟驿站求实店；12月25日 23:59 前取。点击查看详情"
        val excerpt = NotificationDryGoods.fromText(text, "短信")
        assertNotNull(excerpt)
        excerpt!!
        assertTrue(excerpt.rawText.contains("取件码 12-3-4567"))
        assertTrue(excerpt.rawText.length <= 80)
        assertFalse("套话尾巴应被清掉", excerpt.rawText.contains("点击查看详情"))
        assertTrue(excerpt.keyFacts.any { it.startsWith("截止") && it.contains("12月25日 23:59") })
        assertTrue(excerpt.keyFacts.contains("取件码 12-3-4567"))
        assertTrue(excerpt.keyFacts.any { it.startsWith("地点") && it.contains("菜鸟驿站求实店") })

        val labels = excerpt.highlights.map { it.label }
        assertTrue(labels.contains("取件码"))
        assertTrue(labels.contains("截止"))
        val pickup = excerpt.highlights.first { it.label == "取件码" }
        assertTrue(excerpt.rawText.substring(pickup.start, pickup.end).contains("12-3-4567"))
    }

    @Test
    fun locationAndDeadlineAreHighlightedInsideTheExcerpt() {
        val text = "请参加班会，在求实楼 305 室集中，12月21日 19:00 开始"
        val excerpt = NotificationDryGoods.fromText(text, "学习通")!!
        assertTrue(excerpt.highlights.any { it.label == "地点" && excerpt.rawText.substring(it.start, it.end).contains("求实楼") })
        assertTrue(excerpt.highlights.any { it.label == "截止" && excerpt.rawText.substring(it.start, it.end).contains("12月21日") })
    }

    @Test
    fun fromTextKeepsSenderHeadlineAndCollapsedWording() {
        val excerpt = NotificationDryGoods.fromText("[2条] 有人@你", "班级群")!!
        assertEquals("班级群", excerpt.sender)
        assertTrue(excerpt.headline.contains("班级群"))
        assertEquals("这条通知内容被折叠了。", excerpt.rawText)
        assertTrue(excerpt.folded)
    }

    // ---------------- shield-gated secondary peek ----------------

    @Test
    fun secondaryPeekIsOnlyOfferedForUnshieldedPackages() {
        val body = "明天下午三点前提交实验报告"
        assertTrue(NotificationDryGoods.format("学习通", "com.chaoxing.mobile", "作业提醒", body)!!.canOfferSecondaryPeek)
        assertFalse(NotificationDryGoods.format("微信", "com.tencent.mm", "张三", body)!!.canOfferSecondaryPeek)
        assertFalse(NotificationDryGoods.format("支付宝", "com.eg.android.AlipayGphone", "账单", body)!!.canOfferSecondaryPeek)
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
        assertNotNull(excerpt)
        excerpt!!
        assertFalse(excerpt.folded)
        assertTrue(excerpt.rawText.contains("12月25日 23:59"))
        assertTrue(excerpt.highlights.any { it.label == "截止" })
        assertEquals("学习通 · 作业提醒", excerpt.sender)
        assertTrue(excerpt.canOfferSecondaryPeek)
    }

    @Test
    fun foldedThreadProposalIsFlaggedHonestly() {
        val records = listOf(
            record(text = "新作业已发布，点击查看全部", at = now - 60_000L),
        )
        val proposal = LocalBriefingSynthesizer(zone = zone).threadProposals(records, emptyList(), null, now).single()
        val excerpt = NotificationDryGoods.fromProposal(proposal)!!
        assertTrue(excerpt.folded)
        assertEquals("这条通知内容被折叠了。", excerpt.rawText)
        assertTrue(proposal.title.contains("原通知未展开正文"))
        assertTrue(proposal.situation.contains("原通知未展开正文"))
        // Folded + unshielded → the pitch may offer the read-only secondary peek.
        assertTrue(proposal.assistantPitch.contains("副屏帮你看一眼"))
    }

    @Test
    fun shieldedOrWxbotProposalsNeverOfferSecondaryPeek() {
        val records = listOf(record(text = "新作业已发布，点击查看全部", at = now - 60_000L))
        val base = LocalBriefingSynthesizer(zone = zone).threadProposals(records, emptyList(), null, now).single()
        assertTrue(NotificationDryGoods.fromProposal(base)!!.canOfferSecondaryPeek)

        val wechat = base.copy(sourceApp = "com.tencent.mm", sourceLabel = "微信")
        assertFalse(NotificationDryGoods.fromProposal(wechat)!!.canOfferSecondaryPeek)
        val finance = base.copy(sourceApp = "com.eg.android.AlipayGphone", sourceLabel = "支付宝")
        assertFalse(NotificationDryGoods.fromProposal(finance)!!.canOfferSecondaryPeek)
        val wxbot = base.copy(sourceApp = "com.chaoxing.mobile", directSource = "wxbot", sourceLabel = "微信助手")
        assertFalse(NotificationDryGoods.fromProposal(wxbot)!!.canOfferSecondaryPeek)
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
        assertNull(NotificationDryGoods.fromProposal(calendar))
    }
}

/**
 * v0.8 + v13 glue tests: the OpenClaw decision is produced by Member C's
 * OpenClawPhoneIntentRouter; B only maps its screen preference onto an ExecutionChannel,
 * formats the owner-facing result, and defers while WeChat is in the foreground.
 */
class OpenClawPhoneGlueTest {
    private val router = OpenClawPhoneIntentRouter()

    @Test
    fun screenPreferenceMapsToExecutionChannel() {
        assertEquals(ExecutionChannel.MAIN_SCREEN, openClawChannel(OpenClawScreenPreference.PRIMARY))
        assertEquals(ExecutionChannel.SECONDARY_DISPLAY, openClawChannel(OpenClawScreenPreference.SECONDARY))
    }

    @Test
    fun executeDecisionFollowsForegroundAndSecondaryAvailability() {
        val ready = router.parse("帮我打开学习通签到", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, ready.intent)
        assertEquals(OpenClawScreenPreference.SECONDARY, ready.screenPreference)
        assertTrue(ready.canExecuteNow)
        assertFalse(ready.mustDeferUntilExitWeChat)
        assertTrue(ready.confirmation.isNotBlank())

        val deferred = router.parse("帮我打开学习通签到", weChatInForeground = true, secondaryReady = true)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, deferred.intent)
        assertFalse(deferred.canExecuteNow)
        assertTrue(deferred.mustDeferUntilExitWeChat)
        assertTrue(deferred.confirmation.contains("退出再帮你办"))

        val noSecondary = router.parse("帮我打开学习通签到", weChatInForeground = false, secondaryReady = false)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, noSecondary.intent)
        assertFalse(noSecondary.canExecuteNow)
        assertFalse(noSecondary.mustDeferUntilExitWeChat)
        assertTrue(noSecondary.confirmation.contains("副屏还没连上"))

        val main = router.parse("用主屏帮我打开学习通签到", weChatInForeground = false, secondaryReady = false)
        assertEquals(OpenClawIntent.EXECUTE_PHONE, main.intent)
        assertEquals(OpenClawScreenPreference.PRIMARY, main.screenPreference)
        assertTrue(main.canExecuteNow)
    }

    @Test
    fun shieldedTargetsAreBlockedAndPureChatStaysInChat() {
        val wechat = router.parse("帮我打开微信给张敬哲发消息", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.BLOCKED_BY_SHIELD, wechat.intent)
        assertFalse(wechat.canExecuteNow)
        assertTrue(wechat.blockedReason.contains("微信不能自动操作"))

        val finance = router.parse("帮我打开支付宝转账 100 元", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.BLOCKED_BY_SHIELD, finance.intent)
        assertTrue(finance.blockedReason.contains("涉及钱的应用"))

        val chat = router.parse("今天微信群里说了什么重要的事", weChatInForeground = false, secondaryReady = true)
        assertEquals(OpenClawIntent.CHAT_ONLY, chat.intent)
        assertEquals("", chat.confirmation)
    }

    @Test
    fun outcomeFormattingIsOwnerFacing() {
        val ok = formatOpenClawPhoneOutcome(ProactivePhoneOutcome.Done("已签到"), "副屏")
        assertTrue(ok.contains("副屏"))
        assertTrue(ok.contains("已签到"))
        val failed = formatOpenClawPhoneOutcome(ProactivePhoneOutcome.Failed("没找到按钮"), "主屏")
        assertTrue(failed.contains("没办成"))
        assertTrue(failed.contains("没找到按钮"))
    }
}
