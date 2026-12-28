package com.dallovers.phoneagent.ui.proactive

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.autonomy.AdFeedbackStore
import com.dallovers.phoneagent.proactive.AdBlockShieldStore
import com.dallovers.phoneagent.proactive.AdBlockedRecord
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaSwitchRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v0.7「广告通知清理」sheet: iOS-style header, hairline rows, inline app picker, no nested cards.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdShieldSheet(
    shield: AdBlockShieldStore,
    feedback: AdFeedbackStore? = null,
    onDismiss: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val snapshot by shield.state.collectAsStateWithLifecycle()
    val now = remember(snapshot.blocked, snapshot.events) { System.currentTimeMillis() }
    val recent: List<AdBlockedRecord> = remember(snapshot.blocked, now) { shield.recentBlocked(now) }
    val stats = remember(snapshot.events, now) { shield.weeklyStats(now) }
    var picking by remember { mutableStateOf(false) }
    val timeFormat = remember { SimpleDateFormat("M月d日 HH:mm", Locale.CHINA) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.surfaceCard,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Text(
                    text = "关闭",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                )
                Text(
                    text = "广告通知清理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            VelaHairline(startIndent = 0.dp)

            VelaSwitchRow(
                title = "自动清理广告通知",
                checked = snapshot.autoCleanEnabled,
                onCheckedChange = { shield.setAutoCleanEnabled(it) },
            )

            // Muted apps
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 18.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "不想看的应用",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (picking) "收起" else "选应用",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentBlue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) { picking = !picking }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (picking) {
                InlineAppPicker(
                    excluded = snapshot.mutedPackages(),
                    onPick = { pkg, label ->
                        shield.muteApp(pkg, label)
                        picking = false
                    },
                    onClose = { picking = false },
                )
            }
            if (snapshot.mutedApps.isEmpty()) {
                Text(
                    text = "还没有屏蔽任何应用",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                )
            } else {
                snapshot.mutedApps.forEachIndexed { index, app ->
                    if (index > 0) VelaHairline()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = app.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "恢复",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accentBlue,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) { shield.unmuteApp(app.packageName) }
                                .padding(horizontal = 8.dp, vertical = 14.dp),
                        )
                    }
                }
            }

            // Weekly per-app stats
            VelaGroupLabel(text = "本周拦下的广告", topPadding = 22.dp)
            if (stats.isEmpty()) {
                Text(
                    text = "这周还没拦到广告",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                )
            } else {
                stats.forEachIndexed { index, stat ->
                    if (index > 0) VelaHairline()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stat.appLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${stat.count} 条",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary,
                        )
                        Text(
                            text = "通知设置",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accentBlue,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, stat.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    runCatching { context.startActivity(intent) }
                                        .onFailure { Toast.makeText(context, "打不开这个应用的设置，请到系统设置里找", Toast.LENGTH_SHORT).show() }
                                }
                                .padding(horizontal = 8.dp, vertical = 14.dp),
                        )
                    }
                }
            }

            // 24h inbox
            VelaGroupLabel(text = "最近一天拦下的", topPadding = 22.dp)
            if (recent.isEmpty()) {
                Text(
                    text = "最近一天没有拦下广告",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                )
            } else {
                recent.forEachIndexed { index, record ->
                    if (index > 0) VelaHairline()
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = record.appLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = timeFormat.format(Date(record.blockedAt)),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.textSecondary,
                            )
                        }
                        Text(
                            text = listOf(record.title, record.text).filter { it.isNotBlank() }.joinToString("："),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "误拦了，放行并记住",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.accentBlue,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) {
                                        if (shield.release(record.id)) {
                                            feedback?.alwaysAllow(record.appLabel, record.title)
                                            Toast.makeText(context, "好的，这条放行，以后这类不再拦", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 14.dp),
                            )
                            Text(
                                text = "这类就是广告，以后自动拦",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(role = Role.Button) {
                                        feedback?.blockAdsFrom(record.appLabel, record.title)
                                        shield.release(record.id, remember = false)
                                        Toast.makeText(context, "记下了，以后这类广告直接拦", Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.heightIn(min = 10.dp))
        }
    }
}

private data class LaunchableApp(val packageName: String, val label: String)

@Composable
private fun InlineAppPicker(
    excluded: Set<String>,
    onPick: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<LaunchableApp>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.applicationContext.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
                resolved.mapNotNull { info ->
                    val appInfo = info.activityInfo?.applicationInfo ?: return@mapNotNull null
                    val pkg = appInfo.packageName
                    if (pkg == context.packageName || pkg == "com.dallovers.phoneagent") return@mapNotNull null
                    val label = runCatching { pm.getApplicationLabel(appInfo).toString().trim() }.getOrNull().orEmpty()
                    if (label.isEmpty()) return@mapNotNull null
                    LaunchableApp(pkg, label)
                }.distinctBy { it.packageName }.sortedBy { it.label }
            }.getOrDefault(emptyList())
        }
    }
    val filtered = remember(apps, query) {
        val all = apps.orEmpty()
        val q = query.trim()
        if (q.isEmpty()) all else all.filter { it.label.contains(q, ignoreCase = true) }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceElevated)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AgentGlyph("search", color = colors.textSecondary, modifier = Modifier.size(16.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("搜应用名", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it.take(20) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentBlue),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        when {
            apps == null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VelaSkeletonBlock(modifier = Modifier.size(28.dp), shape = RoundedCornerShape(8.dp))
                        VelaSkeletonBlock(modifier = Modifier.fillMaxWidth(0.5f).heightIn(min = 14.dp), shape = RoundedCornerShape(6.dp))
                    }
                }
            }
            filtered.isEmpty() -> Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (query.isBlank()) "没有找到可以选的应用" else "没有叫「${query.trim()}」的应用",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (query.isNotBlank()) {
                    Text(
                        text = "清空搜索",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.accentBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) { query = "" }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                }
            }
            else -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                filtered.forEachIndexed { index, app ->
                    val already = app.packageName in excluded
                    if (index > 0) VelaHairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(enabled = !already, role = Role.Button) { onPick(app.packageName, app.label) }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = app.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (already) colors.textSecondary else colors.textPrimary,
                            fontWeight = if (already) FontWeight.Normal else FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (already) {
                            Text("已屏蔽", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        }
                    }
                }
            }
        }
        Text(
            text = "收起列表",
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
            modifier = Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onClose)
                .padding(horizontal = 8.dp, vertical = 12.dp),
        )
    }
}
