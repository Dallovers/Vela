package com.dallovers.phoneagent.proactive

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** Deterministic buckets the SMS reader recognises. */
enum class SmsCategory(val label: String) {
    PICKUP_CODE("快递取件"),
    BILL_DUE("账单/到期"),
    TRAVEL("出行行程"),
    CAMPUS("教务/比赛"),
}

/** One relevant SMS line after pure-JVM filtering (never carries Android types). */
data class SmsItem(
    val recordId: Long,
    val address: String,
    val body: String,
    val date: Long,
    val category: SmsCategory,
    val title: String,
    val summary: String,
    val dueHint: String = "",
)

/**
 * Read-only SMS inbox reader (Member B v5, task 2).
 *
 * Queries `Telephony.Sms.Inbox.CONTENT_URI` for the last 7 days with a pure read: it never
 * writes the READ column, so the system SMS app keeps its unread badge. Messages are filtered
 * deterministically: login verification codes and marketing blasts are dropped; courier pickup
 * codes, bills / server expiry, train / flight itineraries and campus notices become
 * [SmsItem]s with the stable dedup key `sms-<recordId>`.
 *
 * Without the READ_SMS permission [read] silently returns an empty list.
 */
object SmsInboxReader {
    const val SMS_SOURCE_APP = "sms:inbox"
    const val SMS_SOURCE_LABEL = "短信"
    const val DEDUP_PREFIX = "sms-"
    const val MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    const val MAX_RESULTS = 40

    private val WHITESPACE = Regex("\\s+")

    private val PICKUP_STRONG = Regex("取件码|取货码|取件编号|取件号|快递柜|丰巢|菜鸟驿站|驿站取件|凭.{0,8}取件")
    private val PICKUP_CATEGORY = Regex("取件码|取货码|取件编号|取件号|快递柜|丰巢|菜鸟|驿站|包裹|快递")
    private val BILL_CATEGORY = Regex(
        "账单|应还|还款|到期|续费|欠费|余额不足|欠款|逾期|实例|云服务器|服务器|云主机|域名|ECS|轻量应用|资源包|套餐",
    )
    private val TRAVEL_CATEGORY = Regex(
        "车次|列车|高铁|动车|航班|登机|值机|检票|开车时间|出发时间|到达时间|12306|机票|火车票|乘车|座位号|候车|车票",
    )
    private val CAMPUS_CATEGORY = Regex(
        "教务|选课|考试|考场|补考|缓考|竞赛|比赛|报名|讲座|学分|调课|停课|开课|学籍|论文答辩|实验报告|作业|四六级|考研|奖学金|评教|培养方案|成绩|课程|学院|学校通知",
    )
    private val VERIFY_HINT = Regex(
        "验证码|校验码|动态码|安全码|登录码|verification\\s*code|one[- ]?time\\s*(code|password)|\\botp\\b",
        RegexOption.IGNORE_CASE,
    )
    private val PROMO_HINT = Regex(
        "退订|拒收|回T|回TD|unsubscribe|优惠券|优惠|促销|特惠|秒杀|抽奖|领券|折扣|低价|\\d+折|大促|狂欢|限时抢|免费领|福利|活动价|满减|包邮|爆款|抢购|0元",
        RegexOption.IGNORE_CASE,
    )
    private val PICKUP_CODE = Regex(
        "(?:取件码|取货码|取件号|取件编号)[：:为是\\s]*([A-Za-z0-9][A-Za-z0-9\\-]{1,15})|凭[^，。；]{0,4}?([A-Za-z0-9][A-Za-z0-9\\-]{3,15})\\s*取",
    )
    private val DUE_HINT = Regex(
        "\\d{4}[-/.年]\\d{1,2}[-/.月]\\d{1,2}[日号]?(?:\\s*\\d{1,2}[:：]\\d{2})?|" +
            "\\d{1,2}月\\d{1,2}[日号](?:\\s*\\d{1,2}[:：]\\d{2})?|" +
            "(?:今天|今日|明天|明日|今晚)\\s*(?:\\d{1,2}[:：]\\d{2})?|" +
            "\\d{1,2}[:：]\\d{2}\\s*前",
    )

