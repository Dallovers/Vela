package com.dallovers.phoneagent.proactive

/**
 * Hook for Member C's decision engine.
 *
 * Triggers only ever produce a [ProactiveSignal]; turning it into an actionable
 * [ProactiveProposal] is delegated to this interface. The default engine below is a
 * deterministic template fallback so the end-to-end path works before the brain lands;
 * Member C can swap [ProactiveSignalHub.engine] at runtime without touching triggers.
 */
fun interface SignalProposalEngine {
    /** Returns null to record the signal without surfacing a proposal card. */
    fun propose(signal: ProactiveSignal, rule: ProactiveRule): ProactiveProposal?
}

/** Why a raw trigger was dropped before reaching the hub. */
enum class SuppressionReason(val label: String) {
    SELF_NOTIFICATION("Vela 自身通知"),
    NO_RULE_ENABLED("没有启用对应主动规则"),
    NOT_WHITELISTED("应用不在白名单"),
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
 * patrol worker) calls. It applies, in order: rule enabled check, self/whitelist check,
 * keyword pre-filter, dedup window, cooldown window, then hands the signal to the
 * proposal engine and records it in [ProactiveStore].
 */
class ProactiveSignalHub(
    private val store: ProactiveStore,
    private val ledger: SignalDedupLedger = SignalDedupLedger(null),
    private val whitelist: Map<String, String> = ProactiveSignalPolicy.WHITELIST_APPS,
    private val notificationKeywords: List<String> = ProactiveSignalPolicy.NOTIFICATION_KEYWORDS,
    private val screenshotKeywords: List<String> = ProactiveSignalPolicy.SCREENSHOT_KEYWORDS,
    private val dedupWindowMs: Long = ProactiveSignalPolicy.DEFAULT_DEDUP_WINDOW_MS,
    private val cooldownMs: Long = ProactiveSignalPolicy.DEFAULT_COOLDOWN_MS,
    engine: SignalProposalEngine = DefaultSignalProposalEngine,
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
    ): SignalOutcome {
        val rules = store.state.value.rules.filter { it.enabled && it.source == source }
        if (rules.isEmpty()) return SignalOutcome.Suppressed(SuppressionReason.NO_RULE_ENABLED)

        val cleanApp = sourceApp.trim().take(120)
        if (source == SignalSource.NOTIFICATION) {
            if (cleanApp == ProactiveSignalPolicy.SELF_PACKAGE) {
                return SignalOutcome.Suppressed(SuppressionReason.SELF_NOTIFICATION)
            }
            if (!ProactiveSignalPolicy.isWhitelisted(cleanApp, whitelist)) {
                return SignalOutcome.Suppressed(SuppressionReason.NOT_WHITELISTED)
            }
        }

        val cleanTitle = title.trim().take(160)
        val cleanContent = content.trim().take(2000)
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
        )
        val rule = rules.first()
        val proposal = engine.propose(signal, rule)
        ledger.remember(key, scope, now)
        store.recordSignal(signal, proposal)
        return SignalOutcome.Accepted(signal, proposal)
    }
}

/**
 * Deterministic template engine used until Member C's brain takes over.
 * Every proposal is L2 (needs confirmation) and never executes anything by itself.
 */
object DefaultSignalProposalEngine : SignalProposalEngine {
    override fun propose(signal: ProactiveSignal, rule: ProactiveRule): ProactiveProposal? =
        when (signal.source) {
            SignalSource.NOTIFICATION -> notificationProposal(signal)
            SignalSource.SCREENSHOT -> screenshotProposal(signal)
            SignalSource.SCHEDULE -> scheduleProposal(signal)
            SignalSource.FILE_CHANGE -> fileChangeProposal(signal)
            SignalSource.MANUAL -> null
        }

    private fun notificationProposal(signal: ProactiveSignal): ProactiveProposal {
        val app = ProactiveSignalPolicy.appLabel(signal.sourceApp)
        val headline = signal.title.ifBlank { "$app 新通知" }
        val body = signal.content.replace('\n', ' ').trim().take(90)
        return ProactiveProposal(
            source = SignalSource.NOTIFICATION,
            sourceLabel = "$app · 通知",
            title = headline.take(60),
            summary = body.ifBlank { "收到一条来自 $app 的新消息" },
            recommendedPrompt = "帮我查看${app}的这条通知：「$headline」。判断是否需要立即处理，" +
                "结合当前工作区里的学习资料，给出下一步行动清单并问我优先做哪一项。",
            relatedAttachmentHint = "",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
        )
    }

    private fun screenshotProposal(signal: ProactiveSignal): ProactiveProposal {
        val lines = signal.content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val deadlineLine = lines.firstOrNull { it.startsWith("截止：") }
        val linkLine = lines.firstOrNull { it.startsWith("链接：") }
        val excerptLine = lines.firstOrNull { it.startsWith("摘录：") }?.removePrefix("摘录：")?.trim()
        val compactSummary = listOfNotNull(deadlineLine, linkLine)
            .ifEmpty { listOfNotNull(excerptLine ?: signal.content.replace('\n', ' ').trim()) }
            .joinToString(" · ")
            .take(110)
        return ProactiveProposal(
            source = SignalSource.SCREENSHOT,
            sourceLabel = "截屏识别",
            title = signal.title.take(60).ifBlank { "截图里发现待办线索" },
            summary = compactSummary,
            recommendedPrompt = "我刚截了一张图，识别到的信息是：${signal.content}。" +
                "帮我整理成待办，如果有截止时间请提醒我写入日历。",
            relatedAttachmentHint = if (deadlineLine != null) "可一键写入系统日历" else "",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
        )
    }

    private fun scheduleProposal(signal: ProactiveSignal): ProactiveProposal =
        ProactiveProposal(
            source = SignalSource.SCHEDULE,
            sourceLabel = "定时巡检",
            title = signal.title.take(60).ifBlank { "今晚定时巡检简报" },
            summary = signal.content.replace('\n', ' ').trim().take(120),
            recommendedPrompt = "根据最近一次定时巡检汇总，帮我整理明天的学习待办，先列出 3 件最重要的事。",
            relatedAttachmentHint = "",
            level = AutonomyLevel.L1_SILENT,
            preferSecondaryDisplay = true,
        )

    private fun fileChangeProposal(signal: ProactiveSignal): ProactiveProposal =
        ProactiveProposal(
            source = SignalSource.FILE_CHANGE,
            sourceLabel = "文件变动",
            title = signal.title.take(60).ifBlank { "发现新的课件文件" },
            summary = signal.content.replace('\n', ' ').take(160),
            recommendedPrompt = "工作区里新增了文件：${signal.title}。帮我按课程归档并生成一份提纲。",
            relatedAttachmentHint = "可归档到工作区课程目录",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
        )
}
