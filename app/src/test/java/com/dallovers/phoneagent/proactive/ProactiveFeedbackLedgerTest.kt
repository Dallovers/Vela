package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProactiveFeedbackLedgerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val app = "com.chaoxing.mobile"
    private val thread = "com.chaoxing.mobile|作业提醒"

    @Test
    fun dismissingAThreadDemotesOnlyThatThreadForTwelveHours() {
        val ledger = ProactiveFeedbackLedger()
        assertFalse(ledger.isDemoted(app, thread, now))
        ledger.recordDismissal(app, thread, now)
        assertTrue(ledger.isDemoted(app, thread, now + 1_000L))
        assertFalse(ledger.isDemoted(app, "com.chaoxing.mobile|签到提醒", now + 1_000L))
        assertFalse(ledger.isDemoted(app, thread, now + ProactiveFeedbackLedger.SAME_THREAD_WINDOW_MS + 1L))
    }

    @Test
    fun twoDismissalsFromSameAppDemoteTheWholeAppUntilAccepted() {
        val ledger = ProactiveFeedbackLedger()
        ledger.recordDismissal(app, "com.chaoxing.mobile|作业提醒", now)
        assertFalse(ledger.isDemoted(app, "com.chaoxing.mobile|签到提醒", now + 1_000L))
        ledger.recordDismissal(app, "com.chaoxing.mobile|签到提醒", now + 60_000L)
        assertTrue(ledger.isDemoted(app, "com.chaoxing.mobile|考试通知", now + 120_000L))
        assertEquals(2, ledger.dismissCount(app, now + 120_000L))

        // Accepting anything from the app clears the app-level demotion.
        ledger.recordAcceptance(app, "com.chaoxing.mobile|考试通知", now + 180_000L)
        assertFalse(ledger.isDemoted(app, "com.chaoxing.mobile|考试通知", now + 240_000L))
        // The dismissed thread itself stays demoted for its 12h window.
        assertTrue(ledger.isDemoted(app, "com.chaoxing.mobile|作业提醒", now + 240_000L))
    }

    @Test
    fun appDemotionExpiresAfterTwentyFourHours() {
        val ledger = ProactiveFeedbackLedger()
        ledger.recordDismissal(app, "t1", now)
        ledger.recordDismissal(app, "t2", now + 1_000L)
        assertTrue(ledger.isDemoted(app, "t3", now + 2_000L))
        assertFalse(ledger.isDemoted(app, "t3", now + ProactiveFeedbackLedger.APP_WINDOW_MS + 2_000L))
    }

    @Test
    fun acceptanceAloneNeverDemotes() {
        val ledger = ProactiveFeedbackLedger()
        ledger.recordAcceptance(app, thread, now)
        assertFalse(ledger.isDemoted(app, thread, now))
        assertFalse(ledger.isDemoted("com.tencent.mm", "com.tencent.mm|妈妈", now))
    }

    @Test
    fun explicitMuteKeepsThreadOrAppSilentBeyondWindowsUntilRestored() {
        val ledger = ProactiveFeedbackLedger()
        ledger.muteThread(app, thread, "学习通 · 作业提醒", now)
        assertTrue(ledger.isDemoted(app, thread, now + 30 * ProactiveFeedbackLedger.APP_WINDOW_MS))
        assertFalse(ledger.isDemoted(app, "com.chaoxing.mobile|签到提醒", now))
        assertEquals("学习通 · 作业提醒", ledger.mutePreferences().single().label)

        ledger.muteApp("com.tencent.mm", "微信", now)
        assertTrue(ledger.isDemoted("com.tencent.mm", "com.tencent.mm|妈妈", now + 1_000L))
        assertEquals(2, ledger.mutePreferences().size)

        // Restoring one target leaves the other mute in place.
        ledger.restoreMute(app, thread)
        assertFalse(ledger.isDemoted(app, thread, now + 1_000L))
        assertTrue(ledger.isDemoted("com.tencent.mm", "com.tencent.mm|妈妈", now + 1_000L))
        ledger.restoreMute("com.tencent.mm", "")
        assertFalse(ledger.isDemoted("com.tencent.mm", "com.tencent.mm|妈妈", now + 1_000L))
        assertTrue(ledger.mutePreferences().isEmpty())
    }

    @Test
    fun mutesSurviveReloadAndRestoreAlsoClearsOldDismissals() {
        val file = File(temp.root, "mutes.json")
        val ledger = ProactiveFeedbackLedger(file)
        ledger.recordDismissal(app, thread, now)
        ledger.muteThread(app, thread, "学习通 · 作业提醒", now + 1_000L)

        val reloaded = ProactiveFeedbackLedger(file)
        assertTrue(reloaded.isDemoted(app, thread, now + 30 * ProactiveFeedbackLedger.APP_WINDOW_MS))
        val pref = reloaded.mutePreferences().single()
        assertEquals(app, pref.sourceApp)
        assertEquals(thread, pref.conversationKey)
        assertFalse(pref.appOnly)

        reloaded.restoreMute(pref.sourceApp, pref.conversationKey)
        val after = ProactiveFeedbackLedger(file)
        assertTrue(after.mutePreferences().isEmpty())
        assertFalse(after.isDemoted(app, thread, now + 2_000L))
        assertEquals(0, after.events.value.count { it.kind == FeedbackEvent.KIND_MUTE })
    }

    @Test
    fun feedbackSurvivesReloadFromDisk() {
        val file = File(temp.root, "feedback.json")
        val ledger = ProactiveFeedbackLedger(file)
        ledger.recordDismissal(app, thread, now)
        ledger.recordAcceptance(app, "com.chaoxing.mobile|签到提醒", now + 1_000L)
        val reloaded = ProactiveFeedbackLedger(file)
        assertEquals(2, reloaded.events.value.size)
        assertTrue(reloaded.isDemoted(app, thread, now + 2_000L))
        assertTrue(reloaded.events.value.any { it.kind == FeedbackEvent.KIND_ACCEPT })
        reloaded.clear()
        assertEquals(0, ProactiveFeedbackLedger(file).events.value.size)
    }
}
