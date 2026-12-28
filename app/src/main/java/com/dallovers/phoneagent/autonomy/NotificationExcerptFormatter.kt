package com.dallovers.phoneagent.autonomy

data class FormattedNotificationExcerpt(
    val headline: String,
    val excerpt: String,
    val keyFacts: List<String> = emptyList(),
    val isCollapsedNotice: Boolean = false,
    val canOfferSecondaryPeek: Boolean = false,
)

data class NotificationExcerptInput(
    val appName: String = "",
    val packageName: String = "",
    val title: String = "",
    val content: String = "",
    val sender: String = "",
)

/**
 * Pure-JVM notification excerpt formatter: keeps the sender and the original
 * core sentence, strips boilerplate, extracts structured key facts and never
 * offers a secondary-screen peek for shielded apps (WeChat / finance).
 */
class NotificationExcerptFormatter {
    fun format(input: NotificationExcerptInput): FormattedNotificationExcerpt = format(
        appName = input.appName,
        packageName = input.packageName,
        title = input.title,
        content = input.content,
        sender = input.sender,
    )

    fun format(
        appName: String,
        packageName: String,
        title: String,
        content: String,
        sender: String = "",
    ): FormattedNotificationExcerpt {
        val cleanTitle = clean(title, 60)
        val cleanContent = clean(content, 600)
        val source = clean(sender, 30).ifBlank { clean(appName, 30) }
        val joined = listOf(cleanTitle, cleanContent).filter { it.isNotBlank() }.joinToString(" ")
        val collapsed = isCollapsedNotice(cleanTitle, cleanContent)
        val facts = if (collapsed) emptyList() else extractKeyFacts(joined)

        val headline = buildHeadline(source, cleanTitle, collapsed)
        val excerpt = if (collapsed) {
            COLLAPSED_COPY
        } else {
            buildExcerpt(cleanTitle, cleanContent, facts)
        }
        return FormattedNotificationExcerpt(
            headline = headline,
            excerpt = excerpt,
            keyFacts = facts,
            isCollapsedNotice = collapsed,
            canOfferSecondaryPeek = !SensitiveAppShield.isProtectedFromAutomation(packageName),
        )
    }

    private fun buildHeadline(source: String, title: String, collapsed: Boolean): String {
        val base = if (collapsed && title.isBlank()) "折叠通知" else title.ifBlank { "新消息" }
        return if (source.isNotBlank() && !base.contains(source)) {
            "$source $base".take(30)
        } else {
            base.take(30)
        }
    }

    private fun buildExcerpt(title: String, content: String, facts: List<String>): String {
        var body = content
        if (body.isBlank()) body = title
        if (body.isBlank()) return ""
        val titleClean = title.trimStart('【', '[').substringBefore('】').substringBefore(']')
        if (titleClean.length >= 2 && body.startsWith(titleClean) && body.length >= titleClean.length + 12) {
            body = body.removePrefix(titleClean).trimStart('：', ':', '，', ',', ' ', '-')
        }
        NOISE_TAIL.forEach { body = body.replace(it, "") }
        body = URL_REGEX.replace(body, "")
        NOISE_TAIL.forEach { body = body.replace(it, "") }
        body = body.replace(WHITESPACE_REGEX, " ").trim()
            .trim('：', ':', '，', ',', '。', '、', ' ', '-', '—')

        if (body.isEmpty()) body = title
        val sentences = body.split('。', '\n', '；', ';', '！', '!')
            .map { it.trim() }
            .filter { it.length >= 2 }
        val factTokens = facts.map { it.substringAfter(' ').trim() }.filter { it.isNotBlank() }
        val primary = sentences.firstOrNull { s -> factTokens.any { s.contains(it) } }
            ?: sentences.firstOrNull().orEmpty()
        val rest = sentences.filter { it != primary }
        val picked = buildString {
            append(primary)
            for (sentence in rest) {
                if (length >= TARGET_MIN_CHARS) break
                if (length + sentence.length + 1 > TARGET_MAX_CHARS) break
                append('。').append(sentence)
            }
        }.trim().trimEnd('。', '，', '；', ' ')

        val result = if (picked.isNotBlank()) picked else body
        return if (result.length > TARGET_MAX_CHARS) result.take(TARGET_MAX_CHARS - 1).trimEnd() + "…" else result
    }

