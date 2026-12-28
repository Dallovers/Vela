package com.dallovers.phoneagent.ui.demo

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentController
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ServiceAvailability
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.SignalSource
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayStatus
import com.dallovers.phoneagent.ui.components.VelaBreathingDot
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure setup checklist & hackathon demo playbook definitions.
 * Kept free of Android UI types so JVM unit tests verify checklist progress and demo fixtures.
 */
internal data class SetupChecklistStatus(
    val modelReady: Boolean,
    val serviceReady: Boolean,
    val memoryReady: Boolean,
) {
    val completedCount: Int = listOf(modelReady, serviceReady, memoryReady).count { it }
    val allReady: Boolean = completedCount == 3
}

internal object VelaDemoPlaybook {
    const val DEMO_COURSEWARE_FILE = "第4章-树与图重点讲义.md"
    const val DEMO_PROPOSAL_CHAOXING_ID = "demo-chaoxing-ds-lab3"
    const val DEMO_PROPOSAL_POSTER_ID = "demo-poster-hackathon"

    fun evaluateSetup(
        endpoint: String,
        model: String,
        apiKey: String,
        serviceAvailability: ServiceAvailability,
        profile: OwnerMemoryProfile,
        deepSeekSignedIn: Boolean = false,
    ): SetupChecklistStatus = SetupChecklistStatus(
        modelReady = endpoint.isNotBlank() && model.isNotBlank() &&
            (apiKey.isNotBlank() || (deepSeekSignedIn && endpoint.contains("deepseek.com", ignoreCase = true))),
        serviceReady = serviceAvailability == ServiceAvailability.READY,
        memoryReady = profile.courses.isNotEmpty() || profile.identityNote.isNotBlank(),
    )

    fun sampleCoursewareMarkdown(): String = """
        # 第 4 章：树与图核心考点讲义（Vela 本地样例课件）

        ## 1. 本章实验三必考要求
        - **二叉树遍历与线索化**：掌握前序、中序、后序非递归栈实现，时间复杂度 `O(n)`。
        - **哈夫曼树与编码**：带权路径长度 WPL 计算与最优前缀码构造。
        - **图的最短路径**：对比 Dijkstra（非负权图）与 Floyd 多源最短路径。

        ## 2. 算法复杂度速查表
        | 算法名称 | 适用图类型 | 时间复杂度 | 空间复杂度 |
        | :--- | :---: | :---: | ---: |
        | BFS 广度优先 | 无权图最短路 | `O(V + E)` | `O(V)` |
        | Dijkstra（堆优化） | 非负权有向/无向图 | `O((V + E) log V)` | `O(V)` |
        | Prim / Kruskal | 连通无向图最小生成树 | `O(E log E)` | `O(V)` |

        > [!IMPORTANT]
        > 实验三提交截止时限为明晚 23:59，需附上测试数据运行结果与复杂度分析小节。
    """.trimIndent()

    fun buildChaoxingProposal(): ProactiveProposal = ProactiveProposal(
        id = DEMO_PROPOSAL_CHAOXING_ID,
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通通知 · 演示演练",
        title = "《数据结构》实验三 · 明晚 23:59 截止",
        summary = "捕获到学习通新作业提醒，已在你的文件里匹配到《$DEMO_COURSEWARE_FILE》，可在副屏查看题目并结合讲义整理要点。",
        recommendedPrompt = "请结合我文件里的《$DEMO_COURSEWARE_FILE》，帮我整理《数据结构》实验三的必考要点、算法对比表与完成步骤清单。",
        relatedAttachmentHint = "已匹配本地课件：$DEMO_COURSEWARE_FILE",
        level = AutonomyLevel.L2_PROPOSE,
        status = ProposalStatus.PENDING,
        preferSecondaryDisplay = true,
    )

    fun buildPosterScreenshotProposal(): ProactiveProposal = ProactiveProposal(
        id = DEMO_PROPOSAL_POSTER_ID,
        source = SignalSource.SCREENSHOT,
        sourceLabel = "截屏识别 · 演示演练",
        title = "黑客马拉松初赛作品提交 · 12 月 25 日 18:00 截止",
        summary = "从相册最新活动海报截图中识别到截止时间与演示要求（含 3 分钟真机闭环演示与验收报告），建议整理进备忘清单。",
        recommendedPrompt = "帮我把“黑客马拉松初赛作品提交（12月25日 18:00 截止，需准备3分钟双机演示与验收报告）”整理成倒计时检查表。",
        relatedAttachmentHint = "来源：活动海报截图 OCR 抽取（本地演练样本）",
        level = AutonomyLevel.L2_PROPOSE,
        status = ProposalStatus.PENDING,
        preferSecondaryDisplay = false,
    )

