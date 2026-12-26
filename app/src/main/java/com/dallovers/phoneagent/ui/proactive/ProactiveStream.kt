package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.NotificationRecord
import com.dallovers.phoneagent.proactive.ProactiveCategory
import com.dallovers.phoneagent.proactive.ProactiveCategoryClassifier
import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProposalStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** One row of the Proactive Chat stream: a centered date capsule or a message bubble. */
sealed interface ProactiveStreamItem {
    val key: String

    data class DateCapsule(val label: String, override val key: String) : ProactiveStreamItem
    data class Bubble(val message: ProactiveChatMessage, override val key: String) : ProactiveStreamItem
}

data class ProactiveSearchHit(
    val messages: List<ProactiveChatMessage>,
    val records: List<NotificationRecord>,
)

/** Floating「↑ N 条未读」anchor pointing at the oldest unread bubble above the viewport. */
data class ProactiveUnreadAnchor(
    val messageId: String,
    val index: Int,
    val count: Int,
)

/**
 * Pure stream logic for the Proactive Chat page: category filtering, day grouping,
 * unread badges and the keyword search over proactive messages + notification history.
 */
object ProactiveStream {
    fun effectiveCategory(
        message: ProactiveChatMessage,
        proposalsById: Map<String, ProactiveProposal>,
        quietHours: String = "",
    ): ProactiveCategory = ProactiveCategoryClassifier.effectiveCategory(
        message,
        proposalsById[message.proposalId],
        quietHours = ProactiveCategoryClassifier.inQuietHours(message.timestamp, quietHours),
    )

    /** True when a message of [actual] category is shown under the selected [category] tab. */
    fun visibleInCategory(actual: ProactiveCategory, category: ProactiveCategory): Boolean = when (category) {
        ProactiveCategory.ALL -> actual != ProactiveCategory.ARCHIVED
        ProactiveCategory.ARCHIVED -> actual == ProactiveCategory.ARCHIVED
        else -> actual == category
    }

    /** Messages visible under [category], newest last (merged bubbles jump to the newest update). */
    fun visibleMessages(
        messages: List<ProactiveChatMessage>,
        category: ProactiveCategory,
        proposalsById: Map<String, ProactiveProposal>,
        quietHours: String = "",
    ): List<ProactiveChatMessage> = messages
        .filter { message -> visibleInCategory(effectiveCategory(message, proposalsById, quietHours), category) }
        .sortedBy { it.timestamp }

    /**
     * Still-pending, unread reminders visible under [category], oldest first — the「↑ N 条未读」
     * jump button counts these.
     */
    fun unreadMessages(
        messages: List<ProactiveChatMessage>,
        proposals: List<ProactiveProposal>,
        category: ProactiveCategory,
        quietHours: String = "",
    ): List<ProactiveChatMessage> {
        val pending = proposals
            .filter { it.status == ProposalStatus.PENDING && it.level != AutonomyLevel.L1_SILENT }
            .map { it.id }
            .toSet()
        val byId = proposals.associateBy { it.id }
        return messages
            .filter { message ->
                if (message.role != "assistant" || message.read || message.proposalId !in pending) return@filter false
                val actual = effectiveCategory(message, byId, quietHours)
                // Quiet-hours / processed items sit in 已归档 and never count as unread.
                actual != ProactiveCategory.ARCHIVED && visibleInCategory(actual, category)
            }
            .sortedBy { it.timestamp }
    }

    /**
     * Computes the floating「↑ N 条未读」anchor from the rendered [streamItems] (date capsules +
     * bubbles): only when the oldest unread bubble sits above [firstVisibleIndex] (so it is not
     * already in the viewport). Returns null when there is nothing unread or it is already seen.
     */
    fun unreadJumpAnchor(
        streamItems: List<ProactiveStreamItem>,
        firstVisibleIndex: Int,
        unreadIds: Set<String>,
    ): ProactiveUnreadAnchor? {
        if (unreadIds.isEmpty()) return null
        val bubbles = streamItems.mapIndexedNotNull { index, item ->
            val message = (item as? ProactiveStreamItem.Bubble)?.message
            if (message != null && message.id in unreadIds) index to message else null
        }
        if (bubbles.isEmpty()) return null
        val firstIndex = bubbles.minOf { it.first }
        if (firstIndex >= firstVisibleIndex) return null
        return ProactiveUnreadAnchor(
            messageId = bubbles.first { it.first == firstIndex }.second.id,
            index = firstIndex,
            count = bubbles.size,
        )
    }

