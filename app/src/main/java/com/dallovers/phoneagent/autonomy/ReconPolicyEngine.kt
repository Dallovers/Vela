package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** How risky it is to open an app in the background for read-only recon. */
enum class AppReadReceiptTier {
    /** Safe to peek: learning, registrar, calendar, delivery/ticket apps. */
    SAFE_LIST,
    /** Opening may clear an unread badge or send a read receipt. Off by default. */
    READ_RECEIPT_SENSITIVE,
    /** Finance, payment, banking and system settings: never auto-recon. */
    BLOCKED,
    ;

    companion object {
        fun of(appName: String, packageName: String = ""): AppReadReceiptTier {
            val text = "$appName $packageName".lowercase(Locale.getDefault())
            if (RECON_BLOCKED_TOKENS.any { text.contains(it) }) return BLOCKED
            if (RECON_SENSITIVE_TOKENS.any { text.contains(it) }) return READ_RECEIPT_SENSITIVE
            if (RECON_SAFE_TOKENS.any { text.contains(it) }) return SAFE_LIST
            // Unknown apps are treated as read-receipt sensitive: never risk a red dot.
            return READ_RECEIPT_SENSITIVE
        }
    }
}

private val RECON_BLOCKED_TOKENS = listOf(
    "支付宝", "支付", "银行", "云闪付", "财付通", "证券", "基金", "借贷", "贷款",
    "信用卡", "钱包", "设置", "alipay", "bank", "pay", "wallet", "unionpay",
    "icbc", "ccb", "cmb", "settings", "com.android.settings",
)
private val RECON_SENSITIVE_TOKENS = listOf(
    "微信", "qq", "tim", "钉钉", "飞书", "邮件", "邮箱", "短信",
    "wechat", "com.tencent.mm", "mobileqq", "dingtalk", "lark", "mail",
    "messaging", "sms",
)
private val RECON_SAFE_TOKENS = listOf(
    "学习通", "超星", "教务", "日历", "快递", "票务", "火车票", "12306",
    "美团", "外卖", "课表", "图书馆", "chaoxing", "calendar", "express",
)

private val DEFAULT_RECON_PACKAGES = mapOf(
    "学习通" to "com.chaoxing.mobile",
    "超星" to "com.chaoxing.mobile",
    "微信" to "com.tencent.mm",
    "QQ" to "com.tencent.mobileqq",
    "TIM" to "com.tencent.tim",
    "钉钉" to "com.alibaba.android.rimet",
    "飞书" to "com.ss.android.lark",
    "支付宝" to "com.eg.android.AlipayGphone",
    "系统设置" to "com.android.settings",
)

/** Facts supplied by the recon runner right before deciding to open the secondary screen. */
data class ReconState(
    val secondaryReady: Boolean = false,
    val quietHours: Boolean = false,
    val batteryPercent: Int = 100,
    /** Apps the owner explicitly enabled, by package name or friendly app name. */
    val allowedPackages: Set<String> = emptySet(),
    val reconEnabled: Boolean = true,
    val knownPackages: Map<String, String> = DEFAULT_RECON_PACKAGES,
    val nowMillis: Long = System.currentTimeMillis(),
)

/** Pure-JVM decision consumed by Member B's ProactiveReconRunner. */
sealed class ReconDecision {
    data class Skip(val reason: String) : ReconDecision()
    data class Proceed(
        val maxSteps: Int = 8,
        val mayClearOriginUnread: Boolean = false,
        val allowedPackage: String = "",
    ) : ReconDecision()
}

/**
 * Decides whether a background read-only recon is worth starting, with local
 * 30-minute per-app cooldown persistence. No Android dependency.
 *
 * Red-dot rule: a complete notification never triggers recon; a read-receipt
 * sensitive app is blocked unless the owner explicitly opted it in, and an
 * approved sensitive recon always reports [ReconDecision.Proceed.mayClearOriginUnread].
 */
