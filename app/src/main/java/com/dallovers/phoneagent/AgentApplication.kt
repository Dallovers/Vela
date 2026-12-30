package com.dallovers.phoneagent

import android.app.Application
import com.dallovers.phoneagent.autonomy.AmbientBriefingSynthesizer
import com.dallovers.phoneagent.autonomy.AttachmentMatcher
import com.dallovers.phoneagent.autonomy.CrossSourcePlanner
import com.dallovers.phoneagent.autonomy.AdFeedbackStore
import com.dallovers.phoneagent.autonomy.DailyOwnerDigestEngine
import com.dallovers.phoneagent.autonomy.ExpressPickupExtractor
import com.dallovers.phoneagent.autonomy.ExpressPickupStore
import com.dallovers.phoneagent.autonomy.NotificationAdClassifier
import com.dallovers.phoneagent.autonomy.WatchdogEngine
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.LlmMemoryLearner
import com.dallovers.phoneagent.autonomy.LlmSignalInterpreter
import com.dallovers.phoneagent.autonomy.MailAccountStore
import com.dallovers.phoneagent.autonomy.MemoryPromptBridge
import com.dallovers.phoneagent.autonomy.PassiveMemoryObserver
import com.dallovers.phoneagent.autonomy.ProposalFeedbackTracker
import com.dallovers.phoneagent.autonomy.ProposalPriority
import com.dallovers.phoneagent.autonomy.QuietHours
import com.dallovers.phoneagent.autonomy.RuntimeContext
import com.dallovers.phoneagent.autonomy.SafetyDecisionTracker
import com.dallovers.phoneagent.autonomy.SafetyHabitAdvisor
import com.dallovers.phoneagent.autonomy.ShortTermMemoryStore
import com.dallovers.phoneagent.autonomy.SignalToProposalEngine
import com.dallovers.phoneagent.autonomy.WeChatBotAccountStore
import com.dallovers.phoneagent.autonomy.WeChatClawBotClient
import com.dallovers.phoneagent.autonomy.WorkspaceAttachmentIndex
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.AdBlockShieldStore
import com.dallovers.phoneagent.proactive.AdShieldDecider
import com.dallovers.phoneagent.proactive.ConservativeAdRules
import com.dallovers.phoneagent.proactive.NotificationHistoryStore
import com.dallovers.phoneagent.proactive.ProactiveActions
import com.dallovers.phoneagent.proactive.ProactiveCategory
import com.dallovers.phoneagent.proactive.ProactiveFeedbackLedger
import com.dallovers.phoneagent.proactive.ProactiveNarrator
import com.dallovers.phoneagent.proactive.ProactiveNotifications
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.proactive.ProactiveSignalHub
import com.dallovers.phoneagent.proactive.NotificationAdBridge
import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.ProposalActionOption as ProactiveUiActionOption
import com.dallovers.phoneagent.proactive.SignalDedupLedger
import com.dallovers.phoneagent.proactive.SignalProposalEngine
import com.dallovers.phoneagent.proactive.SignalSource
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryDisplayExecutor
import com.dallovers.phoneagent.v05.VelaV05Controller
import java.io.File

class AgentApplication : Application() {
    lateinit var controller: AgentController
        private set
    lateinit var proactiveStore: ProactiveStore
        private set
    lateinit var ownerMemoryStore: OwnerMemoryStore
        private set
    lateinit var secondaryEngine: SecondaryDisplayEngine
        private set
    val secondaryExecutor: SecondaryDisplayExecutor
        get() = secondaryEngine
    lateinit var notificationHistory: NotificationHistoryStore
        private set
    lateinit var adBlockShield: AdBlockShieldStore
        private set
    lateinit var adFeedbackStore: AdFeedbackStore
        private set
    lateinit var adBridge: NotificationAdBridge
        private set
    lateinit var watchdogEngine: WatchdogEngine
        private set
    lateinit var expressPickupStore: ExpressPickupStore
        private set
    lateinit var expressExtractor: ExpressPickupExtractor
        private set

