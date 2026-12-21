package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProactiveStorePhaseTwoTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val legacyJson = """
        {
          "schema": 1,
          "proposals": [
            {
              "id": "legacy-1",
              "source": "notification",
              "sourceLabel": "学习通 · 通知",
              "title": "旧卡片",
              "summary": "旧摘要",
              "recommendedPrompt": "旧指令",
              "relatedAttachmentHint": "旧提示",
              "level": "l2_propose",
              "status": "pending",
              "preferSecondaryDisplay": true,
              "createdAt": 1700000000000
            }
          ],
          "rules": [
            {"id": "rule-chaoxing-notify", "title": "学习通", "source": "notification", "detail": "d", "level": "l2_propose", "enabled": true}
          ],
          "actionLogs": [],
          "signals": [
            {"id": "sig-1", "source": "notification", "sourceApp": "com.chaoxing.mobile", "title": "t", "content": "c", "dedupKey": "k", "createdAt": 1700000000000}
          ]
        }
    """.trimIndent()

    @Test
    fun legacyJsonWithoutPhaseTwoFieldsLoadsWithDefaults() {
        val file = File(temp.root, "legacy.json")
        file.writeText(legacyJson)
        val store = ProactiveStore(file)
        val proposal = store.state.value.proposals.single()
        assertEquals("legacy-1", proposal.id)
        assertEquals("学习通 · 通知", proposal.sourceLabel)
        assertEquals(ProposalStatus.PENDING, proposal.status)
        assertEquals("", proposal.situation)
        assertEquals("", proposal.aiSuggestion)
        assertTrue(proposal.suggestedOptions.isEmpty())
        assertEquals("", proposal.conversationSeed)
        assertEquals("", proposal.contextSummary)
        assertEquals("", proposal.sourceApp)
        assertEquals("", proposal.conversationKey)
        assertTrue(store.state.value.rules.any { it.id == "rule-chaoxing-notify" && it.enabled })
        assertTrue(store.state.value.signals.any { it.id == "sig-1" })
    }

    @Test
    fun phaseTwoProposalRoundTripsThroughDisk() {
        val file = File(temp.root, "store.json")
        val store = ProactiveStore(file)
        val proposal = ProactiveProposal(
            id = "p-roundtrip",
            source = SignalSource.NOTIFICATION,
            sourceLabel = "学习通",
            title = "实验三明晚截止",
            summary = "学习通发来作业提醒",
            recommendedPrompt = "帮我理一理",
            relatedAttachmentHint = "可一键写入系统日历",
            level = AutonomyLevel.L2_PROPOSE,
            status = ProposalStatus.PENDING,
            createdAt = 1_800_000_000_000L,
            situation = "学习通提醒你实验三明晚 23:59 截止",
            assistantPitch = "我可以帮你列一份完成清单",
            suggestedActions = listOf(
                ProposalActionOption(id = "a1", label = "帮我理一理", prompt = "帮我理一理这条通知", kind = ProposalActionOption.KIND_CHAT),
                ProposalActionOption(id = "a2", label = "加个提醒", prompt = "帮我记进日历", kind = ProposalActionOption.KIND_CALENDAR),
            ),
            conversationSeed = "学习通：实验三明晚截止",
            contextSummary = "完整上下文",
            sourceApp = "com.chaoxing.mobile",
            conversationKey = "com.chaoxing.mobile|作业提醒",
        )
        store.addProposal(proposal)
        val reloaded = ProactiveStore(file).state.value.proposals.single()
        assertEquals(proposal, reloaded)
        assertEquals(proposal.assistantPitch, reloaded.aiSuggestion)
        assertEquals(proposal.suggestedActions, reloaded.suggestedOptions)
    }

    @Test
    fun malformedActionOptionsAreSkippedOnLoad() {
        val file = File(temp.root, "actions.json")
        file.writeText(
            """
            {
              "schema": 1,
              "proposals": [{
                "id": "p1", "source": "notification", "sourceLabel": "学习通",
                "title": "t", "summary": "s", "recommendedPrompt": "r",
                "suggestedActions": [
                  {"label": "   ", "prompt": "blank label"},
                  {"label": "帮我想想", "prompt": "  "},
                  {"label": "加进日历", "prompt": "帮我加进日历", "kind": "calendar"},
                  {"label": "帮我理一理", "prompt": "理一理", "kind": ""}
                ]
              }],
              "rules": [], "actionLogs": [], "signals": []
            }
            """.trimIndent(),
        )
        val actions = ProactiveStore(file).state.value.proposals.single().suggestedActions
        // Blank labels are dropped; blank prompts fall back to an empty prompt but stay labelled.
        assertEquals(listOf("帮我想想", "加进日历", "帮我理一理"), actions.map { it.label })
        assertEquals(ProposalActionOption.KIND_CHAT, actions[0].kind)
        assertEquals(ProposalActionOption.KIND_CALENDAR, actions[1].kind)
        assertEquals(ProposalActionOption.KIND_CHAT, actions[2].kind)
        assertTrue(actions.all { it.prompt.isNotEmpty() || it.label == "帮我想想" })
    }

    @Test
    fun upsertReplacesSamePendingIdAndRespectsOwnerDecision() {
        val store = ProactiveStore(File(temp.root, "upsert.json"))
        val first = brief("brief-same", "com.chaoxing.mobile|作业提醒", "第一次研判", 1_000L)
        store.upsertProposal(first)
        store.upsertProposal(first.copy(situation = "第二次研判"))
        val pending = store.state.value.proposals.single()
        assertEquals("第二次研判", pending.situation)
        assertEquals(ProposalStatus.PENDING, pending.status)

        store.markProposalStatus(first.id, ProposalStatus.DISMISSED, "主人点了暂不需要")
        store.upsertProposal(first.copy(situation = "主人忽略后又被算出来"))
        val decided = store.state.value.proposals.single()
        assertEquals(ProposalStatus.DISMISSED, decided.status)
        assertEquals("第二次研判", decided.situation)
    }

    @Test
    fun upsertReplacesStaleBriefSiblingButNotPlainProposals() {
        val store = ProactiveStore(File(temp.root, "sibling.json"))
        val plain = ProactiveProposal(
            id = "hub-1",
            source = SignalSource.NOTIFICATION,
            sourceLabel = "学习通",
            title = "实时通知",
            summary = "s",
            recommendedPrompt = "r",
            createdAt = 1_000L,
            conversationKey = "com.chaoxing.mobile|作业提醒",
            sourceApp = "com.chaoxing.mobile",
        )
        store.addProposal(plain)
        val oldBrief = brief("brief-old", "com.chaoxing.mobile|作业提醒", "旧聚合", 2_000L)
        store.upsertProposal(oldBrief)
        assertEquals(2, store.state.value.proposals.size)

        val newBrief = brief("brief-new", "com.chaoxing.mobile|作业提醒", "新聚合", 3_000L)
        store.upsertProposal(newBrief)
        val proposals = store.state.value.proposals
        assertEquals(2, proposals.size)
        assertTrue(proposals.any { it.id == "hub-1" })
        assertTrue(proposals.any { it.id == "brief-new" })
        assertFalse(proposals.any { it.id == "brief-old" })

        // A brief for another conversation never touches this one.
        store.upsertProposal(brief("brief-other", "com.tencent.mm|妈妈", "别的线程", 4_000L))
        assertEquals(3, store.state.value.proposals.size)
    }

    @Test
    fun staleBriefProposalsArePrunedOnlyWhenPendingAndOld() {
        val store = ProactiveStore(File(temp.root, "prune.json"))
        val now = 1_800_000_000_000L
        val ttl = ProactiveStore.DEFAULT_BRIEF_TTL_MS
        val oldPending = brief("brief-old", "com.tencent.mm|妈妈", "昨天的事", now - ttl - 1_000L)
        val freshPending = brief("brief-fresh", "com.chaoxing.mobile|作业提醒", "刚刚的事", now - 60_000L)
        val oldDismissed = brief("brief-old-done", "com.tencent.mm|班级群", "已处理", now - ttl - 1_000L)
            .copy(status = ProposalStatus.DISMISSED)
        val oldPlain = ProactiveProposal(
            id = "hub-old",
            source = SignalSource.NOTIFICATION,
            sourceLabel = "学习通",
            title = "手动触发",
            summary = "s",
            recommendedPrompt = "r",
            createdAt = now - ttl - 1_000L,
        )
        listOf(oldPending, freshPending, oldDismissed, oldPlain).forEach { store.addProposal(it) }
        store.pruneStaleBriefProposals(now)
        val ids = store.state.value.proposals.map { it.id }.toSet()
        assertEquals(setOf("brief-fresh", "brief-old-done", "hub-old"), ids)
    }

    @Test
    fun updateProposalAndHasProposalWork() {
        val store = ProactiveStore(File(temp.root, "update.json"))
        val item = brief("brief-edit", "com.chaoxing.mobile|作业提醒", "模板文案", 1_000L)
        store.upsertProposal(item)
        assertTrue(store.hasProposal("brief-edit"))
        assertFalse(store.hasProposal("missing"))
        store.updateProposal("brief-edit") { it.copy(situation = "AI 润色", assistantPitch = "AI 建议") }
        store.updateProposal("missing") { it.copy(situation = "不该出现") }
        val updated = store.state.value.proposals.single()
        assertEquals("AI 润色", updated.situation)
        assertEquals("AI 建议", updated.assistantPitch)
    }

    @Test
    fun practiceProposalUsesNaturalLanguageFields() {
        val store = ProactiveStore(File(temp.root, "practice.json"))
        store.addPracticeProposal()
        val practice = store.state.value.proposals.single()
        assertEquals(SignalSource.MANUAL, practice.source)
        assertTrue(practice.situation.isNotBlank())
        assertTrue(practice.assistantPitch.isNotBlank())
        assertTrue(practice.suggestedActions.size >= 2)
        assertTrue(practice.conversationSeed.isNotBlank())
        assertEquals("com.chaoxing.mobile", practice.sourceApp)
        assertEquals(ProposalStatus.PENDING, practice.status)
        assertEquals(1, store.state.value.pendingProposals.size)
    }

    private fun brief(id: String, key: String, situation: String, at: Long): ProactiveProposal = ProactiveProposal(
        id = id,
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通",
        title = "聚合卡片",
        summary = situation,
        recommendedPrompt = "帮我理一理",
        createdAt = at,
        situation = situation,
        assistantPitch = "我可以帮你理一理",
        conversationKey = key,
        sourceApp = key.substringBefore('|'),
    )
}
