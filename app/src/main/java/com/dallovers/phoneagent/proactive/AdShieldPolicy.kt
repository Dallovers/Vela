package com.dallovers.phoneagent.proactive

import java.util.Locale

/** Whether a notification should be allowed through or silently cleared as marketing spam. */
enum class AdDecision { ALLOW, BLOCK }

/** Everything the ad shield is allowed to look at (plain values, no Android types). */
data class AdNotificationInput(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
)

/**
 * Pluggable ad-notification classifier. The built-in default is the conservative
 * [ConservativeAdRules]; Member C's `NotificationAdClassifier` can be swapped in later by
 * assigning `AgentApplication.adShieldDecider` without touching the listener.
 */
fun interface AdShieldDecider {
    fun decide(input: AdNotificationInput): AdDecision
}

/**
 * Built-in conservative marketing-ad rules (v0.5).
 *
 * Safety floor — never blocked regardless of keywords:
 * - verification codes and any bank / payment / transfer / balance wording;
 * - pickup codes, parcels and delivery-station messages;
 * - calendar / schedule / class / exam / homework / deadline / signup notices;
 * - every chat app (WeChat, QQ, SMS, DingTalk, WeCom, Feishu): private messages are never
 *   cleared, so an unread badge can never be silently wiped by this shield.
 *
 * A notification is only BLOCKED when it is not protected AND carries at least two
 * marketing signals (or one strong signal plus a call-to-action such as 立即/点击).
 */
object ConservativeAdRules : AdShieldDecider {
    /** Chat / messaging apps whose notifications may contain private messages: always keep. */
    val CHAT_PACKAGES: Set<String> = setOf(
        "com.tencent.mm",
        "com.tencent.mobileqq",
        "com.android.mms",
        "com.vivo.mms",
        "com.tencent.wework",
        "com.alibaba.android.rimet",
        "com.ss.android.lark",
        ProactiveSignalPolicy.SELF_PACKAGE,
    )

    /** Words that always win over ad detection (OTP / money / parcels / schedules). */
    val PROTECTED_WORDS: List<String> = listOf(
        "验证码", "校验码", "动态码", "安全码", "验证代码", "登录", "密码",
        "银行", "储蓄卡", "信用卡", "账户", "余额", "支付", "付款", "转账", "还款", "收款", "到账", "扣款", "退款",
        "取件码", "取件", "快递", "驿站", "待取", "签收", "包裹", "货运", "物流",
        "日历", "日程", "会议", "开会", "上课", "课程", "课表", "考试", "作业", "截止", "报名", "提交",
    )

    /** Marketing vocabulary; two hits (or one hit + call-to-action) are required to block. */
    val AD_WORDS: List<String> = listOf(
        "限时", "抢购", "秒杀", "特惠", "特价", "优惠", "优惠券", "领券", "立减", "满减", "折扣", "低至",
        "包邮", "抽奖", "免费领", "红包", "返现", "补贴", "预售", "爆款", "清仓", "大促", "狂欢",
        "会员日", "会员专享", "新品上市", "惊喜", "福利", "瓜分", "邀请好友", "签到领", "看广告",
        "广告", "推广", "今日必看", "猜你喜欢", "为您推荐", "直播间", "下单", "加购",
    )

    private val PRICE_OR_PROMO = Regex("(\\d+(\\.\\d+)?\\s*折|满\\s*\\d+\\s*减\\s*\\d+|立减\\s*\\d+|低至\\s*\\d+|直降\\s*\\d+|¥\\s*\\d+|￥\\s*\\d+|\\d+\\s*元起|0\\s*元)")

    /** Call-to-action wording that strengthens a single marketing keyword. */
    private val CALL_TO_ACTION = listOf("立即", "马上", "点击", "戳", "开抢", "抢", "领", "去看看", "查看详情")

    override fun decide(input: AdNotificationInput): AdDecision = when {
        isProtected(input) -> AdDecision.ALLOW
        else -> {
            val merged = "${input.title}\n${input.text}".lowercase(Locale.ROOT)
            val hits = AD_WORDS.count { merged.contains(it) }
            val hasPrice = PRICE_OR_PROMO.containsMatchIn(merged)
            val hasCta = CALL_TO_ACTION.any { merged.contains(it) }
            val strong = hits >= 2 || (hits >= 1 && (hasCta || hasPrice)) || (hasPrice && hasCta)
            if (strong) AdDecision.BLOCK else AdDecision.ALLOW
        }
    }

    /** True when the notification belongs to a never-clear category. */
    fun isProtected(input: AdNotificationInput): Boolean {
        if (input.packageName == ProactiveSignalPolicy.SELF_PACKAGE) return true
        if (input.packageName in CHAT_PACKAGES) return true
        val merged = "${input.title}\n${input.text}"
        if (merged.isBlank()) return true
        return PROTECTED_WORDS.any { merged.contains(it, ignoreCase = true) }
    }
}
