package com.dallovers.phoneagent.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.memory.OwnerHabitRule
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Independent secondary page for「我的资料与偏好」: how Vela addresses the owner, courses and
 * daily rhythm, habit preferences, and the auto-memory switch + the exact summary Vela uses.
 * It edits [OwnerMemoryStore] directly and never jumps to the Files tab.
 */
@Composable
fun ProfileSettingsScreen(
    memoryStore: OwnerMemoryStore,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    var identityNote by rememberSaveable { mutableStateOf(profile.identityNote) }
    var coursesCsv by rememberSaveable { mutableStateOf(profile.courses.joinToString("、")) }
    var quietHours by rememberSaveable { mutableStateOf(profile.quietHours) }
    var quietDuringFullscreen by rememberSaveable { mutableStateOf(profile.quietDuringFullscreen) }
    var nightIdleMaintenance by rememberSaveable { mutableStateOf(profile.nightIdleMaintenance) }
    var autoLearning by rememberSaveable { mutableStateOf(prefs.getBoolean(KEY_AUTO_LEARNING, true)) }
    var addingHabit by rememberSaveable { mutableStateOf(false) }
    var newTrigger by rememberSaveable { mutableStateOf("") }
    var newAction by rememberSaveable { mutableStateOf("") }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.brandPrimary,
        unfocusedBorderColor = colors.outlineSubtle,
        focusedContainerColor = colors.surfaceElevated,
        unfocusedContainerColor = colors.surfaceElevated,
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        focusedLabelColor = colors.brandPrimary,
        unfocusedLabelColor = colors.textSecondary,
        cursorColor = colors.brandPrimary,
    )
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = colors.surfaceCard,
        checkedTrackColor = colors.brandPrimary,
    )

    fun saveProfile() {
        memoryStore.updateBasicProfile(
            identityNote = identityNote,
            coursesCsv = coursesCsv,
            defaultStudyFolder = profile.defaultStudyFolder.ifBlank { "Documents/Vela" },
        )
        memoryStore.updateQuietPreferences(
            quietHours = quietHours.ifBlank { "23:00 - 07:30" },
            quietDuringFullscreen = quietDuringFullscreen,
            nightIdleMaintenance = nightIdleMaintenance,
        )
        Toast.makeText(context, "资料与偏好已保存", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel("个人资料", topPadding = 4.dp)
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            OutlinedTextField(
                value = identityNote,
                onValueChange = { identityNote = it.take(200) },
                label = { Text("怎么称呼你") },
                placeholder = { Text("例如：大三计算机学生，平时叫我小陈") },
                singleLine = false,
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(10.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = coursesCsv,
                onValueChange = { coursesCsv = it.take(240) },
                label = { Text("关注课程或主题") },
                placeholder = { Text("用顿号隔开，例如：操作系统、高数、考研英语") },
                singleLine = false,
                minLines = 2,
                maxLines = 3,
                shape = RoundedCornerShape(10.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionLabel("课程与作息")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = quietHours,
                onValueChange = { quietHours = it.take(40) },
                label = { Text("夜间免打扰时段") },
                placeholder = { Text("23:00 - 07:30") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle, modifier = Modifier.padding(top = 8.dp))
            SwitchRow(
                title = "全屏看视频或游戏时暂不提醒",
                checked = quietDuringFullscreen,
                onCheckedChange = { quietDuringFullscreen = it },
                switchColors = switchColors,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            SwitchRow(
                title = "夜间充电空闲时自动整理记录",
                checked = nightIdleMaintenance,
                onCheckedChange = { nightIdleMaintenance = it },
                switchColors = switchColors,
            )
        }

        SectionLabel("习惯偏好")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
            if (profile.habitRules.isEmpty()) {
                Text(
                    text = "还没有习惯偏好。比如「晚上十一点后」→「只记下明天的安排」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                profile.habitRules.forEachIndexed { index, habit ->
                    if (index > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    HabitRow(
                        habit = habit,
                        switchColors = switchColors,
                        onToggle = { memoryStore.toggleHabitRule(habit.id, it) },
                        onDelete = { memoryStore.removeHabitRule(habit.id) },
                    )
                }
            }
            if (addingHabit) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newTrigger,
                        onValueChange = { newTrigger = it.take(80) },
                        label = { Text("什么时候") },
                        placeholder = { Text("例如：晚上十一点后") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newAction,
                        onValueChange = { newAction = it.take(120) },
                        label = { Text("希望 Vela 怎么做") },
                        placeholder = { Text("例如：只记下明天的安排，别响铃") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = {
                            addingHabit = false
                            newTrigger = ""
                            newAction = ""
                        }) { Text("取消") }
                        Button(
                            onClick = {
                                memoryStore.addHabitRule(newTrigger, newAction)
                                addingHabit = false
                                newTrigger = ""
                                newAction = ""
                            },
                            enabled = newTrigger.isNotBlank() && newAction.isNotBlank(),
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                        ) { Text("保存习惯") }
                    }
                }
            } else {
                TextButton(
                    onClick = { addingHabit = true },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("+ 添加习惯") }
            }
        }

        SectionLabel("记忆")
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            SwitchRow(
                title = "自动学习记忆",
                subtitle = if (autoLearning) {
                    "聊天里提到的称呼、课程和习惯会先变成待确认的小卡片，你点头才记住"
                } else {
                    "已关闭：Vela 不会再从聊天里记新东西，已有的资料照常使用"
                },
                checked = autoLearning,
                onCheckedChange = { checked ->
                    autoLearning = checked
                    prefs.edit().putBoolean(KEY_AUTO_LEARNING, checked).apply()
                },
                switchColors = switchColors,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Vela 现在记住的摘要",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
                val summary = profile.toPromptSummary()
                Text(
                    text = summary.ifBlank { "还没有记住任何资料。填好上面的内容并保存后，这里就会显示摘要。" },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        Button(
            onClick = { saveProfile() },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.brandPrimary,
                contentColor = colors.onBrandPrimary,
            ),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text(
                text = "保存资料与偏好",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionLabel(text: String, topPadding: androidx.compose.ui.unit.Dp = 12.dp) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = VelaThemeTokens.colors.textSecondary,
        modifier = Modifier.padding(start = 4.dp, top = topPadding, bottom = 2.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchColors: androidx.compose.material3.SwitchColors,
    subtitle: String? = null,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = switchColors,
        )
    }
}

@Composable
private fun HabitRow(
    habit: OwnerHabitRule,
    switchColors: androidx.compose.material3.SwitchColors,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .toggleable(value = habit.enabled, role = Role.Switch, onValueChange = onToggle)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "当：${habit.triggerText}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "就：${habit.actionText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = habit.enabled,
                onCheckedChange = null,
                colors = switchColors,
            )
        }
        TextButton(
            onClick = onDelete,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text("删除", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        }
    }
}

const val PROFILE_PREFS_NAME = "vela_profile_prefs"
const val PROFILE_KEY_AUTO_LEARNING = "auto_memory_learning"
const val PREFS_NAME = PROFILE_PREFS_NAME
const val KEY_AUTO_LEARNING = PROFILE_KEY_AUTO_LEARNING
