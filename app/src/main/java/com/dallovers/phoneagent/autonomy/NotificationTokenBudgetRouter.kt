package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Where a background notification is handled: model, local template, or silent local archive. */
enum class LlmRouteDecision {
    USE_LLM,
    USE_LOCAL_TEMPLATE,
    SILENT_LOCAL_ONLY,
}

data class TokenBudgetConfig(
    val maxLlmPerHour: Int = 6,
    val maxLlmPerDay: Int = 30,
    val estimatedTokensPerLlmCall: Int = 1200,
)

data class TokenBudgetSnapshot(
    val dateKey: String = "",
    val hourKey: String = "",
    val usedThisHour: Int = 0,
    val usedToday: Int = 0,
    val localTemplateCountToday: Int = 0,
    val silentCountToday: Int = 0,
    val savedCallsToday: Int = 0,
    val estimatedSavedTokensToday: Int = 0,
)

/**
 * Pure-JVM rolling hourly/daily quota and saved-token ledger.
 * Persists only counters and keys — never notification bodies, contact names or secrets.
 */
class TokenBudgetStore(
    private val storageFile: File,
    private val config: TokenBudgetConfig = TokenBudgetConfig(),
) {
    fun snapshot(nowMillis: Long = System.currentTimeMillis()): TokenBudgetSnapshot {
        val dateKey = dateKey(nowMillis)
        val hourKey = hourKey(nowMillis)
        val raw = load()
        val sameDay = raw.dateKey == dateKey
        val sameHour = sameDay && raw.hourKey == hourKey
        return TokenBudgetSnapshot(
            dateKey = dateKey,
            hourKey = hourKey,
            usedThisHour = if (sameHour) raw.usedThisHour else 0,
            usedToday = if (sameDay) raw.usedToday else 0,
            localTemplateCountToday = if (sameDay) raw.localTemplateCountToday else 0,
            silentCountToday = if (sameDay) raw.silentCountToday else 0,
            savedCallsToday = if (sameDay) raw.savedCallsToday else 0,
            estimatedSavedTokensToday = if (sameDay) raw.estimatedSavedTokensToday else 0,
        )
    }

    fun canUseLlm(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val snap = snapshot(nowMillis)
        return snap.usedThisHour < config.maxLlmPerHour && snap.usedToday < config.maxLlmPerDay
    }

    /** Returns false when the quota is already exhausted; never throws. */
    fun recordLlmUsed(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!canUseLlm(nowMillis)) return false
        val snap = snapshot(nowMillis)
        persist(snap.copy(usedThisHour = snap.usedThisHour + 1, usedToday = snap.usedToday + 1))
        return true
    }

    fun recordLocalTemplate(nowMillis: Long = System.currentTimeMillis()) {
        val snap = snapshot(nowMillis)
        persist(snap.copy(
            localTemplateCountToday = snap.localTemplateCountToday + 1,
            savedCallsToday = snap.savedCallsToday + 1,
            estimatedSavedTokensToday = snap.estimatedSavedTokensToday + config.estimatedTokensPerLlmCall,
        ))
    }

    fun recordSilentLocal(nowMillis: Long = System.currentTimeMillis()) {
        val snap = snapshot(nowMillis)
        persist(snap.copy(
            silentCountToday = snap.silentCountToday + 1,
            savedCallsToday = snap.savedCallsToday + 1,
            estimatedSavedTokensToday = snap.estimatedSavedTokensToday + config.estimatedTokensPerLlmCall,
        ))
    }

    fun clear() {
        runCatching {
            if (storageFile.exists()) storageFile.delete()
        }
    }

    private fun load(): TokenBudgetSnapshot {
        if (!storageFile.isFile) return TokenBudgetSnapshot()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return TokenBudgetSnapshot()
            TokenBudgetSnapshot(
                dateKey = root.optString("dateKey"),
                hourKey = root.optString("hourKey"),
                usedThisHour = root.optInt("usedThisHour", 0).coerceAtLeast(0),
                usedToday = root.optInt("usedToday", 0).coerceAtLeast(0),
                localTemplateCountToday = root.optInt("localTemplateCountToday", 0).coerceAtLeast(0),
                silentCountToday = root.optInt("silentCountToday", 0).coerceAtLeast(0),
                savedCallsToday = root.optInt("savedCallsToday", 0).coerceAtLeast(0),
                estimatedSavedTokensToday = root.optInt("estimatedSavedTokensToday", 0).coerceAtLeast(0),
            )
        }.getOrDefault(TokenBudgetSnapshot())
    }

    private fun persist(snap: TokenBudgetSnapshot) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject()
                .put("schemaVersion", SCHEMA_VERSION)
                .put("dateKey", snap.dateKey)
                .put("hourKey", snap.hourKey)
                .put("usedThisHour", snap.usedThisHour)
                .put("usedToday", snap.usedToday)
                .put("localTemplateCountToday", snap.localTemplateCountToday)
                .put("silentCountToday", snap.silentCountToday)
                .put("savedCallsToday", snap.savedCallsToday)
                .put("estimatedSavedTokensToday", snap.estimatedSavedTokensToday)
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
        fun dateKey(nowMillis: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance(Locale.getDefault()).apply { timeInMillis = nowMillis }.time)
        fun hourKey(nowMillis: Long): String =
            SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).format(Calendar.getInstance(Locale.getDefault()).apply { timeInMillis = nowMillis }.time)
    }
}

