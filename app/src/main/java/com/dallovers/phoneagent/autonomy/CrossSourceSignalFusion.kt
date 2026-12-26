package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import java.util.Locale

/** Origin inferred from the signal's own fields, without touching Member B's enum. */
enum class SignalOrigin(val label: String) {
    NOTIFICATION("通知"),
    SMS("短信"),
    MAIL("邮件"),
    WEB("网页"),
    RECON("后台帮看"),
}

/** One representative signal plus all origins that mentioned the same matter. */
data class FusedSignal(
    val primary: ProactiveSignal,
    val origins: List<SignalOrigin>,
    val sourceCount: Int,
) {
    val isMultiSource: Boolean get() = origins.size >= 2

    /** Natural Chinese source list, e.g. "通知、邮件和短信". */
    fun sourceSummary(): String = when (origins.size) {
        0, 1 -> ""
        2 -> origins.joinToString("和") { it.label }
        else -> origins.dropLast(1).joinToString("、") { it.label } + "和" + origins.last().label
    }
}

/**
 * Cross-source topic fusion for notifications, SMS, mail, web summaries and
 * secondary-screen recon results. Keeps the single most complete signal when
 * the same event arrives from several channels, so the owner is never nudged
 * three times about one exam or competition.
 */
object CrossSourceSignalFusion {
    fun originOf(signal: ProactiveSignal): SignalOrigin {
        val hint = "${signal.sourceApp} ${signal.sourceLabel} ${signal.dedupKey}".lowercase(Locale.getDefault())
        return when {
            hint.contains("邮箱") || hint.contains("邮件") || hint.contains("mail-") -> SignalOrigin.MAIL
            hint.contains("短信") || hint.contains("messaging") || hint.contains("sms-") ||
                hint.contains("信息") -> SignalOrigin.SMS
            hint.contains("网页") || hint.contains("浏览器") || hint.contains("摘要") ||
                hint.contains("web-") -> SignalOrigin.WEB
            hint.contains("副屏") || hint.contains("预查") || hint.contains("recon-") -> SignalOrigin.RECON
            else -> SignalOrigin.NOTIFICATION
        }
    }

    fun topicKey(signal: ProactiveSignal, vocabulary: List<String> = emptyList()): String? {
        val text = signal.title + " " + signal.content
        val terms = (COMMON_TOPICS + vocabulary + ALIASES.values.flatten())
            .map(::normalize)
            .filter { it.length >= 2 }
            .distinct()
            .sortedByDescending { it.length }
        val known = terms.firstOrNull { term ->
            (listOf(term) + (ALIASES[term] ?: emptyList())).any { text.contains(it, ignoreCase = true) }
        }
        if (known != null) return known
        val cleaned = signal.title.trim()
            .replace(Regex("""^(?:【[^】]{1,16}】|\[[^\]]{1,16}\])"""), "")
            .replace(Regex("""(通知|提醒|消息|新邮件)"""), "")
            .trim(' ', '：', ':', '，', ',', '·', '-', '【', '】', '[', ']')
        val cjk = cleaned.filter { it in '\u4e00'..'\u9fff' }
        return cjk.take(5).takeIf { it.length >= 3 }
    }

    fun mergeDuplicates(
        signals: List<ProactiveSignal>,
        nowMillis: Long = System.currentTimeMillis(),
        vocabulary: List<String> = emptyList(),
    ): List<FusedSignal> {
        val buckets = mutableListOf<MutableList<ProactiveSignal>>()
        val unkeyed = mutableListOf<ProactiveSignal>()
        for (signal in signals) {
            if (!SignalQualityGuard.isUsable(signal, nowMillis)) continue
            val key = topicKey(signal, vocabulary)
            if (key == null) {
                unkeyed += signal
                continue
            }
            val bucket = buckets.firstOrNull { group ->
                group.any { peer ->
                    val peerKey = topicKey(peer, vocabulary) ?: return@any false
                    val sameTopic = peerKey == key ||
                        (originOf(peer) != originOf(signal) && key.length >= 3 && peerKey.length >= 3 &&
                            (key.startsWith(peerKey.take(3)) || peerKey.startsWith(key.take(3))))
                    sameTopic
                }
            }
            if (bucket != null) bucket += signal else buckets.add(mutableListOf(signal))
        }
        val fused = buckets.flatMap { group ->
            val origins = group.map(::originOf).distinct()
            if (origins.size < 2) {
                // Same channel sent two different updates: keep both, do not silently drop.
                group.map { FusedSignal(it, listOf(originOf(it)), 1) }
            } else {
                val primary = group.maxByOrNull(::completeness) ?: group.first()
                listOf(FusedSignal(primary, origins, group.size))
            }
        }
        return fused + unkeyed.map { FusedSignal(it, listOf(originOf(it)), 1) }
    }

    private fun completeness(signal: ProactiveSignal): Int {
        val text = signal.title + " " + signal.content
        val hasTime = TIME_HINT.containsMatchIn(text)
        return signal.content.trim().length +
            (if (hasTime) 40 else 0) +
            (if (signal.title.length >= 6) 10 else 0)
    }

    private fun normalize(raw: String): String =
        raw.trim().trim('《', '》', '【', '】', ' ', '：', ':')

    private val TIME_HINT = Regex(
        """(\d{1,2}[:：]\d{2}|\d{1,2}\s*[点时]|\d{1,2}月\d{1,2}日|今天|明天|后天|截止|前交)""",
    )
    private val ALIASES = mapOf(
        "高等数学" to listOf("高数", "微积分"),
        "线性代数" to listOf("线代"),
        "大学物理" to listOf("大物"),
        "模拟电路" to listOf("模电"),
        "数字电路" to listOf("数电"),
        "大学英语" to listOf("四六级", "英语"),
        "计算机网络" to listOf("计网"),
    )
    private val COMMON_TOPICS = listOf(
        "高等数学", "线性代数", "概率论", "大学物理", "模拟电路", "数字电路",
        "数据结构", "操作系统", "计算机网络", "机器学习", "深度学习",
        "编译原理", "大学英语", "有机化学", "无机化学", "数学分析",
        "攀登杯", "挑战杯", "互联网+", "社会实践", "辩论赛", "大学英语四六级",
    )
}
