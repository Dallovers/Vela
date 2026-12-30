package com.dallovers.phoneagent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.autonomy.MailAccountStore
import com.dallovers.phoneagent.autonomy.OnboardingProgressStore
import com.dallovers.phoneagent.autonomy.ProposalFeedbackTracker
import com.dallovers.phoneagent.autonomy.SafetyDecisionTracker
import com.dallovers.phoneagent.autonomy.SafetyHabitAdvisor
import com.dallovers.phoneagent.autonomy.ShortTermMemoryStore
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.proactive.NotificationHistoryStore
import com.dallovers.phoneagent.proactive.ProactiveFeedbackLedger
import com.dallovers.phoneagent.proactive.ProactiveNarrator
import com.dallovers.phoneagent.proactive.ProactiveNotifications
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.proactive.ProactiveStore
import kotlinx.coroutines.flow.MutableStateFlow
import com.dallovers.phoneagent.secondary.ExecutionChannel
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryPeekBottomSheet
import com.dallovers.phoneagent.ui.components.LocalQuickPermissionShellBridge
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaFloatingGlassNavBar
import com.dallovers.phoneagent.ui.components.VelaNavDestination
import com.dallovers.phoneagent.ui.components.VelaSecondaryBanner
import com.dallovers.phoneagent.ui.components.VelaSheetAction
import com.dallovers.phoneagent.ui.control.PhoneControlScreen
import com.dallovers.phoneagent.ui.onboarding.OnboardingQuickTask
import com.dallovers.phoneagent.ui.onboarding.VelaChatTourSteps
import com.dallovers.phoneagent.ui.onboarding.VelaOnboardingScreen
import com.dallovers.phoneagent.ui.onboarding.VelaTabTourCoachmark
import com.dallovers.phoneagent.ui.onboarding.VelaTourCopy
import com.dallovers.phoneagent.ui.demo.VelaDemoPlaybook
import com.dallovers.phoneagent.ui.demo.VelaDemoStudioSheet
import com.dallovers.phoneagent.ui.drawer.VelaNavigationDrawerSheet
import com.dallovers.phoneagent.ui.files.FilesAndMemoryScreen
import com.dallovers.phoneagent.ui.proactive.ProactiveHubScreen
import com.dallovers.phoneagent.ui.proactive.WeChatClawBotSheet
import com.dallovers.phoneagent.ui.settings.DeepSeekAccountUiState
import com.dallovers.phoneagent.ui.settings.ModelConfigScreen
import com.dallovers.phoneagent.ui.settings.PROFILE_KEY_AUTO_LEARNING
import com.dallovers.phoneagent.ui.settings.PROFILE_PREFS_NAME
import com.dallovers.phoneagent.ui.settings.ProactiveSettingsScreen
import com.dallovers.phoneagent.ui.settings.ProfileSettingsScreen
import com.dallovers.phoneagent.ui.settings.WorkspaceSettingsScreen
import com.dallovers.phoneagent.ui.settings.VelaAllFeaturesScreen
import com.dallovers.phoneagent.ui.settings.VelaSettingsScreen
import com.dallovers.phoneagent.ui.v05.AdShieldScreen
import com.dallovers.phoneagent.ui.v05.MascotSettingsScreen
import com.dallovers.phoneagent.ui.v05.NotificationAppsScreen
import com.dallovers.phoneagent.v05.VelaV05Controller
import com.dallovers.phoneagent.ui.theme.VelaDarkColorScheme
import com.dallovers.phoneagent.ui.theme.VelaLightColorScheme
import com.dallovers.phoneagent.ui.theme.VelaTheme
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val pendingRoute = MutableStateFlow<String?>(null)
    private val pendingProposal = MutableStateFlow<String?>(null)
    /** Prompt handed over by the floating mascot: text + whether to send it right away. */
    private val pendingMascot = MutableStateFlow<Pair<String, Boolean>?>(null)

    override fun onResume() {
        super.onResume()
        (application as AgentApplication).controller.setForeground(true)
    }

    override fun onPause() {
        super.onPause()
        (application as AgentApplication).controller.setForeground(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openSession(intent, (application as AgentApplication).controller)
    }

    override fun dump(prefix: String, fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        super.dump(prefix, fd, writer, args)
        (application as AgentApplication).controller.dump(writer)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatMemorySuggestions.learningEnabled = {
            getSharedPreferences(PROFILE_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PROFILE_KEY_AUTO_LEARNING, true)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        val app = application as AgentApplication
        openSession(intent, app.controller)
        setContent {
            CompositionLocalProvider(
                LocalQuickPermissionShellBridge provides app.secondaryEngine.shizukuBridge,
            ) {
                AgentScreen(
                    controller = app.controller,
                    proactiveStore = app.proactiveStore,
                    memoryStore = app.ownerMemoryStore,
                    shortTermMemoryStore = app.shortTermMemoryStore,
                    feedbackTracker = app.feedbackTracker,
                    safetyDecisionTracker = app.safetyDecisionTracker,
                    safetyHabitAdvisor = app.safetyHabitAdvisor,
                    mailAccountStore = app.mailAccountStore,
                    secondaryEngine = app.secondaryEngine,
                    notificationHistory = app.notificationHistory,
                    adBlockShield = app.adBlockShield,
                    adFeedback = app.adFeedbackStore,
                    feedbackLedger = app.feedbackLedger,
                    narrator = app.proactiveNarrator,
                    proactiveNotifications = app.proactiveNotifications,
                    pendingRoute = pendingRoute,
                    pendingProposal = pendingProposal,
                    pendingMascot = pendingMascot,
                )
            }
        }
    }

    private fun openSession(intent: Intent, controller: AgentController) {
        handleMascotExtras(intent)
        val targetRoute = intent.getStringExtra(ProactiveNotifications.EXTRA_OPEN_ROUTE)
        if (targetRoute == ProactiveNotifications.ROUTE_PROACTIVE) {
            pendingRoute.value = VelaRoute.PROACTIVE.id
            pendingProposal.value = intent.getStringExtra(ProactiveNotifications.EXTRA_PROPOSAL_ID)
                ?.takeIf { it.isNotBlank() }
            return
        }
        intent.getStringExtra("questionSessionId")?.let(controller::openQuestionSession)
            ?: intent.getStringExtra("sessionId")?.let(controller::selectSession)
    }

    /** Handles intents coming from the floating mascot: recall from the shade / hand over a prompt. */
    private fun handleMascotExtras(intent: Intent) {
        if (intent.getBooleanExtra(VelaMascotOverlay.EXTRA_RECALL_MASCOT, false)) {
            VelaMascotOverlay.cancelRecallNotification(this)
            val recalled = PhoneAccessibilityService.recallMascot()
            if (!recalled) {
                Toast.makeText(this, "Vela 的辅助服务还没打开，奶龙暂时回不到屏幕上", Toast.LENGTH_SHORT).show()
            }
        }
        val prompt = intent.getStringExtra(VelaMascotOverlay.EXTRA_MASCOT_PROMPT)
        if (!prompt.isNullOrBlank()) {
            pendingMascot.value = prompt to intent.getBooleanExtra(VelaMascotOverlay.EXTRA_MASCOT_AUTO_SEND, false)
        }
    }
}

internal val AgentColors = VelaLightColorScheme
internal val AgentDarkColors = VelaDarkColorScheme

internal enum class VelaRoute(val id: String, val title: String, val isPrimaryTab: Boolean) {
    CHAT("chat", "对话", true),
    PROACTIVE("proactive", "主动中心", true),
    FILES("files", "文件与记忆", true),
    SETTINGS("settings", "设置", true),
    CONTROL("control", "手机操控与副屏", false),
    ALL_FEATURES("all_features", "全部功能", false),
    MODELS("models", "模型与账号", false),
    APPEARANCE("appearance", "外观主题", false),
    LOGS("logs", "运行记录", false),
    MASCOT("mascot", "桌面萌宠", false),
    AD_SHIELD("ad_shield", "广告拦截盾", false),
    NOTIFY_APPS("notify_apps", "应用权限中心", false),
    PROFILE("profile", "我的资料与偏好", false),
    PROACTIVE_RULES("proactive_rules", "主动提醒与通知", false),
    WORKSPACES("workspaces", "文件与文件夹", false);

    companion object {
        fun fromId(id: String): VelaRoute = entries.firstOrNull { it.id == id } ?: CHAT
    }
}

internal fun SessionStatus.label(): String = when (this) {
    SessionStatus.READY -> "待处理"
    SessionStatus.RUNNING -> "处理中"
    SessionStatus.NEEDS_USER -> "等你回答"
    SessionStatus.PAUSED -> "已暂停"
    SessionStatus.COMPLETED -> "已完成"
    SessionStatus.FAILED -> "遇到问题"
}

internal fun TaskStatus.label(): String = when (this) {
    TaskStatus.TODO -> "还没开始"
    TaskStatus.RUNNING -> "处理中"
    TaskStatus.NEEDS_USER -> "等你回答"
    TaskStatus.PAUSED -> "已暂停"
    TaskStatus.COMPLETED -> "已完成"
    TaskStatus.FAILED -> "失败"
    TaskStatus.SKIPPED -> "已跳过"
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun AgentScreen(
    controller: AgentController,
    proactiveStore: ProactiveStore,
    memoryStore: OwnerMemoryStore,
    shortTermMemoryStore: ShortTermMemoryStore,
    feedbackTracker: ProposalFeedbackTracker,
    safetyDecisionTracker: SafetyDecisionTracker,
    safetyHabitAdvisor: SafetyHabitAdvisor,
    mailAccountStore: MailAccountStore,
    secondaryEngine: SecondaryDisplayEngine,
    notificationHistory: NotificationHistoryStore,
    adBlockShield: com.dallovers.phoneagent.proactive.AdBlockShieldStore,
    adFeedback: com.dallovers.phoneagent.autonomy.AdFeedbackStore,
    feedbackLedger: ProactiveFeedbackLedger,
    narrator: ProactiveNarrator,
    proactiveNotifications: ProactiveNotifications,
    pendingRoute: MutableStateFlow<String?>,
    pendingProposal: MutableStateFlow<String?>,
    pendingMascot: MutableStateFlow<Pair<String, Boolean>?>,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val proactiveSnapshot by proactiveStore.state.collectAsStateWithLifecycle()
    val ownerProfile by memoryStore.profile.collectAsStateWithLifecycle()
    val secondarySnapshot by secondaryEngine.snapshot.collectAsStateWithLifecycle()
    val initial = remember { controller.loadSettings() }
    var endpoint by rememberSaveable { mutableStateOf(initial.endpoint) }
    var model by rememberSaveable { mutableStateOf(initial.model) }
    var thinking by rememberSaveable { mutableStateOf(initial.thinking) }
    var key by remember { mutableStateOf(initial.apiKey) }
    var routeId by rememberSaveable { mutableStateOf(VelaRoute.CHAT.id) }
    var previousRouteId by rememberSaveable { mutableStateOf(VelaRoute.CHAT.id) }
    var isNavigatingBack by remember { mutableStateOf(false) }
    var filesSegment by rememberSaveable { mutableIntStateOf(0) }
    val route = VelaRoute.fromId(routeId)
    fun navigateTo(target: VelaRoute) {
        if (target.id != routeId) {
            isNavigatingBack = false
            if (route.isPrimaryTab || !target.isPrimaryTab) {
                previousRouteId = routeId
            }
            routeId = target.id
        }
    }
    fun navigateBack() {
        isNavigatingBack = true
        val prev = VelaRoute.fromId(previousRouteId)
        val backTarget = when {
            !route.isPrimaryTab && prev.isPrimaryTab -> prev
            !route.isPrimaryTab -> VelaRoute.SETTINGS
            else -> VelaRoute.CHAT
        }
        routeId = backTarget.id
    }
    var menu by remember { mutableStateOf(false) }
    var detail by rememberSaveable { mutableIntStateOf(-1) }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var appearance by remember { mutableStateOf(controller.appearance()) }
    var profiles by remember { mutableStateOf(controller.modelProfiles()) }
    var profileName by rememberSaveable { mutableStateOf("") }
    var workspacePicker by remember { mutableStateOf(false) }
    var modelPicker by remember { mutableStateOf(false) }
    var showDemoStudio by rememberSaveable { mutableStateOf(false) }
    var filesDirty by remember { mutableStateOf(false) }
    var filesBack by remember { mutableStateOf<(() -> Unit)?>(null) }
    var folderFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var managing by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var deleteIds by remember { mutableStateOf(emptySet<String>()) }

    val context = LocalContext.current
    val onboardingStore = remember(context) { OnboardingProgressStore(File(context.filesDir, "onboarding_progress.json")) }
    var onboardingProgress by remember { mutableStateOf(onboardingStore.state()) }
    var onboardingOpen by rememberSaveable { mutableStateOf(!onboardingProgress.isCompleted && onboardingProgress.dismissedAtMillis == 0L) }
    var onboardingStartStep by rememberSaveable { mutableIntStateOf(0) }
    var pendingOpenChannelSettings by remember { mutableStateOf(false) }
    var returnToOnboardingAfterPairing by remember { mutableStateOf(false) }
    var tabTourStep by rememberSaveable { mutableIntStateOf(0) }
    var spotlightContentRect by remember { mutableStateOf(Rect.Zero) }
    var spotlightNavRect by remember { mutableStateOf(Rect.Zero) }
    var spotlightMenuRect by remember { mutableStateOf(Rect.Zero) }
    var spotlightNewChatRect by remember { mutableStateOf(Rect.Zero) }
    var settingsGridRect by remember { mutableStateOf(Rect.Zero) }
    var settingsBeginnerRect by remember { mutableStateOf(Rect.Zero) }
    var weChatSheetOpen by rememberSaveable { mutableStateOf(false) }
    var weChatTick by remember { mutableIntStateOf(0) }
    var pairingSuccessPending by remember { mutableStateOf(false) }
    var lastSecondaryAvailable by remember { mutableStateOf(secondarySnapshot.displayStatus.available) }
    val finishOnboarding: () -> Unit = {
        onboardingProgress = onboardingStore.complete()
        onboardingOpen = false
        onboardingStartStep = 0
        returnToOnboardingAfterPairing = false
    }
    val handleOnboardingQuickTask: (OnboardingQuickTask) -> Unit = { task ->
        finishOnboarding()
        when (task) {
            OnboardingQuickTask.CHECK_HOMEWORK -> pendingMascot.value = "去学习通看看我的作业" to false
            OnboardingQuickTask.OPEN_MASCOT -> navigateTo(VelaRoute.MASCOT)
            OnboardingQuickTask.BIND_WECHAT -> {
                weChatSheetOpen = true
            }
        }
    }
    val deepSeekAccount = remember(context) {
        (context.applicationContext as? AgentApplication)?.deepSeekAccount
    }
    val deepSeekStateFlow = remember(deepSeekAccount) {
        deepSeekAccount?.state ?: MutableStateFlow(DeepSeekAccountState())
    }
    val deepSeekState by deepSeekStateFlow.collectAsStateWithLifecycle()
    LaunchedEffect(deepSeekState.signedIn) {
        if (deepSeekState.signedIn) {
            deepSeekAccount?.ensureDefaultDeepSeekSettings()
            val reloaded = controller.loadSettings()
            if (endpoint.isBlank() && reloaded.endpoint.isNotBlank()) endpoint = reloaded.endpoint
            if (model.isBlank() && reloaded.model.isNotBlank()) model = reloaded.model
        }
    }
    val v05Controller = remember(context) {
        (context.applicationContext as? AgentApplication)?.v05State
            ?: VelaV05Controller(context.applicationContext)
    }
    val modelPageDeepSeekState = remember(deepSeekState) {
        DeepSeekAccountUiState(
            signedIn = deepSeekState.signedIn,
            waitingBrowser = deepSeekState.status == DeepSeekSignInStatus.WAITING_BROWSER,
            busy = deepSeekState.busy,
            accountLabel = if (deepSeekState.signedIn) "DeepSeek 官方账号" else "",
            rechargedBalance = deepSeekState.balanceLabel,
            bonusBalance = "",
            error = deepSeekState.error,
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var envTick by remember { mutableIntStateOf(0) }
    var showSecondaryPeek by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) envTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(envTick, state.connected) {
        secondaryEngine.refreshEnvironment()
    }
    val secondaryStatus = secondarySnapshot.displayStatus
    val serviceAvailability = remember(envTick, state.connected) {
        if (state.connected) ServiceAvailability.READY
        else ServiceAvailabilityRules.of(false, context.enabledAccessibilityPackages(), context.packageName)
    }
    val setupChecklist = remember(endpoint, model, key, serviceAvailability, ownerProfile, deepSeekState.signedIn) {
        VelaDemoPlaybook.evaluateSetup(endpoint, model, key, serviceAvailability, ownerProfile, deepSeekState.signedIn)
    }

    val useProfile: (ModelProfile) -> Unit = { profile ->
        if (!state.running && controller.saveSettings(profile.settings)) {
            endpoint = profile.settings.endpoint
            model = profile.settings.model
            key = profile.settings.apiKey
            thinking = profile.settings.thinking
            modelPicker = false
        }
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val drawerFocus = LocalFocusManager.current
    val uiScope = rememberCoroutineScope()
    val settings = ModelSettings(endpoint.trim(), model.trim(), key, thinking)
    val proactiveResponder = remember(controller, proactiveStore, notificationHistory, memoryStore, shortTermMemoryStore, deepSeekAccount) {
        ProactiveChatResponder(
            controller = controller,
            store = proactiveStore,
            notificationHistory = notificationHistory,
            runner = ProactiveChatRunner(
                transport = ProactiveStreamingTransport(
                    dshTokenProvider = { deepSeekAccount?.tokenOrNull() },
                ),
            ),
            ownerSummary = {
                buildString {
                    val longTerm = memoryStore.profile.value.toPromptSummary()
                    if (longTerm.isNotBlank()) append(longTerm)
                    val shortLines = runCatching { shortTermMemoryStore.promptLines() }.getOrDefault(emptyList())
                    if (shortLines.isNotEmpty()) {
                        if (isNotEmpty()) append("\n")
                        append("【主人近期在忙】\n")
                        append(shortLines.joinToString("\n"))
                    }
                }
            },
        )
    }
    val sendProactivePrompt: (String, ConversationMode) -> Unit = { raw, targetMode ->
        controller.selectSession(null)
        routeId = VelaRoute.CHAT.id
        val ownerContext = ownerProfile.toPromptSummary()
        val prompt = buildString {
            append(raw)
            if (ownerContext.isNotBlank()) {
                append("\n\n【主人记忆参考】\n")
                append(ownerContext)
            }
        }
        if (!controller.sendMessage(prompt, settings, mode = targetMode)) {
            controller.saveDraft(null, null, raw)
            Toast.makeText(context, "已填入建议指令，请确认模型配置后发送", Toast.LENGTH_SHORT).show()
        }
    }
    val exportLogs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) uiScope.launch {
            val ok = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(controller.exportRunLogs().toByteArray(Charsets.UTF_8)) } ?: error("无法写入")
                }
            }.isSuccess
            Toast.makeText(context, if (ok) "运行记录已导出" else "导出失败，请换个位置再试", Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = route != VelaRoute.CHAT && !onboardingOpen) {
        if (route == VelaRoute.FILES && filesBack != null && filesDirty) filesBack?.invoke()
        else navigateBack()
    }
    LaunchedEffect(drawer.currentValue) { if (drawer.currentValue == DrawerValue.Closed) drawerFocus.clearFocus() }
    LaunchedEffect(state.selectedSessionId, state.questionNavigation) {
        // Proactive-side in-place execution selects its own session; keep the owner on the chat page.
        if (pendingRoute.value == null && routeId != VelaRoute.PROACTIVE.id) {
            routeId = VelaRoute.CHAT.id
            detail = -1
        }
    }
    val requestedRoute by pendingRoute.collectAsStateWithLifecycle()
    val requestedFocusProposal by pendingProposal.collectAsStateWithLifecycle()
    LaunchedEffect(requestedRoute) {
        if (requestedRoute != null) {
            routeId = requestedRoute!!
            detail = -1
            pendingRoute.value = null
        }
    }
    val requestedMascot by pendingMascot.collectAsStateWithLifecycle()
    LaunchedEffect(requestedMascot) {
        val request = requestedMascot ?: return@LaunchedEffect
        pendingMascot.value = null
        detail = -1
        routeId = VelaRoute.CHAT.id
        if (request.second) {
            sendProactivePrompt(request.first, ConversationMode.CHAT)
        } else {
            controller.selectSession(null)
            controller.saveDraft(null, null, request.first)
        }
    }

    LaunchedEffect(route, returnToOnboardingAfterPairing) {
        if (returnToOnboardingAfterPairing && route == VelaRoute.CHAT && !onboardingOpen) {
            returnToOnboardingAfterPairing = false
            onboardingStartStep = 5
            onboardingOpen = true
        }
    }
    LaunchedEffect(secondaryStatus.available) {
        if (secondaryStatus.available && !lastSecondaryAvailable) pairingSuccessPending = true
        lastSecondaryAvailable = secondaryStatus.available
    }
    LaunchedEffect(route) {
        tabTourStep = if (route == VelaRoute.CHAT) onboardingProgress.lastStepIndex.coerceIn(0, 2) else 0
    }

    val useDark = appearance == "dark" || appearance == "system" && isSystemInDarkTheme()
    SideEffect {
        val bars = if (useDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        (context as? ComponentActivity)?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    LaunchedEffect(route, deepSeekState.signedIn) {
        if (route == VelaRoute.MODELS && deepSeekState.signedIn && deepSeekState.balanceLabel.isBlank() && !deepSeekState.busy && deepSeekState.error == null) {
            deepSeekAccount?.refreshDeepSeekAccountAndBalance()
        }
    }

    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val tourTab: VelaRoute? = when {
        onboardingOpen || imeVisible -> null
        route == VelaRoute.CHAT && !onboardingProgress.chatTourDone -> VelaRoute.CHAT
        route == VelaRoute.PROACTIVE && !onboardingProgress.proactiveTourDone -> VelaRoute.PROACTIVE
        route == VelaRoute.FILES && !onboardingProgress.filesTourDone -> VelaRoute.FILES
        route == VelaRoute.SETTINGS && !onboardingProgress.settingsTourDone -> VelaRoute.SETTINGS
        else -> null
    }
    val globalAutonomyMode by GlobalAutonomyRuntime.mode.collectAsStateWithLifecycle()
    val watchdogTasks by v05Controller.watchdogTasks.collectAsStateWithLifecycle()
    val appInstance = remember(context) { context.applicationContext as? AgentApplication }
    val weChatConnected = remember(weChatTick, envTick, weChatSheetOpen) {
        val store = appInstance?.weChatBotAccountStore
        val cfg = runCatching { store?.config() }.getOrNull()
        val token = runCatching { store?.loadBotToken() }.getOrNull()
        cfg != null && cfg.enabled && cfg.botId.isNotBlank() && !token.isNullOrBlank()
    }
    val mailConnected = remember(envTick) {
        val cfg = runCatching { appInstance?.mailAccountStore?.config() }.getOrNull()
        cfg != null && cfg.enabled && cfg.email.isNotBlank()
    }
    val activeWatchCount = remember(watchdogTasks) {
        val now = System.currentTimeMillis()
        watchdogTasks.count { it.status == WatchdogStatus.RUNNING && it.expiresAt > now }
    }
    val tourTotal = when (tourTab) {
        VelaRoute.CHAT -> VelaChatTourSteps.size
        VelaRoute.PROACTIVE -> 3
        VelaRoute.FILES -> 2
        VelaRoute.SETTINGS -> 2
        else -> 0
    }
    val tourCopy: VelaTourCopy? = when (tourTab) {
        VelaRoute.CHAT -> VelaChatTourSteps.getOrNull(tabTourStep) ?: VelaChatTourSteps.last()
        VelaRoute.PROACTIVE -> when (tabTourStep) {
            0 -> VelaTourCopy("先看顶部的分类胶囊和「今日要事」", "通知、作业、取件和日程按类收好；快到期的都汇总在「今日要事」，勾选就能消掉。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.BELOW)
            1 -> VelaTourCopy("干货通知卡片直接给重点", "重要通知直出原文要点，能一键加进日历；非微信的普通消息会折叠成一句，点「副屏看一眼」才展开。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.BELOW)
            else -> VelaTourCopy("底部这一行可以直接追问", "点某条通知就能针对它追问；也可以把网页链接发在这儿，让我定时盯着更新。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.ABOVE)
        }
        VelaRoute.FILES -> when (tabTourStep) {
            0 -> VelaTourCopy("「我的文件」随时给我读和改", "把 PDF、Word、PPT 和课堂笔记传到这里，聊天时我能直接翻、直接改。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.BELOW)
            else -> VelaTourCopy("切到「主人记忆」管偏好和邮箱", "个人偏好、习惯都记在这里；「连接邮箱」开启只读直连，只看不消未读红点。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.BELOW)
        }
        VelaRoute.SETTINGS -> when (tabTourStep) {
            0 -> VelaTourCopy("最常用的四件事都在首屏", "微信助手、后台副屏、桌面奶龙、邮箱与监控排成 2×2，点一下就直达对应设置。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.BELOW)
            else -> VelaTourCopy("教程和导览随时能重看", "「新手教程与功能介绍」可以重看全部教程；「重置全部页面导览」让四个页面的导览重新出现，演示时很好用。", com.dallovers.phoneagent.ui.onboarding.VelaTourBubbleSide.ABOVE)
        }
        else -> null
    }

    VelaTheme(darkTheme = useDark) {
        val colors = VelaThemeTokens.colors
        val tourDensity = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val labelMediumStyle = MaterialTheme.typography.labelMedium
        val labelSmallStyle = MaterialTheme.typography.labelSmall
        val secondaryReadyNow = secondaryStatus.available
        val preferSecondaryNow = ownerProfile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY
        val chatPillRects = remember(
            spotlightContentRect, tourDensity, textMeasurer, labelMediumStyle, labelSmallStyle,
            globalAutonomyMode, secondaryReadyNow, preferSecondaryNow,
        ) {
            measureChatComposerRects(
                content = spotlightContentRect,
                density = tourDensity,
                textMeasurer = textMeasurer,
                labelMedium = labelMediumStyle,
                labelSmall = labelSmallStyle,
                globalModeLabel = globalAutonomyMode.label,
                secondaryReady = secondaryReadyNow,
                preferredSecondary = preferSecondaryNow,
            )
        }
        val dpPx: (Float) -> Float = { value -> with(tourDensity) { value.dp.toPx() } }
        val tourTarget: Rect = when (tourTab) {
            VelaRoute.CHAT -> when (tabTourStep) {
                0 -> chatPillRects.second
                1 -> chatPillRects.first
                else -> if (spotlightMenuRect.width > 0f && spotlightNewChatRect.width > 0f) {
                    Rect(
                        spotlightMenuRect.left - dpPx(4f),
                        spotlightMenuRect.top - dpPx(4f),
                        spotlightNewChatRect.right + dpPx(4f),
                        spotlightMenuRect.bottom + dpPx(4f),
                    )
                } else Rect.Zero
            }
            VelaRoute.PROACTIVE -> when (tabTourStep) {
                0 -> Rect(spotlightContentRect.left + dpPx(12f), spotlightContentRect.top + dpPx(2f), spotlightContentRect.right - dpPx(12f), spotlightContentRect.top + dpPx(118f))
                1 -> Rect(spotlightContentRect.left + dpPx(14f), spotlightContentRect.top + dpPx(130f), spotlightContentRect.right - dpPx(14f), spotlightContentRect.top + dpPx(310f))
                else -> Rect(spotlightContentRect.left + dpPx(12f), spotlightContentRect.bottom - dpPx(154f), spotlightContentRect.right - dpPx(12f), spotlightContentRect.bottom - dpPx(88f))
            }
            VelaRoute.FILES -> when (tabTourStep) {
                0 -> Rect(spotlightContentRect.left + dpPx(16f), spotlightContentRect.top + dpPx(160f), spotlightContentRect.right - dpPx(16f), spotlightContentRect.top + dpPx(216f))
                else -> Rect(spotlightContentRect.center.x + dpPx(2f), spotlightContentRect.top + dpPx(160f), spotlightContentRect.right - dpPx(16f), spotlightContentRect.top + dpPx(216f))
            }
            VelaRoute.SETTINGS -> if (tabTourStep == 0) settingsGridRect else settingsBeginnerRect
            else -> Rect.Zero
        }
        val advanceTour: () -> Unit = {
            when (tourTab) {
                VelaRoute.CHAT -> {
                    val next = tabTourStep + 1
                    if (next >= VelaChatTourSteps.size) {
                        onboardingProgress = onboardingStore.markSpotlightDone()
                    } else {
                        onboardingProgress = onboardingStore.markStep(next)
                        tabTourStep = next
                    }
                }
                VelaRoute.PROACTIVE -> {
                    val next = tabTourStep + 1
                    if (next >= 3) onboardingProgress = onboardingStore.markTabTourDone("proactive") else tabTourStep = next
                }
                VelaRoute.FILES -> {
                    val next = tabTourStep + 1
                    if (next >= 2) onboardingProgress = onboardingStore.markTabTourDone("files") else tabTourStep = next
                }
                VelaRoute.SETTINGS -> {
                    val next = tabTourStep + 1
                    if (next >= 2) onboardingProgress = onboardingStore.markTabTourDone("settings") else tabTourStep = next
                }
                else -> Unit
            }
        }
        val skipTour: () -> Unit = {
            when (tourTab) {
                VelaRoute.CHAT -> onboardingProgress = onboardingStore.markSpotlightDone()
                VelaRoute.PROACTIVE -> onboardingProgress = onboardingStore.markTabTourDone("proactive")
                VelaRoute.FILES -> onboardingProgress = onboardingStore.markTabTourDone("files")
                VelaRoute.SETTINGS -> onboardingProgress = onboardingStore.markTabTourDone("settings")
                else -> Unit
            }
        }
        Box(Modifier.fillMaxSize()) {
        if (deleteIds.isNotEmpty()) {
            val idsToDelete = deleteIds
            VelaActionSheet(
                title = "删除 ${idsToDelete.size} 个对话？",
                message = "所选对话的消息与进度将被清除，文件夹里的文件会保留。",
                actions = listOf(
                    VelaSheetAction(
                        label = "删除所选对话",
                        destructive = true,
                        onClick = {
                            controller.deleteSessions(idsToDelete)
                            selectedIds = selectedIds - idsToDelete
                            deleteIds = emptySet()
                        },
                    ),
                ),
                onDismiss = { deleteIds = emptySet() },
            )
        }
        if (workspacePicker) WorkspacePickerSheet(controller, state, onDismiss = { workspacePicker = false })
        if (showDemoStudio) {
            VelaDemoStudioSheet(
                controller = controller,
                state = state,
                proactiveStore = proactiveStore,
                memoryStore = memoryStore,
                secondaryStatus = secondaryStatus,
                onDismiss = { showDemoStudio = false },
                onNavigateToProactive = { navigateTo(VelaRoute.PROACTIVE) },
                onNavigateToChat = { routeId = VelaRoute.CHAT.id },
                onNavigateToControl = { navigateTo(VelaRoute.CONTROL); envTick++ },
            )
        }
        if (showSecondaryPeek) {
            SecondaryPeekBottomSheet(
                engine = secondaryEngine,
                controller = controller,
                state = state,
                onOpenControl = { navigateTo(VelaRoute.CONTROL); envTick++ },
                onDismiss = { showSecondaryPeek = false },
            )
        }
        if (modelPicker) ModalBottomSheet(onDismissRequest = { modelPicker = false }, containerColor = colors.surfaceCard) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("选择模型", style = MaterialTheme.typography.titleLarge)
                Text("当前：${model.ifBlank { "尚未设置" }}", color = colors.textSecondary)
                if (profiles.isEmpty()) Text("还没有保存的配置，可以先到模型设置添加。")
                profiles.forEach { profile ->
                    OutlinedButton(onClick = { useProfile(profile) }, enabled = !state.running, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(profile.name)
                            Text(profile.settings.model, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                TextButton(onClick = { modelPicker = false; routeId = VelaRoute.MODELS.id }) { Text("管理模型配置") }
                Spacer(Modifier.height(20.dp))
            }
        }
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = route == VelaRoute.CHAT && !onboardingOpen && tourTab != VelaRoute.CHAT,
            drawerContent = {
                VelaNavigationDrawerSheet(
                    state = state,
                    secondaryStatus = secondaryStatus,
                    search = search,
                    onSearchChange = { search = it },
                    filter = filter,
                    onFilterChange = { filter = it },
                    folderFilter = folderFilter,
                    onFolderFilterChange = { folderFilter = it },
                    managing = managing,
                    onToggleManaging = { managing = !managing; selectedIds = emptySet() },
                    selectedIds = selectedIds,
                    onToggleSelect = { id ->
                        val item = state.sessions.firstOrNull { it.id == id }
                        if (item?.status != SessionStatus.RUNNING) {
                            selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                        }
                    },
                    onSelectAll = { selectedIds = it },
                    onDeleteSelected = { deleteIds = it },
                    onNewChat = { controller.selectSession(null); routeId = VelaRoute.CHAT.id; uiScope.launch { drawer.close() } },
                    onOpenSession = { id -> controller.selectSession(id); routeId = VelaRoute.CHAT.id; uiScope.launch { drawer.close() } },
                    onPinSession = { s -> controller.organizeSession(s.id, s.title, s.folder, !s.pinned) },
                    onArchiveSession = { s -> controller.archiveSession(s.id, !s.archived) },
                    onDeleteSession = { s -> deleteIds = setOf(s.id) },
                    onOpenControl = { navigateTo(VelaRoute.CONTROL); envTick++; uiScope.launch { drawer.close() } },
                    onOpenAllFeatures = { navigateTo(VelaRoute.ALL_FEATURES); uiScope.launch { drawer.close() } },
                    onOpenSettings = { navigateTo(VelaRoute.SETTINGS); envTick++; uiScope.launch { drawer.close() } },
                    isDarkTheme = useDark,
                    onToggleTheme = {
                        val next = if (useDark) "light" else "dark"
                        controller.setAppearance(next)
                        appearance = next
                    },
                    serviceAvailability = serviceAvailability,
                )
            },
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(colors.bgCanvas)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                // UI 2.0 Flagship Minimal Top Header (only shown for Chat and sub-pages; Proactive/Files/Settings own their clean headers)
                if (route == VelaRoute.CHAT) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .onGloballyPositioned { spotlightMenuRect = it.boundsInRoot() }
                                .clickable { uiScope.launch { drawer.open() } }
                                .semantics { contentDescription = "打开对话列表" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("menu", color = colors.textPrimary, modifier = Modifier.size(21.dp))
                        }

                        val modelLabel = remember(model, thinking) {
                            val base = when {
                                model.isBlank() -> "选择模型"
                                model.contains("deepseek", ignoreCase = true) -> "DeepSeek"
                                else -> model.substringAfterLast('/').take(18)
                            }
                            if (model.isNotBlank() && thinking) "$base · 深度思考" else base
                        }
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { profiles = controller.modelProfiles(); modelPicker = true }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .semantics(mergeDescendants = true) {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = "当前模型 $modelLabel，点击切换"
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = modelLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                AgentGlyph("chevron_down", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .onGloballyPositioned { spotlightNewChatRect = it.boundsInRoot() }
                                .clickable { controller.selectSession(null); detail = -1 }
                                .semantics { contentDescription = "新对话" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("new", color = colors.textPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                } else if (!route.isPrimaryTab) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable { navigateBack() }
                                    .semantics { contentDescription = "返回" },
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentGlyph("back", color = colors.textPrimary, modifier = Modifier.size(21.dp))
                            }
                            Text(
                                text = route.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    }
                }

                // Live Secondary Display Micro-Status Strip in Chat (shown only when connected or running, zero duplicate text)
                if (route == VelaRoute.CHAT && (secondaryStatus.available || secondarySnapshot.runningTask || state.secondaryPracticeStatus.contains("正在"))) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                        VelaSecondaryBanner(
                            text = when {
                                secondarySnapshot.runningTask && secondarySnapshot.stepSummary.isNotBlank() ->
                                    "副屏 #${secondaryStatus.displayId} · ${secondarySnapshot.stepSummary}"
                                state.running && state.secondaryPracticeStatus.isNotBlank() -> state.secondaryPracticeStatus
                                else -> "后台副屏已就绪 · ${secondaryStatus.transport}"
                            },
                            actionLabel = if (secondaryStatus.available) "偷看" else "管理",
                            pulsing = state.running || secondarySnapshot.runningTask,
                            onAction = {
                                if (secondaryStatus.available) showSecondaryPeek = true
                                else routeId = VelaRoute.CONTROL.id
                            },
                        )
                    }
                }

                // Main Content Area with smooth native-like transitions
                Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { spotlightContentRect = it.boundsInRoot() }) {
                    AnimatedContent(
                        targetState = route,
                        transitionSpec = {
                            val tabSwitch = initialState.isPrimaryTab && targetState.isPrimaryTab
                            val enteringSubPage = !targetState.isPrimaryTab && (initialState.isPrimaryTab || !isNavigatingBack)
                            when {
                                tabSwitch -> {
                                    fadeIn(animationSpec = tween(durationMillis = 150)) togetherWith
                                        fadeOut(animationSpec = tween(durationMillis = 150))
                                }
                                enteringSubPage -> {
                                    (slideInHorizontally(
                                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                        initialOffsetX = { fullWidth -> (fullWidth * 0.18f).toInt() },
                                    ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                            targetOffsetX = { fullWidth -> -(fullWidth * 0.08f).toInt() },
                                        ) + fadeOut(animationSpec = tween(durationMillis = 180)))
                                }
                                else -> {
                                    (slideInHorizontally(
                                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                        initialOffsetX = { fullWidth -> -(fullWidth * 0.08f).toInt() },
                                    ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                            targetOffsetX = { fullWidth -> (fullWidth * 0.18f).toInt() },
                                        ) + fadeOut(animationSpec = tween(durationMillis = 180)))
                                }
                            }
                        },
                        label = "vela_route_transition",
                    ) { currentRoute ->
                        when (currentRoute) {
                        VelaRoute.CHAT -> Column(
                            Modifier
                                .fillMaxSize()
                                .padding(bottom = if (!imeVisible) 82.dp else 0.dp),
                        ) {
                            SessionWorkspace(
                                controller = controller,
                                state = state,
                                settings = settings,
                                onModel = { profiles = controller.modelProfiles(); modelPicker = true },
                                onPhone = { routeId = VelaRoute.CONTROL.id },
                                detail = detail,
                                onDetail = { detail = it },
                                onWorkspace = { workspacePicker = true },
                                onFiles = { id -> controller.chooseWorkspace(id); routeId = VelaRoute.FILES.id },
                                preferredSecondary = ownerProfile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY,
                                secondaryAvailable = secondaryStatus.available,
                                onToggleSecondary = {
                                    val next = if (ownerProfile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY) {
                                        ExecutionChannel.MAIN_SCREEN
                                    } else ExecutionChannel.SECONDARY_DISPLAY
                                    memoryStore.setPreferredChannel(next)
                                },
                                setupChecklist = setupChecklist,
                                onOpenMemory = { filesSegment = 1; navigateTo(VelaRoute.FILES) },
                                onOpenDemoStudio = { showDemoStudio = true },
                            )
                        }

                        VelaRoute.PROACTIVE -> Box(
                            Modifier
                                .fillMaxSize()
                                .padding(bottom = if (!imeVisible) 82.dp else 0.dp),
                        ) {
                            ProactiveHubScreen(
                            store = proactiveStore,
                            secondaryStatus = secondaryStatus,
                            onExecuteProposal = { proposal -> sendProactivePrompt(proposal.recommendedPrompt, ConversationMode.PHONE) },
                            history = notificationHistory,
                            adBlockShield = adBlockShield,
                            adFeedback = adFeedback,
                            feedback = feedbackLedger,
                            onOpenChat = { _, message -> sendProactivePrompt(message, ConversationMode.CHAT) },
                            summarizer = { records -> narrator.summarize(controller.loadSettings(), records) },
                            chatDelegate = proactiveResponder,
                            onTestNotification = { proactiveNotifications.notifyTestMessage() },
                            pendingFileWrite = state.pendingFileWrite,
                            onResolveFileWrite = { id, approved -> controller.resolveFileWrite(id, approved) },
                            phoneRunner = ProactivePhoneRunner { request, context, onQuestion, onStep, preferSecondary ->
                                controller.executeProactivePhoneTask(
                                    request = request,
                                    context = context,
                                    onStep = onStep,
                                    onQuestion = onQuestion,
                                    forceChannel = if (preferSecondary) ExecutionChannel.SECONDARY_DISPLAY else null,
                                )
                            },
                            quietHours = ownerProfile.quietHours,
                            preferredSecondary = ownerProfile.preferredChannel == ExecutionChannel.SECONDARY_DISPLAY,
                            onStopPhoneTask = { controller.stop("已停止手机操作") },
                            focusProposalId = requestedFocusProposal,
                            onFocusConsumed = { pendingProposal.value = null },
                            v05Controller = v05Controller,
                            onOpenMascot = { navigateTo(VelaRoute.MASCOT) },
                            onOpenAdShield = { navigateTo(VelaRoute.AD_SHIELD) },
                            onOpenNotifyApps = { navigateTo(VelaRoute.NOTIFY_APPS); envTick++ },
                            controller = controller,
                        )
                        }

                        VelaRoute.CONTROL -> PhoneControlScreen(
                            controller = controller,
                            state = state,
                            memoryStore = memoryStore,
                            secondaryEngine = secondaryEngine,
                            secondaryStatus = secondaryStatus,
                            onRefreshEnvironment = { envTick++ },
                            autoOpenChannelSettings = pendingOpenChannelSettings,
                            onAutoOpenChannelSettingsConsumed = { pendingOpenChannelSettings = false },
                            showPairingSuccess = pairingSuccessPending,
                            onPairingSuccessShown = { pairingSuccessPending = false },
                        )

                        VelaRoute.FILES -> FilesAndMemoryScreen(
                            controller = controller,
                            state = state,
                            memoryStore = memoryStore,
                            shortTermMemoryStore = shortTermMemoryStore,
                            feedbackTracker = feedbackTracker,
                            selectedSegment = filesSegment,
                            onSelectSegment = { filesSegment = it },
                            onCloseFiles = { routeId = VelaRoute.CHAT.id },
                            onDirtyChanged = { filesDirty = it },
                            onBackHandler = { filesBack = it },
                            onChooseWorkspace = { workspacePicker = true },
                            safetyDecisionTracker = safetyDecisionTracker,
                            safetyHabitAdvisor = safetyHabitAdvisor,
                            mailAccountStore = mailAccountStore,
                        )

                        VelaRoute.ALL_FEATURES -> VelaAllFeaturesScreen(
                            currentSession = state.sessions.firstOrNull { it.id == state.selectedSessionId },
                            pendingProactiveCount = proactiveSnapshot.pendingProposals.size,
                            secondaryAvailable = secondaryStatus.available,
                            onOpenCurrentChat = { navigateTo(VelaRoute.CHAT) },
                            onOpenSessionDetail = { routeId = VelaRoute.CHAT.id; detail = 0 },
                            onOpenProactive = { navigateTo(VelaRoute.PROACTIVE) },
                            onOpenControl = { navigateTo(VelaRoute.CONTROL); envTick++ },
                            onOpenFiles = { filesSegment = 0; navigateTo(VelaRoute.FILES) },
                            onOpenMemory = { filesSegment = 1; navigateTo(VelaRoute.FILES) },
                            onOpenModels = { navigateTo(VelaRoute.MODELS) },
                            onOpenAppearance = { navigateTo(VelaRoute.APPEARANCE) },
                            onOpenLogs = { navigateTo(VelaRoute.LOGS) },
                            onOpenSettings = { navigateTo(VelaRoute.SETTINGS); envTick++ },
                            onOpenDemoStudio = { showDemoStudio = true },
                        )

                        VelaRoute.SETTINGS -> VelaSettingsScreen(
                            state = state,
                            currentModel = model,
                            thinkingEnabled = thinking,
                            appearance = appearance,
                            activeWorkspaceName = state.workspaces.firstOrNull { it.id == state.activeWorkspaceId }?.name ?: "默认文件夹",
                            runLogSizeBytes = controller.runLogSize(),
                            ownerProfile = ownerProfile,
                            proactiveSnapshot = proactiveSnapshot,
                            secondaryStatus = secondaryStatus,
                            onOpenModels = { navigateTo(VelaRoute.MODELS) },
                            onOpenControl = { navigateTo(VelaRoute.CONTROL); envTick++ },
                            onOpenProactiveRules = { navigateTo(VelaRoute.PROACTIVE_RULES) },
                            onOpenWorkspaces = { navigateTo(VelaRoute.WORKSPACES) },
                            onOpenProfile = { navigateTo(VelaRoute.PROFILE) },
                            onOpenAppearance = { navigateTo(VelaRoute.APPEARANCE) },
                            onOpenLogs = { navigateTo(VelaRoute.LOGS) },
                            serviceAvailability = serviceAvailability,
                            onOpenDemoStudio = { showDemoStudio = true },
                            v05Controller = v05Controller,
                            onOpenMascot = { navigateTo(VelaRoute.MASCOT) },
                            onOpenAdShield = { navigateTo(VelaRoute.AD_SHIELD) },
                            onOpenNotifyApps = { navigateTo(VelaRoute.NOTIFY_APPS); envTick++ },
                            onOpenOnboarding = { onboardingStartStep = 0; onboardingOpen = true },
                            weChatConnected = weChatConnected,
                            mailConnected = mailConnected,
                            activeWatchCount = activeWatchCount,
                            onOpenWeChatAssistant = { weChatSheetOpen = true },
                            onOpenMonitor = { filesSegment = 1; navigateTo(VelaRoute.FILES) },
                            onResetTours = {
                                onboardingProgress = onboardingStore.resetAllTours()
                                tabTourStep = 0
                                Toast.makeText(context, "已重置，四个页面的导览会重新出现", Toast.LENGTH_SHORT).show()
                            },
                            onTourAnchors = { grid, beginner ->
                                if (grid != settingsGridRect) settingsGridRect = grid
                                if (beginner != settingsBeginnerRect) settingsBeginnerRect = beginner
                            },
                        )

                        VelaRoute.MODELS -> ModelConfigScreen(
                            state = state,
                            profiles = profiles,
                            endpoint = endpoint,
                            onEndpoint = { endpoint = it },
                            model = model,
                            onModel = { model = it },
                            key = key,
                            onKey = { key = it },
                            thinking = thinking,
                            onThinking = { thinking = it },
                            profileName = profileName,
                            onProfileName = { profileName = it.take(40) },
                            deepSeekState = modelPageDeepSeekState,
                            onDeepSeekSignIn = { deepSeekAccount?.startDeepSeekBrowserSignIn() },
                            onDeepSeekRefresh = { deepSeekAccount?.refreshDeepSeekAccountAndBalance() },
                            onDeepSeekSignOut = { deepSeekAccount?.signOutDeepSeekAccount() },
                            onDeepSeekCancelSignIn = { deepSeekAccount?.cancelDeepSeekSignIn() },
                            onDeepSeekOpenRecharge = {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://platform.deepseek.com/top_up")).apply {
                                        addCategory(Intent.CATEGORY_BROWSABLE)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            onUseProfile = useProfile,
                            onDeleteProfile = { profile ->
                                controller.removeModelProfile(profile.id)
                                profiles = controller.modelProfiles()
                            },
                            onSave = { draft ->
                                endpoint = draft.endpoint
                                model = draft.model
                                key = draft.apiKey
                                thinking = draft.thinking
                                controller.saveSettings(draft)
                            },
                            onSaveProfile = { name, draft ->
                                endpoint = draft.endpoint
                                model = draft.model
                                key = draft.apiKey
                                thinking = draft.thinking
                                if (controller.saveModelProfile(name, draft)) {
                                    profiles = controller.modelProfiles()
                                    profileName = ""
                                }
                            },
                            onTest = { draft ->
                                endpoint = draft.endpoint
                                model = draft.model
                                key = draft.apiKey
                                thinking = draft.thinking
                                if (controller.saveSettings(draft)) controller.testModel(draft)
                            },
                            statusMessage = state.status,
                        )

                        VelaRoute.APPEARANCE -> AppearanceSettingsContent(
                            appearance = appearance,
                            onSelect = { controller.setAppearance(it); appearance = it },
                        )

                        VelaRoute.LOGS -> RunLogsContent(
                            controller = controller,
                            state = state,
                            onExport = { exportLogs.launch("PhoneAgent-运行日志.jsonl") },
                        )

                        VelaRoute.MASCOT -> MascotSettingsScreen(controller = v05Controller)

                        VelaRoute.AD_SHIELD -> AdShieldScreen(controller = v05Controller)

                        VelaRoute.NOTIFY_APPS -> NotificationAppsScreen(store = proactiveStore)

                        VelaRoute.PROFILE -> ProfileSettingsScreen(memoryStore = memoryStore)

                        VelaRoute.PROACTIVE_RULES -> ProactiveSettingsScreen(
                            store = proactiveStore,
                            onTestNotification = { proactiveNotifications.notifyTestMessage() },
                            quietHours = ownerProfile.quietHours,
                            feedback = feedbackLedger,
                            onRunRecon = { ProactiveRuntime.runReconNow(context) },
                            onOpenMascot = { navigateTo(VelaRoute.MASCOT) },
                            onOpenAdShield = { navigateTo(VelaRoute.AD_SHIELD) },
                            onOpenNotifyApps = { navigateTo(VelaRoute.NOTIFY_APPS); envTick++ },
                        )

                        VelaRoute.WORKSPACES -> WorkspaceSettingsScreen(controller = controller, state = state)
                        }
                    }

                    // Floating Liquid Glass 4-Tab Nav Bar (overlay so content naturally scrolls beneath)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = route.isPrimaryTab && !imeVisible,
                        enter = fadeIn(animationSpec = tween(durationMillis = 180)),
                        exit = fadeOut(animationSpec = tween(durationMillis = 140)),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        Box(Modifier.fillMaxWidth().onGloballyPositioned { spotlightNavRect = it.boundsInRoot() }) {
                            VelaFloatingGlassNavBar(
                                destinations = listOf(
                                    VelaNavDestination(VelaRoute.CHAT.id, "对话", "chat"),
                                    VelaNavDestination(VelaRoute.PROACTIVE.id, "主动", "spark", badgeCount = proactiveSnapshot.pendingProposals.size),
                                    VelaNavDestination(VelaRoute.FILES.id, "文件", "folder"),
                                    VelaNavDestination(VelaRoute.SETTINGS.id, "设置", "settings"),
                                ),
                                selectedId = route.id,
                                onSelect = { targetId ->
                                    if (!filesDirty) {
                                        if (targetId == VelaRoute.CHAT.id && routeId == VelaRoute.CHAT.id) {
                                            val current = state.sessions.firstOrNull { it.id == state.selectedSessionId }
                                            if (current?.fileChatDirectory != null && current.messages.isEmpty() && current.tasks.isEmpty()) {
                                                controller.deleteSession(current.id)
                                                controller.selectSession(null)
                                            }
                                        }
                                        routeId = targetId
                                        if (targetId == VelaRoute.SETTINGS.id) envTick++
                                    } else {
                                        Toast.makeText(context, "请先保存或放弃当前文件的修改", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        if (tourTab != null && tourCopy != null && tourTarget.width > 0f && tourTotal > 0) {
            VelaTabTourCoachmark(
                step = tabTourStep.coerceIn(0, tourTotal - 1),
                total = tourTotal,
                copy = tourCopy,
                target = tourTarget,
                onAdvance = advanceTour,
                onSkip = skipTour,
            )
        }
        if (weChatSheetOpen) {
            WeChatClawBotSheet(
                onDismiss = {
                    weChatSheetOpen = false
                    weChatTick++
                },
            )
        }
        if (onboardingOpen) {
            VelaOnboardingScreen(
                startStep = onboardingStartStep,
                deepSeekSignedIn = deepSeekState.signedIn,
                deepSeekBusy = deepSeekState.busy,
                deepSeekWaiting = deepSeekState.status == DeepSeekSignInStatus.WAITING_BROWSER,
                deepSeekError = deepSeekState.error,
                secondaryAvailable = secondaryStatus.available,
                onDeepSeekSignIn = { deepSeekAccount?.startDeepSeekBrowserSignIn() },
                onDeepSeekCancelSignIn = { deepSeekAccount?.cancelDeepSeekSignIn() },
                onSaveCustomKey = { customKey ->
                    val targetEndpoint = endpoint.ifBlank { "https://api.deepseek.com" }
                    val targetModel = model.ifBlank { "deepseek-chat" }
                    endpoint = targetEndpoint
                    model = targetModel
                    key = customKey
                    controller.saveSettings(ModelSettings(targetEndpoint, targetModel, customKey, thinking))
                },
                onSkipSecondary = {
                    onboardingProgress = onboardingStore.skipSecondaryGuide()
                    memoryStore.setPreferredChannel(ExecutionChannel.MAIN_SCREEN)
                },
                onStartPairingDiscovery = { secondaryEngine.startWirelessPairingDiscovery() },
                onGoPairing = {
                    secondaryEngine.startWirelessPairingDiscovery()
                    pendingOpenChannelSettings = true
                    returnToOnboardingAfterPairing = true
                    onboardingOpen = false
                    navigateTo(VelaRoute.CONTROL)
                    envTick++
                },
                onOpenWeChatAssistant = { weChatSheetOpen = true },
                onQuickTask = handleOnboardingQuickTask,
                onComplete = finishOnboarding,
                onClose = {
                    onboardingProgress = onboardingStore.dismiss()
                    onboardingOpen = false
                },
            )
        }
        }
    }
}

@Composable
private fun AppearanceSettingsContent(appearance: String, onSelect: (String) -> Unit) {
    val colors = VelaThemeTokens.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        VelaCard {
            Text("选择你喜欢的外观", style = MaterialTheme.typography.titleMedium)
            Text("浅色是干净的瓷白色，深色是护眼的黑曜色；选好立刻生效，也会一直记住。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.selectableGroup(),
            ) {
                listOf("system" to "跟随系统", "light" to "浅色 · 极净瓷白", "dark" to "深色 · 黑曜深墨").forEach { (value, label) ->
                    val selected = appearance == value
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, if (selected) colors.brandPrimary.copy(alpha = 0.45f) else colors.outlineSubtle),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 54.dp)
                                .selectable(selected = selected, onClick = { onSelect(value) }, role = Role.RadioButton)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RunLogsContent(controller: AgentController, state: AgentState, onExport: () -> Unit) {
    val savedLogs by produceState(initialValue = emptyList<String>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { controller.recentRunLogs().asReversed() }
    }
    val colors = VelaThemeTokens.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        VelaCard {
            Text("保存在手机的运行日志", style = MaterialTheme.typography.titleMedium)
            Text("每一步的观察、决策、提交状态和服务连接都会自动记下，最多保留 14 天、约 2 MB。不会记录密钥、你输入的内容、思考过程或截图。", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Text("现在大约占 ${formatLogBytes(controller.runLogSize())}", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            controller.runLogError()?.let { Text(it, color = colors.danger) }
            OutlinedButton(onClick = onExport, enabled = !state.running, shape = RoundedCornerShape(999.dp)) { Text("导出运行记录") }
            Text("本次运行详情", style = MaterialTheme.typography.titleSmall)
            if (state.logs.isEmpty()) Text("执行任务后，这里显示最近步骤和错误信息。", color = colors.textSecondary)
            state.logs.asReversed().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { controller.clearLogs() }, enabled = !state.running) { Text("清空本次显示") }
            HorizontalDivider(color = colors.outlineSubtle)
            Text("最近记下的运行事件", style = MaterialTheme.typography.titleSmall)
            savedLogs.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
        }
    }
}

private fun formatLogBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes > 0 -> "不到 1 KB"
    else -> "0 KB"
}


private fun measureChatComposerRects(
    content: Rect,
    density: androidx.compose.ui.unit.Density,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    labelMedium: TextStyle,
    labelSmall: TextStyle,
    globalModeLabel: String,
    secondaryReady: Boolean,
    preferredSecondary: Boolean,
): Pair<Rect, Rect> {
    if (content.width <= 0f) return Rect.Zero to Rect.Zero
    return with(density) {
        fun textWidth(text: String, style: TextStyle): Float =
            textMeasurer.measure(text = text, style = style, maxLines = 1, softWrap = false).size.width.toFloat()
        val attachW = 9.dp.toPx() + 13.dp.toPx() + 3.dp.toPx() + textWidth("附件", labelMedium) + 9.dp.toPx()
        val globalW = 6.dp.toPx() + 12.dp.toPx() + 3.dp.toPx() +
            textWidth("全局权限 · $globalModeLabel", labelSmall.copy(fontWeight = FontWeight.SemiBold)) + 6.dp.toPx()
        val secondaryLabel = when {
            preferredSecondary && secondaryReady -> "副屏 · 就绪"
            preferredSecondary -> "副屏 · 开"
            else -> "副屏 · 关"
        }
        val secondaryW = 6.dp.toPx() + 13.dp.toPx() + 3.dp.toPx() +
            textWidth(secondaryLabel, labelSmall.copy(fontWeight = FontWeight.Medium)) + 6.dp.toPx()
        val gap = 5.dp.toPx()
        val startX = content.left + 26.dp.toPx()
        val attachLeft = startX
        val globalLeft = attachLeft + attachW + gap
        val secondaryLeft = globalLeft + globalW + gap
        val toolBottom = content.bottom - 100.dp.toPx()
        val toolTop = toolBottom - 34.dp.toPx()
        val leftRect = Rect(attachLeft, toolTop, globalLeft + globalW, toolBottom)
        val secondaryRect = Rect(secondaryLeft, toolTop, secondaryLeft + secondaryW, toolBottom)
        leftRect to secondaryRect
    }
}
