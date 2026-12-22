package com.dallovers.phoneagent.ui.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.WorkspaceFilesPage
import com.dallovers.phoneagent.autonomy.FeedbackKind
import com.dallovers.phoneagent.autonomy.ProposalFeedbackTracker
import com.dallovers.phoneagent.autonomy.ShortTermMemoryItem
import com.dallovers.phoneagent.autonomy.ShortTermMemoryStore
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

@Composable
fun FilesAndMemoryScreen(
    controller: AgentController,
    state: AgentState,
    memoryStore: OwnerMemoryStore,
    shortTermMemoryStore: ShortTermMemoryStore,
    feedbackTracker: ProposalFeedbackTracker,
    selectedSegment: Int,
    onSelectSegment: (Int) -> Unit,
    onCloseFiles: () -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    onBackHandler: ((() -> Unit)?) -> Unit,
    onChooseWorkspace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.sm)) {
            VelaSegmentedControl(
                options = listOf("我的文件", "主人记忆库"),
                selectedIndex = selectedSegment,
                onSelect = onSelectSegment,
            )
        }
        if (selectedSegment == 0) {
            key(state.activeWorkspaceId) {
                WorkspaceFilesPage(
                    modifier = Modifier.weight(1f),
                    onClose = onCloseFiles,
                    onDirtyChanged = onDirtyChanged,
                    onBackHandler = onBackHandler,
                    controller = controller,
                    workspaceId = state.activeWorkspaceId,
                    workspaceName = state.workspaces.firstOrNull { it.id == state.activeWorkspaceId }?.name ?: "工作区",
                    onChooseWorkspace = onChooseWorkspace,
                )
            }
        } else {
            OwnerMemoryPanel(
                memoryStore = memoryStore,
                shortTermMemoryStore = shortTermMemoryStore,
                feedbackTracker = feedbackTracker,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OwnerMemoryPanel(
    memoryStore: OwnerMemoryStore,
    shortTermMemoryStore: ShortTermMemoryStore,
    feedbackTracker: ProposalFeedbackTracker,
    modifier: Modifier = Modifier,
) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    var memoryTick by remember { mutableIntStateOf(0) }
    val shortTermItems = remember(memoryTick) { shortTermMemoryStore.all() }
    val noiseInsights = remember(memoryTick) { feedbackTracker.detectNoiseInsights() }

    var editingProfile by remember { mutableStateOf(false) }
    var editingCourses by remember { mutableStateOf(false) }
    var addingHabit by remember { mutableStateOf(false) }
    var addingShortTerm by remember { mutableStateOf(false) }

    fun saveCourses(courses: List<String>) {
        memoryStore.updateBasicProfile(
            profile.identityNote,
            courses.distinct().take(20).joinToString("、"),
            profile.defaultStudyFolder,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        VelaCard(containerColor = colors.surfaceCard) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Vela 记得的你", style = MaterialTheme.typography.titleMedium)
                    Text("长期画像 · 只保存在这台手机", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
                TextButton(onClick = { editingProfile = true }) { Text("编辑") }
            }

            MemoryDetailRow(
                label = "称呼与背景",
                value = profile.identityNote.ifBlank { "还没告诉 Vela，点右上角补充" },
                valueMuted = profile.identityNote.isBlank(),
            )
            MemoryDetailRow(
                label = "默认学习目录",
                value = profile.defaultStudyFolder.ifBlank { "未设置" },
                valueMuted = profile.defaultStudyFolder.isBlank(),
            )

            HorizontalDivider(color = colors.outlineSubtle)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("关注课程", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { editingCourses = true }) { Text("新增 / 修改") }
            }
            if (profile.courses.isEmpty()) {
                Text("还没有记录课程。Vela 会从课件和聊天里慢慢学会，也可以手动添加。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    profile.courses.forEach { course ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.outlineSubtle),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(course, style = MaterialTheme.typography.labelMedium)
                                Text(
                                    text = "×",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                    modifier = Modifier.clickable { saveCourses(profile.courses.filterNot { it == course }) },
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineSubtle)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("个人习惯规则", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { addingHabit = true }) { Text("+ 新增习惯") }
            }
            if (profile.habitRules.isEmpty()) {
                Text("还没有保存习惯。比如：学习通发新作业 → 副屏读题并匹配课件。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            } else {
                profile.habitRules.forEach { habit ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("当：${habit.triggerText}", style = MaterialTheme.typography.bodyMedium)
                            Text("就：${habit.actionText}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        Switch(
                            checked = habit.enabled,
                            onCheckedChange = { memoryStore.toggleHabitRule(habit.id, it) },
                        )
                        TextButton(onClick = { memoryStore.removeHabitRule(habit.id) }) {
                            Text("删除", color = colors.danger)
                        }
                    }
                }
            }
        }

        VelaCard(containerColor = colors.surfaceCard) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("近期在忙", style = MaterialTheme.typography.titleMedium)
                    Text("聊天里随口提到的事，Vela 会先记一小段时间", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
                TextButton(onClick = { addingShortTerm = true }) { Text("+ 记一条近况") }
            }
            if (shortTermItems.isEmpty()) {
                Text(
                    text = "暂时没有近期事项。你可以说“下周二考高数”，或点右上角手动记一条。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                shortTermItems.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceElevated,
                            modifier = Modifier.size(8.dp),
                        ) {}
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.content, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "${item.topic.ifBlank { "近况" }} · ${formatForgettingHint(item.expiresAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        TextButton(onClick = {
                            shortTermMemoryStore.remove(item.content)
                            memoryTick++
                        }) { Text("×") }
                    }
                }
            }
        }

        VelaCard(containerColor = colors.surfaceCard) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("安全与隐私边界", style = MaterialTheme.typography.titleMedium)
                Text("这些开关决定 Vela 什么时候可以自己动手，什么时候必须先问你。", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }

            Text("审批模式", style = MaterialTheme.typography.titleSmall)
            ApprovalPolicyMode.entries.forEach { mode ->
                val selected = profile.approvalMode == mode
                Surface(
                    onClick = { memoryStore.setApprovalMode(mode) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) colors.surfaceElevated else colors.surfaceCard,
                    border = BorderStroke(1.dp, if (selected) colors.outlineSubtle else colors.outlineSubtle),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(mode.title, style = MaterialTheme.typography.bodyMedium)
                            Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineSubtle)
            Text("应用规则", style = MaterialTheme.typography.titleSmall)
            if (profile.appRules.isEmpty()) {
                Text("还没有应用规则。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            } else {
                profile.appRules.forEach { rule ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(rule.appName, style = MaterialTheme.typography.bodyMedium)
                            Text(rule.policy.label, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        TextButton(onClick = { memoryStore.cycleAppRulePolicy(rule.id) }) { Text("切换") }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineSubtle)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated, modifier = Modifier.size(10.dp)) {}
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("敏感文件读取保护", style = MaterialTheme.typography.bodyMedium)
                    Text("密码 / 证件 / 密钥等文件，读取前也会先问你。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Text("已开启", style = MaterialTheme.typography.labelMedium, color = colors.mintPulse)
            }

            if (noiseInsights.isNotEmpty()) {
                HorizontalDivider(color = colors.outlineSubtle)
                Text("已收进简报的来源", style = MaterialTheme.typography.titleSmall)
                noiseInsights.forEach { insight ->
                    val topic = insight.topic.ifBlank { "主动建议" }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${insight.sourceApp} · $topic", style = MaterialTheme.typography.bodyMedium)
                            Text("连续忽略 ${insight.dismissedInARow} 次后，Vela 暂时只放进简报。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        TextButton(onClick = {
                            feedbackTracker.record(insight.sourceApp, insight.topic, FeedbackKind.APPROVED)
                            memoryTick++
                        }) { Text("恢复提醒") }
                    }
                }
            }
        }

        Spacer(Modifier.height(VelaSpacing.sm))
    }

    if (editingProfile) {
        var note by remember { mutableStateOf(profile.identityNote) }
        var folder by remember { mutableStateOf(profile.defaultStudyFolder) }
        AlertDialog(
            onDismissRequest = { editingProfile = false },
            title = { Text("编辑长期画像") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(200) },
                        label = { Text("称呼与个人背景") },
                        placeholder = { Text("如：叫我小陈，大连理工智能无人系统专业") },
                        minLines = 2,
                    )
                    OutlinedTextField(
                        value = folder,
                        onValueChange = { folder = it.take(120) },
                        label = { Text("默认学习目录") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    memoryStore.updateBasicProfile(note, profile.courses.joinToString("、"), folder)
                    editingProfile = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingProfile = false }) { Text("取消") } },
        )
    }

    if (editingCourses) {
        var draft by remember { mutableStateOf(profile.courses.joinToString("、")) }
        AlertDialog(
            onDismissRequest = { editingCourses = false },
            title = { Text("编辑关注课程") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(240) },
                    label = { Text("课程名称") },
                    placeholder = { Text("高数、数据结构、英语") },
                    minLines = 3,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saveCourses(parseCourses(draft))
                    editingCourses = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingCourses = false }) { Text("取消") } },
        )
    }

    if (addingHabit) {
        var trigger by remember { mutableStateOf("") }
        var action by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addingHabit = false },
            title = { Text("新增习惯") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(trigger, { trigger = it.take(80) }, label = { Text("当发生什么") }, placeholder = { Text("如：学习通弹出作业提醒") })
                    OutlinedTextField(action, { action = it.take(120) }, label = { Text("希望 Vela 怎么做") }, placeholder = { Text("如：在副屏查看题目并整理要点") })
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        memoryStore.addHabitRule(trigger, action)
                        addingHabit = false
                    },
                    enabled = trigger.isNotBlank() && action.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { addingHabit = false }) { Text("取消") } },
        )
    }

    if (addingShortTerm) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addingShortTerm = false },
            title = { Text("记一条近况") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(160) },
                    label = { Text("近期事项") },
                    placeholder = { Text("如：下周二考高数") },
                    minLines = 2,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (text.isNotBlank()) {
                            shortTermMemoryStore.add(
                                ShortTermMemoryItem(
                                    content = text.trim(),
                                    topic = "近况",
                                    expiresAt = System.currentTimeMillis() + 5L * DAY_MS,
                                ),
                            )
                            memoryTick++
                            addingShortTerm = false
                        }
                    },
                    enabled = text.isNotBlank(),
                ) { Text("记住") }
            },
            dismissButton = { TextButton(onClick = { addingShortTerm = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun MemoryDetailRow(label: String, value: String, valueMuted: Boolean) {
    val colors = VelaThemeTokens.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (valueMuted) colors.textSecondary else colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun parseCourses(draft: String): List<String> = draft
    .split(',', '，', '、', '\n')
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .distinct()
    .take(20)

private fun formatForgettingHint(expiresAt: Long): String {
    if (expiresAt <= 0L) return "一直记得"
    val now = System.currentTimeMillis()
    val days = ((expiresAt - now + DAY_MS - 1) / DAY_MS).coerceAtLeast(0L)
    return if (days <= 0L) "即将自动忘记" else "$days 天后自动忘记"
}

private const val DAY_MS = 24L * 60L * 60L * 1000L
