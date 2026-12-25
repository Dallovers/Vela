package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProposalStatus
import com.dallovers.phoneagent.proactive.SignalSource
import java.util.Calendar
import java.util.Locale

/** Which daily rhythm message to compose. */
enum class DigestKind { MORNING, EVENING }

/** Everything the daily digest needs in one snapshot; pure JVM, no Android deps. */
data class DailyDigestContext(
    val todayEvents: List<CalendarSlot> = emptyList(),
    val tomorrowEvents: List<CalendarSlot> = emptyList(),
    val signals: List<ProactiveSignal> = emptyList(),
    val attachments: List<IndexedAttachment> = emptyList(),
    val profile: OwnerMemoryProfile,
    val shortTermMemories: List<ShortTermMemoryItem> = emptyList(),
    val completedTitles: List<String> = emptyList(),
    val pendingTitles: List<String> = emptyList(),
    val nowMillis: Long = System.currentTimeMillis(),
)

/**
 * Morning plan & evening wrap-up in one clean entry point.
 *
 * Deterministic rules decide what deserves to be mentioned; an optional
 * [LlmTextClient] only rewrites the wording. Any timeout, blank output, bad
 * length or stiff official phrasing falls back to the deterministic text.
 * Nothing is fabricated when the owner's day is actually light.
 */
