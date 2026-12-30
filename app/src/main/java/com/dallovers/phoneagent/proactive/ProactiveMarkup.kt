package com.dallovers.phoneagent.proactive

/** One inline run of a proactive message after parsing `**bold**`, `` `code` `` and file names. */
data class ProactiveRichSpan(
    val text: String,
    val bold: Boolean = false,
    val code: Boolean = false,
    val file: Boolean = false,
)

/** One visual line of a proactive message: optional bullet + inline spans. */
data class ProactiveRichLine(
    val spans: List<ProactiveRichSpan>,
    val bullet: Boolean = false,
) {
    val plainText: String get() = spans.joinToString("") { it.text }
}

/**
 * Tiny deterministic Markdown subset used by the Proactive Chat bubble body (L4):
 * `**重点**` bold, `` `code` `` inline code, file names (`作业.txt`, `notes.md` ...) and
 * `• ` / `- ` / `* ` bullet lines. Everything else is kept verbatim.
 */
object ProactiveMarkup {
    private val BULLET = Regex("^\\s*(?:[•·]|[-*])\\s+(.*)$")
    private val FILE_NAME = Regex(
        "[A-Za-z0-9\\u4e00-\\u9fff][A-Za-z0-9\\u4e00-\\u9fff._\\-]{1,60}\\.(?:txt|md|markdown|pdf|docx?|pptx?|xlsx?|csv|zip|kt|java|py|json|log)",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String): List<ProactiveRichLine> {
        val normalised = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = ArrayList<ProactiveRichLine>()
        for (raw in normalised.split('\n')) {
            val trimmed = raw.trimEnd()
            if (trimmed.isBlank()) continue
            val bullet = BULLET.matchEntire(trimmed)
            val content = bullet?.groupValues?.getOrNull(1)?.trim().orEmpty()
            lines += if (bullet != null && content.isNotEmpty()) {
                ProactiveRichLine(spans = parseInline(content), bullet = true)
            } else {
                ProactiveRichLine(spans = parseInline(trimmed.trimStart()), bullet = false)
            }
        }
        return lines
    }

    /** Flattens markup for places that cannot render spans (notifications, titles). */
    fun plain(text: String): String =
        parse(text).joinToString("\n") { line ->
            (if (line.bullet) "• " else "") + line.plainText
        }

    private fun parseInline(input: String): List<ProactiveRichSpan> {
        val result = ArrayList<ProactiveRichSpan>()
        val plain = StringBuilder()
        var bold = false
        var index = 0

        fun flushPlain() {
            if (plain.isEmpty()) return
            val text = plain.toString()
            plain.setLength(0)
            var pos = 0
            FILE_NAME.findAll(text).forEach { match ->
                if (match.range.first > pos) {
                    result += ProactiveRichSpan(text.substring(pos, match.range.first), bold = bold)
                }
                result += ProactiveRichSpan(match.value, bold = bold, file = true)
                pos = match.range.last + 1
            }
            if (pos < text.length) result += ProactiveRichSpan(text.substring(pos), bold = bold)
        }

        while (index < input.length) {
            if (input.startsWith("**", index)) {
                if (bold) {
                    flushPlain()
                    bold = false
                    index += 2
                    continue
                }
                if (input.indexOf("**", index + 2) > index + 2) {
                    flushPlain()
                    bold = true
                    index += 2
                    continue
                }
            }
            if (input[index] == '`') {
                val end = input.indexOf('`', index + 1)
                if (end > index + 1) {
                    flushPlain()
                    val inner = input.substring(index + 1, end)
                    result += ProactiveRichSpan(
                        text = inner,
                        bold = bold,
                        code = true,
                        file = FILE_NAME.matches(inner),
                    )
                    index = end + 1
                    continue
                }
            }
            plain.append(input[index])
            index++
        }
        flushPlain()
        return mergeAdjacent(result)
    }

    private fun mergeAdjacent(spans: List<ProactiveRichSpan>): List<ProactiveRichSpan> {
        if (spans.size <= 1) return spans
        val merged = ArrayList<ProactiveRichSpan>(spans.size)
        for (span in spans) {
            val last = merged.lastOrNull()
            if (last != null && last.bold == span.bold && last.code == span.code && last.file == span.file) {
                merged[merged.lastIndex] = last.copy(text = last.text + span.text)
            } else {
                merged += span
            }
        }
        return merged
    }
}
