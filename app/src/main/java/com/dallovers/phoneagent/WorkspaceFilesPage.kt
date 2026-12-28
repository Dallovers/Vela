package com.dallovers.phoneagent

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.ui.components.VelaFloatingNavBarBottomClearance
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaGlassPopover
import com.dallovers.phoneagent.ui.components.VelaGlassPopoverItem
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaSheetAction
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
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
    onFileCountChanged: (Int) -> Unit = {},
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

    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf(emptyList<WorkspaceEntry>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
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

    fun showError(message: String) {
        statusMessage = message
        isError = true
    }

    fun showDone(message: String) {
        statusMessage = ""
        isError = false
        toast = message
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

    LaunchedEffect(files.size, loading) {
        if (!loading) onFileCountChanged(files.size)
    }
    DisposableEffect(Unit) { onDispose { onFileCountChanged(0) } }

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
                showDone("已上传「$name」")
            }.onFailure {
                showError("上传失败：${it.message ?: "请确认文件小于 50 MB"}")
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
                showDone("文件已导出")
            }.onFailure {
                showError("导出失败，请换个保存位置")
            }
            busy = false
            exportText = ""
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
        ) {
            if (selected == null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VelaCapsuleButton(
                        text = "上传文件",
                        glyph = "plus",
                        onClick = { uploader.launch(arrayOf("*/*")) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    VelaCapsuleButton(
                        text = "新建笔记",
                        onClick = { newName = ""; create = true },
                        enabled = !busy,
                        primary = false,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (loading || files.isNotEmpty() || directoryError.isNotEmpty()) {
                    VelaGroupLabel(text = "已上传的文件", topPadding = 14.dp)
                }

                when {
                    loading -> FileListSkeleton()
                    directoryError.isNotEmpty() -> Column(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(directoryError, color = colors.danger, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(12.dp))
                        VelaCapsuleButton(text = "重新读取", onClick = { refresh++ }, primary = false)
                    }
                    files.isEmpty() -> Column(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = VelaFloatingNavBarBottomClearance),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier.size(72.dp).clip(CircleShape).background(colors.surfaceElevated),
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("file", color = colors.textSecondary, modifier = Modifier.size(30.dp))
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "还没有上传文件",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "PDF、Word、PPT、图片或文本都行，最大 50 MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(18.dp))
                        VelaCapsuleButton(text = "上传文件", glyph = "plus", onClick = { uploader.launch(arrayOf("*/*")) })
                    }
                    else -> LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = VelaFloatingNavBarBottomClearance + 12.dp),
                    ) {
                        itemsIndexed(files, key = { _, entry -> entry.name }) { index, entry ->
                            val path = entry.name
                            FileRow(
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
                                                        statusMessage = "该格式无法直接编辑，可以点「问 Vela」让它解析讲解"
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
                                            .onFailure { showError(it.message ?: "无法引用文件") }
                                        busy = false
                                    }
                                },
                                onOpenExternal = {
                                    runCatching { WorkspaceViewerProvider.open(context, WorkspacePaths.DEFAULT, path) }
                                        .onFailure { showError("手机上暂时没有能打开它的应用") }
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
                                            showDone("已移除「${entry.name}」")
                                        }.onFailure {
                                            showError(it.message ?: "移除失败")
                                        }
                                        busy = false
                                    }
                                },
                            )
                            if (index < files.lastIndex) {
                                VelaHairline(startIndent = 50.dp)
                            }
                        }
                    }
                }
            } else {
                // Text / Markdown inline editor: clean canvas, capsule actions, no boxed frames.
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = VelaFloatingNavBarBottomClearance),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !busy, role = Role.Button) { leave() }
                                .semantics { contentDescription = "返回文件列表" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("back", color = colors.textPrimary, modifier = Modifier.size(20.dp))
                        }
                        Text(
                            text = selected.orEmpty().substringAfterLast('/'),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        VelaCapsuleButton(
                            text = "保存",
                            onClick = {
                                scope.launch {
                                    busy = true
                                    runCatching { withContext(Dispatchers.IO) { workspace().save(selected!!, text, expected = saved) } }
                                        .onSuccess { saved = text; refresh++; showDone("已保存") }
                                        .onFailure { showError(it.message ?: "保存失败") }
                                    busy = false
                                }
                            },
                            enabled = !busy && text != saved,
                        )
                    }
                    Text(
                        text = if (text == saved) "已同步" else "有未保存的修改",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 48.dp, top = 2.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.surfaceCard)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            enabled = !busy,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = colors.textPrimary,
                                lineHeight = 23.sp,
                            ),
                            cursorBrush = SolidColor(colors.accentBlue),
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (text.isEmpty()) {
                            Text(
                                text = "开始写点什么…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VelaCapsuleButton(
                            text = "让 Vela 读这份笔记",
                            onClick = {
                                scope.launch {
                                    busy = true
                                    runCatching { controller.referenceFile(WorkspacePaths.DEFAULT, selected!!) }
                                        .onSuccess { onClose() }
                                        .onFailure { showError(it.message ?: "无法引用文件") }
                                    busy = false
                                }
                            },
                            enabled = !busy && text == saved,
                            primary = false,
                            modifier = Modifier.weight(1f),
                        )
                        VelaCapsuleButton(
                            text = "导出",
                            onClick = { exportText = text; exporter.launch(selected!!.substringAfterLast('/')) },
                            enabled = !busy,
                            primary = false,
                        )
                    }
                }
            }

            if (statusMessage.isNotBlank()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) colors.danger else colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp),
                )
            }
        }

        VelaFloatingToast(
            message = toast,
            onDismiss = { toast = null },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    if (create) {
        VelaFormSheet(
            title = "新建笔记",
            confirmLabel = "创建笔记",
            onDismiss = { create = false },
            onConfirm = {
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
                        showError(it.message ?: "创建失败")
                    }
                    busy = false
                }
            },
            confirmEnabled = newName.isNotBlank(),
        ) {
            VelaGroupedField(
                value = newName,
                onValueChange = { newName = it.take(100) },
                placeholder = "高数笔记.md",
                label = "文件名",
            )
        }
    }

    if (leaving) {
        VelaActionSheet(
            title = "还有修改没保存",
            message = "返回后，这次未保存的修改会丢失。",
            actions = listOf(
                VelaSheetAction(label = "放弃修改", destructive = true) {
                    selected = null
                    leaving = false
                },
            ),
            onDismiss = { leaving = false },
            cancelLabel = "继续编辑",
        )
    }
}

