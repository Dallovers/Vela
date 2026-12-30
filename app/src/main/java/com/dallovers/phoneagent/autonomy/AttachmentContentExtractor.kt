package com.dallovers.phoneagent.autonomy

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

enum class AttachmentKind {
    DOCX, PPTX, XLSX, TXT, MD, CSV, JSON, HTML, PDF, IMAGE, UNSUPPORTED,
}

enum class ExtractionStatus {
    OK,
    NEEDS_OCR_OR_MODEL,
    IMAGE_NEEDS_VISION,
    UNSUPPORTED,
    REJECTED_UNSAFE,
    UNREADABLE,
    EMPTY,
}

data class ContentClues(
    val dates: List<String> = emptyList(),
    val deadlines: List<String> = emptyList(),
    val amounts: List<String> = emptyList(),
    val pickupCodes: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = dates.isEmpty() && deadlines.isEmpty() && amounts.isEmpty() && pickupCodes.isEmpty()
}

data class AttachmentExtractionResult(
    val status: ExtractionStatus,
    val kind: AttachmentKind,
    val text: String = "",
    val truncated: Boolean = false,
    val clues: ContentClues = ContentClues(),
    val pageCount: Int = 0,
    val errorMessage: String = "",
) {
    val usable: Boolean get() = status == ExtractionStatus.OK && text.isNotBlank()
}

/**
 * Pure-JDK (zero third-party dependency) attachment text extractor and clue scanner.
 * Handles OOXML via ZipInputStream + hardened SAX, plain text with encoding detection,
 * lightweight PDF text probing, and rejects zip-bomb / path-traversal / XXE inputs.
 */
