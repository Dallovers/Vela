package com.dallovers.phoneagent.ui.settings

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Independent secondary settings page for owner profile & quiet preferences.
 * Reads and writes [OwnerMemoryStore] directly so editing never jumps to the Files tab.
 */
@Composable
fun ProfileSettingsScreen(
    memoryStore: OwnerMemoryStore,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val profile by memoryStore.profile.collectAsStateWithLifecycle()

    var identityNote by rememberSaveable(profile.identityNote) { mutableStateOf(profile.identityNote) }
    var coursesCsv by rememberSaveable(profile.courses) { mutableStateOf(profile.courses.joinToString("、")) }
    var defaultStudyFolder by rememberSaveable(profile.defaultStudyFolder) { mutableStateOf(profile.defaultStudyFolder) }
    var quietHours by rememberSaveable(profile.quietHours) { mutableStateOf(profile.quietHours) }
    var quietDuringFullscreen by rememberSaveable(profile.quietDuringFullscreen) { mutableStateOf(profile.quietDuringFullscreen) }
    var nightIdleMaintenance by rememberSaveable(profile.nightIdleMaintenance) { mutableStateOf(profile.nightIdleMaintenance) }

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "个人资料",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp),
        )

        VelaCard(contentPadding = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = identityNote,
                    onValueChange = { identityNote = it.take(200) },
                    label = { Text("身份与常用称呼") },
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
                    placeholder = { Text("用顿号或逗号隔开，例如：操作系统、高数、考研英语") },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 3,
                    shape = RoundedCornerShape(10.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = defaultStudyFolder,
                    onValueChange = { defaultStudyFolder = it.take(120) },
                    label = { Text("默认资料目录") },
                    placeholder = { Text("Documents/Vela") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Text(
            text = "免打扰与静默",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp),
        )

        VelaCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = quietHours,
                    onValueChange = { quietHours = it.take(40) },
                    label = { Text("夜间免打扰时段") },
                    placeholder = { Text("23:00 - 07:30") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { quietDuringFullscreen = !quietDuringFullscreen }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "全屏看视频或游戏时暂不提醒",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Switch(
                        checked = quietDuringFullscreen,
                        onCheckedChange = { quietDuringFullscreen = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.surfaceCard,
                            checkedTrackColor = colors.brandPrimary,
                        ),
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { nightIdleMaintenance = !nightIdleMaintenance }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "夜间充电空闲时自动整理记录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Switch(
                        checked = nightIdleMaintenance,
                        onCheckedChange = { nightIdleMaintenance = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.surfaceCard,
                            checkedTrackColor = colors.brandPrimary,
                        ),
                    )
                }
            }
        }

        Button(
            onClick = {
                memoryStore.updateBasicProfile(
                    identityNote = identityNote,
                    coursesCsv = coursesCsv,
                    defaultStudyFolder = defaultStudyFolder.ifBlank { "Documents/Vela" },
                )
                memoryStore.updateQuietPreferences(
                    quietHours = quietHours.ifBlank { "23:00 - 07:30" },
                    quietDuringFullscreen = quietDuringFullscreen,
                    nightIdleMaintenance = nightIdleMaintenance,
                )
                Toast.makeText(context, "资料与偏好已保存", Toast.LENGTH_SHORT).show()
            },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.brandPrimary,
                contentColor = if (colors.isDark) colors.bgCanvas else colors.surfaceCard,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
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
