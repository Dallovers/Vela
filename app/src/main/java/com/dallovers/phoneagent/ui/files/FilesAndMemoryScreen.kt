package com.dallovers.phoneagent.ui.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import java.io.File
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.proactive.WeChatClawBotSheet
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
    safetyDecisionTracker: SafetyDecisionTracker? = null,
    safetyHabitAdvisor: SafetyHabitAdvisor? = null,
    mailAccountStore: MailAccountStore? = null,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = VelaSpacing.lg, end = VelaSpacing.lg, top = 12.dp, bottom = 6.dp),
        ) {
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
) {
    val profile by memoryStore.profile.collectAsStateWithLifecycle()
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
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

    var editingProfile by remember { mutableStateOf(false) }
    var editingCourses by remember { mutableStateOf(false) }
    var addingHabit by remember { mutableStateOf(false) }
    var addingShortTerm by remember { mutableStateOf(false) }
    var editingShortTerm by remember { mutableStateOf<ShortTermMemoryItem?>(null) }
    var promotingShortTerm by remember { mutableStateOf<Pair<ShortTermMemoryItem, String>?>(null) }
    var confirmClearShortTerm by remember { mutableStateOf(false) }
    var pendingDeleteShortTerm by remember { mutableStateOf<ShortTermMemoryItem?>(null) }
    var confirmRestoreSources by remember { mutableStateOf(false) }
    var protectedRuleExplain by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showExportBackup by remember { mutableStateOf(false) }
    var showImportBackup by remember { mutableStateOf(false) }
    var importDraft by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf("") }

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(VelaSpacing.lg),
    ) {
        // 1. Deep Ink Teal "Vela 认识的你" Hero Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.heroStart,
            shadowElevation = if (colors.isDark) 0.dp else 3.dp,
            border = if (colors.isDark) BorderStroke(1.dp, colors.outlineSubtle) else null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)))
                    .padding(VelaSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "Vela 认识的你",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            text = "已记 ${profile.courses.size} 门课 · ${profile.habitRules.size} 条习惯 · ${shortTermItems.size} 条近况 · 仅存本机",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                    Surface(
                        onClick = { editingProfile = true },
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "编辑",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                if (profile.identityNote.isNotBlank() || profile.defaultStudyFolder.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (profile.identityNote.isNotBlank()) {
                            Text(
                                text = profile.identityNote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.92f),
                            )
                        }
                        if (profile.defaultStudyFolder.isNotBlank()) {
                            Text(
                                text = "默认学习目录 · ${profile.defaultStudyFolder}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.68f),
                            )
                        }
                    }
                }

                // Built-in Courses Capsules
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    profile.courses.forEach { course ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White.copy(alpha = 0.14f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = course,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                )
                                Text(
                                    text = "×",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.7f),
                                    modifier = Modifier
                                        .clickable { saveCourses(profile.courses.filterNot { it == course }) }
                                        .semantics { contentDescription = "移除课程 $course" },
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = { editingCourses = true },
                        shape = RoundedCornerShape(999.dp),
                        color = colors.mintPulse.copy(alpha = 0.24f),
                    ) {
                        Text(
                            text = if (profile.courses.isEmpty()) "+ 添加关注课程" else "+ 管理课程",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFA7F3D0),
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // 2. "近期在忙" Timeline Card with Emerald Dots & Vertical Connector
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "近期在忙",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { addingShortTerm = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("+ 记一条", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
            if (shortTermItems.isEmpty()) {
                Text(
                    text = "暂时没有近期事项。你可以说“下周二考高数”，或点右上角手动记一条。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    shortTermItems.forEachIndexed { index, item ->
                        val isLast = index == shortTermItems.lastIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // Vertical timeline track
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(12.dp).fillMaxHeight(),
                            ) {
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(colors.mintPulse)
                                )
                                if (!isLast) {
                                    Box(
                                        Modifier
                                            .width(1.5.dp)
                                            .weight(1f)
                                            .background(colors.outlineSubtle)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(bottom = if (isLast) 2.dp else 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { editingShortTerm = item },
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = item.content,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                    )
                                    Text(
                                        text = "${item.topic.ifBlank { "近况" }} · ${MemorySource.display(item.source)} · ${formatForgettingHint(item.expiresAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { pendingDeleteShortTerm = item }
                                        .semantics { contentDescription = "删除近期事项" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Personal Habit Rules Card
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "个人习惯规则",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { addingHabit = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("+ 新增习惯", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
            if (profile.habitRules.isEmpty()) {
                Text(
                    text = "还没有保存习惯。比如：学习通发新作业 → 副屏读题并匹配课件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                profile.habitRules.forEachIndexed { idx, habit ->
                    if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("当：${habit.triggerText}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                            Text("就：${habit.actionText}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        Switch(
                            checked = habit.enabled,
                            onCheckedChange = { memoryStore.toggleHabitRule(habit.id, it) },
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { memoryStore.removeHabitRule(habit.id) }
                                .semantics { contentDescription = "删除习惯规则" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("close", color = colors.danger, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }

        // 4. "安全与隐私边界" High-Craft Card (No raw RadioButton form stack)
        VelaCard {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "安全与隐私边界",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "决定 Vela 什么时候可以自己动手、什么时候必须先问你。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            // Adaptive safety suggestions: hidden completely when there is nothing to ask.
            if (habitSuggestions.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                habitSuggestions.forEach { suggestion ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = suggestion.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    advisor.apply(suggestion, memoryStore)
                                    memoryTick++
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text(suggestion.actionLabel) }
                            TextButton(
                                onClick = {
                                    advisor.dismiss(suggestion)
                                    memoryTick++
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("暂不") }
                        }
                    }
                }
            }

            // Approval mode sleek selector tiles
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ApprovalPolicyMode.entries.forEach { mode ->
                    val selected = profile.approvalMode == mode
                    Surface(
                        onClick = { memoryStore.setApprovalMode(mode) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) colors.mintContainer else colors.surfaceElevated,
                        border = if (selected) BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.5f)) else null,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (selected) colors.mintPulse else colors.surfaceCard,
                                border = if (selected) null else BorderStroke(1.dp, colors.outlineSubtle),
                                modifier = Modifier.size(20.dp),
                            ) {
                                if (selected) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AgentGlyph("check", color = colors.onMintPulse, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = mode.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) colors.onMintContainer else colors.textPrimary,
                                )
                                Text(
                                    text = mode.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) colors.onMintContainer.copy(alpha = 0.8f) else colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)

            // Sensitive file read protection row (matches light reference)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceElevated,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AgentGlyph("lock", color = colors.brandPrimary, modifier = Modifier.size(18.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("敏感文件读取保护", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    Text("密码 / 证件 / 密钥等文件读取前强制询问", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.mintPulse,
                ) {
                    Text(
                        text = "已开启",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onMintPulse,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            if (profile.appRules.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Text("应用规则", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                profile.appRules.forEach { rule ->
                    val protectedApp = SensitiveAppShield.isProtectedRule(rule.appName, rule.packageHint)
                    val explain = if (protectedApp) SensitiveAppShield.ruleExplanationFor(rule.appName, rule.packageHint) else ""
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(rule.appName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                            Text(
                                text = if (protectedApp) "固定保护 · 不自动操控" else rule.policy.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (protectedApp) colors.danger else colors.textSecondary,
                            )
                            if (explain.isNotEmpty()) {
                                Text(
                                    text = explain,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        Surface(
                            onClick = {
                                if (protectedApp) {
                                    protectedRuleExplain = rule.appName to explain
                                } else {
                                    memoryStore.cycleAppRulePolicy(rule.id)
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (protectedApp) colors.dangerContainer else colors.surfaceElevated,
                        ) {
                            Text(
                                text = if (protectedApp) "已保护" else "切换",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (protectedApp) colors.danger else colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            if (noiseInsights.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Text("已收进简报的来源", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                noiseInsights.forEach { insight ->
                    val topic = insight.topic.ifBlank { "主动建议" }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${insight.sourceApp} · $topic", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                            Text("连续忽略 ${insight.dismissedInARow} 次后，Vela 暂时只放进简报。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        TextButton(onClick = {
                            feedbackTracker.record(insight.sourceApp, insight.topic, FeedbackKind.APPROVED)
                            memoryTick++
                        }) { Text("恢复提醒") }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { confirmClearShortTerm = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) { Text("清空「近期在忙」", style = MaterialTheme.typography.labelMedium) }
                TextButton(
                    onClick = { confirmRestoreSources = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) { Text("恢复被我静音的提醒", style = MaterialTheme.typography.labelMedium) }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { showExportBackup = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) { Text("导出记忆备份", style = MaterialTheme.typography.labelMedium) }
                TextButton(
                    onClick = {
                        importDraft = ""
                        importError = ""
                        showImportBackup = true
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) { Text("从备份恢复", style = MaterialTheme.typography.labelMedium) }
            }
        }

        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "连接邮箱（只看不消红点）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "只帮你看新邮件重点，不会把原邮箱标成已读",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                TextButton(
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
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("配置", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                text = if (mailConfigState.enabled && mailConfigState.email.isNotBlank()) {
                    "已开启 · ${mailConfigState.email} · 只看不标记"
                } else {
                    "尚未开启，开启后只把新邮件要点安静记下来"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        val appForWeChat = context.applicationContext as? AgentApplication
        val weChatConfig = remember(weChatBotTick) { appForWeChat?.weChatBotAccountStore?.config() }
        val weChatBound = remember(weChatBotTick) {
            weChatConfig?.botId?.isNotBlank() == true && !appForWeChat?.weChatBotAccountStore?.loadBotToken().isNullOrBlank()
        }
        VelaCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "微信官方助手（安全直连）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "走微信官方机器人通道，不碰微信界面、不触发风控、不消红点",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                TextButton(
                    onClick = { showWeChatBotSheet = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (weChatBound) "管理" else "扫码绑定",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(
                text = when {
                    weChatBound && weChatConfig?.enabled == true ->
                        "已连接 · 在微信里转发文件、聊天或图片给助手，Vela 会自动帮你整理"
                    weChatBound ->
                        "已连接（已暂停同步）· 点「管理」随时恢复"
                    else ->
                        "未绑定 · 扫一次官方二维码即可在微信里直接发文件/收简报"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        if (showWeChatBotSheet) {
            WeChatClawBotSheet(
                onDismiss = {
                    showWeChatBotSheet = false
                    weChatBotTick++
                },
            )
        }

        Spacer(Modifier.height(VelaSpacing.sm))
    }

    if (editingProfile) {
        var note by remember { mutableStateOf(profile.identityNote) }
        var folder by remember { mutableStateOf(profile.defaultStudyFolder) }
        AlertDialog(
            onDismissRequest = { editingProfile = false },
            title = { Text("修改我的资料") },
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
            title = { Text("管理关注课程") },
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
                                    source = MemorySource.MANUAL,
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

    editingShortTerm?.let { item ->
        var draftText by remember(item.content) { mutableStateOf(item.content) }
        var keepDays by remember(item.content) { mutableIntStateOf(remainingDays(item.expiresAt)) }
        AlertDialog(
            onDismissRequest = { editingShortTerm = null },
            title = { Text("查看与编辑近况") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "来源：${MemorySource.display(item.source)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it.take(160) },
                        label = { Text("事项内容") },
                        minLines = 2,
                    )
                    Text("保留时间", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(3, 5, 7, 14, 30).forEach { days ->
                            val selected = keepDays == days
                            Surface(
                                onClick = { keepDays = days },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) colors.mintContainer else colors.surfaceElevated,
                            ) {
                                Text(
                                    text = "$days 天",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) colors.onMintContainer else colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    TextButton(
                        onClick = {
                            promotingShortTerm = item to suggestLongTermTopic(item.topic, draftText)
                        },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                    ) { Text("转成长期关注") }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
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
                    enabled = draftText.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingShortTerm = null }) { Text("取消") }
            },
        )
    }

    promotingShortTerm?.let { (item, suggested) ->
        var longTermName by remember(item.content) { mutableStateOf(suggested) }
        AlertDialog(
            onDismissRequest = { promotingShortTerm = null },
            title = { Text("转成长期关注") },
            text = {
                OutlinedTextField(
                    value = longTermName,
                    onValueChange = { longTermName = it.take(20) },
                    label = { Text("长期关注名称") },
                    placeholder = { Text("如：线性代数、攀登杯") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (longTermName.isNotBlank()) {
                            saveCourses(profile.courses + longTermName.trim())
                            shortTermMemoryStore.remove(item.content)
                            memoryTick++
                            editingShortTerm = null
                            promotingShortTerm = null
                        }
                    },
                    enabled = longTermName.isNotBlank(),
                ) { Text("保存为长期关注") }
            },
            dismissButton = { TextButton(onClick = { promotingShortTerm = null }) { Text("取消") } },
        )
    }

    protectedRuleExplain?.let { (appName, reason) ->
        AlertDialog(
            onDismissRequest = { protectedRuleExplain = null },
            title = { Text("为什么不自动操控$appName？") },
            text = { Text(reason) },
            confirmButton = {
                TextButton(onClick = { protectedRuleExplain = null }) { Text("知道了") }
            },
        )
    }

    pendingDeleteShortTerm?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDeleteShortTerm = null },
            title = { Text("删掉这条近况？") },
            text = { Text("会从本机删掉「${item.content.take(28)}」，其他资料和习惯不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    shortTermMemoryStore.remove(item.content)
                    memoryTick++
                    pendingDeleteShortTerm = null
                }) { Text("删掉", color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteShortTerm = null }) { Text("留着") } },
        )
    }

    if (confirmClearShortTerm) {
        AlertDialog(
            onDismissRequest = { confirmClearShortTerm = false },
            title = { Text("清空「近期在忙」？") },
            text = { Text("会删除本机保存的全部「近期在忙」事项；你填过的资料、习惯规则和安全边界不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    shortTermMemoryStore.clear()
                    memoryTick++
                    confirmClearShortTerm = false
                }) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClearShortTerm = false }) { Text("取消") } },
        )
    }

    if (confirmRestoreSources) {
        AlertDialog(
            onDismissRequest = { confirmRestoreSources = false },
            title = { Text("恢复被我静音的提醒？") },
            text = { Text("之前被你静音的来源会重新正常提醒你，已经记住的资料不会丢。") },
            confirmButton = {
                TextButton(onClick = {
                    feedbackTracker.clear()
                    memoryTick++
                    confirmRestoreSources = false
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { confirmRestoreSources = false }) { Text("取消") } },
        )
    }

    if (showExportBackup) {
        val backupText = remember(profile, shortTermItems) {
            OwnerMemoryBackupCodec.export(profile, shortTermItems)
        }
        AlertDialog(
            onDismissRequest = { showExportBackup = false },
            title = { Text("导出记忆备份") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "复制下面这段备份文字保存好，换手机时粘贴回来就能恢复。里面只有课程、习惯、安全边界和近期事项，不含聊天原文。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = backupText,
                        onValueChange = {},
                        readOnly = true,
                        minLines = 5,
                        maxLines = 8,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showExportBackup = false }) { Text("完成") } },
            dismissButton = { TextButton(onClick = { showExportBackup = false }) { Text("关闭") } },
        )
    }

    if (showImportBackup) {
        AlertDialog(
            onDismissRequest = { showImportBackup = false },
            title = { Text("从备份恢复") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "恢复后，本机现在的课程、习惯、安全边界和近期事项会被替换。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = importDraft,
                        onValueChange = { importDraft = it },
                        label = { Text("粘贴备份内容") },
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
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (val result = OwnerMemoryBackupCodec.parse(importDraft)) {
                            is BackupResult.Success -> {
                                memoryStore.replaceFromBackup(result.payload.profile)
                                shortTermMemoryStore.replaceAll(result.payload.shortTermMemories)
                                memoryTick++
                                importError = ""
                                showImportBackup = false
                            }
                            is BackupResult.Invalid -> importError = result.reason
                        }
                    },
                    enabled = importDraft.isNotBlank(),
                ) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { showImportBackup = false }) { Text("取消") } },
        )
    }

    if (showMailConfig) {
        val hostForConfig = if (mailProviderDraft == MailAccountConfig.PROVIDER_CUSTOM) {
            mailHostDraft.trim()
        } else {
            MailAccountStore.defaultsFor(mailProviderDraft).first
        }
        AlertDialog(
            onDismissRequest = { showMailConfig = false },
            title = { Text("连接邮箱") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "只帮你看新邮件重点，不会把原邮箱标成已读；授权码不会写进记忆备份。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            MailAccountConfig.PROVIDER_QQ to "QQ 邮箱",
                            MailAccountConfig.PROVIDER_163 to "163 邮箱",
                            MailAccountConfig.PROVIDER_CUSTOM to "其他邮箱",
                        ).forEach { (id, label) ->
                            val selected = mailProviderDraft == id
                            Surface(
                                onClick = {
                                    mailProviderDraft = id
                                    mailHostDraft = MailAccountStore.defaultsFor(id).first
                                },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) colors.mintContainer else colors.surfaceElevated,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) colors.onMintContainer else colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = mailEmailDraft,
                        onValueChange = { mailEmailDraft = it.take(120) },
                        label = { Text("邮箱地址") },
                        singleLine = true,
                    )
                    if (mailProviderDraft == MailAccountConfig.PROVIDER_CUSTOM) {
                        OutlinedTextField(
                            value = mailHostDraft,
                            onValueChange = { mailHostDraft = it.take(120) },
                            label = { Text("收件服务器地址") },
                            placeholder = { Text("学校邮箱提供的地址（如 imap.qq.com）") },
                            singleLine = true,
                        )
                    }
                    OutlinedTextField(
                        value = mailAuthDraft,
                        onValueChange = { mailAuthDraft = it.take(120) },
                        label = { Text("邮箱授权码（不是登录密码）") },
                        placeholder = { Text("邮箱设置里生成的专用密码，只保存在本机") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "开启邮箱提醒",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = mailEnabledDraft, onCheckedChange = { mailEnabledDraft = it })
                    }
                    TextButton(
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
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                    ) { Text(if (mailTesting) "正在测试…" else "测试连接") }
                    if (mailTestResult.isNotBlank()) {
                        Text(
                            text = mailTestResult,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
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
                        if (!saved) {
                            mailTestResult = "这台手机暂时没法安全保存授权码，下次需要重新输入"
                        }
                        showMailConfig = false
                    },
                    enabled = mailEmailDraft.isNotBlank() && hostForConfig.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showMailConfig = false }) { Text("取消") } },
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