    private fun extractKeyFacts(text: String): List<String> {
        val out = LinkedHashSet<String>()
        exprTime(text)?.let { out.add("截止 $it") }
        ExpressPickupExtractor().parse(text).pickup?.pickupCode?.takeIf { it.isNotBlank() }?.let {
            out.add("取件码 $it")
        }
        VERIFICATION_CODE_REGEX.find(text)?.groupValues?.get(1)?.let { out.add("验证码 $it") }
        exprLocation(text)?.let { out.add("地点 $it") }
        return out.take(MAX_FACTS).toList()
    }

    private fun exprTime(text: String): String? {
        TIME_PATTERN.find(text)?.value?.let { return it.trim() }
        return null
    }

    private fun exprLocation(text: String): String? {
        val match = LOCATION_REGEX.find(text) ?: return null
        val value = match.groupValues[1].ifBlank { match.groupValues[2] }.trim()
        return value.takeIf { it.length >= 2 }
    }

    private fun isCollapsedNotice(title: String, content: String): Boolean {
        val text = "$title $content"
        if (COLLAPSED_PATTERNS.any { it.containsMatchIn(text) }) return true
        val body = content.trim()
        if (body.length >= 12) return false
        return COLLAPSED_SHORT_HINTS.any { text.contains(it, ignoreCase = true) }
    }

    private fun clean(raw: String, maxChars: Int): String {
        var s = raw.trim()
            .replace(PACKAGE_REGEX, "")
            .replace(ENUM_REGEX, "")
            .replace(CONTROL_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
        OFFICIAL_PREFIXES.forEach { prefix ->
            if (s.startsWith(prefix)) s = s.removePrefix(prefix)
        }
        return s.trim().take(maxChars)
    }

    private companion object {
        const val TARGET_MIN_CHARS = 45
        const val TARGET_MAX_CHARS = 80
        const val MAX_FACTS = 6
        const val COLLAPSED_COPY = "这条通知内容被折叠了。"

        val PACKAGE_REGEX = Regex("""com\.[A-Za-z0-9_.]+""")
        val ENUM_REGEX = Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""")
        val CONTROL_REGEX = Regex("""[\p{Cntrl}]""")
        val WHITESPACE_REGEX = Regex("""\s+""")
        val URL_REGEX = Regex("""https?://\S+""")
        val OFFICIAL_PREFIXES = listOf("性质：", "起因：", "背景：", "结论：", "摘要：", "说明：", "备注：")

        val NOISE_TAIL = listOf(
            "点击查看详情", "点此查看", "查看详情", "点击打开", "打开应用查看",
            "更多详情", "详见", "详情请见", "更多信息请见", "回T退订", "退订回T", "td退订", "本条为推广",
        )
        val COLLAPSED_PATTERNS = listOf(
            Regex("""\[\s*\d+\s*条\s*\]"""),
            Regex("""\(\s*\d+\s*条\s*\)"""),
            Regex("""\d+\s*条(?:消息|新消息|通知|未读)"""),
            Regex("""有人@你"""),
            Regex("""发来一条(?:新)?消息"""),
            Regex("""点击查看(?:全部|所有)"""),
        )
        val COLLAPSED_SHORT_HINTS = listOf("未读", "折叠", "更多消息", "查看全部")

        val TIME_PATTERN = Regex(
            """\d{1,2}月\d{1,2}日(?:\s*\d{1,2}[:：]\d{2})?|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}(?:\s*\d{1,2}[:：]\d{2})?|""" +
                """(?:今天|明天|后天|今晚|本周[一二三四五六日天]|下周[一二三四五六日天])(?:\s*(?:上午|下午|晚上|中午)?\s*(?:\d{1,2}|[一二两三四五六七八九十]{1,3})[点时])?|""" +
                """\d{1,2}[:：]\d{2}""",
        )
        val VERIFICATION_CODE_REGEX = Regex("""(?:验证码|动态码|校验码|安全码)[：:是为\s]*(\d{4,8})""")
        val LOCATION_REGEX = Regex(
            """(?:在|地点[：:]?|地址[：:]?|位于|到)\s*([^\s，。；;]{2,18}(?:驿站|快递柜|楼|室|教室|楼层|食堂|广场|门口|办公室|店|馆|中心|站))|""" +
                """((?:菜鸟驿站|丰巢快递柜|丰巢|快递柜|教学楼|图书馆)[^\s，。；;]{0,14})""",
        )
    }
}
