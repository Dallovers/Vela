package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.proactive.ProactiveSignal

/**
 * A profile inference from passive usage traces, with an explicit risk verdict.
 * autoApplySafe=true items may be written silently by the main line (with a source
 * note so the owner can delete them); false items MUST go through a confirm card.
 */
data class PassiveMemoryCandidate(
    val field: MemoryField,
    val proposedValue: String,
    val reason: String,
    val confidence: Float,
    val autoApplySafe: Boolean,
    val actionText: String = "",
    val appRulePolicy: AppRulePolicy = AppRulePolicy.ASK_BEFORE_ACTION,
)

/**
 * Derives the owner's profile from everyday traces without asking: uploaded
 * courseware names, frequent notification topics, recurring calendar titles.
 * Pure JVM and deterministic — no model, no Android, fully unit-testable.
 */
class PassiveMemoryObserver {
    fun observe(
        uploadedFileNames: List<String>,
        recentSignals: List<ProactiveSignal>,
        calendarTitles: List<String>,
        currentProfile: com.dallovers.phoneagent.memory.OwnerMemoryProfile,
    ): List<PassiveMemoryCandidate> {
        val out = mutableListOf<PassiveMemoryCandidate>()

        // 1. Course inference from uploaded courseware names: repeated subject -> course.
        val courses = mutableMapOf<String, Int>()
        for (name in uploadedFileNames) {
            extractCourseSubject(name)?.let { courses[it] = (courses[it] ?: 0) + 1 }
        }
        courses.forEach { (course, count) ->
            if (course in currentProfile.courses) return@forEach
            if (count >= 2) {
                out += PassiveMemoryCandidate(
                    field = MemoryField.COURSE,
                    proposedValue = course,
                    reason = "根据你上传的 $count 份课件自动记住",
                    confidence = minOf(0.95f, 0.6f + count * 0.1f),
                    autoApplySafe = true,
                )
            }
        }

        // 2. Course/topic inference from frequent notifications (same app + repeated subject).
        val topics = mutableMapOf<String, Int>()
        for (signal in recentSignals) {
            extractCourseSubject(signal.title)?.let { topics[it] = (topics[it] ?: 0) + 1 }
            extractCourseSubject(signal.content)?.let { topics[it] = (topics[it] ?: 0) + 1 }
        }
        topics.forEach { (topic, count) ->
            if (count < FREQUENT_THRESHOLD) return@forEach
            if (topic in currentProfile.courses) return@forEach
            // Notification-derived topics are lower confidence than uploaded files.
            out += PassiveMemoryCandidate(
                field = MemoryField.COURSE,
                proposedValue = topic,
                reason = "根据近期 $count 条相关通知自动记住",
                confidence = minOf(0.85f, 0.5f + count * 0.08f),
                autoApplySafe = count >= FREQUENT_THRESHOLD,
            )
        }

        // 3. Recurring calendar titles -> course/habit (low risk, high confidence).
        calendarTitles
            .mapNotNull { extractCourseSubject(it) }
            .distinct()
            .filterNot { it in currentProfile.courses }
            .forEach { subject ->
                out += PassiveMemoryCandidate(
                    field = MemoryField.COURSE,
                    proposedValue = subject,
                    reason = "根据你日历里重复出现的日程自动记住",
                    confidence = 0.8f,
                    autoApplySafe = true,
                )
            }

        return out.distinctBy { "${it.field.name}|${it.proposedValue}" }
    }

    /** Extract a likely course subject like "高等数学" / "机器学习" from a file name or text. */
    private fun extractCourseSubject(text: String): String? {
        for (subject in KNOWN_COURSES) {
            if (text.contains(subject, ignoreCase = true)) return subject
        }
        // Generic pattern: "《X》" or "X-第N章" where X is 2-8 CJK chars.
        BOOK_TITLE.find(text)?.let { return it.groupValues[1].take(12) }
        return null
    }

    private companion object {
        const val FREQUENT_THRESHOLD = 3
        val KNOWN_COURSES = listOf(
            "高等数学", "线性代数", "概率论", "数据结构", "操作系统", "计算机网络",
            "机器学习", "深度学习", "编译原理", "大学英语", "有机化学", "大学物理",
            "攀登杯", "数学分析",
        )
        val BOOK_TITLE = Regex("""[《【]?([\u4e00-\u9fa5]{2,8})(?:第\s*\d+\s*章|[-–—_])""")
    }
}
