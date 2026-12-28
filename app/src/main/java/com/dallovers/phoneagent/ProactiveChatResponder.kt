package com.dallovers.phoneagent

import com.dallovers.phoneagent.proactive.NotificationHistoryStore
import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveNarration
import com.dallovers.phoneagent.proactive.ProactiveReplyPolish
import com.dallovers.phoneagent.proactive.ProactiveStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Wires the Proactive Chat page to the same model and file tools as the main conversation:
 * text deltas stream into the bubble, `list_directory / read_text / read_file / write_text /
 * edit_text` run through [AgentController.buildProactiveFileTools] (writes show the in-chat
 * confirm card), and any failure degrades to the deterministic offline reply.
 */
internal class ProactiveChatResponder(
    private val controller: AgentController,
    private val store: ProactiveStore,
    private val notificationHistory: NotificationHistoryStore? = null,
    private val ownerSummary: () -> String = { "" },
    private val runner: ProactiveChatRunner = ProactiveChatRunner(),
    private val now: () -> Long = { System.currentTimeMillis() },
) : ProactiveChatDelegate {
    override suspend fun reply(
        history: List<ProactiveChatMessage>,
        userMessage: String,
        onDelta: (String) -> Unit,
        onStep: (ProactiveToolStep) -> Unit,
        focusedProposal: com.dallovers.phoneagent.proactive.ProactiveProposal?,
        imageDataUrls: List<String>,
    ): ProactiveChatReply {
        val settings = runCatching { controller.loadSettings() }.getOrNull()
        val notConfigured = when {
            settings == null -> "读取模型配置失败"
            settings.endpoint.isBlank() -> "还没填写模型接口地址"
            settings.model.isBlank() -> "还没选择模型"
            else -> ""
        }
        if (settings != null && notConfigured.isEmpty()) {
            val attempt = runCatching {
                withContext(Dispatchers.IO) {
                    val messages = ProactiveNarration.chatMessages(
                        history = history,
                        userMessage = userMessage,
                        ownerSummary = ownerSummary(),
                        recentNotifications = notificationHistory?.records?.value.orEmpty(),
                        recentProposals = store.state.value.proposals,
                        now = now(),
                        focusedProposal = focusedProposal,
                        imageDataUrls = imageDataUrls,
                    )
                    val tools = controller.buildProactiveFileTools(
                        onApprovalRequested = { pending ->
                            onStep(
                                ProactiveToolStep(
                                    name = pending.operation,
                                    label = "等待确认${pending.operation}：${pending.path}",
                                    path = pending.path,
                                    done = false,
                                    ok = true,
                                ),
                            )
                        },
                    )
                    // Spoken instructions ("去学习通看看有没有作业", "帮我查下美团订单") go through
                    // the model's run_phone_task tool, which really drives the phone agent.
                    val phoneContext = phoneContext(history, userMessage, focusedProposal)
                    val phoneExecutor = ProactivePhoneToolExecutor { goal, onProgress, onQuestion ->
                        try {
                            controller.executeProactivePhoneTask(
                                request = goal,
                                context = phoneContext,
                                onStep = { step, summary ->
                                    onProgress("步骤 $step · ${summary.trim().take(60)}")
                                },
                                onQuestion = onQuestion,
                            )
                        } catch (cancelled: CancellationException) {
                            runCatching { controller.stop("已停止手机操作") }
                            throw cancelled
                        }
                    }
                    runner.run(
                        messages = messages,
                        settings = settings,
                        tools = tools,
                        onDelta = onDelta,
                        onStep = onStep,
                        phoneExecutor = phoneExecutor,
                    )
                }
            }
            attempt.onSuccess { answer ->
                val polished = ProactiveReplyPolish.polish(answer.trim())
                if (polished.isNotBlank()) return ProactiveChatReply(polished)
            }
            val failure = attempt.exceptionOrNull()
            if (failure is CancellationException) throw failure
            val reason = failure?.message?.takeIf { it.isNotBlank() }
                ?: if (attempt.isSuccess) "模型返回了空回复" else "连不上模型"
            return ProactiveChatReply(
                text = localReply(userMessage),
                fallbackReason = reason.take(120),
            )
        }
        return ProactiveChatReply(text = localReply(userMessage), fallbackReason = notConfigured)
    }

    /** Recent turns + the current request handed to the phone agent for pronoun resolution. */
    private fun phoneContext(
        history: List<ProactiveChatMessage>,
        userMessage: String,
        focusedProposal: com.dallovers.phoneagent.proactive.ProactiveProposal? = null,
    ): String = buildString {
        if (focusedProposal != null) {
            append("聚焦线索：").append(focusedProposal.title.take(80))
            val detail = focusedProposal.contextSummary.ifBlank { focusedProposal.summary }.replace(Regex("\\s+"), " ").trim()
            if (detail.isNotBlank()) append("（").append(detail.take(260)).append("）")
        }
        val scoped = if (focusedProposal != null) {
            history.filter { it.proposalId == focusedProposal.id && it.text.isNotBlank() }.takeLast(3)
        } else {
            history.filter { it.text.isNotBlank() && (it.role == "user" || it.proposalId.isBlank()) }.takeLast(4)
        }
        scoped.forEach { msg ->
            if (isNotEmpty()) append('\n')
            append(if (msg.role == "user") "主人：" else "Vela：")
            append(msg.text.replace(Regex("\\s+"), " ").trim().take(200))
        }
        val clean = userMessage.replace(Regex("\\s+"), " ").trim()
        if (clean.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            append("主人：").append(clean.take(280))
        }
    }.takeLast(1200)

    private fun localReply(userMessage: String): String = ProactiveNarration.localChatReply(
        userMessage = userMessage,
        recentNotifications = notificationHistory?.records?.value.orEmpty(),
        recentProposals = store.state.value.proposals,
        now = now(),
    )
}
