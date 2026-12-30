package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v13: pure-JVM onboarding / 3-step spotlight progress, zero personal data. */
class OnboardingProgressStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_796_500_000_000L

    private fun store(name: String = "onboarding.json") = OnboardingProgressStore(File(temp.root, name))

    @Test
    fun freshStoreStartsAtVersionZero() {
        val s = store().state()
        assertEquals(0, s.completedVersion)
        assertEquals(0, s.lastStepIndex)
        assertFalse(s.spotlightDone)
        assertFalse(s.skippedSecondaryGuide)
        assertEquals(0L, s.dismissedAtMillis)
        assertFalse(s.isCompleted)
        assertEquals(3, s.spotlightStepCount)
    }

    @Test
    fun markStepNeverRegressesAndCompletesSpotlight() {
        val s = store()
        s.markStep(1, now)
        s.markStep(2, now + 1000L)
        s.markStep(0, now + 2000L)
        assertEquals(2, s.state().lastStepIndex)
        assertFalse(s.state().spotlightDone)

        s.markStep(3, now + 3000L)
        assertEquals(3, s.state().lastStepIndex)
        assertTrue(s.state().spotlightDone)
    }

    @Test
    fun markSpotlightDoneSetsStepToThree() {
        val s = store()
        s.markSpotlightDone(now)
        assertEquals(3, s.state().lastStepIndex)
        assertTrue(s.state().spotlightDone)
    }

    @Test
    fun skipSecondaryGuidePersists() {
        val s = store()
        s.skipSecondaryGuide(now)
        assertTrue(s.state().skippedSecondaryGuide)
        assertTrue(OnboardingProgressStore(File(temp.root, "onboarding.json")).state().skippedSecondaryGuide)
    }

    @Test
    fun completeAndDismissPersistVersionAndTimestamp() {
        val s = store()
        s.complete(nowMillis = now)
        s.dismiss(nowMillis = now + 5000L)
        val state = s.state()
        assertTrue(state.isCompleted)
        assertEquals(OnboardingProgressStore.CURRENT_VERSION, state.completedVersion)
        assertEquals(now + 5000L, state.dismissedAtMillis)
    }

    @Test
    fun statePersistsAcrossInstances() {
        val file = File(temp.root, "shared.json")
        OnboardingProgressStore(file).markStep(2, now)
        val reloaded = OnboardingProgressStore(file).state()
        assertEquals(2, reloaded.lastStepIndex)
        assertFalse(reloaded.spotlightDone)
    }

    @Test
    fun corruptedAndWrongVersionJsonDegradeSafely() {
        val bad = File(temp.root, "bad.json")
        bad.writeText("{not-json", Charsets.UTF_8)
        assertEquals(0, OnboardingProgressStore(bad).state().lastStepIndex)

        val wrong = File(temp.root, "wrong.json")
        wrong.writeText("""{"schemaVersion":99,"completedVersion":7,"lastStepIndex":99}""", Charsets.UTF_8)
        assertEquals(0, OnboardingProgressStore(wrong).state().completedVersion)
        assertEquals(0, OnboardingProgressStore(wrong).state().lastStepIndex)

        val outOfRange = File(temp.root, "range.json")
        outOfRange.writeText("""{"schemaVersion":1,"lastStepIndex":-5,"completedVersion":-1}""", Charsets.UTF_8)
        val clamped = OnboardingProgressStore(outOfRange).state()
        assertEquals(0, clamped.lastStepIndex)
        assertEquals(0, clamped.completedVersion)
    }

    @Test
    fun persistedJsonContainsOnlyAllowedNumericKeys() {
        val file = File(temp.root, "keys.json")
        val s = OnboardingProgressStore(file)
        s.markStep(1, now)
        s.skipSecondaryGuide(now)
        s.dismiss(now)
        val root = JSONObject(file.readText(Charsets.UTF_8))
        root.keys().forEach { key ->
            assertTrue("出现非白名单字段：$key", key in OnboardingProgressStore.ALLOWED_KEYS)
            assertTrue("字段值必须是数字或布尔：$key", root.get(key) is Number || root.get(key) is Boolean)
        }
        assertFalse(file.readText(Charsets.UTF_8).contains("SECRET"))
    }

    @Test
    fun resetClearsProgress() {
        val s = store()
        s.complete(nowMillis = now)
        s.reset()
        assertEquals(0, s.state().completedVersion)
        assertEquals(0L, s.state().dismissedAtMillis)
    }
}
