package com.dallovers.phoneagent.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class SignalSource(val wireName: String, val label: String) {
    NOTIFICATION("notification", "应用通知"),
    SCREENSHOT("screenshot", "截屏识别"),
    SCHEDULE("schedule", "定时帮看"),
    FILE_CHANGE("file_change", "文件变动"),
    CALENDAR("calendar", "日历临近"),
    MANUAL("manual", "手动演练");

    companion object {
        fun fromWire(value: String?): SignalSource =
            entries.firstOrNull { it.wireName == value } ?: MANUAL
    }
}

enum class AutonomyLevel(val wireName: String, val badge: String) {
    L1_SILENT("l1_silent", "L1 悄悄收好"),
    L2_PROPOSE("l2_propose", "L2 等你确认"),
    L3_AUTO_WHITELIST("l3_auto", "L3 授权后自动");

    companion object {
        fun fromWire(value: String?): AutonomyLevel =
            entries.firstOrNull { it.wireName == value } ?: L2_PROPOSE
    }
}

enum class ProposalStatus(val wireName: String) {
    PENDING("pending"),
    APPROVED("approved"),
    COMPLETED("completed"),
    DISMISSED("dismissed");

    companion object {
        fun fromWire(value: String?): ProposalStatus =
            entries.firstOrNull { it.wireName == value } ?: PENDING
    }
}

/** Contract produced by Member B's triggers (NotificationListener / WorkManager / MediaStore). */
data class ProactiveSignal(
    val id: String = UUID.randomUUID().toString(),
    val source: SignalSource,
    val sourceApp: String,
    val title: String,
    val content: String,
    val dedupKey: String,
    val createdAt: Long = System.currentTimeMillis(),
    /** Friendly app name resolved from the listener whitelist at capture time. */
    val sourceLabel: String = "",
)

/**
 * One scene-specific action offered on a proactive card ("看题目并列提纲" / "仅设明晚提醒" ...).
 * [kind] lets the UI special-case actions: `chat` (hand off to Vela), `calendar` (write the
 * system calendar), `link` (open the extracted URL), `dismiss`-like custom handling.
 */
data class ProposalActionOption(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val prompt: String,
    val kind: String = "chat",
) {
    companion object {
        const val KIND_CHAT = "chat"
        const val KIND_CALENDAR = "calendar"
        const val KIND_LINK = "link"
    }
}

/** Actionable proposal produced by Member C's brain and shown in Member D's Proactive Hub. */
data class ProactiveProposal(
    val id: String = UUID.randomUUID().toString(),
    val source: SignalSource,
    val sourceLabel: String,
    val title: String,
    val summary: String,
    val recommendedPrompt: String,
    val relatedAttachmentHint: String = "",
    val level: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
    val status: ProposalStatus = ProposalStatus.PENDING,
    val preferSecondaryDisplay: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    /** One plain-language sentence: what happened. */
    val situation: String = "",
    /** First-person suggestion from the assistant: what it can do for the owner. */
    val assistantPitch: String = "",
    /** Scene-specific action chips (2-3). */
    val suggestedActions: List<ProposalActionOption> = emptyList(),
    /** Prompt/context seed handed to the chat page when the owner chooses "聊一聊". */
    val conversationSeed: String = "",
    /** Aggregated source context (notifications/OCR) kept for handoff and details. */
    val contextSummary: String = "",
    /** Originating package or system source, used for feedback-based demotion. */
    val sourceApp: String = "",
    /** Conversation/thread key for feedback-based demotion (app or group thread). */
    val conversationKey: String = "",
    /** Category tab bucket; [ProactiveCategory.ALL] means "classify on the fly" (legacy default). */
    val category: ProactiveCategory = ProactiveCategory.ALL,
    /** Steps spent by the background read-only secondary-display recon (0 = no recon). */
    val reconSteps: Int = 0,
    /** What a direct lookup (web / SMS) or background recon learned, kept for badges and retry. */
    val reconSummary: String = "",
    /** True when background recon opened the origin app and may have cleared its unread badge. */
    val mayHaveClearedOriginUnread: Boolean = false,
    /** "web" or "sms" when direct lookup completed this item without opening any app. */
    val directSource: String = "",
) {
    /** Alias kept in sync with Member C's vocabulary. */
    val aiSuggestion: String get() = assistantPitch
    val suggestedOptions: List<ProposalActionOption> get() = suggestedActions
}

data class ProactiveRule(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val source: SignalSource,
    val detail: String,
    val level: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
    val enabled: Boolean = false,
)

data class ProactiveActionLog(
    val id: String = UUID.randomUUID().toString(),
    val triggerSummary: String,
    val actionTaken: String,
    val outcome: String,
    val timestamp: Long = System.currentTimeMillis(),
)

/** One message bubble in the conversational Proactive Chat stream (Vela proactive messages + user replies). */
data class ProactiveChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val sourceLabel: String = "",
    val proposalId: String = "",
    val attachmentHint: String = "",
    /** Category tab bucket; [ProactiveCategory.ALL] means "classify on the fly" (legacy default). */
    val category: ProactiveCategory = ProactiveCategory.ALL,
    /** Folded updates for the anti-flood merge (empty when the bubble was never merged). */
    val mergedUpdates: List<ProactiveMergedUpdate> = emptyList(),
    /** Originating package, used to group same-source updates when merging. */
    val sourceApp: String = "",
    /** Conversation/thread key (app or group thread), used to group same-source updates. */
    val conversationKey: String = "",
    /** Normalised topic key of the linked proposal title, used for topic matching. */
    val themeKey: String = "",
    /** Non-blank when the model failed and an offline reply was used (shown + persisted for retry). */
    val fallbackReason: String = "",
    /** Original owner prompt to re-run when tapping「重试」on a degraded reply bubble. */
    val retryPrompt: String = "",
    /** True once the owner has seen this bubble (drops its unread badge). */
    val read: Boolean = false,
    /** Mirrors the linked proposal: background recon steps (0 = no recon). */
    val reconSteps: Int = 0,
    /** Mirrors the linked proposal: short summary gathered by direct lookup or background recon. */
    val reconSummary: String = "",
    /** Mirrors the linked proposal: the origin app may have lost its unread badge. */
    val mayHaveClearedOriginUnread: Boolean = false,
    /** "web" / "sms" when the content came from a direct lookup; blank otherwise. */
    val directSource: String = "",
)

