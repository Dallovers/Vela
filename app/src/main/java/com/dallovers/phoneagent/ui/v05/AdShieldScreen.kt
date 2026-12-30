package com.dallovers.phoneagent.ui.v05

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaStatHeader
import com.dallovers.phoneagent.ui.settings.VelaSwitchRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.V05UiLogic
import com.dallovers.phoneagent.v05.VelaV05Controller
import kotlinx.coroutines.delay

/** 「广告拦截盾」v0.7 page: one-number stat header, plain rows, zero cards or green. */
@Composable
fun AdShieldScreen(
    controller: VelaV05Controller,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val snapshot by controller.adShield.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = System.currentTimeMillis()
        }
    }
    val recent = remember(snapshot.blocked, now) { V05UiLogic.recentBlocked(snapshot.blocked, now) }
    val ranking = remember(snapshot.events, now) { V05UiLogic.weeklyAdRanking(snapshot.events, now) }
    val weeklyCount = remember(snapshot.events, now) { V05UiLogic.weeklyAdCount(snapshot.events, now) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 36.dp),
    ) {
        val topApp = ranking.firstOrNull()
        VelaStatHeader(
            value = weeklyCount.toString(),
            label = "本周已帮你拦下",
            caption = if (topApp != null) {
                "条广告通知 · 最多来自 ${topApp.appLabel}（${topApp.count} 条）"
            } else {
                "条广告通知"
            },
        )

        VelaSwitchRow(
            title = "自动清理广告通知",
            checked = snapshot.autoCleanEnabled,
            onCheckedChange = { controller.setAdShieldAutoClean(it) },
            modifier = Modifier.padding(top = 6.dp),
        )

        VelaGroupLabel(text = "本周拦得最多的应用", topPadding = 20.dp)
        if (ranking.isEmpty()) {
            Text(
                text = "这周还没拦到广告",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
        } else {
            ranking.take(5).forEachIndexed { index, item ->
                if (index > 0) VelaHairline(startIndent = 26.dp)
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                        modifier = Modifier.width(16.dp),
                    )
                    Text(
                        text = item.appLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${item.count} 条",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                    Text(
                        text = "去关通知",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentBlue,
                        maxLines = 1,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) { openAppNotificationSettings(context, item.packageName) }
                            .padding(horizontal = 8.dp, vertical = 14.dp),
                    )
                }
            }
        }

        // 24h inbox
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 26.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "24 小时内拦下的",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${recent.size} 条",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
            )
        }
        if (recent.isEmpty()) {
            Text(
                text = "暂时没有拦下的广告通知",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
            )
        } else {
            recent.forEachIndexed { index, record ->
                if (index > 0) VelaHairline()
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = record.appLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = V05UiLogic.formatAdTime(record.blockedAt, now),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary,
                        )
                    }
                    Text(
                        text = record.preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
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
                                    if (controller.releaseAdBlocked(record.id)) {
                                        Toast.makeText(context, "已放行，并记住了这类通知", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "去关通知",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textSecondary,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) { openAppNotificationSettings(context, record.packageName) }
                                .padding(horizontal = 8.dp, vertical = 14.dp)
                                .semantics { contentDescription = "去系统设置关闭 ${record.appLabel} 的通知" },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

private fun openAppNotificationSettings(context: Context, packageName: String) {
    val appIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    val opened = runCatching { context.startActivity(appIntent); true }.getOrElse { false }
    if (opened) return
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    val fallback = runCatching { context.startActivity(details); true }.getOrElse { false }
    if (!fallback) {
        Toast.makeText(context, "没能打开系统设置，可以到系统设置里手动关闭这个 App 的通知", Toast.LENGTH_SHORT).show()
    }
}
