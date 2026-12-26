package com.dallovers.phoneagent

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Tracks files explicitly uploaded or created by the user in Vela's internal workspace,
 * so internal agent/test artifacts never clutter the user's file library.
 */
internal class UserUploadedFilesRegistry(private val file: File) {
    @Synchronized
    fun list(workspaceId: String): Set<String> {
        if (!file.isFile) return emptySet()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray(workspaceId) ?: return emptySet()
            buildSet { for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
        }.getOrDefault(emptySet())
    }

    @Synchronized
    fun add(workspaceId: String, relativePath: String) {
        mutate(workspaceId) { it + relativePath }
    }

    @Synchronized
    fun remove(workspaceId: String, relativePath: String) {
        mutate(workspaceId) { it - relativePath }
    }

    private fun mutate(workspaceId: String, transform: (Set<String>) -> Set<String>) {
        runCatching {
            val root = if (file.isFile) runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() } else JSONObject()
            val current = list(workspaceId)
            root.put(workspaceId, JSONArray(transform(current).sorted()))
            file.parentFile?.mkdirs()
            file.writeText(root.toString(), Charsets.UTF_8)
        }
    }
}

@Composable
internal fun WorkspaceFilesPage(
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    onBackHandler: ((() -> Unit)?) -> Unit,
    controller: AgentController,
    workspaceId: String,
    workspaceName: String,
    onChooseWorkspace: () -> Unit,
) {
    val context = LocalContext.current
    val colors = VelaThemeTokens.colors
    val registry = remember(context) { UserUploadedFilesRegistry(File(context.filesDir, "vela_user_uploads.json")) }
    val agentState by controller.state.collectAsStateWithLifecycle()
    val activeWorkspace = agentState.workspaces.firstOrNull { it.id == workspaceId }
    val isPhoneFolder = activeWorkspace?.phone != null
    LaunchedEffect(isPhoneFolder) {
        if (isPhoneFolder) controller.chooseWorkspace(WorkspacePaths.DEFAULT)
    }

    fun workspace() = controller.workspaceFiles(WorkspacePaths.DEFAULT)

    var directory by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf(emptyList<WorkspaceEntry>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var leaving by remember { mutableStateOf(false) }
    var exportText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var directoryError by remember { mutableStateOf("") }

    fun leave() {
        if (text != saved) leaving = true else selected = null
    }

    LaunchedEffect(refresh) {
        loading = true
        directoryError = ""
        runCatching {
            withContext(Dispatchers.IO) {
                val allEntries = workspace().entries("")
                val userUploaded = registry.list(WorkspacePaths.DEFAULT)
                allEntries.filter { entry -> !entry.directory && entry.name in userUploaded }
            }
        }.onSuccess {
            files = it
        }.onFailure {
            directoryError = it.message ?: "读取文件失败"
        }
        loading = false
    }

    val currentBack by rememberUpdatedState<() -> Unit>({
        if (!busy) {
            if (selected != null) leave()
            else onClose()
        }
    })
    val stableBack = remember { { currentBack() } }
    SideEffect {
        onDirtyChanged(selected != null && text != saved)
        onBackHandler(stableBack)
    }
    DisposableEffect(Unit) { onDispose { onDirtyChanged(false); onBackHandler(null) } }
    BackHandler(selected != null || busy) { currentBack() }

    // Support uploading ANY document up to 50MB (PDF, DOCX, PPTX, XLSX, images, text, ZIP)
    val uploader = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            statusMessage = ""
            isError = false
            runCatching {
                withContext(Dispatchers.IO) {
                    val rawName = queryDisplayName(context, uri) ?: "上传文件-${System.currentTimeMillis()}.txt"
                    val safeName = uniqueUploadName(workspace(), "", sanitizeFileName(rawName))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        workspace().importStream(safeName, input)
                    } ?: kotlin.error("无法读取所选文件")
                    registry.add(WorkspacePaths.DEFAULT, safeName)
                    safeName
                }
            }.onSuccess { name ->
                refresh++
                statusMessage = "已上传「$name」"
                isError = false
            }.onFailure {
                statusMessage = "上传失败：${it.message ?: "请确认文件小于 50 MB"}"
                isError = true
            }
            busy = false
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(exportText.toByteArray(Charsets.UTF_8)) }
                        ?: kotlin.error("无法写入文件")
                }
            }.onSuccess {
                statusMessage = "文件已导出"
                isError = false
            }.onFailure {
                statusMessage = "导出失败，请换个保存位置"
                isError = true
            }
            busy = false
            exportText = ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selected == null) {
            // Clean User Uploaded Files Library only
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { uploader.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.isDark) colors.mintPulse else colors.brandPrimary,
                        contentColor = if (colors.isDark) colors.onMintPulse else colors.onBrandPrimary,
                    ),
                    modifier = Modifier.weight(1f).height(46.dp),
                ) {
                    Text("+ 上传文件", fontWeight = FontWeight.SemiBold)
                }
                Surface(
                    onClick = { newName = ""; create = true },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceCard,
                    shadowElevation = if (colors.isDark) 0.dp else 1.dp,
                    border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
                    modifier = Modifier.height(46.dp),
                ) {
                    Box(Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                        Text("新建笔记", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    }
                }
            }
            Text(
                text = "已上传的文件（${files.size}）",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )

            if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (directoryError.isNotEmpty()) {
                VelaCard {
                    Text(directoryError, color = colors.danger, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { refresh++ }) { Text("重新读取") }
                }
            } else if (!loading && files.isEmpty()) {
                VelaCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(124.dp),
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.vela_empty_files),
                                contentDescription = "文件库为空",
                                modifier = Modifier.fillMaxSize().padding(8.dp),
                            )
                        }
                        Text(
                            text = "还没有上传文件",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "点上方「+ 上传文件」从手机选择 PDF、Word、PPT、Excel、图片或文本（最大 50 MB），上传后随时点「问 Vela」解析讲解。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(files, key = { it.name }) { entry ->
                        val path = entry.name
                        FileEntryRow(
                            entry = entry,
                            busy = busy,
                            canRemove = true,
                            onOpen = {
                                statusMessage = ""
                                scope.launch {
                                    busy = true
                                    runCatching { withContext(Dispatchers.IO) { workspace().read(path) } }
                                        .onSuccess {
                                            selected = path
                                            text = it
                                            saved = it
                                        }
                                        .onFailure {
                                            runCatching { WorkspaceViewerProvider.open(context, WorkspacePaths.DEFAULT, path) }
                                                .onFailure {
                                                    statusMessage = "该格式无法直接编辑，可点“问 Vela”让助手解析讲解"
                                                    isError = false
                                                }
                                        }
                                    busy = false
                                }
                            },
                            onAskVela = {
                                scope.launch {
                                    busy = true
                                    runCatching { controller.referenceFile(WorkspacePaths.DEFAULT, path) }
                                        .onSuccess { onClose() }
                                        .onFailure {
                                            statusMessage = it.message ?: "无法引用文件"
                                            isError = true
                                        }
                                    busy = false
                                }
                            },
                            onOpenExternal = {
                                runCatching { WorkspaceViewerProvider.open(context, WorkspacePaths.DEFAULT, path) }
                                    .onFailure {
                                        statusMessage = "手机上暂时没有能打开它的应用"
                                        isError = true
                                    }
                            },
                            onRemove = {
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            registry.remove(WorkspacePaths.DEFAULT, path)
                                            workspace().deleteInternal(path)
                                        }
                                    }.onSuccess {
                                        refresh++
                                        statusMessage = "已移除「${entry.name}」"
                                        isError = false
                                    }
                                    busy = false
                                }
                            },
                        )
                    }
                }
            }
        } else {
            // Text / Markdown inline editor view
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { leave() }, enabled = !busy) { Text("‹ 返回") }
                Text(
                    text = selected.orEmpty().substringAfterLast('/'),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching { withContext(Dispatchers.IO) { workspace().save(selected!!, text, expected = saved) } }
                                .onSuccess { saved = text; refresh++; statusMessage = "已保存"; isError = false }
                                .onFailure { statusMessage = it.message ?: "保存失败"; isError = true }
                            busy = false
                        }
                    },
                    enabled = !busy && text != saved,
                    shape = RoundedCornerShape(999.dp),
                ) { Text("保存") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching { controller.referenceFile(WorkspacePaths.DEFAULT, selected!!) }
                                .onSuccess { onClose() }
                                .onFailure { statusMessage = it.message ?: "无法引用文件"; isError = true }
                            busy = false
                        }
                    },
                    enabled = !busy && text == saved,
                    shape = RoundedCornerShape(999.dp),
                ) { Text("让 Vela 读这份笔记") }
                OutlinedButton(
                    onClick = { exportText = text; exporter.launch(selected!!.substringAfterLast('/')) },
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                ) { Text("导出") }
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                enabled = !busy,
                label = { Text(if (text == saved) "正文内容" else "正文内容 · 未保存") },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            )
        }

        if (statusMessage.isNotBlank()) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) colors.danger else colors.mintPulse,
            )
        }
    }

    if (create) {
        AlertDialog(
            onDismissRequest = { create = false },
            title = { Text("新建笔记") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(100) },
                    label = { Text("文件名") },
                    placeholder = { Text("高数笔记.md") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        create = false
                        scope.launch {
                            busy = true
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val clean = newName.trim().let { if ('.' in it) it else "$it.md" }
                                    WorkspaceNames.validate(clean)
                                    workspace().save(clean, "", create = true)
                                    registry.add(WorkspacePaths.DEFAULT, clean)
                                    clean
                                }
                            }.onSuccess {
                                refresh++
                                selected = it
                                text = ""
                                saved = ""
                                statusMessage = ""
                            }.onFailure {
                                statusMessage = it.message ?: "创建失败"
                                isError = true
                            }
                            busy = false
                        }
                    },
                    enabled = newName.isNotBlank(),
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { create = false }) { Text("取消") } },
        )
    }

    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("还有修改没保存") },
            text = { Text("返回后，这次未保存的修改会丢失。") },
            confirmButton = { TextButton(onClick = { selected = null; leaving = false }) { Text("放弃修改") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("继续编辑") } },
        )
    }
}

