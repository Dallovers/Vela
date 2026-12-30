package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AttachmentContentExtractorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val extractor = AttachmentContentExtractor()
    private fun result(bytes: ByteArray, name: String) = extractor.extract(bytes, name)

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, content) ->
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun minimalDocx(paragraphs: List<String>): ByteArray = zipOf(
        "word/document.xml" to (
            """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""" +
                paragraphs.joinToString("") { """<w:p><w:r><w:t>$it</w:t></w:r></w:p>""" } +
                """</w:body></w:document>"""
            ),
    )

    @Test
    fun docxParagraphsAndCluesAreExtracted() {
        val docx = minimalDocx(listOf("高等数学第3章作业", "12月28日 23:59 截止，金额 ¥120，取件码 12-3-4567"))
        val r = result(docx, "作业说明.docx")

        assertEquals(ExtractionStatus.OK, r.status)
        assertEquals(AttachmentKind.DOCX, r.kind)
        assertTrue(r.text.contains("高等数学第3章作业"))
        assertTrue(r.text.contains("12月28日"))
        assertTrue(r.clues.dates.any { it.contains("12月28日") })
        assertTrue(r.clues.deadlines.isNotEmpty())
        assertTrue(r.clues.amounts.any { it.contains("120") })
        assertTrue(r.clues.pickupCodes.contains("12-3-4567"))
        assertEquals(1, r.pageCount)
    }

    @Test
    fun pptxSlidesAreOrderedNumerically() {
        val pptx = zipOf(
            "ppt/slides/slide2.xml" to """<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:p><a:t>第二页结论</a:t></a:p></p:sld>""",
            "ppt/slides/slide1.xml" to """<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:p><a:t>第一页标题</a:t></a:p></p:sld>""",
            "ppt/slides/slide10.xml" to """<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:p><a:t>第十页附录</a:t></a:p></p:sld>""",
        )
        val r = result(pptx, "答辩.pptx")
        assertEquals(ExtractionStatus.OK, r.status)
        assertEquals(AttachmentKind.PPTX, r.kind)
        assertEquals(3, r.pageCount)
        assertTrue(r.text.indexOf("第一页标题") < r.text.indexOf("第二页结论"))
        assertTrue(r.text.indexOf("第二页结论") < r.text.indexOf("第十页附录"))
    }

    @Test
    fun xlsxSharedStringsAndInlineNumbersAreExtracted() {
        val xlsx = zipOf(
            "xl/sharedStrings.xml" to """<sst><si><t>课程</t></si><si><t>高等数学</t></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="s"><v>0</v></c><c t="s"><v>1</v></c></row><row><c><v>88</v></c></row></sheetData></worksheet>""",
        )
        val r = result(xlsx, "成绩单.xlsx")
        assertEquals(ExtractionStatus.OK, r.status)
        assertEquals(AttachmentKind.XLSX, r.kind)
        assertTrue(r.text.contains("课程"))
        assertTrue(r.text.contains("高等数学"))
        assertTrue(r.text.contains("88"))
        assertEquals(1, r.pageCount)
    }

    @Test
    fun plainTextDetectsUtf8BomAndGbk() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "明天交高数作业".toByteArray(Charsets.UTF_8)
        val r1 = result(utf8Bom, "notes.txt")
        assertEquals(ExtractionStatus.OK, r1.status)
        assertTrue(r1.text.contains("明天交高数作业"))

        val gbk = "高等数学作业 12月28日截止".toByteArray(Charset.forName("GBK"))
        val r2 = result(gbk, "gbk.md")
        assertEquals(ExtractionStatus.OK, r2.status)
        assertTrue(r2.text.contains("高等数学作业"))
        assertTrue(r2.clues.dates.isNotEmpty())
    }

    @Test
    fun htmlTagsScriptsAndEntitiesAreStripped() {
        val html = """<html><head><script>alert('x')</script><style>.a{color:red}</style></head><body><h1>课程安排</h1><p>12月28日&nbsp;23:59 &amp; 前交</p><br><p>金额 ¥45</p></body></html>"""
        val r = result(html.toByteArray(Charsets.UTF_8), "notice.html")
        assertEquals(ExtractionStatus.OK, r.status)
        assertEquals(AttachmentKind.HTML, r.kind)
        assertFalse(r.text.contains("<p>"))
        assertFalse(r.text.contains("alert"))
        assertFalse(r.text.contains("color:red"))
        assertTrue(r.text.contains("课程安排"))
        assertTrue(r.text.contains("12月28日 23:59 & 前交"))
        assertTrue(r.clues.amounts.any { it.contains("45") })
    }

    @Test
    fun csvJsonAndMarkdownAreSupportedAsPlainText() {
        listOf(
            "日期,事项\n2026-12-28,交作业" to "grades.csv",
            """{"deadline":"2026-12-28","title":"高数作业"}""" to "data.json",
            "# 复习提纲\n- 12月28日 考试" to "outline.md",
        ).forEach { (text, name) ->
            val r = result(text.toByteArray(Charsets.UTF_8), name)
            assertEquals(ExtractionStatus.OK, r.status)
            assertTrue(r.text.isNotBlank())
            assertTrue(r.clues.dates.isNotEmpty())
        }
    }

    @Test
    fun pdfWithPlainTextStreamYieldsTitleAndClues() {
        val pdf = """
            %PDF-1.4
            1 0 obj << /Type /Catalog >> endobj
            2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
            3 0 obj << /Type /Page /Parent 2 0 R /Contents 4 0 R >> endobj
            4 0 obj << /Length 68 >> stream
            BT /F1 12 Tf 72 720 Td (Math Homework due 2026-12-28 amount $120) Tj ET
            endstream endobj
            trailer << /Title (Math Notes) >>
            %%EOF
        """.trimIndent()
        val r = result(pdf.toByteArray(Charsets.ISO_8859_1), "syllabus.pdf")
        assertEquals(ExtractionStatus.OK, r.status)
        assertEquals(AttachmentKind.PDF, r.kind)
        assertTrue(r.text.contains("Math Notes"))
        assertTrue(r.text.contains("Math Homework due 2026-12-28"))
        assertTrue(r.clues.dates.any { it.contains("2026-12-28") })
        assertTrue(r.clues.amounts.any { it.contains("120") })
        assertEquals(1, r.pageCount)
    }

    @Test
    fun scannedOrCompressedPdfFlagsNeedForOcrOrModel() {
        val pdf = "%PDF-1.4\n1 0 obj << /Type /Pages /Count 1 >> endobj\n4 0 obj << /Filter /FlateDecode >> stream\nxxxx\nendstream\n%%EOF"
        val r = result(pdf.toByteArray(Charsets.ISO_8859_1), "scan.pdf")
        assertEquals(ExtractionStatus.NEEDS_OCR_OR_MODEL, r.status)
        assertCleanOwnerCopy(r.errorMessage)
    }

    @Test
    fun imageFlagsNeedForVisionAndEmptyOrUnsupportedAreClear() {
        val image = result(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), "photo.png")
        assertEquals(ExtractionStatus.IMAGE_NEEDS_VISION, image.status)
        assertEquals(AttachmentKind.IMAGE, image.kind)
        assertCleanOwnerCopy(image.errorMessage)

        assertEquals(ExtractionStatus.EMPTY, result(ByteArray(0), "blank.txt").status)
        assertEquals(ExtractionStatus.UNSUPPORTED, result(byteArrayOf(1, 2, 3, 4), "archive.zip").status)
    }

    @Test
    fun oversizedDecompressedEntryIsRejectedAsZipBomb() {
        val tight = AttachmentContentExtractor(maxEntryBytes = 512, maxTotalBytes = 1024, maxEntries = 10)
        val zip = zipOf("word/document.xml" to "长".repeat(2000))
        val r = tight.extract(zip, "bomb.docx")
        assertEquals(ExtractionStatus.REJECTED_UNSAFE, r.status)
        assertCleanOwnerCopy(r.errorMessage)
    }

    @Test
    fun pathTraversalAndExcessiveEntriesAreRejected() {
        val traversal = zipOf("../evil.xml" to "<x>hi</x>")
        assertEquals(ExtractionStatus.REJECTED_UNSAFE, result(traversal, "evil.docx").status)

        val many = (0 until 15).map { "part$it.txt" to "x" }.toTypedArray()
        val tight = AttachmentContentExtractor(maxEntries = 10)
        assertEquals(ExtractionStatus.REJECTED_UNSAFE, tight.extract(zipOf(*many), "many.docx").status)
    }

    @Test
    fun xxeDoctypeIsBlockedAndNeverReadsExternalFile() {
        val secret = File(temp.root, "secret.txt")
        secret.writeText("TOP_SECRET_MARKER", Charsets.UTF_8)
        val docx = zipOf(
            "word/document.xml" to """<?xml version="1.0"?><!DOCTYPE doc [<!ENTITY xxe SYSTEM "file:///${secret.absolutePath.replace('\\', '/')}">]><w:document><w:body><w:p><w:r><w:t>&xxe;正文</w:t></w:r></w:p></w:body></w:document>""",
        )
        val r = result(docx, "xxe.docx")
        assertFalse("XXE 泄露外部文件", r.text.contains("TOP_SECRET_MARKER"))
        assertFalse(r.usable)
    }

    @Test
    fun longDocumentIsTruncatedCleanly() {
        val tight = AttachmentContentExtractor(maxOutputChars = 40)
        val r = tight.extract("高数作业内容".repeat(40).toByteArray(Charsets.UTF_8), "long.txt")
        assertEquals(ExtractionStatus.OK, r.status)
        assertTrue(r.truncated)
        assertTrue(r.text.length <= 40)
    }

    @Test
    fun extractFromFileAndOversizedInputAreHandled() {
        val file = File(temp.root, "课程表.txt")
        file.writeText("2026-12-28 高等数学期末考试", Charsets.UTF_8)
        val r = extractor.extract(file)
        assertEquals(ExtractionStatus.OK, r.status)
        assertTrue(r.clues.dates.isNotEmpty())

        val tight = AttachmentContentExtractor(maxInputBytes = 8)
        assertEquals(ExtractionStatus.REJECTED_UNSAFE, tight.extract(file).status)
    }

    @Test
    fun malformedZipNeverThrows() {
        assertEquals(ExtractionStatus.REJECTED_UNSAFE, result("PK\u0003\u0004broken".toByteArray(Charsets.ISO_8859_1), "broken.docx").status)
    }

    private fun assertCleanOwnerCopy(text: String) {
        assertFalse("英文枚举泄露：$text", Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""").containsMatchIn(text))
        assertFalse("裸包名泄露：$text", Regex("""com\.[A-Za-z0-9_.]+""").containsMatchIn(text))
        assertFalse("公文前缀泄露：$text", Regex("""(性质：|起因：|背景：|结论：|摘要：|说明：)""").containsMatchIn(text))
    }
}