    fun sampleRichMarkdownShowcaseReply(): String = """
        已结合工作区课件 **《$DEMO_COURSEWARE_FILE》** 与学习通作业要求，为你整理好本周《数据结构》实验三执行清单：

        ## 实验三核心任务与课件定位

        | 任务模块 | 对应讲义章节 | 推荐实现 | 验收重点 |
        | :--- | :--- | :---: | :--- |
        | 二叉树非递归遍历 | 第 4.1 节 | 显式栈迭代 | 边界空树与单节点用例 |
        | 哈夫曼编码构造 | 第 4.2 节 | 最小堆优先队列 | 核对带权路径长度 `WPL` |
        | 单源最短路径 | 第 4.3 节 | 堆优化 `Dijkstra` | 负权边需先做合法性拦截 |

        ## 关键参考代码骨架

        ```kotlin
        data class Edge(val to: Int, val weight: Int)

        fun dijkstra(n: Int, graph: List<List<Edge>>, start: Int): IntArray {
            val dist = IntArray(n) { Int.MAX_VALUE }.apply { this[start] = 0 }
            val pq = java.util.PriorityQueue<Pair<Int, Int>>(compareBy { it.first })
            pq.add(0 to start)
            while (pq.isNotEmpty()) {
                val (d, u) = pq.poll()
                if (d > dist[u]) continue
                for (edge in graph[u]) {
                    if (dist[u] + edge.weight < dist[edge.to]) {
                        dist[edge.to] = dist[u] + edge.weight
                        pq.add(dist[edge.to] to edge.to)
                    }
                }
            }
            return dist
        }
        ```

        ## 提交前自查清单
        - [x] 已在工作区定位《$DEMO_COURSEWARE_FILE》复杂度速查表
        - [x] 已核对截止时间：**明晚 23:59**
        - [ ] 完成 3 组图的测试样例并导出运行记录

        > [!TIP]
        > 需要我继续为这 3 个算法生成配套的边界测试输入文件，可以直接点下方「更多 → 保存为文件」归档到学习目录。
    """.trimIndent()
}

/**
 * Unobtrusive 3-step quick onboarding checklist shown on the empty New Chat screen
 * when first-time setup is incomplete. Dismissible with one tap and persisted locally.
 */
@Composable
internal fun VelaQuickSetupCard(
    checklist: SetupChecklistStatus,
    onOpenModels: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenDemoStudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (checklist.allReady) return
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("vela_ui_prefs", Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean("quick_setup_dismissed", false)) }
    if (dismissed) return

    val colors = VelaThemeTokens.colors
    VelaCard(
        modifier = modifier,
        containerColor = colors.surfaceCard,
        borderColor = colors.outlineSubtle,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.mintContainer,
            ) {
                Text(
                    text = "3 步快速就绪 · ${checklist.completedCount}/3",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onMintContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "比赛演示台 ▸",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.brandPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenDemoStudio)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable {
                        prefs.edit().putBoolean("quick_setup_dismissed", true).apply()
                        dismissed = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
            }
        }

        QuickSetupStepRow(
            stepNumber = "1",
            title = "配置模型接口与密钥",
            status = if (checklist.modelReady) "已就绪" else "去填写",
            done = checklist.modelReady,
            onClick = onOpenModels,
        )
        QuickSetupStepRow(
            stepNumber = "2",
            title = "开启无障碍操作与通知体检",
            status = if (checklist.serviceReady) "已连接" else "去开启",
            done = checklist.serviceReady,
            onClick = onOpenControl,
        )
        QuickSetupStepRow(
            stepNumber = "3",
            title = "填写关注课程与免打扰偏好",
            status = if (checklist.memoryReady) "已设置" else "去补充",
            done = checklist.memoryReady,
            onClick = onOpenMemory,
        )
    }
}

