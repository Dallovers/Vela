package com.dallovers.phoneagent.ui.drawer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.SessionStatus
import com.dallovers.phoneagent.TaskSession
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaBrandMark
import com.dallovers.phoneagent.ui.components.VelaGlassCircleButton
import com.dallovers.phoneagent.ui.components.VelaGlassPopover
import com.dallovers.phoneagent.ui.components.VelaGlassPopoverItem
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaHairline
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
    val filterActive = filter != 0 || folderFilter != null

    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 312.dp),
        drawerContainerColor = colors.bgCanvas,
        drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp)
                .padding(top = 14.dp, bottom = 12.dp),
        ) {
            // 1. Minimal brand header with floating glass circle controls
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VelaBrandMark(size = 24.dp)
                Text(
                    text = "Vela",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                VelaGlassCircleButton(
                    glyph = "search",
                    contentDescription = "搜索对话",
                    size = 40.dp,
                    tint = if (showSearchBar) colors.accentBlue else colors.textPrimary,
                    onClick = {
                        showSearchBar = !showSearchBar
                        if (!showSearchBar) onSearchChange("")
                    },
                )
                Box {
                    VelaGlassCircleButton(
                        glyph = "more",
                        contentDescription = "筛选与管理",
                        size = 40.dp,
                        tint = if (filterActive || managing) colors.accentBlue else colors.textPrimary,
                        onClick = { filterMenu = true },
                    )
                    VelaGlassPopover(
                        expanded = filterMenu,
                        onDismissRequest = { filterMenu = false },
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(0, 4),
                        minWidth = 190.dp,
                    ) {
                        VelaGlassPopoverItem(
                            label = "全部对话",
                            selected = filter == 0 && folderFilter == null,
                            onClick = { onFilterChange(0); onFolderFilterChange(null); filterMenu = false },
                            showDividerBelow = true,
                        )
                        VelaGlassPopoverItem(
                            label = "运行中",
                            selected = filter == 1,
                            onClick = { onFilterChange(1); filterMenu = false },
                        )
                        VelaGlassPopoverItem(
                            label = "待确认",
                            selected = filter == 2,
                            onClick = { onFilterChange(2); filterMenu = false },
                        )
                        VelaGlassPopoverItem(
                            label = "已归档",
                            selected = filter == 3,
                            onClick = { onFilterChange(3); filterMenu = false },
                            showDividerBelow = folders.isNotEmpty(),
                        )
                        folders.forEach { folder ->
                            VelaGlassPopoverItem(
                                label = "文件夹 · $folder",
                                selected = folderFilter == folder,
                                onClick = {
                                    onFolderFilterChange(if (folderFilter == folder) null else folder)
                                    filterMenu = false
                                },
                            )
                        }
                        VelaGlassPopoverItem(
                            label = if (managing) "退出批量管理" else "批量管理",
                            onClick = { filterMenu = false; onToggleManaging() },
                        )
                    }
                }
            }

            // 2. Monochrome capsule primary action
            VelaCapsuleButton(
                text = "开启新对话",
                glyph = "plus",
                onClick = onNewChat,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )

            if (showSearchBar) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceElevated,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 44.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(16.dp))
                        BasicTextField(
                            value = search,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            modifier = Modifier.weight(1f).focusRequester(searchFocusRequester),
                            cursorBrush = SolidColor(colors.accentBlue),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                            decorationBox = { inner ->
                                if (search.isEmpty()) {
                                    Text("搜索历史对话", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                                }
                                inner()
                            },
                        )
                        if (search.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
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

            if (filterActive) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = buildString {
                            if (filter == 1) append("运行中")
                            else if (filter == 2) append("待确认")
                            else if (filter == 3) append("已归档")
                            if (folderFilter != null) {
                                if (isNotEmpty()) append(" · ")
                                append(folderFilter.ifBlank { "未分类" })
                            }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "清除筛选",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) { onFilterChange(0); onFolderFilterChange(null) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                }
            }

            // 3. Clean time-grouped conversations: no borders, tabular time on the right
            if (listed.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (search.isNotBlank() || filterActive) "没有符合条件的对话" else "还没有对话",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    if (pinnedItems.isNotEmpty()) {
                        item(key = "hdr-pinned") { DrawerGroupHeader("置顶", pinnedItems.size) }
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
                        item(key = "hdr-today") { DrawerGroupHeader("今天", todayItems.size) }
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
                        item(key = "hdr-7days") { DrawerGroupHeader("近 7 天", last7DaysItems.size) }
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
                        item(key = "hdr-earlier") { DrawerGroupHeader("更早", earlierItems.size) }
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

            // Batch management bar (only in managing mode)
            if (managing) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "全选",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.accentBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) {
                                onSelectAll(listed.filter { it.status != SessionStatus.RUNNING }.map { it.id }.toSet())
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                    Text(
                        text = "删除（${selectedIds.size}）",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selectedIds.isEmpty()) colors.textSecondary.copy(alpha = 0.5f) else colors.danger,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = selectedIds.isNotEmpty(), role = Role.Button) { onDeleteSelected(selectedIds) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "结束管理",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onToggleManaging)
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                }
            }

            // 4. Bottom dock: round glass settings key + light/dark capsule + round tools key
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VelaGlassCircleButton(
                    glyph = "settings",
                    contentDescription = "设置",
                    onClick = onOpenSettings,
                    size = 46.dp,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceElevated,
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemeCapsuleHalf(
                            label = "浅色",
                            glyph = "sun",
                            selected = !isDarkTheme,
                            onClick = { if (isDarkTheme) onToggleTheme() },
                            modifier = Modifier.weight(1f),
                        )
                        ThemeCapsuleHalf(
                            label = "深色",
                            glyph = "moon",
                            selected = isDarkTheme,
                            onClick = { if (!isDarkTheme) onToggleTheme() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                VelaGlassCircleButton(
                    glyph = "grid",
                    contentDescription = "快捷工具",
                    onClick = onOpenAllFeatures,
                    size = 46.dp,
                )
            }
        }
    }
}

