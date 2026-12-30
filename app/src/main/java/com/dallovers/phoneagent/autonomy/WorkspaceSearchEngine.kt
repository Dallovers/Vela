package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.Locale

data class FileSearchHit(
    val relativePath: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
)

data class FileSearchResult(
    val hits: List<FileSearchHit> = emptyList(),
    val truncated: Boolean = false,
    val errorMessage: String = "",
)

data class SearchMatch(
    val relativePath: String,
    val lineNumber: Int,
    val snippet: String,
)

data class TextSearchResult(
    val matches: List<SearchMatch> = emptyList(),
    val filesSearched: Int = 0,
    val truncated: Boolean = false,
    val errorMessage: String = "",
)

/**
 * Pure-JVM workspace file lookup (`find_files`) and full-text search (`search_text`)
 * modeled on DSH Go's core tools. Zero Android / third-party dependencies.
 */
class WorkspaceSearchEngine(
    private val maxScanEntries: Int = 5_000,
    private val maxFileBytes: Long = 2L * 1024L * 1024L,
) {
    fun findFiles(rootDir: File, pattern: String, maxResults: Int = 50): FileSearchResult {
        val root = validRoot(rootDir) ?: return FileSearchResult(errorMessage = "这个文件夹暂时打不开")
        val limit = maxResults.coerceIn(1, 500)
        val matcher = globMatcher(pattern)
        val hits = mutableListOf<FileSearchHit>()
        var scanned = 0
        var truncated = false
        walkSafely(root) { file, rel ->
            scanned++
            if (scanned > maxScanEntries) {
                truncated = true
                return@walkSafely false
            }
            if (!matcher(rel, file.name)) return@walkSafely true
            if (hits.size >= limit) {
                truncated = true
                return@walkSafely false
            }
            hits += FileSearchHit(rel, file.length(), file.lastModified())
            true
        }
        return FileSearchResult(
            hits = hits.sortedBy { it.relativePath.lowercase(Locale.getDefault()) },
            truncated = truncated,
        )
    }

    fun searchText(
        rootDir: File,
        query: String,
        fileGlob: String = "*",
        caseSensitive: Boolean = false,
        maxMatches: Int = 40,
    ): TextSearchResult {
        val root = validRoot(rootDir) ?: return TextSearchResult(errorMessage = "这个文件夹暂时打不开")
        val needle = query.trim()
        if (needle.isEmpty()) return TextSearchResult(errorMessage = "请先输入要找的词")
        val limit = maxMatches.coerceIn(1, 200)
        val fileMatcher = globMatcher(fileGlob)
        val extractor = AttachmentContentExtractor(maxOutputChars = 120_000)
        val matches = mutableListOf<SearchMatch>()
        var filesSearched = 0
        var scanned = 0
        var truncated = false
        walkSafely(root) { file, rel ->
            scanned++
            if (scanned > maxScanEntries) {
                truncated = true
                return@walkSafely false
            }
            if (!file.isFile || !fileMatcher(rel, file.name)) return@walkSafely true
            if (file.length() > maxFileBytes) return@walkSafely true
            if (!isSearchable(file.name)) return@walkSafely true
            if (matches.size >= limit) {
                truncated = true
                return@walkSafely false
            }
            filesSearched++
            val extracted = extractor.extract(file)
            if (extracted.status != ExtractionStatus.OK || extracted.text.isBlank()) return@walkSafely true
            extracted.text.lines().forEachIndexed { index, line ->
                if (matches.size >= limit) {
                    truncated = true
                    return@forEachIndexed
                }
                val position = indexOfNeedle(line, needle, caseSensitive)
                if (position >= 0) {
                    matches += SearchMatch(
                        relativePath = rel,
                        lineNumber = index + 1,
                        snippet = snippetAround(line, position, needle.length),
                    )
                }
            }
            true
        }
        return TextSearchResult(
            matches = matches,
            filesSearched = filesSearched,
            truncated = truncated,
        )
    }

    /** DeepSeek Function Calling schemas for A/B to mount in one line. */
    fun toolSchemas(): JSONArray = JSONArray().put(
        functionSchema(
            name = "find_files",
            description = "按文件名或通配模式在工作区里找文件，返回相对路径、大小和修改时间",
            properties = JSONObject()
                .put("pattern", JSONObject().put("type", "string").put("description", "文件名、关键词或通配符，如 *.pdf、报告**"))
                .put("max_results", JSONObject().put("type", "integer").put("description", "最多返回几条").put("default", 50)),
            required = listOf("pattern"),
        ),
    ).put(
        functionSchema(
            name = "search_text",
            description = "在工作区文件里全文搜索关键词，返回所在文件、行号与上下文片段",
            properties = JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "要找的关键词或一句话"))
                .put("file_glob", JSONObject().put("type", "string").put("description", "限定文件范围，如 *.md 或 **/*.kt").put("default", "*"))
                .put("case_sensitive", JSONObject().put("type", "boolean").put("description", "是否区分大小写").put("default", false))
                .put("max_matches", JSONObject().put("type", "integer").put("description", "最多返回几条").put("default", 40)),
            required = listOf("query"),
        ),
    )

    private fun functionSchema(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>,
    ): JSONObject = JSONObject()
        .put("type", "function")
        .put("function", JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", properties)
                .put("required", JSONArray(required))))

    companion object {
        const val FILE_ATTRIBUTE_REPARSE_POINT = 0x400

        /** Canonical-path containment check that rejects `..` traversal and sibling-prefix spoofing. */
        fun isInsideCanonicalRoot(rootCanonical: String, candidateCanonical: String): Boolean {
            val normalizedRoot = rootCanonical.trimEnd(File.separatorChar)
            return candidateCanonical == normalizedRoot ||
                candidateCanonical.startsWith(normalizedRoot + File.separator)
        }
    }

    private fun validRoot(rootDir: File): File? {
        val canonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.isDirectory }
    }

    /** Skips hidden entries, symlinks escaping the root, and canonical-path cycles. */
    private fun walkSafely(root: File, visit: (File, String) -> Boolean) {
        val rootCanonical = root.canonicalPath
        val visitedDirs = mutableSetOf<String>()
        fun recurse(dir: File, prefix: String) {
            val canonicalDir = runCatching { dir.canonicalPath }.getOrNull() ?: return
            if (!visitedDirs.add(canonicalDir)) return
            val children = dir.listFiles().orEmpty().sortedBy { it.name.lowercase(Locale.getDefault()) }
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (isReparsePoint(child)) continue
                val canonical = runCatching { child.canonicalPath }.getOrNull() ?: continue
                if (!isInsideCanonicalRoot(rootCanonical, canonical)) continue
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.isDirectory) {
                    recurse(child, rel)
                } else if (child.isFile) {
                    if (!visit(child, rel)) return
                }
            }
        }
        recurse(root, "")
    }

    /** Blocks symlinks and Windows junctions outright; canonicalPath guards the rest. */
    private fun isReparsePoint(file: File): Boolean {
        if (Files.isSymbolicLink(file.toPath())) return true
        if (runCatching { Files.getAttribute(file.toPath(), "dos:reparsePoint") as? Boolean }
                .getOrDefault(false) == true) return true
        val attributes = runCatching { Files.getAttribute(file.toPath(), "dos:attributes") as? Int }.getOrNull()
        return attributes != null && (attributes and FILE_ATTRIBUTE_REPARSE_POINT) != 0
    }

    private fun globMatcher(rawPattern: String): (String, String) -> Boolean {
        val normalized = rawPattern.trim().replace('\\', '/').removePrefix("./").removePrefix("/")
        if (normalized.isEmpty() || normalized == "*" || normalized == "**") return { _, _ -> true }
        val hasWildcard = normalized.any { it == '*' || it == '?' }
        if (!hasWildcard) {
            val lower = normalized.lowercase(Locale.getDefault())
            return { rel, name ->
                rel.lowercase(Locale.getDefault()).contains(lower) ||
                    name.lowercase(Locale.getDefault()).contains(lower)
            }
        }
        val regex = Regex("^${globToRegex(normalized)}$", RegexOption.IGNORE_CASE)
        return { rel, name -> regex.matches(rel) || regex.matches(name) }
    }

    private fun globToRegex(pattern: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            when (pattern[i]) {
                '*' -> {
                    if (i + 1 < pattern.length && pattern[i + 1] == '*') {
                        i++
                        if (i + 1 < pattern.length && pattern[i + 1] == '/') {
                            i++
                            out.append("(?:.*/)?")
                        } else {
                            out.append(".*")
                        }
                    } else {
                        out.append("[^/]*")
                    }
                }
                '?' -> out.append("[^/]")
                else -> out.append(Regex.escape(pattern[i].toString()))
            }
            i++
        }
        return out.toString()
    }

    private fun isSearchable(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.getDefault())
        return ext in setOf(
            "txt", "md", "csv", "json", "kt", "java", "py", "xml", "html", "htm",
            "docx", "xlsx", "pptx",
        )
    }

    private fun indexOfNeedle(line: String, needle: String, caseSensitive: Boolean): Int =
        if (caseSensitive) line.indexOf(needle)
        else line.lowercase(Locale.getDefault()).indexOf(needle.lowercase(Locale.getDefault()))

    private fun snippetAround(line: String, position: Int, needleLength: Int): String {
        val start = (position - 30).coerceAtLeast(0)
        val end = (position + needleLength + 50).coerceAtMost(line.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < line.length) "…" else ""
        return (prefix + line.substring(start, end).trim() + suffix).take(120)
    }
}