class ReconPolicyEngine(
    private val cooldownFile: File? = null,
    private val cooldownMs: Long = 30L * 60L * 1000L,
) {
    fun decide(signal: ProactiveSignal, state: ReconState): ReconDecision {
        if (isCompleteNotification(signal)) {
            return ReconDecision.Skip("通知信息已完整，无需后台打开应用")
        }
        if (!state.reconEnabled) {
            return ReconDecision.Skip("主人已关闭后台预查")
        }
        if (!state.secondaryReady) {
            return ReconDecision.Skip("副屏还没准备好，暂不后台预查")
        }
        if (state.quietHours) {
            return ReconDecision.Skip("现在是免打扰时段，暂不后台预查")
        }
        if (state.batteryPercent < LOW_BATTERY_PERCENT) {
            return ReconDecision.Skip("电量偏低，暂不后台预查")
        }
        val appKey = appKey(signal)
        if (inCooldown(appKey, state.nowMillis)) {
            return ReconDecision.Skip("这个应用刚查过，半小时内先不重复打开")
        }

        val packageName = resolvePackage(signal, state)
        val tier = AppReadReceiptTier.of(signal.sourceApp, packageName)
        if (tier == AppReadReceiptTier.BLOCKED) {
            return ReconDecision.Skip("这个应用涉及资金或系统设置，不允许后台预查")
        }
        val explicitlyAllowed = isExplicitlyAllowed(signal, packageName, state.allowedPackages)
        if (tier == AppReadReceiptTier.READ_RECEIPT_SENSITIVE && !explicitlyAllowed) {
            return ReconDecision.Skip("这个应用容易消掉未读红点，默认不自动点进，需要主人先允许")
        }
        return ReconDecision.Proceed(
            maxSteps = MAX_STEPS,
            mayClearOriginUnread = tier == AppReadReceiptTier.READ_RECEIPT_SENSITIVE,
            allowedPackage = packageName,
        )
    }

    /** Called by the runner once a recon starts, so the same app rests for 30 minutes. */
    fun recordCooldown(sourceApp: String, nowMillis: Long = System.currentTimeMillis()) {
        val key = sourceApp.trim().ifBlank { return }
        val entries = loadEntries(nowMillis).toMutableMap()
        entries[key] = nowMillis
        persist(entries, nowMillis)
    }

    fun inCooldown(sourceApp: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val last = loadEntries(nowMillis)[sourceApp.trim()] ?: return false
        return nowMillis - last in 0 until cooldownMs
    }

    fun clearCooldowns() {
        persist(emptyMap(), System.currentTimeMillis())
    }

    private fun isCompleteNotification(signal: ProactiveSignal): Boolean {
        val body = signal.content.trim()
        if (body.length < MIN_COMPLETE_BODY_CHARS) return false
        if (TRUNCATION_HINTS.any { body.contains(it, ignoreCase = true) }) return false
        val text = signal.title + " " + body
        return COMPLETE_TIME_HINTS.any { it.containsMatchIn(text) }
    }

    private fun appKey(signal: ProactiveSignal): String =
        signal.sourceApp.trim().ifBlank { signal.sourceLabel.trim() }

    private fun resolvePackage(signal: ProactiveSignal, state: ReconState): String {
        val hints = listOf(signal.sourceApp, signal.sourceLabel, signal.dedupKey)
        for (hint in hints) {
            val normalized = hint.trim()
            if (normalized.isEmpty()) continue
            state.knownPackages[normalized]?.let { return it }
            state.knownPackages.entries.firstOrNull { (name, _) ->
                normalized.contains(name, ignoreCase = true) || name.contains(normalized, ignoreCase = true)
            }?.let { return it.value }
            if (normalized.contains('.') && normalized.none { it > '\u007f' }) return normalized
        }
        return ""
    }

    private fun isExplicitlyAllowed(
        signal: ProactiveSignal,
        packageName: String,
        allowed: Set<String>,
    ): Boolean {
        if (allowed.isEmpty()) return false
        val hints = listOf(signal.sourceApp, signal.sourceLabel, packageName, signal.dedupKey)
        return allowed.any { entry ->
            val e = entry.trim()
            e.isNotEmpty() && hints.any { hint ->
                hint.isNotBlank() && (hint.equals(e, ignoreCase = true) || hint.contains(e, ignoreCase = true))
            }
        }
    }

    private fun loadEntries(nowMillis: Long): Map<String, Long> {
        val file = cooldownFile ?: return emptyMap()
        if (!file.isFile) return emptyMap()
        val json = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull() ?: return emptyMap()
        if (json.optInt("schemaVersion", -1) != SCHEMA_VERSION) return emptyMap()
        val entries = json.optJSONObject("cooldowns") ?: return emptyMap()
        return buildMap {
            entries.keys().forEach { key ->
                val ts = entries.optLong(key, -1L)
                if (ts > 0L && nowMillis - ts < cooldownMs) put(key, ts)
            }
        }
    }

    private fun persist(entries: Map<String, Long>, nowMillis: Long) {
        val file = cooldownFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("updatedAt", nowMillis)
                put("cooldowns", JSONObject().apply {
                    entries.forEach { (key, value) -> put(key, value) }
                })
            }
            val text = root.toString()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_STEPS = 8
        const val LOW_BATTERY_PERCENT = 20
        const val MIN_COMPLETE_BODY_CHARS = 20
        val COMPLETE_TIME_HINTS = listOf(
            Regex("""\d{1,2}月\d{1,2}日"""),
            Regex("""\d{4}[-/年]\d{1,2}[-/月]\d{1,2}"""),
            Regex("""(今天|明天|后天|本周|下周|周[一二三四五六日天]|星期[一二三四五六日天])"""),
            Regex("""\d{1,2}[:：]\d{2}|\d{1,2}\s*[点时]"""),
            Regex("""(截止|之前|前交|deadline)""", RegexOption.IGNORE_CASE),
        )
        val TRUNCATION_HINTS = listOf(
            "点击查看详情", "查看详情", "点此查看", "点击进入", "打开应用查看",
            "更多详情", "去查看", "点击打开", "详见", "请打开",
        )
    }
}
