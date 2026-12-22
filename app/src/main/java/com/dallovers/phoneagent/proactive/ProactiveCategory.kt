package com.dallovers.phoneagent.proactive

import java.time.Instant
import java.time.ZoneId

/**
 * Bucket used by the Proactive Chat filter bar.
 *
 * [ALL] is the default view (everything except archived/silent noise) and doubles as the
 * "not yet classified" marker on stored records so old `vela_proactive.json` files keep
 * loading: a record whose stored category is [ALL] is classified on the fly by
 * [ProactiveCategoryClassifier].
 */
enum class ProactiveCategory(val wireName: String, val label: String) {
    ALL("all", "全部"),
    STUDY("study", "学习"),
    SOCIAL("social", "社交"),
    SCHEDULE("schedule", "日程"),
    ARCHIVED("archived", "已归档");

    companion object {
        /** Tabs shown in the top pill bar, in display order. */
        val tabs: List<ProactiveCategory> = listOf(ALL, STUDY, SOCIAL, SCHEDULE, ARCHIVED)

        fun fromWire(value: String?): ProactiveCategory? =
            entries.firstOrNull { it.wireName == value?.trim()?.lowercase() }
    }
}

/**
 * Deterministic local classifier behind the 3-layer category tabs.
 *
 * Pure JVM so every rule is unit-tested; no network, no model, no Android types.
 */
object ProactiveCategoryClassifier {
    private val STUDY_APP_HINTS = listOf(
        "chaoxing", "学习通", "超星", "雨课堂", "学堂在线", "智慧树", "慕课", "mooc",
        "教务", "学校", "教育", "课程", "作业", "考试", "课件",
    )
    private val STUDY_KEYWORDS = listOf(
        "学习通", "作业", "考试", "签到", "课件", "课程", "实验", "论文", "选课", "成绩",
        "复习", "网课", "慕课", "ddl", "deadline", "高数", "微积分", "线代", "线性代数",
        "概率论", "大学物理", "四六级", "四级", "六级", "毕设", "答辩", "习题", "讲义",
        "教材", "课表", "中值定理", "报告", "提交", "听力", "单词", "语法", "期末", "期中",
    )
    private val SOCIAL_APP_HINTS = listOf(
        "微信", "wechat", "weixin", "com.tencent.mm", "qq", "com.tencent.mobileqq", "tim", "钉钉", "dingtalk",
    )
    private val SOCIAL_KEYWORDS = listOf(
        "群聊", "群里", "群消息", "班级群", "同学", "报名", "活动", "社团", "招新", "接龙",
        "好友", "聊天", "红包", "朋友圈", "点赞", "评论", "@我", "有人@", "投票", "聚会",
        "组队", "约饭", "开会通知", "班会", "聚会", "新生群", "校友",
    )
    private val SCHEDULE_APP_HINTS = listOf(
        "日历", "calendar", "时钟", "闹钟", "提醒", "便签", "短信", "mms", "账单", "银行",
        "快递", "菜鸟", "铁路", "12306", "出行", "滴滴", "支付宝", "缴费", "营业厅",
    )
    private val SCHEDULE_KEYWORDS = listOf(
        "日历", "日程", "会议", "账单", "续费", "扣费", "自动续费", "快递", "取件", "菜鸟",
        "还款", "预约", "航班", "列车", "车票", "门票", "行程", "到期", "话费", "流量",
        "会员", "订阅", "缴费", "出发", "开始", "接站", "送机", "值机", "预订", "订单",
    )

    private const val QUIET_START_HOUR = 23
    private const val QUIET_END_HOUR = 7

    /** Classifies a stored proposal, honouring archive-ish states first. */
    fun classify(proposal: ProactiveProposal, quietHours: Boolean = false): ProactiveCategory {
        val text = listOf(
            proposal.title,
            proposal.summary,
            proposal.situation,
            proposal.assistantPitch,
            proposal.contextSummary,
            proposal.recommendedPrompt,
        ).joinToString(" ")
        return classifyFields(
            source = proposal.source,
            sourceApp = proposal.sourceApp,
            sourceLabel = proposal.sourceLabel,
            title = proposal.title,
            content = text,
            level = proposal.level,
            status = proposal.status,
            quietHours = quietHours,
        )
    }

    /** Classifies a raw notification/chat message without a stored proposal. */
    fun classifyText(
        sourceLabel: String,
        text: String,
        sourceApp: String = "",
        title: String = "",
        source: SignalSource? = null,
        level: AutonomyLevel = AutonomyLevel.L2_PROPOSE,
        status: ProposalStatus = ProposalStatus.PENDING,
        quietHours: Boolean = false,
    ): ProactiveCategory = classifyFields(
        source = source,
        sourceApp = sourceApp,
        sourceLabel = sourceLabel,
        title = title,
        content = text,
        level = level,
        status = status,
        quietHours = quietHours,
    )

