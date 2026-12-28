package com.dallovers.phoneagent.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.WorkspaceFilesPage
import com.dallovers.phoneagent.autonomy.BackupResult
import com.dallovers.phoneagent.autonomy.FeedbackKind
import com.dallovers.phoneagent.autonomy.ImapMailConfig
import com.dallovers.phoneagent.autonomy.ImapMailReader
import com.dallovers.phoneagent.autonomy.ImapReadResult
import com.dallovers.phoneagent.autonomy.MailAccountConfig
import com.dallovers.phoneagent.autonomy.MailAccountStore
import com.dallovers.phoneagent.autonomy.MemorySource
import com.dallovers.phoneagent.autonomy.OwnerMemoryBackupCodec
import com.dallovers.phoneagent.autonomy.ProposalFeedbackTracker
import com.dallovers.phoneagent.autonomy.SafetyDecisionTracker
import com.dallovers.phoneagent.autonomy.SafetyHabitAdvisor
import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.ShortTermMemoryItem
import com.dallovers.phoneagent.autonomy.ShortTermMemoryStore
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerHabitRule
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaFloatingNavBarBottomClearance
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaFormSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.components.VelaSheetAction
import com.dallovers.phoneagent.ui.proactive.WeChatClawBotSheet
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaPillChoice
import com.dallovers.phoneagent.ui.settings.VelaRow
import com.dallovers.phoneagent.ui.settings.VelaStatHeader
import com.dallovers.phoneagent.ui.settings.VelaSwitchRow
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    safetyDecisionTracker: SafetyDecisionTracker? = null,
    safetyHabitAdvisor: SafetyHabitAdvisor? = null,
    mailAccountStore: MailAccountStore? = null,
) {
    val colors = VelaThemeTokens.colors
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    var fileCount by remember { mutableIntStateOf(0) }
    var shortTermTick by remember { mutableIntStateOf(0) }
    val shortTermCount = remember(shortTermTick) { shortTermMemoryStore.all().size }
    val memoryEntries = profile.courses.size + profile.habitRules.size + profile.appRules.size +
        shortTermCount + if (profile.identityNote.isNotBlank()) 1 else 0
    val totalEntries = fileCount + memoryEntries

    Column(modifier = modifier.fillMaxSize().background(colors.bgCanvas)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp),
        ) {
            Text(
                text = "文件与记忆",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.padding(start = 2.dp, bottom = 10.dp),
            )
            VelaStatHeader(
                value = totalEntries.toString(),
                label = "全部资料",
                caption = "$fileCount 份文件 · $memoryEntries 条记忆",
            )
            Spacer(Modifier.height(12.dp))
            VelaSegmentedControl(
                options = listOf("我的文件", "主人记忆"),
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
                    onFileCountChanged = { fileCount = it },
                )
            }
        } else {
            OwnerMemoryPanel(
                memoryStore = memoryStore,
                shortTermMemoryStore = shortTermMemoryStore,
                feedbackTracker = feedbackTracker,
                safetyDecisionTracker = safetyDecisionTracker,
                safetyHabitAdvisor = safetyHabitAdvisor,
                mailAccountStore = mailAccountStore,
                onShortTermChanged = { shortTermTick++ },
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
    safetyDecisionTracker: SafetyDecisionTracker?,
    safetyHabitAdvisor: SafetyHabitAdvisor?,
    mailAccountStore: MailAccountStore?,
    modifier: Modifier = Modifier,
    onShortTermChanged: () -> Unit = {},
) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val defaultTracker = remember(context) {
        SafetyDecisionTracker(File(context.filesDir, "vela_safety_decisions.json"))
    }
    val defaultAdvisor = remember(context, safetyDecisionTracker) {
        SafetyHabitAdvisor(
            tracker = safetyDecisionTracker ?: defaultTracker,
            storageFile = File(context.filesDir, "vela_safety_habits.json"),
        )
    }
    val advisor = safetyHabitAdvisor ?: defaultAdvisor

    var memoryTick by remember { mutableIntStateOf(0) }
    val shortTermItems = remember(memoryTick) { shortTermMemoryStore.all() }
    val noiseInsights = remember(memoryTick) { feedbackTracker.detectNoiseInsights() }
    val habitSuggestions = remember(memoryTick, profile) { advisor.suggestions(profile) }
    LaunchedEffect(memoryTick) { onShortTermChanged() }

    var editingProfile by remember { mutableStateOf(false) }
    var editingCourses by remember { mutableStateOf(false) }
    var addingHabit by remember { mutableStateOf(false) }
    var addingShortTerm by remember { mutableStateOf(false) }
    var editingShortTerm by remember { mutableStateOf<ShortTermMemoryItem?>(null) }
    var promotingShortTerm by remember { mutableStateOf<Pair<ShortTermMemoryItem, String>?>(null) }
    var pendingDeleteHabit by remember { mutableStateOf<OwnerHabitRule?>(null) }
    var pendingDeleteShortTerm by remember { mutableStateOf<ShortTermMemoryItem?>(null) }
    var confirmClearShortTerm by remember { mutableStateOf(false) }
    var confirmRestoreSources by remember { mutableStateOf(false) }
    var protectedRuleExplain by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showExportBackup by remember { mutableStateOf(false) }
    var showImportBackup by remember { mutableStateOf(false) }
    var importDraft by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf("") }
    var flash by remember { mutableStateOf<String?>(null) }

    val mailStore = mailAccountStore ?: remember(context) {
        MailAccountStore(File(context.filesDir, "vela_mail_account.json"))
    }
    val mailConfigState = mailStore.config()
    var showMailConfig by remember { mutableStateOf(false) }
    var showWeChatBotSheet by remember { mutableStateOf(false) }
    var weChatBotTick by remember { mutableIntStateOf(0) }
    var mailProviderDraft by remember { mutableStateOf(mailConfigState.provider) }
    var mailHostDraft by remember { mutableStateOf(mailConfigState.host) }
    var mailEmailDraft by remember { mutableStateOf(mailConfigState.email) }
    var mailAuthDraft by remember { mutableStateOf("") }
    var mailEnabledDraft by remember { mutableStateOf(mailConfigState.enabled) }
    var mailTestResult by remember { mutableStateOf("") }
    var mailTesting by remember { mutableStateOf(false) }
    val mailScope = rememberCoroutineScope()

    fun saveCourses(courses: List<String>) {
        memoryStore.updateBasicProfile(
            profile.identityNote,
            courses.distinct().take(20).joinToString("、"),
            profile.defaultStudyFolder,
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = VelaFloatingNavBarClearance),
        ) {
            // ── 关于你 ────────────────────────────────────────────────
            VelaGroupLabel(text = "关于你", topPadding = 14.dp)
            VelaRow(
                glyph = "user",
                title = profile.identityNote.ifBlank { "还没填写称呼和背景" },
                titleColor = if (profile.identityNote.isBlank()) colors.textSecondary else colors.textPrimary,
                subtitle = if (profile.defaultStudyFolder.isNotBlank()) "默认目录 · ${profile.defaultStudyFolder}" else null,
                onClick = { editingProfile = true },
            )
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "spark",
                title = "关注课程",
                value = profile.courses.size.toString(),
                onClick = { editingCourses = true },
            )
            if (profile.courses.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 35.dp, bottom = 8.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    profile.courses.forEach { course ->
                        Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(course, style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .clickable { saveCourses(profile.courses.filterNot { it == course }) }
                                        .semantics { contentDescription = "移除课程 $course" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(11.dp))
                                }
                            }
                        }
                    }
                }
            }

            // ── 近期在忙 ──────────────────────────────────────────────
            MemoryGroupHeader(title = "近期在忙", actionLabel = "记一条", onAction = { addingShortTerm = true })
            if (shortTermItems.isEmpty()) {
                Text(
                    text = "还没有记下近期的事",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 10.dp),
                )
            } else {
                shortTermItems.forEachIndexed { index, item ->
                    VelaRow(
                        title = item.content,
                        subtitle = "${item.topic.ifBlank { "近况" }} · ${MemorySource.display(item.source)} · ${formatForgettingHint(item.expiresAt)}",
                        onClick = { editingShortTerm = item },
                        trailing = {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable { pendingDeleteShortTerm = item }
                                    .semantics { contentDescription = "删除近期事项" },
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                            }
                        },
                    )
                    if (index < shortTermItems.lastIndex) VelaHairline()
                }
            }

            // ── 个人习惯规则 ──────────────────────────────────────────
            MemoryGroupHeader(title = "个人习惯规则", actionLabel = "新增", onAction = { addingHabit = true })
            if (profile.habitRules.isEmpty()) {
                Text(
                    text = "比如：学习通发新作业 → 在副屏读题并整理要点",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 10.dp),
                )
            } else {
                profile.habitRules.forEachIndexed { index, habit ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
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
                                )
                                Text(
                                    text = "→ ${habit.actionText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 2,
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

            // ── 安全与隐私边界 ────────────────────────────────────────
            VelaGroupLabel(text = "安全与隐私边界", topPadding = 24.dp)
            if (habitSuggestions.isNotEmpty()) {
                habitSuggestions.forEach { suggestion ->
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = suggestion.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            Text(
                                text = suggestion.actionLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.accentBlue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        advisor.apply(suggestion, memoryStore)
                                        memoryTick++
                                    }
                                    .padding(vertical = 10.dp),
                            )
                            Text(
                                text = "暂不",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        advisor.dismiss(suggestion)
                                        memoryTick++
                                    }
                                    .padding(vertical = 10.dp),
                            )
                        }
                    }
                }
            }
            ApprovalPolicyMode.entries.forEachIndexed { index, mode ->
                val selected = profile.approvalMode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { memoryStore.setApprovalMode(mode) },
                        )
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = mode.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        AgentGlyph("check", color = colors.accentBlue, modifier = Modifier.size(17.dp))
                    }
                }
                if (index < ApprovalPolicyMode.entries.lastIndex) VelaHairline()
            }
            VelaRow(
                glyph = "lock",
                title = "敏感文件读取保护",
                titleWeight = FontWeight.Medium,
                value = "已开启",
            )
            if (profile.appRules.isNotEmpty()) {
                VelaHairline()
                Text(
                    text = "应用规则",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                )
                profile.appRules.forEach { rule ->
                    val protectedApp = SensitiveAppShield.isProtectedRule(rule.appName, rule.packageHint)
                    val explain = if (protectedApp) SensitiveAppShield.ruleExplanationFor(rule.appName, rule.packageHint) else ""
                    VelaRow(
                        glyph = "shield",
                        title = rule.appName,
                        subtitle = if (protectedApp) "固定保护 · 不自动操控" else null,
                        onClick = {
                            if (protectedApp) {
                                protectedRuleExplain = rule.appName to explain
                            } else {
                                memoryStore.cycleAppRulePolicy(rule.id)
                            }
                        },
                        trailing = {
                            Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated) {
                                Text(
                                    text = if (protectedApp) "已保护" else rule.policy.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (protectedApp) colors.danger else colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        },
                    )
                }
            }
            if (noiseInsights.isNotEmpty()) {
                VelaHairline()
                Text(
                    text = "已收进简报的来源",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                )
                noiseInsights.forEach { insight ->
                    val topic = insight.topic.ifBlank { "主动建议" }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${insight.sourceApp} · $topic", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                            Text("连续忽略 ${insight.dismissedInARow} 次", style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = colors.textSecondary)
                        }
                        Text(
                            text = "恢复提醒",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accentBlue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    feedbackTracker.record(insight.sourceApp, insight.topic, FeedbackKind.APPROVED)
                                    memoryTick++
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            // ── 备份与清理 ────────────────────────────────────────────
            VelaGroupLabel(text = "备份与清理", topPadding = 24.dp)
            VelaRow(glyph = "file", title = "导出记忆备份", onClick = { showExportBackup = true })
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "copy",
                title = "从备份恢复",
                onClick = {
                    importDraft = ""
                    importError = ""
                    showImportBackup = true
                },
            )
            VelaHairline(startIndent = 35.dp)
            VelaRow(glyph = "bell", title = "恢复被我静音的提醒", onClick = { confirmRestoreSources = true })
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "close",
                title = "清空近期在忙",
                titleColor = colors.danger,
                onClick = { confirmClearShortTerm = true },
            )

            // ── 连接 ──────────────────────────────────────────────────
            VelaGroupLabel(text = "连接", topPadding = 24.dp)
            VelaRow(
                glyph = "send",
                title = "连接邮箱",
                subtitle = if (mailConfigState.enabled && mailConfigState.email.isNotBlank()) {
                    "已开启 · ${mailConfigState.email}"
                } else {
                    "未开启"
                },
                onClick = {
                    val current = mailStore.config()
                    mailProviderDraft = current.provider
                    mailHostDraft = current.host
                    mailEmailDraft = current.email
                    mailEnabledDraft = current.enabled
                    mailAuthDraft = ""
                    mailTestResult = ""
                    showMailConfig = true
                },
            )
            VelaHairline(startIndent = 35.dp)
            val appForWeChat = context.applicationContext as? AgentApplication
            val weChatConfig = remember(weChatBotTick) { appForWeChat?.weChatBotAccountStore?.config() }
            val weChatBound = remember(weChatBotTick) {
                weChatConfig?.botId?.isNotBlank() == true && !appForWeChat?.weChatBotAccountStore?.loadBotToken().isNullOrBlank()
            }
            VelaRow(
                glyph = "chat",
                title = "微信官方助手",
                subtitle = when {
                    weChatBound && weChatConfig?.enabled == true -> "已连接"
                    weChatBound -> "已暂停同步"
                    else -> "未绑定"
                },
                onClick = { showWeChatBotSheet = true },
            )
            Spacer(Modifier.height(8.dp))
        }

        VelaFloatingToast(
            message = flash,
            onDismiss = { flash = null },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    if (editingProfile) {
        var note by remember { mutableStateOf(profile.identityNote) }
        var folder by remember { mutableStateOf(profile.defaultStudyFolder) }
        VelaFormSheet(
            title = "编辑资料",
            confirmLabel = "保存资料",
            onDismiss = { editingProfile = false },
            onConfirm = {
                memoryStore.updateBasicProfile(note, profile.courses.joinToString("、"), folder)
                editingProfile = false
            },
        ) {
            VelaGroupedField(
                value = note,
                onValueChange = { note = it.take(200) },
                placeholder = "如：大三，叫我小陈",
                label = "称呼与个人背景",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
            )
            VelaGroupedField(
                value = folder,
                onValueChange = { folder = it.take(120) },
                placeholder = "Documents/Vela",
                label = "默认学习目录",
            )
        }
    }

    if (editingCourses) {
        var draft by remember { mutableStateOf(profile.courses.joinToString("、")) }
        VelaFormSheet(
            title = "关注课程",
            confirmLabel = "保存课程",
            onDismiss = { editingCourses = false },
            onConfirm = {
                saveCourses(parseCourses(draft))
                editingCourses = false
            },
        ) {
            VelaGroupedField(
                value = draft,
                onValueChange = { draft = it.take(240) },
                placeholder = "高数、数据结构、英语",
                label = "课程或主题（用顿号隔开）",
                singleLine = false,
                minLines = 3,
                maxLines = 5,
            )
        }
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
                addingHabit = false
            },
            confirmEnabled = trigger.isNotBlank() && action.isNotBlank(),
        ) {
            VelaGroupedField(
                value = trigger,
                onValueChange = { trigger = it.take(80) },
                placeholder = "学习通弹出作业提醒",
                label = "当发生什么",
            )
            VelaGroupedField(
                value = action,
                onValueChange = { action = it.take(120) },
                placeholder = "在副屏查看题目并整理要点",
                label = "希望 Vela 怎么做",
            )
        }
    }

    if (addingShortTerm) {
        var text by remember { mutableStateOf("") }
        VelaFormSheet(
            title = "记一条近况",
            confirmLabel = "记住",
            onDismiss = { addingShortTerm = false },
            onConfirm = {
                if (text.isNotBlank()) {
                    shortTermMemoryStore.add(
                        ShortTermMemoryItem(
                            content = text.trim(),
                            topic = "近况",
                            expiresAt = System.currentTimeMillis() + 5L * DAY_MS,
                            source = MemorySource.MANUAL,
                        ),
                    )
                    memoryTick++
                    addingShortTerm = false
                }
            },
            confirmEnabled = text.isNotBlank(),
        ) {
            VelaGroupedField(
                value = text,
                onValueChange = { text = it.take(160) },
                placeholder = "下周二考高数",
                label = "近期事项",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
            )
        }
    }

    editingShortTerm?.let { item ->
        var draftText by remember(item.content) { mutableStateOf(item.content) }
        var keepDays by remember(item.content) { mutableIntStateOf(remainingDays(item.expiresAt)) }
        VelaFormSheet(
            title = "编辑近况",
            confirmLabel = "保存",
            onDismiss = { editingShortTerm = null },
            onConfirm = {
                if (draftText.isNotBlank()) {
                    shortTermMemoryStore.update(
                        item.content,
                        item.copy(
                            content = draftText.trim(),
                            expiresAt = System.currentTimeMillis() + keepDays * DAY_MS,
                        ),
                    )
                    memoryTick++
                    editingShortTerm = null
                }
            },
            confirmEnabled = draftText.isNotBlank(),
        ) {
            Text(
                text = "来源 · ${MemorySource.display(item.source)}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
            VelaGroupedField(
                value = draftText,
                onValueChange = { draftText = it.take(160) },
                placeholder = "事项内容",
                label = "内容",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
            )
            Text(
                text = "保留时间",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(3, 5, 7, 14, 30).forEach { days ->
                    VelaPillChoice(
                        label = "$days 天",
                        selected = keepDays == days,
                        onClick = { keepDays = days },
                    )
                }
            }
            Text(
                text = "转成长期关注",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.accentBlue,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable {
                        editingShortTerm = null
                        promotingShortTerm = item to suggestLongTermTopic(item.topic, draftText)
                    }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
            )
        }
    }

    promotingShortTerm?.let { (item, suggested) ->
        var longTermName by remember(item.content) { mutableStateOf(suggested) }
        VelaFormSheet(
            title = "转成长期关注",
            confirmLabel = "保存为长期关注",
            onDismiss = { promotingShortTerm = null },
            onConfirm = {
                if (longTermName.isNotBlank()) {
                    saveCourses(profile.courses + longTermName.trim())
                    shortTermMemoryStore.remove(item.content)
                    memoryTick++
                    promotingShortTerm = null
                }
            },
            confirmEnabled = longTermName.isNotBlank(),
        ) {
            VelaGroupedField(
                value = longTermName,
                onValueChange = { longTermName = it.take(20) },
                placeholder = "如：线性代数、攀登杯",
                label = "长期关注名称",
            )
        }
    }

    protectedRuleExplain?.let { (appName, reason) ->
        VelaActionSheet(
            title = "为什么不自动操控$appName？",
            message = reason,
            actions = emptyList(),
            cancelLabel = "知道了",
            onDismiss = { protectedRuleExplain = null },
        )
    }

    pendingDeleteShortTerm?.let { item ->
        VelaActionSheet(
            title = "删除这条近况？",
            message = "会从本机删掉「${item.content.take(28)}」，其他资料和习惯不受影响。",
            actions = listOf(
                VelaSheetAction(label = "删除这条近况", destructive = true) {
                    shortTermMemoryStore.remove(item.content)
                    memoryTick++
                    pendingDeleteShortTerm = null
                },
            ),
            onDismiss = { pendingDeleteShortTerm = null },
        )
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

    if (confirmClearShortTerm) {
        VelaActionSheet(
            title = "清空近期在忙？",
            message = "本机保存的近期事项会全部删除，资料和习惯不受影响。",
            actions = listOf(
                VelaSheetAction(label = "清空近期在忙", destructive = true) {
                    shortTermMemoryStore.clear()
                    memoryTick++
                    confirmClearShortTerm = false
                },
            ),
            onDismiss = { confirmClearShortTerm = false },
        )
    }

    if (confirmRestoreSources) {
        VelaActionSheet(
            title = "恢复被我静音的提醒？",
            message = "之前静音的来源会重新提醒你，已经记住的资料不会丢。",
            actions = listOf(
                VelaSheetAction(label = "恢复提醒") {
                    feedbackTracker.clear()
                    memoryTick++
                    confirmRestoreSources = false
                },
            ),
            onDismiss = { confirmRestoreSources = false },
        )
    }

    if (showExportBackup) {
        val backupText = remember(profile, shortTermItems) {
            OwnerMemoryBackupCodec.export(profile, shortTermItems)
        }
        VelaFormSheet(
            title = "导出记忆备份",
            confirmLabel = "复制备份",
            onDismiss = { showExportBackup = false },
            onConfirm = {
                clipboard.setText(AnnotatedString(backupText))
                showExportBackup = false
                flash = "备份已复制，粘贴到备忘录保存即可"
            },
        ) {
            Text(
                text = "只含课程、习惯、安全边界和近期事项，不含聊天原文。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            VelaGroupedField(
                value = backupText,
                onValueChange = {},
                placeholder = "",
                singleLine = false,
                minLines = 6,
                maxLines = 8,
            )
        }
    }

    if (showImportBackup) {
        VelaFormSheet(
            title = "从备份恢复",
            confirmLabel = "恢复记忆",
            onDismiss = { showImportBackup = false },
            onConfirm = {
                when (val result = OwnerMemoryBackupCodec.parse(importDraft)) {
                    is BackupResult.Success -> {
                        memoryStore.replaceFromBackup(result.payload.profile)
                        shortTermMemoryStore.replaceAll(result.payload.shortTermMemories)
                        memoryTick++
                        importError = ""
                        showImportBackup = false
                        flash = "已从备份恢复"
                    }
                    is BackupResult.Invalid -> importError = result.reason
                }
            },
            confirmEnabled = importDraft.isNotBlank(),
        ) {
            Text(
                text = "恢复后，本机现有的课程、习惯和近期事项会被替换。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            VelaGroupedField(
                value = importDraft,
                onValueChange = {
                    importDraft = it
                    importError = ""
                },
                placeholder = "粘贴备份内容",
                singleLine = false,
                minLines = 4,
                maxLines = 8,
            )
            if (importError.isNotBlank()) {
                Text(
                    text = importError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
        }
    }

    if (showMailConfig) {
        val hostForConfig = if (mailProviderDraft == MailAccountConfig.PROVIDER_CUSTOM) {
            mailHostDraft.trim()
        } else {
            MailAccountStore.defaultsFor(mailProviderDraft).first
        }
        VelaFormSheet(
            title = "连接邮箱",
            confirmLabel = "保存设置",
            onDismiss = { showMailConfig = false },
            onConfirm = {
                mailStore.saveConfig(
                    MailAccountConfig(
                        provider = mailProviderDraft,
                        host = hostForConfig,
                        port = 993,
                        email = mailEmailDraft.trim(),
                        enabled = mailEnabledDraft,
                    )
                )
                val code = mailAuthDraft.trim()
                val saved = if (code.isNotEmpty()) mailStore.saveAuthCode(code) else true
                mailAuthDraft = ""
                showMailConfig = false
                flash = if (saved) "邮箱设置已保存" else "授权码没能安全保存，下次需要重新输入"
            },
            confirmEnabled = mailEmailDraft.isNotBlank() && hostForConfig.isNotBlank(),
        ) {
            Text(
                text = "只读取新邮件要点，不会把原邮件标成已读。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    MailAccountConfig.PROVIDER_QQ to "QQ 邮箱",
                    MailAccountConfig.PROVIDER_163 to "163 邮箱",
                    MailAccountConfig.PROVIDER_CUSTOM to "其他邮箱",
                ).forEach { (id, label) ->
                    VelaPillChoice(
                        label = label,
                        selected = mailProviderDraft == id,
                        onClick = {
                            mailProviderDraft = id
                            mailHostDraft = MailAccountStore.defaultsFor(id).first
                        },
                    )
                }
            }
            VelaGroupedField(
                value = mailEmailDraft,
                onValueChange = { mailEmailDraft = it.take(120) },
                placeholder = "name@example.com",
                label = "邮箱地址",
            )
            if (mailProviderDraft == MailAccountConfig.PROVIDER_CUSTOM) {
                VelaGroupedField(
                    value = mailHostDraft,
                    onValueChange = { mailHostDraft = it.take(120) },
                    placeholder = "imap.qq.com",
                    label = "收件服务器",
                )
            }
            VelaGroupedField(
                value = mailAuthDraft,
                onValueChange = { mailAuthDraft = it.take(120) },
                placeholder = "邮箱设置里生成的专用密码",
                label = "邮箱授权码",
                visualTransformation = PasswordVisualTransformation(),
            )
            VelaSwitchRow(
                title = "开启邮箱提醒",
                checked = mailEnabledDraft,
                onCheckedChange = { mailEnabledDraft = it },
            )
            VelaCapsuleButton(
                text = if (mailTesting) "正在测试…" else "测试连接",
                onClick = {
                    val code = mailAuthDraft.ifBlank { mailStore.loadAuthCode().orEmpty() }
                    mailTesting = true
                    mailTestResult = "正在连接邮箱…"
                    mailScope.launch {
                        val result = withContext(Dispatchers.IO) {
                            ImapMailReader().read(
                                ImapMailConfig(
                                    host = hostForConfig,
                                    port = 993,
                                    email = mailEmailDraft.trim(),
                                    authCode = code.trim(),
                                )
                            )
                        }
                        mailTesting = false
                        mailTestResult = when (result) {
                            is ImapReadResult.Success ->
                                "连接正常，读到 ${result.messages.size} 封未读邮件，原邮箱状态没变"
                            is ImapReadResult.Failure -> result.reason
                        }
                    }
                },
                enabled = !mailTesting && mailEmailDraft.isNotBlank() && hostForConfig.isNotBlank() &&
                    (mailAuthDraft.isNotBlank() || mailStore.loadAuthCode() != null),
                primary = false,
                modifier = Modifier.fillMaxWidth(),
            )
            if (mailTestResult.isNotBlank()) {
                Text(
                    text = mailTestResult,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }

    if (showWeChatBotSheet) {
        WeChatClawBotSheet(
            onDismiss = {
                showWeChatBotSheet = false
                weChatBotTick++
            },
        )
    }
}

private val VelaFloatingNavBarClearance = VelaFloatingNavBarBottomClearance + 16.dp

@Composable
private fun MemoryGroupHeader(title: String, actionLabel: String, onAction: () -> Unit) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = colors.accentBlue,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onAction)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

private fun suggestLongTermTopic(topic: String, content: String): String {
    if (topic.isNotBlank() && topic != "近况") return topic.take(20)
    val withoutTime = content.trim()
        .replace(
            Regex("""^(?:今天|明天|后天|今晚|这周|下周[一二三四五六日天]?|周[一二三四五六日天]|最近|这几天|\d{1,2}月\d{1,2}日|\d{1,2}点)"""),
            "",
        )
        .trim(' ', '，', '：', ':', '的', '要', '在')
    return withoutTime.take(12).ifBlank { "关注事项" }
}

private fun remainingDays(expiresAt: Long): Int {
    if (expiresAt <= 0L) return 7
    return ((expiresAt - System.currentTimeMillis() + DAY_MS - 1) / DAY_MS)
        .coerceIn(1, 30).toInt()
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
