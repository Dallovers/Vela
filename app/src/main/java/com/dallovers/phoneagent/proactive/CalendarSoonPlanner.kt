package com.dallovers.phoneagent.proactive

/** One calendar event that is close enough to surface as a proactive signal. */
data class UpcomingEventCandidate(
    val title: String,
    val beginAt: Long,
    val minutesUntil: Long,
    val location: String,
)

/**
 * Pure selection logic for the "日历事项临近提醒" rule: keeps events that start within
 * the lead window (default 45 minutes, at least one minute away), soonest first.
 */
object CalendarSoonPlanner {
    const val DEFAULT_LEAD_MS = 45L * 60L * 1000L
    private const val MIN_LEAD_MS = 60L * 1000L

    fun due(
        events: List<UpcomingEvent>,
        now: Long,
        leadMs: Long = DEFAULT_LEAD_MS,
    ): List<UpcomingEventCandidate> {
        val horizon = now + leadMs.coerceAtLeast(MIN_LEAD_MS)
        return events
            .asSequence()
            .filter { it.title.isNotBlank() && it.beginAt in (now + MIN_LEAD_MS)..horizon }
            .sortedBy { it.beginAt }
            .map { event ->
                val minutes = ((event.beginAt - now) / 60_000L).coerceAtLeast(1L)
                UpcomingEventCandidate(
                    title = event.title.trim().take(60),
                    beginAt = event.beginAt,
                    minutesUntil = minutes,
                    location = event.location.trim(),
                )
            }
            .toList()
    }
}
