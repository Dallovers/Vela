package com.dallovers.phoneagent

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.SignalSource
import com.dallovers.phoneagent.secondary.ExecutionChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VelaFoundationStoresTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun proactiveStorePersistsProposalsRulesAndLedger() {
        val file = File(temp.root, "proactive.json")
        val store = ProactiveStore(file)
        assertTrue(store.state.value.proposals.isEmpty())
        assertTrue(store.state.value.rules.isNotEmpty())

        store.addPracticeProposal()
        assertEquals(1, store.state.value.pendingProposals.size)
        val proposalId = store.state.value.pendingProposals.first().id

        store.markProposalStatus(proposalId, ProposalStatus.APPROVED, "测试批准")
        assertTrue(store.state.value.pendingProposals.isEmpty())
        assertEquals(1, store.state.value.completedProposals.size)
        assertEquals(1, store.state.value.actionLogs.size)

        store.addRule("课程通知捕获", SignalSource.NOTIFICATION, "识别作业截止时间", AutonomyLevel.L2_PROPOSE)
        val addedRule = store.state.value.rules.first { it.title == "课程通知捕获" }
        assertTrue(addedRule.enabled)
        store.toggleRule(addedRule.id, false)

        // Reload from disk and verify persistence
        val reloaded = ProactiveStore(file)
        assertEquals(1, reloaded.state.value.completedProposals.size)
        assertFalse(reloaded.state.value.rules.first { it.id == addedRule.id }.enabled)
        assertTrue(reloaded.state.value.actionLogs.size >= 3)
    }

    @Test
    fun ownerMemoryStorePersistsProfileSafetyAndHabits() {
        val file = File(temp.root, "owner_memory.json")
        val store = OwnerMemoryStore(file)

        store.updateBasicProfile("大一计算机", "高数、线代，数据结构", "Documents/Study")
        store.updateQuietPreferences("22:30 - 07:00", quietDuringFullscreen = true, nightIdleMaintenance = true)
        store.setPreferredChannel(ExecutionChannel.SECONDARY_DISPLAY)
        store.setApprovalMode(ApprovalPolicyMode.WHITELIST_SECONDARY_ONLY)
        store.addHabitRule("学习通发作业", "副屏读题并匹配课件")

        val firstRuleId = store.profile.value.appRules.first().id
        val initialPolicy = store.profile.value.appRules.first().policy
        store.cycleAppRulePolicy(firstRuleId)
        assertTrue(store.profile.value.appRules.first().policy != initialPolicy)

        // Reload from disk
        val reloaded = OwnerMemoryStore(file)
        val profile = reloaded.profile.value
        assertEquals("大一计算机", profile.identityNote)
        assertEquals(listOf("高数", "线代", "数据结构"), profile.courses)
        assertEquals("Documents/Study", profile.defaultStudyFolder)
        assertEquals(ExecutionChannel.SECONDARY_DISPLAY, profile.preferredChannel)
        assertEquals(ApprovalPolicyMode.WHITELIST_SECONDARY_ONLY, profile.approvalMode)
        assertEquals(1, profile.habitRules.size)
        assertTrue(profile.toPromptSummary().contains("数据结构"))
        assertTrue(profile.toPromptSummary().contains("副屏读题"))
    }

    @Test
    fun storesRecoverGracefullyFromCorruptedJson() {
        val badProactive = File(temp.root, "bad_proactive.json").apply { writeText("{not-json") }
        val badMemory = File(temp.root, "bad_memory.json").apply { writeText("corrupted") }

        val proactive = ProactiveStore(badProactive)
        val memory = OwnerMemoryStore(badMemory)

        assertTrue(proactive.state.value.rules.isNotEmpty())
        assertEquals(AppRulePolicy.ALLOW_SECONDARY, memory.profile.value.appRules.first().policy)
    }

    @Test
    fun userUploadedRegistryAndBinaryImportWorkCleanly() {
        val dir = temp.newFolder("ws")
        val ws = WorkspaceFiles(dir)
        val payload = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2d, 0x31, 0x2e, 0x34) // %PDF-1.4
        val written = ws.importStream("notes.pdf", payload.inputStream())
        assertEquals(payload.size.toLong(), written)

        val regFile = File(temp.root, "uploads.json")
        val registry = UserUploadedFilesRegistry(regFile)
        registry.add("local", "notes.pdf")
        assertTrue("notes.pdf" in registry.list("local"))
        assertFalse("internal_scratch.txt" in registry.list("local"))

        registry.remove("local", "notes.pdf")
        ws.deleteInternal("notes.pdf")
        assertTrue(registry.list("local").isEmpty())
        assertTrue(ws.entries("").isEmpty())
    }
}
