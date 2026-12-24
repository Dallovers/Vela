package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PassiveMemoryObserverTest {
    private val profile = OwnerMemoryProfile(courses = emptyList())

    private fun sig(app: String, title: String, content: String = "") = ProactiveSignal(
        source = SignalSource.NOTIFICATION, sourceApp = app, title = title, content = content, dedupKey = "$app$title",
    )

    @Test
    fun infersCourseFromTwoUploadedCourseware() {
        val result = PassiveMemoryObserver().observe(
            uploadedFileNames = listOf("高等数学-第3章.pdf", "高等数学-习题集.pdf"),
            recentSignals = emptyList(), calendarTitles = emptyList(), currentProfile = profile,
        )
        val math = result.first { it.proposedValue == "高等数学" }
        assertTrue(math.autoApplySafe)
        assertTrue(math.confidence >= 0.7f)
        assertTrue(math.reason.contains("课件"))
    }

    @Test
    fun singleUploadDoesNotInferCourse() {
        val result = PassiveMemoryObserver().observe(
            uploadedFileNames = listOf("高等数学-第3章.pdf"),
            recentSignals = emptyList(), calendarTitles = emptyList(), currentProfile = profile,
        )
        assertTrue(result.none { it.proposedValue == "高等数学" })
    }

    @Test
    fun frequentNotificationsInferTopic() {
        val signals = (1..3).map { sig("学习通", "数据结构作业第${it}次") }
        val result = PassiveMemoryObserver().observe(emptyList(), signals, emptyList(), profile)
        assertTrue(result.any { it.proposedValue == "数据结构" })
    }

    @Test
    fun calendarTitlesInferCourse() {
        val result = PassiveMemoryObserver().observe(
            emptyList(), emptyList(), listOf("操作系统课", "操作系统实验"), profile,
        )
        val os = result.first { it.proposedValue == "操作系统" }
        assertTrue(os.autoApplySafe)
    }

    @Test
    fun existingCourseIsNotDuplicated() {
        val withCourse = OwnerMemoryProfile(courses = listOf("高等数学"))
        val result = PassiveMemoryObserver().observe(
            listOf("高等数学-第3章.pdf", "高等数学-习题集.pdf"), emptyList(), emptyList(), withCourse,
        )
        assertTrue(result.none { it.proposedValue == "高等数学" })
    }

    @Test
    fun selfOcrNoiseCannotSilentlyPolluteLongTermProfile() {
        val junk = (1..4).map {
            ProactiveSignal(
                source = SignalSource.SCREENSHOT,
                sourceApp = "system:screenshot",
                title = "主动(田意中",
                content = "《数据结构》留意中-第3章 12月12日 23:59 截止",
                dedupKey = "junk-$it",
            )
        }
        val result = PassiveMemoryObserver().observe(emptyList(), junk, emptyList(), profile)
        assertFalse("自身截屏噪声不应写入长期课程画像", result.any { it.proposedValue == "数据结构" })
    }

    @Test
    fun noTracesYieldNoCandidates() {
        val result = PassiveMemoryObserver().observe(emptyList(), emptyList(), emptyList(), profile)
        assertTrue(result.isEmpty())
    }
}