class DailyOwnerDigestEngine(
    private val textClient: LlmTextClient? = null,
    private val timeoutMs: Long = 5_000L,
) {
    /** Single entry point for timed patrols or a demo button. */
    fun buildDigest(kind: DigestKind, context: DailyDigestContext): ProactiveProposal? {
        val text = when (kind) {
            DigestKind.MORNING -> generateMorningPlan(context)
            DigestKind.EVENING -> generateEveningWrapUp(context)
        } ?: return null
        return ProactiveProposal(
            source = SignalSource.MANUAL,
            sourceLabel = "Vela 每日节奏",
            title = if (kind == DigestKind.MORNING) "早安规划" else "晚安收尾",
            summary = text,
            recommendedPrompt = text,
            level = AutonomyLevel.L2_PROPOSE,
            status = ProposalStatus.PENDING,
            createdAt = context.nowMillis,
            situation = if (kind == DigestKind.MORNING) "早安规划" else "晚安收尾",
            assistantPitch = text,
        )
    }

    fun generateMorningPlan(context: DailyDigestContext): String? {
        val tasks = priorityTasks(context)
        if (tasks.isEmpty()) {
            return polish(
                "今天日程比较轻松，暂时没有快截止的事项，按自己的节奏来就好。",
                context,
            )
        }
        val slots = FreeSlotFinder.find(
            events = context.todayEvents,
            baseMillis = context.nowMillis,
            dayOffsets = 0..0,
            maxSlots = 2,
            includeDayName = false,
        )
        val lines = mutableListOf<String>()
        tasks.forEachIndexed { index, task ->
            val slot = slots.getOrNull(index)
            val slotPart = if (slot != null) "，建议放进 **${slot.label}**" else ""
            val attachmentPart = if (task.attachmentName.isNotBlank()) {
                "，手边有《${task.attachmentName}》"
            } else ""
            val line = if (index == 0) {
                "· **${task.title}**$slotPart$attachmentPart"
            } else {
                "· ${task.title}$slotPart$attachmentPart"
            }
            lines += shortenLine(line, 96)
        }
        val fallback = listOf("早安，今天有 ${tasks.size} 件想先提醒你：") + lines
            .take(2)
        return polish(clamp(fallback), context)
    }

    fun generateEveningWrapUp(context: DailyDigestContext): String? {
        val done = context.completedTitles.map { it.trim() }.toSet()
        val pending = buildList {
            addAll(context.pendingTitles.map { it.trim() }.filter { it.isNotBlank() && it !in done })
            priorityTasks(context).forEach { task ->
                val alreadyDone = done.any {
                    it == task.title || it.contains(task.title.take(6)) || task.title.contains(it.take(6))
                }
                if (!alreadyDone && none { it.contains(task.title.take(6)) || task.title.contains(it.take(6)) }) {
                    add(task.title)
                }
            }
        }.take(2)
        val firstTomorrow = context.tomorrowEvents.minByOrNull { it.startMillis }

        val fallback = buildString {
            if (pending.isNotEmpty()) {
                append("今晚还剩 **").append(pending.joinToString("、")).append("** 没收尾")
            } else {
                append("今晚的事都收尾好了")
            }
            if (firstTomorrow != null) {
                append("，明天最早一件事是 **")
                    .append(formatClock(firstTomorrow.startMillis))
                    .append("《").append(firstTomorrow.title).append("》**，建议早点休息")
            } else if (pending.isEmpty()) {
                append("，早点休息，晚安")
            } else {
                append("，忙完就早点休息")
            }
            append("。")
        }
        return polish(clamp(listOf(fallback)), context)
    }

    private fun priorityTasks(ctx: DailyDigestContext): List<DigestTask> {
        val vocabulary = ctx.profile.courses +
            ctx.shortTermMemories.mapNotNull { it.topic.takeIf(String::isNotBlank) }
        val fused = CrossSourceSignalFusion.mergeDuplicates(ctx.signals, ctx.nowMillis, vocabulary)
        val memoryLines = ctx.shortTermMemories.filter { !it.isExpired(ctx.nowMillis) }.map { it.content }
        val out = mutableListOf<DigestTask>()
        for (item in fused) {
            val signal = item.primary
            val text = signal.title + " " + signal.content
            val deadline = DEADLINE_WORDS.any { text.contains(it, ignoreCase = true) }
            val nearMemory = memoryLines.any { text.contains(it.take(6)) || it.contains(signal.title.take(6)) }
            if (!deadline && !nearMemory) continue
            val score = when {
                listOf("今天", "今晚", "立即", "马上").any { text.contains(it) } -> 3
                listOf("明天", "截止", "前交", "回执", "到期", "发车", "航班").any { text.contains(it) } -> 2
                else -> 1
            }
            val attachment = ctx.attachments.firstOrNull { a ->
                val core = a.name.substringBefore('.')
                    .split('-', '–', '—', '_', ' ', '（', '(', '第')
                    .firstOrNull { part -> part.length >= 2 && part.any { c -> c in '\u4e00'..'\u9fff' } }
                    .orEmpty()
                core.isNotBlank() && text.contains(core)
            }?.name.orEmpty()
            val title = cleanTitle(signal.title).let { base ->
                if (item.isMultiSource) "$base（${item.sourceSummary()}）".take(26) else base
            }
            out += DigestTask(title, score, attachment)
        }
        memoryLines.forEach { content ->
            if (out.any { it.title.contains(content.take(6)) || content.contains(it.title.take(6)) }) return@forEach
            val score = if (listOf("今天", "今晚", "明天").any { content.contains(it) }) 2 else 1
            out += DigestTask(content.take(28), score, "")
        }
        return out.distinctBy { it.title }.sortedByDescending { it.score }.take(2)
    }

    private fun polish(fallback: String, context: DailyDigestContext): String {
        if (textClient == null) return fallback
        val raw = try {
            textClient.complete(
                "把下面这段提醒改得更像朋友随口说的（不超过120字、最多3行、保留 **重点** 标记、不新增事实、不要用性质/起因/背景/结论这类词）：\n$fallback",
                timeoutMs,
            )
        } catch (t: Throwable) {
            return fallback
        }
        if (raw.isNullOrBlank()) return fallback
        val candidate = clamp(listOf(raw.trim()))
        if (candidate.contains(Regex("""(性质|起因|背景|结论)："""))) return fallback
        return candidate
    }

    private fun clamp(lines: List<String>): String =
        lines.take(3).joinToString("\n").take(120).let { ensureBalancedBold(it) }

    private fun shortenLine(line: String, maxChars: Int): String =
        ensureBalancedBold(line.take(maxChars))

    private fun ensureBalancedBold(text: String): String {
        var result = text
        if (result.count { it == '*' } % 2 != 0) result = result.dropLastWhile { it == '*' }
        return result.trimEnd()
    }

    private fun cleanTitle(raw: String): String = raw.trim()
        .replace(Regex("""^(?:【[^】]{1,16}】|\[[^\]]{1,16}\])"""), "")
        .removeSuffix("提醒")
        .removeSuffix("通知")
        .take(26)
        .ifBlank { "待办事项" }

    private fun formatClock(millis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        return "%02d:%02d".format(Locale.getDefault(), cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }

    private data class DigestTask(val title: String, val score: Int, val attachmentName: String)

    private companion object {
        val DEADLINE_WORDS = listOf(
            "截止", "提交", "考试", "测验", "比赛", "ddl", "前交", "报名", "作业", "今天", "今晚",
            "取件", "快递", "到期", "续费", "发车", "航班", "车票", "检票", "报到", "回执",
            "导师", "教务", "面试", "会议", "待取",
        )
    }
}
