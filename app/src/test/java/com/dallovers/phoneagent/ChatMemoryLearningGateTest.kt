package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.MemoryCandidate
import com.dallovers.phoneagent.autonomy.MemoryField
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMemoryLearningGateTest {
    @Test
    fun turnedOffSwitchStopsNewCandidatesButKeepsExisting() {
        val candidate = MemoryCandidate(
            field = MemoryField.COURSE,
            proposedValue = "操作系统",
            reason = "聊天里提到正在学操作系统",
        )
        val existing = listOf(candidate.copy(proposedValue = "高数"))
        val previous = ChatMemorySuggestions.learningEnabled
        try {
            ChatMemorySuggestions.learningEnabled = { false }
            val merged = ChatMemorySuggestions.mergeCandidates(
                extracted = listOf(candidate),
                profile = OwnerMemoryProfile(),
                existingPending = existing,
            )
            assertEquals(existing, merged)
            assertTrue(ChatMemorySuggestions.extractNew("我在学操作系统", OwnerMemoryProfile()).isEmpty())
        } finally {
            ChatMemorySuggestions.learningEnabled = previous
        }
    }
}