    /**
     * Which unread ids become read for the current viewport:
     *  - as soon as the oldest unread bubble is on screen (the owner scrolled up to the top of the
     *    unread block), every unread id is cleared in one batch so the badge jumps straight to
     *    zero instead of ticking down bubble by bubble on the way up;
     *  - while pinned [nearBottom], only unread bubbles actually on screen are cleared (a reminder
     *    that just arrived while the owner was reading the newest turn);
     *  - otherwise (browsing history with the oldest unread still above the viewport) nothing is
     *    cleared.
     */
    fun unreadReadBatch(
        streamItems: List<ProactiveStreamItem>,
        unreadIds: Set<String>,
        firstVisibleIndex: Int,
        lastVisibleIndex: Int,
        nearBottom: Boolean,
    ): Set<String> {
        if (unreadIds.isEmpty() || firstVisibleIndex > lastVisibleIndex) return emptySet()
        val oldestUnreadIndex = streamItems.indexOfFirst { item ->
            item is ProactiveStreamItem.Bubble && item.message.id in unreadIds
        }
        if (oldestUnreadIndex < 0) return emptySet()
        if (oldestUnreadIndex in firstVisibleIndex..lastVisibleIndex) return unreadIds
        if (!nearBottom) return emptySet()
        val from = firstVisibleIndex.coerceAtLeast(0)
        val to = (lastVisibleIndex + 1).coerceAtMost(streamItems.size)
        if (from >= to) return emptySet()
        return streamItems.subList(from, to).mapNotNull { item ->
            val message = (item as? ProactiveStreamItem.Bubble)?.message ?: return@mapNotNull null
            message.id.takeIf {
                message.role == "assistant" && !message.read && message.proposalId.isNotBlank()
            }
        }.toSet()
    }

    /** "今天" / "昨天" / "12月19日" / "2025年12月19日". */
    fun dayLabel(
        timestamp: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val day = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when {
            day == today -> "今天"
            day == today.minusDays(1) -> "昨天"
            day.year == today.year -> "${day.monthValue}月${day.dayOfMonth}日"
            else -> "${day.year}年${day.monthValue}月${day.dayOfMonth}日"
        }
    }

    /** Inserts one centered date capsule whenever the local calendar day changes. */
    fun withDateCapsules(
        messages: List<ProactiveChatMessage>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<ProactiveStreamItem> {
        val items = ArrayList<ProactiveStreamItem>(messages.size + 4)
        var lastDay: LocalDate? = null
        messages.forEachIndexed { index, message ->
            val day = Instant.ofEpochMilli(message.timestamp).atZone(zone).toLocalDate()
            if (day != lastDay) {
                items += ProactiveStreamItem.DateCapsule(dayLabel(message.timestamp, now, zone), "date-$day-$index")
                lastDay = day
            }
            items += ProactiveStreamItem.Bubble(message, "msg-${message.id}")
        }
        return items
    }

    /**
     * Unread badge per tab: still-pending proactive reminders grouped by their effective
     * category (so badges shrink as soon as the owner replies, archives, dismisses or
     * simply reads the bubble).
     */
    fun unreadCounts(
        messages: List<ProactiveChatMessage>,
        proposals: List<ProactiveProposal>,
        quietHours: String = "",
    ): Map<ProactiveCategory, Int> {
        val pending = proposals
            .filter { it.status == ProposalStatus.PENDING && it.level != AutonomyLevel.L1_SILENT }
            .map { it.id }
            .toSet()
        val byId = proposals.associateBy { it.id }
        val counts = HashMap<ProactiveCategory, Int>()
        messages.forEach { message ->
            if (message.role != "assistant" || message.read || message.proposalId !in pending) return@forEach
            val category = effectiveCategory(message, byId, quietHours)
            if (category == ProactiveCategory.ALL || category == ProactiveCategory.ARCHIVED) return@forEach
            counts[category] = (counts[category] ?: 0) + 1
        }
        val total = counts.values.sum()
        return ProactiveCategory.tabs.associateWith { tab ->
            when (tab) {
                ProactiveCategory.ALL -> total
                ProactiveCategory.ARCHIVED -> 0
                else -> counts[tab] ?: 0
            }
        }
    }

    /** Keyword search across proactive messages (all categories) and the notification history. */
    fun search(
        query: String,
        messages: List<ProactiveChatMessage>,
        proposals: List<ProactiveProposal>,
        records: List<NotificationRecord>,
        limit: Int = 40,
    ): ProactiveSearchHit {
        val tokens = query.trim().lowercase(Locale.ROOT).split(WS).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return ProactiveSearchHit(emptyList(), emptyList())
        val byId = proposals.associateBy { it.id }
        val messageHits = messages
            .filter { message ->
                val linked = byId[message.proposalId]
                matchesTokens(
                    listOf(
                        message.text,
                        message.sourceLabel,
                        linked?.title.orEmpty(),
                        linked?.summary.orEmpty(),
                        linked?.situation.orEmpty(),
                    ),
                    tokens,
                )
            }
            .sortedBy { it.timestamp }
            .takeLast(limit)
        val recordHits = records
            .filter { record ->
                matchesTokens(listOf(record.title, record.text, record.threadLabel, record.appLabel), tokens)
            }
            .sortedByDescending { it.postedAt }
            .take(limit)
        return ProactiveSearchHit(messageHits, recordHits)
    }

    private val WS = Regex("\\s+")

    private fun matchesTokens(fields: List<String>, tokens: List<String>): Boolean {
        val haystack = fields.joinToString(" ").lowercase(Locale.ROOT)
        return tokens.all { haystack.contains(it) }
    }
}
