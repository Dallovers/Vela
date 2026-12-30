package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Four-tier notification decision for the all-app notification channel. */
enum class NotificationDecision {
    URGENT_NOTIFY,
    TODAY_DIGEST,
    SILENT_ARCHIVE,
    AD_BLOCK,
}

data class AdClassificationContext(
    val nowMillis: Long = System.currentTimeMillis(),
    val recentSignals: List<ProactiveSignal> = emptyList(),
    val feedback: AdFeedbackStore? = null,
    /** Owner's real contacts; any match is strictly protected from ad blocking. */
    val contactNames: Set<String> = emptySet(),
)

data class AdClassificationResult(
    val decision: NotificationDecision,
    val reason: String,
    val score: Int = 0,
)

/** A user-taught rule: block this source/topic, or always let it through. */
enum class FeedbackVerdict(val wireName: String) {
    BLOCK_AD("block_ad"),
    ALWAYS_ALLOW("always_allow"),
    ;

    companion object {
        fun fromWire(value: String?): FeedbackVerdict? =
            entries.firstOrNull { it.wireName == value }
    }
}

data class AdFeedbackRule(
    val key: String,
    val appName: String,
    val topic: String,
    val verdict: FeedbackVerdict,
    val createdAt: Long,
)

/**
 * Self-learning feedback ledger, atomically persisted as local JSON.
 * Stores only app name / topic / verdict — never notification bodies.
 */
class AdFeedbackStore(private val storageFile: File) {
    fun blockAdsFrom(appName: String, topic: String = ""): String =
        record(appName, topic, FeedbackVerdict.BLOCK_AD)

    fun alwaysAllow(appName: String, topic: String = ""): String =
        record(appName, topic, FeedbackVerdict.ALWAYS_ALLOW)

    fun ruleFor(appName: String, topic: String = ""): FeedbackVerdict? {
        val rules = load()
        val specific = ruleKey(appName, topic)
        rules.firstOrNull { it.key == specific }?.let { return it.verdict }
        return rules.firstOrNull { it.key == ruleKey(appName, "") }?.verdict
    }

    fun rules(): List<AdFeedbackRule> = load()

    fun remove(key: String) {
        persist(load().filterNot { it.key == key })
    }

    fun clear() = persist(emptyList())

    private fun record(appName: String, topic: String, verdict: FeedbackVerdict): String {
        val cleanApp = appName.trim().take(40)
        if (cleanApp.isEmpty()) return ""
        val key = ruleKey(cleanApp, topic)
        val next = load().filterNot { it.key == key } +
            AdFeedbackRule(key, cleanApp, topic.trim().take(40), verdict, System.currentTimeMillis())
        persist(next.take(200))
        return key
    }