@Composable
private fun QuickSetupStepRow(
    stepNumber: String,
    title: String,
    status: String,
    done: Boolean,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = if (done) colors.mintContainer else colors.surfaceElevated,
            modifier = Modifier.size(22.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (done) {
                    AgentGlyph("check", color = colors.mintPulse, modifier = Modifier.size(13.dp))
                } else {
                    Text(stepNumber, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.textSecondary)
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = status,
            style = MaterialTheme.typography.labelMedium,
            color = if (done) colors.mintPulse else colors.brandPrimary,
        )
        Text("›", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
    }
}

/**
 * Hackathon 3-Minute Live Demo & Acceptance Rehearsal Bottom Sheet.
 * Every action drives real persistent stores (WorkspaceFiles, OwnerMemoryStore, ProactiveStore,
 * AgentController) with zero fake stubs, and marks synthetic rehearsal items explicitly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VelaDemoStudioSheet(
    controller: AgentController,
    state: AgentState,
    proactiveStore: ProactiveStore,
    memoryStore: OwnerMemoryStore,
    secondaryStatus: SecondaryDisplayStatus,
    onDismiss: () -> Unit,
    onNavigateToProactive: () -> Unit,
    onNavigateToChat: () -> Unit,
    onNavigateToControl: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusBanner by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Hero Header
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = Color.Transparent,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.linearGradient(listOf(colors.heroStart, colors.heroEnd)))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VelaBreathingDot(color = colors.mintPulse, active = true)
                        Text("比赛 3 分钟核心闭环演示台", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    }
                    Text(
                        text = "主屏刷手机 → 捕获学习通/海报截屏 → 自动匹配本机课件 → 主屏悬浮窗一键确认 → 副屏执行并写入账本",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.86f),
                    )
                    Text(
                        text = "当前设备状态：" +
                            (if (state.connected) "无障碍已连接" else "无障碍未开启") + " · " +
                            (if (secondaryStatus.available) "副屏已就绪 (${secondaryStatus.transport})" else "副屏待连接"),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mintPulse,
                    )
                }
            }

            if (statusBanner.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.mintContainer,
                    border = BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = statusBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onMintContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            // Stage 1
            DemoStageCard(
                badge = "幕 1 · 准备课件与主人记忆",
                title = "一键写入样例课件 + 课程画像 + 主动规则",
                description = "向「我的文件」写入《${VelaDemoPlaybook.DEMO_COURSEWARE_FILE}》，配置「数据结构 / 高等数学」关注课程与副屏优先策略，并开启学习通与截屏监听规则。",
                buttonLabel = "预置比赛课件与主人记忆",
                primary = false,
                onClick = {
                    scope.launch {
                        val fileResult = runCatching {
                            withContext(Dispatchers.IO) {
                                controller.workspaceFiles(state.activeWorkspaceId).save(
                                    VelaDemoPlaybook.DEMO_COURSEWARE_FILE,
                                    VelaDemoPlaybook.sampleCoursewareMarkdown(),
                                    create = true,
                                )
                            }
                        }
                        memoryStore.updateBasicProfile(
                            identityNote = "计算机专业本科生 · 正在准备软件创新赛与期末复习",
                            coursesCsv = "数据结构、高等数学、大学英语",
                            defaultStudyFolder = "Documents/Vela",
                        )
                        memoryStore.setPreferredChannel(ExecutionChannel.SECONDARY_DISPLAY)
                        if (memoryStore.profile.value.habitRules.none { "学习通" in it.triggerText }) {
                            memoryStore.addHabitRule("学习通弹出作业提醒", "优先在副屏读题并自动匹配手机内对应章节课件")
                        }
                        proactiveStore.toggleRule("rule-chaoxing-notify", true)
                        proactiveStore.toggleRule("rule-screenshot-ddl", true)
                        statusBanner = if (fileResult.isSuccess) {
                            "已写入《${VelaDemoPlaybook.DEMO_COURSEWARE_FILE}》并同步主人课程记忆与主动规则。"
                        } else {
                            "主人记忆与规则已同步（样例课件已存在，无需覆盖）。"
                        }
                    }
                },
            )

            // Stage 2
            DemoStageCard(
                badge = "幕 2 · 主动感知与课件联动",
                title = "模拟捕获「学习通作业通知 + 海报截屏 DDL」",
                description = "向主动中心投递两条不重复的待确认建议（自动关联第 4 章树与图课件），底部「主动」角标实时亮起。",
                buttonLabel = "生成双信号主动建议并查看",
                primary = true,
                onClick = {
                    val existingIds = proactiveStore.state.value.pendingProposals.map { it.id }.toSet()
                    if (VelaDemoPlaybook.DEMO_PROPOSAL_CHAOXING_ID !in existingIds) {
                        proactiveStore.addProposal(VelaDemoPlaybook.buildChaoxingProposal())
                    }
                    if (VelaDemoPlaybook.DEMO_PROPOSAL_POSTER_ID !in existingIds) {
                        proactiveStore.addProposal(VelaDemoPlaybook.buildPosterScreenshotProposal())
                    }
                    onDismiss()
                    onNavigateToProactive()
                },
            )

            // Stage 3
            DemoStageCard(
                badge = "幕 3 · 跨应用悬浮窗不打断确认",
                title = "弹出跨应用确认浮窗（深色 / 浅色主题）",
                description = if (state.connected) {
                    "点击后将创建一条「学习通作业询问」的待回复对话，你可以立即切到任意外部 App（如浏览器/微信/桌面）演示底部滑出的悬浮确认卡。"
                } else {
                    "需要先开启「Vela 操作服务」，才能在别的 App 上方弹出确认窗。"
                },
                buttonLabel = if (state.connected) "触发跨应用悬浮窗确认" else "先去开启无障碍服务",
                primary = state.connected,
                onClick = {
                    if (!state.connected) {
                        onDismiss()
                        onNavigateToControl()
                    } else if (state.running || state.sessions.any { it.question != null }) {
                        Toast.makeText(context, "还有任务在运行或等你回复，请先处理或重置演示状态", Toast.LENGTH_SHORT).show()
                    } else {
                        controller.createHackathonOverlayDemo()
                        Toast.makeText(context, "跨应用确认浮窗已就绪，现在可以切换到其他 App 演示了！", Toast.LENGTH_LONG).show()
                        onDismiss()
                    }
                },
            )

            // Stage 4: Markdown & Collapsible Execution Card Showcase
            DemoStageCard(
                badge = "幕 4 · 排版与可折叠步骤卡展示",
                title = "打开含「可折叠步骤卡 + 表格 + 代码块」的样板对话",
                description = "一键生成完整展示会话，方便在 OPPO / iQOO 15 上直观查看浅色/深色主题下的折叠步骤卡、长表格横向滚动与代码一键复制。",
                buttonLabel = "打开排版与步骤卡样板会话",
                primary = false,
                onClick = {
                    scope.launch {
                        val created = withContext(Dispatchers.IO) { controller.createHackathonShowcaseSession() }
                        if (created) {
                            onDismiss()
                            onNavigateToChat()
                        } else {
                            Toast.makeText(context, "当前有任务正在运行，请稍后再试", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )

            // Reset Bar
            HorizontalDivider(color = colors.outlineSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        proactiveStore.state.value.pendingProposals
                            .filter { it.id.startsWith("demo-") || "演示" in it.sourceLabel || "本地演练" in it.title }
                            .forEach { proactiveStore.markProposalStatus(it.id, ProposalStatus.DISMISSED, "重置比赛演示环境") }
                        controller.clearHackathonDemoSessions()
                        context.getSharedPreferences("vela_ui_prefs", Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean("quick_setup_dismissed", false)
                            .apply()
                        statusBanner = "已清理演示会话与待确认演练卡片，真实文件与模型密钥保持完好。"
                    },
                    enabled = !state.running,
                ) {
                    Text("重置演示状态（保留真实配置）", color = colors.danger)
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DemoStageCard(
    badge: String,
    title: String,
    description: String,
    buttonLabel: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    VelaCard(containerColor = colors.bgCanvas) {
        Text(badge, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.mintPulse)
        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text(description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        if (primary) {
            Button(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.mintPulse, contentColor = colors.onMintPulse),
            ) {
                Text(buttonLabel, fontWeight = FontWeight.SemiBold)
            }
        } else {
            OutlinedButton(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(buttonLabel)
            }
        }
    }
}
