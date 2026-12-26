package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.NotificationRecord
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.ProactiveCategory
import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ProactiveStreamTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun proposal(
        id: String,
        category: ProactiveCategory,
        status: ProposalStatus = ProposalStatus.PENDING,
        level: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
        title: String = "标题-$id",
        summary: String = "",
        situation: String = "",
    ) = ProactiveProposal(
        id = id,
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通",
        title = title,
        summary = summary,
        recommendedPrompt = "帮我看看",
        level = level,
        status = status,
        situation = situation,
        category = category,
    )

    private fun message(
        id: String,
        role: String = "assistant",
        text: String = "消息-$id",
        timestamp: Long,
        proposalId: String = "",
        category: ProactiveCategory = ProactiveCategory.ALL,
        sourceLabel: String = "",
        read: Boolean = false,
    ) = ProactiveChatMessage(
        id = id,
        role = role,
        text = text,
        timestamp = timestamp,
        sourceLabel = sourceLabel,
        proposalId = proposalId,
        category = category,
        read = read,
    )

    private fun record(
        id: String,
        title: String = "",
        text: String = "",
        threadLabel: String = "群聊",
        appLabel: String = "QQ",
        postedAt: Long = at(2026, 12, 21, 9, 0),
    ) = NotificationRecord(
        id = id,
        packageName = "com.tencent.mobileqq",
        appLabel = appLabel,
        threadLabel = threadLabel,
        threadKey = "thread-$id",
        title = title,
        text = text,
        postedAt = postedAt,
    )

    @Test
    fun dayLabelHandlesTodayYesterdaySameYearAndOtherYears() {
        assertEquals("今天", ProactiveStream.dayLabel(at(2026, 12, 21, 0, 5), now, zone))
        assertEquals("昨天", ProactiveStream.dayLabel(at(2026, 12, 20, 23, 59), now, zone))
        assertEquals("12月19日", ProactiveStream.dayLabel(at(2026, 12, 19, 8, 0), now, zone))
        assertEquals("2025年12月19日", ProactiveStream.dayLabel(at(2025, 12, 19, 8, 0), now, zone))
    }

    @Test
    fun withDateCapsulesInsertsCapsuleOnEachDayChange() {
        val messages = listOf(
            message("m1", timestamp = at(2026, 12, 19, 9, 0)),
            message("m2", timestamp = at(2026, 12, 19, 18, 0)),
            message("m3", timestamp = at(2026, 12, 20, 8, 0)),
            message("m4", timestamp = at(2026, 12, 20, 9, 0)),
        )
        val items = ProactiveStream.withDateCapsules(messages, now, zone)
        assertEquals(6, items.size)
        assertEquals(
            ProactiveStreamItem.DateCapsule("12月19日", "date-2026-12-19-0"),
            items[0],
        )
        assertEquals("msg-m1", items[1].key)
        assertEquals("msg-m2", items[2].key)
        assertEquals(
            ProactiveStreamItem.DateCapsule("昨天", "date-2026-12-20-2"),
            items[3],
        )
        assertEquals("msg-m3", items[4].key)
        assertEquals("msg-m4", items[5].key)
        assertTrue(items.filterIsInstance<ProactiveStreamItem.Bubble>().all { it.message.role == "assistant" })
    }

    @Test
    fun withDateCapsulesReturnsEmptyForNoMessages() {
        assertTrue(ProactiveStream.withDateCapsules(emptyList(), now, zone).isEmpty())
        val sameDay = ProactiveStream.withDateCapsules(
            listOf(message("m1", timestamp = at(2026, 12, 21, 9, 0)), message("m2", timestamp = at(2026, 12, 21, 9, 30))),
            now,
            zone,
        )
        assertEquals(3, sameDay.size)
        assertEquals(
            ProactiveStreamItem.DateCapsule("今天", "date-2026-12-21-0"),
            sameDay.first(),
        )
    }

    @Test
    fun visibleMessagesFiltersByCategoryAndSortsByTime() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
            proposal("p3", ProactiveCategory.SCHEDULE, status = ProposalStatus.DISMISSED),
            proposal("p4", ProactiveCategory.STUDY, level = AutonomyLevel.L1_SILENT),
        )
        val byId = proposals.associateBy { it.id }
        val messages = listOf(
            message("m3", timestamp = at(2026, 12, 21, 9, 30), proposalId = "p3", category = ProactiveCategory.ALL),
            message("m1", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1", category = ProactiveCategory.ALL),
            message("m2", timestamp = at(2026, 12, 21, 9, 10), proposalId = "p2", category = ProactiveCategory.SOCIAL),
            message("m4", role = "user", timestamp = at(2026, 12, 21, 9, 20), proposalId = "p1", category = ProactiveCategory.STUDY),
            message("m5", timestamp = at(2026, 12, 21, 9, 40), category = ProactiveCategory.SOCIAL),
            message("m6", timestamp = at(2026, 12, 21, 9, 50), proposalId = "p4", category = ProactiveCategory.ALL),
        )

        val all = ProactiveStream.visibleMessages(messages, ProactiveCategory.ALL, byId)
        assertEquals(listOf("m1", "m2", "m4", "m5"), all.map { it.id })

        val study = ProactiveStream.visibleMessages(messages, ProactiveCategory.STUDY, byId)
        assertEquals(listOf("m1", "m4"), study.map { it.id })

        val social = ProactiveStream.visibleMessages(messages, ProactiveCategory.SOCIAL, byId)
        assertEquals(listOf("m2", "m5"), social.map { it.id })

        assertEquals(emptyList<String>(), ProactiveStream.visibleMessages(messages, ProactiveCategory.SCHEDULE, byId).map { it.id })

        val archived = ProactiveStream.visibleMessages(messages, ProactiveCategory.ARCHIVED, byId)
        assertEquals(listOf("m3", "m6"), archived.map { it.id })
    }

    @Test
    fun unreadCountsOnlyPendingNonSilentReminders() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
            proposal("p3", ProactiveCategory.STUDY, status = ProposalStatus.COMPLETED),
            proposal("p4", ProactiveCategory.STUDY, level = AutonomyLevel.L1_SILENT),
            proposal("p5", ProactiveCategory.SCHEDULE, status = ProposalStatus.DISMISSED),
            proposal("p6", ProactiveCategory.SCHEDULE),
        )
        val messages = listOf(
            message("m1", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1"),
            message("m2", timestamp = at(2026, 12, 21, 9, 1), proposalId = "p2"),
            message("m3", timestamp = at(2026, 12, 21, 9, 2), proposalId = "p3"),
            message("m4", timestamp = at(2026, 12, 21, 9, 3), proposalId = "p4"),
            message("m5", timestamp = at(2026, 12, 21, 9, 4), proposalId = "p5"),
            message("m6", timestamp = at(2026, 12, 21, 9, 5), proposalId = "p6"),
            message("m7", role = "user", timestamp = at(2026, 12, 21, 9, 6), proposalId = "p1"),
            message("m8", timestamp = at(2026, 12, 21, 9, 7)),
        )
        val counts = ProactiveStream.unreadCounts(messages + message("m9", timestamp = at(2026, 12, 21, 9, 8), proposalId = "p1"), proposals)
        assertEquals(2, counts[ProactiveCategory.STUDY])
        assertEquals(1, counts[ProactiveCategory.SOCIAL])
        assertEquals(1, counts[ProactiveCategory.SCHEDULE])
        assertEquals(4, counts[ProactiveCategory.ALL])
        assertEquals(0, counts[ProactiveCategory.ARCHIVED])
        assertEquals(ProactiveCategory.tabs.toSet(), counts.keys)
    }

    @Test
    fun quietHoursArchiveMessagesAndDropUnreadBadges() {
        val localZone = ZoneId.systemDefault()
        fun localAt(hour: Int, minute: Int): Long =
            ZonedDateTime.of(2026, 12, 21, hour, minute, 0, 0, localZone).toInstant().toEpochMilli()
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
        )
        val byId = proposals.associateBy { it.id }
        val messages = listOf(
            message("night", timestamp = localAt(23, 30), proposalId = "p1", category = ProactiveCategory.STUDY),
            message("early", timestamp = localAt(7, 10), proposalId = "p2"),
            message("day", timestamp = localAt(9, 0), proposalId = "p1"),
            message("dawnEdge", timestamp = localAt(7, 30), proposalId = "p1"),
        )
        val quiet = "23:00 - 07:30"
        assertEquals(
            listOf("dawnEdge", "day"),
            ProactiveStream.visibleMessages(messages, ProactiveCategory.ALL, byId, quiet).map { it.id },
        )
        assertEquals(
            listOf("early", "night"),
            ProactiveStream.visibleMessages(messages, ProactiveCategory.ARCHIVED, byId, quiet).map { it.id },
        )
        assertEquals(
            listOf("dawnEdge", "day"),
            ProactiveStream.visibleMessages(messages, ProactiveCategory.STUDY, byId, quiet).map { it.id },
        )
        val counts = ProactiveStream.unreadCounts(messages, proposals, quiet)
        assertEquals(2, counts[ProactiveCategory.STUDY])
        assertEquals(0, counts[ProactiveCategory.SOCIAL])
        assertEquals(2, counts[ProactiveCategory.ALL])
        assertEquals(0, counts[ProactiveCategory.ARCHIVED])
    }

    @Test
    fun unreadJumpAnchorOnlyPointsAtOldestUnreadAboveTheViewport() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
        )
        val messages = listOf(
            message("m1", timestamp = at(2026, 12, 20, 9, 0), proposalId = "p1"),
            message("m2", timestamp = at(2026, 12, 20, 18, 0), proposalId = "p2"),
            message("m3", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1"),
        )
        // [date 昨天的胶囊, m1, m2, date 今天的胶囊, m3] -> bubbles at indexes 1, 2, 4
        val items = ProactiveStream.withDateCapsules(messages, now, zone)
        assertEquals(5, items.size)
        val allUnread = setOf("m1", "m2", "m3")

        // Nothing unread -> no button.
        assertNull(ProactiveStream.unreadJumpAnchor(items, 4, emptySet()))

        // All unread already inside the viewport (first visible is the oldest unread) -> hidden.
        assertNull(ProactiveStream.unreadJumpAnchor(items, 1, allUnread))

        // Page pinned at the bottom: only m3 visible, m1..m3 unread above -> count all 3, jump m1.
        val above = ProactiveStream.unreadJumpAnchor(items, 4, allUnread)!!
        assertEquals("m1", above.messageId)
        assertEquals(1, above.index)
        assertEquals(3, above.count)

        // m1 was read: the oldest unread is the next bubble (m2), m3 still counts.
        val nextUnread = ProactiveStream.unreadJumpAnchor(items, 4, setOf("m2", "m3"))!!
        assertEquals("m2", nextUnread.messageId)
        assertEquals(2, nextUnread.index)
        assertEquals(2, nextUnread.count)

        // Only the already-visible newest unread remains -> hidden even though unread exists above? no:
        assertNull(ProactiveStream.unreadJumpAnchor(items, 4, setOf("m3")))
        // ... and if the list scrolled up so m2 is first visible, m2 is no longer "above".
        val middle = ProactiveStream.unreadJumpAnchor(items, 2, setOf("m1", "m2", "m3"))!!
        assertEquals("m1", middle.messageId)
        assertNull(ProactiveStream.unreadJumpAnchor(items, 2, setOf("m2", "m3")))
    }

    @Test
    fun unreadReadBatchClearsWholeTabOnceOldestUnreadReachesTheViewport() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
        )
        val messages = listOf(
            message("m1", timestamp = at(2026, 12, 20, 9, 0), proposalId = "p1"),
            message("m2", timestamp = at(2026, 12, 20, 18, 0), proposalId = "p2"),
            message("m3", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1"),
        )
        // [date capsule, m1, m2, date capsule, m3] -> bubbles at indexes 1, 2, 4
        val items = ProactiveStream.withDateCapsules(messages, now, zone)
        val allUnread = setOf("m1", "m2", "m3")

        // Pinned at the bottom, only m3 visible: just the bubble on screen is read (fresh
        // arrival); the older ones stay unread so the badge does not vanish without scrolling.
        assertEquals(
            setOf("m3"),
            ProactiveStream.unreadReadBatch(items, allUnread, 4, 4, nearBottom = true),
        )

        // Scrolling up through history: m2 is on screen but the oldest unread (m1) is still
        // above, so nothing is cleared — no one-by-one countdown on the way up.
        assertTrue(ProactiveStream.unreadReadBatch(items, allUnread, 2, 3, nearBottom = false).isEmpty())

        // Reaching the top of the unread block (m1 on screen) clears every unread at once.
        assertEquals(allUnread, ProactiveStream.unreadReadBatch(items, allUnread, 1, 3, nearBottom = false))
        // Same when the jump-to-unread pill lands on the oldest unread at the top edge.
        assertEquals(allUnread, ProactiveStream.unreadReadBatch(items, allUnread, 1, 1, nearBottom = false))
        // Even if the newest unread is still below the fold, the whole tab goes to zero together.
        assertEquals(allUnread, ProactiveStream.unreadReadBatch(items, allUnread, 1, 2, nearBottom = false))

        // Nothing unread / empty layout -> nothing to clear.
        assertTrue(ProactiveStream.unreadReadBatch(items, emptySet(), 1, 3, nearBottom = false).isEmpty())
        assertTrue(ProactiveStream.unreadReadBatch(items, allUnread, 0, -1, nearBottom = true).isEmpty())
    }

    @Test
    fun unreadMessagesFollowCurrentCategoryAndSkipReadOrArchived() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
        )
        val messages = listOf(
            message("u1", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1", category = ProactiveCategory.STUDY),
            message("u2", timestamp = at(2026, 12, 21, 9, 5), proposalId = "p2", category = ProactiveCategory.SOCIAL),
            message("u3", timestamp = at(2026, 12, 21, 9, 6), proposalId = "p1", category = ProactiveCategory.STUDY, read = true),
            message("u4", role = "user", timestamp = at(2026, 12, 21, 9, 7), proposalId = "p1", category = ProactiveCategory.STUDY),
            message("u5", timestamp = at(2026, 12, 21, 9, 8), proposalId = "p1", category = ProactiveCategory.STUDY, read = true),
        )

        assertEquals(
            listOf("u1"),
            ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.STUDY).map { it.id },
        )
        assertEquals(
            listOf("u2"),
            ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.SOCIAL).map { it.id },
        )
        assertEquals(
            listOf("u1", "u2"),
            ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.ALL).map { it.id },
        )
        assertTrue(ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.SCHEDULE).isEmpty())
        assertTrue(ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.ARCHIVED).isEmpty())

        // Switching to 学习 switches both the unread set and the jump target.
        val studyItems = ProactiveStream.withDateCapsules(
            ProactiveStream.visibleMessages(messages, ProactiveCategory.STUDY, proposals.associateBy { it.id }),
            now,
            zone,
        )
        val studyUnread = ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.STUDY)
            .map { it.id }
            .toSet()
        val anchor = ProactiveStream.unreadJumpAnchor(studyItems, studyItems.size - 1, studyUnread)!!
        assertEquals("u1", anchor.messageId)
        assertEquals(1, anchor.count)
    }

    @Test
    fun unreadMessagesExcludeQuietHoursArchivedItemsEvenInArchivedTab() {
        val localZone = ZoneId.systemDefault()
        fun localAt(hour: Int, minute: Int): Long =
            ZonedDateTime.of(2026, 12, 21, hour, minute, 0, 0, localZone).toInstant().toEpochMilli()
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.STUDY),
        )
        val messages = listOf(
            message("night", timestamp = localAt(23, 30), proposalId = "p1", category = ProactiveCategory.STUDY),
            message("day", timestamp = localAt(9, 0), proposalId = "p2", category = ProactiveCategory.STUDY),
        )
        val quiet = "23:00 - 07:30"
        assertEquals(
            listOf("day"),
            ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.STUDY, quiet).map { it.id },
        )
        assertEquals(
            listOf("day"),
            ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.ALL, quiet).map { it.id },
        )
        assertTrue(
            ProactiveStream.unreadMessages(messages, proposals, ProactiveCategory.ARCHIVED, quiet).isEmpty(),
        )
    }

    @Test
    fun readMessagesDropOutOfUnreadBadges() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY),
            proposal("p2", ProactiveCategory.SOCIAL),
        )
        val messages = listOf(
            message("m1", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1"),
            message("m2", timestamp = at(2026, 12, 21, 9, 1), proposalId = "p2", read = true),
            message("m3", timestamp = at(2026, 12, 21, 9, 2), proposalId = "p1", read = true),
        )
        val counts = ProactiveStream.unreadCounts(messages, proposals)
        assertEquals(1, counts[ProactiveCategory.STUDY])
        assertEquals(0, counts[ProactiveCategory.SOCIAL])
        assertEquals(1, counts[ProactiveCategory.ALL])
    }

    @Test
    fun searchMatchesMessagesAcrossTextAndLinkedProposalFields() {
        val proposals = listOf(
            proposal("p1", ProactiveCategory.STUDY, title = "高等数学作业", summary = "第3章习题 12月30日 截止", situation = "学习通发来作业提醒"),
            proposal("p2", ProactiveCategory.SOCIAL, title = "攀登杯签到", summary = "群里签到开始了"),
        )
        val messages = listOf(
            message("m1", text = "你的**高等数学**作业 12月30日 截止", timestamp = at(2026, 12, 21, 9, 0), proposalId = "p1", sourceLabel = "学习通"),
            message("m2", text = "攀登杯签到开始了", timestamp = at(2026, 12, 21, 9, 5), proposalId = "p2", sourceLabel = "QQ"),
            message("m3", text = "今天天气不错", timestamp = at(2026, 12, 21, 9, 10), sourceLabel = "微信"),
        )
        val records = listOf(
            record("r1", title = "学习通", text = "高等数学作业 截止提醒", postedAt = at(2026, 12, 21, 8, 0)),
            record("r2", title = "QQ", text = "攀登杯签到", threadLabel = "攀登杯通知群", postedAt = at(2026, 12, 21, 8, 30)),
            record("r3", title = "菜鸟驿站", text = "快递已到", appLabel = "短信", postedAt = at(2026, 12, 21, 7, 0)),
        )

        val hit = ProactiveStream.search("高等数学 截止", messages, proposals, records)
        assertEquals(listOf("m1"), hit.messages.map { it.id })
        assertEquals(listOf("r1"), hit.records.map { it.id })

        val social = ProactiveStream.search("签到", messages, proposals, records)
        assertEquals(listOf("m2"), social.messages.map { it.id })
        assertEquals(listOf("r2"), social.records.map { it.id })

        val byProposalField = ProactiveStream.search("发来作业提醒", messages, proposals, records)
        assertEquals(listOf("m1"), byProposalField.messages.map { it.id })

        val byThread = ProactiveStream.search("通知群", messages, proposals, records)
        assertTrue(byThread.messages.isEmpty())
        assertEquals(listOf("r2"), byThread.records.map { it.id })
    }

    @Test
    fun searchIsCaseInsensitiveAndHandlesEmptyQueryAndLimit() {
        val messages = (1..5).map { index ->
            message(
                "m$index",
                text = "DDL 提醒 $index",
                timestamp = at(2026, 12, 21, 9, index),
            )
        }
        val records = listOf(
            record("r1", text = "ddl 记录", postedAt = at(2026, 12, 21, 8, 0)),
            record("r2", text = "DDL 记录 2", postedAt = at(2026, 12, 21, 9, 0)),
        )
        val hit = ProactiveStream.search("ddl", messages, emptyList(), records, limit = 2)
        assertEquals(listOf("m4", "m5"), hit.messages.map { it.id })
        assertEquals(listOf("r2", "r1"), hit.records.map { it.id })

        val blank = ProactiveStream.search("   ", messages, emptyList(), records)
        assertTrue(blank.messages.isEmpty())
        assertTrue(blank.records.isEmpty())

        val none = ProactiveStream.search("不存在的关键词", messages, emptyList(), records)
        assertTrue(none.messages.isEmpty() && none.records.isEmpty())
    }
}
