package com.dallovers.phoneagent.ui.v05

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.autonomy.AppAccessLevel
import com.dallovers.phoneagent.autonomy.AppAccessPolicyStore
import com.dallovers.phoneagent.autonomy.AppAccessSetResult
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaPillChoice
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.AppAccessCenter
import com.dallovers.phoneagent.v05.AppAccessFilter
import com.dallovers.phoneagent.v05.AppAccessRow
import com.dallovers.phoneagent.v05.AppAccessUiLogic
import com.dallovers.phoneagent.v05.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「应用权限中心」 v0.7: hairline list (no per-row boxes), gray search capsule, monochrome filter
 * pills, inline 4-level choice per app. WeChat stays locked to notify-only/forbidden and
 * payment/bank apps stay locked to forbidden via Member C's clamped [AppAccessPolicyStore].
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

    Column(modifier = modifier.fillMaxSize().background(colors.bgCanvas)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (loaded?.isSuccess == true) "已安装 ${stats.total}" else "应用权限",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            if (loaded?.isSuccess == true) {
                Text(
                    text = "可留意 ${stats.monitored} · 禁止 ${stats.forbidden}",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                )
            }
        }

        // Gray capsule search slot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .heightIn(min = 46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceElevated)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(17.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索应用",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it.take(30) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentBlue),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { query = "" }
                        .semantics { contentDescription = "清空搜索" },
                    contentAlignment = Alignment.Center,
                ) {
                    AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppAccessFilter.entries.forEach { option ->
                VelaPillChoice(
                    label = "${option.label} ${counts[option] ?: 0}",
                    selected = filter == option,
                    onClick = { filterName = option.name },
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
                    VelaCapsuleButton(text = "重新读取", onClick = { retryTick++ })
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
                        textAlign = TextAlign.Center,
                    )
                    VelaCapsuleButton(
                        text = "查看全部应用",
                        onClick = {
                            query = ""
                            filterName = AppAccessFilter.ALL.name
                        },
                        primary = false,
                    )
                }
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
            ) {
                if (flatMode) {
                    item(key = "flat-header") {
                        Text(
                            text = if (query.isNotBlank()) "找到 ${filtered.size} 个应用" else "${filter.label} · ${filtered.size} 个应用",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary,
                            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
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
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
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
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .clickable(role = Role.Button) { moreExpanded = !moreExpanded }
                                        .padding(horizontal = 4.dp)
                                        .semantics { contentDescription = if (moreExpanded) "收起更多已安装应用" else "展开更多已安装应用" },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "更多已安装应用",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = moreRows.size.toString(),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                        color = colors.textSecondary,
                                    )
                                    AgentGlyph(
                                        if (moreExpanded) "chevron_up" else "chevron_down",
                                        color = colors.textSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                VelaHairline(startIndent = 4.dp)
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
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        repeat(6) { index ->
            if (index > 0) VelaHairline(startIndent = 48.dp)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VelaSkeletonBlock(modifier = Modifier.size(40.dp), shape = RoundedCornerShape(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    VelaSkeletonBlock(modifier = Modifier.fillMaxWidth(0.46f).heightIn(min = 15.dp), shape = RoundedCornerShape(6.dp))
                    VelaSkeletonBlock(modifier = Modifier.fillMaxWidth(0.30f).heightIn(min = 12.dp), shape = RoundedCornerShape(6.dp))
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
            VelaCapsuleButton(text = actionLabel, onClick = onAction)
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
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 4.dp, vertical = 8.dp)
                .semantics {
                    contentDescription = "${row.label}，${AppAccessUiLogic.rowSubtitle(row)}，${if (expanded) "已展开权限选择" else "点按调整权限"}"
                },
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
        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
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
                        text = "涉及支付和银行资金安全，始终由你亲自操作。",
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
                        VelaPillChoice(
                            label = level.label,
                            selected = selected,
                            enabled = allowed && !selected,
                            locked = !allowed,
                            onClick = { if (allowed && !selected) onSelectLevel(level) },
                            modifier = Modifier.semantics {
                                contentDescription = when {
                                    !allowed -> "${level.label}，已锁定"
                                    selected -> "${level.label}，当前选择"
                                    else -> "设为${level.label}"
                                }
                            },
                        )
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
        VelaHairline(startIndent = 52.dp)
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