    fun classifyRecord(record: NotificationRecord, quietHours: Boolean = false): ProactiveCategory = classifyFields(
        source = SignalSource.NOTIFICATION,
        sourceApp = record.packageName,
        sourceLabel = record.appLabel,
        title = record.title,
        content = buildString {
            append(record.threadLabel).append(' ').append(record.text)
        },
        level = AutonomyLevel.L2_PROPOSE,
        status = ProposalStatus.PENDING,
        quietHours = quietHours,
    )

    /** Category actually shown in the UI: explicit stored category wins, then linked proposal. */
    fun effectiveCategory(
        message: ProactiveChatMessage,
        linked: ProactiveProposal? = null,
        quietHours: Boolean = false,
    ): ProactiveCategory {
        if (quietHours) return ProactiveCategory.ARCHIVED
        if (linked != null && (linked.status == ProposalStatus.DISMISSED || linked.level == AutonomyLevel.L1_SILENT)) {
            return ProactiveCategory.ARCHIVED
        }
        if (message.category != ProactiveCategory.ALL) return message.category
        if (linked != null) {
            return if (linked.category != ProactiveCategory.ALL) linked.category else classify(linked)
        }
        return classifyText(
            sourceLabel = message.sourceLabel,
            text = message.text,
            sourceApp = message.sourceApp,
            title = message.themeKey,
        )
    }

    @Suppress("LongParameterList")
    fun classifyFields(
        source: SignalSource?,
        sourceApp: String,
        sourceLabel: String,
        title: String,
        content: String,
        level: AutonomyLevel,
        status: ProposalStatus,
        quietHours: Boolean = false,
    ): ProactiveCategory {
        if (quietHours || level == AutonomyLevel.L1_SILENT || status == ProposalStatus.DISMISSED) {
            return ProactiveCategory.ARCHIVED
        }
        val app = "$sourceApp $sourceLabel".lowercase()
        val text = "$title $content".lowercase()
        var study = score(app, text, STUDY_APP_HINTS, STUDY_KEYWORDS)
        var social = score(app, text, SOCIAL_APP_HINTS, SOCIAL_KEYWORDS)
        var schedule = score(app, text, SCHEDULE_APP_HINTS, SCHEDULE_KEYWORDS)
        when (source) {
            SignalSource.CALENDAR -> schedule += 4
            SignalSource.SCHEDULE -> schedule += 3
            SignalSource.FILE_CHANGE -> study += 2
            else -> Unit
        }
        val best = maxOf(study, social, schedule)
        if (best > 0) {
            return when (best) {
                study -> ProactiveCategory.STUDY
                social -> ProactiveCategory.SOCIAL
                else -> ProactiveCategory.SCHEDULE
            }
        }
        // Nothing matched: fall back to the signal source, then to the least specific bucket.
        return when (source) {
            SignalSource.CALENDAR, SignalSource.SCHEDULE -> ProactiveCategory.SCHEDULE
            SignalSource.FILE_CHANGE -> ProactiveCategory.STUDY
            else -> if (STUDY_APP_HINTS.any { it in app }) ProactiveCategory.STUDY else ProactiveCategory.SCHEDULE
        }
    }

    private fun score(app: String, text: String, appHints: List<String>, keywords: List<String>): Int {
        var total = 0
        appHints.forEach { hint ->
            if (hint.length >= 2 && app.contains(hint)) total += 3
        }
        keywords.forEach { keyword ->
            if (text.contains(keyword)) total += 1
        }
        return total
    }

    /**
     * True when [timestamp] falls inside the owner's editable quiet-hours window
     * (e.g. "23:00 - 07:30" stored in OwnerMemoryStore). Blank or malformed windows
     * never silence anything.
     */
    fun inQuietHours(timestamp: Long, quietHours: String): Boolean =
        quietHours.isNotBlank() && com.dallovers.phoneagent.autonomy.QuietHours.contains(quietHours, timestamp)

    /** Quiet hours (23:00 - 07:00 by default) route new items to [ProactiveCategory.ARCHIVED]. */
    fun isQuietHour(
        timestamp: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        startHour: Int = QUIET_START_HOUR,
        endHour: Int = QUIET_END_HOUR,
    ): Boolean {
        val hour = Instant.ofEpochMilli(timestamp).atZone(zone).hour
        if (startHour == endHour) return false
        return if (startHour > endHour) hour >= startHour || hour < endHour else hour >= startHour && hour < endHour
    }
}
