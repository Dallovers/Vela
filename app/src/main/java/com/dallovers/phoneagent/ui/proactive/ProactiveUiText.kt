package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import com.dallovers.phoneagent.proactive.ProactiveMarkup
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.UpcomingEvent
import java.time.Instant
import java.time.ZoneId

/** Builds the chat message carrying the full context seed of a focus card. */
internal fun proactiveChatMessage(proposal: ProactiveProposal, idea: String): String = buildString {
    append(idea.trim().ifBlank { "我想聊聊这件事。" }).append("\n\n")
    append("【背景】").append(proposal.situation.ifBlank { proposal.title }).append('\n')
    val seed = proposal.conversationSeed.ifBlank { proposal.contextSummary }
    if (seed.isNotBlank()) append("【原始线索】").append(seed.take(600)).append('\n')
    if (proposal.sourceLabel.isNotBlank()) append("【来源】").append(proposal.sourceLabel)
}

/** Short relative time used on focus/digest rows ("刚刚" / "12 分钟前" / "3 小时前"). */
internal fun relativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    val diff = (now - timestamp).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "刚刚"
        diff < 60L * 60_000L -> "${diff / 60_000L} 分钟前"
        diff < 24L * 60L * 60_000L -> "${diff / (60L * 60_000L)} 小时前"
        else -> "${diff / (24L * 60L * 60_000L)} 天前"
    }
}

/** Local intent phrases that close the calendar loop inside the proactive chat. */
internal object ProactiveChatIntents {
    private val CALENDAR_WRITE = Regex(
        "记到日历|记进日历|加到日历|加进日历|写入日历|存到日历|加个日历|加个提醒|设个提醒|设提醒|设个日历|提醒我|建个提醒|新建日程",
    )
    private val CALENDAR_WORD = Regex("日程|日历|行程|安排|会议|课表|临近|待办")
    private val CALENDAR_ASK = Regex("什么|哪些|看看|看下|看一下|查|读|接下来|最近|今天|明天|后天|附近|近|有|吗|？|\\?")

    fun wantsCalendarReminder(text: String): Boolean = CALENDAR_WRITE.containsMatchIn(text.trim())

    fun wantsUpcomingCalendar(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || wantsCalendarReminder(clean)) return false
        return CALENDAR_WORD.containsMatchIn(clean) && CALENDAR_ASK.containsMatchIn(clean)
    }

    // "帮我发微信给张敬哲" / "你帮我发" / "回复他一下" / "帮我打开学习通签到" ...
    private val PHONE_ACTION = Regex(
        "(帮我|替我|帮忙|你帮我|代我|请帮我|麻烦)(把.{0,14})?(打开|点开|点击|点一下|点下|关掉|关闭|关了|发送|发|回复|回一下|回他|回她|转告|告诉|签到|打卡|打电话|拨号|导航|下单|付款|支付|买|扫一下|扫码|扫一扫|截屏|截图|点赞|关注|取关|搜索|搜一下|搜下|播放|预约|挂号|抢|提交|填|输入|粘贴|复制)",
    )
    private val PHONE_MESSAGE = Regex(
        "发(一?[条个下])?(微信|消息|私信|短信|邮件|朋友圈)|" +
            "(给|向).{1,16}(发|回复|回)(一?[条个下])?(消息|微信|短信)?|" +
            "(回复|回)(一下|一?条|他|她|对方|群)|" +
            "在\\s*(微信|qq|QQ|学习通|钉钉|短信|群里|群聊|班级群).{0,10}(发|回|说|告诉|问|点|搜|找|签|打开|看)",
        RegexOption.IGNORE_CASE,
    )
    private val PHONE_APP = Regex(
        "(打开|启动|点开|进入)(微信|qq|QQ|学习通|钉钉|短信|相册|相机|设置|备忘录|高德|地图|支付宝|淘宝|拼多多|抖音|B站|网易云|音乐)",
        RegexOption.IGNORE_CASE,
    )
    private val PHONE_LOOKS_LIKE_FILE = Regex(
        "workspace|工作区|\\.(txt|md|pdf|docx?|pptx?|xlsx?|csv|zip)\\b",
        RegexOption.IGNORE_CASE,
    )
    // "好的你去办吧" / "那你去操作一下吧" / "帮我去搞定" — explicit delegation to act now.
    private val PHONE_DELEGATE = Regex(
        "(好的|好|嗯|行|那)?[，,]?\\s*(你帮我|帮我|你)?\\s*去(办|弄|搞|做|操作|处理|搞定|执行)(一下|吧|了|就行|的)*[。！!~\\s]*$",
    )
    // "去学习通看看有没有作业" / "去群里看下刚发了啥" / "帮我去查一下快递" / "你去看看".
    // The object between 去 and the look verb must be an app / chat / phone-domain target, so
    // casual plans ("去图书馆看看书") are not mistaken for phone commands.
    private const val PHONE_TARGETS =
        "微信|qq|QQ|学习通|钉钉|设置|相册|短信|美团|淘宝|支付宝|拼多多|抖音|b站|网易云|高德|地图|" +
            "日历|闹钟|群里|群聊|群|朋友圈|聊天|订单|作业|通知|消息|快递|课表|日程|余额|天气|浏览器|应用商店"
    private val PHONE_GO_LOOK = Regex(
        "(^|[，。！!,]\\s*)(帮我|替我|你帮我|麻烦|你|请)?(你)?去(?!年|哪|掉|世|旅|玩|过)" +
            "($PHONE_TARGETS)?(看看|看下|看一下|查查|查一下|查下|找找|找一下|找下|搜一下|搜下|瞧瞧|翻翻|问问)" +
            "|(^|[，。！!,]\\s*)(帮我|替我|你帮我|麻烦|你|请)?(你)?去($PHONE_TARGETS)" +
            ".{0,8}?(看看|看下|看一下|查查|查一下|查下|找找|找一下|找下|搜一下|搜下|瞧瞧|翻翻|问问)",
    )    // "帮我查下美团订单" / "帮我查一下快递单号" / "帮我看看作业通知".
    private val PHONE_ASK_LOOK = Regex(
        "(帮我|帮忙|你帮我|替我|麻烦).{0,6}(查一下|查下|查一查|查询|找一下|找下|搜一下|搜下)" +
            "|(帮我|帮忙|替我).{0,4}(看看|看下|看一下).{0,8}" +
            "(订单|作业|通知|消息|快递|物流|课表|日程|余额|天气|聊天|群里|学习通|微信|qq|美团|淘宝)",
        RegexOption.IGNORE_CASE,
    )
    private val QUESTION_TAIL = Regex("[?？]\\s*$|(吗|呢)\\s*[?？]?\\s*$")

    /**
     * True when the owner is telling Vela to operate the phone right now (send a message, reply,
     * open an app, sign in, call ...) so the Proactive Chat can run the phone agent directly
     * instead of answering with a chat message.
     */
    fun wantsPhoneOperation(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        if (wantsCalendarReminder(clean)) return false
        if (PHONE_LOOKS_LIKE_FILE.containsMatchIn(clean)) return false
        // Questions ("你能帮我发微信吗？") are discussion, not a command.
        if (QUESTION_TAIL.containsMatchIn(clean) &&
            !clean.startsWith("帮我") && !clean.startsWith("你帮我") && !clean.startsWith("请帮我") && !clean.startsWith("麻烦")
        ) return false
        return PHONE_ACTION.containsMatchIn(clean) ||
            PHONE_MESSAGE.containsMatchIn(clean) ||
            PHONE_APP.containsMatchIn(clean) ||
            PHONE_DELEGATE.containsMatchIn(clean) ||
            PHONE_GO_LOOK.containsMatchIn(clean) ||
            PHONE_ASK_LOOK.containsMatchIn(clean)
    }
}

