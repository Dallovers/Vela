package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v15: DSH-style find_files / search_text engine, security and tool schemas. */
class WorkspaceSearchEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val engine = WorkspaceSearchEngine()

    private fun write(rel: String, text: String): File {
        val file = File(temp.root, rel)
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        return file
    }

    @Test
    fun findFilesMatchesGlobAndSubstring() {
        write("notes/高数作业.md", "线性代数")
        write("notes/english.txt", "hello")
        val glob = engine.findFiles(temp.root, "*.md")
        assertEquals(listOf("notes/高数作业.md"), glob.hits.map { it.relativePath })
        val fuzzy = engine.findFiles(temp.root, "english")
        assertEquals(listOf("notes/english.txt"), fuzzy.hits.map { it.relativePath })
    }

    @Test
    fun findFilesSupportsRecursiveDoubleStarAndQuestionMark() {
        write("a/b/report.pdf", "PDF")
        write("a/deep/nested/report.docx", "DOCX")
        write("a/b/r1.txt", "x")
        val allReports = engine.findFiles(temp.root, "**/report.*")
        assertEquals(2, allReports.hits.size)
        assertEquals(1, engine.findFiles(temp.root, "r?.txt").hits.size)
    }

    @Test
    fun findFilesExcludesHiddenDirsAndFiles() {
        write(".git/config", "secret")
        write("visible/.env", "secret")
        write("visible/ok.txt", "ok")
        val hits = engine.findFiles(temp.root, "*", maxResults = 50)
        assertEquals(listOf("visible/ok.txt"), hits.hits.map { it.relativePath })
    }

    @Test
    fun canonicalPathGuardBlocksTraversalAndSiblingPrefixSpoofing() {
        val root = temp.newFolder("safe_root").canonicalPath
        assertTrue(WorkspaceSearchEngine.isInsideCanonicalRoot(root, File(root, "inside.txt").path))
        assertFalse(WorkspaceSearchEngine.isInsideCanonicalRoot(root, File(root, "../outside/secret.txt").canonicalPath))
        assertFalse(WorkspaceSearchEngine.isInsideCanonicalRoot(root, root + "_other/secret.txt"))
        val hits = engine.findFiles(File(root), "*")
        assertTrue(hits.hits.isEmpty())
    }

    @Test
    fun findFilesReturnsRelativePathSizeAndMtime() {
        val file = write("doc/说明.md", "内容")
        val hit = engine.findFiles(temp.root, "说明.md").hits.single()
        assertEquals("doc/说明.md", hit.relativePath)
        assertEquals(file.length(), hit.sizeBytes)
        assertEquals(file.lastModified(), hit.lastModifiedMillis)
    }

    @Test
    fun findFilesRespectsMaxResultsAndTruncated() {
        repeat(6) { write("f$it.txt", "x") }
        val r = engine.findFiles(temp.root, "*.txt", maxResults = 3)
        assertEquals(3, r.hits.size)
        assertTrue(r.truncated)
    }

    @Test
    fun findFilesInvalidRootReturnsCleanError() {
        val r = engine.findFiles(File(temp.root, "missing"), "*")
        assertTrue(r.hits.isEmpty())
        assertTrue(r.errorMessage.isNotBlank())
    }

    @Test
    fun searchTextFindsChineseKeywordAcrossFiles() {
        write("a/作业.md", "高数作业明天截止")
        write("b/备忘.txt", "记得买牛奶\n高数作业要交")
        val r = engine.searchText(temp.root, "高数作业")
        assertEquals(2, r.matches.size)
        assertEquals(2, r.filesSearched)
        assertTrue(r.matches.all { it.snippet.contains("高数作业") })
        assertEquals(1, r.matches.first { it.relativePath == "b/备忘.txt" }.lineNumber)
    }

    @Test
    fun searchTextRespectsFileGlobAndCaseSensitivity() {
        write("a/one.md", "DeepSeek Balance")
        write("b/two.txt", "deepseek balance")
        val insensitive = engine.searchText(temp.root, "deepseek", fileGlob = "*.md")
        assertEquals(1, insensitive.matches.size)
        assertEquals("a/one.md", insensitive.matches.single().relativePath)
        val sensitive = engine.searchText(temp.root, "DeepSeek", caseSensitive = true)
        assertEquals(1, sensitive.matches.size)
    }

    @Test
    fun searchTextSkipsLargeFilesOver2Mb() {
        val big = "字符".repeat(1_100_000) // > 2 MB in UTF-8
        write("big.txt", big + "\n关键词")
        write("small.txt", "关键词在小文件里")
        val r = engine.searchText(temp.root, "关键词")
        assertEquals(listOf("small.txt"), r.matches.map { it.relativePath })
    }

    @Test
    fun searchTextSkipsBinaryUnsupportedFiles() {
        val bytes = byteArrayOf(0x00, 0x01, 0xFF.toByte(), 0xFE.toByte(), 0x7F)
        File(temp.root, "blob.bin").writeBytes(bytes)
        write("ok.txt", "关键词")
        val r = engine.searchText(temp.root, "关键词")
        assertEquals(listOf("ok.txt"), r.matches.map { it.relativePath })
    }

    @Test
    fun searchTextSearchesDocxContent() {
        val docx = DocumentSampleBuilder.docx("期末考试安排", "12月28日 10:00 思政")
        File(temp.root, "exam.docx").writeBytes(docx)
        val r = engine.searchText(temp.root, "12月28日")
        assertEquals(1, r.matches.size)
        assertEquals("exam.docx", r.matches.single().relativePath)
        assertTrue(r.matches.single().snippet.contains("12月28日"))
    }

    @Test
    fun searchTextRespectsMaxMatchesAndTruncation() {
        repeat(5) { write("m$it.txt", "关键词在第${it}行") }
        val r = engine.searchText(temp.root, "关键词", maxMatches = 2)
        assertEquals("matches=${r.matches}", 2, r.matches.size)
        assertTrue("truncated=${r.truncated} searched=${r.filesSearched}", r.truncated)
    }

    @Test
    fun toolSchemasExposeFindFilesAndSearchText() {
        val schemas = engine.toolSchemas()
        assertEquals(2, schemas.length())
        val find = schemas.getJSONObject(0).getJSONObject("function")
        val search = schemas.getJSONObject(1).getJSONObject("function")
        assertEquals("find_files", find.getString("name"))
        assertEquals("search_text", search.getString("name"))
        assertEquals("function", schemas.getJSONObject(0).getString("type"))
        assertTrue(find.getJSONObject("parameters").getJSONArray("required").toString().contains("pattern"))
        assertTrue(search.getJSONObject("parameters").getJSONArray("required").toString().contains("query"))
        assertFalse(find.getString("description").contains("com."))
    }

    @Test
    fun blankQueryAndMissingRootReturnCleanErrors() {
        assertTrue(engine.searchText(temp.root, "   ").errorMessage.isNotBlank())
        assertTrue(engine.searchText(File(temp.root, "missing"), "关键词").errorMessage.isNotBlank())
    }

    /** Minimal in-test OOXML builder so no extra fixture files are needed. */
    private object DocumentSampleBuilder {
        fun docx(vararg paragraphs: String): ByteArray {
            val xml = buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
                paragraphs.forEach { append("<w:p><w:r><w:t>").append(it).append("</w:t></w:r></w:p>") }
                append("</w:body></w:document>")
            }
            val out = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(out).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            return out.toByteArray()
        }
    }
}
