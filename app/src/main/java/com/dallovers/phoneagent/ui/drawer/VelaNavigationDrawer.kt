package com.dallovers.phoneagent.ui.drawer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.SessionStatus
import com.dallovers.phoneagent.TaskSession
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.util.Calendar

@Composable
internal fun VelaNavigationDrawerSheet(
    state: AgentState,
    secondaryStatus: SecondaryDisplayStatus,
    search: String,
    onSearchChange: (String) -> Unit,
    filter: Int,
    onFilterChange: (Int) -> Unit,
    folderFilter: String?,
    onFolderFilterChange: (String?) -> Unit,
    managing: Boolean,
    onToggleManaging: () -> Unit,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onSelectAll: (Set<String>) -> Unit,
    onDeleteSelected: (Set<String>) -> Unit,
    onNewChat: () -> Unit,
    onOpenSession: (String) -> Unit,
    onPinSession: (TaskSession) -> Unit,
    onArchiveSession: (TaskSession) -> Unit,
    onDeleteSession: (TaskSession) -> Unit,
    onOpenControl: () -> Unit,
    onOpenAllFeatures: () -> Unit,
    onOpenSettings: () -> Unit,
    serviceAvailability: ServiceAvailability = if (state.connected) ServiceAvailability.READY else ServiceAvailability.DISABLED,
) {
    val colors = VelaThemeTokens.colors
    var folderMenu by remember { mutableStateOf(false) }
    var actionMenu by remember { mutableStateOf(false) }

    val folders = remember(state.sessions) {
        state.sessions.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val listed = remember(state.sessions, folderFilter, search, filter) {
        state.sessions
            .sortedWith(compareByDescending<TaskSession> { it.pinned }.thenByDescending { it.updatedAt })
            .filter {
                (folderFilter == null || it.folder == folderFilter) &&
                    (search.isBlank() || it.title.contains(search, true) || it.goal.contains(search, true) || it.messages.any { m -> m.text.contains(search, true) }) &&
                    (if (filter == 3) it.archived else !it.archived && (filter == 0 || filter == 1 && it.status == SessionStatus.RUNNING || filter == 2 && it.question != null))
            }
    }

    val startOfToday = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val pinnedItems = remember(listed) { listed.filter { it.pinned } }
    val todayItems = remember(listed, startOfToday) { listed.filter { !it.pinned && it.updatedAt >= startOfToday } }
    val earlierItems = remember(listed, startOfToday) { listed.filter { !it.pinned && it.updatedAt < startOfToday } }

    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 316.dp),
        drawerContainerColor = colors.surfaceCard,
        drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. DSH-style compact top brand row + compact New Chat pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.brandPrimary,
                    modifier = Modifier.size(30.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(colors.mintPulse)
                        )
                    }
                }
                Text(
                    text = "Vela",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = onNewChat,
                    shape = RoundedCornerShape(999.dp),
                    color = colors.brandPrimary,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AgentGlyph("new", color = colors.onBrandPrimary, modifier = Modifier.size(16.dp))
                        Text(
                            text = "新对话",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onBrandPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // 2. Slim filled search capsule (no heavy OutlinedTextField box)
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.outlineSubtle),
                modifier = Modifier.fillMaxWidth().height(42.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(17.dp))
                    BasicTextField(
                        value = search,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        cursorBrush = SolidColor(colors.brandPrimary),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                        decorationBox = { inner ->
                            if (search.isEmpty()) {
                                Text("搜索对话", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                            }
                            inner()
                        },
                    )
                    if (search.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { onSearchChange("") },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }

            // 3. Single compact folder dropdown + batch manage menu (replaces entire 2nd row of chips)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { folderMenu = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AgentGlyph("chat", color = colors.textSecondary, modifier = Modifier.size(16.dp))
                        Text(
                            text = when (folderFilter) {
                                null -> "全部对话"
                                "" -> "未分类"
                                else -> folderFilter
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                        )
                        AgentGlyph("chevron_down", color = colors.textSecondary, modifier = Modifier.size(15.dp))
                    }
                    DropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                        DropdownMenuItem(text = { Text("全部对话") }, onClick = { onFolderFilterChange(null); folderMenu = false })
                        DropdownMenuItem(text = { Text("未分类") }, onClick = { onFolderFilterChange(""); folderMenu = false })
                        folders.forEach { folder ->
                            DropdownMenuItem(text = { Text(folder) }, onClick = { onFolderFilterChange(folder); folderMenu = false })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (managing) {
                    TextButton(onClick = onToggleManaging, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Text("完成", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable { actionMenu = true }
                                .semantics { contentDescription = "列表管理" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("more", color = colors.textSecondary, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = actionMenu, onDismissRequest = { actionMenu = false }) {
                            DropdownMenuItem(text = { Text("批量管理") }, onClick = { actionMenu = false; onToggleManaging() })
                        }
                    }
                }
            }

            // 4. Single clean row of borderless status pills (DSH style)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("全部", "运行中", "待确认", "已归档").forEachIndexed { index, label ->
                    val active = filter == index
                    Surface(
                        onClick = { onFilterChange(index) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) colors.textPrimary else colors.surfaceElevated,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) colors.surfaceCard else colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // 5. Clean time-grouped conversation list
            if (listed.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("没有找到对话", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (pinnedItems.isNotEmpty()) {
                        item(key = "hdr-pinned") { DrawerGroupHeader("置顶") }
                        items(pinnedItems, key = { it.id }) { session ->
                            DrawerSessionRow(
                                session = session,
                                selected = session.id == state.selectedSessionId,
                                managing = managing,
                                checked = session.id in selectedIds,
                                onOpen = { onOpenSession(session.id) },
                                onToggle = { onToggleSelect(session.id) },
                                onPin = { onPinSession(session) },
                                onArchive = { onArchiveSession(session) },
                                onDelete = { onDeleteSession(session) },
                            )
                        }
                    }
                    if (todayItems.isNotEmpty()) {
                        item(key = "hdr-today") { DrawerGroupHeader("今天") }
                        items(todayItems, key = { it.id }) { session ->
                            DrawerSessionRow(
                                session = session,
                                selected = session.id == state.selectedSessionId,
                                managing = managing,
                                checked = session.id in selectedIds,
                                onOpen = { onOpenSession(session.id) },
                                onToggle = { onToggleSelect(session.id) },
                                onPin = { onPinSession(session) },
                                onArchive = { onArchiveSession(session) },
                                onDelete = { onDeleteSession(session) },
                            )
                        }
                    }
                    if (earlierItems.isNotEmpty()) {
                        item(key = "hdr-earlier") { DrawerGroupHeader("更早") }
                        items(earlierItems, key = { it.id }) { session ->
                            DrawerSessionRow(
                                session = session,
                                selected = session.id == state.selectedSessionId,
                                managing = managing,
                                checked = session.id in selectedIds,
                                onOpen = { onOpenSession(session.id) },
                                onToggle = { onToggleSelect(session.id) },
                                onPin = { onPinSession(session) },
                                onArchive = { onArchiveSession(session) },
                                onDelete = { onDeleteSession(session) },
                            )
                        }
                    }
                }
            }

            // Batch management bar when active
            if (managing) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { onSelectAll(listed.filter { it.status != SessionStatus.RUNNING }.map { it.id }.toSet()) }) {
                        Text("全选")
                    }
                    TextButton(onClick = { onDeleteSelected(selectedIds) }, enabled = selectedIds.isNotEmpty()) {
                        Text("删除（${selectedIds.size}）", color = colors.danger)
                    }
                }
            }

            // 6. DSH-style bottom device status dock + quick grid + settings gear
            HorizontalDivider(color = colors.outlineSubtle)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Local device status pill
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenControl)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceElevated,
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AgentGlyph("phone", color = colors.brandPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("本机", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            val active = state.connected || secondaryStatus.available
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (active) colors.mintPulse else colors.warning)
                            )
                            Text(
                                text = when {
                                    secondaryStatus.available -> "副屏就绪"
                                    state.running -> "运行中"
                                    serviceAvailability == ServiceAvailability.READY -> "已连接"
                                    serviceAvailability == ServiceAvailability.STARTING -> "正在连接"
                                    else -> "已关闭"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Quick features grid icon -> opens full All Features page
                Surface(
                    onClick = onOpenAllFeatures,
                    shape = CircleShape,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.size(40.dp).semantics { contentDescription = "全部功能" },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AgentGlyph("grid", color = colors.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }

                // Settings gear icon -> opens full Settings hub page
                Surface(
                    onClick = onOpenSettings,
                    shape = CircleShape,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.size(40.dp).semantics { contentDescription = "设置" },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AgentGlyph("settings", color = colors.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = VelaThemeTokens.colors.textSecondary,
        modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun DrawerSessionRow(
    session: TaskSession,
    selected: Boolean,
    managing: Boolean,
    checked: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    var menu by remember(session.id) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.surfaceElevated else Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = if (managing) onToggle else onOpen)
                .padding(start = if (managing) 4.dp else 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (managing) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { onToggle() },
                    enabled = session.status != SessionStatus.RUNNING,
                    modifier = Modifier.size(24.dp).semantics { contentDescription = "选择对话" },
                )
            } else if (session.status == SessionStatus.RUNNING || session.question != null) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (session.question != null) colors.warning else colors.mintPulse)
                )
            }
            Text(
                text = session.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!managing) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable { menu = true }
                            .semantics { contentDescription = "对话操作" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("more", color = colors.textSecondary.copy(alpha = if (selected) 0.9f else 0.45f), modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(if (session.pinned) "取消置顶" else "置顶") }, onClick = { menu = false; onPin() })
                        DropdownMenuItem(
                            text = { Text(if (session.archived) "移出归档" else "归档") },
                            enabled = session.status != SessionStatus.RUNNING && session.question == null,
                            onClick = { menu = false; onArchive() },
                        )
                        DropdownMenuItem(
                            text = { Text("删除", color = colors.danger) },
                            enabled = session.status != SessionStatus.RUNNING,
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
}
