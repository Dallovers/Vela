package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.AutonomyLevel
import com.dallovers.phoneagent.proactive.ProactiveProposal
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

class SignalToProposalEngineTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun at(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear()
        set(Calendar.YEAR, 2026)
        set(Calendar.MONTH, Calendar.DECEMBER)
        set(Calendar.DAY_OF_MONTH, 20)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
    }.timeInMillis

    private fun homeworkSignal(content: String = "请于10月24日18:00前提交第3章习题") = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = "学习通",
        title = "高等数学作业提醒",
        content = content,
        dedupKey = "homework-001",
    )

    private fun profile() = OwnerMemoryProfile(
        courses = listOf("高等数学", "数据结构"),
        quietHours = "23:00 - 07:30",
    )

    private fun index() = StaticAttachmentIndex(
        listOf(
            IndexedAttachment("高等数学第3章课件.pdf", "第三章 极限与连续"),
            IndexedAttachment("数据结构复习.pptx", "树与二叉树"),
        ),
    )

    @Test
    fun homeworkSignalProducesStructuredProposalWithRelatedCourseware() {
        val store = ProactiveStore(File(temp.root, "proactive.json"))
        val engine = SignalToProposalEngine(
            attachmentMatcher = AttachmentMatcher(index()),
            store = store,
        )
        val proposal = engine.proposeAndStore(homeworkSignal(), profile(), RuntimeContext(nowMillis = at(10)))

        assertNotNull(proposal)
        assertTrue(proposal!!.title.contains("高等数学"))
        assertTrue(proposal.summary.contains("10月24日"))
        assertTrue(proposal.recommendedPrompt.contains("核对"))
        assertTrue(proposal.relatedAttachmentHint.contains("高等数学第3章课件.pdf"))
        assertEquals(AutonomyLevel.L2_PROPOSE, proposal.level)
        assertEquals(SignalSource.NOTIFICATION, proposal.source)
        assertEquals(1, store.state.value.pendingProposals.size)
    }

    @Test
    fun duplicateSignalIsSuppressedInsteadOfFloodingTheHub() {
        val store = ProactiveStore(File(temp.root, "proactive2.json"))
        val engine = SignalToProposalEngine(store = store)
        val runtime = RuntimeContext(nowMillis = at(10))
        assertNotNull(engine.proposeAndStore(homeworkSignal(), profile(), runtime))
        assertNull(engine.proposeAndStore(homeworkSignal("同一条通知重复弹出"), profile(), runtime))
        assertEquals(1, store.state.value.proposals.size)
    }

    @Test
    fun quietTimeDowngradesNonUrgentProposalButNotUrgentOne() {
        val engine = SignalToProposalEngine()
        val quiet = RuntimeContext(nowMillis = at(23, 30))
        val silent = engine.propose(homeworkSignal(), profile(), quiet)
        assertEquals(AutonomyLevel.L1_SILENT, silent.level)
        assertTrue(silent.summary.contains("静默归档"))

        val urgent = engine.propose(homeworkSignal("今天 23:59 前必须提交"), profile(), quiet)
        assertEquals(AutonomyLevel.L2_PROPOSE, urgent.level)
    }

    @Test
    fun deduperIgnoresStaleProposalsOutsideWindow() {
        val now = at(10)
        val deduper = ProposalDeduper(windowMillis = 10 * 60 * 1000L)
        val signal = homeworkSignal()
        fun past(title: String, createdAt: Long) = ProactiveProposal(
            source = SignalSource.NOTIFICATION,
            sourceLabel = "学习通",
            title = title,
            summary = title,
            recommendedPrompt = "整理作业要求",
            createdAt = createdAt,
        )
        assertTrue(deduper.isDuplicate(signal, listOf(past("高等数学作业提醒", now - 60_000L)), now))
        assertFalse(deduper.isDuplicate(signal, listOf(past("高等数学作业提醒", now - 60 * 60_000L)), now))
        assertFalse(deduper.isDuplicate(signal, listOf(past("数据结构实验通知", now - 60_000L)), now))
    }

    @Test
    fun noAttachmentFoundLeavesHintEmpty() {
        val engine = SignalToProposalEngine(attachmentMatcher = AttachmentMatcher(EmptyAttachmentIndex))
        val proposal = engine.propose(homeworkSignal(), profile(), RuntimeContext(nowMillis = at(10)))
        assertTrue(proposal.relatedAttachmentHint.isEmpty())
    }

    @Test
    fun matchesCoursewareFromSignalContentWhenTitleIsGeneric() {
        val engine = SignalToProposalEngine(
            attachmentMatcher = AttachmentMatcher(
                StaticAttachmentIndex(
                    listOf(
                        IndexedAttachment("高等数学-第3章中值定理.txt", "微分中值定理讲义"),
                        IndexedAttachment("数据结构复习.pptx", "树与二叉树"),
                    ),
                ),
            ),
        )
        val signal = ProactiveSignal(
            source = SignalSource.SCREENSHOT,
            sourceApp = "截屏识别",
            title = "学习通课程公告",
            content = "高等数学中值定理作业通知，请于 12月28日 23:00 前提交第3章练习题",
            dedupKey = "screenshot-generic-title",
        )
        val proposal = engine.propose(signal, OwnerMemoryProfile(), RuntimeContext(nowMillis = at(10)))
        assertTrue(proposal.relatedAttachmentHint.contains("高等数学-第3章中值定理.txt"))
        assertFalse(proposal.relatedAttachmentHint.contains("数据结构复习.pptx"))
    }
}