enum class LocalTemplateKind {
    EXPRESS_PICKUP,
    COURSE_ASSIGNMENT,
    SCHEDULE_REMINDER,
    CHAT_DIGEST,
    WEB_WATCHDOG,
    GENERAL,
}

/** An owner-facing card rendered entirely on-device, with zero model tokens. */
data class LocalTemplateCard(
    val kind: LocalTemplateKind,
    val title: String,
    val body: String,
    val actionHint: String = "",
)

data class NotificationRouteInput(
    val signal: ProactiveSignal,
    val nowMillis: Long = System.currentTimeMillis(),
    /** Optional upstream v8 four-tier decision; computed locally when omitted. */
    val decision: NotificationDecision? = null,
    /** True when the owner actively asked for a summary or follow-up. */
    val userInitiated: Boolean = false,
    /** Optional token estimate override; defaults to the configured average. */
    val estimatedTokens: Int = 0,
)

data class TokenRouteResult(
    val decision: LlmRouteDecision,
    val reason: String,
    val card: LocalTemplateCard? = null,
    val estimatedTokensSaved: Int = 0,
    val llmUsedRecorded: Boolean = false,
)

/**
 * Local-first notification router. Ordinary notifications are rendered with a
 * natural-Chinese template card (or silently archived); only urgent items and
 * owner-initiated requests reach the model, and only while quota remains.
 * On quota exhaustion, urgent items degrade to a local card — never to silence.
 */