/**
 * Recent proactive chat turns handed to the phone agent as reference context, so a short
 * follow-up like "你帮我发" still knows the recipient and the draft discussed above.
 */
internal fun formatPhoneContext(
    messages: List<ProactiveChatMessage>,
    maxMessages: Int = 8,
    maxTotalChars: Int = 1400,
): String {
    val recent = messages.filter { it.text.isNotBlank() }.takeLast(maxMessages)
    if (recent.isEmpty()) return ""
    val joined = recent.joinToString("\n") { msg ->
        val speaker = if (msg.role == "user") "主人" else "Vela"
        val body = ProactiveMarkup.plain(msg.text).replace(Regex("\\s+"), " ").trim().take(280)
        "$speaker：$body"
    }
    if (joined.length <= maxTotalChars) return joined
    val tail = joined.takeLast(maxTotalChars)
    val breakIndex = tail.indexOf('\n')
    return if (breakIndex >= 0 && breakIndex < tail.lastIndex) tail.substring(breakIndex + 1) else tail
}

/**
 * Owner-facing explanation of the outcome codes returned by
 * `ProactiveNotifications.notifyProposal / notifyTestMessage` ("posted", "permission_denied",
 * "notifications_disabled", "channel_disabled" ...).
 */
internal fun testNotificationOutcomeMessage(outcome: String): String = when (outcome.trim()) {
    "posted" -> "已发送测试通知"
    "permission_denied" -> "还没有通知权限：打开通知设置后允许 Vela 发送通知"
    "notifications_disabled" -> "Vela 的通知总开关被关闭了：打开通知设置重新打开"
    "channel_disabled" -> "「Vela 主动消息」渠道被静音了：打开通知设置把该渠道设为允许"
    "no_handler" -> "当前环境没有接入通知发送"
    "" -> "没拿到通知发送结果，请检查通知设置"
    else -> "没能发出测试通知（$outcome）"
}

/** True when a failed test notification can be fixed in the per-app notification settings. */
internal fun testNotificationFailureNeedsSettings(outcome: String): Boolean =
    outcome.trim() in setOf("permission_denied", "notifications_disabled", "channel_disabled")

/** Deterministic reply for "接下来有什么日程" once calendar permission is granted. */
internal fun formatUpcomingCalendar(
    events: List<UpcomingEvent>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val sorted = events.sortedBy { it.beginAt }.take(6)
    if (sorted.isEmpty()) return "接下来 48 小时没有日程安排，可以安心安排自己的事～"
    return buildString {
        append("接下来 48 小时的日程：")
        sorted.forEach { event ->
            val zoned = Instant.ofEpochMilli(event.beginAt).atZone(zone)
            val clock = "%02d:%02d".format(zoned.hour, zoned.minute)
            append("\n• **${ProactiveStream.dayLabel(event.beginAt, now, zone)} $clock** ${event.title.take(40)}")
            if (event.location.isNotBlank()) append("（${event.location.take(20)}）")
        }
    }
}
