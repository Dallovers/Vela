package com.dallovers.phoneagent.proactive

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One deadline pulled out of a proactive proposal for the pinned「今日要事」bar. */
data class AgendaItem(
    val proposalId: String,
    val title: String,
    val sourceLabel: String,
    val sourceApp: String,
    val conversationKey: String,
    val deadlineAt: Long,
    /** Short label such as "今天 23:59" / "明天 18:00" / "12月25日 10:00". */
    val deadlineLabel: String,
    /** True when the linked proposal was already marked completed (shown ticked). */
    val done: Boolean,
)

/**
 * Pure JVM aggregation behind the pinned「今日要事」bar: extracts deadlines for today and
 * tomorrow from pending / completed proposals so the owner does not have to scroll the
 * chat stream to find out what is due.
 *
 * - dismissed, archived and silent (L1) proposals are ignored;
 * - deadlines are parsed from title / situation / summary / prompt / context with
 *   [DeadlineParser], so notifications and OCR screenshots both feed the bar;
 * - duplicates from the same conversation + deadline collapse into one row;
 * - completed rows sink to the bottom and are rendered ticked.
 */
object ProactiveAgenda {
    const val DEFAULT_HORIZON_DAYS = 2L
    private const val TITLE_MAX = 28

    fun items(
        proposals: List<ProactiveProposal>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        horizonDays: Long = DEFAULT_HORIZON_DAYS,
    ): List<AgendaItem> {
        val zonedNow = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val dayStart = zonedNow.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val horizonEnd = zonedNow.toLocalDate().plusDays(horizonDays.coerceAtLeast(1L))
            .atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        return proposals.asSequence()
            .filter { it.status != ProposalStatus.DISMISSED && it.category != ProactiveCategory.ARCHIVED }
            .mapNotNull { proposal -> toItem(proposal, zonedNow, zone, dayStart, horizonEnd) }
            .distinctBy { "${it.conversationKey.ifBlank { it.proposalId }}|${it.deadlineAt}" }
            .sortedWith(compareBy<AgendaItem> { it.done }.thenBy { it.deadlineAt }.thenBy { it.title })
            .toList()
    }

    /** "今天 23:59" / "明天 18:00" / "12月25日 10:00". */
    fun relativeLabel(at: ZonedDateTime, now: ZonedDateTime): String {
        val time = at.format(DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA))
        return when (ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())) {
            0L -> "今天 $time"
            1L -> "明天 $time"
            -1L -> "昨天 $time"
            else -> "${at.monthValue}月${at.dayOfMonth}日 $time"
        }
    }

    private fun toItem(
        proposal: ProactiveProposal,
        zonedNow: ZonedDateTime,
        zone: ZoneId,
        dayStart: Long,
        horizonEnd: Long,
    ): AgendaItem? {
        if (proposal.level == AutonomyLevel.L1_SILENT) return null
        val text = listOf(
            proposal.title,
            proposal.situation,
            proposal.summary,
            proposal.recommendedPrompt,
            proposal.contextSummary,
        ).filter { it.isNotBlank() }.joinToString("\n")
        val deadline = DeadlineParser.find(text, zonedNow)
        if (deadline == null) {
            // v5: a background-recon result stays pinned in「今日要事」until the owner handles it,
            // even when the extracted detail carries no explicit deadline.
            if (proposal.mayHaveClearedOriginUnread && proposal.status == ProposalStatus.PENDING) {
                return AgendaItem(
                    proposalId = proposal.id,
                    title = proposal.title.trim().ifBlank { "待确认提醒" }.take(TITLE_MAX),
                    sourceLabel = proposal.sourceLabel.ifBlank { proposal.source.label },
                    sourceApp = proposal.sourceApp,
                    conversationKey = proposal.conversationKey,
                    deadlineAt = Long.MAX_VALUE / 2,
                    deadlineLabel = "待确认",
                    done = false,
                )
            }
            return null
        }
        if (deadline.atMillis !in dayStart..horizonEnd) return null
        val resolved = ZonedDateTime.ofInstant(Instant.ofEpochMilli(deadline.atMillis), zone)
        return AgendaItem(
            proposalId = proposal.id,
            title = proposal.title.trim().ifBlank { deadline.raw }.take(TITLE_MAX),
            sourceLabel = proposal.sourceLabel.ifBlank { proposal.source.label },
            sourceApp = proposal.sourceApp,
            conversationKey = proposal.conversationKey,
            deadlineAt = deadline.atMillis,
            deadlineLabel = relativeLabel(resolved, zonedNow),
            done = proposal.status == ProposalStatus.COMPLETED,
        )
    }
}
