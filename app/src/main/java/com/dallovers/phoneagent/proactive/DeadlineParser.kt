package com.dallovers.phoneagent.proactive

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A date/time the owner is expected to act on, resolved to an absolute instant. */
data class DeadlineCandidate(
    val raw: String,
    val atMillis: Long,
    val dateLabel: String,
    val hasTime: Boolean,
) {
    /** 30-minute calendar block ending at the deadline, with a 30-minute reminder. */
    fun toCalendarDraft(title: String, description: String = ""): CalendarDraft = CalendarDraft(
        title = title.trim().take(60).ifBlank { "待办提醒" },
        startAtMillis = atMillis,
        endAtMillis = atMillis + 30L * 60L * 1000L,
        description = description.trim().take(1000),
        reminderMinutes = 30,
    )
}

/** Plain data passed to the system calendar writer; kept free of Android types for tests. */
data class CalendarDraft(
    val title: String,
    val startAtMillis: Long,
    val endAtMillis: Long,
    val description: String = "",
    val location: String = "",
    val reminderMinutes: Int = 15,
)

/**
 * Extracts the most likely deadline from Chinese free text (notifications, OCR output).
 *
 * Supported shapes: `2026-12-25 23:59`, `2026年12月25日`, `12月25日 23:59`,
 * `12月25号`, `今晚8点`, `明天 18:00`, `截止时间：23:59`.
 * When no clock time is present the deadline defaults to 23:59 on that date.
 */
object DeadlineParser {
    private val FULL_DATE = Regex(
        "(\\d{4})\\s*[年./-]\\s*(\\d{1,2})\\s*[月./-]\\s*(\\d{1,2})\\s*[日号]?" +
            "(?:\\s*(上午|下午|晚上|中午|凌晨|早上)?\\s*(\\d{1,2})\\s*[:：点时]\\s*(\\d{1,2})?\\s*分?)?",
    )
    private val MONTH_DAY = Regex(
        "(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]" +
            "(?:\\s*(上午|下午|晚上|中午|凌晨|早上)?\\s*(\\d{1,2})\\s*[:：点时]\\s*(\\d{1,2})?\\s*分?)?",
    )
    private val RELATIVE_DAY = Regex(
        "(今天|今日|今晚|明天|明日|后天)\\s*(上午|下午|晚上|中午|凌晨|早上)?\\s*(\\d{1,2})\\s*[:：点时]\\s*(\\d{1,2})?\\s*分?",
    )
    private val DEADLINE_TIME_ONLY = Regex(
        "(?:截止|截至|ddl|deadline)[^\\n\\d，,。；;]{0,6}?(上午|下午|晚上|中午|凌晨|早上)?\\s*(\\d{1,2})\\s*[:：点时]\\s*(\\d{1,2})?\\s*分?",
        RegexOption.IGNORE_CASE,
    )
    private val DEADLINE_HINT = Regex("截止|截至|ddl|deadline|前提交|之前提交|结束时间", RegexOption.IGNORE_CASE)
    private val TIME_PART = Regex("(上午|下午|晚上|中午|凌晨|早上)?\\s*(\\d{1,2})\\s*[:：点时]\\s*(\\d{1,2})?\\s*分?")

    fun find(text: String, now: ZonedDateTime): DeadlineCandidate? {
        val source = normalizeDigits(text)
        if (source.isBlank()) return null
        val zone = now.zone
        val scores = mutableListOf<Scored>()

        val fullRanges = FULL_DATE.findAll(source).map { it.range }.toList()
        FULL_DATE.findAll(source).forEach { match ->
            resolveDate(match, source, baseScore = 1, zone = zone, now = now)?.let(scores::add)
        }
        MONTH_DAY.findAll(source).forEach { match ->
            if (fullRanges.any { it.first <= match.range.last && match.range.first <= it.last }) return@forEach
            resolveDate(match, source, baseScore = 0, zone = zone, now = now)?.let(scores::add)
        }
        RELATIVE_DAY.findAll(source).forEach { match ->
            val dayOffset = when (match.groupValues[1]) {
                "明天", "明日" -> 1L
                "后天" -> 2L
                else -> 0L
            }
            val hour = match.groupValues[3].toIntOrNull() ?: return@forEach
            val minute = match.groupValues[4].toIntOrNull() ?: 0
            val prefix = match.groupValues[2].takeIf { it.isNotBlank() }
                ?: if (match.groupValues[1] == "今晚") "晚上" else null
            val resolvedHour = resolveHour(prefix, hour)
            if (resolvedHour !in 0..23 || minute !in 0..59) return@forEach
            val resolved = now.toLocalDate().plusDays(dayOffset).atTime(LocalTime.of(resolvedHour, minute)).atZone(zone)
            val candidate = DeadlineCandidate(
                raw = match.value.trim(),
                atMillis = resolved.toInstant().toEpochMilli(),
                dateLabel = label(resolved, now, hasTime = true),
                hasTime = true,
            )
            scores += Scored(candidate, 1 + scoreContext(match, source, hasTime = true))
        }
        if (scores.none { it.candidate.hasTime }) {
            DEADLINE_TIME_ONLY.findAll(source).forEach { match ->
                val hour = match.groupValues[2].toIntOrNull() ?: return@forEach
                val minute = match.groupValues[3].toIntOrNull() ?: 0
                val resolvedHour = resolveHour(match.groupValues[1].takeIf { it.isNotBlank() }, hour)
                if (resolvedHour !in 0..23 || minute !in 0..59) return@forEach
                var resolved = now.toLocalDate().atTime(LocalTime.of(resolvedHour, minute)).atZone(zone)
                if (resolved.isBefore(now.minusMinutes(1))) resolved = resolved.plusDays(1)
                val candidate = DeadlineCandidate(
                    raw = match.value.trim(),
                    atMillis = resolved.toInstant().toEpochMilli(),
                    dateLabel = label(resolved, now, hasTime = true),
                    hasTime = true,
                )
                scores += Scored(candidate, 1 + scoreContext(match, source, hasTime = true))
            }
        }
        return scores.maxByOrNull { it.score }?.candidate
    }

