package com.dallovers.phoneagent.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.SessionTask
import com.dallovers.phoneagent.TaskStatus
import com.dallovers.phoneagent.TaskStep
import com.dallovers.phoneagent.TextAttachment
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import java.util.Locale

internal data class TraceStepRow(
    val sequence: Int,
    val title: String,
    val detail: String,
    val badge: String,
    val succeeded: Boolean,
)

/**
 * Pure summary & formatting rules for tool-call and phone/secondary-display execution cards.
 * Kept free of Android runtime calls so JVM unit tests verify every summary variant.
 */
internal object ExecutionTraceSummary {
    fun shouldShow(task: SessionTask?): Boolean {
        if (task == null) return false
        return task.attachments.isNotEmpty() || task.progress.isNotEmpty() || task.stepsTaken > 0
    }

    fun headline(
        task: SessionTask,
        preferSecondary: Boolean = false,
        secondaryActive: Boolean = false,
    ): String {
        val parts = mutableListOf<String>()
        if (task.attachments.isNotEmpty()) {
            parts += formatAttachmentHeadline(task.attachments)
        }
        val fileToolSteps = task.progress.count { it.action.startsWith("tool:") && it.action != "tool:run_phone_task" }
        val phoneToolSteps = task.progress.count { it.action == "tool:run_phone_task" }
        val totalToolSteps = fileToolSteps + phoneToolSteps
        val phoneSteps = maxOf(task.stepsTaken - totalToolSteps, task.progress.count { !it.action.startsWith("tool:") })
        val running = task.status == TaskStatus.RUNNING
        val channelPrefix = if (preferSecondary || secondaryActive) "副屏" else "手机"

        if (fileToolSteps > 0) {
            parts += if (running && phoneSteps == 0) "正在调用文件工具 ($fileToolSteps)" else "调用 ${fileToolSteps} 次文件工具"
        }
        if (phoneToolSteps > 0 && phoneSteps == 0) {
            parts += if (running) "正在准备${channelPrefix}操作" else "调用 ${phoneToolSteps} 次${channelPrefix}操作"
        }
        if (phoneSteps > 0) {
            val latest = task.progress.lastOrNull { !it.action.startsWith("tool:") }
            if (running && latest != null) {
                parts += "正在${channelPrefix}执行第 $phoneSteps 步 · ${friendlyActionLabel(latest.action)}"
            } else {
                parts += "${channelPrefix}执行 $phoneSteps 步"
            }
        }
        if (parts.isEmpty()) {
            parts += if (running) "正在准备执行步骤…" else "已完成本轮处理"
        }
        elapsedLabel(task)?.let { elapsed ->
            if (!running) parts += elapsed
        }
        return parts.joinToString(" · ")
    }

    fun formatAttachmentHeadline(attachments: List<TextAttachment>): String {
        if (attachments.isEmpty()) return ""
        val pdfCount = attachments.count { it.name.endsWith(".pdf", ignoreCase = true) }
        return when {
            pdfCount == attachments.size -> "已读 $pdfCount 份 PDF"
            attachments.size == 1 -> "已读《${attachments.first().name.substringAfterLast('/').take(16)}》"
            else -> "已读 ${attachments.size} 份资料"
        }
    }

    fun elapsedLabel(task: SessionTask): String? {
        if (task.startedAt <= 0L || task.progress.isEmpty()) return null
        val end = task.progress.maxOfOrNull { it.time } ?: return null
        val deltaMs = (end - task.startedAt).coerceAtLeast(0L)
        if (deltaMs < 300L || deltaMs > 3600_000L) return null
        return if (deltaMs < 60_000L) {
            String.format(Locale.US, "%.1fs", deltaMs / 1000.0)
        } else {
            "${deltaMs / 60_000L}m${(deltaMs % 60_000L) / 1000L}s"
        }
    }

    fun rows(task: SessionTask): List<TraceStepRow> = task.progress.map { step ->
        val actionTitle = friendlyActionLabel(step.action)
        val appLabel = friendlyPackageLabel(step.packageName)
        val detailText = buildString {
            if (appLabel.isNotBlank()) {
                append(appLabel)
                if (step.intent.isNotBlank()) append(" · ")
            }
            append(step.intent.ifBlank { actionTitle })
        }
        val (badge, ok) = when (step.phase) {
            "submitted", "completed" -> "已完成" to true
            "prepared" -> "核对中" to true
            "rejected", "failed" -> "已调整" to false
            else -> step.phase.ifBlank { "已记录" } to true
        }
        TraceStepRow(
            sequence = step.sequence,
            title = actionTitle,
            detail = detailText,
            badge = badge,
            succeeded = ok,
        )
    }

