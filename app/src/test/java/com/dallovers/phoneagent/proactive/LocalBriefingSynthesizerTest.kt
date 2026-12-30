package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LocalBriefingSynthesizerTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val synthesizer = LocalBriefingSynthesizer(zone = zone)

    private var idSeq = 0

    private fun record(
        pkg: String = "com.chaoxing.mobile",
        app: String = "学习通",
        thread: String = "作业提醒",
        title: String = "作业提醒",
        text: String,
        at: Long,
    ): NotificationRecord = NotificationRecord(
        id = "rec-${idSeq++}",
        packageName = pkg,
        appLabel = app,
        threadLabel = thread,
        threadKey = ProactiveSignalPolicy.threadKey(pkg, thread),
        title = title,
        text = text,
        postedAt = at,
    )

    @Test
    fun aggregatedThreadWithDeadlineBecomesTheFocus() {
        val records = listOf(
            record(text = "《数据结构》实验三已发布，请尽快完成", at = now - 5 * 60_000L),
            record(text = "实验三 12月25日 23:59 截止，请按时提交", at = now - 3 * 60_000L),
            record(text = "老师提醒：未提交的同学抓紧时间", at = now - 60_000L),
        )
        val briefing = synthesizer.synthesize(records, emptyList(), null, now)
        assertEquals(1, briefing.focus.size)
        val focus = briefing.focus.first()
        assertEquals("com.chaoxing.mobile|作业提醒", focus.conversationKey)
        assertEquals(ProactiveSignalPolicy.threadKey("com.chaoxing.mobile", "作业提醒"), focus.conversationKey)
        assertEquals(SignalSource.NOTIFICATION, focus.source)
        assertEquals("学习通", focus.sourceLabel)
        assertEquals("com.chaoxing.mobile", focus.sourceApp)
        assertTrue(focus.id.startsWith(PROACTIVE_BRIEF_PREFIX))
        assertTrue(focus.situation.contains("12月25日 23:59"))
        assertTrue(focus.assistantPitch.isNotBlank())
        assertTrue(focus.suggestedActions.any { it.kind == ProposalActionOption.KIND_CALENDAR })
        assertTrue(focus.conversationSeed.contains("学习通"))
        assertTrue(focus.contextSummary.contains("截止"))
        assertEquals(3, briefing.reviewedCount)
        assertEquals("过去 3 小时帮你留意了 3 条动态，有 1 件事值得你现在看一眼，其余已静默收好。", briefing.headline)
    }

    @Test
    fun plainNotificationsFoldIntoQuietDigest() {
        val records = listOf(
            record(pkg = "com.tencent.mm", app = "微信", thread = "妈妈", title = "妈妈", text = "晚上回来吃饭吗", at = now - 120_000L),
            record(pkg = "com.tencent.mm", app = "微信", thread = "妈妈", title = "妈妈", text = "给你留了汤", at = now - 60_000L),
        )
        val briefing = synthesizer.synthesize(records, emptyList(), null, now)
        assertTrue(briefing.focus.isEmpty())
        assertEquals(1, briefing.digestGroups.size)
        val group = briefing.digestGroups.first()
        assertEquals("微信", group.appLabel)
        assertEquals("妈妈", group.label)
        assertEquals(2, group.count)
        assertEquals(DigestGroup.KIND_NOTIFICATION, group.kind)
        assertEquals(2, briefing.quietCount)
        assertEquals("过去 3 小时帮你留意了 2 条动态，没有需要打扰你的事，都已静默收好。", briefing.headline)
    }

    @Test
    fun onlyConsecutiveWindowIsAggregated() {
        // Deadline message is 25 minutes older than the newest plain one, outside the 10-minute window.
        val records = listOf(
            record(text = "实验三 12月25日 23:59 截止", at = now - 25 * 60_000L),
            record(text = "在吗", at = now - 60_000L),
        )
        val briefing = synthesizer.synthesize(records, emptyList(), null, now)
        assertTrue(briefing.focus.isEmpty())
        assertTrue(synthesizer.threadProposals(records, emptyList(), null, now).isEmpty())
        // When the deadline message is inside the window the same thread becomes actionable.
        val close = listOf(
            record(text = "实验三 12月25日 23:59 截止", at = now - 5 * 60_000L),
            record(text = "在吗", at = now - 60_000L),
        )
        assertEquals(1, synthesizer.threadProposals(close, emptyList(), null, now).size)
    }

    @Test
    fun focusIsCappedAtTwoAndOtherThreadsFoldIntoDigest() {
        val records = listOf(
            record(pkg = "com.chaoxing.mobile", app = "学习通", thread = "作业提醒", text = "实验三 12月25日 23:59 截止", at = now - 60_000L),
            record(pkg = "com.tencent.mm", app = "微信", thread = "班级群", text = "班会 12月21日 19:00 开始，教室 A101", at = now - 50_000L),
            record(pkg = "com.tencent.mobileqq", app = "QQ", thread = "社团群", text = "报名截止 12月22日 18:00", at = now - 40_000L),
            record(pkg = "com.android.mms", app = "短信", thread = "10086", text = "讲座 12月23日 14:00 报名", at = now - 30_000L),
        )
        val briefing = synthesizer.synthesize(records, emptyList(), null, now)
        assertEquals(2, briefing.focus.size)
        assertTrue(briefing.focus.all { it.level == AutonomyLevel.L2_PROPOSE })
        assertEquals(4, briefing.reviewedCount)
        // The two threads that did not make the focus stay visible, folded under quiet digest.
        assertTrue(briefing.digestGroups.count { it.kind == DigestGroup.KIND_NOTIFICATION } >= 2)
        assertTrue(briefing.headline.contains("有 2 件事值得你现在看一眼"))
    }

    @Test
    fun dismissedThreadIsDemotedOutOfFocus() {
        val records = listOf(
            record(pkg = "com.chaoxing.mobile", app = "学习通", thread = "作业提醒", text = "实验三 12月25日 23:59 截止", at = now - 60_000L),
        )
        val feedback = ProactiveFeedbackLedger()
        val before = synthesizer.synthesize(records, emptyList(), feedback, now)
        assertEquals(1, before.focus.size)
        feedback.recordDismissal("com.chaoxing.mobile", "com.chaoxing.mobile|作业提醒", now)
        val after = synthesizer.synthesize(records, emptyList(), feedback, now)
        assertTrue(after.focus.isEmpty())
        assertTrue(synthesizer.threadProposals(records, emptyList(), feedback, now).isEmpty())
    }

    @Test
    fun explicitlyMutedThreadStaysOutOfFocusDigestAndCandidates() {
        val records = listOf(
            record(pkg = "com.chaoxing.mobile", app = "学习通", thread = "作业提醒", text = "实验三 12月25日 23:59 截止", at = now - 60_000L),
        )
        val feedback = ProactiveFeedbackLedger()
        feedback.muteThread("com.chaoxing.mobile", "com.chaoxing.mobile|作业提醒", "学习通 · 作业提醒", now)
        val briefing = synthesizer.synthesize(records, emptyList(), feedback, now)
        assertTrue(briefing.focus.isEmpty())
        assertTrue(briefing.digestGroups.isEmpty())
        assertEquals(0, briefing.quietCount)
        assertTrue(synthesizer.threadProposals(records, emptyList(), feedback, now).isEmpty())
    }

    @Test
    fun silentPendingProposalIsFoldedNotSurfaced() {
        val silent = ProactiveProposal(
            id = "silent-1",
            source = SignalSource.SCHEDULE,
            sourceLabel = "定时巡检",
            title = "今晚定时巡检简报",
            summary = "巡检完成",
            recommendedPrompt = "整理明天待办",
            level = AutonomyLevel.L1_SILENT,
            createdAt = now - 60_000L,
        )
        val briefing = synthesizer.synthesize(emptyList(), listOf(silent), null, now)
        assertTrue(briefing.focus.isEmpty())
        val folded = briefing.digestGroups.first { it.kind == DigestGroup.KIND_SILENT }
        assertEquals("proposal-silent-1", folded.id)
        assertEquals("定时巡检", folded.appLabel)
    }

    @Test
    fun pendingProposalCoversItsThreadWithoutDuplicatingTheBrief() {
        val records = listOf(
            record(text = "实验三 12月25日 23:59 截止", at = now - 60_000L),
        )
        val pending = ProactiveProposal(
            id = "hub-1",
            source = SignalSource.NOTIFICATION,
            sourceLabel = "学习通",
            title = "作业提醒",
            summary = "实时通知",
            recommendedPrompt = "帮我理一理",
            level = AutonomyLevel.L2_PROPOSE,
            createdAt = now - 30_000L,
            situation = "学习通发来作业提醒",
            conversationKey = "com.chaoxing.mobile|作业提醒",
            sourceApp = "com.chaoxing.mobile",
        )
        val briefing = synthesizer.synthesize(records, listOf(pending), null, now)
        assertEquals(1, briefing.focus.size)
        assertEquals("hub-1", briefing.focus.first().id)
        assertTrue(synthesizer.threadProposals(records, listOf(pending), null, now).isEmpty())
    }

    @Test
    fun storedBriefKeepsNarratedWordingWhenContentIsUnchanged() {
        val records = listOf(
            record(text = "实验三 12月25日 23:59 截止", at = now - 60_000L),
        )
        val candidate = synthesizer.threadProposals(records, emptyList(), null, now).single()
        val narrated = candidate.copy(situation = "AI 润色后的那句话", assistantPitch = "AI 润色后的建议")
        val sameAggregate = synthesizer.synthesize(records, listOf(narrated), null, now)
        assertEquals(1, sameAggregate.focus.size)
        assertEquals("AI 润色后的那句话", sameAggregate.focus.first().situation)
        assertEquals("AI 润色后的建议", sameAggregate.focus.first().assistantPitch)

        // A stale brief (older aggregate id) is superseded by the fresh candidate and folded away.
        val stale = narrated.copy(id = "brief-stale", createdAt = now - 20 * 60_000L)
        val refreshed = synthesizer.synthesize(records, listOf(stale), null, now)
        assertEquals(1, refreshed.focus.size)
        assertEquals(candidate.id, refreshed.focus.first().id)
        assertNotEquals(stale.id, refreshed.focus.first().id)
        assertTrue(refreshed.digestGroups.any { it.kind == DigestGroup.KIND_SILENT && it.id == "proposal-brief-stale" })
    }

    @Test
    fun threadProposalsAreStableAndCarryContext() {
        val records = listOf(
            record(text = "请参加班会 12月21日 19:00 教室 A101", at = now - 120_000L),
            record(pkg = "com.tencent.mm", app = "微信", thread = "妈妈", text = "晚上回来吃饭吗", at = now - 60_000L),
        )
        val first = synthesizer.threadProposals(records, emptyList(), null, now)
        val second = synthesizer.threadProposals(records, emptyList(), null, now)
        assertEquals(1, first.size)
        assertEquals(first.map { it.id }, second.map { it.id })
        val proposal = first.single()
        assertFalse(proposal.contextSummary.isBlank())
        assertTrue(proposal.recommendedPrompt.contains("班会"))
        assertEquals("com.chaoxing.mobile|作业提醒", proposal.conversationKey)
        assertTrue(proposal.suggestedActions.size in 2..3)
    }

    @Test
    fun emptyStateHeadlineIsCalm() {
        val briefing = synthesizer.synthesize(emptyList(), emptyList(), null, now)
        assertTrue(briefing.focus.isEmpty())
        assertTrue(briefing.digestGroups.isEmpty())
        assertEquals(0, briefing.reviewedCount)
        assertEquals(0, briefing.quietCount)
        assertEquals("最近很安静，没有需要你操心的事。", briefing.headline)
    }

    @Test
    fun recordsOutsideWindowsAreIgnored() {
        val records = listOf(
            record(text = "实验三 12月25日 23:59 截止", at = now - 30L * 3_600_000L),
        )
        val briefing = synthesizer.synthesize(records, emptyList(), null, now)
        assertTrue(briefing.focus.isEmpty())
        assertEquals(0, briefing.reviewedCount)
        assertTrue(briefing.digestGroups.isEmpty())
    }
}
