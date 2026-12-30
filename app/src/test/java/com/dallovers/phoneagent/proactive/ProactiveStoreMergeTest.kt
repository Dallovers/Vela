package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProactiveStoreMergeTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val base = 1_800_000_000_000L

    private fun qqSignIn(
        id: String,
        index: Int,
        createdAt: Long = base + index * 3 * 60_000L,
        title: String = "攀登杯签到",
        conversationKey: String = "qq:group:1001",
        category: ProactiveCategory = ProactiveCategory.SOCIAL,
    ) = ProactiveProposal(
        id = id,
        source = SignalSource.NOTIFICATION,
        sourceLabel = "QQ",
        title = title,
        summary = "攀登杯签到第 $index 条通知",
        recommendedPrompt = "帮我看看签到进展",
        level = AutonomyLevel.L2_PROPOSE,
        status = ProposalStatus.PENDING,
        createdAt = createdAt,
        situation = "攀登杯签到第 $index 条通知，群里还没签到的同学抓紧",
        assistantPitch = "**攀登杯签到**有了新动态（第 $index 条）",
        sourceApp = "com.tencent.mobileqq",
        conversationKey = conversationKey,
        category = category,
    )

    @Test
    fun fourSameTopicUpdatesWithinThirtyMinutesFoldIntoOneBubble() {
        val store = ProactiveStore(File(temp.root, "merge.json"))
        (1..4).forEach { index -> store.addProposal(qqSignIn("merge-$index", index)) }
        val assistant = store.state.value.chatMessages.filter { it.role == "assistant" }
        assertEquals(1, assistant.size)
        val bubble = assistant.single()
        assertEquals("merge-1", bubble.proposalId)
        assertEquals(ProactiveCategory.SOCIAL, bubble.category)
        assertEquals("攀登杯签到", bubble.themeKey)
        assertTrue(bubble.text.contains("第 4 条"))
        assertEquals(base + 4 * 3 * 60_000L, bubble.timestamp)
        assertEquals(4, bubble.mergedUpdates.size)
        assertEquals(
            listOf("merge-1", "merge-2", "merge-3", "merge-4"),
            bubble.mergedUpdates.map { it.proposalId },
        )
        assertEquals(
            (1..4).map { "**攀登杯签到**有了新动态（第 $it 条）" },
            bubble.mergedUpdates.map { it.text },
        )
        assertEquals("已合并 4 条相关动态", ProactiveMergePolicy.mergedUpdatesLabel(bubble))
    }

    @Test
    fun updatesOutsideWindowOrOfAnotherTopicStaySeparate() {
        val store = ProactiveStore(File(temp.root, "separate.json"))
        store.addProposal(qqSignIn("merge-1", 1))
        store.addProposal(qqSignIn("merge-2", 2, title = "高等数学作业", conversationKey = "qq:group:1002"))
        store.addProposal(
            qqSignIn("merge-3", 3, createdAt = base + 40 * 60_000L),
        )
        val assistant = store.state.value.chatMessages.filter { it.role == "assistant" }
        assertEquals(3, assistant.size)
        assertTrue(assistant.all { it.mergedUpdates.isEmpty() })
        assertEquals(assistant.map { it.proposalId }, listOf("merge-1", "merge-2", "merge-3"))
    }

    @Test
    fun earlierProposalNeverMergesIntoANewerBubble() {
        val store = ProactiveStore(File(temp.root, "out-of-order.json"))
        store.addProposal(qqSignIn("merge-2", 2))
        store.addProposal(qqSignIn("merge-1", 1, createdAt = base))
        val assistant = store.state.value.chatMessages.filter { it.role == "assistant" }
        assertEquals(2, assistant.size)
        assertTrue(assistant.all { it.mergedUpdates.isEmpty() })
    }

    @Test
    fun mergedBubblesAndCategoriesSurviveReload() {
        val file = File(temp.root, "persist.json")
        val store = ProactiveStore(file)
        (1..4).forEach { index -> store.addProposal(qqSignIn("merge-$index", index)) }
        store.appendChatMessage(
            ProactiveChatMessage(role = "user", text = "帮我看看还差谁没签到", timestamp = base + 10 * 60_000L),
        )

        val reloaded = ProactiveStore(file).state.value
        val assistant = reloaded.chatMessages.filter { it.role == "assistant" }.single()
        assertEquals(4, assistant.mergedUpdates.size)
        assertEquals("merge-4", assistant.mergedUpdates.last().proposalId)
        assertEquals(ProactiveCategory.SOCIAL, assistant.category)
        assertEquals("QQ", assistant.sourceLabel)
        assertEquals("com.tencent.mobileqq", assistant.sourceApp)
        assertEquals("qq:group:1001", assistant.conversationKey)
        assertEquals("攀登杯签到", assistant.themeKey)

        val user = reloaded.chatMessages.first { it.role == "user" }
        assertEquals(ProactiveCategory.SOCIAL, user.category)
        assertTrue(reloaded.proposals.all { it.category == ProactiveCategory.SOCIAL })
    }

    @Test
    fun dismissArchivesBubbleImmediatelyWhileCompletionWaitsForManualArchive() {
        val store = ProactiveStore(File(temp.root, "archive.json"))
        store.addProposal(qqSignIn("p-dismiss", 1))
        store.addProposal(qqSignIn("p-done", 2, title = "高等数学作业", conversationKey = "qq:group:1002"))

        store.markProposalStatus("p-dismiss", ProposalStatus.DISMISSED, "主人点了不用管")
        val afterDismiss = store.state.value
        assertEquals(
            ProactiveCategory.ARCHIVED,
            afterDismiss.chatMessages.single { it.proposalId == "p-dismiss" }.category,
        )
        assertEquals(
            ProactiveCategory.ARCHIVED,
            afterDismiss.proposals.single { it.id == "p-dismiss" }.category,
        )

        store.markProposalStatus("p-done", ProposalStatus.COMPLETED, "已写入系统日历")
        assertEquals(
            ProactiveCategory.SOCIAL,
            store.state.value.chatMessages.single { it.proposalId == "p-done" }.category,
        )

        val archived = store.archiveProcessed()
        assertEquals(1, archived)
        assertEquals(
            ProactiveCategory.ARCHIVED,
            store.state.value.chatMessages.single { it.proposalId == "p-done" }.category,
        )
        assertEquals(0, store.archiveProcessed())

        val removed = store.clearArchivedMessages()
        assertEquals(2, removed)
        assertTrue(store.state.value.chatMessages.isEmpty())
    }

    @Test
    fun userAndUnlinkedAssistantRepliesInheritLatestVisibleCategory() {
        val store = ProactiveStore(File(temp.root, "inherit.json"))
        store.addProposal(qqSignIn("p1", 1))
        store.appendChatMessage(ProactiveChatMessage(role = "user", text = "好的，我这就去签到"))
        store.appendChatMessage(ProactiveChatMessage(role = "assistant", text = "冲！签到入口在群里置顶"))
        store.appendChatMessage(ProactiveChatMessage(role = "user", text = "已经签好了"))
        store.appendChatMessage(
            ProactiveChatMessage(role = "assistant", text = "归档一下", category = ProactiveCategory.ARCHIVED),
        )
        store.appendChatMessage(ProactiveChatMessage(role = "user", text = "谢谢"))
        val messages = store.state.value.chatMessages
        assertEquals(ProactiveCategory.SOCIAL, messages.first { it.text == "好的，我这就去签到" }.category)
        assertEquals(ProactiveCategory.SOCIAL, messages.first { it.text == "冲！签到入口在群里置顶" }.category)
        assertEquals(ProactiveCategory.SOCIAL, messages.first { it.text == "已经签好了" }.category)
        assertEquals(ProactiveCategory.SOCIAL, messages.first { it.text == "谢谢" }.category)
        assertEquals(ProactiveCategory.ARCHIVED, messages.first { it.text == "归档一下" }.category)
    }

    @Test
    fun legacyChatMessagesWithoutCategoryAreClassifiedOnLoad() {
        val file = File(temp.root, "legacy-chat.json")
        file.writeText(
            """
            {
              "schema": 1,
              "proposals": [
                {
                  "id": "legacy-p",
                  "source": "notification",
                  "sourceLabel": "学习通",
                  "title": "旧作业提醒",
                  "summary": "第3章习题 12月30日 截止",
                  "recommendedPrompt": "帮我理一理",
                  "level": "l2_propose",
                  "status": "pending",
                  "createdAt": 1700000000000
                }
              ],
              "chatMessages": [
                {
                  "id": "old-a",
                  "role": "assistant",
                  "text": "学习通提醒你：**作业** 12月30日 21:00 截止",
                  "timestamp": 1700000000000,
                  "sourceLabel": "学习通",
                  "proposalId": ""
                },
                {
                  "id": "old-u",
                  "role": "user",
                  "text": "好的",
                  "timestamp": 1700000001000,
                  "sourceLabel": ""
                }
              ]
            }
            """.trimIndent(),
        )
        val state = ProactiveStore(file).state.value
        assertEquals(ProactiveCategory.ALL, state.proposals.single().category)
        val assistant = state.chatMessages.first { it.id == "old-a" }
        assertEquals(ProactiveCategory.STUDY, assistant.category)
        assertTrue(assistant.mergedUpdates.isEmpty())
        assertEquals("", assistant.sourceApp)
        assertEquals(ProactiveCategory.STUDY, state.chatMessages.first { it.id == "old-u" }.category)
    }

    @Test
    fun degradedReplyReasonAndRetryPromptSurviveReloadUntilCleared() {
        val file = File(temp.root, "degraded.json")
        val store = ProactiveStore(file)
        store.appendChatMessage(ProactiveChatMessage(role = "user", text = "帮我发微信给张敬哲", timestamp = base))
        store.appendChatMessage(
            ProactiveChatMessage(
                role = "assistant",
                text = "收到！先用了本地回复\n\n（没连上模型：连接模型失败或超时，请检查网络，先用本地回复）",
                timestamp = base + 1000,
                fallbackReason = "连接模型失败或超时，请检查网络",
                retryPrompt = "帮我发微信给张敬哲",
            ),
        )
        val loaded = ProactiveStore(file).state.value.chatMessages.last { it.role == "assistant" }
        assertEquals("连接模型失败或超时，请检查网络", loaded.fallbackReason)
        assertEquals("帮我发微信给张敬哲", loaded.retryPrompt)

        store.clearRetryPrompt(loaded.id)
        val cleared = ProactiveStore(file).state.value.chatMessages.last { it.role == "assistant" }
        assertEquals("", cleared.retryPrompt)
        assertEquals("连接模型失败或超时，请检查网络", cleared.fallbackReason)
    }

    @Test
    fun clearArchivedMessagesIncludesQuietHourArchivedBubbles() {
        val zone = java.time.ZoneId.systemDefault()
        val night = java.time.ZonedDateTime.of(2026, 12, 21, 23, 40, 0, 0, zone).toInstant().toEpochMilli()
        val noon = java.time.ZonedDateTime.of(2026, 12, 21, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val file = File(temp.root, "quiet-clear.json")
        val store = ProactiveStore(file)
        store.appendChatMessage(
            ProactiveChatMessage(role = "assistant", text = "夜里提醒", timestamp = night, category = ProactiveCategory.STUDY),
        )
        store.appendChatMessage(
            ProactiveChatMessage(role = "assistant", text = "白天提醒", timestamp = noon, category = ProactiveCategory.STUDY),
        )
        val removed = store.clearArchivedMessages("23:00 - 07:30")
        assertEquals(1, removed)
        assertEquals(listOf("白天提醒"), store.state.value.chatMessages.map { it.text })
    }

    @Test
    fun readStatePersistsAndAllReadTogglesEveryBubble() {
        val file = File(temp.root, "read.json")
        val store = ProactiveStore(file)
        store.addProposal(qqSignIn("p1", 1, conversationKey = "qq:group:1001"))
        store.addProposal(qqSignIn("p2", 2, title = "高等数学作业", conversationKey = "qq:group:1002"))
        val first = store.state.value.chatMessages.first { it.proposalId == "p1" }
        assertFalse(first.read)

        store.setMessageRead(first.id, true)
        val reloaded = ProactiveStore(file).state.value
        assertTrue(reloaded.chatMessages.first { it.proposalId == "p1" }.read)
        assertFalse(reloaded.chatMessages.first { it.proposalId == "p2" }.read)

        store.setMessageRead(first.id, false)
        assertFalse(ProactiveStore(file).state.value.chatMessages.first { it.proposalId == "p1" }.read)
        store.markMessagesRead(listOf(first.id))
        assertTrue(ProactiveStore(file).state.value.chatMessages.first { it.proposalId == "p1" }.read)

        store.markAllRead()
        assertTrue(
            ProactiveStore(file).state.value.chatMessages
                .filter { it.role == "assistant" }
                .all { it.read },
        )
    }

    @Test
    fun deletingMergedBubbleDropsAllItsPendingProposals() {
        val file = File(temp.root, "delete.json")
        val store = ProactiveStore(file)
        (1..2).forEach { index -> store.addProposal(qqSignIn("merge-$index", index)) }
        val bubble = store.state.value.chatMessages.single()
        assertEquals(2, bubble.mergedUpdates.size)

        assertTrue(store.deleteChatMessage(bubble.id))
        val after = ProactiveStore(file).state.value
        assertTrue(after.chatMessages.isEmpty())
        assertTrue(after.proposals.isEmpty())
        assertFalse(store.deleteChatMessage(bubble.id))
    }

    @Test
    fun updateProposalRefreshesSingleBubbleButLeavesMergedWordingAlone() {
        val store = ProactiveStore(File(temp.root, "update.json"))
        store.addProposal(qqSignIn("single", 1, title = "单独提醒", conversationKey = "qq:group:1"))
        store.updateProposal("single") {
            it.copy(assistantPitch = "润色后的单独提醒文案", relatedAttachmentHint = "已关联课件：签到名单.txt")
        }
        val refreshed = store.state.value.chatMessages.single { it.proposalId == "single" }
        assertEquals("润色后的单独提醒文案", refreshed.text)
        assertEquals("已关联课件：签到名单.txt", refreshed.attachmentHint)

        (1..2).forEach { index ->
            store.addProposal(qqSignIn("merged-$index", index, title = "攀登杯签到", createdAt = base + index * 60_000L))
        }
        store.updateProposal("merged-1") {
            it.copy(assistantPitch = "不该覆盖合并后的最新文案", relatedAttachmentHint = "可一键写入系统日历")
        }
        val merged = store.state.value.chatMessages.single { it.proposalId == "merged-1" }
        assertTrue(merged.text.contains("第 2 条"))
        assertEquals("可一键写入系统日历", merged.attachmentHint)
        assertNotNull(merged.mergedUpdates.firstOrNull())
    }
}