/** One app the owner allows Vela to observe (notification history + keyword triggers). */
data class WhitelistApp(
    val packageName: String,
    val label: String = "",
) {
    /** Friendly label with the package name as fallback. */
    val displayName: String get() = label.ifBlank { packageName }
}

data class ProactiveSnapshot(
    val proposals: List<ProactiveProposal> = emptyList(),
    val rules: List<ProactiveRule> = defaultRules(),
    val actionLogs: List<ProactiveActionLog> = emptyList(),
    /** Raw triggers captured by Member B's listeners, newest first. */
    val signals: List<ProactiveSignal> = emptyList(),
    /** Owner-editable notification listener whitelist (defaults to the built-in apps). */
    val whitelist: List<WhitelistApp> = defaultWhitelist(),
    /** Conversational message stream (oldest -> newest) for the chat-style Proactive screen. */
    val chatMessages: List<ProactiveChatMessage> = emptyList(),
    /** Owner settings for background autonomous lookup (SMS / web / read-only recon). */
    val recon: ReconConfig = ReconConfig(),
) {
    val pendingProposals: List<ProactiveProposal>
        get() = proposals.filter { it.status == ProposalStatus.PENDING }
    val completedProposals: List<ProactiveProposal>
        get() = proposals.filter { it.status == ProposalStatus.COMPLETED || it.status == ProposalStatus.APPROVED }

    /** Package -> friendly label map consumed by the hub and the history store. */
    fun whitelistMap(): Map<String, String> =
        whitelist.associate { it.packageName to it.displayName }

    companion object {
        fun defaultWhitelist(): List<WhitelistApp> =
            ProactiveSignalPolicy.WHITELIST_APPS.map { (pkg, label) -> WhitelistApp(pkg, label) }

        fun defaultRules(): List<ProactiveRule> = listOf(
            ProactiveRule(
                id = "rule-chaoxing-notify",
                title = "学习通作业与签到通知",
                source = SignalSource.NOTIFICATION,
                detail = "捕获学习通新作业/截止提醒，匹配本机课件并提议整理要点",
                level = AutonomyLevel.L2_PROPOSE,
                enabled = false,
            ),
            ProactiveRule(
                id = "rule-screenshot-ddl",
                title = "活动/课表截屏自动找截止时间",
                source = SignalSource.SCREENSHOT,
                detail = "检测到新截图中的截止时间与链接时，提议写入日历或归档",
                level = AutonomyLevel.L2_PROPOSE,
                enabled = false,
            ),
            ProactiveRule(
                id = "rule-nightly-secondary",
                title = "每晚 20:00 后台帮你看看",
                source = SignalSource.SCHEDULE,
                detail = "在后台副屏帮你看一圈待办，汇总进今天的主动简报，不抢当前屏幕",
                level = AutonomyLevel.L1_SILENT,
                enabled = false,
            ),
            ProactiveRule(
                id = "rule-pdf-archive",
                title = "新下载课件 PDF 整理提醒",
                source = SignalSource.FILE_CHANGE,
                detail = "检测到新增 PDF/PPT 课件时，提示按课程归档并生成提纲",
                level = AutonomyLevel.L2_PROPOSE,
                enabled = false,
            ),
            ProactiveRule(
                id = "rule-calendar-soon",
                title = "日历事项临近提醒",
                source = SignalSource.CALENDAR,
                detail = "读取未来 24 小时的课程、会议和截止时间，快到了就提醒你准备资料或出发",
                level = AutonomyLevel.L2_PROPOSE,
                enabled = false,
            ),
        )
    }
}

