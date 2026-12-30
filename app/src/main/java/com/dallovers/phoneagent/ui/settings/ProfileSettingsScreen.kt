package com.dallovers.phoneagent.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.memory.OwnerHabitRule
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaSheetAction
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
    var pendingDeleteHabit by remember { mutableStateOf<OwnerHabitRule?>(null) }
    var savedFlash by remember { mutableStateOf<String?>(null) }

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
        savedFlash = "资料与偏好已保存"
    }

    Box(modifier = modifier.fillMaxSize().background(colors.bgCanvas)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 36.dp),
        ) {
            VelaGroupLabel(text = "个人资料", topPadding = 4.dp)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VelaGroupedField(
                    value = identityNote,
                    onValueChange = { identityNote = it.take(200) },
                    placeholder = "比如：大三，叫我小陈",
                    label = "怎么称呼你",
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                VelaGroupedField(
                    value = coursesCsv,
                    onValueChange = { coursesCsv = it.take(240) },
                    placeholder = "用顿号隔开，比如：操作系统、高数",
                    label = "关注课程或主题",
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
            }

            VelaGroupLabel(text = "作息")
            VelaGroupedField(
                value = quietHours,
                onValueChange = { quietHours = it.take(40) },
                placeholder = "23:00 - 07:30",
                label = "夜间免打扰时段",
            )
            Spacer(Modifier.height(6.dp))
            VelaSwitchRow(
                title = "全屏看视频或游戏时暂不打扰",
                checked = quietDuringFullscreen,
                onCheckedChange = { quietDuringFullscreen = it },
            )
            VelaHairline()
            VelaSwitchRow(
                title = "夜间充电时自动整理记录",
                checked = nightIdleMaintenance,
                onCheckedChange = { nightIdleMaintenance = it },
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "习惯偏好",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "新增",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentBlue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) { addingHabit = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (profile.habitRules.isEmpty()) {
                Text(
                    text = "比如：晚上十一点后 → 只记下明天的安排",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 6.dp),
                )
            } else {
                profile.habitRules.forEachIndexed { index, habit ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .toggleable(
                                    value = habit.enabled,
                                    role = Role.Switch,
                                    onValueChange = { memoryStore.toggleHabitRule(habit.id, it) },
                                )
                                .padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = habit.triggerText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (habit.enabled) colors.textPrimary else colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "→ ${habit.actionText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(checked = habit.enabled, onCheckedChange = null)
                        }
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { pendingDeleteHabit = habit }
                                .semantics { contentDescription = "删除习惯规则" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                    if (index < profile.habitRules.lastIndex) VelaHairline()
                }
            }

            VelaGroupLabel(text = "记忆", topPadding = 24.dp)
            VelaSwitchRow(
                title = "自动学习记忆",
                subtitle = "从聊天里学到的会先问你",
                checked = autoLearning,
                onCheckedChange = { checked ->
                    autoLearning = checked
                    prefs.edit().putBoolean(KEY_AUTO_LEARNING, checked).apply()
                },
            )
            VelaHairline()
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Vela 记住的",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
                val summary = profile.toPromptSummary()
                Text(
                    text = summary.ifBlank { "还没有记住任何资料" },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            Spacer(Modifier.height(24.dp))
            VelaCapsuleButton(
                text = "保存资料与偏好",
                onClick = { saveProfile() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        VelaFloatingToast(
            message = savedFlash,
            onDismiss = { savedFlash = null },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    if (addingHabit) {
        var trigger by remember { mutableStateOf("") }
        var action by remember { mutableStateOf("") }
        VelaFormSheet(
            title = "新增习惯",
            confirmLabel = "保存习惯",
            onDismiss = { addingHabit = false },
            onConfirm = {
                memoryStore.addHabitRule(trigger, action)
                trigger = ""
                action = ""
                addingHabit = false
            },
            confirmEnabled = trigger.isNotBlank() && action.isNotBlank(),
        ) {
            VelaGroupedField(
                value = trigger,
                onValueChange = { trigger = it.take(80) },
                placeholder = "晚上十一点后",
                label = "当发生什么",
            )
            VelaGroupedField(
                value = action,
                onValueChange = { action = it.take(120) },
                placeholder = "只记下明天的安排，别响铃",
                label = "希望 Vela 怎么做",
            )
        }
    }

    pendingDeleteHabit?.let { habit ->
        VelaActionSheet(
            title = "删除这条习惯？",
            message = "「${habit.triggerText.take(24)}」之后不会再自动执行。",
            actions = listOf(
                VelaSheetAction(label = "删除习惯", destructive = true) {
                    memoryStore.removeHabitRule(habit.id)
                    pendingDeleteHabit = null
                },
            ),
            onDismiss = { pendingDeleteHabit = null },
        )
    }
}

const val PROFILE_PREFS_NAME = "vela_profile_prefs"
const val PROFILE_KEY_AUTO_LEARNING = "auto_memory_learning"
const val PREFS_NAME = PROFILE_PREFS_NAME
const val KEY_AUTO_LEARNING = PROFILE_KEY_AUTO_LEARNING