    fun friendlyActionLabel(action: String): String = when {
        action == "tool:read_file" -> "解析文档内容"
        action == "tool:read_text" -> "读取文本资料"
        action == "tool:list_directory" -> "查看我的文件目录"
        action == "tool:write_text" -> "写入文档资料"
        action == "tool:edit_text" -> "修改文档内容"
        action.startsWith("tool:") -> "调用工具 ${action.removePrefix("tool:")}"
        action == "open_app" -> "打开应用"
        action == "open_settings" -> "打开系统设置"
        action == "tap_element" -> "点击页面控件"
        action == "tap" -> "坐标轻触"
        action == "tap_key" -> "输入按键"
        action == "long_press" -> "长按目标"
        action == "type_text" -> "填写输入框"
        action == "scroll" -> "滚动浏览页面"
        action == "swipe" -> "滑动手势"
        action == "back" -> "返回上一级"
        action == "home" -> "回到主桌面"
        action == "read_copied_link" -> "核对复制链接"
        action == "wait" -> "等待画面稳定"
        action == "finish" -> "完成结果整理"
        else -> action.ifBlank { "执行动作" }
    }

    fun friendlyPackageLabel(packageName: String): String = when {
        packageName.isBlank() || packageName == "workspace" -> ""
        packageName.contains("chaoxing", ignoreCase = true) -> "学习通"
        packageName.contains("calculator", ignoreCase = true) -> "计算器"
        packageName == "com.android.settings" -> "系统设置"
        packageName == "com.tencent.mm" -> "微信"
        packageName.contains("aweme", ignoreCase = true) -> "抖音"
        packageName.contains("chrome", ignoreCase = true) || packageName.contains("browser", ignoreCase = true) -> "浏览器"
        packageName == "com.dallovers.phoneagent" -> "Vela 练习页"
        else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }
}

@Composable
internal fun ExecutionTraceCard(
    task: SessionTask,
    preferSecondary: Boolean,
    secondaryActive: Boolean,
    onPreviewAttachment: (TextAttachment) -> Unit,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
) {
    if (!ExecutionTraceSummary.shouldShow(task)) return
    val colors = VelaThemeTokens.colors
    var expanded by rememberSaveable(task.id) { mutableStateOf(initiallyExpanded) }
    val running = task.status == TaskStatus.RUNNING
    val summaryText = remember(task, preferSecondary, secondaryActive) {
        ExecutionTraceSummary.headline(task, preferSecondary, secondaryActive)
    }
    val stepRows = remember(task.progress) { ExecutionTraceSummary.rows(task) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "traceChevron",
    )

    val pulseAlpha = if (running) {
        val transition = rememberInfiniteTransition(label = "tracePulse")
        val anim by transition.animateFloat(
            initialValue = 0.38f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "traceDotAlpha",
        )
        anim
    } else 1f

    val containerColor = if (running) {
        colors.mintContainer.copy(alpha = if (colors.isDark) 0.55f else 0.7f)
    } else {
        colors.surfaceElevated.copy(alpha = if (colors.isDark) 0.75f else 0.85f)
    }
    val borderColor = if (running) {
        colors.mintPulse.copy(alpha = 0.45f)
    } else {
        colors.outlineSubtle
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Compact one-line summary header (matches visual design reference)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (running) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(colors.mintPulse)
                    )
                } else {
                    AgentGlyph(
                        name = if (preferSecondary || secondaryActive) "display" else "spark",
                        color = colors.mintPulse,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (running) colors.onMintContainer else colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AgentGlyph(
                    name = "chevron_down",
                    color = colors.textSecondary,
                    modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = chevronRotation },
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(200, easing = FastOutSlowInEasing)) + fadeOut(tween(150)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceCard.copy(alpha = if (colors.isDark) 0.55f else 0.72f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (task.attachments.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            task.attachments.forEach { file ->
                                Surface(
                                    onClick = { onPreviewAttachment(file) },
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.surfaceElevated,
                                    border = BorderStroke(1.dp, colors.outlineSubtle),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        AgentGlyph("file", color = colors.brandPrimary, modifier = Modifier.size(13.dp))
                                        Text(
                                            text = file.name.substringAfterLast('/') +
                                                if (file.pageCount > 0) " (${file.pageCount}页)" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 220.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (task.attachments.isNotEmpty() && stepRows.isNotEmpty()) {
                        HorizontalDivider(color = colors.outlineSubtle.copy(alpha = 0.65f))
                    }

                    stepRows.takeLast(16).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${row.sequence}.",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = colors.textSecondary,
                                modifier = Modifier.widthIn(min = 20.dp).padding(top = 1.dp),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = row.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (row.succeeded) colors.mintContainer else colors.warningContainer,
                            ) {
                                Text(
                                    text = row.badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (row.succeeded) colors.onMintContainer else colors.warning,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    if (task.progress.size > 16) {
                        Text(
                            text = "仅展示最近 16 步（共 ${task.progress.size} 步，点击顶部标题可查看完整记录）",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}