/** Local JSON-backed store for proactive proposals, rules, and the auditable action ledger. */
class ProactiveStore(private val storageFile: File) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<ProactiveSnapshot> = _state.asStateFlow()

    @Synchronized
    fun addProposal(proposal: ProactiveProposal) {
        update { current ->
            val next = (listOf(proposal) + current.proposals).take(80)
            current.copy(
                proposals = next,
                chatMessages = appendProposalChatMessage(current.chatMessages, proposal, current.proposals),
            )
        }
    }

    /**
     * Appends one chat bubble. User replies and unlinked assistant replies inherit the category
     * of the latest visible bubble so a reply stays inside the tab where the topic lives.
     */
    @Synchronized
    fun appendChatMessage(message: ProactiveChatMessage) {
        val cleanText = message.text.trim()
        if (cleanText.isEmpty()) return
        update { current ->
            val normalised = message.copy(
                text = cleanText.take(2000),
                category = resolveMessageCategory(current, message),
            )
            current.copy(
                chatMessages = (current.chatMessages + normalised).takeLast(MAX_CHAT_MESSAGES),
            )
        }
    }

    private fun resolveMessageCategory(snapshot: ProactiveSnapshot, message: ProactiveChatMessage): ProactiveCategory {
        if (message.category != ProactiveCategory.ALL) return message.category
        if (message.role == "user" || message.proposalId.isBlank()) {
            val recent = snapshot.chatMessages.lastOrNull {
                it.role == "assistant" && it.category != ProactiveCategory.ALL && it.category != ProactiveCategory.ARCHIVED
            }
            return recent?.category ?: ProactiveCategory.ALL
        }
        return ProactiveCategory.ALL
    }

    /** Removes the retry offer from an old degraded bubble once a retry succeeded / was replaced. */
    @Synchronized
    fun clearRetryPrompt(messageId: String) {
        update { current ->
            if (current.chatMessages.none { it.id == messageId && it.retryPrompt.isNotBlank() }) return@update current
            current.copy(
                chatMessages = current.chatMessages.map { msg ->
                    if (msg.id == messageId) msg.copy(retryPrompt = "") else msg
                },
            )
        }
    }

    @Synchronized
    fun clearChatMessages() {
        update { current -> current.copy(chatMessages = emptyList()) }
    }

    /** Marks the given bubbles as read (no-op when they are already read or unknown). */
    @Synchronized
    fun markMessagesRead(messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val ids = messageIds.toSet()
        update { current ->
            if (current.chatMessages.none { it.id in ids && !it.read }) return@update current
            current.copy(
                chatMessages = current.chatMessages.map { msg ->
                    if (msg.id in ids && !msg.read) msg.copy(read = true) else msg
                },
            )
        }
    }

    /** Marks every assistant bubble as read (the "全部已读" action). */
    @Synchronized
    fun markAllRead() {
        update { current ->
            if (current.chatMessages.none { it.role == "assistant" && !it.read }) return@update current
            current.copy(
                chatMessages = current.chatMessages.map { msg ->
                    if (msg.role == "assistant" && !msg.read) msg.copy(read = true) else msg
                },
            )
        }
    }

    /** Toggles the read flag of one bubble (long-press menu「标为已读 / 标为未读」). */
    @Synchronized
    fun setMessageRead(messageId: String, read: Boolean) {
        update { current ->
            if (current.chatMessages.none { it.id == messageId && it.read != read }) return@update current
            current.copy(
                chatMessages = current.chatMessages.map { msg ->
                    if (msg.id == messageId) msg.copy(read = read) else msg
                },
            )
        }
    }

    /**
     * Deletes one bubble. Pending proposals referenced only by this bubble (including the
     * folded updates of a merged bubble) are dropped too, so the reminder never resurfaces
     * in focus cards or「今日要事」.
     */
    @Synchronized
    fun deleteChatMessage(messageId: String): Boolean {
        var removed = false
        update { current ->
            val target = current.chatMessages.firstOrNull { it.id == messageId } ?: return@update current
            removed = true
            val keptChats = current.chatMessages.filterNot { it.id == messageId }
            val linkedIds = (listOf(target.proposalId) + target.mergedUpdates.map { it.proposalId })
                .filter { it.isNotBlank() }
                .toSet()
            val stillReferenced = keptChats
                .flatMap { msg -> listOf(msg.proposalId) + msg.mergedUpdates.map { it.proposalId } }
                .filter { it.isNotBlank() }
                .toSet()
            val droppable = linkedIds - stillReferenced
            current.copy(
                chatMessages = keptChats,
                proposals = current.proposals.filterNot {
                    it.status == ProposalStatus.PENDING && it.id in droppable
                },
            )
        }
        return removed
    }

    /** Updates the owner's background-lookup settings (SMS / web / read-only recon). */
    @Synchronized
    fun updateReconConfig(transform: (ReconConfig) -> ReconConfig) {
        update { current ->
            val raw = transform(current.recon)
            val sanitized = raw.copy(
                webSources = raw.webSources.map { it.trim() }
                    .filter { it.isNotBlank() && WebSnippetPolicy.isSafePublicUrl(it) }
                    .distinct()
                    .take(ReconConfig.MAX_WEB_SOURCES),
                reconApps = raw.reconApps.map { it.trim() }
                    .filter { ProactiveSignalPolicy.isValidPackageName(it) }
                    .toSet(),
            )
            current.copy(recon = sanitized)
        }
    }

    fun hasProposal(proposalId: String): Boolean = _state.value.proposals.any { it.id == proposalId }

    /**
     * Idempotent insert/refresh for proposals derived from the notification history
     * (ids prefixed with [PROACTIVE_BRIEF_PREFIX]): the same id replaces the stored card
     * (unless the owner already decided on it), and a newer aggregate for the same
     * conversation replaces its stale pending sibling instead of stacking duplicate cards.
     */
    @Synchronized
    fun upsertProposal(proposal: ProactiveProposal) {
        update { current ->
            val sameId = current.proposals.firstOrNull { it.id == proposal.id }
            if (sameId != null) {
                if (sameId.status != ProposalStatus.PENDING) return@update current
                return@update current.copy(
                    proposals = current.proposals.map {
                        if (it.id == proposal.id) proposal.copy(status = ProposalStatus.PENDING) else it
                    },
                )
            }
            val key = proposal.conversationKey.takeIf { it.isNotBlank() }
            val staleSibling = key?.let { conversationKey ->
                current.proposals.firstOrNull {
                    it.status == ProposalStatus.PENDING &&
                        it.id.startsWith(PROACTIVE_BRIEF_PREFIX) &&
                        it.conversationKey == conversationKey
                }
            }
            val other = if (staleSibling != null) {
                current.proposals.filterNot { it.id == staleSibling.id }
            } else {
                current.proposals
            }
            current.copy(
                proposals = (listOf(proposal) + other).take(80),
                chatMessages = appendProposalChatMessage(current.chatMessages, proposal, current.proposals),
            )
        }
    }

    /** Drops pending history-derived cards that have gone stale (default 24h). */
    @Synchronized
    fun pruneStaleBriefProposals(now: Long = System.currentTimeMillis(), maxAgeMs: Long = DEFAULT_BRIEF_TTL_MS) {
        update { current ->
            val kept = current.proposals.filterNot {
                it.id.startsWith(PROACTIVE_BRIEF_PREFIX) &&
                    it.status == ProposalStatus.PENDING &&
                    it.createdAt < now - maxAgeMs
            }
            if (kept.size == current.proposals.size) current else current.copy(proposals = kept)
        }
    }

    /** In-place edit used by the narration polisher to upgrade a template card. */
    @Synchronized
    fun updateProposal(proposalId: String, transform: (ProactiveProposal) -> ProactiveProposal) {
        update { current ->
            if (current.proposals.none { it.id == proposalId }) return@update current
            var updatedTarget: ProactiveProposal? = null
            val nextProposals = current.proposals.map {
                if (it.id == proposalId) {
                    transform(it).also { next -> updatedTarget = next }
                } else it
            }
            val nextChats = updatedTarget?.let { target ->
                val refreshedText = formatProposalChatText(target)
                current.chatMessages.map { msg ->
                    if (msg.proposalId == proposalId && msg.role == "assistant") {
                        if (msg.mergedUpdates.isEmpty()) {
                            msg.copy(
                                text = refreshedText,
                                attachmentHint = target.relatedAttachmentHint,
                                category = if (target.category != ProactiveCategory.ALL) target.category else msg.category,
                                themeKey = ProactiveMergePolicy.topicKey(
                                    target.title.ifBlank { target.situation.ifBlank { target.summary } },
                                ),
                                reconSteps = target.reconSteps,
                                reconSummary = target.reconSummary,
                                mayHaveClearedOriginUnread = target.mayHaveClearedOriginUnread,
                                directSource = target.directSource,
                                // A background recon that may have consumed the origin unread badge
                                // keeps its reminder bubble unread until the owner handles it.
                                read = if (target.mayHaveClearedOriginUnread) false else msg.read,
                            )
                        } else {
                            // A merged bubble already carries the newest update's wording.
                            msg.copy(attachmentHint = target.relatedAttachmentHint.ifBlank { msg.attachmentHint })
                        }
                    } else msg
                }
            } ?: current.chatMessages
            current.copy(proposals = nextProposals, chatMessages = nextChats)
        }
    }

    /**
     * Records a captured trigger: keeps the raw signal for auditing, optionally appends
     * the proposal produced by the decision engine, and writes one action-log entry.
     */
    @Synchronized
    fun recordSignal(signal: ProactiveSignal, proposal: ProactiveProposal?) {
        update { current ->
            val signals = (listOf(signal) + current.signals).take(120)
            val proposals = if (proposal != null) (listOf(proposal) + current.proposals).take(80) else current.proposals
            val log = ProactiveActionLog(
                triggerSummary = "${signal.source.label} · ${signal.sourceApp.ifBlank { "系统" }}",
                actionTaken = "捕获主动信号",
                outcome = if (proposal != null) "已生成待确认建议" else "仅记录信号",
            )
            current.copy(
                signals = signals,
                proposals = proposals,
                actionLogs = (listOf(log) + current.actionLogs).take(120),
                chatMessages = if (proposal != null) appendProposalChatMessage(current.chatMessages, proposal, current.proposals) else current.chatMessages,
            )
        }
    }

    @Synchronized
    fun markProposalStatus(proposalId: String, status: ProposalStatus, actionNote: String) {
        update { current ->
            val target = current.proposals.firstOrNull { it.id == proposalId } ?: return@update current
            val archived = status == ProposalStatus.DISMISSED
            val updated = current.proposals.map {
                if (it.id == proposalId) {
                    it.copy(
                        status = status,
                        category = if (archived) ProactiveCategory.ARCHIVED else it.category,
                    )
                } else it
            }
            val log = ProactiveActionLog(
                triggerSummary = "${target.sourceLabel} · ${target.title}",
                actionTaken = actionNote,
                outcome = when (status) {
                    ProposalStatus.APPROVED -> "已转入 Vela 执行"
                    ProposalStatus.COMPLETED -> "已标记完成"
                    ProposalStatus.DISMISSED -> "已忽略"
                    ProposalStatus.PENDING -> "待处理"
                },
            )
            current.copy(
                proposals = updated,
                actionLogs = (listOf(log) + current.actionLogs).take(120),
                chatMessages = if (archived) {
                    current.chatMessages.map { msg ->
                        if (msg.role == "assistant" && msg.proposalId == proposalId) {
                            msg.copy(category = ProactiveCategory.ARCHIVED)
                        } else msg
                    }
                } else current.chatMessages,
            )
        }
    }

    /**
     * Moves bubbles whose linked proposal was already handled (completed / approved / dismissed)
     * out of the 全部 stream and into the 已归档 tab. Returns how many bubbles were archived.
     */
    @Synchronized
    fun archiveProcessed(): Int {
        var archivedCount = 0
        update { current ->
            val decided = current.proposals
                .filter {
                    it.status == ProposalStatus.COMPLETED ||
                        it.status == ProposalStatus.APPROVED ||
                        it.status == ProposalStatus.DISMISSED
                }
                .map { it.id }
                .toSet()
            if (decided.isEmpty()) return@update current
            val chats = current.chatMessages.map { msg ->
                if (msg.role == "assistant" && msg.proposalId in decided && msg.category != ProactiveCategory.ARCHIVED) {
                    archivedCount++
                    msg.copy(category = ProactiveCategory.ARCHIVED)
                } else msg
            }
            val proposals = current.proposals.map { p ->
                if (p.id in decided && p.category != ProactiveCategory.ARCHIVED) {
                    p.copy(category = ProactiveCategory.ARCHIVED)
                } else p
            }
            if (archivedCount == 0 && proposals == current.proposals) return@update current
            val log = ProactiveActionLog(
                triggerSummary = "主动消息整理",
                actionTaken = "归档已处理消息",
                outcome = if (archivedCount > 0) "已归档 $archivedCount 条" else "已更新归档状态",
            )
            current.copy(
                proposals = proposals,
                chatMessages = chats,
                actionLogs = (listOf(log) + current.actionLogs).take(120),
            )
        }
        return archivedCount
    }

    /**
     * Removes archived bubbles from the stream. Besides stored ARCHIVED bubbles this also
     * includes bubbles archived on the fly: handled proposals and items inside the owner's
     * quiet-hours window ([quietHours], e.g. "23:00 - 07:30").
     */
    @Synchronized
    fun clearArchivedMessages(quietHours: String = ""): Int {
        var removed = 0
        update { current ->
            val decided = current.proposals
                .filter { it.status != ProposalStatus.PENDING || it.level == AutonomyLevel.L1_SILENT }
                .map { it.id }
                .toSet()
            val byId = current.proposals.associateBy { it.id }
            val kept = current.chatMessages.filterNot { msg ->
                val archived = msg.category == ProactiveCategory.ARCHIVED ||
                    (msg.role == "assistant" && msg.proposalId in decided) ||
                    ProactiveCategoryClassifier.effectiveCategory(
                        msg,
                        byId[msg.proposalId],
                        quietHours = ProactiveCategoryClassifier.inQuietHours(msg.timestamp, quietHours),
                    ) == ProactiveCategory.ARCHIVED
                if (archived) removed++
                archived
            }
            if (removed == 0) current else current.copy(chatMessages = kept)
        }
        return removed
    }

    @Synchronized
    fun toggleRule(ruleId: String, enabled: Boolean) {
        update { current ->
            val rule = current.rules.firstOrNull { it.id == ruleId } ?: return@update current
            val updated = current.rules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
            val log = ProactiveActionLog(
                triggerSummary = "规则配置 · ${rule.title}",
                actionTaken = if (enabled) "启用主动规则" else "暂停主动规则",
                outcome = if (enabled) "等待对应权限与触发信号" else "已暂停",
            )
            current.copy(
                rules = updated,
                actionLogs = (listOf(log) + current.actionLogs).take(120),
            )
        }
    }

    @Synchronized
    fun addRule(title: String, source: SignalSource, detail: String, level: AutonomyLevel = AutonomyLevel.L2_PROPOSE) {
        val cleanTitle = title.trim().take(48)
        if (cleanTitle.isEmpty()) return
        val cleanDetail = detail.trim().take(160).ifBlank { "按主人设定的条件触发主动建议" }
        update { current ->
            val rule = ProactiveRule(title = cleanTitle, source = source, detail = cleanDetail, level = level, enabled = true)
            val log = ProactiveActionLog(
                triggerSummary = "新建规则 · $cleanTitle",
                actionTaken = "已保存规则（${source.label}）",
                outcome = "已启用",
            )
            current.copy(
                rules = (listOf(rule) + current.rules).take(40),
                actionLogs = (listOf(log) + current.actionLogs).take(120),
            )
        }
    }

    @Synchronized
    fun deleteRule(ruleId: String) {
        update { current ->
            current.copy(rules = current.rules.filterNot { it.id == ruleId })
        }
    }

    @Synchronized
    fun whitelistMap(): Map<String, String> = _state.value.whitelistMap()

    /**
     * Adds an app to the listener whitelist. Invalid package names, Vela itself and
     * duplicates are ignored; the list is capped at [ProactiveSignalPolicy.MAX_WHITELIST_APPS].
     */
    @Synchronized
    fun addWhitelistApp(packageName: String, label: String = "") {
        val pkg = packageName.trim()
        if (!ProactiveSignalPolicy.isValidPackageName(pkg) || pkg == ProactiveSignalPolicy.SELF_PACKAGE) return
        val cleanLabel = label.trim().take(ProactiveSignalPolicy.MAX_APP_LABEL_CHARS).ifBlank { pkg.substringAfterLast('.') }
        update { current ->
            if (current.whitelist.any { it.packageName == pkg }) return@update current
            if (current.whitelist.size >= ProactiveSignalPolicy.MAX_WHITELIST_APPS) return@update current
            val log = ProactiveActionLog(
                triggerSummary = "允许留意 · $cleanLabel",
                actionTaken = "加入允许列表",
                outcome = "会留意这个应用的通知",
            )
            current.copy(
                whitelist = current.whitelist + WhitelistApp(pkg, cleanLabel),
                actionLogs = (listOf(log) + current.actionLogs).take(120),
            )
        }
    }

    @Synchronized
    fun removeWhitelistApp(packageName: String) {
        val pkg = packageName.trim()
        update { current ->
            val target = current.whitelist.firstOrNull { it.packageName == pkg } ?: return@update current
            val log = ProactiveActionLog(
                triggerSummary = "允许留意 · ${target.displayName}",
                actionTaken = "移出允许列表",
                outcome = "不再记录该应用通知",
            )
            current.copy(
                whitelist = current.whitelist.filterNot { it.packageName == pkg },
                actionLogs = (listOf(log) + current.actionLogs).take(120),
            )
        }
    }

    @Synchronized
    fun addPracticeProposal() {
        val sample = ProactiveProposal(
            source = SignalSource.MANUAL,
            sourceLabel = "演练信号 · 学习通",
            title = "《数据结构》实验三明晚截止",
            summary = "学习通发来作业通知：《数据结构》实验三需在明晚 23:59 前提交。",
            recommendedPrompt = "帮我结合我文件里的学习资料，整理一份《数据结构》实验三的完成清单，先列出步骤并问我需要优先处理哪一项。",
            relatedAttachmentHint = "可联动我文件里的 PDF / Markdown 课件",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            situation = "学习通刚发来《数据结构》实验三的作业通知，明晚 23:59 截止（本地演练，并非真实通知）。",
            assistantPitch = "我可以先帮你看清题目要求，再对照你文件里的课件列个完成提纲；也可以先把明晚的截止时间记进日历，免得忘。",
            suggestedActions = listOf(
                ProposalActionOption(label = "看题目并列提纲", prompt = "帮我打开学习通看清《数据结构》实验三的题目要求，再对照我文件里的课件列出完成提纲。", kind = ProposalActionOption.KIND_CHAT),
                ProposalActionOption(label = "加个截止提醒", prompt = "帮我记下《数据结构》实验三明晚 23:59 截止，整理成待办提醒。", kind = ProposalActionOption.KIND_CHAT),
            ),
            conversationSeed = "学习通通知：《数据结构》实验三，明晚 23:59 截止。",
            contextSummary = "学习通通知：《数据结构》实验三，明晚 23:59 截止。需要提交实验报告。",
            sourceApp = "com.chaoxing.mobile",
            conversationKey = "com.chaoxing.mobile|学习通",
            category = ProactiveCategory.STUDY,
        )
        addProposal(sample)
    }

    private fun update(transform: (ProactiveSnapshot) -> ProactiveSnapshot) {
        val next = transform(_state.value)
        _state.value = next
        persist(next)
    }

    private fun load(): ProactiveSnapshot {
        if (!storageFile.isFile) return ProactiveSnapshot()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val proposals = root.optJSONArray("proposals").toProposalList()
            val rules = root.optJSONArray("rules").toRuleList().ifEmpty { ProactiveSnapshot.defaultRules() }
            val logs = root.optJSONArray("actionLogs").toLogList()
            val signals = root.optJSONArray("signals").toSignalList()
            val whitelist = root.optJSONArray("whitelist")?.toWhitelistList() ?: ProactiveSnapshot.defaultWhitelist()
            val recon = root.optJSONObject("recon")?.toReconConfig() ?: ReconConfig()
            val savedChats = root.optJSONArray("chatMessages").toChatMessageList()
            val chatMessages = if (savedChats.isNotEmpty()) {
                savedChats
            } else {
                proposals
                    .filter { it.status == ProposalStatus.PENDING && it.level != AutonomyLevel.L1_SILENT }
                    .take(6)
                    .asReversed()
                    .map { toChatMessage(it) }
            }
            ProactiveSnapshot(
                proposals = proposals,
                rules = rules,
                actionLogs = logs,
                signals = signals,
                whitelist = whitelist,
                chatMessages = chatMessages,
                recon = recon,
            )
        }.getOrElse { ProactiveSnapshot() }
    }

    private fun persist(snapshot: ProactiveSnapshot) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("proposals", JSONArray().apply {
                    snapshot.proposals.forEach { p ->
                        put(JSONObject().apply {
                            put("id", p.id)
                            put("source", p.source.wireName)
                            put("sourceLabel", p.sourceLabel)
                            put("title", p.title)
                            put("summary", p.summary)
                            put("recommendedPrompt", p.recommendedPrompt)
                            put("relatedAttachmentHint", p.relatedAttachmentHint)
                            put("level", p.level.wireName)
                            put("status", p.status.wireName)
                            put("preferSecondaryDisplay", p.preferSecondaryDisplay)
                            put("createdAt", p.createdAt)
                            put("situation", p.situation)
                            put("assistantPitch", p.assistantPitch)
                            put("conversationSeed", p.conversationSeed)
                            put("contextSummary", p.contextSummary)
                            put("sourceApp", p.sourceApp)
                            put("conversationKey", p.conversationKey)
                            put("category", p.category.wireName)
                            if (p.reconSteps > 0) put("reconSteps", p.reconSteps)
                            if (p.reconSummary.isNotBlank()) put("reconSummary", p.reconSummary)
                            if (p.mayHaveClearedOriginUnread) put("mayHaveClearedOriginUnread", true)
                            if (p.directSource.isNotBlank()) put("directSource", p.directSource)
                            put("suggestedActions", JSONArray().apply {
                                p.suggestedActions.forEach { option ->
                                    put(JSONObject().apply {
                                        put("id", option.id)
                                        put("label", option.label)
                                        put("prompt", option.prompt)
                                        put("kind", option.kind)
                                    })
                                }
                            })
                        })
                    }
                })
                put("rules", JSONArray().apply {
                    snapshot.rules.forEach { r ->
                        put(JSONObject().apply {
                            put("id", r.id)
                            put("title", r.title)
                            put("source", r.source.wireName)
                            put("detail", r.detail)
                            put("level", r.level.wireName)
                            put("enabled", r.enabled)
                        })
                    }
                })
                put("actionLogs", JSONArray().apply {
                    snapshot.actionLogs.forEach { l ->
                        put(JSONObject().apply {
                            put("id", l.id)
                            put("triggerSummary", l.triggerSummary)
                            put("actionTaken", l.actionTaken)
                            put("outcome", l.outcome)
                            put("timestamp", l.timestamp)
                        })
                    }
                })
                put("signals", JSONArray().apply {
                    snapshot.signals.forEach { s ->
                        put(JSONObject().apply {
                            put("id", s.id)
                            put("source", s.source.wireName)
                            put("sourceApp", s.sourceApp)
                            put("sourceLabel", s.sourceLabel)
                            put("title", s.title)
                            put("content", s.content)
                            put("dedupKey", s.dedupKey)
                            put("createdAt", s.createdAt)
                        })
                    }
                })
                put("whitelist", JSONArray().apply {
                    snapshot.whitelist.forEach { app ->
                        put(JSONObject().apply {
                            put("packageName", app.packageName)
                            put("label", app.label)
                        })
                    }
                })
                put("chatMessages", JSONArray().apply {
                    snapshot.chatMessages.forEach { msg ->
                        put(JSONObject().apply {
                            put("id", msg.id)
                            put("role", msg.role)
                            put("text", msg.text)
                            put("timestamp", msg.timestamp)
                            put("sourceLabel", msg.sourceLabel)
                            put("proposalId", msg.proposalId)
                            put("attachmentHint", msg.attachmentHint)
                            put("category", msg.category.wireName)
                            put("sourceApp", msg.sourceApp)
                            put("conversationKey", msg.conversationKey)
                            put("themeKey", msg.themeKey)
                            if (msg.fallbackReason.isNotBlank()) put("fallbackReason", msg.fallbackReason)
                            if (msg.retryPrompt.isNotBlank()) put("retryPrompt", msg.retryPrompt)
                            if (msg.read) put("read", true)
                            if (msg.reconSteps > 0) put("reconSteps", msg.reconSteps)
                            if (msg.reconSummary.isNotBlank()) put("reconSummary", msg.reconSummary)
                            if (msg.mayHaveClearedOriginUnread) put("mayHaveClearedOriginUnread", true)
                            if (msg.directSource.isNotBlank()) put("directSource", msg.directSource)
                            put("mergedUpdates", JSONArray().apply {
                                msg.mergedUpdates.forEach { update ->
                                    put(JSONObject().apply {
                                        put("id", update.id)
                                        put("text", update.text)
                                        put("sourceLabel", update.sourceLabel)
                                        put("timestamp", update.timestamp)
                                        put("proposalId", update.proposalId)
                                    })
                                }
                            })
                        })
                    }
                })
                put("recon", JSONObject().apply {
                    put("enabled", snapshot.recon.enabled)
                    put("smsEnabled", snapshot.recon.smsEnabled)
                    put("webLookupEnabled", snapshot.recon.webLookupEnabled)
                    put("webSources", JSONArray().apply { snapshot.recon.webSources.forEach { put(it) } })
                    put("reconApps", JSONArray().apply { snapshot.recon.reconApps.forEach { put(it) } })
                })
            }
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun JSONArray?.toProposalList(): List<ProactiveProposal> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val obj = optJSONObject(i) ?: continue
                add(
                    ProactiveProposal(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        source = SignalSource.fromWire(obj.optString("source")),
                        sourceLabel = obj.optString("sourceLabel"),
                        title = obj.optString("title"),
                        summary = obj.optString("summary"),
                        recommendedPrompt = obj.optString("recommendedPrompt"),
                        relatedAttachmentHint = obj.optString("relatedAttachmentHint"),
                        level = AutonomyLevel.fromWire(obj.optString("level")),
                        status = ProposalStatus.fromWire(obj.optString("status")),
                        preferSecondaryDisplay = obj.optBoolean("preferSecondaryDisplay", true),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        situation = obj.optString("situation"),
                        assistantPitch = obj.optString("assistantPitch"),
                        suggestedActions = obj.optJSONArray("suggestedActions").toActionOptions(),
                        conversationSeed = obj.optString("conversationSeed"),
                        contextSummary = obj.optString("contextSummary"),
                        sourceApp = obj.optString("sourceApp"),
                        conversationKey = obj.optString("conversationKey"),
                        category = ProactiveCategory.fromWire(obj.optString("category")) ?: ProactiveCategory.ALL,
                        reconSteps = obj.optInt("reconSteps", 0).coerceAtLeast(0),
                        reconSummary = obj.optString("reconSummary"),
                        mayHaveClearedOriginUnread = obj.optBoolean("mayHaveClearedOriginUnread", false),
                        directSource = obj.optString("directSource"),
                    )
                )
            }
        }
    }

    private fun JSONArray?.toActionOptions(): List<ProposalActionOption> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val obj = optJSONObject(i) ?: continue
                val label = obj.optString("label").trim()
                if (label.isEmpty()) continue
                add(
                    ProposalActionOption(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        label = label.take(24),
                        prompt = obj.optString("prompt").take(600),
                        kind = obj.optString("kind").ifBlank { ProposalActionOption.KIND_CHAT },
                    )
                )
            }
        }
    }

    private fun JSONArray?.toRuleList(): List<ProactiveRule> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val obj = optJSONObject(i) ?: continue
                add(
                    ProactiveRule(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        title = obj.optString("title"),
                        source = SignalSource.fromWire(obj.optString("source")),
                        detail = obj.optString("detail"),
                        level = AutonomyLevel.fromWire(obj.optString("level")),
                        enabled = obj.optBoolean("enabled", false),
                    )
                )
            }
        }
    }

    private fun JSONArray?.toLogList(): List<ProactiveActionLog> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val obj = optJSONObject(i) ?: continue
                add(
                    ProactiveActionLog(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        triggerSummary = obj.optString("triggerSummary"),
                        actionTaken = obj.optString("actionTaken"),
                        outcome = obj.optString("outcome"),
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    )
                )
            }
        }
    }

    private fun JSONArray?.toSignalList(): List<ProactiveSignal> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val obj = optJSONObject(i) ?: continue
                add(
                    ProactiveSignal(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        source = SignalSource.fromWire(obj.optString("source")),
                        sourceApp = obj.optString("sourceApp"),
                        title = obj.optString("title"),
                        content = obj.optString("content"),
                        dedupKey = obj.optString("dedupKey"),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        sourceLabel = obj.optString("sourceLabel"),
                    )
                )
            }
        }
    }

    private fun JSONArray?.toWhitelistList(): List<WhitelistApp>? {
        if (this == null) return null
        val result = ArrayList<WhitelistApp>()
        for (i in 0 until length()) {
            val obj = optJSONObject(i) ?: continue
            val pkg = obj.optString("packageName").trim()
            if (!ProactiveSignalPolicy.isValidPackageName(pkg)) continue
            if (result.any { it.packageName == pkg }) continue
            result += WhitelistApp(pkg, obj.optString("label").trim().take(ProactiveSignalPolicy.MAX_APP_LABEL_CHARS))
        }
        return result.take(ProactiveSignalPolicy.MAX_WHITELIST_APPS)
    }

    private fun JSONObject.toReconConfig(): ReconConfig {
        val sources = optJSONArray("webSources")?.let { array ->
            buildList {
                for (i in 0 until array.length()) {
                    val url = array.optString(i).trim()
                    if (url.isNotBlank() && WebSnippetPolicy.isSafePublicUrl(url) && none { it == url }) add(url)
                }
            }.take(ReconConfig.MAX_WEB_SOURCES)
        }.orEmpty()
        val apps = optJSONArray("reconApps")?.let { array ->
            buildList {
                for (i in 0 until array.length()) {
                    val pkg = array.optString(i).trim()
                    if (pkg.isNotBlank() && ProactiveSignalPolicy.isValidPackageName(pkg) && none { it == pkg }) add(pkg)
                }
            }
        }?.toSet()
        return ReconConfig(
            enabled = optBoolean("enabled", ReconConfig().enabled),
            smsEnabled = optBoolean("smsEnabled", false),
            webLookupEnabled = optBoolean("webLookupEnabled", true),
            webSources = sources,
            reconApps = apps ?: ReconConfig.DEFAULT_RECON_APPS,
        )
    }

    private fun appendProposalChatMessage(
        existing: List<ProactiveChatMessage>,
        proposal: ProactiveProposal,
        proposals: List<ProactiveProposal> = emptyList(),
    ): List<ProactiveChatMessage> {
        if (proposal.level == AutonomyLevel.L1_SILENT) return existing
        if (existing.any { it.proposalId == proposal.id }) return existing
        val candidate = toChatMessage(proposal)
        val decidedIds = proposals
            .filter { it.status == ProposalStatus.DISMISSED || it.level == AutonomyLevel.L1_SILENT }
            .map { it.id }
            .toSet()
        val mergeIndex = existing.indexOfLast { msg ->
            msg.role == "assistant" && msg.proposalId.isNotBlank() && msg.proposalId !in decidedIds &&
                msg.category != ProactiveCategory.ARCHIVED &&
                ProactiveMergePolicy.canMerge(msg, candidate)
        }
        return if (mergeIndex >= 0) {
            existing.mapIndexed { index, msg ->
                if (index == mergeIndex) ProactiveMergePolicy.mergeInto(msg, candidate) else msg
            }.takeLast(MAX_CHAT_MESSAGES)
        } else {
            (existing + candidate).takeLast(MAX_CHAT_MESSAGES)
        }
    }

    private fun toChatMessage(proposal: ProactiveProposal): ProactiveChatMessage = ProactiveChatMessage(
        role = "assistant",
        text = formatProposalChatText(proposal),
        timestamp = proposal.createdAt,
        sourceLabel = proposal.sourceLabel.ifBlank { proposal.source.label },
        proposalId = proposal.id,
        attachmentHint = proposal.relatedAttachmentHint,
        category = proposal.category,
        sourceApp = proposal.sourceApp,
        conversationKey = proposal.conversationKey,
        themeKey = ProactiveMergePolicy.topicKey(
            proposal.title.ifBlank { proposal.situation.ifBlank { proposal.summary } },
        ),
        reconSteps = proposal.reconSteps,
        reconSummary = proposal.reconSummary,
        mayHaveClearedOriginUnread = proposal.mayHaveClearedOriginUnread,
        directSource = proposal.directSource,
    )

    private fun formatProposalChatText(proposal: ProactiveProposal): String {
        val pitch = proposal.assistantPitch.trim()
        val situation = proposal.situation.trim()
        val summary = proposal.summary.trim()
        val title = proposal.title.trim()
        return when {
            pitch.isNotBlank() -> pitch
            situation.isNotBlank() -> situation
            summary.isNotBlank() -> summary
            else -> title.ifBlank { "我有条新消息想跟你说。" }
        }.take(600)
    }

    private fun JSONArray?.toChatMessageList(): List<ProactiveChatMessage> {
        if (this == null) return emptyList()
        var lastVisible: ProactiveCategory? = null
        val messages = ArrayList<ProactiveChatMessage>()
        for (i in 0 until length()) {
            val obj = optJSONObject(i) ?: continue
            val text = obj.optString("text").trim()
            if (text.isEmpty()) continue
            val role = if (obj.optString("role") == "user") "user" else "assistant"
            val sourceLabel = obj.optString("sourceLabel")
            val sourceApp = obj.optString("sourceApp")
            val proposalId = obj.optString("proposalId")
            val stored = ProactiveCategory.fromWire(obj.optString("category"))
            // Legacy messages without a stored category are classified from their own text;
            // replies without a topic of their own follow the latest visible assistant bubble.
            var category = stored ?: ProactiveCategoryClassifier.classifyText(
                sourceLabel = sourceLabel,
                text = text,
                sourceApp = sourceApp,
            )
            if (stored == null && (role == "user" || proposalId.isBlank()) && lastVisible != null) {
                category = lastVisible!!
            }
            if (role == "assistant" && category != ProactiveCategory.ALL && category != ProactiveCategory.ARCHIVED) {
                lastVisible = category
            }
            messages += ProactiveChatMessage(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                role = role,
                text = text.take(2000),
                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                sourceLabel = sourceLabel,
                proposalId = proposalId,
                attachmentHint = obj.optString("attachmentHint"),
                category = category,
                mergedUpdates = obj.optJSONArray("mergedUpdates").toMergedUpdates(),
                sourceApp = sourceApp,
                conversationKey = obj.optString("conversationKey"),
                themeKey = obj.optString("themeKey"),
                fallbackReason = obj.optString("fallbackReason").take(160),
                retryPrompt = obj.optString("retryPrompt").take(800),
                read = obj.optBoolean("read", false),
                reconSteps = obj.optInt("reconSteps", 0).coerceAtLeast(0),
                reconSummary = obj.optString("reconSummary"),
                mayHaveClearedOriginUnread = obj.optBoolean("mayHaveClearedOriginUnread", false),
                directSource = obj.optString("directSource"),
            )
        }
        return messages.takeLast(MAX_CHAT_MESSAGES)
    }

    private fun JSONArray?.toMergedUpdates(): List<ProactiveMergedUpdate> {
        if (this == null) return emptyList()
        val result = ArrayList<ProactiveMergedUpdate>()
        for (i in 0 until length()) {
            val obj = optJSONObject(i) ?: continue
            val text = obj.optString("text").trim()
            if (text.isEmpty()) continue
            result += ProactiveMergedUpdate(
                id = obj.optString("id"),
                text = text.take(2000),
                sourceLabel = obj.optString("sourceLabel"),
                timestamp = obj.optLong("timestamp", 0L),
                proposalId = obj.optString("proposalId"),
            )
        }
        return result.take(ProactiveMergePolicy.MAX_MERGED_UPDATES)
    }

    companion object {
        const val DEFAULT_BRIEF_TTL_MS = 24L * 60L * 60L * 1000L
        private const val MAX_CHAT_MESSAGES = 120
    }
}

/** Id prefix of proposals derived from aggregated notification history. */
const val PROACTIVE_BRIEF_PREFIX = "brief-"
