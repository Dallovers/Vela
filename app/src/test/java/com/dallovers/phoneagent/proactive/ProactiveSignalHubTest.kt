package com.dallovers.phoneagent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProactiveSignalHubTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val t0 = 1_800_000_000_000L

    private fun store(name: String = "proactive.json"): ProactiveStore =
        ProactiveStore(File(temp.root, name))

    private fun enabledNotificationStore(): ProactiveStore = store().also {
        it.toggleRule("rule-chaoxing-notify", true)
    }

    @Test
    fun disabledRuleSuppressesEverything() {
        val store = store()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val outcome = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "《数据结构》作业周四截止", now = t0,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.NO_RULE_ENABLED), outcome)
        assertTrue(store.state.value.proposals.isEmpty())
        assertTrue(store.state.value.signals.isEmpty())
    }

    @Test
    fun whitelistedChaoxingNotificationCreatesProposal() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val outcome = hub.submit(
            SignalSource.NOTIFICATION,
            "com.chaoxing.mobile",
            "作业提醒",
            "《数据结构》实验报告 12月25日 23:59 截止",
            now = t0,
        )
        val accepted = outcome as SignalOutcome.Accepted
        val proposal = accepted.proposal!!
        assertEquals(SignalSource.NOTIFICATION, proposal.source)
        assertEquals("学习通", proposal.sourceLabel)
        assertTrue(proposal.recommendedPrompt.contains("学习通"))
        assertTrue(proposal.situation.isNotBlank())
        assertTrue(proposal.assistantPitch.isNotBlank())
        assertTrue(proposal.conversationSeed.contains("作业提醒"))
        assertEquals("com.chaoxing.mobile", proposal.sourceApp)
        assertTrue(proposal.conversationKey.startsWith("com.chaoxing.mobile|"))
        assertTrue(proposal.suggestedActions.size in 2..3)
        assertTrue(proposal.suggestedActions.any { it.kind == ProposalActionOption.KIND_CALENDAR })
        assertEquals(proposal.assistantPitch, proposal.aiSuggestion)
        assertEquals(proposal.suggestedActions, proposal.suggestedOptions)
        assertEquals(1, store.state.value.pendingProposals.size)
        assertEquals(1, store.state.value.signals.size)
        assertTrue(store.state.value.actionLogs.any { it.outcome == "已生成待确认建议" })
    }

    @Test
    fun quietHoursWindowArchivesNewProposal() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null), quietCheck = { true })
        val outcome = hub.submit(
            SignalSource.NOTIFICATION,
            "com.chaoxing.mobile",
            "作业提醒",
            "《数据结构》实验报告 12月25日 23:59 截止",
            now = t0,
        )
        val accepted = outcome as SignalOutcome.Accepted
        assertEquals(ProactiveCategory.ARCHIVED, accepted.proposal!!.category)
        assertEquals(ProactiveCategory.ARCHIVED, store.state.value.proposals.single().category)
    }

    @Test
    fun anyAppIsAcceptedByDefaultAndOnlySelfOrMutedAppsAreRejected() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val foreign = hub.submit(
            SignalSource.NOTIFICATION, "com.example.chat", "作业", "今晚截止", now = t0, appLabel = "同学",
        ) as SignalOutcome.Accepted
        assertEquals("同学", foreign.proposal!!.sourceLabel)
        val self = hub.submit(
            SignalSource.NOTIFICATION, ProactiveSignalPolicy.SELF_PACKAGE, "作业", "今晚截止", now = t0,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.SELF_NOTIFICATION), self)

        val mutedHub = ProactiveSignalHub(
            store,
            SignalDedupLedger(null),
            mutedApps = { setOf("com.example.chat") },
        )
        val muted = mutedHub.submit(
            SignalSource.NOTIFICATION, "com.example.chat", "作业", "明晚截止", now = t0 + 300_000L,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.MUTED_APP), muted)
    }

    @Test
    fun notificationWithoutKeywordIsRejected() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val outcome = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "今日推荐", "点击查看本周热门课程", now = t0,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.NO_KEYWORD), outcome)
        assertTrue(store.state.value.proposals.isEmpty())
    }

    @Test
    fun identicalNotificationRepeatedNeverCreatesSecondCard() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val first = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第三章作业 12月25日 截止", now = t0,
        )
        assertTrue(first is SignalOutcome.Accepted)
        val second = hub.submit(
            // A re-posted notification with the same content but slightly different whitespace.
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", " 作业提醒 ", "第三章作业  12月25日 截止", now = t0 + 1_000L,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.DUPLICATE), second)
        assertEquals(1, store.state.value.pendingProposals.size)
        assertEquals(1, store.state.value.signals.size)
    }

    @Test
    fun cooldownCollapsesBurstsFromSameAppThenReleases() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null), cooldownMs = 120_000L)
        val first = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第三章作业已发布", now = t0,
        )
        assertTrue(first is SignalOutcome.Accepted)
        // Different content from the same app inside the cooldown window: suppressed.
        val second = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "签到提醒", "现在开始签到，请及时打卡", now = t0 + 30_000L,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.COOLDOWN), second)
        // After the cooldown window a genuinely different notification is accepted.
        val third = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "签到提醒", "现在开始签到，请及时打卡", now = t0 + 150_000L,
        )
        assertTrue(third is SignalOutcome.Accepted)
        assertEquals(2, store.state.value.pendingProposals.size)
    }

    @Test
    fun disablingRuleStopsCaptureImmediately() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        assertTrue(
            hub.submit(SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业", "第一章作业", now = t0) is SignalOutcome.Accepted,
        )
        store.toggleRule("rule-chaoxing-notify", false)
        val afterToggle = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "考试通知", "期末考试安排已发布", now = t0 + 600_000L,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.NO_RULE_ENABLED), afterToggle)
        assertEquals(1, store.state.value.pendingProposals.size)
    }

    @Test
    fun engineHookCanReplaceOrSilenceProposal() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        hub.engine = SignalProposalEngine { signal, _ ->
            ProactiveProposal(
                source = signal.source,
                sourceLabel = "成员C引擎",
                title = "智能决策：${signal.title}",
                summary = signal.content,
                recommendedPrompt = "执行",
                level = AutonomyLevel.L2_PROPOSE,
            )
        }
        val custom = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第三章作业", now = t0,
        ) as SignalOutcome.Accepted
        assertEquals("成员C引擎", custom.proposal!!.sourceLabel)
        assertEquals("智能决策：作业提醒", custom.proposal!!.title)

        hub.engine = SignalProposalEngine { _, _ -> null }
        val silent = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "考试提醒", "期末考试报名开始", now = t0 + 300_000L,
        ) as SignalOutcome.Accepted
        assertNull(silent.proposal)
        assertEquals(1, store.state.value.pendingProposals.size)
        assertEquals(2, store.state.value.signals.size)
    }

    @Test
    fun screenshotSignalRequiresEnabledScreenshotRuleAndClue() {
        val store = store()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val clue = ScreenshotTextClassifier.classify(
            "校园歌手大赛\n报名截止：12月25日 23:59\nhttps://example.com/signup",
            java.time.ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, java.time.ZoneId.of("Asia/Shanghai")),
        )!!
        val off = hub.submit(
            SignalSource.SCREENSHOT,
            ProactiveSignalPolicy.SCREENSHOT_APP,
            clue.title,
            clue.signalContent(),
            now = t0,
            dedupMaterial = clue.dedupKey,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.NO_RULE_ENABLED), off)

        store.toggleRule("rule-screenshot-ddl", true)
        val on = hub.submit(
            SignalSource.SCREENSHOT,
            ProactiveSignalPolicy.SCREENSHOT_APP,
            clue.title,
            clue.signalContent(),
            now = t0,
            dedupMaterial = clue.dedupKey,
            cooldownScope = "screenshot",
            cooldownWindowMs = 2_000L,
        ) as SignalOutcome.Accepted
        assertEquals("截屏识别", on.proposal!!.sourceLabel)
        assertTrue(on.proposal!!.relatedAttachmentHint.contains("日历"))

        // Same screenshot scanned again: deduped even after the short screenshot cooldown.
        val again = hub.submit(
            SignalSource.SCREENSHOT,
            ProactiveSignalPolicy.SCREENSHOT_APP,
            clue.title,
            clue.signalContent(),
            now = t0 + 30_000L,
            dedupMaterial = clue.dedupKey,
            cooldownScope = "screenshot",
            cooldownWindowMs = 2_000L,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.DUPLICATE), again)
    }

    @Test
    fun customAppUsesRealLabelAndMutingStopsCaptureImmediately() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val accepted = hub.submit(
            SignalSource.NOTIFICATION, "com.example.campus", "作业提醒", "第三章作业 12月25日 截止", now = t0,
            appLabel = "校园助手",
        ) as SignalOutcome.Accepted
        assertEquals("校园助手", accepted.signal.sourceLabel)
        assertEquals("校园助手", accepted.proposal!!.sourceLabel)
        assertTrue(accepted.proposal!!.recommendedPrompt.contains("校园助手"))

        // Unknown app without a resolved label never falls back to the raw package name.
        val unnamed = hub.submit(
            SignalSource.NOTIFICATION, "com.example.lab", "作业提醒", "第四章作业 12月28日 截止", now = t0 + 300_000L,
        ) as SignalOutcome.Accepted
        assertEquals("其他应用", unnamed.signal.sourceLabel)
        assertTrue(unnamed.proposal!!.recommendedPrompt.contains("其他应用"))

        // Muting an app (owner-editable muted list) stops capture immediately, built-ins included.
        var muted = setOf("com.example.campus", "com.chaoxing.mobile")
        val mutedHub = ProactiveSignalHub(store, SignalDedupLedger(null), mutedApps = { muted })
        val stopped = mutedHub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第五章作业 12月29日 截止", now = t0 + 600_000L,
        )
        assertEquals(SignalOutcome.Suppressed(SuppressionReason.MUTED_APP), stopped)
        muted = emptySet()
        val resumed = mutedHub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第六章作业 12月30日 截止", now = t0 + 900_000L,
        )
        assertTrue(resumed is SignalOutcome.Accepted)
    }

    @Test
    fun explicitAppLabelOverridesTheKnownLabelMap() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val accepted = hub.submit(
            SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第三章作业 12月25日 截止", now = t0,
            appLabel = "学习通极速版",
        ) as SignalOutcome.Accepted
        assertEquals("学习通极速版", accepted.signal.sourceLabel)
        assertEquals("学习通极速版", accepted.proposal!!.sourceLabel)
    }

    @Test
    fun calendarSignalProducesPreparationProposal() {
        val store = store().also { it.toggleRule("rule-calendar-soon", true) }
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val outcome = hub.submit(
            SignalSource.CALENDAR,
            "calendar",
            "高等数学",
            "将在 20 分钟后（10:20）开始 · 地点：教三 201",
            now = t0,
        ) as SignalOutcome.Accepted
        val proposal = outcome.proposal!!
        assertEquals(SignalSource.CALENDAR, proposal.source)
        assertEquals("日历临近", proposal.sourceLabel)
        assertTrue(proposal.situation.contains("高等数学"))
        assertTrue(proposal.assistantPitch.isNotBlank())
        assertEquals(2, proposal.suggestedActions.size)
        assertTrue(proposal.suggestedActions.none { it.kind == ProposalActionOption.KIND_CALENDAR })
        assertTrue(proposal.recommendedPrompt.contains("高等数学"))
    }

    @Test
    fun longNotificationBodyIsKeptIntact() {
        val store = enabledNotificationStore()
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        val longBody = "作业要求：" + "请完成实验报告并提交到学习通。".repeat(500)
        val accepted = hub.submit(
            SignalSource.NOTIFICATION,
            "com.chaoxing.mobile",
            "作业提醒",
            longBody,
            now = t0,
        ) as SignalOutcome.Accepted
        assertTrue(accepted.signal.content.length > 2000)
        assertTrue(accepted.signal.content.contains("请完成实验报告"))
        assertTrue(accepted.signal.content.length <= ProactiveSignalHub.MAX_CONTENT_CHARS)
        assertEquals(t0, accepted.signal.createdAt)
        assertEquals(t0, store.state.value.signals.first().createdAt)
    }

    @Test
    fun signalsAndProposalsSurviveReload() {
        val file = File(temp.root, "hub.json")
        val store = ProactiveStore(file)
        store.toggleRule("rule-chaoxing-notify", true)
        val hub = ProactiveSignalHub(store, SignalDedupLedger(null))
        hub.submit(SignalSource.NOTIFICATION, "com.chaoxing.mobile", "作业提醒", "第三章作业 12月25日 截止", now = t0)
        val reloaded = ProactiveStore(file)
        assertEquals(1, reloaded.state.value.pendingProposals.size)
        assertEquals(1, reloaded.state.value.signals.size)
        val signal = reloaded.state.value.signals.first()
        assertEquals(SignalSource.NOTIFICATION, signal.source)
        assertEquals("com.chaoxing.mobile", signal.sourceApp)
        assertNotNull(signal.dedupKey.takeIf { it.isNotBlank() })
    }
}
