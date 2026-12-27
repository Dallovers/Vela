package com.dallovers.phoneagent.ui.v05

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.V05UiLogic
import com.dallovers.phoneagent.v05.VelaV05Controller
import kotlinx.coroutines.delay

/** 「广告拦截盾」full page: master switch, weekly loudest-app ranking, 24h inbox + one-tap release. */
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
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "会悄悄清掉明显的推销通知；验证码、支付、取件码、作业和聊天消息不会动。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        // Weekly stat card: neutral solid surface, calm hierarchy.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.outlineSubtle),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "本周已帮你拦下",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = weeklyCount.toString(),
                        style = MaterialTheme.typography.headlineMedium.copy(fontSize = 36.sp, fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "条广告通知",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                Text(
                    text = ranking.firstOrNull()?.let { "本周最多的是 ${it.appLabel}（${it.count} 条）" }
                        ?: "这周还没拦到广告",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        VelaCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = snapshot.autoCleanEnabled,
                        role = Role.Switch,
                        onValueChange = { controller.setAdShieldAutoClean(it) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "自动清理广告通知",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = snapshot.autoCleanEnabled,
                    onCheckedChange = null,
                    modifier = Modifier.semantics { contentDescription = "自动清理广告通知" },
                )
            }
        }

        // Loudest apps this week
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            Text(
                text = "本周拦得最多的应用",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            if (ranking.isEmpty()) {
                Text(
                    text = "这周还没有拦到广告。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                val maxCount = ranking.first().count.coerceAtLeast(1)
                ranking.take(5).forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textSecondary,
                                modifier = Modifier.width(16.dp),
                            )
                            Text(
                                text = item.appLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${item.count} 条",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                            TextButton(
                                onClick = { openAppNotificationSettings(context, item.packageName) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.heightIn(min = 30.dp),
                            ) {
                                Text("去关通知", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 24.dp)
                                .height(6.dp)
                                .background(colors.surfaceElevated, RoundedCornerShape(999.dp)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(item.count.toFloat() / maxCount.toFloat())
                                    .fillMaxHeight()
                                    .background(colors.mintPulse, RoundedCornerShape(999.dp)),
                            )
                        }
                    }
                }
            }
        }

        // 24h inbox
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "24 小时内拦下的",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                V05Tag(
                    text = "${recent.size} 条",
                    container = colors.surfaceElevated,
                    content = colors.textSecondary,
                )
            }
            if (recent.isEmpty()) {
                VelaCard(contentPadding = PaddingValues(16.dp)) {
                    Text(
                        text = "暂时没有拦下的广告通知",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "如果真有通知看着像推销，Vela 会先收在这里放 24 小时。你可以随时放行，或者直接去关掉那个 App 的通知。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            } else {
                recent.forEach { record ->
                    VelaCard(contentPadding = PaddingValues(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = record.appLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = V05UiLogic.formatAdTime(record.blockedAt, now),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                            TextButton(
                                onClick = { openAppNotificationSettings(context, record.packageName) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .heightIn(min = 32.dp)
                                    .semantics { contentDescription = "去系统设置关闭 ${record.appLabel} 的通知" },
                            ) {
                                Text("去关通知", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                        Text(
                            text = record.preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        OutlinedButton(
                            onClick = {
                                if (controller.releaseAdBlocked(record.id)) {
                                    Toast.makeText(context, "已放行，并记住了这类通知", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text("误拦了，放行并记住", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceElevated,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "「放行并记住」只记在本机，不会上传通知内容。想恢复的话，到「设置 → 主动提醒与通知」里改回来。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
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
