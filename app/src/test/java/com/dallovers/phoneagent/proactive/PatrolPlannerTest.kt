package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class PatrolPlannerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val spec = PatrolSpec("rule-nightly-secondary", 20, 0)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun runsOncePerDailyBucket() {
        val planner = PatrolPlanner(zone)
        val first = planner.due(spec, at(2026, 12, 20, 20, 5), lastBucketKey = null)
        assertNotNull(first)
        assertEquals("2026-12-20@20:00", first!!.bucketKey)
        assertEquals(at(2026, 12, 20, 20, 0), first.scheduledAt)
        assertEquals(5 * 60_000L, first.delayMs)
        assertNull(planner.delayedNote(first))

        // Same bucket again (worker fired twice / device rebooted): idempotent.
        assertNull(planner.due(spec, at(2026, 12, 20, 20, 20), lastBucketKey = first.bucketKey))
        assertNull(planner.due(spec, at(2026, 12, 20, 23, 55), lastBucketKey = first.bucketKey))
        // Next day's occurrence is due again.
        val nextDay = planner.due(spec, at(2026, 12, 21, 20, 1), lastBucketKey = first.bucketKey)
        assertEquals("2026-12-21@20:00", nextDay!!.bucketKey)
    }

    @Test
    fun beforeScheduledTimeOnlyCatchesUpMissedPreviousDay() {
        val planner = PatrolPlanner(zone)
        assertNull(planner.due(spec, at(2026, 12, 20, 9, 0), lastBucketKey = "2026-12-19@20:00"))
        val catchUp = planner.due(spec, at(2026, 12, 20, 9, 0), lastBucketKey = null)
        assertNotNull(catchUp)
        assertEquals("2026-12-19@20:00", catchUp!!.bucketKey)
        assertEquals(13 * 60 * 60_000L, catchUp.delayMs)
        assertTrue(planner.delayedNote(catchUp)!!.contains("手机离线了约 13 小时"))
    }

    @Test
    fun delayedNoteMentionsOfflineDuration() {
        val planner = PatrolPlanner(zone)
        val late = planner.due(spec, at(2026, 12, 20, 21, 30), lastBucketKey = null)!!
        val note = planner.delayedNote(late)!!
        assertTrue(note.contains("手机离线了约 1 小时 30 分钟"))
        assertTrue(note.contains("已延后补上"))
        val justLate = PatrolRun("r", "b", at(2026, 12, 20, 20, 0), at(2026, 12, 20, 20, 5))
        assertNull(planner.delayedNote(justLate))
    }

    @Test
    fun nextOccurrenceIsStrictlyInTheFuture() {
        val planner = PatrolPlanner(zone)
        assertEquals(at(2026, 12, 20, 20, 0), planner.nextOccurrence(spec, at(2026, 12, 20, 19, 59)))
        assertEquals(at(2026, 12, 21, 20, 0), planner.nextOccurrence(spec, at(2026, 12, 20, 20, 0)))
        assertEquals(at(2026, 12, 21, 20, 0), planner.nextOccurrence(spec, at(2026, 12, 20, 23, 0)))
    }

    @Test
    fun specParsesTimeFromRuleDetailWithDefault() {
        val defaultRule = ProactiveRule(title = "每晚巡检", source = SignalSource.SCHEDULE, detail = "每晚 20:00 副屏静默巡检")
        assertEquals(PatrolSpec(defaultRule.id, 20, 0), PatrolSpec.fromRule(defaultRule))
        val custom = ProactiveRule(title = "早读巡检", source = SignalSource.SCHEDULE, detail = "每天早上 7:30 检查作业")
        assertEquals(PatrolSpec(custom.id, 7, 30), PatrolSpec.fromRule(custom))
        val vague = ProactiveRule(title = "自定义", source = SignalSource.SCHEDULE, detail = "帮我定时巡检一下")
        assertEquals(PatrolSpec(vague.id, 20, 0), PatrolSpec.fromRule(vague))
        val invalid = ProactiveRule(title = "越界", source = SignalSource.SCHEDULE, detail = "25:99 巡检")
        assertEquals(PatrolSpec(invalid.id, 20, 0), PatrolSpec.fromRule(invalid))
    }

    @Test
    fun ledgerPersistsBucketAndDelaysAcrossInstances() {
        val file = File(temp.root, "patrol.json")
        val planner = PatrolPlanner(zone)
        val ledger = PatrolLedger(file)
        assertNull(ledger.lastBucket(spec.ruleId))
        val run = planner.due(spec, at(2026, 12, 20, 21, 10), lastBucketKey = null)!!
        ledger.record(run, planner)
        assertEquals("2026-12-20@20:00", ledger.lastBucket(spec.ruleId))
        assertEquals(1, ledger.pendingDelays().size)

        val reloaded = PatrolLedger(file)
        assertEquals("2026-12-20@20:00", reloaded.lastBucket(spec.ruleId))
        assertNull(planner.due(spec, at(2026, 12, 20, 22, 0), reloaded.lastBucket(spec.ruleId)))
        assertEquals(1, reloaded.pendingDelays().size)

        reloaded.retainRules(setOf("other-rule"))
        assertNull(PatrolLedger(file).lastBucket(spec.ruleId))

        reloaded.clearDelays()
        assertTrue(PatrolLedger(file).pendingDelays().isEmpty())
    }

    @Test
    fun inMemoryLedgerWorksWithoutFile() {
        val planner = PatrolPlanner(zone)
        val ledger = PatrolLedger(null)
        val run = planner.due(spec, at(2026, 12, 20, 20, 0), null)!!
        ledger.record(run, planner)
        assertEquals(run.bucketKey, ledger.lastBucket(spec.ruleId))
        assertFalse(ledger.pendingDelays().isNotEmpty())
    }
}