@Composable
private fun FileListSkeleton() {
    Column(modifier = Modifier.fillMaxWidth()) {
        repeat(5) { index ->
            if (index > 0) VelaHairline(startIndent = 50.dp)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VelaSkeletonBlock(modifier = Modifier.size(36.dp), shape = RoundedCornerShape(10.dp))
                VelaSkeletonBlock(modifier = Modifier.fillMaxWidth(0.42f).height(15.dp), shape = RoundedCornerShape(6.dp))
                Spacer(Modifier.weight(1f))
                VelaSkeletonBlock(modifier = Modifier.size(width = 40.dp, height = 12.dp), shape = RoundedCornerShape(6.dp))
                VelaSkeletonBlock(modifier = Modifier.size(20.dp), shape = CircleShape)
            }
        }
    }
}

@Composable
private fun FileRow(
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
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 62.dp)
                .clickable(enabled = !busy, onClick = onOpen)
                .padding(start = 4.dp, end = 0.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (entry.directory) {
                    AgentGlyph("folder", color = colors.textSecondary, modifier = Modifier.size(17.dp))
                } else {
                    Text(
                        text = ext.ifBlank { "FILE" },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!entry.directory) {
                Text(
                    text = formatReadableSize(entry.size),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy, role = Role.Button) { menu = true }
                    .semantics { contentDescription = "文件操作" },
                contentAlignment = Alignment.Center,
            ) {
                AgentGlyph("more", color = colors.textSecondary, modifier = Modifier.size(16.dp))
            }
        }
        VelaGlassPopover(
            expanded = menu,
            onDismissRequest = { menu = false },
            alignment = Alignment.TopEnd,
            minWidth = 180.dp,
        ) {
            VelaGlassPopoverItem(label = "问 Vela", onClick = { menu = false; onAskVela() })
            VelaGlassPopoverItem(label = "用其他应用打开", onClick = { menu = false; onOpenExternal() }, showDividerBelow = canRemove)
            if (canRemove) {
                VelaGlassPopoverItem(label = "移除文件", destructive = true, onClick = { menu = false; onRemove() })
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