    private fun load(): List<AdFeedbackRule> {
        if (!storageFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return emptyList()
            val arr = root.optJSONArray("rules") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val verdict = FeedbackVerdict.fromWire(o.optString("verdict")) ?: continue
                    val app = o.optString("appName").take(40)
                    if (app.isBlank()) continue
                    add(
                        AdFeedbackRule(
                            key = o.optString("key").ifBlank { ruleKey(app, o.optString("topic")) },
                            appName = app,
                            topic = o.optString("topic").take(40),
                            verdict = verdict,
                            createdAt = o.optLong("createdAt", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(rules: List<AdFeedbackRule>) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("rules", JSONArray().apply {
                    rules.forEach { rule ->
                        put(JSONObject()
                            .put("key", rule.key)
                            .put("appName", rule.appName)
                            .put("topic", rule.topic)
                            .put("verdict", rule.verdict.wireName)
                            .put("createdAt", rule.createdAt))
                    }
                })
            }
            val text = root.toString()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        fun ruleKey(appName: String, topic: String): String =
            appName.trim().lowercase(Locale.getDefault()) +
                if (topic.isBlank()) "" else "::" + topic.trim().lowercase(Locale.getDefault())
    }
}

/**
 * Four-tier notification brain: cleans marketing noise without ever suppressing
 * verification codes, money movement, deliveries, study/schedule items or real
 * personal messages. All owner-facing reasons are short, warm natural Chinese.
 */
class NotificationAdClassifier(
    private val burstWindowMs: Long = 5L * 60L * 1000L,
    private val burstThreshold: Int = 4,
) {
    fun classify(
        signal: ProactiveSignal,
        ctx: AdClassificationContext = AdClassificationContext(),
    ): AdClassificationResult {
        val app = signal.sourceApp.ifBlank { signal.sourceLabel }
        val text = signal.title + " " + signal.content
        val marketingHits = MARKETING_WORDS.count { text.contains(it, ignoreCase = true) }

        // 1. Owner's explicit "always allow" rule is a hard shield.
        val feedback = ctx.feedback?.ruleFor(app, signal.title)
        if (feedback == FeedbackVerdict.ALWAYS_ALLOW) {
            return AdClassificationResult(
                if (isUrgent(text)) NotificationDecision.URGENT_NOTIFY else NotificationDecision.TODAY_DIGEST,
                "这条是你留过的，正常提醒你",
            )
        }
        if (feedback == FeedbackVerdict.BLOCK_AD) {
            return AdClassificationResult(NotificationDecision.AD_BLOCK, "这类消息你已经说过不用提醒，先替你收起")
        }

        // 2. Hard no-block red lines: evaluated before any marketing scoring.
        val protectedKind = protectedCategory(text, signal, ctx.contactNames, marketingHits)
        if (protectedKind != null) {
            return AdClassificationResult(
                decision = if (isUrgent(text) || protectedKind == ProtectedKind.URGENT) {
                    NotificationDecision.URGENT_NOTIFY
                } else {
                    NotificationDecision.TODAY_DIGEST
                },
                reason = if (isUrgent(text) || protectedKind == ProtectedKind.URGENT) {
                    "这条比较要紧，先提醒你"
                } else {
                    "放进今天的要事里"
                },
            )
        }

        // 3. Multi-dimensional ad score: wording + source type + burst frequency.
        val score = marketingHits +
            (if (isMarketingApp(app)) 2 else 0) +
            (if (AD_ONLY_HINTS.any { text.contains(it, ignoreCase = true) }) 2 else 0) +
            (if (isBurst(app, ctx)) 2 else 0)

        return when {
            score >= AD_THRESHOLD -> AdClassificationResult(
                NotificationDecision.AD_BLOCK,
                "看起来是推广消息，先替你收起来了",
                score,
            )
            score >= SILENT_THRESHOLD -> AdClassificationResult(
                NotificationDecision.SILENT_ARCHIVE,
                "先安静收着，不打断你",
                score,
            )
            isUrgent(text) -> AdClassificationResult(
                NotificationDecision.URGENT_NOTIFY,
                "这条比较要紧，先提醒你",
                score,
            )
            else -> AdClassificationResult(
                NotificationDecision.TODAY_DIGEST,
                "放进今天的要事里",
                score,
            )
        }
    }

    private enum class ProtectedKind { URGENT, IMPORTANT }

    /** Returns non-null when this signal must never be classified as AD_BLOCK. */
    private fun protectedCategory(
        text: String,
        signal: ProactiveSignal,
        contacts: Set<String>,
        marketingHits: Int,
    ): ProtectedKind? {
        if (containsAny(text, VERIFICATION_WORDS) || containsAny(text, MONEY_WORDS)) return ProtectedKind.URGENT
        if (containsAny(text, DELIVERY_WORDS)) return ProtectedKind.URGENT
        if (containsAny(text, STUDY_SCHEDULE_WORDS)) return ProtectedKind.IMPORTANT
        if (isRealPersonalChat(signal, contacts, marketingHits)) return ProtectedKind.IMPORTANT
        return null
    }

    private fun isRealPersonalChat(
        signal: ProactiveSignal,
        contacts: Set<String>,
        marketingHits: Int,
    ): Boolean {
        val app = signal.sourceApp.ifBlank { signal.sourceLabel }
        val text = signal.title + " " + signal.content
        if (contacts.any { it.isNotBlank() && text.contains(it, ignoreCase = true) }) return true
        if (app.isNotBlank() && contacts.any { it.equals(app, ignoreCase = true) }) return true
        if (!isChatApp(app)) return false
        if (marketingHits >= 2) return false
        return containsAny(text, PERSONAL_CHAT_HINTS)
    }

    private fun isBurst(app: String, ctx: AdClassificationContext): Boolean {
        if (app.isBlank()) return false
        val count = ctx.recentSignals.count { peer ->
            val peerApp = peer.sourceApp.ifBlank { peer.sourceLabel }
            peerApp.equals(app, ignoreCase = true) &&
                peer.createdAt <= ctx.nowMillis &&
                ctx.nowMillis - peer.createdAt <= burstWindowMs
        }
        return count >= burstThreshold
    }

    private fun isUrgent(text: String): Boolean = containsAny(text, URGENT_WORDS)

    private fun isMarketingApp(app: String): Boolean =
        MARKETING_APPS.any { app.contains(it, ignoreCase = true) }

    private fun isChatApp(app: String): Boolean =
        CHAT_APPS.any { app.contains(it, ignoreCase = true) }

    private fun containsAny(text: String, words: List<String>): Boolean =
        words.any { text.contains(it, ignoreCase = true) }

    private companion object {
        const val AD_THRESHOLD = 3
        const val SILENT_THRESHOLD = 1

        // Hard red lines: never AD_BLOCK.
        val VERIFICATION_WORDS = listOf(
            "验证码", "登录验证", "动态码", "校验码", "安全验证", "身份验证",
            "注册验证", "短信码", "确认码", "一次性密码",
        )
        val MONEY_WORDS = listOf(
            "银行动账", "动账", "支付扣款", "扣款", "扣费", "到账", "转账",
            "余额变动", "消费提醒", "账单", "银行卡", "交易提醒", "收款", "付款成功",
        )
        val DELIVERY_WORDS = listOf(
            "取件码", "快递柜", "驿站", "快递", "包裹", "外卖骑手", "骑手",
            "物流", "派送", "已发货", "已签收", "送达", "待取", "菜鸟",
        )
        val STUDY_SCHEDULE_WORDS = listOf(
            "作业", "考试", "测验", "课表", "上课", "面试", "日程", "会议",
            "导师", "教务", "成绩", "报名", "截止", "前交", "报到", "答辩",
            "课堂签到", "去上课", "班级通知",
        )
        val PERSONAL_CHAT_HINTS = listOf(
            "发来", "在吗", "回复", "约", "看一下", "到了吗", "你好",
            "发消息", "说了", "问你", "找我",
        )

        val MARKETING_WORDS = listOf(
            "限时秒杀", "秒杀", "领红包", "红包", "金币签到", "借钱额度", "额度",
            "直播开播", "开播", "猜你喜欢", "特惠券", "优惠券", "满减", "折扣",
            "薅羊毛", "点击领取", "立即下单", "爆款", "返现", "免息", "新人专享",
            "拼团", "促销", "推广", "退订", "尊享", "免费领", "抽奖", "开抢",
            "清仓", "返券", "限时", "特价", "买一送一", "首单", "惠购",
        )
        val AD_ONLY_HINTS = listOf("回t退订", "退订回t", "td退订", "noreply", "广告推送", "本条为推广")
        val MARKETING_APPS = listOf(
            "拼多多", "淘宝", "抖音", "快手", "小红书", "微博", "游戏", "应用商店",
            "京东", "美团", "饿了么", "携程", "视频", "购物", "直播",
        )
        val CHAT_APPS = listOf("微信", "qq", "tim", "钉钉", "飞书", "短信", "信息", "messaging")
        val URGENT_WORDS = listOf(
            "验证码", "立即", "马上", "今天", "今晚", "紧急", "过期", "扣款",
            "取件", "骑手", "面试", "考试", "截止", "即将", "请尽快",
        )
    }
}
