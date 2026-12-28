package com.dallovers.phoneagent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.PhoneFolderPicker
import com.dallovers.phoneagent.WorkspaceInfo
import com.dallovers.phoneagent.WorkspacePaths
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGlassPopover
import com.dallovers.phoneagent.ui.components.VelaGlassPopoverItem
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaSheetAction
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Independent secondary page for「文件与文件夹」settings: picks the active workspace and lets the
 * owner add, rename or remove one via iOS-style form/action sheets — no jumping to the Files tab.
 */
@Composable
fun WorkspaceSettingsScreen(
    controller: AgentController,
    state: AgentState,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var showCreateSheet by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var flash by remember { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf("") }
    var moreForId by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<WorkspaceInfo?>(null) }
    var confirmRemove by remember { mutableStateOf<WorkspaceInfo?>(null) }

    if (showFolderPicker) {
        PhoneFolderPicker(
            controller = controller,
            onDismiss = {
                showFolderPicker = false
                error = ""
            },
            onChosen = {
                showFolderPicker = false
                flash = "已添加选中的手机文件夹"
                error = ""
            },
        )
        return
    }

    Box(modifier = modifier.fillMaxSize().background(colors.bgCanvas)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 36.dp),
        ) {
            VelaGroupLabel(text = "工作区", topPadding = 4.dp)
            state.workspaces.forEachIndexed { index, item ->
                val active = item.id == state.activeWorkspaceId
                VelaRow(
                    glyph = if (item.phone != null) "phone" else "folder",
                    title = item.name,
                    subtitle = when {
                        active -> "正在使用"
                        item.phone != null -> "手机文件夹"
                        else -> null
                    },
                    titleWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    onClick = {
                        runCatching { controller.chooseWorkspace(item.id) }
                            .onSuccess {
                                flash = "已切换到「${item.name}」"
                                error = ""
                            }
                            .onFailure {
                                error = it.message ?: "切换失败"
                            }
                    },
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
                        ) {
                            if (active) {
                                AgentGlyph("check", color = colors.accentBlue, modifier = Modifier.size(16.dp))
                            }
                            if (item.id != WorkspacePaths.DEFAULT) {
                                Box {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) { moreForId = item.id }
                                            .semantics { contentDescription = "工作区操作" },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        AgentGlyph("more", color = colors.textSecondary, modifier = Modifier.size(16.dp))
                                    }
                                    VelaGlassPopover(
                                        expanded = moreForId == item.id,
                                        onDismissRequest = { moreForId = null },
                                        alignment = Alignment.TopEnd,
                                        minWidth = 170.dp,
                                    ) {
                                        VelaGlassPopoverItem(
                                            label = "重命名",
                                            onClick = {
                                                moreForId = null
                                                renameTarget = item
                                            },
                                            showDividerBelow = true,
                                        )
                                        VelaGlassPopoverItem(
                                            label = "移除工作区",
                                            destructive = true,
                                            onClick = {
                                                moreForId = null
                                                confirmRemove = item
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    },
                )
                if (index < state.workspaces.lastIndex) VelaHairline(startIndent = 35.dp)
            }

            VelaGroupLabel(text = "添加工作区", topPadding = 24.dp)
            VelaRow(
                glyph = "phone",
                title = "从手机里选文件夹",
                onClick = {
                    error = ""
                    showFolderPicker = true
                },
            )
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "plus",
                title = "新建工作区",
                onClick = {
                    error = ""
                    newName = ""
                    showCreateSheet = true
                },
            )

            if (error.isNotBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                    modifier = Modifier.padding(start = 4.dp, top = 14.dp),
                )
            }
        }

        VelaFloatingToast(
            message = flash,
            onDismiss = { flash = null },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    renameTarget?.let { item ->
        var renameText by remember(item.id) { mutableStateOf(item.name) }
        VelaFormSheet(
            title = "重命名工作区",
            confirmLabel = "保存名称",
            onDismiss = { renameTarget = null },
            onConfirm = {
                val target = renameText
                renameTarget = null
                error = ""
                controller.renameWorkspace(item.id, target)
                    .onSuccess { flash = "名称已保存" }
                    .onFailure { error = it.message ?: "改名失败" }
            },
            confirmEnabled = renameText.isNotBlank(),
        ) {
            VelaGroupedField(
                value = renameText,
                onValueChange = { renameText = it.take(40) },
                placeholder = "工作区名称",
                label = "名称",
            )
        }
    }

    if (showCreateSheet) {
        VelaFormSheet(
            title = "新建工作区",
            confirmLabel = "创建工作区",
            onDismiss = { showCreateSheet = false },
            onConfirm = {
                val name = newName.trim()
                showCreateSheet = false
                error = ""
                controller.createWorkspace(name)
                    .onSuccess { flash = "已创建「$name」" }
                    .onFailure { error = it.message ?: "创建失败" }
            },
            confirmEnabled = newName.isNotBlank(),
        ) {
            VelaGroupedField(
                value = newName,
                onValueChange = { newName = it.take(40) },
                placeholder = "比如：课程资料",
                label = "名称",
            )
        }
    }

    confirmRemove?.let { item ->
        VelaActionSheet(
            title = "移除工作区？",
            message = "只从列表移除「${item.name}」，里面的文件不会被删掉。",
            actions = listOf(
                VelaSheetAction(label = "移除工作区", destructive = true) {
                    error = ""
                    controller.deleteWorkspace(item.id)
                        .onSuccess { flash = "已移除，里面的文件还在手机上" }
                        .onFailure { error = it.message ?: "移除失败" }
                    confirmRemove = null
                },
            ),
            onDismiss = { confirmRemove = null },
        )
    }
}
