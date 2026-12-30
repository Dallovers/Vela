package com.dallovers.phoneagent.ui.proactive

import com.dallovers.phoneagent.proactive.DeadlineParser
import com.dallovers.phoneagent.proactive.ProactiveActions
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.SignalSource
import java.time.Instant
import java.time.ZonedDateTime

/** Colour family of the source chip in the L1 meta row. */
enum class ProactiveSourceTone { WECHAT, QQ, STUDY, SCREENSHOT, CALENDAR, GENERIC }

/** Urgency ladder driving the 3dp left accent bar. Only [URGENT] draws the bar. */
enum class ProactiveUrgency { NONE, SOON, URGENT }

/** Highlighted deadline capsule rendered in the L3 row. */
data class ProactiveDeadlineChip(
    val label: String,
    val atMillis: Long,
    val urgent: Boolean,
)

/**
 * Pure presentation helpers behind the v3 bubble hierarchy (L1 meta, L3 highlight capsules).
 * No Compose imports so every rule can be unit-tested on the JVM.
 */
object ProactiveVisuals {
    private val URGENT_WORDS = Regex(
        "紧急|加急|立刻|马上|速看|尽快|今晚截止|今天截止|今晚就|最后期限|即将截止|别忘|千万别错过|仅剩",
        RegexOption.IGNORE_CASE,
    )

    fun sourceTone(sourceLabel: String, sourceApp: String = "", source: SignalSource? = null): ProactiveSourceTone {
        val label = sourceLabel.lowercase()
        val app = sourceApp.lowercase()
        return when {
            source == SignalSource.CALENDAR -> ProactiveSourceTone.CALENDAR
            source == SignalSource.SCREENSHOT || label.contains("截屏") || label.contains("截图") ->
                ProactiveSourceTone.SCREENSHOT
            source == SignalSource.SCHEDULE || label.contains("日历") || label.contains("巡检") || app.contains("calendar") ->
                ProactiveSourceTone.CALENDAR
            label.contains("微信") || app.contains("com.tencent.mm") || label.contains("wechat") ->
                ProactiveSourceTone.WECHAT
            label.contains("qq") || app.contains("mobileqq") || app.contains("tencent.tim") ->
                ProactiveSourceTone.QQ
            label.contains("学习通") || label.contains("超星") || label.contains("学习") || app.contains("chaoxing") ||
                source == SignalSource.FILE_CHANGE -> ProactiveSourceTone.STUDY
            else -> ProactiveSourceTone.GENERIC
        }
    }

    /**
     * Extracts the matched courseware/file name from an attachment hint like
     * "已关联课件：微积分-第3章.txt"; returns "" for generic capability hints ("可一键写入…").
     */
    fun attachmentName(hint: String): String {
        val clean = hint.trim()
        if (clean.isEmpty()) return ""
        val genericPrefixes = listOf("可一键", "可归档", "可联动", "包含可打开", "静默巡检", "L1 ")
        if (genericPrefixes.any { clean.startsWith(it) }) return ""
        val afterFullWidth = clean.substringAfterLast('：', clean)
        val afterColon = afterFullWidth.substringAfterLast(':', afterFullWidth).trim()
        return (afterColon.ifBlank { clean }).take(48)
    }

    /**
     * Deadline / upcoming capsule: "⏰ 30分钟后开始", "⏰ 12月30日 21:00 截止" ...
     * Calendar-sourced reminders say 开始, everything else says 截止.
     */
    fun deadlineChip(
        linked: ProactiveProposal?,
        messageText: String,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): ProactiveDeadlineChip? {
        val draftMillis = linked?.let { ProactiveActions.calendarDraftFor(it, now)?.startAtMillis }
        val parsedMillis = if (draftMillis == null) {
            val haystack = listOf(
                linked?.title.orEmpty(),
                linked?.summary.orEmpty(),
                linked?.situation.orEmpty(),
                messageText,
            ).joinToString("\n")
            DeadlineParser.find(haystack, now)?.atMillis
        } else null
        val atMillis = draftMillis ?: parsedMillis ?: return null
        val verb = if (linked?.source == SignalSource.CALENDAR) "开始" else "截止"
        val nowMillis = now.toInstant().toEpochMilli()
        val minutes = (atMillis - nowMillis) / 60_000L
        if (minutes < 0) return null
        val label = if (minutes <= 120) {
            val amount = if (minutes < 1) 1 else minutes
            if (amount < 120) "⏰ ${amount}分钟后${verb}" else "⏰ ${amount / 60}小时后${verb}"
        } else {
            val zoned = Instant.ofEpochMilli(atMillis).atZone(now.zone)
            val clock = "%02d:%02d".format(zoned.hour, zoned.minute)
            "⏰ ${zoned.monthValue}月${zoned.dayOfMonth}日 $clock ${verb}"
        }
        return ProactiveDeadlineChip(label = label, atMillis = atMillis, urgent = minutes <= 120)
    }

    /**
     * URGENT inside 12h (or explicit urgent wording on a linked reminder), SOON inside 3 days,
     * NONE otherwise. Plain chat replies without a deadline never become urgent.
     */
    fun urgency(
        linked: ProactiveProposal?,
        messageText: String,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): ProactiveUrgency {
        val haystack = listOf(
            linked?.title.orEmpty(),
            linked?.summary.orEmpty(),
            linked?.situation.orEmpty(),
            linked?.assistantPitch.orEmpty(),
            messageText,
        ).joinToString(" ")
        val urgentWords = URGENT_WORDS.containsMatchIn(haystack)
        val chip = deadlineChip(linked, messageText, now)
        val minutes = chip?.let { (it.atMillis - now.toInstant().toEpochMilli()) / 60_000L }
        return when {
            minutes != null && minutes in 0..720 -> ProactiveUrgency.URGENT
            linked != null && urgentWords -> ProactiveUrgency.URGENT
            minutes != null && minutes in 0..4320 -> ProactiveUrgency.SOON
            else -> ProactiveUrgency.NONE
        }
    }
}