    /**
     * Pluggable ad-notification classifier. Defaults to the conservative built-in rules;
     * Member C can assign a custom decider at startup without touching the listener.
     */
    @Volatile
    var adShieldDecider: AdShieldDecider = ConservativeAdRules
    lateinit var feedbackLedger: ProactiveFeedbackLedger
        private set
    lateinit var proactiveHub: ProactiveSignalHub
        private set
    lateinit var proactiveNarrator: ProactiveNarrator
        private set
    lateinit var proactiveNotifications: ProactiveNotifications
        private set
    lateinit var autonomyEngine: SignalToProposalEngine
        private set
    lateinit var briefingSynthesizer: AmbientBriefingSynthesizer
        private set
    lateinit var shortTermMemoryStore: ShortTermMemoryStore
        private set
    lateinit var llmMemoryLearner: LlmMemoryLearner
        private set
    lateinit var passiveMemoryObserver: PassiveMemoryObserver
        private set
    lateinit var crossSourcePlanner: CrossSourcePlanner
        private set
    lateinit var dailyOwnerDigestEngine: DailyOwnerDigestEngine
        private set
    lateinit var safetyDecisionTracker: SafetyDecisionTracker
        private set
    lateinit var safetyHabitAdvisor: SafetyHabitAdvisor
        private set
    lateinit var mailAccountStore: MailAccountStore
        private set
    lateinit var weChatBotAccountStore: WeChatBotAccountStore
        private set
    val weChatBotClient: WeChatClawBotClient = WeChatClawBotClient()
    lateinit var feedbackTracker: ProposalFeedbackTracker
        private set
    /** v0.5 local UI state shared by the proactive page, settings and background listeners. */
    lateinit var v05State: VelaV05Controller
        private set
    /** v0.6 DeepSeek account browser sign-in bridge (Keystore-encrypted token + balance). */
    lateinit var deepSeekAccount: DeepSeekAccountBridge
        private set

