package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.ProactivePhoneOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProactiveReconRunnerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_800_000_000_000L

    private fun store(enabled: Boolean = true): ProactiveStore =
        ProactiveStore(File(temp.root, "proactive-${System.nanoTime()}.json")).also { store ->
            store.updateReconConfig { it.copy(enabled = enabled) }
        }

    private fun chaoxingProposal(
        id: String = "p-chaoxing",
        title: String = "学习通",
        context: String = "发布了新作业\n点击查看详情",
        sourceApp: String = ProactiveSignalPolicy.CHAOXING_PACKAGE,
    ): ProactiveProposal = ProactiveProposal(
        id = id,
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通",
        title = title,
        summary = "学习通发来一条通知：「$title」",
        recommendedPrompt = "帮我看看学习通这条通知",
        situation = "学习通发来一条通知：「$title」",
        assistantPitch = "我可以帮你打开学习通 看清具体要求。",
        contextSummary = context,
        sourceApp = sourceApp,
        conversationKey = "$sourceApp|$title",
    )

    private fun runner(
        store: ProactiveStore,
        secondaryReady: Boolean = true,
        battery: Int? = 80,
        quiet: Boolean = false,
        posted: MutableList<ProactiveProposal> = mutableListOf(),
        execute: suspend (String, (Int, String) -> Unit) -> ProactivePhoneOutcome =
            { _, _ -> ProactivePhoneOutcome.Failed("should not be called") },
    ): ProactiveReconRunner = ProactiveReconRunner(
        store = store,
        postNotification = { posted += it },
        secondaryReady = { secondaryReady },
        batteryPercent = { battery },
        quietNow = { quiet },
        execute = execute,
        clock = { now },
    )

    @Test
    fun skipsWhenMasterSwitchIsOff() = runBlocking {
        val store = store(enabled = false)
        var executed = 0
        val decision = runner(store, execute = { _, _ -> executed++; ProactivePhoneOutcome.Done("x") })
            .consider(chaoxingProposal(), now)
        assertEquals(ReconDecision.Skip(ReconSkipReason.DISABLED), decision)
        assertEquals(0, executed)
    }

    @Test
    fun skipsWhenSecondaryDisplayIsNotReady() = runBlocking {
        val store = store()
        val decision = runner(store, secondaryReady = false).consider(chaoxingProposal(), now)
        assertEquals(ReconDecision.Skip(ReconSkipReason.SECONDARY_NOT_READY), decision)
    }

    @Test
    fun skipsDuringQuietHours() = runBlocking {
        val store = store()
        val decision = runner(store, quiet = true).consider(chaoxingProposal(), now)
        assertEquals(ReconDecision.Skip(ReconSkipReason.QUIET_HOURS), decision)
    }

    @Test
    fun skipsWhenBatteryIsBelowTwentyPercent() = runBlocking {
        val store = store()
        val decision = runner(store, battery = 19).consider(chaoxingProposal(), now)
        assertEquals(ReconDecision.Skip(ReconSkipReason.LOW_BATTERY), decision)
        // Unknown battery level is not treated as low.
        val unknown = runner(store, battery = null).decide(chaoxingProposal(), now)
        assertTrue(unknown is ReconDecision.Trigger)
    }

    @Test
    fun skipsWithinThirtyMinuteCooldown() = runBlocking {
        val store = store()
        val posted = mutableListOf<ProactiveProposal>()
        var calls = 0
        val r = runner(
            store,
            posted = posted,
            execute = { _, onStep ->
                calls++
                for (i in 1..8) onStep(i, "step $i")
                ProactivePhoneOutcome.Done("《高等数学》第三章作业，截止 12月25日 23:59。")
            },
        )
        val first = r.consider(chaoxingProposal(id = "p-first"), now)
        assertTrue(first is ReconDecision.Trigger)
        assertEquals(1, calls)

        // Another incomplete 学习通 notification 10 minutes later hits the per-app cooldown.
        val second = r.consider(chaoxingProposal(id = "p-second", title = "学习通"), now + 10 * 60 * 1000L)
        assertEquals(ReconDecision.Skip(ReconSkipReason.COOLDOWN), second)
        assertEquals(1, calls)

        // After 30 minutes the cooldown has expired.
        val third = r.consider(chaoxingProposal(id = "p-third", title = "学习通"), now + 31 * 60 * 1000L)
        assertTrue(third is ReconDecision.Trigger)
        assertEquals(2, calls)
    }

    @Test
    fun skipsWechatAndQqByDefault() = runBlocking {
        val store = store()
        val defaultApps = store.state.value.recon.reconApps
        assertEquals(setOf(ProactiveSignalPolicy.CHAOXING_PACKAGE), defaultApps)
        assertFalse("com.tencent.mm" in defaultApps)
        assertFalse("com.tencent.mobileqq" in defaultApps)
        assertFalse("com.alibaba.android.rimet" in defaultApps)

        val wechat = runner(store).consider(
            chaoxingProposal(id = "p-wechat", sourceApp = "com.tencent.mm", context = "张三：作业明天交\n点击查看详情"),
            now,
        )
        assertEquals(ReconDecision.Skip(ReconSkipReason.NOT_WHITELISTED), wechat)
        val qq = runner(store).consider(
            chaoxingProposal(id = "p-qq", sourceApp = "com.tencent.mobileqq", context = "点击查看详情"),
            now,
        )
        assertEquals(ReconDecision.Skip(ReconSkipReason.NOT_WHITELISTED), qq)
    }

    @Test
    fun skipsNotificationsThatAreAlreadyComplete() = runBlocking {
        val store = store()
        // Explicit deadline -> complete.
        val withDeadline = runner(store).decide(
            chaoxingProposal(
                id = "p-complete-1",
                title = "作业提醒",
                context = "《高等数学》第三章作业，截止 2027年3月10日 23:59 前提交。",
            ),
            now,
        )
        assertEquals(ReconDecision.Skip(ReconSkipReason.NOTIFICATION_COMPLETE), withDeadline)

        // Long self-contained body without a deadline -> complete too.
        val withBody = runner(store).decide(
            chaoxingProposal(
                id = "p-complete-2",
                title = "班会通知",
                context = "老师通知：本周五班会改到综合楼 302 教室，请大家带好学生证和笔记本准时参加，不要迟到。",
            ),
            now,
        )
        assertEquals(ReconDecision.Skip(ReconSkipReason.NOTIFICATION_COMPLETE), withBody)

        // "发布了新作业 / 点击查看详情" is incomplete.
        val incomplete = runner(store).decide(chaoxingProposal(id = "p-incomplete"), now)
        assertTrue(incomplete is ReconDecision.Trigger)
    }

    @Test
    fun triggersEightStepReadOnlyReconForIncompleteChaoxingNotification() = runBlocking {
        val store = store()
        val posted = mutableListOf<ProactiveProposal>()
        var executedGoal = ""
        var executeCalls = 0
        val proposal = chaoxingProposal(id = "p-recon")
        store.addProposal(proposal)

        val r = runner(
            store,
            posted = posted,
            execute = { goal, onStep ->
                executedGoal = goal
                executeCalls++
                for (i in 1..8) onStep(i, "第 $i 步")
                ProactivePhoneOutcome.Done("《高等数学》第三章作业，截止 2027年3月10日 23:59，共 5 题。")
            },
        )
        val decision = r.consider(proposal, now)
        assertTrue(decision is ReconDecision.Trigger)
        val trigger = decision as ReconDecision.Trigger
        assertEquals(8, trigger.maxSteps)
        assertEquals("学习通", trigger.appLabel)
        assertEquals(1, executeCalls)
        assertTrue(executedGoal.contains("只读"))
        assertTrue(executedGoal.contains("学习通"))
        assertTrue(executedGoal.contains("最多 8 步"))
        assertTrue(executedGoal.contains("严禁输入文字、发送消息、提交、付款、删除"))

        val updated = store.state.value.proposals.first { it.id == "p-recon" }
        assertEquals(8, updated.reconSteps)
        assertTrue(updated.reconSummary.contains("高等数学"))
        assertTrue(updated.mayHaveClearedOriginUnread)
        assertEquals(ProposalStatus.PENDING, updated.status)

        // High-priority system notification is re-posted with the updated card, bubble stays unread.
        assertEquals(1, posted.size)
        val notified = posted.single()
        assertEquals("p-recon", notified.id)
        assertEquals(8, notified.reconSteps)
        assertTrue(notified.mayHaveClearedOriginUnread)
        val bubble = store.state.value.chatMessages.first { it.proposalId == "p-recon" }
        assertEquals(8, bubble.reconSteps)
        assertFalse(bubble.read)

        // Re-considering the same proposal is a no-op.
        val again = r.consider(updated, now + 1)
        assertEquals(ReconDecision.Skip(ReconSkipReason.ALREADY_DONE), again)
        assertEquals(1, executeCalls)
    }

    @Test
    fun failedReconDoesNotStampOriginUnreadWarning() = runBlocking {
        val store = store()
        val posted = mutableListOf<ProactiveProposal>()
        val proposal = chaoxingProposal(id = "p-fail")
        store.addProposal(proposal)
        val r = runner(
            store,
            posted = posted,
            execute = { _, _ -> ProactivePhoneOutcome.Failed("副屏未连接") },
        )
        val decision = r.consider(proposal, now)
        assertTrue(decision is ReconDecision.Trigger)
        val stored = store.state.value.proposals.first { it.id == "p-fail" }
        assertEquals(0, stored.reconSteps)
        assertFalse(stored.mayHaveClearedOriginUnread)
        assertTrue(posted.isEmpty())
    }

    @Test
    fun whitelistCanEnableWechatExplicitly() = runBlocking {
        val store = store()
        store.updateReconConfig { it.copy(reconApps = it.reconApps + "com.tencent.mm") }
        val decision = runner(store).decide(
            chaoxingProposal(id = "p-wechat-on", sourceApp = "com.tencent.mm", context = "点击查看详情"),
            now,
        )
        assertTrue(decision is ReconDecision.Trigger)
    }

    @Test
    fun reconConfigAndReviewBadgesSurviveStoreReload() {
        val file = File(temp.root, "proactive-reload.json")
        val store = ProactiveStore(file)
        store.updateReconConfig {
            it.copy(
                enabled = true,
                smsEnabled = true,
                webSources = listOf(
                    "https://jwc.example.edu.cn/notice",
                    "http://127.0.0.1/admin",
                    "https://jwc.example.edu.cn/notice",
                    "https://a.example.com/1", "https://b.example.com/2",
                    "https://c.example.com/3", "https://d.example.com/4", "https://e.example.com/5",
                ),
                reconApps = setOf("com.chaoxing.mobile", "com.tencent.mm", "not a package"),
            )
        }
        store.addProposal(
            chaoxingProposal(id = "p-badge").copy(
                reconSteps = 8,
                reconSummary = "已补全作业详情",
                mayHaveClearedOriginUnread = true,
                directSource = "web",
            ),
        )

        val reloaded = ProactiveStore(file).state.value
        val config = reloaded.recon
        assertTrue(config.enabled)
        assertTrue(config.smsEnabled)
        assertTrue(config.webLookupEnabled)
        assertEquals(5, config.webSources.size)
        assertTrue("http://127.0.0.1/admin" !in config.webSources)
        assertEquals("https://jwc.example.edu.cn/notice", config.webSources.first())
        assertEquals(setOf("com.chaoxing.mobile", "com.tencent.mm"), config.reconApps)

        val proposal = reloaded.proposals.first { it.id == "p-badge" }
        assertEquals(8, proposal.reconSteps)
        assertEquals("已补全作业详情", proposal.reconSummary)
        assertTrue(proposal.mayHaveClearedOriginUnread)
        assertEquals("web", proposal.directSource)
        val bubble = reloaded.chatMessages.first { it.proposalId == "p-badge" }
        assertEquals(8, bubble.reconSteps)
        assertEquals("已补全作业详情", bubble.reconSummary)
        assertTrue(bubble.mayHaveClearedOriginUnread)
        assertEquals("web", bubble.directSource)
    }
}
