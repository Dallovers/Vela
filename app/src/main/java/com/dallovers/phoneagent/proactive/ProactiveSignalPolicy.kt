package com.dallovers.phoneagent.proactive

import java.security.MessageDigest
import java.util.Locale

/**
 * Deterministic, pure-JVM policy shared by all proactive triggers.
 *
 * Android components (NotificationListenerService / screenshot watcher / patrol worker)
 * only extract raw fields and delegate every "should we capture this?" decision here,
 * so the gating rules stay unit-testable without Android or a real device.
 */
object ProactiveSignalPolicy {
    const val SELF_PACKAGE = "com.dallovers.phoneagent"
    const val CHAOXING_PACKAGE = "com.chaoxing.mobile"
    const val SCREENSHOT_APP = "system:screenshot"
    const val SCHEDULE_APP = "system:schedule"
    const val FILE_CHANGE_APP = "system:files"

    /** Same app: suppress bursts of different notifications inside this window. */
    const val DEFAULT_COOLDOWN_MS = 2L * 60L * 1000L
    /** Same content (dedup key): never surface again inside this window. */
    const val DEFAULT_DEDUP_WINDOW_MS = 6L * 60L * 60L * 1000L
    /** Screenshot scan bursts (MediaStore fires several changes per save) are coalesced. */
    const val SCREENSHOT_COOLDOWN_MS = 2L * 1000L

    /** Package name -> friendly label. Only these apps are allowed to wake Vela up. */
    val WHITELIST_APPS: Map<String, String> = linkedMapOf(
        "com.chaoxing.mobile" to "学习通",
        "com.android.mms" to "短信",
        "com.vivo.mms" to "短信",
        "com.tencent.mm" to "微信",
        "com.tencent.mobileqq" to "QQ",
    )

    /** Shown on rules where the owner can add their own apps to the listener whitelist. */
    const val MAX_WHITELIST_APPS = 20
    const val MAX_APP_LABEL_CHARS = 16
    private val PACKAGE_NAME = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    /** Loose Android package-name check used before adding a custom whitelisted app. */
    fun isValidPackageName(packageName: String): Boolean =
        packageName.length in 3..120 && PACKAGE_NAME.matches(packageName)

    /** Keyword pre-filter for notification text, before any card is produced. */
    val NOTIFICATION_KEYWORDS: List<String> = listOf(
        "作业", "截止", "报名", "签到", "考试", "测验", "课表", "上课", "会议",
        "提交", "待办", "学习任务", "章节", "实验报告", "ddl", "deadline",
    )

    /** Keyword pre-filter for OCR text of screenshots (mirrors [ClueKind]). */
    val SCREENSHOT_KEYWORDS: List<String> = listOf(
        "截止", "ddl", "deadline", "截至", "报名", "预约", "抢票", "作业", "实验报告",
        "论文", "习题", "提交", "课表", "课程表", "上课", "教室", "会议", "开会", "讲座",
        "班会", "链接", "网址", "扫码", "二维码", "http",
    )

    fun normalize(text: String): String = text
        .replace('\u3000', ' ')
        .replace(WHITESPACE, " ")
        .trim()
        .lowercase(Locale.ROOT)

    fun matchedKeywords(text: String, keywords: List<String>): List<String> {
        val haystack = normalize(text)
        if (haystack.isEmpty()) return emptyList()
        return keywords.filter { haystack.contains(it.lowercase(Locale.ROOT)) }
    }

    fun isWhitelisted(packageName: String, whitelist: Map<String, String> = WHITELIST_APPS): Boolean =
        whitelist.containsKey(packageName)

    /**
     * Friendly app label. Never returns a raw package name: known apps use the built-in map
     * (or the owner-editable map), everything else shows「其他应用」/「系统」.
     */
    fun appLabel(packageName: String, whitelist: Map<String, String> = WHITELIST_APPS): String {
        val pkg = packageName.trim()
        whitelist[pkg]?.takeIf { it.isNotBlank() }?.let { return it }
        WHITELIST_APPS[pkg]?.takeIf { it.isNotBlank() }?.let { return it }
        return fallbackLabel(pkg)
    }

    /** Human fallback used when no real app name could be resolved. */
    fun fallbackLabel(packageName: String): String = when {
        packageName.isBlank() -> "系统"
        packageName.startsWith("system:") -> "系统"
        packageName == SELF_PACKAGE -> "Vela"
        else -> "其他应用"
    }

    /** Shared thread identity for history grouping, proposal context and feedback demotion. */
    fun threadKey(packageName: String, threadLabel: String): String =
        "${packageName.trim()}|${normalize(threadLabel).take(60)}"

    /**
     * Content-addressed key: the same text from the same app always maps to the same key,
     * whether the notification was re-posted, updated, or arrives after a process restart.
     */
    fun dedupKey(source: SignalSource, sourceApp: String, material: String): String {
        val canonical = "${source.wireName}|${sourceApp.trim().lowercase(Locale.ROOT)}|${normalize(material)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private val WHITESPACE = Regex("\\s+")
}
