package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProposalFeedbackPersistenceTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun countsSurviveReload() {
        val file = File(temp.root, "feedback.json")
        val tracker = ProposalFeedbackTracker(storageFile = file)
        repeat(3) { tracker.record("XX群", "作业通知", FeedbackKind.DISMISSED) }

        val reloaded = ProposalFeedbackTracker(storageFile = file)
        val bucket = reloaded.bucketOf("XX群", "作业通知")
        assertEquals(3, bucket?.dismissed)
        assertEquals(1, reloaded.detectNoiseInsights().size)
    }

    @Test
    fun streakSurviveReload() {
        val file = File(temp.root, "streak.json")
        ProposalFeedbackTracker(storageFile = file).record("A", "t", FeedbackKind.DISMISSED)
        ProposalFeedbackTracker(storageFile = file).record("A", "t", FeedbackKind.DISMISSED)
        val reloaded = ProposalFeedbackTracker(storageFile = file)
        reloaded.record("A", "t", FeedbackKind.DISMISSED)
        assertEquals(1, reloaded.detectNoiseInsights().size)
    }

    @Test
    fun approvalResetsPersistedStreak() {
        val file = File(temp.root, "reset.json")
        val t = ProposalFeedbackTracker(storageFile = file)
        t.record("A", "t", FeedbackKind.DISMISSED)
        t.record("A", "t", FeedbackKind.DISMISSED)
        t.record("A", "t", FeedbackKind.APPROVED)
        val reloaded = ProposalFeedbackTracker(storageFile = file)
        reloaded.record("A", "t", FeedbackKind.DISMISSED)
        reloaded.record("A", "t", FeedbackKind.DISMISSED)
        assertTrue(reloaded.detectNoiseInsights().isEmpty())
    }

    @Test
    fun noArgConstructorStillInMemoryOnly() {
        val tracker = ProposalFeedbackTracker()
        tracker.record("A", "t", FeedbackKind.DISMISSED)
        assertEquals(1, tracker.bucketOf("A", "t")?.dismissed)
        // A fresh no-arg tracker has no state — proves no static/global leak.
        assertTrue(ProposalFeedbackTracker().bucketOf("A", "t") == null)
    }

    @Test
    fun clearPersistsEmptyState() {
        val file = File(temp.root, "clear.json")
        val tracker = ProposalFeedbackTracker(storageFile = file)
        tracker.record("A", "t", FeedbackKind.DISMISSED)
        tracker.clear()
        val reloaded = ProposalFeedbackTracker(storageFile = file)
        assertTrue(reloaded.bucketOf("A", "t") == null)
    }
}
