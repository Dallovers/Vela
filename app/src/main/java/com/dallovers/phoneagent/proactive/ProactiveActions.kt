package com.dallovers.phoneagent.proactive

import android.content.Context
import java.time.ZonedDateTime

/** Result of asking Vela to turn a proactive card into a calendar event. */
sealed interface ProposalCalendarResult {
    /** A draft was built; [write] says whether it was inserted or needs the user's tap. */
    data class Ready(val draft: CalendarDraft, val write: CalendarWriteOutcome) : ProposalCalendarResult

    /** The proposal text contains no recognisable deadline. */
    data object NoDeadline : ProposalCalendarResult
}

/**
 * Glue behind the "写入日历" action on proactive cards.
 *
 * UI code only needs:
 * ```
 * when (val result = ProactiveActions.writeProposalToCalendar(context, proposal)) {
 *     is ProposalCalendarResult.Ready -> when (val write = result.write) {
 *         is CalendarWriteOutcome.Inserted -> toast("已写入日历")
 *         is CalendarWriteOutcome.NeedPermission -> context.startActivity(write.fallbackIntent)
 *         ...
 *     }
 *     ProposalCalendarResult.NoDeadline -> toast("这条建议里没有识别到截止时间")
 * }
 * ```
 */
object ProactiveActions {
    /** Builds a calendar draft from the deadline mentioned in the proposal, or null if none. */
    fun calendarDraftFor(proposal: ProactiveProposal, now: ZonedDateTime = ZonedDateTime.now()): CalendarDraft? {
        val text = buildString {
            append(proposal.title).append('\n')
            append(proposal.summary).append('\n')
            append(proposal.recommendedPrompt)
        }
        val deadline = DeadlineParser.find(text, now) ?: return null
        val description = buildString {
            append("来自 Vela 主动建议：\n")
            append(proposal.summary)
            if (proposal.relatedAttachmentHint.isNotBlank()) append("\n").append(proposal.relatedAttachmentHint)
        }
        return deadline.toCalendarDraft(proposal.title, description)
    }

    fun writeProposalToCalendar(
        context: Context,
        proposal: ProactiveProposal,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): ProposalCalendarResult {
        val draft = calendarDraftFor(proposal, now) ?: return ProposalCalendarResult.NoDeadline
        return ProposalCalendarResult.Ready(draft, CalendarTool.write(context, draft))
    }
}