class NotificationTokenBudgetRouter(
    private val budgetStore: TokenBudgetStore? = null,
    private val config: TokenBudgetConfig = TokenBudgetConfig(),
    private val classifier: NotificationAdClassifier = NotificationAdClassifier(),
    private val renderer: NotificationTemplateRenderer = NotificationTemplateRenderer(),
) {
    fun route(input: NotificationRouteInput): TokenRouteResult {
        val now = input.nowMillis
        val signal = input.signal
        val effective = input.decision ?: classifier.classify(
            signal,
            AdClassificationContext(nowMillis = now),
        ).decision
        val savedEstimate = if (input.estimatedTokens > 0) input.estimatedTokens else config.estimatedTokensPerLlmCall

        if (effective == NotificationDecision.AD_BLOCK || effective == NotificationDecision.SILENT_ARCHIVE) {
            budgetStore?.recordSilentLocal(now)
            return TokenRouteResult(
                decision = LlmRouteDecision.SILENT_LOCAL_ONLY,
                reason = if (effective == NotificationDecision.AD_BLOCK) "收起推广" else "安静收着",
                card = null,
                estimatedTokensSaved = savedEstimate,
            )
        }

        val needsModel = input.userInitiated ||
            effective == NotificationDecision.URGENT_NOTIFY ||
            isHighPriority(signal)

        if (needsModel && canUseModel(now)) {
            val recorded = budgetStore?.recordLlmUsed(now) ?: true
            if (recorded) {
                return TokenRouteResult(
                    decision = LlmRouteDecision.USE_LLM,
                    reason = "要紧，细看",
                    estimatedTokensSaved = 0,
                    llmUsedRecorded = true,
                )
            }
        }

        budgetStore?.recordLocalTemplate(now)
        return TokenRouteResult(
            decision = LlmRouteDecision.USE_LOCAL_TEMPLATE,
            reason = if (needsModel) "本地整理" else "本地说清",
            card = renderer.render(signal),
            estimatedTokensSaved = savedEstimate,
        )
    }

    private fun canUseModel(nowMillis: Long): Boolean =
        budgetStore?.canUseLlm(nowMillis) ?: true

    private fun isHighPriority(signal: ProactiveSignal): Boolean {
        val text = signal.title + " " + signal.content
        return HIGH_PRIORITY_HINTS.any { text.contains(it, ignoreCase = true) }
    }

    private companion object {
        val HIGH_PRIORITY_HINTS = listOf(
            "验证码", "登录验证", "扣款", "到账", "转账", "取件码", "快递柜", "驿站",
            "面试", "考试", "截止", "前交", "导师", "紧急", "马上", "立即", "请尽快",
        )
    }
}

/** Zero-token, deterministic natural-Chinese template renderer for background notifications. */
class NotificationTemplateRenderer {
    fun render(signal: ProactiveSignal): LocalTemplateCard {
        val app = cleanCopy(signal.sourceLabel.ifBlank { signal.sourceApp }, 24)
        val title = cleanCopy(signal.title, 48)
        val body = cleanCopy(signal.content, 120)
        val text = "$title $body"
        val formatted = NotificationExcerptFormatter().format(
            appName = signal.sourceLabel.ifBlank { signal.sourceApp },
            packageName = signal.sourceApp,
            title = signal.title,
            content = signal.content,
        )
        val realExcerpt = formatted.excerpt.take(MAX_CARD_BODY)
        if (formatted.isCollapsedNotice) {
            return LocalTemplateCard(
                kind = LocalTemplateKind.GENERAL,
                title = cleanCopy(formatted.headline, 8).ifBlank { "新消息" },
                body = realExcerpt.ifBlank { "这条通知内容被折叠了。" },
                actionHint = "看详情",
            )
        }

        val pickup = ExpressPickupExtractor().parse(signal.content.ifBlank { signal.title }).pickup
        if (pickup != null && pickup.pickupCode.isNotBlank()) {
            val where = if (pickup.station.isBlank()) "" else "，在${cleanCopy(pickup.station, 24)}"
            val fallback = "取件码 ${pickup.pickupCode}$where。"
            return LocalTemplateCard(
                kind = LocalTemplateKind.EXPRESS_PICKUP,
                title = "快递到了",
                body = if (realExcerpt.contains(pickup.pickupCode)) realExcerpt else fallback,
                actionHint = "记下",
            )
        }

        if (COURSE_HINTS.any { text.contains(it, ignoreCase = true) }) {
            val time = firstMatch(text, TIME_PATTERN) ?: firstMatch(text, RELATIVE_DAY_PATTERN)
            val what = if (title.isNotBlank()) title else "课程安排"
            val fallback = if (time != null) "${time}前，$what。" else "$what。"
            return LocalTemplateCard(
                kind = LocalTemplateKind.COURSE_ASSIGNMENT,
                title = "待办",
                body = realExcerpt.ifBlank { fallback },
                actionHint = "记下",
            )
        }

        if (SCHEDULE_HINTS.any { text.contains(it, ignoreCase = true) }) {
            val time = firstMatch(text, TIME_PATTERN) ?: firstMatch(text, RELATIVE_DAY_PATTERN)
            val what = if (title.isBlank()) "有个安排" else title
            val fallback = if (time != null) "${time}有$what。" else "$what。"
            return LocalTemplateCard(
                kind = LocalTemplateKind.SCHEDULE_REMINDER,
                title = "日程",
                body = realExcerpt.ifBlank { fallback },
                actionHint = "记下",
            )
        }

        if (CHAT_HINTS.any { text.contains(it, ignoreCase = true) }) {
            return LocalTemplateCard(
                kind = LocalTemplateKind.CHAT_DIGEST,
                title = if (app.isNotBlank()) app else "新消息",
                body = realExcerpt.ifBlank { "有新消息。" },
                actionHint = "回复",
            )
        }

        if (WATCHDOG_HINTS.any { text.contains(it, ignoreCase = true) }) {
            return LocalTemplateCard(
                kind = LocalTemplateKind.WEB_WATCHDOG,
                title = "有更新",
                body = realExcerpt.ifBlank { title.take(MAX_CARD_BODY) },
                actionHint = "看变化",
            )
        }

        return LocalTemplateCard(
            kind = LocalTemplateKind.GENERAL,
            title = if (app.isNotBlank()) app else if (title.isNotBlank()) title else "新消息",
            body = realExcerpt.ifBlank { body.ifBlank { title }.ifBlank { "新消息。" } },
            actionHint = "记下",
        )
    }

