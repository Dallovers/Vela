package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryAutoLearnerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun store() = OwnerMemoryStore(File(temp.root, "memory.json"))

    @Test
    fun extractsCallMeAsIdentityNote() {
        val candidates = MemoryAutoLearner().extract("叫我小陈就行")
        assertTrue(candidates.any { it.field == MemoryField.IDENTITY_NOTE && it.proposedValue == "小陈" })
    }

    @Test
    fun extractsCoursesFromConversation() {
        val candidates = MemoryAutoLearner().extract("我这学期有机器学习和操作系统")
        val courses = candidates.filter { it.field == MemoryField.COURSE }.map { it.proposedValue }
        assertTrue(courses.contains("机器学习"))
        assertTrue(courses.contains("操作系统"))
    }

    @Test
    fun extractsQuietHours() {
        val candidates = MemoryAutoLearner().extract("以后晚上 10 点半后别弹非紧急提醒")
        assertTrue(candidates.any { it.field == MemoryField.QUIET_HOURS && it.proposedValue.startsWith("22:") })
    }

    @Test
    fun extractsIgnoreAppRule() {
        val candidates = MemoryAutoLearner().extract("外卖和广告通知直接忽略")
        val apps = candidates.filter { it.field == MemoryField.APP_RULE }
        assertTrue(apps.isNotEmpty())
        assertTrue(apps.all { it.appRulePolicy == AppRulePolicy.BLOCK_AUTO })
    }

    @Test
    fun emptyMessageYieldsNoCandidates() {
        assertTrue(MemoryAutoLearner().extract("").isEmpty())
    }

    @Test
    fun applyCandidateAddsCourseOnce() {
        val s = store()
        val candidate = MemoryCandidate(MemoryField.COURSE, "机器学习", "测试", 0.9f)
        assertTrue(applyCandidate(s, candidate))
        assertTrue(s.profile.value.courses.contains("机器学习"))
        assertFalse("duplicate course must not be appended", applyCandidate(s, candidate))
        assertEquals(1, s.profile.value.courses.size)
    }

    @Test
    fun applyCandidateDoesNotOverwriteExistingIdentity() {
        val s = store()
        s.updateBasicProfile("原设定", "", "Documents/Vela")
        val candidate = MemoryCandidate(MemoryField.IDENTITY_NOTE, "小陈", "测试", 0.9f)
        assertFalse(applyCandidate(s, candidate))
        assertEquals("原设定", s.profile.value.identityNote)
    }

    @Test
    fun applyCandidateAddsHabitRuleWithoutDuplicate() {
        val s = store()
        val candidate = MemoryCandidate(
            field = MemoryField.HABIT_RULE,
            proposedValue = "每周五晚上",
            actionText = "整理本周作业清单",
            reason = "测试",
            confidence = 0.8f,
        )
        assertTrue(applyCandidate(s, candidate))
        assertFalse(applyCandidate(s, candidate))
        assertEquals(1, s.profile.value.habitRules.size)
    }

    @Test
    fun applyCandidateAddsAppRuleOnce() {
        val s = store()
        val candidate = MemoryCandidate(
            field = MemoryField.APP_RULE,
            proposedValue = "广告推销",
            reason = "测试",
            appRulePolicy = AppRulePolicy.BLOCK_AUTO,
        )
        val before = s.profile.value.appRules.size // defaults already include 4 rules
        assertTrue(applyCandidate(s, candidate))
        assertFalse(applyCandidate(s, candidate))
        assertEquals(before + 1, s.profile.value.appRules.size)
    }
}

class ProposalFeedbackTrackerTest {
    @Test
    fun threeDismissalsInARowProduceOneNoiseInsight() {
        val tracker = ProposalFeedbackTracker(ignoreThreshold = 3)
        repeat(3) { tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED) }
        val insights = tracker.detectNoiseInsights()
        assertEquals(1, insights.size)
        assertEquals("XX群", insights[0].sourceApp)
        assertTrue(insights[0].suggestedPrompt.contains("只收进今日简报"))
    }

    @Test
    fun insightFiresOnlyOnceAtThreshold() {
        val tracker = ProposalFeedbackTracker(ignoreThreshold = 3)
        repeat(3) { tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED) }
        assertEquals(1, tracker.detectNoiseInsights().size)
        tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED)
        assertTrue("no new insight beyond exact threshold", tracker.detectNoiseInsights().isEmpty())
    }

    @Test
    fun approvalResetsDismissalStreak() {
        val tracker = ProposalFeedbackTracker(ignoreThreshold = 3)
        tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED)
        tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED)
        tracker.record("XX群", "作业通知", FeedbackKind.APPROVED)
        tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED)
        tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED)
        assertTrue(tracker.detectNoiseInsights().isEmpty())
    }

    @Test
    fun differentTopicsTrackedSeparately() {
        val tracker = ProposalFeedbackTracker(ignoreThreshold = 3)
        repeat(3) { tracker.record("学习通", "作业", FeedbackKind.DISMISSED) }
        tracker.record("学习通", "签到", FeedbackKind.APPROVED)
        assertEquals(1, tracker.detectNoiseInsights().size)
        assertEquals("作业", tracker.detectNoiseInsights()[0].topic)
    }

    @Test
    fun chattedReactionResetsStreakToo() {
        val tracker = ProposalFeedbackTracker(ignoreThreshold = 3)
        tracker.record("A", "t", FeedbackKind.DISMISSED)
        tracker.record("A", "t", FeedbackKind.CHATTED)
        tracker.record("A", "t", FeedbackKind.DISMISSED)
        assertTrue(tracker.detectNoiseInsights().isEmpty())
    }
}
