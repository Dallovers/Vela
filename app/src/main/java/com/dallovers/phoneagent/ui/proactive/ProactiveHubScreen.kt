package com.dallovers.phoneagent.ui.proactive

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.proactive.*
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSectionHeader
import com.dallovers.phoneagent.ui.components.VelaStatusPill
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProactiveHubScreen(
    store: ProactiveStore,
    secondaryStatus: SecondaryDisplayStatus,
    onExecuteProposal: (ProactiveProposal) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    var showRules by rememberSaveable { mutableStateOf(false) }
    var showLedger by rememberSaveable { mutableStateOf(false) }
    val enabledRules = snapshot.rules.count { it.enabled }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        // Hero briefing card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, if (colors.isDark) colors.outlineSubtle else Color.Transparent),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)))
                    .padding(VelaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(colors.mintPulse))
                    Text(
                        text = "今日主动简报",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = { showRules = true },
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "规则 ($enabledRules)",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Surface(
                        onClick = { showLedger = true },
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "账本",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Text(
                    text = if (snapshot.pendingProposals.isEmpty()) {
                        "暂无待处理事项 · 已启用 $enabledRules 条规则"
                    } else {
                        "${snapshot.pendingProposals.size} 项新发现 · ${if (secondaryStatus.available) "副屏就绪" else "点击即可处理"}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.82f),
                )
            }
        }

        // Pending L2 proposals
        VelaSectionHeader(
            title = "待你确认",
            count = snapshot.pendingProposals.size,
            trailing = {
                TextButton(onClick = { store.addPracticeProposal() }) {
                    Text("+ 本地演练建议")
                }
            },
        )

        if (snapshot.pendingProposals.isEmpty()) {
            VelaCard {
                Text(
                    text = "还没有待处理的主动建议",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                Text(
                    text = "在「规则」中开启学习通通知、截屏识别或定时巡检后，Vela 发现的新事项会出现在这里。也可以点下方按钮生成一条本地演练卡片体验闭环。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { store.addPracticeProposal() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.mintPulse,
                            contentColor = colors.onMintPulse,
                        ),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("生成本地演练卡片")
                    }
                    OutlinedButton(
                        onClick = { showRules = true },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("配置监听规则")
                    }
                }
            }
        } else {
            snapshot.pendingProposals.forEach { proposal ->
                var expanded by remember(proposal.id) { mutableStateOf(false) }
                val hasDeadline = remember(proposal.id, proposal.title, proposal.summary) {
                    ProactiveActions.calendarDraftFor(proposal) != null
                }
                VelaCard(onClick = { expanded = !expanded }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VelaStatusPill(
                            text = proposal.sourceLabel.ifBlank { proposal.source.label },
                            dotColor = colors.skyInfo,
                            containerColor = colors.skyContainer,
                            contentColor = colors.skyInfo,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = formatShortTime(proposal.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                    Text(
                        text = proposal.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (proposal.summary.isNotBlank()) {
                        Text(
                            text = proposal.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            maxLines = if (expanded) 12 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val matchedCourseware = proposal.relatedAttachmentHint.trim()
                    if (matchedCourseware.isNotBlank() &&
                        !matchedCourseware.startsWith("可一键") &&
                        !matchedCourseware.startsWith("可归档") &&
                        !matchedCourseware.startsWith("L1 ")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surfaceElevated,
                        ) {
                            Text(
                                text = if (matchedCourseware.startsWith("已关联")) matchedCourseware else "已匹配课件：$matchedCourseware",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.brandPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                store.markProposalStatus(proposal.id, ProposalStatus.APPROVED, "主人批准转入对话处理")
                                onExecuteProposal(proposal)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.mintPulse,
                                contentColor = colors.onMintPulse,
                            ),
                        ) {
                            Text(
                                text = if (proposal.preferSecondaryDisplay && secondaryStatus.available) "副屏处理" else "去处理",
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (hasDeadline) {
                            OutlinedButton(
                                onClick = {
                                    when (val r = ProactiveActions.writeProposalToCalendar(context, proposal)) {
                                        is ProposalCalendarResult.Ready -> when (val w = r.write) {
                                            is CalendarWriteOutcome.Inserted -> {
                                                Toast.makeText(context, "已写入系统日历", Toast.LENGTH_SHORT).show()
                                                store.markProposalStatus(proposal.id, ProposalStatus.COMPLETED, "已写入系统日历")
                                            }
                                            is CalendarWriteOutcome.NeedPermission -> runCatching { context.startActivity(w.fallbackIntent) }
                                            is CalendarWriteOutcome.NoCalendar -> runCatching { context.startActivity(w.fallbackIntent) }
                                            is CalendarWriteOutcome.Failed -> runCatching { context.startActivity(w.fallbackIntent) }
                                        }
                                        ProposalCalendarResult.NoDeadline ->
                                            Toast.makeText(context, "未识别到截止时间", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text("加日历", maxLines = 1, softWrap = false)
                            }
                        }
                        TextButton(
                            onClick = { store.markProposalStatus(proposal.id, ProposalStatus.DISMISSED, "主人忽略此建议") },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text("忽略", color = colors.textSecondary, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        // Recent handled records
        VelaSectionHeader(
            title = "近期处理记录",
            count = snapshot.completedProposals.size,
            trailing = {
                TextButton(onClick = { showLedger = true }) { Text("完整账本 ▸") }
            },
        )
        if (snapshot.completedProposals.isEmpty() && snapshot.actionLogs.isEmpty()) {
            VelaCard {
                Text(
                    text = "暂无自主执行或审批记录。所有触发原因、动作与结果都会记录在本地账本中，随时可核对。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        } else {
            VelaCard {
                snapshot.actionLogs.take(5).forEachIndexed { idx, log ->
                    if (idx > 0) HorizontalDivider(color = colors.outlineSubtle)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(log.triggerSummary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${log.actionTaken} · ${log.outcome} · ${formatShortTime(log.timestamp)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    if (showRules) {
        ProactiveRulesSheet(store = store, onDismiss = { showRules = false })
    }
    if (showLedger) {
        ProactiveLedgerSheet(logs = snapshot.actionLogs, onDismiss = { showLedger = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProactiveRulesSheet(store: ProactiveStore, onDismiss: () -> Unit) {
    val snapshot by store.state.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    var adding by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDetail by remember { mutableStateOf("") }
    var newSource by remember { mutableStateOf(SignalSource.NOTIFICATION) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("主动感知与巡检规则", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { adding = !adding }) { Text(if (adding) "收起" else "+ 新增") }
            }
            Text(
                text = "规则由本地触发器消费（通知监听 / 截屏检测 / 定时调度）。开启后仅在授权范围内运行。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (adding) {
                VelaCard(containerColor = colors.bgCanvas) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it.take(48) },
                        label = { Text("规则名称") },
                        placeholder = { Text("例如：学习通新作业提醒") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(SignalSource.NOTIFICATION, SignalSource.SCREENSHOT, SignalSource.SCHEDULE, SignalSource.FILE_CHANGE).forEach { src ->
                            FilterChip(
                                selected = newSource == src,
                                onClick = { newSource = src },
                                label = { Text(src.label) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = newDetail,
                        onValueChange = { newDetail = it.take(160) },
                        label = { Text("触发后希望 Vela 做什么") },
                        placeholder = { Text("例如：提取课程与截止时间，提示我匹配课件") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            store.addRule(newTitle, newSource, newDetail)
                            newTitle = ""
                            newDetail = ""
                            adding = false
                        },
                        enabled = newTitle.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("保存并启用规则") }
                }
            }
            snapshot.rules.forEach { rule ->
                VelaCard(containerColor = colors.bgCanvas) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(rule.title, style = MaterialTheme.typography.titleSmall)
                            Text("${rule.source.label} · ${rule.level.badge}", style = MaterialTheme.typography.labelSmall, color = colors.mintPulse)
                            Text(rule.detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        Switch(checked = rule.enabled, onCheckedChange = { store.toggleRule(rule.id, it) })
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProactiveLedgerSheet(logs: List<ProactiveActionLog>, onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("自主行动账本（Why & What）", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "按时间倒序记录每一次触发信号、主人决策与执行结果，确保透明可追溯。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (logs.isEmpty()) {
                Text("目前还没有记录。", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            } else {
                logs.forEach { log ->
                    VelaCard(containerColor = colors.bgCanvas) {
                        Text(log.triggerSummary, style = MaterialTheme.typography.titleSmall)
                        Text("动作：${log.actionTaken}", style = MaterialTheme.typography.bodySmall)
                        Text("结果：${log.outcome} · ${formatShortTime(log.timestamp)}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun formatShortTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
