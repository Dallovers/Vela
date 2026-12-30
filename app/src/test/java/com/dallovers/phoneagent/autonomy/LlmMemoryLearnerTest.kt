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

class LlmMemoryLearnerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val profile = OwnerMemoryProfile(identityNote = "小陈", quietHours = "22:00 - 07:30")

    private val goodJson = """
        {
          "candidates": [
            {"field":"IDENTITY_NOTE","proposedValue":"老王","reason":"改称呼","confidence":0.95,"isUpdate":true},
            {"field":"APP_RULE","proposedValue":"广告通知","reason":"屏蔽","appRulePolicy":"BLOCK_AUTO"}
          ],
          "shortTerm": [
            {"content":"下周二考高数","topic":"考试","ttlDays":3}
          ]
        }
    """.trimIndent()

    @Test
    fun modelExtractsUpdateCandidateAndShortTerm() {
        val learner = LlmMemoryLearner(client = FakeClient(goodJson))
        val now = 1_000_000L
        val result = learner.extract("别叫我小陈了改叫老王，下周二考高数", profile, now)
        val nick = result.candidates.first { it.field == MemoryField.IDENTITY_NOTE }
        assertEquals("老王", nick.proposedValue)
        assertTrue(nick.isUpdate)
        val block = result.candidates.first { it.field == MemoryField.APP_RULE }
        assertEquals(AppRulePolicy.BLOCK_AUTO, block.appRulePolicy)
        assertEquals(1, result.shortTermMemories.size)
        assertEquals("下周二考高数", result.shortTermMemories[0].content)
        assertEquals(now + 3 * 24 * 60 * 60 * 1000L, result.shortTermMemories[0].expiresAt)
    }

    @Test
    fun noClientFallsBackToRegex() {
        val learner = LlmMemoryLearner(client = null)
        val result = learner.extract("叫我小陈", profile)
        assertTrue(result.candidates.any { it.proposedValue == "小陈" })
    }

    @Test
    fun fallbackCatchesNicknameUpdateWithoutModel() {
        val learner = LlmMemoryLearner(client = null)
        val result = learner.extract("别叫我小陈了，以后叫老王", profile)
        val nick = result.candidates.first { it.field == MemoryField.IDENTITY_NOTE }
        assertEquals("老王", nick.proposedValue)
        assertTrue(nick.isUpdate)
    }

    @Test
    fun thrownExceptionFallsBack() {
        val learner = LlmMemoryLearner(client = ThrowingClient())
        val result = learner.extract("叫我小陈", profile)
        assertTrue(result.candidates.any { it.proposedValue == "小陈" })
    }

    @Test
    fun blankOutputFallsBack() {
        val learner = LlmMemoryLearner(client = FakeClient("  "))
        val result = learner.extract("叫我小陈", profile)
        assertTrue(result.candidates.any { it.proposedValue == "小陈" })
    }

    @Test
    fun malformedJsonFallsBack() {
        val learner = LlmMemoryLearner(client = FakeClient("{bad json"))
        val result = learner.extract("叫我小陈", profile)
        assertTrue(result.candidates.any { it.proposedValue == "小陈" })
    }

    @Test
    fun emptyModelResultFallsBackToBase() {
        val learner = LlmMemoryLearner(client = FakeClient("""{"candidates":[],"shortTerm":[]}"""))
        val result = learner.extract("叫我小陈", profile)
        assertTrue(result.candidates.any { it.proposedValue == "小陈" })
    }

    @Test
    fun applyCandidateWithIsUpdateOverwritesNickname() {
        val store = OwnerMemoryStore(File(temp.root, "m.json"))
        store.updateBasicProfile("小陈", "", "Documents/Vela")
        assertFalse(applyCandidate(store, MemoryCandidate(MemoryField.IDENTITY_NOTE, "老王", "test")))
        assertTrue(applyCandidate(store, MemoryCandidate(MemoryField.IDENTITY_NOTE, "老王", "test", isUpdate = true)))
        assertEquals("老王", store.profile.value.identityNote)
    }

    private class FakeClient(private val reply: String?) : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = reply
    }

    private class ThrowingClient : LlmTextClient {
        override fun complete(prompt: String, timeoutMs: Long): String? = throw IllegalStateException("boom")
    }
}

class ShortTermMemoryStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun survivesReload() {
        val file = File(temp.root, "short.json")
        val store = ShortTermMemoryStore(file)
        store.add(ShortTermMemoryItem("下周二考高数", "考试", expiresAt = 0))
        val reloaded = ShortTermMemoryStore(file)
        assertEquals(1, reloaded.all().size)
        assertEquals("下周二考高数", reloaded.all()[0].content)
    }

    @Test
    fun expiredItemsArePurged() {
        val now = 10_000L
        val store = ShortTermMemoryStore(File(temp.root, "exp.json"))
        store.add(ShortTermMemoryItem("过期近况", "近况", createdAt = 0, expiresAt = now - 1), nowMillis = now)
        assertTrue(store.all(now).isEmpty())
    }

    @Test
    fun promptLinesExcludeExpired() {
        val now = 10_000L
        val store = ShortTermMemoryStore(File(temp.root, "p.json"))
        store.add(ShortTermMemoryItem("有效", "考试", createdAt = 0, expiresAt = now + 5000), nowMillis = now)
        store.add(ShortTermMemoryItem("过期", "近况", createdAt = 0, expiresAt = now - 1), nowMillis = now)
        val lines = store.promptLines(now)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("有效"))
    }

    @Test
    fun duplicateTopicContentIsReplacedNotStacked() {
        val store = ShortTermMemoryStore(File(temp.root, "dup.json"))
        store.add(ShortTermMemoryItem("赶计划书", "项目"))
        store.add(ShortTermMemoryItem("赶计划书", "项目"))
        assertEquals(1, store.all().size)
    }

    @Test
    fun clearRemovesAll() {
        val store = ShortTermMemoryStore(File(temp.root, "c.json"))
        store.add(ShortTermMemoryItem("a", "x"))
        store.clear()
        assertTrue(store.all().isEmpty())
    }
}