    private data class Scored(val candidate: DeadlineCandidate, val score: Int)

    /**
     * Resolves a match that contains (year?, month, day, prefix?, hour?, minute?).
     * FULL_DATE and MONTH_DAY are matched with dedicated patterns; group layout differs,
     * so the calendar fields are re-read from the matched text for MONTH_DAY.
     */
    private fun resolveDate(match: MatchResult, source: String, baseScore: Int, zone: ZoneId, now: ZonedDateTime): Scored? {
        val values = match.groupValues
        val hasYear = values[1].length == 4
        val year = if (hasYear) values[1].toIntOrNull() ?: return null else 0
        val month: Int
        val day: Int
        val prefix: String?
        val hourText: String
        val minuteText: String
        if (hasYear) {
            month = values[2].toIntOrNull() ?: return null
            day = values[3].toIntOrNull() ?: return null
            prefix = values[4].takeIf { it.isNotBlank() }
            hourText = values[5]
            minuteText = values[6]
        } else {
            month = values[1].toIntOrNull() ?: return null
            day = values[2].toIntOrNull() ?: return null
            prefix = values[3].takeIf { it.isNotBlank() }
            hourText = values[4]
            minuteText = values[5]
        }
        if (month !in 1..12 || day !in 1..31) return null
        val hasTime = hourText.isNotBlank()
        val hour = if (hasTime) resolveHour(prefix, hourText.toInt()) else 23
        val minute = if (hasTime) (minuteText.toIntOrNull() ?: 0) else 59
        if (hour !in 0..23 || minute !in 0..59) return null
        val date = runCatching {
            if (hasYear) LocalDate.of(year, month, day) else LocalDate.of(now.year, month, day)
        }.getOrNull() ?: return null
        var resolved = date.atTime(LocalTime.of(hour, minute)).atZone(zone)
        if (!hasYear && resolved.isBefore(now.minusDays(1))) {
            // A month/day that already passed more than a day ago refers to next year.
            resolved = resolved.plusYears(1)
        }
        val candidate = DeadlineCandidate(
            raw = match.value.trim(),
            atMillis = resolved.toInstant().toEpochMilli(),
            dateLabel = label(resolved, now, hasTime),
            hasTime = hasTime,
        )
        return Scored(candidate, baseScore + scoreContext(match, source, hasTime))
    }

    private fun scoreContext(match: MatchResult, source: String, hasTime: Boolean): Int {
        var score = if (hasTime) 1 else 0
        val start = (match.range.first - 12).coerceAtLeast(0)
        val end = (match.range.last + 4).coerceAtMost(source.length)
        if (DEADLINE_HINT.containsMatchIn(source.substring(start, end))) score += 4
        return score
    }

    private fun resolveHour(prefix: String?, hour: Int): Int = when (prefix) {
        "下午", "晚上" -> if (hour in 1..11) hour + 12 else hour
        "中午" -> if (hour in 1..10) hour + 12 else hour
        "凌晨" -> if (hour == 12) 0 else hour
        else -> hour
    }

    private fun label(resolved: ZonedDateTime, now: ZonedDateTime, hasTime: Boolean): String {
        val pattern = when {
            !hasTime && resolved.year == now.year -> "M月d日 23:59"
            !hasTime -> "yyyy年M月d日 23:59"
            resolved.year == now.year -> "M月d日 HH:mm"
            else -> "yyyy年M月d日 HH:mm"
        }
        return resolved.format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA))
    }

    private fun normalizeDigits(text: String): String = buildString(text.length) {
        for (ch in text) {
            append(
                when (ch) {
                    in '０'..'９' -> '0' + (ch - '０')
                    '：' -> ':'
                    '／' -> '/'
                    else -> ch
                },
            )
        }
    }

    /** Public for tests: parse a standalone time fragment such as `晚上8点` or `18:30`. */
    internal fun parseTimeFragment(fragment: String): Pair<Int, Int>? {
        val match = TIME_PART.find(normalizeDigits(fragment)) ?: return null
        val hour = match.groupValues[2].toIntOrNull() ?: return null
        val minute = match.groupValues[3].toIntOrNull() ?: 0
        val resolved = resolveHour(match.groupValues[1].takeIf { it.isNotBlank() }, hour)
        if (resolved !in 0..23 || minute !in 0..59) return null
        return resolved to minute
    }
}
