package com.dallovers.phoneagent.v05

import com.dallovers.phoneagent.autonomy.AppAccessLevel
import com.dallovers.phoneagent.autonomy.AppAccessPolicyEngine
import com.dallovers.phoneagent.autonomy.AppAccessPolicySnapshot
import java.text.Collator
import java.util.Locale

/** One filter chip in the app permission center. */
enum class AppAccessFilter(val label: String) {
    ALL("全部"),
    UNLIMITED("无限制"),
    ASK("需要询问"),
    NOTIFY_ONLY("只监听消息"),
    FORBIDDEN("禁止"),
}

/** One installed app with its effective access level and list placement. */
data class AppAccessRow(
    val packageName: String,
    val label: String,
    val level: AppAccessLevel,
    val isCommon: Boolean,
    val isWeChat: Boolean,
    val isProtected: Boolean,
    val manuallySet: Boolean,
    val isSystem: Boolean,
)

data class AppAccessStats(
    val total: Int,
    val monitored: Int,
    val forbidden: Int,
    val unlimited: Int,
    val ask: Int,
    val notifyOnly: Int,
)

/**
 * Pure presentation rules for the 4-level app permission center: which installed apps belong in
 * the short「常用应用」list, how the folded「更多已安装应用」list is ordered, how search and tier
 * filters combine, and which tiers are selectable for protected apps.
 */
object AppAccessUiLogic {
    const val POLICY_FILE = "app_access_policy.json"
    const val WECHAT_PACKAGE = "com.tencent.mm"

    private val COMMON_PACKAGES = setOf(
        // 沟通
        "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim", "com.tencent.wework",
        "com.alibaba.android.rimet", "com.ss.android.lark", "com.android.mms", "com.oneplus.mms",
        "com.coloros.mms", "com.samsung.android.messaging", "com.google.android.apps.messaging",
        // 学习
        "com.chaoxing.mobile", "com.yuketang.yuketang", "com.netease.edu.ucmooc",
        "com.zhihuishu.wisdom", "cn.xuexi.android", "com.tencent.edu", "com.xueyin.wisdom",
        // 邮箱
        "com.tencent.androidqqmail", "com.netease.mail", "com.google.android.gm",
        "com.android.email", "com.samsung.android.email.provider", "com.oneplus.mail",
        // 日历 / 日程
        "com.android.calendar", "com.google.android.calendar", "com.coloros.calendar",
        "com.oneplus.calendar", "com.sec.android.app.calendar",
        // 快递
        "com.cainiao.wireless", "com.fcbox.hivebox", "com.sf.activity", "com.jingdong.app.mall",
        // 办公 / 文档 / 笔记
        "cn.wps.moffice_eng", "com.kingsoft.documents", "com.microsoft.office.word",
        "com.microsoft.office.excel", "com.microsoft.office.powerpoint", "com.baidu.netdisk",
        "com.quark.browser", "com.youdao.note", "com.coloros.note", "com.oneplus.note",
        "com.android.memo",
    )

    private val COMMON_KEYWORDS = listOf(
        "微信", "QQ", "TIM", "钉钉", "飞书", "企业微信", "短信", "邮件", "邮箱",
        "学习", "课程", "课堂", "教育", "作业", "知到", "智慧树", "雨课堂", "慕课",
        "日历", "日程", "快递", "菜鸟", "丰巢", "顺丰", "WPS", "文档", "办公", "便签", "笔记",
    )

    fun isWeChat(row: AppAccessRow): Boolean = row.packageName == WECHAT_PACKAGE

    fun isCommonApp(app: InstalledApp, manuallySet: Boolean): Boolean {
        if (app.packageName == WECHAT_PACKAGE) return true
        if (manuallySet) return true
        if (app.packageName in COMMON_PACKAGES) return true
        val label = app.label.trim()
        return COMMON_KEYWORDS.any { label.contains(it, ignoreCase = true) }
    }

    fun effectiveLevel(packageName: String, snapshot: AppAccessPolicySnapshot): AppAccessLevel {
        val raw = snapshot.levels[packageName] ?: AppAccessPolicyEngine.defaultLevelFor(packageName)
        return AppAccessPolicyEngine.clampLevelFor(packageName, raw).first
    }

    fun buildRows(apps: List<InstalledApp>, snapshot: AppAccessPolicySnapshot): List<AppAccessRow> =
        apps.map { app ->
            val pkg = app.packageName.trim()
            val manuallySet = snapshot.levels.containsKey(pkg)
            AppAccessRow(
                packageName = pkg,
                label = app.label.trim().ifBlank { pkg },
                level = effectiveLevel(pkg, snapshot),
                isCommon = isCommonApp(app, manuallySet),
                isWeChat = pkg == WECHAT_PACKAGE,
                isProtected = AppAccessPolicyEngine.isProtectedIdentifier(pkg),
                manuallySet = manuallySet,
                isSystem = app.isSystem,
            )
        }

