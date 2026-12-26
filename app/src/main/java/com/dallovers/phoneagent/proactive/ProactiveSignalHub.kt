package com.dallovers.phoneagent.proactive

import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Hook for Member C's decision engine.
 *
 * Triggers only ever produce a [ProactiveSignal]; turning it into an actionable
 * [ProactiveProposal] is delegated to this interface. The default engine below is a
 * deterministic, natural-language template fallback so the end-to-end path works before
 * the brain lands; Member C can swap [ProactiveSignalHub.engine] at runtime without
 * touching triggers.
 */
fun interface SignalProposalEngine {
    /** Returns null to record the signal without surfacing a proposal card. */
    fun propose(signal: ProactiveSignal, rule: ProactiveRule): ProactiveProposal?
}

/** Why a raw trigger was dropped before reaching the hub. */
enum class SuppressionReason(val label: String) {
    SELF_NOTIFICATION("Vela 自身通知"),
    NO_RULE_ENABLED("没有启用对应主动规则"),
    MUTED_APP("应用在屏蔽名单"),
    NO_KEYWORD("未命中关键词"),
    DUPLICATE("重复信号"),
    COOLDOWN("冷却窗口内"),
}

sealed interface SignalOutcome {
    data class Accepted(val signal: ProactiveSignal, val proposal: ProactiveProposal?) : SignalOutcome
    data class Suppressed(val reason: SuppressionReason) : SignalOutcome
}

/**
 * Single entry point that every trigger (notification listener, screenshot watcher,
 * patrol worker, calendar watcher) calls. It applies, in order: rule enabled check,
 * self/muted check, keyword pre-filter, dedup window, cooldown window, then hands the
 * signal to the proposal engine and records it in [ProactiveStore].
 *
 * [ProactiveSignal.content] keeps the full original body (no early truncation) because
 * deadline extraction and course-material matching depend on the raw text.
 */
class ProactiveSignalHub(
    private val store: ProactiveStore,
    private val ledger: SignalDedupLedger = SignalDedupLedger(null),
    /**
     * Apps the owner muted (v0.5: all apps are accepted by default, only muted ones are
     * dropped). Null means "follow the owner's muted list in [AdBlockShieldStore]".
     */
    private val mutedApps: () -> Set<String> = { emptySet() },
    private val notificationKeywords: List<String> = ProactiveSignalPolicy.NOTIFICATION_KEYWORDS,
    private val screenshotKeywords: List<String> = ProactiveSignalPolicy.SCREENSHOT_KEYWORDS,
    private val dedupWindowMs: Long = ProactiveSignalPolicy.DEFAULT_DEDUP_WINDOW_MS,
    private val cooldownMs: Long = ProactiveSignalPolicy.DEFAULT_COOLDOWN_MS,
    engine: SignalProposalEngine = DefaultSignalProposalEngine,
    /** Owner-configured quiet hours check: during quiet hours new items land in ARCHIVED. */
    private val quietCheck: (Long) -> Boolean = { false },
) {
    /** Hot-swappable by Member C's decision engine. */
    @Volatile
    var engine: SignalProposalEngine = engine

    @Synchronized
    fun submit(
        source: SignalSource,
        sourceApp: String,
        title: String,
        content: String,
        now: Long = System.currentTimeMillis(),
        cooldownScope: String = "",
        dedupMaterial: String = "",
        cooldownWindowMs: Long = -1L,
        /** Real app label resolved by the listener; blank falls back to the known-label map. */
        appLabel: String = "",
    ): SignalOutcome {
        val rules = store.state.value.rules.filter { it.enabled && it.source == source }
        if (rules.isEmpty()) return SignalOutcome.Suppressed(SuppressionReason.NO_RULE_ENABLED)

        val cleanApp = sourceApp.trim().take(120)
        val knownLabels = store.whitelistMap()
        if (source == SignalSource.NOTIFICATION) {
            if (cleanApp == ProactiveSignalPolicy.SELF_PACKAGE) {
                return SignalOutcome.Suppressed(SuppressionReason.SELF_NOTIFICATION)
            }
            // v0.5: every app is listened to by default; only the owner's muted list is dropped.
            if (cleanApp in mutedApps()) {
                return SignalOutcome.Suppressed(SuppressionReason.MUTED_APP)
            }
        }

        // Keep the original body intact; only guard against pathological sizes.
        val cleanTitle = title.trim().take(MAX_TITLE_CHARS)
        val cleanContent = content.trim().take(MAX_CONTENT_CHARS)
        val merged = if (cleanTitle.isEmpty()) cleanContent else "$cleanTitle\n$cleanContent"
        if (merged.isBlank()) return SignalOutcome.Suppressed(SuppressionReason.NO_KEYWORD)

        val keywords = when (source) {
            SignalSource.NOTIFICATION -> notificationKeywords
            SignalSource.SCREENSHOT -> screenshotKeywords
            else -> emptyList()
        }
        if (keywords.isNotEmpty() && ProactiveSignalPolicy.matchedKeywords(merged, keywords).isEmpty()) {
            return SignalOutcome.Suppressed(SuppressionReason.NO_KEYWORD)
        }

        val key = ProactiveSignalPolicy.dedupKey(source, cleanApp, dedupMaterial.ifBlank { merged })
        if (ledger.isDuplicate(key, now, dedupWindowMs)) {
            return SignalOutcome.Suppressed(SuppressionReason.DUPLICATE)
        }
        val scope = cooldownScope.ifBlank { "${source.wireName}:${cleanApp.ifEmpty { "system" }}" }
        val effectiveCooldown = if (cooldownWindowMs >= 0L) cooldownWindowMs else cooldownMs
        if (effectiveCooldown > 0L && ledger.inCooldown(scope, now, effectiveCooldown)) {
            return SignalOutcome.Suppressed(SuppressionReason.COOLDOWN)
        }

        val signal = ProactiveSignal(
            source = source,
            sourceApp = cleanApp,
            title = cleanTitle,
            content = cleanContent,
            dedupKey = key,
            createdAt = now,
            sourceLabel = appLabel.trim().take(40).ifBlank { ProactiveSignalPolicy.appLabel(cleanApp, knownLabels) },
        )
        val rule = rules.first()
        val proposal = engine.propose(signal, rule)?.let { raw ->
            when {
                quietCheck(now) -> raw.copy(category = ProactiveCategory.ARCHIVED)
                raw.category == ProactiveCategory.ALL ->
                    raw.copy(category = ProactiveCategoryClassifier.classify(raw))
                else -> raw
            }
        }
        ledger.remember(key, scope, now)
        store.recordSignal(signal, proposal)
        return SignalOutcome.Accepted(signal, proposal)
    }

    companion object {
        const val MAX_TITLE_CHARS = 200
        const val MAX_CONTENT_CHARS = 8000
    }
}

