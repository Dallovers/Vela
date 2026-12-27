package com.dallovers.phoneagent.ui.drawer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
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
import com.dallovers.phoneagent.ui.components.VelaBrandMark
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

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
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    serviceAvailability: ServiceAvailability = if (state.connected) ServiceAvailability.READY else ServiceAvailability.DISABLED,
) {
    val colors = VelaThemeTokens.colors
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    var showSearchBar by remember { mutableStateOf(search.isNotBlank()) }
    var filterMenu by remember { mutableStateOf(false) }
    LaunchedEffect(showSearchBar) {
        if (showSearchBar) runCatching { searchFocusRequester.requestFocus() } else focusManager.clearFocus()
    }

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

    val (startOfToday, startOf7Days) = remember {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val today = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, -6)
        today to cal.timeInMillis
    }
    val pinnedItems = remember(listed) { listed.filter { it.pinned } }
    val todayItems = remember(listed, startOfToday) { listed.filter { !it.pinned && it.updatedAt >= startOfToday } }
    val last7DaysItems = remember(listed, startOfToday, startOf7Days) {
        listed.filter { !it.pinned && it.updatedAt < startOfToday && it.updatedAt >= startOf7Days }
    }
    val earlierItems = remember(listed, startOf7Days) { listed.filter { !it.pinned && it.updatedAt < startOf7Days } }

    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 312.dp),
        drawerContainerColor = colors.surfaceCard,
        drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Minimal Brand Header: Vela mark + title + Search & Filter/Manage icons
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VelaBrandMark(size = 26.dp)
                Text(
                    text = "Vela",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            showSearchBar = !showSearchBar
                            if (!showSearchBar) onSearchChange("")
                        }
                        .semantics { contentDescription = "搜索对话" },
                    contentAlignment = Alignment.Center,
                ) {
                    AgentGlyph("search", color = if (showSearchBar) colors.mintPulse else colors.textSecondary, modifier = Modifier.size(19.dp))
                }
                Box {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { filterMenu = true }
                            .semantics { contentDescription = "筛选与管理" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("more", color = if (filter != 0 || folderFilter != null || managing) colors.mintPulse else colors.textSecondary, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                        DropdownMenuItem(text = { Text("全部对话" + if (filter == 0 && folderFilter == null) " ✓" else "") }, onClick = { onFilterChange(0); onFolderFilterChange(null); filterMenu = false })
                        DropdownMenuItem(text = { Text("运行中" + if (filter == 1) " ✓" else "") }, onClick = { onFilterChange(1); filterMenu = false })
                        DropdownMenuItem(text = { Text("待确认" + if (filter == 2) " ✓" else "") }, onClick = { onFilterChange(2); filterMenu = false })
                        DropdownMenuItem(text = { Text("已归档" + if (filter == 3) " ✓" else "") }, onClick = { onFilterChange(3); filterMenu = false })
                        if (folders.isNotEmpty()) {
                            HorizontalDivider()
                            folders.forEach { folder ->
                                DropdownMenuItem(
                                    text = { Text("文件夹：$folder" + if (folderFilter == folder) " ✓" else "") },
                                    onClick = { onFolderFilterChange(if (folderFilter == folder) null else folder); filterMenu = false },
                                )
                            }
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(if (managing) "退出批量管理" else "批量管理") },
                            onClick = { filterMenu = false; onToggleManaging() },
                        )
                    }
                }
            }

            // 2. Prominent Full-Width "+ 开启新对话" Button (matches flagship reference)
            val newChatBg = colors.userBubble
            val newChatFg = colors.onUserBubble
            Surface(
                onClick = onNewChat,
                shape = RoundedCornerShape(14.dp),
                color = newChatBg,
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    AgentGlyph("plus", color = newChatFg, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "开启新对话",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = newChatFg,
                    )
                }
            }

            // Optional expandable search capsule (only shown when user taps search icon)
            if (showSearchBar) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceElevated,
                    border = if (colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(16.dp))
                        BasicTextField(
                            value = search,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            modifier = Modifier.weight(1f).focusRequester(searchFocusRequester),
                            cursorBrush = SolidColor(colors.brandPrimary),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                            decorationBox = { inner ->
                                if (search.isEmpty()) {
                                    Text("搜索历史对话…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                                }
                                inner()
                            },
                        )
                        if (search.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onSearchChange("") }
                                    .semantics { contentDescription = "清空搜索" },
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
            }

            // Active filter chip indicator (only shown when non-default filter is active)
            if (filter != 0 || folderFilter != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val label = buildString {
                        if (filter == 1) append("运行中")
                        else if (filter == 2) append("待确认")
                        else if (filter == 3) append("已归档")
                        if (folderFilter != null) {
                            if (isNotEmpty()) append(" · ")
                            append(folderFilter.ifBlank { "未分类" })
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.mintContainer,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onMintContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = { onFilterChange(0); onFolderFilterChange(null) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("清除筛选", style = MaterialTheme.typography.labelSmall) }
                }
            }

            // 3. Clean Time-Grouped Conversation List (置顶 / 今天 / 近 7 天 / 更早)
            if (listed.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("还没有对话记录", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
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
                                timeText = formatDrawerTime(session.updatedAt, startOfToday),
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
                                timeText = formatDrawerTime(session.updatedAt, startOfToday),
                                onOpen = { onOpenSession(session.id) },
                                onToggle = { onToggleSelect(session.id) },
                                onPin = { onPinSession(session) },
                                onArchive = { onArchiveSession(session) },
                                onDelete = { onDeleteSession(session) },
                            )
                        }
                    }
                    if (last7DaysItems.isNotEmpty()) {
                        item(key = "hdr-7days") { DrawerGroupHeader("近 7 天") }
                        items(last7DaysItems, key = { it.id }) { session ->
                            DrawerSessionRow(
                                session = session,
                                selected = session.id == state.selectedSessionId,
                                managing = managing,
                                checked = session.id in selectedIds,
                                timeText = formatDrawerTime(session.updatedAt, startOfToday),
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
                                timeText = formatDrawerTime(session.updatedAt, startOfToday),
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onSelectAll(listed.filter { it.status != SessionStatus.RUNNING }.map { it.id }.toSet()) }) {
                        Text("全选")
                    }
                    TextButton(onClick = onToggleManaging) { Text("完成") }
                    TextButton(onClick = { onDeleteSelected(selectedIds) }, enabled = selectedIds.isNotEmpty()) {
                        Text("删除（${selectedIds.size}）", color = colors.danger)
                    }
                }
            }

            // 4. Fixed 3-Key Solid Utility Dock (快捷工具 / 外观主题 / 设置)
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceElevated,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DrawerBottomAction(
                        glyph = "grid",
                        label = "快捷工具",
                        onClick = onOpenAllFeatures,
                        modifier = Modifier.weight(1f),
                    )
                    DrawerBottomAction(
                        glyph = if (isDarkTheme) "sun" else "moon",
                        label = if (isDarkTheme) "浅色" else "深色",
                        onClick = onToggleTheme,
                        modifier = Modifier.weight(1f),
                    )
                    DrawerBottomAction(
                        glyph = "settings",
                        label = "设置",
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerBottomAction(
    glyph: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AgentGlyph(glyph, color = colors.textSecondary, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun DrawerGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = VelaThemeTokens.colors.textSecondary,
        modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 4.dp),
    )
}

@Composable
private fun DrawerSessionRow(
    session: TaskSession,
    selected: Boolean,
    managing: Boolean,
    checked: Boolean,
    timeText: String,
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
        border = if (selected) BorderStroke(1.dp, colors.outlineSubtle) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = if (managing) onToggle else onOpen)
                .padding(start = if (managing) 4.dp else 10.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!managing && selected) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.mintPulse),
                )
            }
            if (managing) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { onToggle() },
                    enabled = session.status != SessionStatus.RUNNING,
                    modifier = Modifier.size(24.dp).semantics { contentDescription = "选择对话" },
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
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
                if (session.status == SessionStatus.RUNNING || session.question != null) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (session.question != null) colors.warning else colors.mintPulse)
                    )
                }
                Box {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { menu = true }
                            .semantics { contentDescription = "对话操作" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("more", color = if (selected) colors.textPrimary else colors.textSecondary, modifier = Modifier.size(15.dp))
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

private fun formatDrawerTime(updatedAt: Long, startOfToday: Long): String {
    if (updatedAt <= 0L) return ""
    return if (updatedAt >= startOfToday) {
        SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(updatedAt))
    } else {
        SimpleDateFormat("E", Locale.CHINA).format(Date(updatedAt))
    }
}