class AttachmentContentExtractor(
    private val maxInputBytes: Int = DEFAULT_MAX_INPUT_BYTES,
    private val maxEntryBytes: Int = DEFAULT_MAX_ENTRY_BYTES,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxOutputChars: Int = DEFAULT_MAX_OUTPUT_CHARS,
) {
    fun extract(file: File): AttachmentExtractionResult {
        val bytes = runCatching {
            if (file.length() > maxInputBytes) return unsafeResult()
            file.readBytes()
        }.getOrElse { return AttachmentExtractionResult(ExtractionStatus.UNSUPPORTED, kindOf(file.name), errorMessage = "这个文件暂时读不出来") }
        return extract(bytes, file.name)
    }

    fun extract(bytes: ByteArray, fileName: String): AttachmentExtractionResult {
        if (bytes.isEmpty()) return AttachmentExtractionResult(ExtractionStatus.EMPTY, kindOf(fileName), errorMessage = "这个文件是空的")
        if (bytes.size > maxInputBytes) return unsafeResult()
        val kind = kindOf(fileName)
        return when (kind) {
            AttachmentKind.DOCX, AttachmentKind.PPTX, AttachmentKind.XLSX -> extractOffice(bytes, kind)
            AttachmentKind.TXT, AttachmentKind.MD, AttachmentKind.CSV, AttachmentKind.JSON, AttachmentKind.HTML ->
                extractPlainText(bytes, kind)
            AttachmentKind.PDF -> extractPdf(bytes)
            AttachmentKind.IMAGE -> AttachmentExtractionResult(
                ExtractionStatus.IMAGE_NEEDS_VISION,
                kind,
                errorMessage = "这是图片，需要看图才能读懂",
            )
            AttachmentKind.UNSUPPORTED -> AttachmentExtractionResult(
                ExtractionStatus.UNSUPPORTED,
                kind,
                errorMessage = "这种文件暂时读不出文字",
            )
        }
    }

    private fun extractOffice(bytes: ByteArray, kind: AttachmentKind): AttachmentExtractionResult {
        val zip = readZipSafely(bytes) ?: return unsafeResult()
        val raw = when (kind) {
            AttachmentKind.DOCX -> extractDocx(zip)
            AttachmentKind.PPTX -> extractPptx(zip)
            AttachmentKind.XLSX -> extractXlsx(zip)
            else -> ""
        }
        return finish(raw, kind, pageCount = officePageCount(kind, zip))
    }

    private fun extractDocx(entries: Map<String, ByteArray>): String {
        val document = entries["word/document.xml"] ?: return ""
        return parseXmlText(document, object : TextHandler() {
                private val out = StringBuilder()
                private var inParagraph = false
                private var inText = false
                private val tag = StringBuilder()

                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    when (qName) {
                        "w:p" -> {
                            if (out.isNotEmpty() && !out.endsWith('\n')) out.append('\n')
                            inParagraph = true
                        }
                        "w:tc" -> if (out.isNotEmpty() && !out.endsWith('\n') && !out.endsWith(' ')) out.append(' ')
                        "w:tr", "w:br" -> out.append('\n')
                        "w:tab" -> out.append(' ')
                        "w:t" -> { tag.setLength(0); inText = true }
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inText && inParagraph) tag.append(ch, start, length)
                }

                override fun endElement(uri: String, localName: String, qName: String) {
                    if (qName == "w:t") {
                        out.append(tag)
                        tag.setLength(0)
                        inText = false
                    } else if (qName == "w:p") {
                        inParagraph = false
                    }
                }

            override fun result(): String = out.toString()
        })
    }

    private fun extractPptx(entries: Map<String, ByteArray>): String {
        val slides = entries.keys.mapNotNull { SLIDE_REGEX.matchEntire(it)?.let { m -> m.groupValues[1].toIntOrNull() to it } }
            .sortedBy { it.first }
            .map { it.second }
        if (slides.isEmpty()) return ""
        return buildString {
            slides.forEachIndexed { index, path ->
                val slideText = entries[path]?.let { bytes ->
                    parseXmlText(bytes, object : TextHandler() {
                            private val out = StringBuilder()
                            private val tag = StringBuilder()
                            private var inText = false
                            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                                if (qName == "a:t") { tag.setLength(0); inText = true }
                                if (qName == "a:p" && out.isNotEmpty() && !out.endsWith('\n')) out.append('\n')
                            }
                            override fun characters(ch: CharArray, start: Int, length: Int) {
                                if (inText) tag.append(ch, start, length)
                            }
                            override fun endElement(uri: String, localName: String, qName: String) {
                                if (qName == "a:t") {
                                    out.append(tag)
                                    tag.setLength(0)
                                    inText = false
                                } else if (qName == "a:p") {
                                    if (out.isNotEmpty() && !out.endsWith('\n')) out.append('\n')
                                }
                            }
                            override fun result(): String = out.toString()
                    })
                }.orEmpty()
                if (slideText.isNotBlank()) {
                    if (index > 0 && !isEmpty()) append('\n')
                    append(slideText.trim())
                }
            }
        }
    }

    private fun extractXlsx(entries: Map<String, ByteArray>): String {
        val shared = entries["xl/sharedStrings.xml"]?.let { parseXmlText(it, object : TextHandler() {
                private val out = StringBuilder()
                private val si = StringBuilder()
                private var inSi = false
                private var inText = false
                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    when (qName) {
                        "si" -> { inSi = true; si.setLength(0) }
                        "t" -> inText = true
                    }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inSi && inText) si.append(ch, start, length)
                }
                override fun endElement(uri: String, localName: String, qName: String) {
                    when (qName) {
                        "t" -> inText = false
                        "si" -> { inSi = false; out.append(si).append('\n') }
                    }
                }
                override fun result(): String = out.toString()
        })
        }.orEmpty().lineSequence().toList()

        val sheets = entries.keys.mapNotNull { SHEET_REGEX.matchEntire(it)?.let { m -> m.groupValues[1].toIntOrNull() to it } }
            .sortedBy { it.first }
            .map { it.second }
        if (sheets.isEmpty()) return ""
        return buildString {
            sheets.forEach { path ->
                val sheetText = entries[path]?.let { bytes ->
                    parseXmlText(bytes, object : TextHandler() {
                            private val out = StringBuilder()
                            private var rowCount = 0
                            private var inRow = false
                            private var cellType = ""
                            private val cell = StringBuilder()
                            private var inValue = false
                            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                                when (qName) {
                                    "row" -> {
                                        rowCount++
                                        inRow = rowCount <= MAX_SPREADSHEET_ROWS
                                        if (inRow && out.isNotEmpty() && !out.endsWith('\n')) out.append('\n')
                                    }
                                    "c" -> { cellType = attributes.getValue("t").orEmpty(); cell.setLength(0) }
                                    "v", "t" -> inValue = true
                                }
                            }
                            override fun characters(ch: CharArray, start: Int, length: Int) {
                                if (inRow && inValue) cell.append(ch, start, length)
                            }
                            override fun endElement(uri: String, localName: String, qName: String) {
                                when (qName) {
                                    "v", "t" -> inValue = false
                                    "c" -> if (inRow) {
                                        val value = cell.toString().trim()
                                        val resolved = if (cellType == "s") {
                                            value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                                        } else value
                                        if (resolved.isNotBlank()) {
                                            if (out.isNotEmpty() && !out.endsWith('\n') && !out.endsWith(' ')) out.append(' ')
                                            out.append(resolved)
                                        }
                                        cell.setLength(0)
                                    }
                                    "row" -> inRow = false
                                }
                            }
                            override fun result(): String = out.toString()
                    })
                }.orEmpty()
                if (sheetText.isNotBlank()) {
                    if (isNotEmpty() && !endsWith('\n')) append('\n')
                    append(sheetText.trim())
                }
            }
        }
    }

    private fun officePageCount(kind: AttachmentKind, entries: Map<String, ByteArray>): Int = when (kind) {
        AttachmentKind.PPTX -> entries.keys.count { SLIDE_REGEX.matchEntire(it) != null }
        AttachmentKind.XLSX -> entries.keys.count { SHEET_REGEX.matchEntire(it) != null }
        AttachmentKind.DOCX -> 1
        else -> 0
    }

    private fun extractPlainText(bytes: ByteArray, kind: AttachmentKind): AttachmentExtractionResult {
        var text = decodeText(bytes)
        if (kind == AttachmentKind.HTML) text = stripHtml(text)
        else if (kind == AttachmentKind.JSON) text = text.replace(Regex("""[ \t]+"""), " ")
        return finish(text, kind, pageCount = 0)
    }

    private fun extractPdf(bytes: ByteArray): AttachmentExtractionResult {
        val latin = String(bytes, Charsets.ISO_8859_1)
        val header = latin.take(1024)
        if (!header.contains("%PDF-")) {
            return AttachmentExtractionResult(ExtractionStatus.UNSUPPORTED, AttachmentKind.PDF, errorMessage = "这份文件不是正常的文档，暂时打不开")
        }
        val pages = PDF_PAGE_REGEX.findAll(latin).count()
        val title = extractPdfTitle(latin)
        val plainBody = extractPdfPlainText(latin)
        val flateBody = if (plainBody.trim().length < MIN_PDF_TEXT_CHARS || latin.contains("/FlateDecode")) {
            extractFlatePdfText(latin)
        } else ""
        val cleanPlain = if (garbleRate(plainBody) <= MAX_GARBLE_RATE) plainBody else ""
        val body = if (flateBody.isNotBlank() && cleanPlain.trim().length < flateBody.trim().length) {
            flateBody
        } else {
            listOf(flateBody, cleanPlain).filter { it.isNotBlank() }.joinToString("\n")
        }
        val combined = buildString {
            if (!title.isNullOrBlank()) append(title).append('\n')
            append(body)
        }
        val result = finish(combined, AttachmentKind.PDF, pageCount = pages)
        if (result.text.trim().length < MIN_PDF_TEXT_CHARS || latin.contains("/FlateDecode") && result.text.trim().length < 40) {
            return AttachmentExtractionResult(
                status = ExtractionStatus.NEEDS_OCR_OR_MODEL,
                kind = AttachmentKind.PDF,
                text = result.text,
                clues = result.clues,
                pageCount = pages,
                errorMessage = "这份文件是扫描版或内容压缩了，暂时读不出文字",
            )
        }
        return result
    }

    /** Best-effort FlateDecode stream decompression for text-based compressed PDFs. */
    private fun extractFlatePdfText(latin: String): String {
        val out = StringBuilder()
        var streams = 0
        PDF_FLATE_STREAM_REGEX.findAll(latin).forEach { match ->
            if (streams++ >= MAX_FLATE_STREAMS) return@forEach
            val raw = match.groupValues[1].toByteArray(Charsets.ISO_8859_1)
            val inflated = inflateBounded(raw, MAX_FLATE_STREAM_BYTES)
            if (inflated == null) return@forEach
            val utf8Content = runCatching {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(inflated)).toString()
            }.getOrNull()
            val content = if (utf8Content != null && garbleRate(utf8Content) <= MAX_GARBLE_RATE) {
                utf8Content
            } else {
                String(inflated, Charsets.ISO_8859_1)
            }
            PDF_TEXT_BLOCK.findAll(content).forEach { block ->
                PDF_STRING_REGEX.findAll(block.groupValues[1]).forEach { str ->
                    val text = decodePdfEscapes(str.groupValues[1]).trim()
                    if (text.isNotBlank()) out.append(text).append('\n')
                }
            }
        }
        return out.toString()
    }

    private fun inflateBounded(raw: ByteArray, cap: Int): ByteArray? {
        for (nowrap in listOf(false, true)) {
            val inflater = Inflater(nowrap)
            try {
                inflater.setInput(raw)
                val buffer = ByteArray(4096)
                val out = ByteArrayOutputStream()
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (count <= 0) break
                    if (out.size() + count > cap) return null
                    out.write(buffer, 0, count)
                }
                if (out.size() > 0) return out.toByteArray()
            } catch (_: Exception) {
                // Try raw-deflate fallback or skip this stream.
            } finally {
                inflater.end()
            }
        }
        return null
    }

    private fun extractPdfTitle(latin: String): String? {
        PDF_TITLE_LITERAL.find(latin)?.let { return decodePdfEscapes(it.groupValues[1]).trim().ifBlank { null } }
        PDF_TITLE_HEX.find(latin)?.let { hex ->
            val clean = hex.groupValues[1].filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            if (clean.length >= 4 && clean.length % 2 == 0) {
                val raw = ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
                val utf16Bom = raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()
                val decoded = String(raw, if (utf16Bom) Charsets.UTF_16BE else Charsets.UTF_8)
                return decoded.replace("\uFEFF", "").trim().ifBlank { null }
            }
        }
        return null
    }

    private fun extractPdfPlainText(latin: String): String {
        val out = StringBuilder()
        PDF_TEXT_BLOCK.findAll(latin).forEach { block ->
            val inner = block.groupValues[1]
            PDF_STRING_REGEX.findAll(inner).forEach { str ->
                val decoded = decodePdfEscapes(str.groupValues[1])
                val readable = decoded.filter { it == '\n' || it == ' ' || it.code >= 32 }
                if (readable.isNotBlank()) out.append(readable).append(' ')
            }
            if (out.isNotEmpty() && !out.endsWith('\n')) out.append('\n')
            if (out.length > maxOutputChars * 3) return out.toString()
        }
        return out.toString()
    }

    private fun decodePdfEscapes(raw: String): String = buildString {
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                val next = raw[i + 1]
                when (next) {
                    'n' -> append('\n'); 'r' -> append('\r'); 't' -> append('\t')
                    'b' -> append('\b'); 'f' -> append('\u000C')
                    '(' -> append('('); ')' -> append(')'); '\\' -> append('\\')
                    in '0'..'7' -> {
                        val oct = StringBuilder()
                        while (i + 1 < raw.length && oct.length < 3 && raw[i + 1] in '0'..'7') {
                            oct.append(raw[i + 1]); i++
                        }
                        append(oct.toString().toInt(8).toChar())
                    }
                    else -> append(next)
                }
                i += 2
            } else {
                append(c); i++
            }
        }
    }

    private fun finish(rawText: String, kind: AttachmentKind, pageCount: Int): AttachmentExtractionResult {
        val cleaned = cleanText(rawText)
        if (cleaned.isBlank()) {
            return AttachmentExtractionResult(
                status = ExtractionStatus.EMPTY,
                kind = kind,
                pageCount = pageCount,
                errorMessage = "这份文件里没有能读出的文字",
            )
        }
        if (garbleRate(cleaned) > MAX_GARBLE_RATE) {
            return AttachmentExtractionResult(
                status = ExtractionStatus.UNREADABLE,
                kind = kind,
                pageCount = pageCount,
                errorMessage = "这份文件内容读出来是乱码，暂时看不懂",
            )
        }
        val truncated = cleaned.length > maxOutputChars
        val text = if (truncated) cleaned.take(maxOutputChars).trimEnd() else cleaned
        return AttachmentExtractionResult(
            status = ExtractionStatus.OK,
            kind = kind,
            text = text,
            truncated = truncated,
            clues = findClues(cleaned),
            pageCount = pageCount,
        )
    }

    /** Detects replacement chars, C1 control bytes and private-use mojibake. */
    private fun garbleRate(text: String): Double {
        if (text.isEmpty()) return 1.0
        val bad = text.count { ch ->
            ch == '\uFFFD' || ch in '\u0080'..'\u009F' || ch in '\uE000'..'\uF8FF' ||
                (ch.code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t')
        }
        return bad.toDouble() / text.length
    }

    private fun unsafeResult(): AttachmentExtractionResult = AttachmentExtractionResult(
        status = ExtractionStatus.REJECTED_UNSAFE,
        kind = AttachmentKind.UNSUPPORTED,
        errorMessage = "这个文件不太寻常，先不替你打开",
    )

    private fun readZipSafely(bytes: ByteArray): Map<String, ByteArray>? {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                if (entry.isDirectory || out.size >= maxEntries || !isSafeEntryName(name)) return null
                val buf = ByteArrayOutputStreamLimited(maxEntryBytes)
                val chunk = ByteArray(8192)
                while (true) {
                    val read = zip.read(chunk)
                    if (read < 0) break
                    total += read
                    if (buf.writeAndCheck(chunk, read) || total > maxTotalBytes) return null
                }
                zip.closeEntry()
                out[name] = buf.toByteArray()
                entry = zip.nextEntry
            }
        }
        return out.ifEmpty { null }
    }

    private fun isSafeEntryName(name: String): Boolean =
        name.isNotBlank() && !name.startsWith('/') && !name.startsWith('\\') &&
            !name.contains("..") && !name.contains('\\') && !name.contains('\u0000')

    private abstract class TextHandler : DefaultHandler() {
        abstract fun result(): String
    }

    private fun parseXmlText(bytes: ByteArray, handler: TextHandler): String = runCatching {
        hardenedSaxParser().parse(InputSource(ByteArrayInputStream(bytes)), handler)
        handler.result()
    }.getOrDefault("")

    private fun hardenedSaxParser() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setXIncludeAware(false)
    }.newSAXParser()

    private fun cleanText(raw: String): String = raw
        .replace(CONTROL_REGEX, "")
        .replace(Regex("""[ \t\u00A0]+"""), " ")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .lines()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .joinToString("\n")
        .trim()

    private fun findClues(text: String): ContentClues = ContentClues(
        dates = collect(text, DATE_REGEX, 8),
        deadlines = collect(text, DEADLINE_REGEX, 6),
        amounts = collect(text, AMOUNT_REGEX, 6),
        pickupCodes = collect(text, PICKUP_REGEX, 6),
    )

    private fun collect(text: String, regex: Regex, limit: Int): List<String> {
        val seen = LinkedHashSet<String>()
        regex.findAll(text).forEach { match ->
            val value = match.value.trim()
            if (value.isNotBlank() && seen.add(value) && seen.size >= limit) return@forEach
        }
        return seen.take(limit).toList()
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        if (strictUtf8 != null && garbleRate(strictUtf8) <= MAX_GARBLE_RATE) return strictUtf8
        for (name in listOf("GB18030", "GBK")) {
            val decoded = runCatching { String(bytes, Charset.forName(name)) }.getOrNull() ?: continue
            if (garbleRate(decoded) <= MAX_GARBLE_RATE) return decoded
        }
        return strictUtf8 ?: String(bytes, Charset.forName("GB18030"))
    }

    private fun stripHtml(html: String): String {
        var s = html
        s = HTML_SCRIPT_REGEX.replace(s, " ")
        s = HTML_STYLE_REGEX.replace(s, " ")
        s = HTML_COMMENT_REGEX.replace(s, " ")
        s = HTML_BREAK_REGEX.replace(s, "\n")
        s = HTML_TAG_REGEX.replace(s, " ")
        return s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace(HTML_DEC_ENTITY) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString().orEmpty() }
            .replace(HTML_HEX_ENTITY) { m -> m.groupValues[1].toIntOrNull(16)?.toChar()?.toString().orEmpty() }
    }

    private fun kindOf(fileName: String): AttachmentKind {
        val lower = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.getDefault())
        val ext = lower.substringAfterLast('.', "")
        return when (ext) {
            "docx" -> AttachmentKind.DOCX
            "pptx" -> AttachmentKind.PPTX
            "xlsx" -> AttachmentKind.XLSX
            "txt", "log", "ini" -> AttachmentKind.TXT
            "md", "markdown" -> AttachmentKind.MD
            "csv" -> AttachmentKind.CSV
            "json" -> AttachmentKind.JSON
            "html", "htm" -> AttachmentKind.HTML
            "pdf" -> AttachmentKind.PDF
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic" -> AttachmentKind.IMAGE
            else -> AttachmentKind.UNSUPPORTED
        }
    }

    /** Bounded byte buffer that immediately flags an oversized decompressed entry. */
    private class ByteArrayOutputStreamLimited(private val limit: Int) {
        private val out = java.io.ByteArrayOutputStream()
        fun writeAndCheck(chunk: ByteArray, length: Int): Boolean {
            if (out.size() + length > limit) return true
            out.write(chunk, 0, length)
            return false
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private companion object {
        const val DEFAULT_MAX_INPUT_BYTES = 30 * 1024 * 1024
        const val DEFAULT_MAX_ENTRY_BYTES = 10 * 1024 * 1024
        const val DEFAULT_MAX_TOTAL_BYTES = 30L * 1024 * 1024
        const val DEFAULT_MAX_ENTRIES = 500
        const val DEFAULT_MAX_OUTPUT_CHARS = 12_000
        const val MAX_SPREADSHEET_ROWS = 200
        const val MIN_PDF_TEXT_CHARS = 12
        const val MAX_FLATE_STREAMS = 16
        const val MAX_FLATE_STREAM_BYTES = 1_000_000
        const val MAX_GARBLE_RATE = 0.12

        val SLIDE_REGEX = Regex("""^ppt/slides/slide(\d+)\.xml$""")
        val SHEET_REGEX = Regex("""^xl/worksheets/sheet(\d+)\.xml$""")
        val PDF_PAGE_REGEX = Regex("""/Type\s*/Page\b""")
        val PDF_TITLE_LITERAL = Regex("""/Title\s*\(((?:\\.|[^\\()]){1,200})\)""")
        val PDF_TITLE_HEX = Regex("""/Title\s*<([0-9A-Fa-f]{4,200})>""")
        val PDF_TEXT_BLOCK = Regex("""(?s)\bBT\b(.*?)\bET\b""")
        val PDF_FLATE_STREAM_REGEX = Regex("""(?s)/FlateDecode[^\n]{0,160}?stream\r?\n(.*?)\r?\nendstream""")
        val PDF_STRING_REGEX = Regex("""\(((?:\\.|[^\\()])*)\)""")
        val CONTROL_REGEX = Regex("""[\p{Cntrl}]""")
        val DATE_REGEX = Regex("""\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?|\d{1,2}月\d{1,2}日|(今天|明天|后天|本周[一二三四五六日天]|下周[一二三四五六日天])""")
        val DEADLINE_REGEX = Regex("""(截止|最晚|之前|前交|到期)[^\n，。；]{0,18}""")
        val AMOUNT_REGEX = Regex("""[¥￥$]\s?\d[\d,.]*|\d+(?:\.\d+)?\s*(元|万元|块)""")
        val PICKUP_REGEX = Regex("""\b\d{1,2}-\d{1,2}-\d{3,5}\b|\b[A-Z]\d{2,4}\b""")

        val HTML_SCRIPT_REGEX = Regex("""(?is)<script\b[^>]*>.*?</script>""")
        val HTML_STYLE_REGEX = Regex("""(?is)<style\b[^>]*>.*?</style>""")
        val HTML_COMMENT_REGEX = Regex("""(?s)<!--.*?-->""")
        val HTML_BREAK_REGEX = Regex("""(?i)<(br|/p|/div|/li|/tr|/h[1-6])\b[^>]*>""")
        val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        val HTML_DEC_ENTITY = Regex("""&#(\d{1,6});""")
        val HTML_HEX_ENTITY = Regex("""&#x([0-9A-Fa-f]{1,6});""")
    }
}