    /** Common first screen: WeChat first, then apps the owner already adjusted, then daily apps. */
    fun commonRows(rows: List<AppAccessRow>): List<AppAccessRow> {
        val collator = Collator.getInstance(Locale.CHINA)
        return rows.filter { it.isCommon }.sortedWith(
            compareBy<AppAccessRow> {
                when {
                    it.isWeChat -> 0
                    it.manuallySet -> 1
                    else -> 2
                }
            }.thenComparator { a, b -> collator.compare(a.label, b.label) },
        )
    }

    fun moreRows(rows: List<AppAccessRow>): List<AppAccessRow> {
        val collator = Collator.getInstance(Locale.CHINA)
        return rows.filterNot { it.isCommon }
            .sortedWith(compareBy<AppAccessRow> { if (it.isSystem) 1 else 0 }.thenComparator { a, b -> collator.compare(a.label, b.label) })
    }

    fun filterRows(rows: List<AppAccessRow>, query: String, filter: AppAccessFilter): List<AppAccessRow> {
        val q = query.trim().lowercase(Locale.ROOT)
        val collator = Collator.getInstance(Locale.CHINA)
        return rows.asSequence()
            .filter { row ->
                when (filter) {
                    AppAccessFilter.ALL -> true
                    AppAccessFilter.UNLIMITED -> row.level == AppAccessLevel.UNLIMITED
                    AppAccessFilter.ASK -> row.level == AppAccessLevel.ASK_BEFORE_ACTION
                    AppAccessFilter.NOTIFY_ONLY -> row.level == AppAccessLevel.NOTIFY_ONLY
                    AppAccessFilter.FORBIDDEN -> row.level == AppAccessLevel.FORBIDDEN
                }
            }
            .filter { row ->
                q.isEmpty() || row.label.lowercase(Locale.ROOT).contains(q) ||
                    row.packageName.lowercase(Locale.ROOT).contains(q)
            }
            .sortedWith(compareBy<AppAccessRow> { if (it.isWeChat) 0 else 1 }.thenComparator { a, b -> collator.compare(a.label, b.label) })
            .toList()
    }

    fun countByFilter(rows: List<AppAccessRow>): Map<AppAccessFilter, Int> = mapOf(
        AppAccessFilter.ALL to rows.size,
        AppAccessFilter.UNLIMITED to rows.count { it.level == AppAccessLevel.UNLIMITED },
        AppAccessFilter.ASK to rows.count { it.level == AppAccessLevel.ASK_BEFORE_ACTION },
        AppAccessFilter.NOTIFY_ONLY to rows.count { it.level == AppAccessLevel.NOTIFY_ONLY },
        AppAccessFilter.FORBIDDEN to rows.count { it.level == AppAccessLevel.FORBIDDEN },
    )

    fun stats(rows: List<AppAccessRow>): AppAccessStats = AppAccessStats(
        total = rows.size,
        monitored = rows.count { it.level != AppAccessLevel.FORBIDDEN },
        forbidden = rows.count { it.level == AppAccessLevel.FORBIDDEN },
        unlimited = rows.count { it.level == AppAccessLevel.UNLIMITED },
        ask = rows.count { it.level == AppAccessLevel.ASK_BEFORE_ACTION },
        notifyOnly = rows.count { it.level == AppAccessLevel.NOTIFY_ONLY },
    )

    /** Tiers an app can actually be set to; WeChat only allows listening or forbidden, payment apps only forbidden. */
    fun selectableLevels(row: AppAccessRow): List<AppAccessLevel> = when {
        row.isWeChat -> listOf(AppAccessLevel.NOTIFY_ONLY, AppAccessLevel.FORBIDDEN)
        row.isProtected -> listOf(AppAccessLevel.FORBIDDEN)
        else -> AppAccessLevel.entries.toList()
    }

    fun rowSubtitle(row: AppAccessRow): String = when {
        row.isWeChat -> if (row.level == AppAccessLevel.FORBIDDEN) "已禁止 · 防风控保护" else "仅监听消息 · 防风控保护"
        row.isProtected -> "资金安全保护 · 禁止自动操作"
        else -> row.level.label
    }

    fun levelSummary(level: AppAccessLevel): String = when (level) {
        AppAccessLevel.UNLIMITED -> "能看屏幕，也能自己打开应用帮你操作"
        AppAccessLevel.ASK_BEFORE_ACTION -> "动手前会先问你，你点头才继续"
        AppAccessLevel.NOTIFY_ONLY -> "只安静留意消息通知，不打开应用、不点按"
        AppAccessLevel.FORBIDDEN -> "不读消息，也不打开这个应用"
    }
}