@Composable
private fun FileEntryRow(
    entry: WorkspaceEntry,
    busy: Boolean,
    canRemove: Boolean,
    onOpen: () -> Unit,
    onAskVela: () -> Unit,
    onOpenExternal: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    var menu by remember(entry.name) { mutableStateOf(false) }
    val ext = entry.name.substringAfterLast('.', "").uppercase().take(4)
    val badgeBg = when {
        entry.directory -> colors.brandPrimary.copy(alpha = if (colors.isDark) 0.22f else 0.12f)
        ext == "PDF" -> colors.dangerContainer
        ext in setOf("DOC", "DOCX", "PPT", "PPTX", "XLS", "XLSX") -> colors.skyContainer
        ext in setOf("PNG", "JPG", "JPEG", "WEBP") -> colors.mintContainer
        else -> colors.surfaceElevated
    }
    val badgeFg = when {
        entry.directory -> colors.brandPrimary
        ext == "PDF" -> colors.danger
        ext in setOf("DOC", "DOCX", "PPT", "PPTX", "XLS", "XLSX") -> colors.skyInfo
        ext in setOf("PNG", "JPG", "JPEG", "WEBP") -> colors.mintPulse
        else -> colors.textSecondary
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
        shadowElevation = if (colors.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(if (colors.isDark) 1.dp else 0.5.dp, colors.outlineSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = !busy, onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = badgeBg,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (entry.directory) {
                        AgentGlyph("folder", color = badgeFg, modifier = Modifier.size(19.dp))
                    } else {
                        Text(
                            text = ext.ifBlank { "FILE" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg,
                            maxLines = 1,
                        )
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (entry.directory) friendlyFolderName(entry.name) else entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (entry.directory) "文件夹" else formatReadableSize(entry.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            if (entry.directory) {
                Text("›", style = MaterialTheme.typography.titleLarge, color = colors.textSecondary)
            } else {
                Surface(
                    onClick = onAskVela,
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                    color = colors.mintContainer,
                ) {
                    Text(
                        text = "问 Vela",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onMintContainer,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
                Box {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !busy) { menu = true }
                            .semantics { contentDescription = "文件操作" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("more", color = colors.textSecondary, modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("用其他应用打开") }, onClick = { menu = false; onOpenExternal() })
                        if (canRemove) {
                            DropdownMenuItem(text = { Text("移除文件", color = colors.danger) }, onClick = { menu = false; onRemove() })
                        }
                    }
                }
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: android.net.Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

private fun sanitizeFileName(raw: String): String =
    raw.trim().replace('/', '_').replace('\\', '_').filterNot { it.isISOControl() }.take(90).ifBlank { "上传文件.txt" }

private fun uniqueUploadName(workspace: WorkspaceFiles, directory: String, desired: String): String {
    val existing = runCatching { workspace.entries(directory).map { it.name }.toSet() }.getOrDefault(emptySet())
    if (desired !in existing) return desired
    val dot = desired.lastIndexOf('.')
    val base = if (dot > 0) desired.substring(0, dot) else desired
    val ext = if (dot > 0) desired.substring(dot) else ""
    for (i in 2..99) {
        val candidate = "${base.take(80)}($i)$ext"
        if (candidate !in existing) return candidate
    }
    return "${base.take(70)}-${System.currentTimeMillis()}$ext"
}

private fun formatReadableSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
