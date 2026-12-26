package com.dallovers.phoneagent.ui.proactive

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.autonomy.AdFeedbackStore
import com.dallovers.phoneagent.proactive.AdBlockShieldStore
import com.dallovers.phoneagent.proactive.AdBlockedRecord
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "广告通知清理" sheet (v0.5):
 * - master switch for silently clearing marketing ads;
 * - muted apps list (pick from installed apps — never type package names);
 * - 24h inbox of cleared ads with one-tap "误拦了，放行并记住";
 * - this week's blocked count per app, with a shortcut to that app's system notification settings.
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

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "广告通知清理",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
            Text(
                text = "Vela 会悄悄清掉一眼就能看出的推销广告通知。验证码、银行和支付、取件码、日历日程、作业通知，还有微信 QQ 的聊天消息，一律不会动。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )

            VelaCard(containerColor = colors.bgCanvas) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("自动清理广告通知", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                        Text(
                            text = if (snapshot.autoCleanEnabled) "已经打开：看到推销广告会直接收走" else "已关闭：只记录，不会清掉任何通知",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                    Switch(
                        checked = snapshot.autoCleanEnabled,
                        onCheckedChange = { shield.setAutoCleanEnabled(it) },
                    )
                }
            }

            // Muted apps
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "不想看的应用（${snapshot.mutedApps.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { picking = true }) { Text("+ 选应用") }
            }
            Text(
                text = "选了之后，这个应用的通知会被完全忽略：不记录，也不提醒。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (snapshot.mutedApps.isEmpty()) {
                Text("还没有屏蔽任何应用。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            } else {
                snapshot.mutedApps.forEach { app ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = app.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { shield.unmuteApp(app.packageName) }) { Text("恢复") }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineSubtle)

            // Weekly per-app stats
            Text(
                text = "本周拦下的广告",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )
            if (stats.isEmpty()) {
                Text("这周还没拦到广告。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            } else {
                stats.forEach { stat ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stat.appLabel, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                            Text("本周拦下 ${stat.count} 条", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        }
                        TextButton(onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, stat.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                                .onFailure { Toast.makeText(context, "打不开这个应用的设置，请到系统设置里找", Toast.LENGTH_SHORT).show() }
                        }) { Text("通知设置") }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineSubtle)

            // 24h inbox
            Text(
                text = "最近一天拦下的（${recent.size}）",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )
            if (recent.isEmpty()) {
                Text("最近一天没有拦下广告。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            } else {
                recent.forEach { record ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = record.appLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = timeFormat.format(Date(record.blockedAt)),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                        Text(
                            text = listOf(record.title, record.text).filter { it.isNotBlank() }.joinToString("："),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    if (shield.release(record.id)) {
                                        feedback?.alwaysAllow(record.appLabel, record.title)
                                        Toast.makeText(context, "好的，这条放行，以后这类不再拦", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                            ) { Text("误拦了，放行并记住") }
                            TextButton(
                                onClick = {
                                    feedback?.blockAdsFrom(record.appLabel, record.title)
                                    shield.release(record.id, remember = false)
                                    Toast.makeText(context, "记下了，以后这类广告直接拦", Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("这类就是广告，以后自动拦") }
                        }
                    }
                }
            }

            Spacer(Modifier.heightIn(min = 12.dp))
        }
    }

    if (picking) {
        AppPickerDialog(
            excluded = snapshot.mutedPackages(),
            onPick = { pkg, label ->
                shield.muteApp(pkg, label)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

private data class LaunchableApp(val packageName: String, val label: String)

@Composable
private fun AppPickerDialog(
    excluded: Set<String>,
    onPick: (String, String) -> Unit,
    onDismiss: () -> Unit,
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

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        title = { Text("屏蔽哪个应用的通知？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("点一下应用名就加上，不用自己输入。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                androidx.compose.material3.OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(20) },
                    singleLine = true,
                    placeholder = { Text("搜应用名") },
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    apps == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    filtered.isEmpty() -> Text(
                        text = if (query.isBlank()) "没有找到可以选的应用" else "没有叫「${query.trim()}」的应用",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    else -> LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            val already = app.packageName in excluded
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !already) { onPick(app.packageName, app.label) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.bodyMedium,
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
                            HorizontalDivider(color = colors.outlineSubtle)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("先不选了") }
        },
    )
}
