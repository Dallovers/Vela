package com.dallovers.phoneagent.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.PhoneFolderPicker
import com.dallovers.phoneagent.WorkspacePaths
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Independent secondary page for「文件与文件夹」settings: picks the active workspace and lets the
 * owner add, rename or remove one in place — no jumping to the Files tab and no nested dialogs.
 */
@Composable
fun WorkspaceSettingsScreen(
    controller: AgentController,
    state: AgentState,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var notice by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    var confirmRemoveId by rememberSaveable { mutableStateOf<String?>(null) }

    if (showFolderPicker) {
        PhoneFolderPicker(
            controller = controller,
            onDismiss = {
                showFolderPicker = false
                error = ""
            },
            onChosen = {
                showFolderPicker = false
                notice = "已添加选中的手机文件夹"
                error = ""
            },
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "工作区",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp),
        )
        VelaCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                state.workspaces.forEachIndexed { index, item ->
                    val active = item.id == state.activeWorkspaceId
                    val expanded = expandedId == item.id
                    if (index > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = active,
                                role = Role.RadioButton,
                                onClick = {
                                    runCatching { controller.chooseWorkspace(item.id) }
                                        .onSuccess {
                                            notice = "已切换到「${item.name}」"
                                            error = ""
                                        }
                                        .onFailure {
                                            error = it.message ?: "切换失败"
                                            notice = ""
                                        }
                                },
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (active || item.phone != null) {
                                Text(
                                    text = if (active) "正在使用" else "手机里的文件夹",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        if (item.id != WorkspacePaths.DEFAULT) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable(role = Role.Button) {
                                        expandedId = if (expanded) null else item.id
                                        if (!expanded) {
                                            renameText = item.name
                                            confirmRemoveId = null
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentGlyph(
                                    if (expanded) "chevron_up" else "more",
                                    color = colors.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else if (active) {
                            AgentGlyph("check", color = colors.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (expanded && item.id != WorkspacePaths.DEFAULT) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = renameText,
                                    onValueChange = { renameText = it.take(40) },
                                    singleLine = true,
                                    label = { Text("工作区名称") },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        error = ""
                                        controller.renameWorkspace(item.id, renameText)
                                            .onSuccess {
                                                notice = "名称已保存"
                                                expandedId = null
                                            }
                                            .onFailure { error = it.message ?: "改名失败" }
                                    },
                                    enabled = renameText.isNotBlank(),
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("保存名称") }
                            }
                            if (confirmRemoveId == item.id) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.outlineSubtle),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "只从列表里移除「${item.name}」，里面的文件不会被删掉。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textPrimary,
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                        ) {
                                            TextButton(onClick = { confirmRemoveId = null }) { Text("保留") }
                                            TextButton(
                                                onClick = {
                                                    error = ""
                                                    controller.deleteWorkspace(item.id)
                                                        .onSuccess {
                                                            notice = "已移除，里面的文件还在手机上"
                                                            confirmRemoveId = null
                                                            expandedId = null
                                                        }
                                                        .onFailure { error = it.message ?: "移除失败" }
                                                },
                                            ) { Text("移除工作区", color = colors.danger) }
                                        }
                                    }
                                }
                            } else {
                                TextButton(
                                    onClick = { confirmRemoveId = item.id },
                                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                                ) { Text("移除工作区", color = colors.danger) }
                            }
                        }
                    }
                }
            }
        }
        Text(
            text = "新对话和文件页会使用当前工作区；已有对话保持原来的位置。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        Text(
            text = "添加工作区",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
        )
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            OutlinedButton(
                onClick = {
                    error = ""
                    showFolderPicker = true
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("从手机里选一个文件夹") }
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it.take(40) },
                singleLine = true,
                label = { Text("新工作区名称") },
                placeholder = { Text("例如：课程资料") },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    error = ""
                    controller.createWorkspace(newName)
                        .onSuccess {
                            notice = "已创建「${newName.trim()}」"
                            newName = ""
                        }
                        .onFailure { error = it.message ?: "创建失败" }
                },
                enabled = newName.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("创建工作区") }
        }
        if (error.isNotBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (notice.isNotBlank()) {
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Spacer(Modifier.size(16.dp))
    }
}
