package com.dallovers.phoneagent.autonomy

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class ParsedReminder(
    val title: String,
    val triggerAtMillis: Long,
    val endAtMillis: Long = 0L,
    val location: String = "",
    val leadMinutes: Int = 0,
    val isAllDay: Boolean = false,
    val confidence: Double = 0.0,
    val summaryText: String = "",
)

/**
 * Zero-token, offline Chinese reminder and schedule parser. Never fabricates a
 * timestamp when the utterance has no usable time expression.
 */
class NaturalReminderParser {
    fun parse(
        text: String,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.of("Asia/Shanghai"),
    ): ParsedReminder? {
        val normalized = normalize(text)
        if (normalized.isBlank()) return null
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId)
        val blanks = normalized.toCharArray()

        // 1. Lead time (e.g. 提前15分钟 / 提前半小时) does not define the trigger.
        var leadMinutes = 0
        val leadHint = StringBuilder()
        LEAD_REGEX.find(normalized)?.let { m ->
            val amount = parseCnNumber(m.groupValues[1])
            val unit = m.groupValues[2]
            if (amount != null) {
                leadMinutes = if (unit == "小时" && m.groupValues[1] != "半") amount * 60 else amount
            }
            blanks.blank(m.range)
            leadHint.append(' ').append(m.value.trim())
        }

        // 2. Relative offsets.
        var relativeMinutes: Long? = null
        var relativeDays: Long? = null
        val timeHint = StringBuilder()
        RELATIVE_REGEX.find(String(blanks))?.let { m ->
            val amount = parseCnNumber(m.groupValues[1])
            if (amount != null) {
                when (m.groupValues[2]) {
                    "分钟" -> relativeMinutes = amount.toLong()
                    "小时" -> relativeMinutes = if (m.groupValues[1] == "半") 30L else amount * 60L
                    "天" -> relativeDays = amount.toLong()
                    "周", "星期", "个星期" -> relativeDays = amount * 7L
                }
            }
            blanks.blank(m.range)
            timeHint.append(' ').append(m.value.trim())
        }

        // 3. Absolute date (2027-01-05 / 12月30日 / 1月5号).
        var explicitDate: LocalDate? = null
        ABS_DATE_REGEX.find(String(blanks))?.let { m ->
            explicitDate = when {
                m.groupValues[1].isNotBlank() -> parseIsoDate(m.groupValues[1])
                else -> {
                    val month = m.groupValues.getOrNull(2)?.toIntOrNull()
                    val day = m.groupValues.getOrNull(3)?.toIntOrNull()
                    if (month != null && day != null) {
                        val rolledYear = if (month < now.monthValue ||
                            (month == now.monthValue && day < now.dayOfMonth)
                        ) now.year + 1 else now.year
                        safeDate(rolledYear, month, day)
                    } else null
                }
            }
            if (explicitDate != null) {
                blanks.blank(m.range)
                timeHint.append(' ').append(m.value.trim())
            }
        }

        // 4. Day anchors (今天/明天/大后天/今晚/明早/本周五/下周二/周五).
        var dayWord: String = ""
        var impliedPeriod: String = ""
        DAY_WORD_REGEX.find(String(blanks))?.let { m ->
            val word = m.value
            dayWord = word
            impliedPeriod = when {
                word.contains("晚") -> "晚上"
                word.contains("早") -> "早上"
                else -> ""
            }
            explicitDate = resolveDayWord(word, now.toLocalDate())
            blanks.blank(m.range)
            timeHint.append(' ').append(word)
        }

