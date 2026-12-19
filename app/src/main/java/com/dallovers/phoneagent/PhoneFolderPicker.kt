package com.dallovers.phoneagent

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneFolderPicker(
    controller: AgentController,
    onDismiss: () -> Unit,
    onChosen: () -> Unit,
) {
    val context = LocalContext.current
    val colors = VelaThemeTokens.colors
    val storage = remember { PhoneStorage(context) }
    var granted by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var volume by rememberSaveable { mutableStateOf<String?>(null) }
    var volumeLabel by rememberSaveable { mutableStateOf("手机内部存储") }
    var path by rememberSaveable { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var shortcuts by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        granted = Environment.isExternalStorageManager()
        if (!granted) error = "尚未获得“所有文件访问权限”，请开启后再选择文件夹"
    }

    // Auto-select primary phone storage so users immediately see their familiar folders (Documents, Download, Pictures...)
    LaunchedEffect(granted) {
        if (granted && volume == null) {
            runCatching { withContext(Dispatchers.IO) { storage.volumes() } }.onSuccess { vols ->
                val primary = vols.firstOrNull { it.id == "primary" } ?: vols.firstOrNull()
                if (primary != null) {
                    volume = primary.id
                    volumeLabel = if (primary.id == "primary") "手机内部存储" else primary.name
                }
            }
        }
    }

    // Discover real quick-access folders on the phone
    LaunchedEffect(granted, volume) {
        val id = volume ?: return@LaunchedEffect
        if (!granted) return@LaunchedEffect
        shortcuts = withContext(Dispatchers.IO) {
            val candidates = listOf(
                "文档" to "Documents",
                "下载" to "Download",
                "图片" to "Pictures",
                "微信下载" to "Download/WeiXin",
            )
            candidates.filter { (_, rel) ->
                runCatching { storage.root(PhoneFolder(id, rel)).isDirectory }.getOrDefault(false)
            }
        }
    }

    LaunchedEffect(granted, volume, path) {
        entries = emptyList()
        ready = false
        if (granted) {
            error = ""
            val id = volume
            runCatching {
                withContext(Dispatchers.IO) {
                    if (id == null) {
                        storage.volumes().map { it.id to if (it.id == "primary") "手机内部存储" else it.name }
                    } else {
                        val root = storage.root(PhoneFolder(id, path))
                        WorkspaceFiles(root, path).entries("")
                            .filter { it.directory && !it.name.startsWith(".") && it.name != "Android" }
                            .map { it.name to it.name }
                    }
                }
            }.onSuccess {
                entries = it
                ready = true
            }.onFailure {
                error = it.message ?: "无法读取这个文件夹"
            }
        }
    }

    val currentFolderTitle = path.substringAfterLast('/').ifBlank { volumeLabel }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceCard,
        modifier = Modifier.fillMaxHeight(0.86f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Clear identity header so users immediately recognize their own phone storage
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = colors.mintContainer,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AgentGlyph("phone", color = colors.mintPulse, modifier = Modifier.size(19.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("我的手机文件夹", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                    Text(
                        text = "你手机本地的真实存储目录，选好后可让 Vela 读取其中的资料",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            if (!granted) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.bgCanvas,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("需要先开启手机文件访问权限", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "授权后，你可以直接浏览手机里的“文档”“下载”“微信文件”等目录，不必手动复制文件。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Button(
                            onClick = {
                                runCatching {
                                    settingsLauncher.launch(
                                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                                    )
                                }.onFailure {
                                    runCatching { settingsLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                        .onFailure { error = "请在系统设置中搜索“所有文件访问权限”，允许 Vela 后重试" }
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("前往系统设置开启") }
                    }
                }
                Spacer(Modifier.weight(1f))
            } else {
                // Quick shortcuts to familiar phone folders
                if (shortcuts.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            onClick = { path = "" },
                            shape = RoundedCornerShape(999.dp),
                            color = if (path.isEmpty()) colors.brandPrimary else colors.surfaceElevated,
                        ) {
                            Text(
                                text = "全部目录",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (path.isEmpty()) colors.onBrandPrimary else colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        shortcuts.forEach { (label, rel) ->
                            val selected = path == rel
                            Surface(
                                onClick = { path = rel },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) colors.mintContainer else colors.surfaceElevated,
                                border = if (selected) BorderStroke(1.dp, colors.mintPulse) else null,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) colors.onMintContainer else colors.textPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                // Breadcrumb path bar
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.bgCanvas,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (path.isNotEmpty()) {
                            Surface(
                                onClick = { path = path.substringBeforeLast('/', "") },
                                shape = CircleShape,
                                color = colors.surfaceElevated,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    AgentGlyph("back", color = colors.textPrimary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Text(
                            text = buildString {
                                append(volumeLabel)
                                if (path.isNotEmpty()) {
                                    append(" › ")
                                    append(path.replace("/", " › "))
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Folder list
                if (!ready && error.isEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries, key = { it.first }) { (id, name) ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.bgCanvas,
                            border = BorderStroke(1.dp, colors.outlineSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    ready = false
                                    entries = emptyList()
                                    if (volume == null) {
                                        volume = id
                                        volumeLabel = name
                                    } else {
                                        path = childPath(path, id)
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.brandPrimary.copy(alpha = if (colors.isDark) 0.2f else 0.1f),
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AgentGlyph("folder", color = colors.brandPrimary, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = friendlyFolderName(name),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (friendlyFolderName(name) != name) {
                                        Text(name, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                    }
                                }
                                Text("›", style = MaterialTheme.typography.titleLarge, color = colors.textSecondary)
                            }
                        }
                    }
                    if (ready && entries.isEmpty()) {
                        item(key = "empty") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.bgCanvas,
                                border = BorderStroke(1.dp, colors.outlineSubtle),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "这个目录里没有更深层的子文件夹了，可以直接点下方按钮打开这里的文件。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                }

                // Bottom action bar
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(0.4f).height(48.dp),
                    ) { Text("取消") }
                    Button(
                        enabled = ready && volume != null,
                        onClick = {
                            runCatching { controller.openPhoneFolder(PhoneFolder(checkNotNull(volume), path)) }
                                .onSuccess { onChosen() }
                                .onFailure { error = it.message ?: "打开失败" }
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.mintPulse,
                            contentColor = colors.onMintPulse,
                        ),
                        modifier = Modifier.weight(0.6f).height(48.dp),
                    ) {
                        Text(
                            text = "打开「${friendlyFolderName(currentFolderTitle).take(10)}」",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

internal fun friendlyFolderName(raw: String): String = when (raw) {
    "Documents" -> "文档"
    "Download" -> "下载"
    "Pictures" -> "图片"
    "DCIM" -> "相册"
    "Music" -> "音乐"
    "Movies" -> "视频"
    "WeiXin" -> "微信文件"
    else -> raw
}
