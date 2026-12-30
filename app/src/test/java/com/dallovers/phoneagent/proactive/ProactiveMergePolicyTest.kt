package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveMergePolicyTest {
    private val base = 1_800_000_000_000L

    private fun msg(
        role: String = "assistant",
        text: String = "攀登杯签到开始了，请尽快在群里回复",
        timestamp: Long = base,
        proposalId: String = "p-1",
        sourceLabel: String = "QQ",
        sourceApp: String = "com.tencent.mobileqq",
        conversationKey: String = "qq:group:123",
        themeKey: String = "攀登杯签到",
        mergedUpdates: List<ProactiveMergedUpdate> = emptyList(),
    ) = ProactiveChatMessage(
        id = "m-$proposalId",
        role = role,
        text = text,
        timestamp = timestamp,
        sourceLabel = sourceLabel,
        proposalId = proposalId,
        sourceApp = sourceApp,
        conversationKey = conversationKey,
        themeKey = themeKey,
        mergedUpdates = mergedUpdates,
    )

    @Test
    fun topicKeyKeepsCjkAndAlnumOnly() {
        assertEquals("攀登杯签到", ProactiveMergePolicy.topicKey("**攀登杯签到**！"))
        assertEquals("ddl截止", ProactiveMergePolicy.topicKey("DDL 截止"))
        assertEquals("", ProactiveMergePolicy.topicKey("！？…"))
        assertEquals(48, ProactiveMergePolicy.topicKey("a".repeat(80)).length)
    }

    @Test
    fun sameTopicMatchesIdenticalContainedAndOverlappingText() {
        assertTrue(ProactiveMergePolicy.sameTopic("攀登杯签到", "攀登杯签到"))
        assertTrue(ProactiveMergePolicy.sameTopic("攀登杯签到", "攀登杯签到开始啦"))
        assertTrue(ProactiveMergePolicy.sameTopic("攀登杯签到开始了", "攀登杯签到了"))
    }

    @Test
    fun sameTopicRejectsUnrelatedOrTooShortText() {
        assertFalse(ProactiveMergePolicy.sameTopic("高等数学作业", "攀登杯签到"))
        assertFalse(ProactiveMergePolicy.sameTopic("签", "签"))
        assertFalse(ProactiveMergePolicy.sameTopic("", "攀登杯签到"))
    }

    @Test
    fun sameSourceNeedsAppAndThreadOrMatchingLabel() {
        val existing = msg()
        assertTrue(ProactiveMergePolicy.sameSource(existing, msg(proposalId = "p-2")))
        assertFalse(
            ProactiveMergePolicy.sameSource(existing, msg(proposalId = "p-2", conversationKey = "qq:group:999")),
        )
        assertTrue(
            ProactiveMergePolicy.sameSource(existing, msg(proposalId = "p-2", sourceApp = "com.Tencent.MobileQQ")),
        )
        assertTrue(
            ProactiveMergePolicy.sameSource(existing, msg(proposalId = "p-2", sourceApp = "", conversationKey = "")),
        )
        assertTrue(
            ProactiveMergePolicy.sameSource(
                msg(proposalId = "a", sourceApp = "com.a", conversationKey = "shared"),
                msg(proposalId = "b", sourceApp = "com.b", conversationKey = "shared"),
            ),
        )
        assertFalse(
            ProactiveMergePolicy.sameSource(
                existing,
                msg(proposalId = "p-2", sourceLabel = "微信", sourceApp = "com.tencent.mm", conversationKey = ""),
            ),
        )
        assertTrue(
            ProactiveMergePolicy.sameSource(
                msg(proposalId = "a", sourceApp = "", conversationKey = "", sourceLabel = "短信"),
                msg(proposalId = "b", sourceApp = "", conversationKey = "", sourceLabel = " 短信 "),
            ),
        )
    }

    @Test
    fun canMergeWithinThirtyMinuteWindowOnly() {
        val existing = msg()
        assertTrue(ProactiveMergePolicy.canMerge(existing, msg(proposalId = "p-2", timestamp = base + 10 * 60_000L)))
        assertTrue(
            ProactiveMergePolicy.canMerge(
                existing,
                msg(proposalId = "p-2", timestamp = base + ProactiveMergePolicy.MERGE_WINDOW_MS),
            ),
        )
        assertFalse(
            ProactiveMergePolicy.canMerge(
                existing,
                msg(proposalId = "p-2", timestamp = base + ProactiveMergePolicy.MERGE_WINDOW_MS + 1),
            ),
        )
        assertFalse(ProactiveMergePolicy.canMerge(existing, msg(proposalId = "p-2", timestamp = base - 1)))
    }

    @Test
    fun canMergeRejectsDifferentRoleProposalOrTopic() {
        val existing = msg()
        assertFalse(ProactiveMergePolicy.canMerge(msg(role = "user"), msg(proposalId = "p-2")))
        assertFalse(ProactiveMergePolicy.canMerge(existing, msg(role = "user", proposalId = "p-2")))
        assertFalse(ProactiveMergePolicy.canMerge(msg(proposalId = ""), msg(proposalId = "p-2")))
        assertFalse(ProactiveMergePolicy.canMerge(existing, msg(proposalId = "p-1")))
        assertFalse(ProactiveMergePolicy.canMerge(existing, msg(proposalId = "p-2", sourceApp = "com.tencent.mm", conversationKey = "wx:1")))
        assertFalse(ProactiveMergePolicy.canMerge(existing, msg(proposalId = "p-2", themeKey = "高等数学作业")))
    }

    @Test
    fun canMergeFallsBackToBubbleTextWhenThemeKeyIsBlank() {
        val existing = msg(themeKey = "", text = "攀登杯签到开始了")
        val incoming = msg(proposalId = "p-2", themeKey = "", text = "攀登杯签到了", timestamp = base + 60_000L)
        assertTrue(ProactiveMergePolicy.canMerge(existing, incoming))
        assertTrue(ProactiveMergePolicy.canMerge(existing, incoming, windowMs = 120_000L))
        assertFalse(ProactiveMergePolicy.canMerge(existing, incoming, windowMs = 30_000L))
    }

    @Test
    fun mergeIntoKeepsEveryOriginalUpdateOldestFirst() {
        val existing = msg(proposalId = "p-1", text = "第一条：签到开始了", timestamp = base)
        val incoming = msg(
            proposalId = "p-2",
            text = "第二条：还剩 10 分钟",
            timestamp = base + 5 * 60_000L,
            sourceLabel = "",
            sourceApp = "",
            conversationKey = "",
        )
        val merged = ProactiveMergePolicy.mergeInto(existing, incoming)
        assertEquals(existing.id, merged.id)
        assertEquals("第二条：还剩 10 分钟", merged.text)
        assertEquals(base + 5 * 60_000L, merged.timestamp)
        assertEquals("QQ", merged.sourceLabel)
        assertEquals("com.tencent.mobileqq", merged.sourceApp)
        assertEquals("qq:group:123", merged.conversationKey)
        assertEquals(2, merged.mergedUpdates.size)
        assertEquals("第一条：签到开始了", merged.mergedUpdates[0].text)
        assertEquals("p-1", merged.mergedUpdates[0].proposalId)
        assertEquals(base, merged.mergedUpdates[0].timestamp)
        assertEquals("第二条：还剩 10 分钟", merged.mergedUpdates[1].text)
        assertEquals("p-2", merged.mergedUpdates[1].proposalId)

        val third = msg(proposalId = "p-3", text = "第三条：签到截止", timestamp = base + 9 * 60_000L)
        val mergedAgain = ProactiveMergePolicy.mergeInto(merged, third)
        assertEquals(listOf("p-1", "p-2", "p-3"), mergedAgain.mergedUpdates.map { it.proposalId })
        assertEquals("第三条：签到截止", mergedAgain.text)
        assertEquals(3, mergedAgain.mergedUpdates.size)
    }

    @Test
    fun mergeIntoCapsFoldedUpdatesAtTwelve() {
        var merged = msg(proposalId = "p-0", text = "动态 0", timestamp = base)
        for (i in 1..14) {
            merged = ProactiveMergePolicy.mergeInto(
                merged,
                msg(proposalId = "p-$i", text = "动态 $i", timestamp = base + i * 60_000L),
            )
        }
        assertEquals(ProactiveMergePolicy.MAX_MERGED_UPDATES, merged.mergedUpdates.size)
        assertEquals("p-3", merged.mergedUpdates.first().proposalId)
        assertEquals("p-14", merged.mergedUpdates.last().proposalId)
        assertEquals("动态 14", merged.text)
    }

    @Test
    fun mergedUpdatesLabelCountsAllFoldedUpdates() {
        val none = msg()
        assertEquals("已合并 0 条相关动态", ProactiveMergePolicy.mergedUpdatesLabel(none))
        val merged = msg(
            mergedUpdates = listOf(
                ProactiveMergedUpdate(id = "m1", text = "a", proposalId = "p-1"),
                ProactiveMergedUpdate(id = "m2", text = "b", proposalId = "p-2"),
            ),
        )
        assertEquals("已合并 2 条相关动态", ProactiveMergePolicy.mergedUpdatesLabel(merged))
    }
}
