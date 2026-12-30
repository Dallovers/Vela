package com.dallovers.phoneagent.ui.chat

/**
 * Pure Kotlin Markdown block and inline parser for Vela assistant responses.
 * Kept free of Android/Compose runtime dependencies so every block and edge case
 * can be verified directly in fast JVM unit tests.
 */
internal enum class MarkdownTableAlign { LEFT, CENTER, RIGHT }

internal enum class MarkdownAlertKind(val label: String) {
    NOTE("说明"),
    TIP("提示"),
    IMPORTANT("重点"),
    WARNING("注意"),
    CAUTION("高危提醒"),
}

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Quote(val text: String, val alert: MarkdownAlertKind? = null) : MarkdownBlock
    data class ListGroup(val items: List<MarkdownListItem>) : MarkdownBlock
    data class Table(
        val headers: List<String>,
        val alignments: List<MarkdownTableAlign>,
        val rows: List<List<String>>,
    ) : MarkdownBlock
    data object Divider : MarkdownBlock
}

internal data class MarkdownListItem(
    val marker: String,
    val text: String,
    val indentLevel: Int = 0,
    val checked: Boolean? = null,
)

internal sealed interface InlineMarkdownToken {
    data class Plain(val text: String) : InlineMarkdownToken
    data class Bold(val text: String) : InlineMarkdownToken
    data class Italic(val text: String) : InlineMarkdownToken
    data class Code(val text: String) : InlineMarkdownToken
    data class Strike(val text: String) : InlineMarkdownToken
    data class Link(val label: String, val url: String) : InlineMarkdownToken
}

internal object VelaMarkdownParser {
    private val headingRegex = Regex("^\\s{0,3}(#{1,4})\\s+(.+?)\\s*#*\\s*$")
    private val dividerRegex = Regex("^\\s{0,3}([-*_])(?:\\s*\\1){2,}\\s*$")
    private val fenceOpenRegex = Regex("^\\s{0,3}(```+|~~~+)([^`~]*)$")
    private val unorderedItemRegex = Regex("^(\\s*)([-*+•])\\s+(.*)$")
    private val orderedItemRegex = Regex("^(\\s*)(\\d+[.)、])\\s+(.*)$")
    private val taskPrefixRegex = Regex("^\\[([ xX])]\\s+(.*)$")
    private val alertHeaderRegex = Regex("^\\[!([A-Za-z]+)]\\s*(.*)$")
    private val tableSeparatorCellRegex = Regex("^:?-{2,}:?$")

