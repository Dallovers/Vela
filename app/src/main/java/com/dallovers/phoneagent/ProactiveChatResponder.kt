package com.dallovers.phoneagent

import com.dallovers.phoneagent.proactive.NotificationHistoryStore
import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveNarration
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
    ): String {
        val settings = runCatching { controller.loadSettings() }.getOrNull()
        val configured = settings != null && settings.endpoint.isNotBlank() && settings.model.isNotBlank()
        if (configured && settings != null) {
            val attempt = runCatching {
                withContext(Dispatchers.IO) {
                    val messages = ProactiveNarration.chatMessages(
                        history = history,
                        userMessage = userMessage,
                        ownerSummary = ownerSummary(),
                        recentNotifications = notificationHistory?.records?.value.orEmpty(),
                        recentProposals = store.state.value.proposals,
                        now = now(),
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
                    runner.run(messages, settings, tools, onDelta, onStep)
                }
            }
            attempt.onSuccess { answer ->
                if (answer.isNotBlank()) return answer
            }.onFailure { error ->
                if (error is CancellationException) throw error
            }
        }
        return ProactiveNarration.localChatReply(
            userMessage = userMessage,
            recentNotifications = notificationHistory?.records?.value.orEmpty(),
            recentProposals = store.state.value.proposals,
            now = now(),
        )
    }
}
