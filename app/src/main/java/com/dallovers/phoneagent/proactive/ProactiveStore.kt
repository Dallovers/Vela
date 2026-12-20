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
    SCHEDULE("schedule", "定时巡检"),
    FILE_CHANGE("file_change", "文件变动"),
    MANUAL("manual", "手动演练");

    companion object {
        fun fromWire(value: String?): SignalSource =
            entries.firstOrNull { it.wireName == value } ?: MANUAL
    }
}

enum class AutonomyLevel(val wireName: String, val badge: String) {
    L1_SILENT("l1_silent", "L1 静默"),
    L2_PROPOSE("l2_propose", "L2 建议"),
    L3_AUTO_WHITELIST("l3_auto", "L3 授权自动");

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
)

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
)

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

data class ProactiveSnapshot(
    val proposals: List<ProactiveProposal> = emptyList(),
    val rules: List<ProactiveRule> = defaultRules(),
    val actionLogs: List<ProactiveActionLog> = emptyList(),
    /** Raw triggers captured by Member B's listeners, newest first. */
    val signals: List<ProactiveSignal> = emptyList(),
) {
    val pendingProposals: List<ProactiveProposal>
        get() = proposals.filter { it.status == ProposalStatus.PENDING }
    val completedProposals: List<ProactiveProposal>
        get() = proposals.filter { it.status == ProposalStatus.COMPLETED || it.status == ProposalStatus.APPROVED }

    companion object {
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
                title = "活动/课表截屏自动抽 DDL",
                source = SignalSource.SCREENSHOT,
                detail = "检测到新截图中的截止时间与链接时，提议写入日历或归档",
                level = AutonomyLevel.L2_PROPOSE,
                enabled = false,
            ),
            ProactiveRule(
                id = "rule-nightly-secondary",
                title = "每晚 20:00 副屏静默巡检",
                source = SignalSource.SCHEDULE,
                detail = "在虚拟副屏巡检待办事项，汇总进今日主动简报，不抢主屏",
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
            current.copy(proposals = next)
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
            )
        }
    }

    @Synchronized
    fun markProposalStatus(proposalId: String, status: ProposalStatus, actionNote: String) {
        update { current ->
            val target = current.proposals.firstOrNull { it.id == proposalId } ?: return@update current
            val updated = current.proposals.map {
                if (it.id == proposalId) it.copy(status = status) else it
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
            )
        }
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
    fun addPracticeProposal() {
        val sample = ProactiveProposal(
            source = SignalSource.MANUAL,
            sourceLabel = "演练信号 · 学习通",
            title = "《数据结构》作业提醒（本地演练）",
            summary = "这是一条本地演练建议，用来验证“主动中心 → 一键转入对话/副屏处理 → 写入行动账本”的完整链路，并非真实收到的通知。",
            recommendedPrompt = "帮我结合当前工作区里的学习资料，整理一份《数据结构》作业完成清单，先列出步骤并问我需要优先处理哪一项。",
            relatedAttachmentHint = "可联动工作区 PDF / Markdown 课件",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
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
            ProactiveSnapshot(proposals = proposals, rules = rules, actionLogs = logs, signals = signals)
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
                            put("title", s.title)
                            put("content", s.content)
                            put("dedupKey", s.dedupKey)
                            put("createdAt", s.createdAt)
                        })
                    }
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
                    )
                )
            }
        }
    }
}