    fun parseBlocks(rawText: String, normalizeEscapedNewlines: Boolean = true): List<MarkdownBlock> {
        if (rawText.isBlank()) return emptyList()
        val normalized = rawText.replace("\r\n", "\n")
            .let { if (normalizeEscapedNewlines) unescapeNarrativeNewlines(it) else it }
        val lines = normalized.lines()
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraphBuffer = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuffer.isNotEmpty()) {
                val joined = paragraphBuffer.joinToString("\n").trim()
                if (joined.isNotEmpty()) blocks += MarkdownBlock.Paragraph(joined)
                paragraphBuffer.clear()
            }
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // 1. Fenced code block
            val fenceMatch = fenceOpenRegex.matchEntire(line)
            if (fenceMatch != null) {
                flushParagraph()
                val fenceToken = fenceMatch.groupValues[1]
                val fenceChar = fenceToken.first()
                val lang = fenceMatch.groupValues[2].trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    val candidate = lines[i]
                    val closeTrim = candidate.trim()
                    if (closeTrim.length >= fenceToken.length && closeTrim.all { it == fenceChar }) {
                        i++
                        break
                    }
                    codeLines += candidate
                    i++
                }
                blocks += MarkdownBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n").trimEnd())
                continue
            }

            // 2. Blank line flushes current paragraph
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            // 3. GFM Table: header row followed by valid separator row
            if (i + 1 < lines.size && looksLikeTableRow(line) && isTableSeparatorRow(lines[i + 1])) {
                flushParagraph()
                val headers = splitTableCells(line)
                val rawAligns = splitTableCells(lines[i + 1]).map(::parseCellAlign)
                val colCount = maxOf(headers.size, rawAligns.size)
                val normalizedHeaders = (0 until colCount).map { idx -> headers.getOrElse(idx) { "" } }
                val alignments = (0 until colCount).map { idx -> rawAligns.getOrElse(idx) { MarkdownTableAlign.LEFT } }
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].trim().isNotEmpty() && looksLikeTableRow(lines[i])) {
                    val cells = splitTableCells(lines[i])
                    rows += (0 until colCount).map { idx -> cells.getOrElse(idx) { "" } }
                    i++
                }
                blocks += MarkdownBlock.Table(normalizedHeaders, alignments, rows)
                continue
            }

            // 4. Heading
            val headingMatch = headingRegex.matchEntire(line)
            if (headingMatch != null) {
                flushParagraph()
                blocks += MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2].trim(),
                )
                i++
                continue
            }

            // 5. Horizontal rule
            if (dividerRegex.matches(line)) {
                flushParagraph()
                blocks += MarkdownBlock.Divider
                i++
                continue
            }

            // 6. Blockquote / GitHub-style alert callout
            if (trimmed.startsWith(">")) {
                flushParagraph()
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines += lines[i].trim().removePrefix(">").removePrefix(" ")
                    i++
                }
                val firstLine = quoteLines.firstOrNull().orEmpty()
                val alertMatch = alertHeaderRegex.matchEntire(firstLine)
                val alertKind = alertMatch?.groupValues?.get(1)?.uppercase()?.let { tag ->
                    MarkdownAlertKind.entries.firstOrNull { it.name == tag }
                }
                val body = if (alertKind != null) {
                    val inlineRest = alertMatch.groupValues[2].trim()
                    val tail = quoteLines.drop(1)
                    (if (inlineRest.isNotEmpty()) listOf(inlineRest) + tail else tail).joinToString("\n").trim()
                } else {
                    quoteLines.joinToString("\n").trim()
                }
                blocks += MarkdownBlock.Quote(text = body, alert = alertKind)
                continue
            }

            // 7. Bullet or ordered list group
            val firstItem = parseListItem(line)
            if (firstItem != null) {
                flushParagraph()
                val items = mutableListOf<MarkdownListItem>()
                while (i < lines.size) {
                    val currentLine = lines[i]
                    if (currentLine.trim().isEmpty()) {
                        // Look ahead one line: if another list item follows immediately, keep grouping
                        val nextItem = if (i + 1 < lines.size) parseListItem(lines[i + 1]) else null
                        if (nextItem != null) {
                            i++
                            continue
                        } else {
                            break
                        }
                    }
                    val parsed = parseListItem(currentLine)
                    if (parsed != null) {
                        items += parsed
                        i++
                    } else if (items.isNotEmpty() && (currentLine.startsWith("  ") || currentLine.startsWith("\t"))) {
                        // Indented continuation line of previous list item
                        val prev = items.removeAt(items.lastIndex)
                        items += prev.copy(text = prev.text + "\n" + currentLine.trim())
                        i++
                    } else {
                        break
                    }
                }
                blocks += MarkdownBlock.ListGroup(items)
                continue
            }

            // 8. Normal narrative line
            paragraphBuffer += line
            i++
        }
        flushParagraph()
        return blocks
    }

    fun parseInline(text: String): List<InlineMarkdownToken> {
        if (text.isEmpty()) return emptyList()
        val tokens = mutableListOf<InlineMarkdownToken>()
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                tokens += InlineMarkdownToken.Plain(plain.toString())
                plain.setLength(0)
            }
        }

        var i = 0
        while (i < text.length) {
            // Inline code `...`
            if (text[i] == '`') {
                val close = text.indexOf('`', i + 1)
                if (close > i + 1 && '\n' !in text.substring(i + 1, close)) {
                    flushPlain()
                    tokens += InlineMarkdownToken.Code(text.substring(i + 1, close))
                    i = close + 1
                    continue
                }
            }
            // Bold **...**
            if (text.startsWith("**", i)) {
                val close = text.indexOf("**", i + 2)
                if (close > i + 2) {
                    flushPlain()
                    tokens += InlineMarkdownToken.Bold(text.substring(i + 2, close))
                    i = close + 2
                    continue
                }
            }
            // Strikethrough ~~...~~
            if (text.startsWith("~~", i)) {
                val close = text.indexOf("~~", i + 2)
                if (close > i + 2) {
                    flushPlain()
                    tokens += InlineMarkdownToken.Strike(text.substring(i + 2, close))
                    i = close + 2
                    continue
                }
            }
            // Markdown link [label](https://...)
            if (text[i] == '[') {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = text.substring(i + 1, closeBracket)
                        val url = text.substring(closeBracket + 2, closeParen).trim()
                        if (url.startsWith("http://") || url.startsWith("https://")) {
                            flushPlain()
                            tokens += InlineMarkdownToken.Link(label, url)
                            i = closeParen + 1
                            continue
                        }
                    }
                }
            }
            // Bare URL https://... or http://...
            if (text.startsWith("https://", i) || text.startsWith("http://", i)) {
                val match = bareUrlRegex.find(text, i)
                if (match != null && match.range.first == i) {
                    flushPlain()
                    tokens += InlineMarkdownToken.Link(match.value, match.value)
                    i = match.range.last + 1
                    continue
                }
            }
            // Italic *...* (single asterisk, not whitespace-padded)
            if (text[i] == '*' && !text.startsWith("**", i)) {
                val close = text.indexOf('*', i + 1)
                if (close > i + 1 && text[i + 1] != ' ' && text[close - 1] != ' ' && '\n' !in text.substring(i + 1, close)) {
                    flushPlain()
                    tokens += InlineMarkdownToken.Italic(text.substring(i + 1, close))
                    i = close + 1
                    continue
                }
            }
            plain.append(text[i])
            i++
        }
        flushPlain()
        return tokens
    }

    private val bareUrlRegex = Regex("https?://[^\\s<>\"，。；）)\\]]+")

    private fun unescapeNarrativeNewlines(text: String): String =
        if ("\\n\\n" in text && "```" !in text && !Regex("[A-Za-z]:\\\\").containsMatchIn(text)) {
            text.replace("\\n", "\n")
        } else {
            text
        }

    private fun parseListItem(line: String): MarkdownListItem? {
        unorderedItemRegex.matchEntire(line)?.let { match ->
            val indent = (match.groupValues[1].replace("\t", "  ").length / 2).coerceIn(0, 4)
            val rawBody = match.groupValues[3].trim()
            val taskMatch = taskPrefixRegex.matchEntire(rawBody)
            return if (taskMatch != null) {
                val done = taskMatch.groupValues[1].equals("x", ignoreCase = true)
                MarkdownListItem(marker = "•", text = taskMatch.groupValues[2], indentLevel = indent, checked = done)
            } else {
                MarkdownListItem(marker = "•", text = rawBody, indentLevel = indent)
            }
        }
        orderedItemRegex.matchEntire(line)?.let { match ->
            val indent = (match.groupValues[1].replace("\t", "  ").length / 2).coerceIn(0, 4)
            return MarkdownListItem(
                marker = match.groupValues[2],
                text = match.groupValues[3].trim(),
                indentLevel = indent,
            )
        }
        return null
    }

    private fun looksLikeTableRow(line: String): Boolean {
        val trimmed = line.trim()
        if ('|' !in trimmed) return false
        val cells = splitTableCells(trimmed)
        return cells.size >= 2
    }

    private fun isTableSeparatorRow(line: String): Boolean {
        if (!looksLikeTableRow(line)) return false
        val cells = splitTableCells(line)
        return cells.isNotEmpty() && cells.all { tableSeparatorCellRegex.matches(it) }
    }

    internal fun splitTableCells(line: String): List<String> {
        var working = line.trim()
        if (working.startsWith("|")) working = working.drop(1)
        if (working.endsWith("|") && !working.endsWith("\\|")) working = working.dropLast(1)
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < working.length) {
            if (working[i] == '\\' && i + 1 < working.length && working[i + 1] == '|') {
                current.append('|')
                i += 2
                continue
            }
            if (working[i] == '|') {
                cells += current.toString().trim()
                current.setLength(0)
            } else {
                current.append(working[i])
            }
            i++
        }
        cells += current.toString().trim()
        return cells
    }

    private fun parseCellAlign(cell: String): MarkdownTableAlign {
        val trimmed = cell.trim()
        val left = trimmed.startsWith(":")
        val right = trimmed.endsWith(":")
        return when {
            left && right -> MarkdownTableAlign.CENTER
            right -> MarkdownTableAlign.RIGHT
            else -> MarkdownTableAlign.LEFT
        }
    }
}
