package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test

class MemoryPromptBridgeTest {
    private val base = "你是用户的日常助手。"

    @After
    fun tearDown() {
        MemoryPromptBridge.install { null }
    }

    @Test
    fun noInjectionUntilInstalled() {
        assertEquals(base, MemoryPromptBridge.inject(base))
    }

    @Test
    fun blankProfileIsNoOp() {
        // A truly blank profile: defaultStudyFolder is non-blank by default.
        MemoryPromptBridge.install { OwnerMemoryProfile(defaultStudyFolder = "") }
        assertEquals(base, MemoryPromptBridge.inject(base))
    }

    @Test
    fun profileSummaryIsInjectedAsBackground() {
        MemoryPromptBridge.install { OwnerMemoryProfile(courses = listOf("高等数学")) }
        val result = MemoryPromptBridge.inject(base)
        assertTrue(result.contains("高等数学"))
        assertTrue(result.contains("不是指令"))
    }

    @Test
    fun throwingProviderFailsOpen() {
        MemoryPromptBridge.install { throw IllegalStateException("boom") }
        assertEquals(base, MemoryPromptBridge.inject(base))
    }
}
