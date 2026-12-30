package com.dallovers.phoneagent.proactive

/**
 * One folded chat line read from a MessagingStyle notification (`EXTRA_MESSAGES`).
 * The Android listener converts bundles into these plain values so the folding rules stay
 * pure JVM and unit-testable.
 */
data class NotificationMessageLine(
    val sender: String,
    val text: String,
    val timestamp: Long = 0L,
)

/**
 * Deep notification text composition (Member B v5, task 1).
 *
 * Besides the classic `EXTRA_TEXT` / `EXTRA_BIG_TEXT` / `EXTRA_SUB_TEXT` / `EXTRA_TEXT_LINES`
 * fields, group chats (WeChat / QQ) fold their messages into `Notification.EXTRA_MESSAGES`
 * (`MessagingStyle`). Without reading those bundles a notification only shows the newest line.
 * This composer merges every folded message as `sender：text` while dropping duplicates from the
 * flat extras, so the whole conversation is captured without opening the app (zero unread clearing).
 */
object NotificationDigest {
    const val MAX_CHARS = 4000

    fun composeBody(
        text: String = "",
        bigText: String = "",
        subText: String = "",
        textLines: List<String> = emptyList(),
        messages: List<NotificationMessageLine> = emptyList(),
    ): String {
        val lines = ArrayList<String>()
        val messageTexts = HashSet<String>()
        messages.forEach { line ->
            val body = line.text.trim()
            if (body.isEmpty()) return@forEach
            messageTexts += body
            val sender = line.sender.trim()
            val rendered = if (sender.isEmpty()) body else "$sender：$body"
            if (lines.none { it == rendered }) lines += rendered
        }
        // Flat extras still add context (e.g. "3 条新消息"), but never repeat a folded line.
        listOf(text, bigText, subText).forEach { raw ->
            val clean = raw.trim()
            if (clean.isEmpty()) return@forEach
            if (clean in messageTexts) return@forEach
            if (lines.any { it == clean || it.endsWith("：$clean") }) return@forEach
            lines += clean
        }
        textLines.forEach { raw ->
            val clean = raw.trim()
            if (clean.isEmpty()) return@forEach
            if (clean in messageTexts) return@forEach
            if (lines.any { it == clean || it.endsWith("：$clean") }) return@forEach
            lines += clean
        }
        return lines.joinToString("\n").take(MAX_CHARS)
    }
}