    /** Strips package names, enum identifiers and officialese before anything reaches the owner. */
    internal fun cleanCopy(raw: String, maxChars: Int): String {
        var s = raw.trim()
            .replace(PACKAGE_REGEX, "")
            .replace(ENUM_REGEX, "")
            .replace(BRACKET_KEY_REGEX, "")
            .replace(CONTROL_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
        OFFICIAL_PREFIXES.forEach { prefix ->
            if (s.startsWith(prefix)) s = s.removePrefix(prefix)
        }
        return s.trim().take(maxChars)
    }

    private fun firstMatch(text: String, regex: Regex): String? = regex.find(text)?.value

    private companion object {
        const val MAX_CARD_BODY = 60
        val PACKAGE_REGEX = Regex("""com\.[A-Za-z0-9_.]+""")
        val ENUM_REGEX = Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""")
        val BRACKET_KEY_REGEX = Regex("""\[[A-Za-z0-9_]{2,}\]""")
        val CONTROL_REGEX = Regex("""[\p{Cntrl}]""")
        val WHITESPACE_REGEX = Regex("""\s+""")
        val OFFICIAL_PREFIXES = listOf("性质：", "起因：", "背景：", "结论：", "摘要：", "说明：", "备注：")

        val TIME_PATTERN = Regex("""\d{1,2}月\d{1,2}日(\s*\d{1,2}[:：]\d{2})?|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}(\s*\d{1,2}[:：]\d{2})?|\d{1,2}[:：]\d{2}|(今天|明天|后天|今晚|明早|本周[一二三四五六日天]|下周[一二三四五六日天])(\s*(上午|下午|晚上|中午)?\s*(\d{1,2}|[一二两三四五六七八九十]{1,3})[点时]|\s*(上午|下午|晚上|中午))?""")
        val RELATIVE_DAY_PATTERN = Regex("""(今天|明天|后天|今晚|本周[一二三四五六日天]|下周[一二三四五六日天])""")

        val COURSE_HINTS = listOf("作业", "考试", "测验", "课表", "上课", "课程", "教务", "导师", "答辩", "签到", "前交", "截止")
        val SCHEDULE_HINTS = listOf("会议", "日程", "面试", "预约", "报到", "集合", "活动时间")
        val CHAT_HINTS = listOf("发来", "在吗", "回复", "问你", "找我", "约你", "你好", "说了")
        val WATCHDOG_HINTS = listOf("盯梢", "有更新", "有变化", "降价", "有货", "网页", "关注的地方")
    }
}