    /** Stable dedup key shared by the signal, proposal and chat bubble of one SMS record. */
    fun dedupKey(recordId: Long): String = "$DEDUP_PREFIX$recordId"

    /** Pure classifier: returns null for verification codes, marketing and irrelevant texts. */
    fun classify(recordId: Long, address: String, body: String, date: Long): SmsItem? {
        val clean = WHITESPACE.replace(body, " ").trim()
        if (clean.length < 4) return null
        val strongPickup = PICKUP_STRONG.containsMatchIn(clean)
        if (!strongPickup && PROMO_HINT.containsMatchIn(clean)) return null
        if (!strongPickup && VERIFY_HINT.containsMatchIn(clean)) return null
        val category = when {
            strongPickup -> SmsCategory.PICKUP_CODE
            BILL_CATEGORY.containsMatchIn(clean) -> SmsCategory.BILL_DUE
            TRAVEL_CATEGORY.containsMatchIn(clean) -> SmsCategory.TRAVEL
            CAMPUS_CATEGORY.containsMatchIn(clean) -> SmsCategory.CAMPUS
            PICKUP_CATEGORY.containsMatchIn(clean) -> SmsCategory.PICKUP_CODE
            else -> return null
        }
        val code = pickupCodeOf(clean)
        val title = when (category) {
            SmsCategory.PICKUP_CODE -> buildString {
                append("快递取件码")
                if (!code.isNullOrBlank()) append(' ').append(code)
            }
            SmsCategory.BILL_DUE -> if (Regex("服务器|云主机|实例|ECS|云服务|域名").containsMatchIn(clean)) {
                "服务器/云服务到期提醒"
            } else {
                "账单到期提醒"
            }
            SmsCategory.TRAVEL -> "出行行程提醒"
            SmsCategory.CAMPUS -> "学校教务/比赛通知"
        }.take(60)
        return SmsItem(
            recordId = recordId,
            address = address.trim().take(40),
            body = clean.take(500),
            date = date,
            category = category,
            title = title,
            summary = clean.take(160),
            dueHint = DUE_HINT.find(clean)?.value?.trim().orEmpty(),
        )
    }

    /** Best-effort pickup code extraction (e.g. `取件码 3-2-1024` -> `3-2-1024`). */
    fun pickupCodeOf(body: String): String? {
        val match = PICKUP_CODE.find(body) ?: return null
        return match.groupValues[1].ifBlank { match.groupValues[2] }.trim().take(16).ifBlank { null }
    }

