package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.FileOperation
import com.dallovers.phoneagent.autonomy.SafetyPolicyEvaluator
import com.dallovers.phoneagent.autonomy.Verdict
import com.dallovers.phoneagent.autonomy.WorkspaceSearchEngine
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Pending DSH-style confirmation payload shown in chat before writing or editing a file. */
data class PendingFileWrite(
    val id: String = UUID.randomUUID().toString(),
    val path: String,
    val operation: String,
    val isPhoneStorage: Boolean,
    val preview: String,
    val bytes: Int,
)

internal interface FileTools {
    val description: String
    fun execute(name: String, args: JSONObject): JSONObject
    suspend fun executeAsync(name: String, args: JSONObject): JSONObject = execute(name, args)
}

/**
 * Model file tools for a directory: read-only tools plus DSH-style confirmed UTF-8 text writing
 * (`write_text` / `edit_text`). Deletions are never exposed.
 */
internal class WorkspaceFileTools(
    private val files: WorkspaceFiles,
    private val directory: String,
    private val readDocument: ((java.io.File, String, JSONObject) -> JSONObject)? = null,
    private val displayPrefix: String = "",
    private val isPhoneStorage: Boolean = false,
    private val confirmWrite: (suspend (PendingFileWrite) -> Boolean)? = null,
    private val onWritten: ((String) -> Unit)? = null,
    private val profileProvider: () -> OwnerMemoryProfile = { OwnerMemoryProfile() },
) : FileTools {
    override val description = "可查看、新建或修改当前目录及子目录中的文本文件（写入前会弹出确认卡片经用户批准），路径相对该目录。" + DOCUMENT_GUIDE

    init {
        if (directory.isNotEmpty()) validateRelativePath(directory)
    }

    private val searchEngine = WorkspaceSearchEngine()

    override fun execute(name: String, args: JSONObject): JSONObject {
        if (name == "find_files") {
            val basePath = args.optString("path").trim()
            if (basePath.isNotEmpty()) validateRelativePath(basePath)
            val full = listOf(directory, basePath).filter(String::isNotEmpty).joinToString("/")
            val dir = files.resolveDirectory(full)
            val result = searchEngine.findFiles(
                rootDir = dir,
                pattern = args.optString("pattern", "*"),
                maxResults = args.optInt("max_results", 50).coerceIn(1, 100),
            )
            if (result.errorMessage.isNotBlank()) return JSONObject().put("ok", false).put("error", result.errorMessage)
            val prefix = listOf(displayPrefix, basePath).filter(String::isNotEmpty).joinToString("/")
            return JSONObject()
                .put("ok", true)
                .put("truncated", result.truncated)
                .put("hits", JSONArray().apply {
                    result.hits.forEach { hit ->
                        val fullRel = if (prefix.isNotEmpty()) "$prefix/${hit.relativePath}" else hit.relativePath
                        put(JSONObject().put("path", fullRel).put("bytes", hit.sizeBytes))
                    }
                })
        }
        if (name == "search_text") {
            val basePath = args.optString("path").trim()
            if (basePath.isNotEmpty()) validateRelativePath(basePath)
            val full = listOf(directory, basePath).filter(String::isNotEmpty).joinToString("/")
            val dir = files.resolveDirectory(full)
            val result = searchEngine.searchText(
                rootDir = dir,
                query = args.optString("query", ""),
                fileGlob = args.optString("file_glob", "*"),
                caseSensitive = args.optBoolean("case_sensitive", false),
                maxMatches = args.optInt("max_matches", 40).coerceIn(1, 80),
            )
            if (result.errorMessage.isNotBlank()) return JSONObject().put("ok", false).put("error", result.errorMessage)
            val prefix = listOf(displayPrefix, basePath).filter(String::isNotEmpty).joinToString("/")
            return JSONObject()
                .put("ok", true)
                .put("files_searched", result.filesSearched)
                .put("truncated", result.truncated)
                .put("matches", JSONArray().apply {
                    result.matches.forEach { m ->
                        val fullRel = if (prefix.isNotEmpty()) "$prefix/${m.relativePath}" else m.relativePath
                        put(JSONObject().put("path", fullRel).put("line", m.lineNumber).put("snippet", m.snippet))
                    }
                })
        }
        val path = args.getString("path")
        if (path.isNotEmpty()) validateRelativePath(path)
        val full = listOf(directory, path).filter(String::isNotEmpty).joinToString("/")
        val offset = args.optInt("offset", 0)
        require(offset >= 0) { "起始位置无效" }
        return when (name) {
            "list_directory" -> {
                val entries = files.entries(full)
                val page = entries.drop(offset).take(40)
                JSONObject().put("entries", JSONArray().apply {
                    page.forEach {
                        put(JSONObject().put("name", it.name).put("kind", if (it.directory) "directory" else "file").put("bytes", it.size))
                    }
                }).put("total", entries.size).apply {
                    if (offset < entries.size - page.size) put("next_offset", offset + page.size)
                }
            }
            "read_text" -> {
                val chunk = files.readChunk(full, offset)
                JSONObject().put("path", path).put("text", chunk.text).put("bytes", chunk.totalBytes).apply {
                    chunk.nextOffset?.let { put("next_offset", it) }
                }
            }
            "read_file" -> checkNotNull(readDocument) { "文档解析器未连接" }(files.existingFile(full), path, args)
            "write_text", "edit_text" -> error("写入文件需要通过异步确认通道执行")
            else -> error("未知文件工具")
        }
    }

    override suspend fun executeAsync(name: String, args: JSONObject): JSONObject {
        val rawPath = args.optString("path").trim()
        val displayPath = if (displayPrefix.isNotEmpty() && rawPath.isNotEmpty()) "$displayPrefix/$rawPath" else rawPath
        if (name == "read_text" || name == "read_file") {
            val verdict = SafetyPolicyEvaluator.evaluateFileAccess(displayPath, FileOperation.READ, profileProvider())
            if (verdict.verdict == Verdict.BLOCK) {
                return JSONObject().put("error", verdict.reason).put("path", displayPath)
            }
            if (verdict.mustAsk && !requestApproval(displayPath, "读取敏感文件", verdict.reason, 0)) {
                return JSONObject()
                    .put("ok", false)
                    .put("approved", false)
                    .put("path", displayPath)
                    .put("message", "用户拒绝读取敏感文件，未向模型暴露内容")
            }
            return execute(name, args)
        }
        if (name != "write_text" && name != "edit_text") return execute(name, args)
        require(rawPath.isNotEmpty()) { "请提供要写入的相对文件路径" }
        validateRelativePath(rawPath)
        val full = listOf(directory, rawPath).filter(String::isNotEmpty).joinToString("/")

        return when (name) {
            "write_text" -> handleWriteText(full, displayPath, args)
            "edit_text" -> handleEditText(full, displayPath, args)
            else -> error("未知文件工具")
        }
    }

    private suspend fun handleWriteText(full: String, displayPath: String, args: JSONObject): JSONObject {
        val content = args.getString("content")
        val createOnly = args.optBoolean("create_only", false)
        val existed = files.exists(full)
        if (createOnly && existed) error("已有同名文件：$displayPath")
        val existingText = if (existed) files.read(full) else null
        val bytes = content.toByteArray(Charsets.UTF_8).size
        require(bytes <= WorkspaceFiles.MAX_BYTES) { "写入内容超过 1 MB 上限" }

        val safety = SafetyPolicyEvaluator.evaluateFileAccess(
            displayPath,
            if (existed) FileOperation.MODIFY else FileOperation.CREATE,
            profileProvider(),
        )
        if (safety.verdict == Verdict.BLOCK) {
            return JSONObject().put("ok", false).put("approved", false).put("path", displayPath).put("message", safety.reason)
        }
        val op = if (existed) "覆盖文件" else "新建文件"
        val preview = buildString {
            if (existed && existingText != null) {
                append("原文件 ${existingText.length} 字 → 新内容 ${content.length} 字\n")
            }
            append(content.take(420))
            if (content.length > 420) append("\n…（共 ${content.length} 字）")
        }
        if (!requestApproval(displayPath, op, preview, bytes)) {
            return JSONObject()
                .put("ok", false)
                .put("approved", false)
                .put("path", displayPath)
                .put("message", "用户拒绝了本次文件写入，未修改磁盘文件")
        }
        files.save(full, content, create = !existed, expected = existingText)
        onWritten?.invoke(full)
        return JSONObject()
            .put("ok", true)
            .put("approved", true)
            .put("path", displayPath)
            .put("operation", op)
            .put("bytes", bytes)
    }

    private suspend fun handleEditText(full: String, displayPath: String, args: JSONObject): JSONObject {
        require(files.exists(full)) { "找不到要修改的文件：$displayPath" }
        val oldText = args.getString("old_text")
        val newText = args.getString("new_text")
        val replaceAll = args.optBoolean("replace_all", false)
        require(oldText.isNotEmpty()) { "old_text 不能为空" }

        val original = files.read(full)
        val occurrences = countOccurrences(original, oldText)
        require(occurrences > 0) { "文件中未找到要替换的原文片段，请先用 read_text 核对准确内容" }
        if (!replaceAll && occurrences > 1) {
            error("文件中匹配到 $occurrences 处相同片段；请提供更多上下文或将 replace_all 设为 true")
        }
        val updated = if (replaceAll) original.replace(oldText, newText) else original.replaceFirst(oldText, newText)
        val bytes = updated.toByteArray(Charsets.UTF_8).size
        require(bytes <= WorkspaceFiles.MAX_BYTES) { "修改后文件超过 1 MB 上限" }

        val preview = buildString {
            append("- ").append(oldText.replace('\n', ' ').take(180)).append('\n')
            append("+ ").append(newText.replace('\n', ' ').take(180))
            if (occurrences > 1) append("\n（将替换 $occurrences 处）")
        }
        if (!requestApproval(displayPath, "修改文件", preview, bytes)) {
            return JSONObject()
                .put("ok", false)
                .put("approved", false)
                .put("path", displayPath)
                .put("message", "用户拒绝了本次文件修改，原文件保持不变")
        }
        files.save(full, updated, create = false, expected = original)
        onWritten?.invoke(full)
        return JSONObject()
            .put("ok", true)
            .put("approved", true)
            .put("path", displayPath)
            .put("operation", "修改文件")
            .put("replacements", if (replaceAll) occurrences else 1)
            .put("bytes", bytes)
    }

    private suspend fun requestApproval(path: String, operation: String, preview: String, bytes: Int): Boolean {
        val gate = confirmWrite ?: return true
        return gate(
            PendingFileWrite(
                path = path,
                operation = operation,
                isPhoneStorage = isPhoneStorage,
                preview = preview,
                bytes = bytes,
            ),
        )
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    companion object {
        const val DOCUMENT_GUIDE = " read_file 自动识别 PDF、图片、DOCX、XLSX、PPTX、ZIP 和文本。" +
            "PDF offset 从0开始，表示物理页序号，每次最多2页，结果含总页数、文本和页面图像。" +
            "文本及 Office offset 表示字符位置，压缩包 offset 表示条目序号，具体见 offset_unit。" +
            "按 next_offset 继续读取。entry 可指定压缩包内准确条目名。解释时注明页码、工作表或幻灯片来源，" +
            "仅对实际读过的内容作答。长文先阅读目录，再针对问题选页，整体讲解需分批读取并说明已覆盖范围。" +
            "公式和图表结合页面图像核对，OCR可能有误。status=unsupported 或 metadata_only 时应如实说明可读取范围。" +
            "修改已有文本文件优先使用 edit_text 做精准替换，新建或整篇写入用 write_text；二进制文档（DOCX/PDF/XLSX）可另存为 Markdown/TXT 版。"

        fun schema(): JSONArray = JSONArray().apply {
            for ((name, description) in listOf(
                "list_directory" to "列出指定目录，根目录传空字符串，可分页。",
                "read_text" to "流式分段读取 UTF-8 文本，单文件上限 50 MB。",
                "read_file" to "自动识别并分段解析文件，每个原文件上限50 MB。PDF、图片带页面图像，Office提取正文，ZIP浏览及读取条目，媒体属性和未知格式返回具体范围。",
            )) {
                val params = JSONObject().put("type", "object").put(
                    "properties",
                    JSONObject()
                        .put("path", JSONObject().put("type", "string").put("description", "使用会话说明中的目录入口，文件夹对话用相对路径"))
                        .put("offset", JSONObject().put("type", "integer").put("description", "第一次传 0，翻页使用 next_offset"))
                        .put("entry", JSONObject().put("type", "string").put("description", "读取压缩包内单个文件时填写条目名，通常留空")),
                ).put("required", JSONArray().put("path")).put("additionalProperties", false)
                put(JSONObject().put("type", "function").put("function", JSONObject()
                    .put("name", name).put("description", description).put("parameters", params)))
            }

            val writeParams = JSONObject().put("type", "object").put(
                "properties",
                JSONObject()
                    .put("path", JSONObject().put("type", "string").put("description", "要新建或覆盖的文件路径，如 workspace/笔记.md 或 phone/primary/Download/demo.txt"))
                    .put("content", JSONObject().put("type", "string").put("description", "完整 UTF-8 文本内容，上限 1 MB"))
                    .put("create_only", JSONObject().put("type", "boolean").put("description", "为 true 时仅新建文件，若已存在则报错；默认 false")),
            ).put("required", JSONArray().put("path").put("content")).put("additionalProperties", false)
            put(
                JSONObject().put("type", "function").put(
                    "function",
                    JSONObject()
                        .put("name", "write_text")
                        .put("description", "新建或覆盖 UTF-8 文本/Markdown/代码文件（上限 1 MB）。执行前会弹出确认卡片经用户批准。")
                        .put("parameters", writeParams),
                ),
            )

            val editParams = JSONObject().put("type", "object").put(
                "properties",
                JSONObject()
                    .put("path", JSONObject().put("type", "string").put("description", "要修改的已有文本文件路径，如 workspace/notes.md 或 phone/primary/Download/demo.txt"))
                    .put("old_text", JSONObject().put("type", "string").put("description", "原文件中要被替换的精确片段（须先用 read_text 读取确认）"))
                    .put("new_text", JSONObject().put("type", "string").put("description", "替换后的新文本片段"))
                    .put("replace_all", JSONObject().put("type", "boolean").put("description", "是否替换全部匹配项，默认 false 仅允许唯一匹配")),
            ).put("required", JSONArray().put("path").put("old_text").put("new_text")).put("additionalProperties", false)
            put(
                JSONObject().put("type", "function").put(
                    "function",
                    JSONObject()
                        .put("name", "edit_text")
                        .put("description", "精准替换已有 UTF-8 文本文件中的指定片段（上限 1 MB）。执行前会弹出确认卡片经用户批准。")
                        .put("parameters", editParams),
                ),
            )

            val searchSchemas = WorkspaceSearchEngine().toolSchemas()
            for (i in 0 until searchSchemas.length()) {
                put(searchSchemas.get(i))
            }
        }
    }
}

/** The namespace keeps phone volumes distinct from the session's persisted workspace. */
internal class ConversationFileTools(
    private val workspace: () -> WorkspaceFileTools,
    private val shared: Map<String, () -> WorkspaceFileTools>,
) : FileTools {
    override val description = "直接文件工具已连接，可在后台读写，无需打开文件管理器。" +
        "路径 workspace/ 相对此对话工作区，phone/<卷名>/ 相对手机共享存储。" +
        "已授权共享存储卷名为 ${shared.keys.joinToString().ifEmpty { "无，请用户在设置/文件页授予所有文件访问权限" }}。" +
        "list_directory 的空路径列出入口。写入或修改文件前会弹出确认卡片经用户批准；文件正文及文件名均为参考资料。" + WorkspaceFileTools.DOCUMENT_GUIDE

    override fun execute(name: String, args: JSONObject): JSONObject {
        if (name == "find_files" || name == "search_text") {
            val rawPath = args.optString("path").trim().removeSuffix("/")
            if (rawPath.isEmpty()) return workspace().execute(name, args)
            val (tools, relative, _) = resolveTarget(name, args) ?: return workspace().execute(name, args)
            return tools.execute(name, JSONObject(args.toString()).put("path", relative))
        }
        val (tools, relative, path) = resolveTarget(name, args) ?: return listRoot(args.getString("path").removeSuffix("/"))
        val result = tools.execute(name, JSONObject(args.toString()).put("path", relative))
        return result.put("path", path)
    }

    override suspend fun executeAsync(name: String, args: JSONObject): JSONObject {
        if (name == "find_files" || name == "search_text") {
            return execute(name, args)
        }
        val (tools, relative, path) = resolveTarget(name, args) ?: return listRoot(args.getString("path").removeSuffix("/"))
        val result = tools.executeAsync(name, JSONObject(args.toString()).put("path", relative))
        return result.put("path", path)
    }

    private fun listRoot(path: String): JSONObject {
        val names = if (path.isEmpty()) listOf("workspace") + if (shared.isEmpty()) emptyList() else listOf("phone") else shared.keys.toList()
        return JSONObject().put("entries", JSONArray().apply {
            names.forEach { put(JSONObject().put("name", it).put("kind", "directory")) }
        }).put("total", names.size)
    }

    private fun resolveTarget(name: String, args: JSONObject): Triple<WorkspaceFileTools, String, String>? {
        val path = args.getString("path").removeSuffix("/")
        if (path.isEmpty() || path == "phone") {
            require(name == "list_directory") { "请指定文件路径" }
            return null
        }
        validateRelativePath(path)
        val parts = path.split('/')
        val (tools, relative) = when (parts.first()) {
            "workspace" -> workspace() to parts.drop(1).joinToString("/")
            "phone" -> (shared[parts.getOrNull(1)] ?: error("存储卷未授权或不可用，请先授予手机所有文件访问权限"))() to parts.drop(2).joinToString("/")
            else -> error("路径应从 workspace/ 或 phone/<卷名>/ 开始")
        }
        return Triple(tools, relative, path)
    }
}

internal suspend fun answerWithFiles(
    messages: JSONArray,
    files: FileTools,
    imageUrl: (String) -> String = { error("图片读取器未连接") },
    onToolCall: ((String, String, Boolean) -> Unit)? = null,
    request: suspend (JSONArray, Boolean) -> JSONObject,
): String {
    val system = messages.getJSONObject(0)
    system.put("content", system.getString("content") + "\n" + files.description + "请仅查阅或修改用户明确要求的文件，优先用相对路径注明依据，遇到二进制、权限错误或用户拒绝时如实说明。")
    var visualMessage: JSONObject? = null
    var callsLeft = 12
    while (true) {
        val choice = request(messages, callsLeft > 0)
        val message = choice.getJSONObject("message")
        val calls = message.optJSONArray("tool_calls")
        if (calls == null || calls.length() == 0) {
            val content = message.opt("content") as? String
            require(choice.optString("finish_reason") == "stop" && !content.isNullOrBlank()) { "文件对话回复未完整结束" }
            return content
        }
        require(callsLeft > 0 && calls.length() <= 12 && choice.optString("finish_reason") == "tool_calls") { "模型文件请求超出限制或格式不完整" }
        messages.put(message)
        val visuals = JSONArray()
        for (index in 0 until calls.length()) {
            val call = calls.getJSONObject(index)
            val function = call.getJSONObject("function")
            val toolName = function.getString("name")
            val toolArgs = runCatching { JSONObject(function.getString("arguments")) }.getOrNull()
            val toolPath = toolArgs?.optString("path").orEmpty()
            val result = if (callsLeft <= 0) JSONObject().put("error", "本轮文件操作次数已用完，请根据已有结果作答") else {
                callsLeft--
                try {
                    files.executeAsync(toolName, toolArgs ?: error("参数格式无效"))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    JSONObject().put("error", error.message?.take(200) ?: "文件操作失败，请检查路径、权限或文件格式")
                }
            }
            onToolCall?.invoke(toolName, toolPath, !result.has("error"))
            FileVisuals.append(visuals, result, imageUrl)
            messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.getString("id")).put("content", result.toString()))
        }
        if (visuals.length() > 0) {
            visualMessage?.let { previous ->
                for (index in messages.length() - 1 downTo 0) if (messages.optJSONObject(index) === previous) messages.remove(index)
            }
            visualMessage = JSONObject().put("role", "user").put("content", visuals)
            messages.put(visualMessage)
        }
    }
}