/**
 * Deterministic template engine used until Member C's brain takes over.
 *
 * It still writes natural, human language (situation / assistantPitch / scene-specific
 * action chips / conversation seed) instead of dumping raw OCR or mechanical rule text.
 * Every proposal stays L2 (needs confirmation) and never executes anything by itself.
 */
object DefaultSignalProposalEngine : SignalProposalEngine {
    override fun propose(signal: ProactiveSignal, rule: ProactiveRule): ProactiveProposal? =
        when (signal.source) {
            SignalSource.NOTIFICATION -> notificationProposal(signal)
            SignalSource.SCREENSHOT -> screenshotProposal(signal)
            SignalSource.SCHEDULE -> scheduleProposal(signal)
            SignalSource.FILE_CHANGE -> fileChangeProposal(signal)
            SignalSource.CALENDAR -> calendarProposal(signal)
            SignalSource.MANUAL -> null
        }

    private fun nowZone(): ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())

    private fun notificationProposal(signal: ProactiveSignal): ProactiveProposal {
        val app = signal.sourceLabel.takeIf { it.isNotBlank() }
            ?: ProactiveSignalPolicy.appLabel(signal.sourceApp)
        val headline = signal.title.ifBlank { "$app 新通知" }.take(60)
        val body = signal.content.replace('\n', ' ').trim()
        val merged = "${signal.title}\n${signal.content}"
        val deadline = DeadlineParser.find(merged, nowZone())
        val situation = if (deadline != null) {
            "$app 发来一条关于「$headline」的通知，提到 ${deadline.dateLabel} 这个时间点。"
        } else {
            "$app 发来一条通知：「$headline」${if (body.isNotBlank()) "——${body.take(40)}" else ""}"
        }
        val pitch = buildString {
            append("我可以帮你打开$app 看清具体要求")
            append(if (deadline != null) "，把 ${deadline.dateLabel} 记进日历" else "")
            append("，或者结合你文件里的课件先列一份要点清单。")
        }
        val actions = buildList {
            add(
                ProposalActionOption(
                    label = "帮我理一理",
                    prompt = "帮我看看${app}这条通知「$headline」：${body.take(200)}。判断要不要马上处理，并结合我文件里的资料列出下一步清单。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            )
            if (deadline != null) {
                add(
                    ProposalActionOption(
                        label = "加个提醒",
                        prompt = "把${app}通知里「$headline」的截止时间 ${deadline.dateLabel} 记进日历提醒。",
                        kind = ProposalActionOption.KIND_CALENDAR,
                    ),
                )
            }
            add(
                ProposalActionOption(
                    label = "拟个回复",
                    prompt = "针对${app}里的「$headline」，帮我拟一条礼貌简洁的回复草稿，先给我看，不要直接发送。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            )
        }.take(3)
        return ProactiveProposal(
            source = SignalSource.NOTIFICATION,
            sourceLabel = app,
            title = headline,
            summary = situation.take(220),
            recommendedPrompt = "帮我处理${app}的这条通知：「$headline」。先核对要求和截止时间" +
                (deadline?.let { "（${it.dateLabel}）" } ?: "") +
                "，结合我文件里的学习资料给出下一步行动清单，涉及发送或提交前先问我确认。",
            relatedAttachmentHint = if (deadline != null) "可一键写入系统日历 · 可联动我文件里的课件" else "可联动我文件里的课件",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            situation = situation.take(240),
            assistantPitch = pitch,
            suggestedActions = actions,
            conversationSeed = "关于${app}的这条通知：「$headline」。${body.take(160)}",
            contextSummary = "$app\n${signal.title}\n${signal.content}".trim().take(2000),
            sourceApp = signal.sourceApp,
            conversationKey = ProactiveSignalPolicy.threadKey(
                signal.sourceApp,
                signal.title.take(40).ifBlank { app },
            ),
        )
    }

    private fun screenshotProposal(signal: ProactiveSignal): ProactiveProposal {
        val content = signal.content
        val mergedTitle = "${signal.title}\n$content"
        val deadline = DeadlineParser.find(mergedTitle, nowZone())
        val link = Regex("https?://[^\\s，。；、）)】\\]\"'<>]+").find(content)?.value
        val body = content.replace('\n', ' ').trim()
        val situation = when {
            deadline != null && signal.title.isNotBlank() ->
                "你刚截的图是「${signal.title.take(30)}」，里面写着 ${deadline.dateLabel} 截止。"
            deadline != null -> "你刚截的图里提到 ${deadline.dateLabel} 这个截止时间。"
            signal.title.isNotBlank() -> "你刚截的图里提到「${signal.title.take(30)}」，看起来有需要留意的事项。"
            else -> "你刚截的图里有需要留意的线索。"
        }
        val pitch = buildString {
            append("我可以帮你把这些线索整理成待办")
            if (deadline != null) append("，先把 ${deadline.dateLabel} 记进日历")
            if (link != null) append("，也可以打开链接帮你看看具体要求")
            append("；需要的话我们再一起商量怎么安排。")
        }
        val actions = buildList {
            add(
                ProposalActionOption(
                    label = "整理成待办",
                    prompt = "我刚截了一张图，上面的信息是：${body.take(300)}。帮我整理成清晰的待办清单，并标出最重要的截止时间。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            )
            if (deadline != null) {
                add(
                    ProposalActionOption(
                        label = "加进日历",
                        prompt = "根据这张截图里的 ${deadline.dateLabel} 截止时间，帮我创建日历提醒。",
                        kind = ProposalActionOption.KIND_CALENDAR,
                    ),
                )
            }
            if (link != null) {
                add(
                    ProposalActionOption(
                        label = "看看链接",
                        prompt = "帮我看看这个链接里的内容并总结要点：$link",
                        kind = ProposalActionOption.KIND_CHAT,
                    ),
                )
            }
        }.take(3)
        return ProactiveProposal(
            source = SignalSource.SCREENSHOT,
            sourceLabel = "截屏识别",
            title = signal.title.take(60).ifBlank { "截图里发现待办线索" },
            summary = situation.take(220),
            recommendedPrompt = "我刚截了一张图，识别到的信息是：${body.take(400)}。帮我整理成待办，" +
                (deadline?.let { "并把 ${it.dateLabel} 的截止时间记进日历或提醒。" } ?: "如果有截止时间请提醒我。"),
            relatedAttachmentHint = if (deadline != null) "可一键写入系统日历" else if (link != null) "包含可打开的链接" else "可收进我的文件",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            situation = situation.take(240),
            assistantPitch = pitch,
            suggestedActions = actions,
            conversationSeed = "我刚截了一张图，上面写着：${body.take(200)}",
            contextSummary = body.take(2000),
            sourceApp = ProactiveSignalPolicy.SCREENSHOT_APP,
            conversationKey = "",
        )
    }

    private fun scheduleProposal(signal: ProactiveSignal): ProactiveProposal {
        val content = signal.content.replace('\n', ' ').trim()
        return ProactiveProposal(
            source = SignalSource.SCHEDULE,
            sourceLabel = "定时帮看",
            title = signal.title.take(60).ifBlank { "今晚定时帮看简报" },
            summary = content.take(220),
            recommendedPrompt = "根据最近一次帮看汇总，帮我整理明天的学习待办，先列出 3 件最重要的事。",
            relatedAttachmentHint = "后台帮看 · 不抢屏幕",
            level = AutonomyLevel.L1_SILENT,
            preferSecondaryDisplay = true,
            situation = content.take(220).ifBlank { "今晚的帮看完成了，没有发现紧急事项。" },
            assistantPitch = "我可以把巡检里提到的待办整理成明天的清单；你忙的话先收着，晚点看也来得及。",
            suggestedActions = listOf(
                ProposalActionOption(
                    label = "整理明天待办",
                    prompt = "根据这次帮看的汇总，帮我整理一份明天最重要的 3 件事清单。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            ),
            conversationSeed = "今晚帮看汇总：$content",
            contextSummary = content.take(2000),
            sourceApp = ProactiveSignalPolicy.SCHEDULE_APP,
            conversationKey = "",
        )
    }

    private fun fileChangeProposal(signal: ProactiveSignal): ProactiveProposal {
        val name = signal.title.ifBlank { "新的课件文件" }
        val situation = "发现新的文件：$name"
        return ProactiveProposal(
            source = SignalSource.FILE_CHANGE,
            sourceLabel = "文件变动",
            title = name.take(60),
            summary = situation,
            recommendedPrompt = "我文件里多了个文件：${signal.title}。帮我按课程收好并生成一份提纲。",
            relatedAttachmentHint = "可按课程收进我的文件",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            situation = situation,
            assistantPitch = "我可以帮你按课程把它归档，并抽一份提纲；如果你想先看看内容，我也可以先读给你听。",
            suggestedActions = listOf(
                ProposalActionOption(
                    label = "归档并生成提纲",
                    prompt = "我文件里多了 $name，帮我按课程收好并生成一份提纲。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
                ProposalActionOption(
                    label = "先看看内容",
                    prompt = "帮我读一下 $name 的主要内容，用几句话总结。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            ),
            conversationSeed = "我文件里多了个文件：$name",
            contextSummary = signal.content.take(2000),
            sourceApp = ProactiveSignalPolicy.FILE_CHANGE_APP,
            conversationKey = "",
        )
    }

    private fun calendarProposal(signal: ProactiveSignal): ProactiveProposal {
        val title = signal.title.ifBlank { "日程快开始了" }
        val situation = "日历里的「$title」快开始了。${signal.content.replace('\n', ' ').take(80)}".trim()
        return ProactiveProposal(
            source = SignalSource.CALENDAR,
            sourceLabel = "日历临近",
            title = title.take(60),
            summary = situation.take(220),
            recommendedPrompt = "日历里的「$title」快开始了：${signal.content.take(300)}。帮我看看要不要提前准备什么，或者提醒我出发。",
            relatedAttachmentHint = "来自系统日历",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            situation = situation.take(240),
            assistantPitch = "我可以帮你整理一下需要带的资料，或者估算出发时间；也可以先帮你把相关课件找出来。",
            suggestedActions = listOf(
                ProposalActionOption(
                    label = "帮我准备一下",
                    prompt = "「$title」快开始了，帮我根据日程信息列出需要准备的东西和出发前要确认的事。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
                ProposalActionOption(
                    label = "找相关课件",
                    prompt = "根据日程「$title」，帮我在我的文件里找一下相关课件和笔记。",
                    kind = ProposalActionOption.KIND_CHAT,
                ),
            ),
            conversationSeed = "日历提醒：「$title」快开始了。${signal.content.take(160)}",
            contextSummary = signal.content.take(1000),
            sourceApp = "calendar",
            conversationKey = "",
        )
    }
}