        // 5. Clock expression (早8点 / 上午9点半 / 下午3点15 / 晚上八点 / 23:59前).
        var clockHour: Int? = null
        var clockMinute: Int? = null
        var clockNextDay = false
        var invalidClock = false
        var period: String = ""
        var clockEnd = -1
        CLOCK_REGEX.find(String(blanks))?.let { m ->
            val rawHour = m.groupValues[2]
            val parsedHour = parseCnNumber(rawHour)
            val parsedMinute = when {
                m.groupValues[3] == "半" -> 30
                m.groupValues[3] == "一刻" -> 15
                m.groupValues[4].isNotBlank() -> parseCnNumber(m.groupValues[4])
                else -> 0
            }
            if (parsedHour != null && parsedMinute != null) {
                period = m.groupValues[1].ifBlank { impliedPeriod }
                val converted = applyPeriod(parsedHour, period)
                if (converted != null) {
                    clockHour = converted.first
                    clockMinute = parsedMinute
                    clockNextDay = converted.second
                    clockEnd = m.range.last
                } else {
                    invalidClock = true
                }
            } else {
                invalidClock = true
            }
            blanks.blank(m.range)
            timeHint.append(' ').append(m.value.trim().trimEnd('前'))
        }
        if (invalidClock) return null

        // 6. Optional end clock (下午3点到4点 / 09:30到10:30).
        var endAtMillis = 0L
        if (clockEnd >= 0) {
            END_CLOCK_REGEX.find(String(blanks), startIndex = minOf(clockEnd + 1, blanks.lastIndex))?.let { m ->
                val parsedEndHour = parseCnNumber(m.groupValues[1])
                val parsedEndMinute = when {
                    m.groupValues[2] == "半" -> 30
                    m.groupValues[3].isNotBlank() -> parseCnNumber(m.groupValues[3])
                    else -> 0
                }
                if (parsedEndHour != null && parsedEndMinute != null) {
                    val converted = applyPeriod(parsedEndHour, period)
                    if (converted != null) {
                        endAtMillis = candidateMillis(
                            zoneId,
                            now.toLocalDate().plusDays(if (converted.second) 1 else 0),
                            converted.first,
                            parsedEndMinute,
                        )
                    }
                }
                blanks.blank(m.range)
            }
        }

        // 7. Resolve the single trigger timestamp; no time expression → null.
        val hasDateAnchor = explicitDate != null || dayWord.isNotBlank() || relativeDays != null
        val isValidClock = clockHour != null && clockMinute != null
        if (!isValidClock && relativeMinutes == null && !hasDateAnchor) return null

        var confidence = 0.9
        val baseDate: LocalDate
        val hour: Int
        val minute: Int
        when {
            relativeMinutes != null && !isValidClock && explicitDate == null && dayWord.isBlank() -> {
                val target = now.plusMinutes(relativeMinutes!!)
                return buildResult(
                    blanks = blanks,
                    trigger = target.atZone(zoneId).toInstant().toEpochMilli(),
                    endAtMillis = 0L,
                    leadMinutes = leadMinutes,
                    isAllDay = false,
                    confidence = 0.95,
                    timeHint = timeHint.toString().trim(),
                    leadHint = leadHint.toString().trim(),
                )
            }
            isValidClock -> {
                baseDate = (explicitDate
                    ?: if (relativeDays != null) now.toLocalDate().plusDays(relativeDays!!)
                    else now.toLocalDate()).plusDays(if (clockNextDay) 1 else 0)
                hour = clockHour!!
                minute = clockMinute!!
                if (hour !in 0..23 || minute !in 0..59) return null
                if (!hasDateAnchor) confidence = 0.75
            }
            relativeDays != null -> {
                baseDate = now.toLocalDate().plusDays(relativeDays!!)
                hour = 9
                minute = 0
                confidence = 0.7
            }
            else -> {
                baseDate = explicitDate ?: return null
                hour = when {
                    impliedPeriod == "晚上" -> 20
                    impliedPeriod == "早上" -> 8
                    else -> 9
                }
                minute = 0
                confidence = 0.7
            }
        }

        var trigger = LocalDateTime.of(baseDate, java.time.LocalTime.of(hour, minute))
        if (!hasDateAnchor && trigger <= now) {
            trigger = trigger.plusDays(1)
            confidence = 0.65
        }

