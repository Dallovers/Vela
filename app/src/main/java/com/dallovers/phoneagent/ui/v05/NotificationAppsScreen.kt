package com.dallovers.phoneagent.ui.v05

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.AppFilter
import com.dallovers.phoneagent.v05.InstalledApp
import com.dallovers.phoneagent.v05.InstalledAppsRepository
import com.dallovers.phoneagent.v05.V05UiLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「全应用通知管理」: lists installed third-party apps with their real Chinese names, a search
 * box, and a single allow/block switch per app. No manual package-name typing anywhere.
 */
@Composable
fun NotificationAppsScreen(
    store: ProactiveStore,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val snapshot by store.state.collectAsStateWithLifecycle()
    val adShield = remember(context) { (context.applicationContext as? AgentApplication)?.adBlockShield }
    val shieldState = adShield?.state?.collectAsStateWithLifecycle()?.value
    val mutedPackages = remember(shieldState?.mutedApps) { shieldState?.mutedPackages().orEmpty() }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    var retryTick by remember { mutableIntStateOf(0) }
    val loaded by produceState<Result<List<InstalledApp>>?>(initialValue = null, retryTick) {
        value = withContext(Dispatchers.IO) {
            runCatching { InstalledAppsRepository.load(context) }
        }
    }
    val allApps = loaded?.getOrNull().orEmpty()
    val allowedPackages = remember(allApps, mutedPackages, snapshot.whitelist, adShield) {
        if (adShield != null) {
            allApps.asSequence().map { it.packageName }.filterNot { it in mutedPackages }.toSet()
        } else {
            snapshot.whitelist.map { it.packageName }.toSet()
        }
    }
    val filtered = remember(allApps, query, filter, allowedPackages) {
        V05UiLogic.filterInstalledApps(allApps, query, filter, allowedPackages)
    }
    val allowedInstalledCount = remember(allApps, allowedPackages) { allApps.count { it.packageName in allowedPackages } }
    val blockedInstalledCount = allApps.size - allowedInstalledCount

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(horizontal = VelaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "全应用通知管理",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            )
            Text(
                text = "这里直接列出手机里装的应用，用中文名开关就行，不用再自己记包名。关掉的应用，Vela 不会记下它的通知。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.size(12.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(30) },
            placeholder = { Text("搜应用名，比如「学习通」") },
            leadingIcon = { AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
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
            val counts = mapOf(
                AppFilter.ALL to allApps.size,
                AppFilter.ALLOWED to allowedInstalledCount,
                AppFilter.BLOCKED to blockedInstalledCount,
            )
            AppFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = { Text("${option.label} ${counts[option] ?: 0}") },
                )
            }
        }

        when {
            loaded == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    Text("正在看看手机里装了哪些应用…", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            loaded?.isFailure == true -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("没能读到应用列表", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        text = loaded?.exceptionOrNull()?.message?.take(80) ?: "系统暂时没给出应用列表，再试一次看看。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Button(onClick = { retryTick++ }, shape = RoundedCornerShape(999.dp)) { Text("再试一次") }
                }
            }
            filtered.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(shape = RoundedCornerShape(14.dp), color = colors.mintContainer, modifier = Modifier.size(46.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            AgentGlyph("search", color = colors.onMintContainer, modifier = Modifier.size(22.dp))
                        }
                    }
                    Text(
                        text = when {
                            query.isNotBlank() -> "没找到和「${query.take(12)}」有关的应用"
                            filter == AppFilter.BLOCKED -> "没有屏蔽任何应用"
                            filter == AppFilter.ALLOWED -> "还没有允许任何应用"
                            else -> "手机里没找到可以管理的应用"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = when {
                            query.isNotBlank() -> "换个更短的关键词试试，或者直接清空搜索。"
                            filter == AppFilter.BLOCKED -> "现在所有装着的应用都允许 Vela 留意通知。"
                            filter == AppFilter.ALLOWED -> "点「全部」，打开想留意通知的应用就行。"
                            else -> "安装几个常用应用后再回来看。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    if (query.isNotBlank() || filter != AppFilter.ALL) {
                        TextButton(onClick = {
                            query = ""
                            filter = AppFilter.ALL
                        }) { Text("查看全部应用") }
                    }
                }
            }
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = VelaSpacing.lg),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    val allowed = app.packageName in allowedPackages
                    AppToggleRow(
                        app = app,
                        allowed = allowed,
                        onToggle = { checked ->
                            if (adShield != null) {
                                if (checked) {
                                    adShield.unmuteApp(app.packageName)
                                } else {
                                    adShield.muteApp(app.packageName, app.label)
                                }
                            } else if (checked) {
                                if (!allowed && snapshot.whitelist.size >= ProactiveSignalPolicy.MAX_WHITELIST_APPS) {
                                    Toast.makeText(
                                        context,
                                        "最多先留意 ${ProactiveSignalPolicy.MAX_WHITELIST_APPS} 个应用，先关掉一个再添加",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    store.addWhitelistApp(app.packageName, app.label)
                                }
                            } else {
                                store.removeWhitelistApp(app.packageName)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppToggleRow(
    app: InstalledApp,
    allowed: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIcon(app)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (allowed) "允许留意通知" else "不留意 · 已屏蔽",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (allowed) colors.mintPulse else colors.textSecondary,
                    maxLines = 1,
                )
            }
            Switch(
                checked = allowed,
                onCheckedChange = onToggle,
                modifier = Modifier.semantics {
                    contentDescription = if (allowed) "取消留意 ${app.label}" else "允许留意 ${app.label}"
                },
            )
        }
    }
}

@Composable
private fun AppIcon(app: InstalledApp) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(app.packageName)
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
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
    } else {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = colors.mintContainer,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = app.label.take(1),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onMintContainer,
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
