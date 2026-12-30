package com.dallovers.phoneagent.proactive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProactiveNarratorParsingTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone)

    private fun baseProposal(situation: String = "学习通发来作业提醒", withDeadline: Boolean = true): ProactiveProposal =
        ProactiveProposal(
            id = "p-1",
            source = SignalSource.NOTIFICATION,
            sourceLabel = "学习通",
            title = "作业提醒",
            summary = situation,
            recommendedPrompt = "帮我理一理这条通知",
            situation = situation,
            assistantPitch = "我可以帮你整理要点",
            suggestedActions = listOf(
                ProposalActionOption(label = "帮我理一理", prompt = "帮我理一理", kind = ProposalActionOption.KIND_CHAT),
            ),
            contextSummary = if (withDeadline) {
                "《数据结构》实验三 12月25日 23:59 截止"
            } else {
                "社团招新通知，欢迎报名"
            },
            sourceApp = "com.chaoxing.mobile",
            conversationKey = "com.chaoxing.mobile|作业提醒",
        )

    @Test
    fun parsesCleanJsonNarration() {
        val raw = """
            {"situation":"学习通提醒你实验三要在 12 月 25 日晚上交。",
             "assistantPitch":"我可以先帮你把实验要求和课件对一遍，再列个完成清单。",
             "actions":[
               {"label":"看题目","prompt":"帮我看清实验三的题目要求","kind":"chat"},
               {"label":"加个提醒","prompt":"把 12 月 25 日 23:59 记进日历","kind":"calendar"},
               {"label":"拟个回复","prompt":"帮我拟一条回复给老师","kind":"chat"}
             ]}
        """.trimIndent()
        val narrated = ProactiveNarration.parseProposal(raw)
        assertNotNull(narrated)
        assertEquals("学习通提醒你实验三要在 12 月 25 日晚上交。", narrated!!.situation)
        assertEquals(3, narrated.actions.size)
        assertEquals(ProposalActionOption.KIND_CALENDAR, narrated.actions[1].kind)
        assertEquals(ProposalActionOption.KIND_CHAT, narrated.actions[2].kind)
    }

    @Test
    fun parsesJsonWrappedInCodeFenceOrPreamble() {
        val raw = "好的，改写如下：\n```json\n{\"situation\":\"实验三快截止了\",\"assistantPitch\":\"我可以帮你理一份清单\",\"actions\":[{\"label\":\"理一理\",\"prompt\":\"帮我列清单\"}]}\n```"
        val narrated = ProactiveNarration.parseProposal(raw)
        assertNotNull(narrated)
        assertEquals("实验三快截止了", narrated!!.situation)
        assertEquals(1, narrated.actions.size)
        assertEquals(ProposalActionOption.KIND_CHAT, narrated.actions.first().kind)
    }

    @Test
    fun rejectsMalformedOrEmptyNarration() {
        assertNull(ProactiveNarration.parseProposal(""))
        assertNull(ProactiveNarration.parseProposal("抱歉，我无法处理"))
        assertNull(ProactiveNarration.parseProposal("{\"situation\":\"  \",\"assistantPitch\":\"\",\"actions\":[]}"))
        assertNull(ProactiveNarration.parseProposal("{not valid json"))
    }

    @Test
    fun actionsSkipBlankEntriesAndUnknownKinds() {
        val raw = """
            {"situation":"有事","assistantPitch":"我能帮你",
             "actions":[
               {"label":"","prompt":"没有文案"},
               {"label":"只有文案","prompt":"  "},
               {"label":"帮我看看","prompt":"帮我看看这条消息","kind":"dismiss"},
               {"label":"加进日历","prompt":"帮我加进日历","kind":"calendar"},
               {"label":"第四个","prompt":"多余的动作"},
               {"label":"第五个","prompt":"多余的动作"}
             ]}
        """.trimIndent()
        val narrated = ProactiveNarration.parseProposal(raw)!!
        assertEquals(listOf("帮我看看", "加进日历", "第四个"), narrated.actions.map { it.label })
        assertEquals(ProposalActionOption.KIND_CHAT, narrated.actions[0].kind)
        assertEquals(ProposalActionOption.KIND_CALENDAR, narrated.actions[1].kind)
        assertEquals(ProposalActionOption.KIND_CHAT, narrated.actions[2].kind)
    }

    @Test
    fun acceptsMemberCVocabularyAliases() {
        val raw = """{"situation":"有事","aiSuggestion":"我可以帮你","suggestedActions":[{"label":"理一理","prompt":"帮我理一理"}]}"""
        val narrated = ProactiveNarration.parseProposal(raw)!!
        assertEquals("我可以帮你", narrated.assistantPitch)
        assertEquals(1, narrated.actions.size)
    }

    @Test
    fun applyToMergesCopyAndKeepsCalendarChipOnlyWithDeadline() {
        val base = baseProposal()
        val narrated = NarratedProposal(
            situation = "AI 情境",
            assistantPitch = "AI 建议",
            actions = listOf(
                NarratedAction("看题目", "帮我看题目", ProposalActionOption.KIND_CHAT),
                NarratedAction("加个提醒", "帮我记进日历", ProposalActionOption.KIND_CALENDAR),
            ),
        )
        val merged = ProactiveNarration.applyTo(base, narrated, now)
        assertEquals("AI 情境", merged.situation)
        assertEquals("AI 建议", merged.assistantPitch)
        assertEquals("AI 情境", merged.summary)
        assertEquals(2, merged.suggestedActions.size)
        assertEquals(base.recommendedPrompt, merged.recommendedPrompt)
        assertEquals(base.conversationSeed, merged.conversationSeed)
        assertEquals(base.contextSummary, merged.contextSummary)

        // No deadline anywhere in the card: the calendar chip is dropped, others stay.
        val noDeadlineBase = baseProposal(withDeadline = false)
        val downgraded = ProactiveNarration.applyTo(noDeadlineBase, narrated, now)
        assertEquals(listOf("看题目"), downgraded.suggestedActions.map { it.label })
        assertFalse(downgraded.suggestedActions.any { it.kind == ProposalActionOption.KIND_CALENDAR })
    }

    @Test
    fun applyToKeepsBaseFieldsWhenNarrationOmitsThem() {
        val base = baseProposal()
        val merged = ProactiveNarration.applyTo(base, NarratedProposal(situation = "", assistantPitch = "只给了建议", actions = emptyList()), now)
        assertEquals(base.situation, merged.situation)
        assertEquals(base.summary, merged.summary)
        assertEquals("只给了建议", merged.assistantPitch)
        assertEquals(base.suggestedActions, merged.suggestedActions)
    }

    @Test
    fun proposalMessagesCarryContextForTheModel() {
        val messages = ProactiveNarration.proposalMessages(baseProposal())
        assertEquals(2, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        val user = messages.getJSONObject(1).getString("content")
        assertTrue(user.contains("来源：学习通"))
        assertTrue(user.contains("标题：作业提醒"))
        assertTrue(user.contains("实验三 12月25日 23:59 截止"))
        val system = messages.getJSONObject(0).getString("content")
        assertTrue(system.contains("JSON"))
        assertTrue(system.contains("calendar"))
    }

    private fun record(app: String, title: String, text: String, at: Long) = NotificationRecord(
        id = "r-$at-$title",
        packageName = "pkg",
        appLabel = app,
        threadLabel = title,
        threadKey = ProactiveSignalPolicy.threadKey("pkg", title),
        title = title,
        text = text,
        postedAt = at,
    )

    @Test
    fun summaryMessagesAreTimeOrderedAndBudgeted() {
        val base = now.toInstant().toEpochMilli()
        val records = listOf(
            record("学习通", "作业提醒", "实验三 12月25日 23:59 截止", base - 60_000L),
            record("微信", "妈妈", "晚上回来吃饭吗", base - 120_000L),
        )
        val messages = ProactiveNarration.summaryMessages(records, base, zone)
        val user = messages.getJSONObject(1).getString("content")
        assertTrue(user.indexOf("实验三") < user.indexOf("晚上回来吃饭吗"))
        assertTrue(user.contains("【学习通】"))
        assertEquals(2, messages.length())
    }

    @Test
    fun parseSummaryStripsFencesAndBlank() {
        assertEquals("今天共 3 条通知。", ProactiveNarration.parseSummary("```\n今天共 3 条通知。\n```"))
        assertEquals("有内容", ProactiveNarration.parseSummary("有内容"))
        assertNull(ProactiveNarration.parseSummary("   "))
    }

    @Test
    fun localSummaryFallsBackDeterministically() {
        val base = now.toInstant().toEpochMilli()
        val records = listOf(
            record("学习通", "作业提醒", "实验三 12月25日 23:59 截止", base - 60_000L),
            record("微信", "妈妈", "晚上回来吃饭吗", base - 120_000L),
            record("微信", "班级群", "明天上课带书", base - 180_000L),
        )
        val summary = ProactiveNarration.localSummary(records, base, zone)
        assertTrue(summary.contains("今天共记录 3 条通知"))
        assertTrue(summary.contains("微信"))
        assertTrue(summary.contains("要留意的事"))
        assertTrue(summary.contains("12月25日 23:59"))
        assertTrue(ProactiveNarration.localSummary(emptyList(), base, zone).contains("还没有记录到通知"))
    }

    @Test
    fun narratorDegradesGracefullyWithoutConfiguration() {
        val narrator = ProactiveNarrator()
        val base = now.toInstant().toEpochMilli()
        // No endpoint/model: no network call, immediate null so callers keep the template.
        val empty = com.dallovers.phoneagent.ModelSettings()
        val result = kotlinx.coroutines.runBlocking { narrator.narrate(empty, baseProposal()) }
        assertNull(result)
        val summary = kotlinx.coroutines.runBlocking { narrator.summarize(empty, listOf(record("微信", "妈妈", "吃饭", base)), base, zone) }
        assertNull(summary)
        // Empty record list returns the calm local summary even without a model.
        val emptySummary = kotlinx.coroutines.runBlocking { narrator.summarize(empty, emptyList(), base, zone) }
        assertNotNull(emptySummary)
    }

    @Test
    fun chatPromptAsksToSummarizeMessagesInsteadOfListingThem() {
        val base = now.toInstant().toEpochMilli()
        val records = listOf(
            record("微信", "贺曹平", "有没有什么论文去AI化的软件", base - 60_000L),
            record("微信", "贺曹平", "一个动画表情", base - 30_000L),
        )
        val messages = ProactiveNarration.chatMessages(
            history = emptyList(),
            userMessage = "能看到他给我发啥消息了吗",
            recentNotifications = records,
            now = base,
            zone = zone,
        )
        val system = messages.getJSONObject(0).getString("content")
        assertTrue(system.contains("合并成一句自然总结"))
        assertTrue(system.contains("不要逐条罗列"))
        assertTrue(system.contains("请合并成一句总结"))
    }

    @Test
    fun narrationJsonShapeMatchesExpectations() {
        val messages = ProactiveNarration.summaryMessages(emptyList(), now.toInstant().toEpochMilli(), zone)
        val system = JSONObject(messages.getJSONObject(0).toString()).getString("content")
        assertTrue(system.contains("不要编造"))
    }
}
