package com.dallovers.phoneagent.ui.v05

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.autonomy.AppAccessLevel
import com.dallovers.phoneagent.autonomy.AppAccessPolicyStore
import com.dallovers.phoneagent.autonomy.AppAccessSetResult
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.AppAccessCenter
import com.dallovers.phoneagent.v05.AppAccessFilter
import com.dallovers.phoneagent.v05.AppAccessRow
import com.dallovers.phoneagent.v05.AppAccessUiLogic
import com.dallovers.phoneagent.v05.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「应用权限中心」: one clean two-layer list of installed apps (common apps on top, everything
 * else folded below) with a 4-level per-app access choice, tier filter chips and full search.
 * Every level write goes through Member C's clamped [AppAccessPolicyStore].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationAppsScreen(
    store: ProactiveStore,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val app = context.applicationContext as? AgentApplication
    val accessStore: AppAccessPolicyStore = remember(context) { AppAccessCenter.store(context) }
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(AppAccessFilter.ALL.name) }
    val filter = remember(filterName) { runCatching { AppAccessFilter.valueOf(filterName) }.getOrDefault(AppAccessFilter.ALL) }
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    var expandedPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var inlineMessage by remember { mutableStateOf<Pair<String, String>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var retryTick by remember { mutableIntStateOf(0) }

    val loaded by produceState<Result<List<InstalledApp>>?>(initialValue = null, retryTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val profile = app?.ownerMemoryStore?.profile?.value
                AppAccessCenter.ensureLegacyMigrated(
                    context = context,
                    store = accessStore,
                    whitelist = store.state.value.whitelist,
                    appRules = profile?.appRules.orEmpty(),
                    approvalMode = profile?.approvalMode,
                )
                AppAccessCenter.installedApps(context)
            }
        }
    }
    val installed = loaded?.getOrNull().orEmpty()
    val rows = remember(loaded, revision) {
        AppAccessUiLogic.buildRows(installed, accessStore.snapshot())
    }
    val counts = remember(rows) { AppAccessUiLogic.countByFilter(rows) }
    val stats = remember(rows) { AppAccessUiLogic.stats(rows) }
    val commonRows = remember(rows) { AppAccessUiLogic.commonRows(rows) }
    val moreRows = remember(rows) { AppAccessUiLogic.moreRows(rows) }
    val flatMode = query.isNotBlank() || filter != AppAccessFilter.ALL
    val filtered = remember(rows, query, filter) { AppAccessUiLogic.filterRows(rows, query, filter) }

    fun applyLevel(row: AppAccessRow, level: AppAccessLevel) {
        val result = accessStore.setLevel(row.packageName, level, row.label)
        com.dallovers.phoneagent.GlobalAutonomyRuntime.install(context)
        revision++
        expandedPackage = null
        when (result) {
            is AppAccessSetResult.Accepted -> {
                // WeChat's "forbidden" write is clamped=true by design; the saved level itself is clear,
                // and the store's clamped copy talks about notify-only, so don't show a contradictory line.
                inlineMessage = if (result.clamped && !(row.isWeChat && level == AppAccessLevel.FORBIDDEN)) {
                    row.packageName to result.message
                } else {
                    null
                }
            }
            is AppAccessSetResult.Rejected -> {
                inlineMessage = row.packageName to result.reason
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Text(
            text = if (loaded?.isSuccess == true) {
                "已安装 ${stats.total} 个应用 · 可留意 ${stats.monitored} 个 · 禁止 ${stats.forbidden} 个"
            } else {
                "给每个应用单独定权限；微信和支付类会默认保护。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = VelaSpacing.lg, vertical = 6.dp),
        )
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(30) },
            placeholder = { Text("搜应用名，比如「学习通」") },
            leadingIcon = { AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) { query = "" }
                            .semantics { contentDescription = "清空搜索" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VelaSpacing.lg),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = VelaSpacing.lg, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppAccessFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filterName = option.name },
                    label = { Text("${option.label} ${counts[option] ?: 0}") },
                )
            }
        }

        val loadResult = loaded
        when {
            loadResult == null -> AppListSkeleton()
            loadResult.isFailure -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("没能读到应用列表", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        text = "系统暂时没给出应用列表，再试一次看看。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Button(onClick = { retryTick++ }, shape = RoundedCornerShape(999.dp)) { Text("重新读取") }
                }
            }
            rows.isEmpty() -> EmptyAccessState(
                title = "手机里没找到可以管理的应用",
                actionLabel = "重新读取",
                onAction = { retryTick++ },
            )
            flatMode && filtered.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (query.isNotBlank()) "没找到和「${query.take(12)}」有关的应用" else "还没有设为「${filter.label}」的应用",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    TextButton(onClick = {
                        query = ""
                        filterName = AppAccessFilter.ALL.name
                    }) { Text("查看全部应用") }
                }
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = VelaSpacing.lg, end = VelaSpacing.lg, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (flatMode) {
                    item(key = "flat-header") {
                        Text(
                            text = if (query.isNotBlank()) "找到 ${filtered.size} 个应用" else "${filter.label} · ${filtered.size} 个应用",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
                        )
                    }
                    items(filtered, key = { it.packageName }) { row ->
                        AppAccessItem(
                            row = row,
                            expanded = expandedPackage == row.packageName,
                            message = inlineMessage?.takeIf { it.first == row.packageName }?.second,
                            onToggle = {
                                expandedPackage = if (expandedPackage == row.packageName) null else row.packageName
                            },
                            onSelectLevel = { level -> applyLevel(row, level) },
                        )
                    }
                } else {
                    if (commonRows.isNotEmpty()) {
                        item(key = "common-header") {
                            Text(
                                text = "常用应用",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                            )
                        }
                        items(commonRows, key = { "common-${it.packageName}" }) { row ->
                            AppAccessItem(
                                row = row,
                                expanded = expandedPackage == row.packageName,
                                message = inlineMessage?.takeIf { it.first == row.packageName }?.second,
                                onToggle = {
                                    expandedPackage = if (expandedPackage == row.packageName) null else row.packageName
                                },
                                onSelectLevel = { level -> applyLevel(row, level) },
                            )
                        }
                    }
                    if (moreRows.isNotEmpty()) {
                        item(key = "more-fold") {
                            Surface(
                                onClick = { moreExpanded = !moreExpanded },
                                shape = RoundedCornerShape(14.dp),
                                color = Color.Transparent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                                    .semantics { contentDescription = if (moreExpanded) "收起更多已安装应用" else "展开更多已安装应用" },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "更多已安装应用（共 ${moreRows.size} 个）",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    AgentGlyph(
                                        if (moreExpanded) "chevron_up" else "chevron_down",
                                        color = colors.textSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (moreExpanded) {
                            items(moreRows, key = { "more-${it.packageName}" }) { row ->
                                AppAccessItem(
                                    row = row,
                                    expanded = expandedPackage == row.packageName,
                                    message = inlineMessage?.takeIf { it.first == row.packageName }?.second,
                                    onToggle = {
                                        expandedPackage = if (expandedPackage == row.packageName) null else row.packageName
                                    },
                                    onSelectLevel = { level -> applyLevel(row, level) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppListSkeleton() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = VelaSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(6) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = VelaThemeTokens.colors.surfaceCard,
                border = BorderStroke(1.dp, VelaThemeTokens.colors.outlineSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VelaSkeletonBlock(modifier = Modifier.size(40.dp), shape = RoundedCornerShape(10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        VelaSkeletonBlock(modifier = Modifier.fillMaxWidth(0.46f).height(15.dp), shape = RoundedCornerShape(6.dp))
                        VelaSkeletonBlock(modifier = Modifier.fillMaxWidth(0.30f).height(12.dp), shape = RoundedCornerShape(6.dp))
                    }
                    VelaSkeletonBlock(modifier = Modifier.size(18.dp), shape = RoundedCornerShape(999.dp))
                }
            }
        }
    }
}

@Composable
private fun EmptyAccessState(title: String, actionLabel: String, onAction: () -> Unit) {
    val colors = VelaThemeTokens.colors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Button(onClick = onAction, shape = RoundedCornerShape(999.dp)) { Text(actionLabel) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppAccessItem(
    row: AppAccessRow,
    expanded: Boolean,
    message: String?,
    onToggle: () -> Unit,
    onSelectLevel: (AppAccessLevel) -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val selectable = remember(row) { AppAccessUiLogic.selectableLevels(row).toSet() }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Surface(
                onClick = onToggle,
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "${row.label}，${AppAccessUiLogic.rowSubtitle(row)}，${if (expanded) "已展开权限选择" else "点按调整权限"}"
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppIcon(row.packageName, row.label)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = row.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = AppAccessUiLogic.rowSubtitle(row),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                    AgentGlyph(
                        if (expanded) "chevron_up" else "chevron_down",
                        color = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (expanded) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (row.isWeChat) {
                        Text(
                            text = "为保护账号安全，Vela 不会自动操作微信，仅支持监听消息或使用微信官方助手。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    } else if (row.isProtected) {
                        Text(
                            text = "涉及支付和银行资金安全，始终由你亲自操作，Vela 不会自动操作。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppAccessLevel.entries.forEach { level ->
                            val allowed = level in selectable
                            val selected = row.level == level
                            val container = when {
                                selected -> colors.mintContainer
                                allowed -> colors.surfaceElevated
                                else -> colors.bgCanvas
                            }
                            val content = when {
                                selected -> colors.onMintContainer
                                allowed -> colors.textPrimary
                                else -> colors.textSecondary.copy(alpha = 0.6f)
                            }
                            Surface(
                                onClick = { if (allowed && !selected) onSelectLevel(level) },
                                enabled = allowed && !selected,
                                shape = RoundedCornerShape(10.dp),
                                color = container,
                                border = if (selected) BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.45f)) else BorderStroke(1.dp, colors.outlineSubtle),
                                modifier = Modifier.heightIn(min = 44.dp).semantics {
                                    contentDescription = when {
                                        !allowed -> "${level.label}，已锁定"
                                        selected -> "${level.label}，当前选择"
                                        else -> "设为${level.label}"
                                    }
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (!allowed) {
                                        AgentGlyph("lock", color = content, modifier = Modifier.size(12.dp))
                                    }
                                    Text(
                                        text = level.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = content,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = AppAccessUiLogic.levelSummary(row.level),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    message?.let {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.warningContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String, label: String) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName)
                    .let { it.toSquareBitmap(96) }
                    .asImageBitmap()
            }.getOrNull()
        }
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
        )
    } else {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = colors.surfaceElevated,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label.take(1),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

private fun Drawable.toSquareBitmap(size: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, size, size)
    draw(canvas)
    return bitmap
}
