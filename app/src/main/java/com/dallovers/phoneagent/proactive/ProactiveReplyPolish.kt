package com.dallovers.phoneagent.proactive

/**
 * Deterministic guardrail for proactive chat replies.
 *
 * The chat prompt already asks the model to merge messages from the same sender/thread into
 * one natural summary, but a model can still slip back into a per-message timeline such as:
 *
 *     从通知记录里只能看到两条，都是贺曹平发的：
 *     • 11:10「有没有什么论文去AI化的软件」
 *     • 11:22 一个动画表情
 *
 * When that happens (two or more consecutive time-prefixed bullets, and either at least one is
 * quoted or the lead-in sentence talks about messages/notifications), [polish] folds them into
 * a single sentence so the owner never gets a line-by-line recap. Independent bullet points
 * (advice, agendas, checklists) are left untouched.
 */
object ProactiveReplyPolish {
    /** "• 11:10「...」" / "- 下午2:30 内容" / "· 09:00 内容". */
    private val TIMELINE_BULLET = Regex(
        """^\s*[•·\-*]\s*((?:上午|下午|晚上|凌晨|早上|中午)?\s*\d{1,2}[:：]\d{2})\s*(.*?)\s*$""",
    )

    /** Words that reveal the bullet list is about received messages rather than an agenda. */
    private val MESSAGE_CONTEXT = Regex("消息|通知|未读|聊天|记录|微信|QQ|短信|发来|发了|发的")

    private val LEAD_IN_ENDINGS = charArrayOf('：', ':', '，', ',', '；', ';', '—', '-', '、')

    private val QUOTE_PAIRS = listOf(
        '「' to '」',
        '『' to '』',
        '“' to '”',
        '‘' to '’',
        '"' to '"',
        '\'' to '\'',
    )

    private data class Bullet(val content: String, val quoted: Boolean)

    /** Returns [text] with any per-message timeline bullets folded into one sentence. */
    fun polish(text: String): String {
        if (text.isBlank() || !text.contains('\n')) return text
        val lineEnding = if ("\r\n" in text) "\r\n" else "\n"
        val lines = text.split(Regex("\r?\n"))
        val out = ArrayList<String>(lines.size)
        var i = 0
        while (i < lines.size) {
            if (parseBullet(lines[i]) == null) {
                out += lines[i]
                i++
                continue
            }
            val group = ArrayList<Bullet>()
            var j = i
            while (j < lines.size) {
                val bullet = parseBullet(lines[j])
                if (bullet != null) {
                    group += bullet
                    j++
                } else if (lines[j].isBlank() && j + 1 < lines.size && parseBullet(lines[j + 1]) != null) {
                    j++
                } else {
                    break
                }
            }
            val parts = group.filter { it.content.isNotBlank() }
            val leadInIndex = out.indexOfLast { it.isNotBlank() }
            val leadIn = if (leadInIndex >= 0) out[leadInIndex] else ""
            val mergeable = parts.size >= 2 &&
                (parts.any { it.quoted } || MESSAGE_CONTEXT.containsMatchIn(leadIn))
            if (!mergeable) {
                for (k in i until j) out += lines[k]
            } else {
                val merged = parts.joinToString("；") { it.content } + "。"
                if (leadInIndex >= 0 && leadInEndsWithLeadIn(out[leadInIndex])) {
                    out[leadInIndex] = out[leadInIndex].trimEnd() + merged
                    while (out.size > leadInIndex + 1) out.removeAt(out.size - 1)
                } else {
                    out += merged
                }
            }
            i = j
        }
        return out.joinToString(lineEnding)
    }

    private fun leadInEndsWithLeadIn(line: String): Boolean {
        val trimmed = line.trimEnd()
        return trimmed.isNotEmpty() && trimmed.last() in LEAD_IN_ENDINGS
    }

    private fun parseBullet(line: String): Bullet? {
        val match = TIMELINE_BULLET.matchEntire(line) ?: return null
        val raw = match.groupValues[2].trim()
        if (raw.isEmpty()) return null
        val (stripped, quoted) = stripWrappingQuotes(raw)
        val content = stripped.trim().trimEnd('。', '，', ',', '；', ';', '.', '!', '！').trim()
        if (content.isEmpty()) return null
        return Bullet(content = content, quoted = quoted)
    }

    /** Removes one matching pair of wrapping quotes ("「…」" or "“…”"), tolerating a trailing "。". */
    private fun stripWrappingQuotes(text: String): Pair<String, Boolean> {
        val cleaned = text.trimEnd('。', '.', '，', ',', '；', ';', '!', '！').trim()
        QUOTE_PAIRS.forEach { (open, close) ->
            if (cleaned.length >= 2 && cleaned.first() == open && cleaned.last() == close) {
                return cleaned.substring(1, cleaned.length - 1).trim() to true
            }
        }
        return cleaned to false
    }
}