@Composable
private fun ThemeCapsuleHalf(
    label: String,
    glyph: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) colors.surfaceCard else Color.Transparent)
            .clickable(enabled = !selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        AgentGlyph(
            glyph,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun DrawerGroupHeader(title: String, count: Int) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = colors.textSecondary.copy(alpha = 0.7f),
        )
    }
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

    Box(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) colors.surfaceElevated else Color.Transparent)
                    .clickable(role = Role.Button, onClick = if (managing) onToggle else onOpen)
                    .padding(start = if (managing) 4.dp else 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (managing) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggle() },
                        enabled = session.status != SessionStatus.RUNNING,
                        modifier = Modifier.size(28.dp).semantics { contentDescription = "选择对话" },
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
                    if (session.question != null) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.warning)
                        )
                    } else if (session.status == SessionStatus.RUNNING) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.statusOnline)
                        )
                    }
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { menu = true }
                            .semantics { contentDescription = "对话操作" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("more", color = colors.textSecondary, modifier = Modifier.size(15.dp))
                    }
                }
            }
            VelaHairline(startIndent = 10.dp)
        }
        VelaGlassPopover(
            expanded = menu,
            onDismissRequest = { menu = false },
            alignment = Alignment.TopEnd,
            offset = IntOffset(0, 4),
            minWidth = 156.dp,
        ) {
            VelaGlassPopoverItem(
                label = if (session.pinned) "取消置顶" else "置顶",
                onClick = { menu = false; onPin() },
                showDividerBelow = true,
            )
            if (session.status != SessionStatus.RUNNING && session.question == null) {
                VelaGlassPopoverItem(
                    label = if (session.archived) "移出归档" else "归档",
                    onClick = { menu = false; onArchive() },
                )
            }
            if (session.status != SessionStatus.RUNNING) {
                VelaGlassPopoverItem(
                    label = "删除对话",
                    destructive = true,
                    onClick = { menu = false; onDelete() },
                )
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