    override fun onCreate() {
        super.onCreate()
        proactiveStore = ProactiveStore(File(filesDir, "vela_proactive.json"))
        ownerMemoryStore = OwnerMemoryStore(File(filesDir, "vela_owner_memory.json"))
        shortTermMemoryStore = ShortTermMemoryStore(File(filesDir, "vela_short_term_memory.json"))
        MemoryPromptBridge.install { ownerMemoryStore.profile.value }
        MemoryPromptBridge.installShortTerm { shortTermMemoryStore.promptLines() }

        val settingsStore = SettingsStore(this)
        deepSeekAccount = DeepSeekAccountBridge(this)
        if (deepSeekAccount.hasAccountSession()) {
            deepSeekAccount.ensureDefaultDeepSeekSettings()
        }
        val llmClient = ChatClientLlmTextAdapter(
            settingsProvider = { settingsStore.load() },
            completeFn = ChatClient(imageUrl = { "" }, dshTokenProvider = { deepSeekAccount.tokenOrNull() })::completeText,
        )
        llmMemoryLearner = LlmMemoryLearner(client = llmClient)
        passiveMemoryObserver = PassiveMemoryObserver()
        crossSourcePlanner = CrossSourcePlanner(textClient = llmClient)
        dailyOwnerDigestEngine = DailyOwnerDigestEngine(textClient = llmClient)
        safetyDecisionTracker = SafetyDecisionTracker(File(filesDir, "vela_safety_decisions.json"))
        safetyHabitAdvisor = SafetyHabitAdvisor(
            tracker = safetyDecisionTracker,
            storageFile = File(filesDir, "vela_safety_habit_cooldowns.json"),
        )
        mailAccountStore = MailAccountStore(
            storageFile = File(filesDir, "vela_mail_account.json"),
            secretStore = KeystoreMailSecretStore(this),
        )
        weChatBotAccountStore = WeChatBotAccountStore(
            storageFile = File(filesDir, "vela_wechat_bot.json"),
            secretStore = KeystoreWeChatBotSecretStore(this),
        )
        feedbackTracker = ProposalFeedbackTracker(storageFile = File(filesDir, "vela_feedback_tracker.json"))

        secondaryEngine = SecondaryDisplayEngine(this)
        controller = AgentController(
            context = this,
            preferredChannelProvider = { ownerMemoryStore.profile.value.preferredChannel },
            secondaryEngine = secondaryEngine,
            ownerMemoryProvider = { ownerMemoryStore.profile.value },
            ownerMemoryStore = ownerMemoryStore,
            llmMemoryLearner = llmMemoryLearner,
            shortTermMemoryStore = shortTermMemoryStore,
            safetyDecisionTracker = safetyDecisionTracker,
            dshTokenProvider = { deepSeekAccount.tokenOrNull() },
        )
        secondaryEngine.bindControllerHooks(
            onDisplayLost = { reason -> controller.interruptPhoneOperation(reason) },
            runner = { goal, targetPackage, onStep ->
                controller.executeSecondaryTask(goal, targetPackage, onStep)
            },
        )

        notificationHistory = NotificationHistoryStore(File(filesDir, "vela_notification_history.json"))
        adBlockShield = AdBlockShieldStore(File(filesDir, "vela_ad_block_shield.json"))
        adFeedbackStore = AdFeedbackStore(File(filesDir, "vela_ad_feedback.json"))
        adBridge = NotificationAdBridge(
            classifier = NotificationAdClassifier(),
            feedback = adFeedbackStore,
            recentSignals = { proactiveStore.state.value.signals.take(12) },
        )
        adShieldDecider = adBridge
        val sharedWatchdogStore = WatchdogStore(File(filesDir, "vela_watchdogs.json"))
        watchdogEngine = WatchdogEngine(sharedWatchdogStore)
        expressPickupStore = ExpressPickupStore(File(filesDir, "vela_express_pickups.json"))
        expressExtractor = ExpressPickupExtractor()
        v05State = VelaV05Controller(
            context = this,
            sharedWatchdogStore = sharedWatchdogStore,
            sharedWatchdogEngine = watchdogEngine,
            sharedAdFeedbackStore = adFeedbackStore,
            sharedExpressStore = expressPickupStore,
            sharedExpressExtractor = expressExtractor,
            sharedAdBlockShieldStore = adBlockShield,
        )
        feedbackLedger = ProactiveFeedbackLedger(File(filesDir, "vela_proactive_feedback.json"))
        proactiveNarrator = ProactiveNarrator(dshTokenProvider = { deepSeekAccount.tokenOrNull() })
        proactiveNotifications = ProactiveNotifications(this)

        autonomyEngine = SignalToProposalEngine(
            interpreter = LlmSignalInterpreter(
                client = llmClient,
                focusPackages = { TokenPolicyRuntime.focusApps() },
            ),
            attachmentMatcher = AttachmentMatcher(WorkspaceAttachmentIndex(this)),
            store = proactiveStore,
        )
        briefingSynthesizer = AmbientBriefingSynthesizer(engine = autonomyEngine)

        proactiveHub = ProactiveSignalHub(
            store = proactiveStore,
            ledger = SignalDedupLedger(File(filesDir, "vela_proactive_dedup.json")),
            mutedApps = { adBlockShield.mutedPackages() },
            engine = SignalProposalEngine { signal, _ ->
                val runtime = RuntimeContext(
                    nowMillis = System.currentTimeMillis(),
                    secondaryReady = secondaryEngine.currentStatus().available,
                )
                val description = autonomyEngine.describe(
                    signal = signal,
                    profile = ownerMemoryStore.profile.value,
                    runtime = runtime,
                    recentSignals = proactiveStore.state.value.signals.take(3),
                )
                if (description.priority == ProposalPriority.IGNORE) return@SignalProposalEngine null
                val friendlySource = when (signal.source) {
                    SignalSource.NOTIFICATION -> {
                        val label = signal.sourceLabel.ifBlank { ProactiveSignalPolicy.appLabel(signal.sourceApp) }
                        "$label · 通知"
                    }
                    SignalSource.SCREENSHOT -> "截屏识别"
                    SignalSource.SCHEDULE -> "定时帮看"
                    SignalSource.FILE_CHANGE -> "文件变动"
                    SignalSource.CALENDAR -> "日历临近"
                    SignalSource.MANUAL -> signal.source.label
                }
                val hasDeadline = ProactiveActions.calendarDraftFor(description.proposal) != null
                val mappedActions = description.suggestedOptions.map { option ->
                    val isCalendar = hasDeadline && (option.label.contains("日历") || option.label.contains("提醒"))
                    ProactiveUiActionOption(
                        label = option.label.take(12),
                        prompt = option.followUpPrompt,
                        kind = if (isCalendar) ProactiveUiActionOption.KIND_CALENDAR else ProactiveUiActionOption.KIND_CHAT,
                    )
                }.ifEmpty {
                    buildList {
                        add(ProactiveUiActionOption(label = "一起理一下", prompt = description.proposal.recommendedPrompt))
                        if (hasDeadline) {
                            add(
                                ProactiveUiActionOption(
                                    label = "加进日历",
                                    prompt = description.proposal.recommendedPrompt,
                                    kind = ProactiveUiActionOption.KIND_CALENDAR,
                                ),
                            )
                        }
                    }
                }
                val finalProposal = description.proposal.copy(
                    sourceLabel = friendlySource,
                    situation = description.proposal.title,
                    assistantPitch = description.assistantPitch,
                    suggestedActions = mappedActions,
                    conversationSeed = description.conversationSeed,
                    contextSummary = signal.content.take(1200),
                    sourceApp = signal.sourceApp,
                    conversationKey = "${signal.sourceApp}|${signal.title.take(40)}",
                )
                // Owner's quiet hours (23:00 - 07:30 by default): record the reminder but skip the system push.
                // Explicit 「少提醒这类 / 这个应用」 feedback archives it silently in the same way.
                val quiet = QuietHours.contains(ownerMemoryStore.profile.value.quietHours, signal.createdAt)
                val muted = feedbackLedger.isDemoted(finalProposal.sourceApp, finalProposal.conversationKey)
                if (!quiet && !muted) runCatching { proactiveNotifications.notifyProposal(finalProposal) }
                if (muted) finalProposal.copy(category = ProactiveCategory.ARCHIVED) else finalProposal
            },
            quietCheck = { timestamp -> QuietHours.contains(ownerMemoryStore.profile.value.quietHours, timestamp) },
        )
        runCatching { ProactiveRuntime.start(this) }
    }
}
