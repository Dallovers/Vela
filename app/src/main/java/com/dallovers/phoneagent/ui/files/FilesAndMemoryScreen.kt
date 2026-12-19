package com.dallovers.phoneagent.ui.files

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.WorkspaceFilesPage
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSectionHeader
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

@Composable
fun FilesAndMemoryScreen(
    controller: AgentController,
    state: AgentState,
    memoryStore: OwnerMemoryStore,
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
            OwnerMemoryPanel(memoryStore = memoryStore, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun OwnerMemoryPanel(memoryStore: OwnerMemoryStore, modifier: Modifier = Modifier) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    var editingProfile by remember { mutableStateOf(false) }
    var addingHabit by remember { mutableStateOf(false) }
    var editingQuiet by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("基本画像与常用目录", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { editingProfile = true }) { Text("编辑") }
            }
            Text(
                text = profile.identityNote.ifBlank { "尚未填写身份或常用背景（点击右上角编辑，帮助 Vela 更懂你的任务语境）" },
                style = MaterialTheme.typography.bodyMedium,
                color = if (profile.identityNote.isBlank()) colors.textSecondary else colors.textPrimary,
            )
            if (profile.courses.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    profile.courses.forEach { course ->
                        Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated) {
                            Text(course, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
            }
            Text(
                text = "默认资料目录：${profile.defaultStudyFolder.ifBlank { "未设置" }}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("免打扰与自主节奏", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { editingQuiet = true }) { Text("修改时段") }
            }
            Text("免打扰时段：${profile.quietHours}", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("游戏 / 全屏视频时保持静默", style = MaterialTheme.typography.bodyLarge)
                    Text("只静默记录线索，退出后再汇总提醒", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Switch(
                    checked = profile.quietDuringFullscreen,
                    onCheckedChange = { memoryStore.updateQuietPreferences(profile.quietHours, it, profile.nightIdleMaintenance) },
                )
            }
            HorizontalDivider(color = colors.outlineSubtle)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("夜间充电空闲整理", style = MaterialTheme.typography.bodyLarge)
                    Text("插电且连接 Wi-Fi 时自动整理今日归档", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Switch(
                    checked = profile.nightIdleMaintenance,
                    onCheckedChange = { memoryStore.updateQuietPreferences(profile.quietHours, profile.quietDuringFullscreen, it) },
                )
            }
        }

        VelaSectionHeader(
            title = "已学会的习惯规则",
            count = profile.habitRules.size,
            trailing = { TextButton(onClick = { addingHabit = true }) { Text("+ 新增习惯") } },
        )
        if (profile.habitRules.isEmpty()) {
            VelaCard {
                Text(
                    text = "还没有保存的习惯规则。你可以手动添加一条（例如“当学习通发新作业 → 副屏读题并匹配手机课件”），Vela 后续会按你的习惯行事。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        } else {
            profile.habitRules.forEach { habit ->
                VelaCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("当：${habit.triggerText}", style = MaterialTheme.typography.titleSmall)
                            Text("就：${habit.actionText}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        Switch(checked = habit.enabled, onCheckedChange = { memoryStore.toggleHabitRule(habit.id, it) })
                        TextButton(onClick = { memoryStore.removeHabitRule(habit.id) }) {
                            Text("删除", color = colors.danger)
                        }
                    }
                }
            }
        }

        Text(
            text = "隐私说明：主人记忆仅保存在你的手机本地，不会自动上传。你可以随时修改或清空。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
    }

    if (editingProfile) {
        var note by remember { mutableStateOf(profile.identityNote) }
        var courses by remember { mutableStateOf(profile.courses.joinToString("、")) }
        var folder by remember { mutableStateOf(profile.defaultStudyFolder) }
        AlertDialog(
            onDismissRequest = { editingProfile = false },
            title = { Text("编辑主人画像") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(note, { note = it.take(200) }, label = { Text("个人背景 / 常用偏好") }, placeholder = { Text("如：大一计算机专业，正在准备 Vela 比赛") }, minLines = 2)
                    OutlinedTextField(courses, { courses = it.take(160) }, label = { Text("关注课程或项目（用顿号或逗号分隔）") }, placeholder = { Text("高数、线代、数据结构、英语") })
                    OutlinedTextField(folder, { folder = it.take(120) }, label = { Text("默认学习资料目录") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    memoryStore.updateBasicProfile(note, courses, folder)
                    editingProfile = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingProfile = false }) { Text("取消") } },
        )
    }

    if (editingQuiet) {
        var hours by remember { mutableStateOf(profile.quietHours) }
        AlertDialog(
            onDismissRequest = { editingQuiet = false },
            title = { Text("设置免打扰时段") },
            text = {
                OutlinedTextField(hours, { hours = it.take(40) }, label = { Text("免打扰时间") }, placeholder = { Text("23:00 - 07:30") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    memoryStore.updateQuietPreferences(hours, profile.quietDuringFullscreen, profile.nightIdleMaintenance)
                    editingQuiet = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingQuiet = false }) { Text("取消") } },
        )
    }

    if (addingHabit) {
        var trigger by remember { mutableStateOf("") }
        var action by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addingHabit = false },
            title = { Text("新增主人习惯") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(trigger, { trigger = it.take(80) }, label = { Text("触发情境（当…）") }, placeholder = { Text("如：学习通弹出作业提醒") })
                    OutlinedTextField(action, { action = it.take(120) }, label = { Text("希望 Vela 怎么做（就…）") }, placeholder = { Text("如：在副屏查看题目并匹配课件整理要点") })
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
}
