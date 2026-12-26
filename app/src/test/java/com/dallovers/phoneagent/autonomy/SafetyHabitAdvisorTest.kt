package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SafetyHabitAdvisorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val profile = OwnerMemoryProfile()

    private fun advisor(tracker: SafetyDecisionTracker, file: File = File(temp.root, "habits.json")) =
        SafetyHabitAdvisor(tracker, file)

    @Test
    fun threeOrdinaryAllowsSuggestRelaxingToSecondary() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d1.json"))
        repeat(3) {
            assertTrue(tracker.record("微信", ActionKind.READ_CONTENT, allowed = true, nowMillis = now))
        }
        val suggestions = advisor(tracker).suggestions(profile, now)
        assertEquals(1, suggestions.size)
        assertEquals(SafetyHabitSuggestion.Kind.RELAX_TO_SECONDARY, suggestions.first().kind)
        assertTrue(suggestions.first().reason.contains("连续 3 次放行"))
        assertTrue(suggestions.first().reason.contains("微信"))
    }

    @Test
    fun twoCancelsSuggestTighteningToAsk() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d2.json"))
        repeat(2) {
            assertTrue(tracker.record("计算器", ActionKind.OPEN_APP, allowed = false, nowMillis = now))
        }
        val suggestions = advisor(tracker).suggestions(profile, now)
        assertEquals(1, suggestions.size)
        assertEquals(SafetyHabitSuggestion.Kind.TIGHTEN_TO_ASK, suggestions.first().kind)
        assertTrue(suggestions.first().reason.contains("连续 2 次取消"))
    }

    @Test
    fun highRiskRedLinesNeverCountEvenAfterTenAllows() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d3.json"))
        ActionKind.HIGH_RISK.forEach { kind ->
            repeat(10) {
                assertFalse("红线 $kind 被统计了", tracker.record("微信", kind, allowed = true, nowMillis = now))
            }
        }
        assertTrue(tracker.streaks("微信").consecutiveAllow == 0)
        assertTrue(advisor(tracker).suggestions(profile, now).isEmpty())
    }

    @Test
    fun sensitiveFileReadIsRedLineAndNeverCounted() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d4.json"))
        repeat(10) {
            assertFalse(tracker.record("文件工具", ActionKind.READ_CONTENT, allowed = true, sensitiveFile = true, nowMillis = now))
        }
        assertTrue(advisor(tracker).suggestions(profile, now).isEmpty())
    }

    @Test
    fun dismissStartsSevenDayCooldown() {
        val file = File(temp.root, "d5.json")
        val habitFile = File(temp.root, "h5.json")
        val tracker = SafetyDecisionTracker(file)
        repeat(3) { tracker.record("微信", ActionKind.READ_CONTENT, allowed = true, nowMillis = now) }
        val adv = advisor(tracker, habitFile)
        val suggestion = adv.suggestions(profile, now).first()
        adv.dismiss(suggestion, now)
        assertTrue(adv.suggestions(profile, now + 6 * 24 * 3600_000L).isEmpty())
        assertTrue(adv.suggestions(profile, now + 8 * 24 * 3600_000L).isNotEmpty())
        // Cooldown survives reload.
        assertTrue(advisor(tracker, habitFile).suggestions(profile, now + 6 * 24 * 3600_000L).isEmpty())
    }

    @Test
    fun applyWritesPolicyAndClearsSuggestion() {
        val habitFile = File(temp.root, "h6.json")
        val tracker = SafetyDecisionTracker(File(temp.root, "d6.json"))
        val store = OwnerMemoryStore(File(temp.root, "owner.json"))
        repeat(3) { tracker.record("微信", ActionKind.READ_CONTENT, allowed = true, nowMillis = now) }
        val adv = advisor(tracker, habitFile)
        val suggestion = adv.suggestions(store.profile.value, now).first()
        adv.apply(suggestion, store)
        val rule = store.profile.value.appRules.first { it.id == suggestion.ruleId }
        assertEquals(AppRulePolicy.ALLOW_SECONDARY, rule.policy)
        assertTrue(adv.suggestions(store.profile.value, now).isEmpty())
    }

    @Test
    fun alreadyAllowedSecondaryNeverSuggestsRelaxAgain() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d7.json"))
        repeat(5) { tracker.record("学习通", ActionKind.READ_CONTENT, allowed = true, nowMillis = now) }
        val p = profile.copy(appRules = profile.appRules.map {
            if (it.appName == "学习通") it.copy(policy = AppRulePolicy.ALLOW_SECONDARY) else it
        })
        assertTrue(advisor(tracker).suggestions(p, now).isEmpty())
    }

    @Test
    fun alreadyAskBeforeActionNeverSuggestsTightenAgain() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d8.json"))
        repeat(5) { tracker.record("计算器", ActionKind.OPEN_APP, allowed = false, nowMillis = now) }
        val p = profile.copy(appRules = profile.appRules.map {
            if (it.appName == "计算器") it.copy(policy = AppRulePolicy.ASK_BEFORE_ACTION) else it
        })
        assertTrue(advisor(tracker).suggestions(p, now).isEmpty())
    }

    @Test
    fun opposingDecisionResetsStreak() {
        val tracker = SafetyDecisionTracker(File(temp.root, "d9.json"))
        repeat(3) { tracker.record("微信", ActionKind.READ_CONTENT, allowed = true, nowMillis = now) }
        tracker.record("微信", ActionKind.READ_CONTENT, allowed = false, nowMillis = now)
        assertEquals(0, tracker.streaks("微信").consecutiveAllow)
        assertEquals(1, tracker.streaks("微信").consecutiveDeny)
        assertTrue(advisor(tracker).suggestions(profile, now).isEmpty())
    }

    @Test
    fun decisionsPersistAcrossReload() {
        val file = File(temp.root, "d10.json")
        val tracker = SafetyDecisionTracker(file)
        repeat(3) { tracker.record("微信", ActionKind.READ_CONTENT, allowed = true, nowMillis = now) }
        val reloaded = SafetyDecisionTracker(file)
        assertEquals(3, reloaded.streaks("微信").consecutiveAllow)
        assertEquals(1, advisor(reloaded).suggestions(profile, now).size)
    }
}
