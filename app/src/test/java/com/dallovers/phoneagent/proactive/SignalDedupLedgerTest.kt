package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SignalDedupLedgerTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun duplicateWithinWindowThenExpires() {
        val ledger = SignalDedupLedger(null)
        val t0 = 1_000_000L
        assertFalse(ledger.isDuplicate("key", t0, 10_000L))
        ledger.remember("key", "scope", t0)
        assertTrue(ledger.isDuplicate("key", t0 + 9_999L, 10_000L))
        assertFalse(ledger.isDuplicate("key", t0 + 10_000L, 10_000L))
        assertTrue(ledger.isDuplicate("key", t0, 10_000L))
        // Clock moving backwards must not extend a window.
        assertFalse(ledger.isDuplicate("key", t0 - 5L, 10_000L))
    }

    @Test
    fun cooldownIsIndependentPerScope() {
        val ledger = SignalDedupLedger(null)
        val t0 = 5_000L
        ledger.remember("a", "notification:app.one", t0)
        assertTrue(ledger.inCooldown("notification:app.one", t0 + 500L, 2_000L))
        assertFalse(ledger.inCooldown("notification:app.two", t0 + 500L, 2_000L))
        assertFalse(ledger.inCooldown("notification:app.one", t0 + 2_000L, 2_000L))
    }

    @Test
    fun pruneDropsExpiredAndCapsSize() {
        val ledger = SignalDedupLedger(null)
        for (i in 0 until 12) ledger.remember("k$i", "s", 1_000L + i)
        assertEquals(12, ledger.size())
        ledger.prune(now = 1_011L, windowMs = 100_000L)
        assertEquals(12, ledger.size())
        ledger.prune(now = 1_511L, windowMs = 501L)
        // k0..k10 are older than 501ms; only k11 (at 1011) survives.
        assertEquals(1, ledger.size())
        assertTrue(ledger.isDuplicate("k11", 1_511L, 501L))
        assertFalse(ledger.isDuplicate("k0", 1_511L, 501L))
    }

    @Test
    fun ledgerPersistsAcrossInstances() {
        val file = File(temp.root, "dedup.json")
        val ledger = SignalDedupLedger(file)
        ledger.remember("abc", "notification:com.chaoxing.mobile", 10_000L)
        val reloaded = SignalDedupLedger(file)
        assertTrue(reloaded.isDuplicate("abc", 11_000L, 60_000L))
        assertTrue(reloaded.inCooldown("notification:com.chaoxing.mobile", 11_000L, 60_000L))
        assertFalse(reloaded.isDuplicate("abc", 80_000L, 60_000L))
        reloaded.clear()
        assertEquals(0, SignalDedupLedger(file).size())
    }
}