        val triggerMillis = trigger.atZone(zoneId).toInstant().toEpochMilli()
        if (endAtMillis in 1..triggerMillis) endAtMillis += 86_400_000L
        val isAllDay = ALL_DAY_REGEX.containsMatchIn(String(blanks))
        if (isAllDay) blanks.blank(ALL_DAY_REGEX.find(String(blanks))!!.range)

        return buildResult(
            blanks = blanks,
            trigger = triggerMillis,
            endAtMillis = endAtMillis,
            leadMinutes = leadMinutes,
            isAllDay = isAllDay,
            confidence = confidence,
            timeHint = timeHint.toString().trim(),
            leadHint = leadHint.toString().trim(),
        )
    }

    private fun buildResult(
        blanks: CharArray,
        trigger: Long,
        endAtMillis: Long,
        leadMinutes: Int,
        isAllDay: Boolean,
        confidence: Double,
        timeHint: String,
        leadHint: String,
    ): ParsedReminder {
        // 8. Location from the remaining text.
        var location = ""
        val working = String(blanks)
        LOCATION_REGEX.find(working)?.let { m ->
            val candidate = m.groupValues[1].trim()
            if (candidate.length >= 2) {
                location = candidate
                blanks.blank(m.range)
            }
        }
        val result = String(blanks)
        var title = PREFIX_REGEX.replace(result.trim(), "").trim()
        title = FILLER_REGEX.replace(title, "").trim()
            .trim('：', ':', '，', ',', '。', '、', '；', ';', '！', '!', '？', '?', ' ', '-')
            .replace(WHITESPACE_REGEX, " ")
        if (title.isBlank()) title = "提醒"

        val summary = buildString {
            append(title)
            if (location.isNotBlank()) append("，在").append(location)
            if (timeHint.isNotBlank()) append("，").append(timeHint.replace(WHITESPACE_REGEX, ""))
            if (leadHint.isNotBlank()) append("，").append(leadHint.replace(WHITESPACE_REGEX, ""))
        }.take(60).trimEnd('，', ' ', '。')

        return ParsedReminder(
            title = title,
            triggerAtMillis = trigger,
            endAtMillis = endAtMillis,
            location = location,
            leadMinutes = leadMinutes,
            isAllDay = isAllDay,
            confidence = confidence,
            summaryText = summary,
        )
    }

    private fun candidateMillis(zoneId: ZoneId, date: LocalDate, hour: Int, minute: Int): Long =
        LocalDateTime.of(date, java.time.LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)))
            .atZone(zoneId).toInstant().toEpochMilli()

    private fun applyPeriod(rawHour: Int, period: String): Pair<Int, Boolean>? {
        var hour = rawHour
        var nextDay = false
        when (period) {
            "下午", "傍晚", "晚上", "晚", "夜里", "中午" -> if (hour in 1..11) hour += 12
            "早", "早上", "上午" -> if (hour == 12) hour = 0
        }
        if (period in setOf("晚上", "晚", "夜里") && hour == 12) {
            hour = 0
            nextDay = true
        }
        if (hour !in 0..23) return null
        return hour to nextDay
    }

    private fun resolveDayWord(word: String, today: LocalDate): LocalDate {
        val currentIso = today.dayOfWeek.value
        if (word.contains("大后天")) return today.plusDays(3)
        if (word.contains("后天")) return today.plusDays(2)
        if (word.contains("明天") || word.contains("明早") || word.contains("明晚")) return today.plusDays(1)
        if (word.contains("今天") || word.contains("今晚") || word.contains("今早")) return today
        val weekdayChar = word.last()
        val targetIso = WEEKDAYS[weekdayChar] ?: return today
        val delta = (targetIso - currentIso + 7) % 7
        return if (word.startsWith("下周")) {
            today.plusDays((7 - currentIso + targetIso).toLong())
        } else {
            today.plusDays(delta.toLong())
        }
    }

    private fun parseIsoDate(raw: String): LocalDate? {
        val cleaned = raw.replace('年', '-').replace('月', '-').replace('日', ' ')
            .replace('/', '-').trim().trimEnd('-')
        val parts = cleaned.split('-').mapNotNull { it.toIntOrNull() }
        return if (parts.size == 3) safeDate(parts[0], parts[1], parts[2]) else null
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()

    private fun parseCnNumber(raw: String): Int? {
        if (raw.isBlank()) return null
        if (raw.all { it.isDigit() }) return raw.toIntOrNull()
        if (raw == "半") return 30
        if (raw == "一刻") return 15
        val digits = mapOf('一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        return when {
            raw == "十" -> 10
            raw.length == 2 && raw[0] == '十' -> 10 + (digits[raw[1]] ?: return null)
            raw.length == 2 && raw[1] == '十' -> (digits[raw[0]] ?: return null) * 10
            raw.length == 3 && raw[1] == '十' ->
                (digits[raw[0]] ?: return null) * 10 + (digits[raw[2]] ?: return null)
            raw.length == 1 -> digits[raw[0]]
            else -> null
        }
    }

    private fun normalize(raw: String): String = raw.trim().map { ch ->
        when (ch) {
            in '\uFF10'..'\uFF19' -> ('0'.code + (ch - '\uFF10')).toChar()
            '\uFF1A' -> ':'
            '\uFF0C' -> ','
            '\u3002' -> '。'
            '\uFF1F' -> '?'
            '\uFF01' -> '!'
            else -> ch
        }
    }.joinToString("")

    private fun CharArray.blank(range: IntRange) {
        for (i in maxOf(0, range.first)..minOf(lastIndex, range.last)) this[i] = ' '
    }

    private companion object {
        val WEEKDAYS = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '日' to 7, '天' to 7)
        val WHITESPACE_REGEX = Regex("""\s+""")
        val LEAD_REGEX = Regex("""提前\s*(\d{1,2}|[一二两三四五六七八九十半]+)\s*(分钟|小时)?""")
        val RELATIVE_REGEX = Regex("""(\d{1,3}|[一二两三四五六七八九十半]+)\s*(分钟|小时|天|周|个?星期)后""")
        val ABS_DATE_REGEX = Regex("""(\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?)|(\d{1,2})月(\d{1,2})[日号]""")
        val DAY_WORD_REGEX = Regex(
            """大后天|后天|明天|今天|今晚|明早|明晚|今早|本周[一二三四五六日天]|这周[一二三四五六日天]|下周[一二三四五六日天]|(?:周|星期)[一二三四五六日天]""",
        )
        val CLOCK_REGEX = Regex(
            """(早上|上午|中午|下午|傍晚|晚上|早|晚|夜里)?\s*(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*(?:点|时|:|：)\s*(一刻|半|(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*分?)?\s*前?""",
        )
        val END_CLOCK_REGEX = Regex(
            """到\s*(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*(?:点|时|:|：)\s*(半|(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*分?)?""",
        )
        val ALL_DAY_REGEX = Regex("""全天""")
        val LOCATION_REGEX = Regex(
            """(?:在|到)\s*([A-Za-z0-9\u4e00-\u9fa5]{1,20}?)(?=\s*(?:[，。；;、！!？?]|$|开|交|拿|取|见|上|下|碰|集合|等|发|送|吃|做|写|填|签|领|办|看|聊|拍))""",
        )
        val PREFIX_REGEX = Regex(
            """^(?:帮我记个提醒|帮我设个提醒|帮我定个提醒|帮我记一下|帮我记下|帮我安排|加个日程|新建日程|设置提醒|定个提醒|记个提醒|提醒我|记得|提醒|安排|日程)[：:\s，,]*""",
        )
        val FILLER_REGEX = Regex("""(?:一下|吧|呗|哦|啦|呀)(?=$|[，。；;、！!？?\s])""")
    }
}