    /**
     * Queries the SMS inbox for the last 7 days. Pure read-only: no update/delete, no READ
     * flag change. Returns an empty list when READ_SMS has not been granted.
     */
    @SuppressLint("MissingPermission")
    fun read(context: Context, now: Long = System.currentTimeMillis()): List<SmsItem> {
        if (context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        return runCatching {
            val since = now - MAX_AGE_MS
            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
            )
            val items = ArrayList<SmsItem>()
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(since.toString()),
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(Telephony.Sms._ID)
                val addressIndex = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIndex = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIndex = cursor.getColumnIndex(Telephony.Sms.DATE)
                if (idIndex < 0 || bodyIndex < 0 || dateIndex < 0) return@use
                while (cursor.moveToNext() && items.size < MAX_RESULTS) {
                    val item = classify(
                        recordId = cursor.getLong(idIndex),
                        address = if (addressIndex >= 0) cursor.getString(addressIndex).orEmpty() else "",
                        body = cursor.getString(bodyIndex).orEmpty(),
                        date = cursor.getLong(dateIndex),
                    )
                    if (item != null) items += item
                }
            }
            items
        }.getOrDefault(emptyList())
    }

    /** Turns one recognised SMS into a [ProactiveSignal] with dedup key `sms-<recordId>`. */
    fun toSignal(item: SmsItem, now: Long = item.date): ProactiveSignal = ProactiveSignal(
        id = dedupKey(item.recordId),
        source = SignalSource.NOTIFICATION,
        sourceApp = SMS_SOURCE_APP,
        title = item.title,
        content = item.body,
        dedupKey = dedupKey(item.recordId),
        createdAt = now,
        sourceLabel = SMS_SOURCE_LABEL,
    )

    /** Builds the proactive card for a directly-read SMS (`directSource = "sms"`). */
    fun toProposal(item: SmsItem, now: Long = item.date): ProactiveProposal {
        val situation = when (item.category) {
            SmsCategory.PICKUP_CODE -> "短信里有一条快递取件码：${item.title}。"
            SmsCategory.BILL_DUE -> "短信提醒：${item.title}——${item.summary.take(60)}"
            SmsCategory.TRAVEL -> "短信里有一份出行行程：${item.summary.take(60)}"
            SmsCategory.CAMPUS -> "短信里有一条学校教务/比赛通知：${item.summary.take(60)}"
        }
        val pitch = when (item.category) {
            SmsCategory.PICKUP_CODE ->
                "我已经直接读过短信：${item.title}。" +
                    (if (item.dueHint.isNotBlank()) "${item.dueHint} 前记得取走，需要的话我帮你记进日历或设个提醒。" else "需要的话我帮你设个取件提醒，别错过时间。")
            SmsCategory.BILL_DUE -> "我已经直接读过短信：${item.title}。我可以帮你把到期时间记进日历，提前提醒你续费或处理。"
            SmsCategory.TRAVEL -> "我已经直接读过短信：${item.title}。要不要我把出发时间写进日历，并提前列一份出门清单？"
            SmsCategory.CAMPUS -> "我已经直接读过短信：${item.title}。需要的话我帮你理清要做什么、什么时候截止，再列成待办。"
        }
        val prompt = "根据短信直查到的这条${item.category.label}信息「${item.title}」：${item.summary.take(160)}。帮我判断要不要马上处理，并列出下一步行动清单。"
        val actions = buildList {
            add(ProposalActionOption(label = "帮我理一理", prompt = prompt, kind = ProposalActionOption.KIND_CHAT))
            if (item.dueHint.isNotBlank() || DeadlineParser.find("${item.title}\n${item.body}", ZonedDateTime.now(ZoneId.systemDefault())) != null) {
                add(
                    ProposalActionOption(
                        label = "加个提醒",
                        prompt = "把短信里「${item.title}」的时间点记进日历提醒，先给我看再写入。",
                        kind = ProposalActionOption.KIND_CALENDAR,
                    ),
                )
            }
        }
        return ProactiveProposal(
            id = dedupKey(item.recordId),
            source = SignalSource.NOTIFICATION,
            sourceLabel = SMS_SOURCE_LABEL,
            title = item.title,
            summary = situation.take(220),
            recommendedPrompt = "$prompt 涉及写入日历或回复前先征求我同意。",
            relatedAttachmentHint = "已帮你看过短信 · 没动原消息",
            level = AutonomyLevel.L2_PROPOSE,
            preferSecondaryDisplay = true,
            createdAt = now,
            situation = situation.take(240),
            assistantPitch = pitch,
            suggestedActions = actions,
            conversationSeed = "短信里有一条${item.category.label}消息：${item.title}。${item.summary.take(120)}",
            contextSummary = "${item.title}\n${item.body}".take(2000),
            sourceApp = SMS_SOURCE_APP,
            conversationKey = "sms|inbox",
            category = if (item.category == SmsCategory.CAMPUS) ProactiveCategory.STUDY else ProactiveCategory.SCHEDULE,
            reconSummary = item.summary.take(200),
            mayHaveClearedOriginUnread = false,
            directSource = "sms",
        )
    }

    /** Lower-cased comparison helper used by tests and callers filtering by address. */
    fun normalizedAddress(address: String): String = address.trim().lowercase(Locale.ROOT)
}
