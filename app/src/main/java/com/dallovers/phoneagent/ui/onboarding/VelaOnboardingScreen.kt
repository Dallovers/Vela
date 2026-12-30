package com.dallovers.phoneagent.ui.onboarding

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.R
import com.dallovers.phoneagent.autonomy.NotificationAdClassifier
import com.dallovers.phoneagent.autonomy.NotificationDecision
import com.dallovers.phoneagent.autonomy.NotificationExcerptFormatter
import com.dallovers.phoneagent.autonomy.OpenClawPhoneIntentRouter
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import com.dallovers.phoneagent.ui.components.QuickPermission
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaLiquidGlassSurface
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.components.isQuickPermissionReady
import com.dallovers.phoneagent.ui.components.openQuickPermissionPage
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class OnboardingQuickTask {
    CHECK_HOMEWORK,
    OPEN_MASCOT,
    BIND_WECHAT,
}

private const val ONBOARDING_STEP_COUNT = 7

private val STEP_TITLES = listOf(
    "先试试原地派活",
    "功能全景",
    "OpenClaw 微信助手",
    "连上 DeepSeek 大脑",
    "开启核心权限",
    "解锁后台副屏",
    "马上试一句",
)

private val STEP_NEXT_LABELS = listOf(
    "下一步：看看能做什么",
    "下一步：认识微信助手",
    "下一步：连上 DeepSeek",
    "下一步：开启核心权限",
    "下一步：解锁后台副屏",
    "下一步：马上试一句",
    "开始使用 Vela",
)

@Composable
fun VelaOnboardingScreen(
    startStep: Int = 0,
    deepSeekSignedIn: Boolean,
    deepSeekBusy: Boolean,
    deepSeekWaiting: Boolean,
    deepSeekError: String?,
    secondaryAvailable: Boolean,
    onDeepSeekSignIn: () -> Unit,
    onDeepSeekCancelSignIn: () -> Unit,
    onSaveCustomKey: (String) -> Unit,
    onSkipSecondary: () -> Unit,
    onStartPairingDiscovery: () -> Unit,
    onGoPairing: () -> Unit,
    onOpenWeChatAssistant: () -> Unit = {},
    onQuickTask: (OnboardingQuickTask) -> Unit,
    onComplete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var step by rememberSaveable { mutableStateOf(startStep.coerceIn(0, ONBOARDING_STEP_COUNT - 1)) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var zoomRequest by remember { mutableStateOf<Pair<Int, String>?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = true) {
        if (zoomRequest != null) {
            zoomRequest = null
        } else if (step > 0) {
            step -= 1
        } else {
            onClose()
        }
    }

    Box(modifier.fillMaxSize().background(colors.bgCanvas)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Header: step title, counter, close and six-segment progress.
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Vela 新手引导 · ${step + 1}/$ONBOARDING_STEP_COUNT",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary,
                        )
                        Text(
                            text = STEP_TITLES[step],
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onClose() }
                            .semantics { contentDescription = "关闭新手引导" },
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    repeat(ONBOARDING_STEP_COUNT) { index ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (index <= step) colors.accentBlue else colors.outlineSubtle),
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (step) {
                    0 -> StepOneNailong(
                        onNext = { step = 1 },
                    )
                    1 -> StepTwoSandbox(
                        onNext = { step = 2 },
                    )
                    2 -> StepOpenClaw(
                        onBindWeChat = onOpenWeChatAssistant,
                        onBack = { step = 1 },
                        onNext = { step = 3 },
                    )
                    3 -> StepThreeDeepSeek(
                        deepSeekSignedIn = deepSeekSignedIn,
                        deepSeekBusy = deepSeekBusy,
                        deepSeekWaiting = deepSeekWaiting,
                        deepSeekError = deepSeekError,
                        onDeepSeekSignIn = onDeepSeekSignIn,
                        onDeepSeekCancelSignIn = onDeepSeekCancelSignIn,
                        onSaveCustomKey = onSaveCustomKey,
                        onBack = { step = 2 },
                        onNext = { step = 4 },
                    )
                    4 -> StepFourPermissions(
                        resumeTick = resumeTick,
                        onZoom = { res, label -> zoomRequest = res to label },
                        onBack = { step = 3 },
                        onNext = { step = 5 },
                    )
                    5 -> StepFiveSecondary(
                        resumeTick = resumeTick,
                        secondaryAvailable = secondaryAvailable,
                        onZoom = { res, label -> zoomRequest = res to label },
                        onBack = { step = 4 },
                        onNext = { step = 6 },
                        onSkipSecondary = {
                            onSkipSecondary()
                            step = 6
                        },
                        onOpenDeveloperOptions = {
                            onStartPairingDiscovery()
                            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                .onFailure { Toast.makeText(context, "打不开开发者选项，请在系统设置里搜索「开发者选项」", Toast.LENGTH_LONG).show() }
                        },
                        onGoPairing = onGoPairing,
                    )
                    else -> StepSixStart(
                        onBack = { step = 5 },
                        onQuickTask = onQuickTask,
                        onComplete = onComplete,
                    )
                }
            }
        }

        zoomRequest?.let { (resId, label) ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable(role = Role.Button) { zoomRequest = null }
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(resId),
                    contentDescription = label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp)),
                )
                Text(
                    text = "点一下关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun OnboardingCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceCard,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun OnboardingFooter(
    step: Int,
    nextEnabled: Boolean = true,
    onBack: (() -> Unit)? = null,
    onNext: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onBack != null && step > 0) {
            Text(
                text = "上一步",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
            )
        }
        VelaCapsuleButton(
            text = STEP_NEXT_LABELS[step],
            onClick = onNext,
            enabled = nextEnabled,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------------------
// Step 1 · real nailong interactive try-out
// ---------------------------------------------------------------------------

private fun loadNailongFrames(context: Context): List<androidx.compose.ui.graphics.ImageBitmap> = runCatching {
    context.assets.open("mascot/nailong/spritesheet.webp").use { input ->
        val sheet = BitmapFactory.decodeStream(input) ?: return@use emptyList()
        val cellW = (sheet.width / 8).coerceAtLeast(1)
        val cellH = (sheet.height / 11).coerceAtLeast(1)
        (0 until 4).map { col ->
            android.graphics.Bitmap.createBitmap(sheet, col * cellW, 0, cellW, cellH).asImageBitmap()
        }
    }
}.getOrDefault(emptyList())

@Composable
private fun StepOneNailong(onNext: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val frames by produceState(initialValue = emptyList<androidx.compose.ui.graphics.ImageBitmap>()) {
        value = withContext(Dispatchers.IO) { loadNailongFrames(context) }
    }
    var petted by rememberSaveable { mutableStateOf(false) }
    var frameIndex by remember { mutableIntStateOf(0) }
    var petPulse by remember { mutableIntStateOf(0) }
    var sentPulse by remember { mutableIntStateOf(0) }
    var replyVisible by remember { mutableStateOf(false) }
    var secondaryPreferred by rememberSaveable { mutableStateOf(true) }
    val bounce = remember { Animatable(1f) }

    LaunchedEffect(petPulse) {
        if (petPulse == 0) return@LaunchedEffect
        bounce.snapTo(1f)
        launch {
            bounce.animateTo(1.08f, tween(durationMillis = 90))
            bounce.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMediumLow))
        }
        if (frames.size > 1) {
            repeat(2) {
                for (index in frames.indices) {
                    frameIndex = index
                    delay(85)
                }
            }
            frameIndex = 0
        }
    }
    LaunchedEffect(petted, sentPulse, secondaryPreferred) {
        if (!petted) {
            replyVisible = false
            return@LaunchedEffect
        }
        replyVisible = false
        delay(240)
        replyVisible = true
    }

    Column(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(214.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(196.dp)
                    .clip(CircleShape)
                    .background(colors.accentBlueContainer.copy(alpha = if (colors.isDark) 0.55f else 0.7f)),
            )
            if (frames.isNotEmpty()) {
                Image(
                    bitmap = frames[frameIndex.coerceIn(frames.indices)],
                    contentDescription = "小奶龙",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(176.dp)
                        .graphicsLayer {
                            scaleX = bounce.value
                            scaleY = bounce.value
                        }
                        .clickable(role = Role.Button) {
                            petted = true
                            petPulse += 1
                            sentPulse += 1
                        },
                )
            } else {
                Text(
                    text = "小奶龙正在赶来…",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
        Text(
            text = if (petted) "小奶龙已就位" else "点一下小奶龙试试",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = if (petted) "看，它就在原地弹出输入条，不用跳去别的 App" else "在任意界面，点它就能原地派活",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )

        AnimatedVisibility(
            visible = petted,
            enter = fadeIn(tween(180)) + expandVertically(tween(220)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VelaLiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    shadowElevation = 12.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "帮我查一下学习通作业",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(colors.brandPrimary)
                                    .clickable(role = Role.Button) { sentPulse += 1 },
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentGlyph("send", color = colors.onBrandPrimary, modifier = Modifier.size(14.dp))
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MiniChannelPill(
                                label = "副屏",
                                selected = secondaryPreferred,
                                onClick = {
                                    secondaryPreferred = true
                                    sentPulse += 1
                                },
                            )
                            MiniChannelPill(
                                label = "主屏",
                                selected = !secondaryPreferred,
                                onClick = {
                                    secondaryPreferred = false
                                    sentPulse += 1
                                },
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = if (secondaryPreferred) "不抢当前屏幕" else "会先切屏代办",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = replyVisible,
                    enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(150)),
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colors.surfaceCard,
                        border = BorderStroke(1.dp, colors.outlineSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "小奶龙",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                            Text(
                                text = if (secondaryPreferred) {
                                    "收到，我去后台副屏查学习通，不抢你正在看的屏幕。"
                                } else {
                                    "好，我先切到主屏帮你查，办完再切回来。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.accentBlueContainer,
                            ) {
                                Text(
                                    text = "学习通 · 查到 1 份高数作业（今晚 23:59 截止）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onAccentBlueContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    OnboardingFooter(step = 0, onNext = onNext)
    }
}

@Composable
private fun MiniChannelPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) colors.accentBlueContainer else colors.surfaceElevated,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.onAccentBlueContainer else colors.textSecondary,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// Step 2 · interactive feature & terminology sandbox
// ---------------------------------------------------------------------------

private data class GuidePage(
    val resId: Int,
    val tab: String,
    val caption: String,
)

@Composable
private fun StepTwoSandbox(onNext: () -> Unit) {
    val colors = VelaThemeTokens.colors
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var replayTick by remember { mutableIntStateOf(0) }
    val router = remember { OpenClawPhoneIntentRouter() }
    val secondaryDecision = remember { router.parse("去学习通看作业", weChatInForeground = false, secondaryReady = true) }
    val primaryDecision = remember { router.parse("在主屏去学习通看作业", weChatInForeground = false, secondaryReady = true) }
    val blockedDecision = remember { router.parse("帮我打开微信给同学发消息", weChatInForeground = false, secondaryReady = true) }
    val deferredDecision = remember { router.parse("去学习通看作业", weChatInForeground = true, secondaryReady = true) }
    val notificationExcerpt = remember {
        NotificationExcerptFormatter().format(
            appName = "菜鸟驿站",
            packageName = "com.cainiao.wireless",
            title = "取件提醒",
            content = "您的快递已到，取件码 12-3-4567，菜鸟驿站求实店，请及时取件。",
        )
    }
    val adDecision = remember {
        NotificationAdClassifier().classify(
            ProactiveSignal(
                source = SignalSource.NOTIFICATION,
                sourceApp = "某电商",
                sourceLabel = "某电商",
                title = "限时秒杀",
                content = "全场低至 1 折，立即抢购，错过再等一年！",
                dedupKey = "onboarding_ad_sample",
            ),
        )
    }
    val adText = if (adDecision.decision == NotificationDecision.AD_BLOCK) adDecision.reason else "推广消息会先收起"
    val stage = rememberDemoStage(key = mode to replayTick)
    val usedDecision = if (mode == 0) secondaryDecision else primaryDecision

    Column(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Comparison card A · background secondary display vs main screen execution
        OnboardingCard {
            Text(
                text = "什么是「后台副屏」？",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            VelaSegmentedControl(
                options = listOf("后台副屏", "主屏执行"),
                selectedIndex = mode,
                onSelect = { index ->
                    if (index != mode) {
                        mode = index
                        replayTick += 1
                    }
                },
            )
            if (mode == 0) {
                SecondaryDisplayDemo(stage = stage)
            } else {
                PrimaryDisplayDemo(stage = stage)
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceElevated,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (mode == 0) {
                        "「${usedDecision.confirmation.ifBlank { "这就帮你在后台处理。" }}」主屏继续刷 B 站，副屏在后台查完。"
                    } else {
                        "「${usedDecision.confirmation.ifBlank { "这就帮你在主屏处理。" }}」不连副屏也能用，只是会先切走当前页面。"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }

        // Comparison card B · Proactive center + WeChat safety boundary
        OnboardingCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "主动中心会帮你盯着",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated) {
                    Text(
                        text = "真实通知摘录",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.surfaceElevated,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceCard),
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("bell", color = colors.accentBlue, modifier = Modifier.size(14.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = notificationExcerpt.headline,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = notificationExcerpt.excerpt,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        notificationExcerpt.keyFacts.forEach { fact ->
                            Surface(shape = RoundedCornerShape(999.dp), color = colors.accentBlueContainer) {
                                Text(
                                    text = fact,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.onAccentBlueContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AgentGlyph("shield", color = colors.textSecondary, modifier = Modifier.size(13.dp))
                        Text(
                            text = "广告盾：$adText",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BoundaryPanel(
                    modifier = Modifier.weight(1f),
                    container = colors.dangerContainer,
                    badgeGlyph = "close",
                    badgeColor = colors.danger,
                    badgeTint = Color.White,
                    title = "绝不自动操控微信/金融",
                    titleColor = colors.danger,
                    body = "防风控：不点、不截屏、不代发",
                    quote = blockedDecision.confirmation.ifBlank { "微信不能自动操作，可以帮你写好内容自己发。" },
                    quoteColor = colors.danger,
                )
                BoundaryPanel(
                    modifier = Modifier.weight(1f),
                    container = colors.accentBlueContainer,
                    badgeGlyph = "check",
                    badgeColor = colors.accentBlue,
                    badgeTint = Color.White,
                    title = "微信助手发一句就行",
                    titleColor = colors.onAccentBlueContainer,
                    body = "给助手发消息 → 切出微信 → 副屏办完回传",
                    quote = deferredDecision.confirmation.ifBlank { "你现在在微信里，我先不碰屏幕，等你退出再帮你办。" },
                    quoteColor = colors.onAccentBlueContainer,
                )
            }
        }
    }
    OnboardingFooter(step = 1, onBack = null, onNext = onNext)
    }
}

@Composable
private fun BoundaryPanel(
    modifier: Modifier,
    container: Color,
    badgeGlyph: String,
    badgeColor: Color,
    badgeTint: Color,
    title: String,
    titleColor: Color,
    body: String,
    quote: String,
    quoteColor: Color,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = container,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier.size(18.dp).clip(CircleShape).background(badgeColor),
                    contentAlignment = Alignment.Center,
                ) {
                    AgentGlyph(badgeGlyph, color = badgeTint, modifier = Modifier.size(10.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 2,
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = VelaThemeTokens.colors.textPrimary,
            )
            Text(
                text = "「$quote」",
                style = MaterialTheme.typography.labelSmall,
                color = quoteColor,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun rememberDemoStage(key: Any): Int {
    var stage by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key) {
        stage = 0
        delay(420)
        stage = 1
        delay(620)
        stage = 2
        delay(520)
        stage = 3
    }
    return stage
}

@Composable
private fun SecondaryDisplayDemo(stage: Int) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth().height(172.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Left · current main screen stays untouched
        Surface(
            modifier = Modifier.weight(1f).height(172.dp),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceElevated,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(colors.textSecondary))
                    Text(
                        text = "你正在刷 B 站",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (colors.isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center,
                ) {
                    AgentGlyph("play", color = colors.textSecondary, modifier = Modifier.size(20.dp))
                }
                Text(
                    text = "视频继续播放",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.outlineSubtle),
                )
            }
        }
        // Right · translucent mini secondary display appears and works in background
        VelaLiquidGlassSurface(
            modifier = Modifier.weight(1f).height(172.dp),
            shape = RoundedCornerShape(16.dp),
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accentBlue))
                    Text(
                        text = "后台副屏",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentBlue,
                        maxLines = 1,
                    )
                }
                Text(
                    text = when (stage) {
                        0 -> "正在后台打开学习通…"
                        1 -> "进入作业列表…"
                        2 -> "查到 1 份高数作业"
                        else -> "查到 1 份高数作业"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (stage >= 2) FontWeight.SemiBold else FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 2,
                )
                AnimatedVisibility(
                    visible = stage >= 2,
                    enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Surface(shape = RoundedCornerShape(9.dp), color = colors.accentBlueContainer) {
                            Text(
                                text = "高数作业 · 第3章",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onAccentBlueContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(colors.warning))
                            Text(
                                text = "今晚 23:59 截止",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.warning,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrimaryDisplayDemo(stage: Int) {
    val colors = VelaThemeTokens.colors
    Surface(
        modifier = Modifier.fillMaxWidth().height(172.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "当前屏幕：刷 B 站",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
                AgentGlyph("chevron_down", color = colors.textSecondary, modifier = Modifier.size(11.dp))
                Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceCard) {
                    Text(
                        text = "切到学习通",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceCard,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = when (stage) {
                            0 -> "正在切换到学习通…"
                            1 -> "主屏暂时由 Vela 代办…"
                            2 -> "查到 1 份高数作业"
                            else -> "办完自动回到原来的页面"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    if (stage >= 2) {
                        AnimatedVisibility(visible = true, enter = fadeIn(tween(160))) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(shape = RoundedCornerShape(9.dp), color = colors.accentBlueContainer) {
                                    Text(
                                        text = "高数作业 · 第3章",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onAccentBlueContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                    )
                                }
                                Text(
                                    text = "今晚 23:59 截止",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.warning,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (stage == 3) {
                        Text(
                            text = "不需要连副屏也能完成",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Step 3 · OpenClaw 微信官方助手
// ---------------------------------------------------------------------------

@Composable
private fun StepOpenClaw(
    onBindWeChat: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 6.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OnboardingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.accentBlueContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        AgentGlyph("chat", color = colors.accentBlue, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "OpenClaw 微信官方助手",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "把 Vela 加进微信，像发消息一样派活",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceElevated,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "怎么用",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "在「设置」首屏点「微信助手」，用微信扫码，10 秒就能绑定。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                Text(
                    text = "能帮你做什么",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                OpenClawCapabilityRow(
                    glyph = "file",
                    title = "发来就能看懂",
                    body = "中文 PDF、截图、长语音、考试安排，直接发进微信，Vela 帮你看懂并提炼重点。",
                )
                OpenClawCapabilityRow(
                    glyph = "bell",
                    title = "零触屏写日历",
                    body = "不用亮屏点来点去，后台直接把考试和日程写进手机日历。",
                )
                OpenClawCapabilityRow(
                    glyph = "search",
                    title = "帮你盯着学校网站",
                    body = "定时看一眼教务处和学院公告，有更新第一时间告诉你。",
                )
                OpenClawCapabilityRow(
                    glyph = "phone",
                    title = "还能遥控去干活",
                    body = "学习通打卡、美团点单这类事，也可以直接发一句让它去办。",
                )
            }
            OnboardingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AgentGlyph("shield", color = colors.accentBlue, modifier = Modifier.size(18.dp))
                    Text(
                        text = "为什么 0 风控",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                }
                OpenClawSafetyRow(text = "绝不自动操控微信，也绝不碰银行和支付 App")
                OpenClawSafetyRow(text = "你在微信里派活时，它会等你切出微信后再开始")
                OpenClawSafetyRow(text = "在后台副屏默默办完，结果自动发回微信")
                VelaCapsuleButton(
                    text = "去扫码绑定微信助手",
                    onClick = onBindWeChat,
                    glyph = "chat",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        OnboardingFooter(step = 2, onBack = onBack, onNext = onNext)
    }
}

@Composable
private fun OpenClawCapabilityRow(
    glyph: String,
    title: String,
    body: String,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(26.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accentBlueContainer),
            contentAlignment = Alignment.Center,
        ) {
            AgentGlyph(glyph, color = colors.accentBlue, modifier = Modifier.size(13.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun OpenClawSafetyRow(text: String) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AgentGlyph("check", color = colors.accentBlue, modifier = Modifier.size(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------------------
// Step 4 · DeepSeek account or custom key
// ---------------------------------------------------------------------------

@Composable
private fun StepThreeDeepSeek(
    deepSeekSignedIn: Boolean,
    deepSeekBusy: Boolean,
    deepSeekWaiting: Boolean,
    deepSeekError: String?,
    onDeepSeekSignIn: () -> Unit,
    onDeepSeekCancelSignIn: () -> Unit,
    onSaveCustomKey: (String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    var showCustom by rememberSaveable { mutableStateOf(false) }
    var customKey by rememberSaveable { mutableStateOf("") }
    var customSaved by rememberSaveable { mutableStateOf(false) }
    val connected = deepSeekSignedIn || customSaved

    Column(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (deepSeekSignedIn) {
            OnboardingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BlueCheckBadge(size = 30)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "已连上 DeepSeek",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "对话和主动提醒会自动用上你的账号",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        } else {
            OnboardingCard {
                Text(
                    text = "用 DeepSeek 账号登录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "在浏览器里登录，密码不经过 Vela；登录成功后自动亮起蓝勾。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                VelaCapsuleButton(
                    text = when {
                        deepSeekWaiting -> "请在浏览器里完成登录…"
                        deepSeekBusy -> "正在连接…"
                        else -> "一键登录 DeepSeek"
                    },
                    onClick = onDeepSeekSignIn,
                    enabled = !deepSeekBusy && !deepSeekWaiting,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (deepSeekWaiting) {
                    Text(
                        text = "取消登录",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onDeepSeekCancelSignIn)
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
                deepSeekError?.takeIf { it.isNotBlank() }?.let { error ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.dangerContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (showCustom) "收起自定义密钥" else "改用自定义 API Key",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.accentBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) { showCustom = !showCustom }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "先跳过",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onNext)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                }
            }
            AnimatedVisibility(
                visible = showCustom && !customSaved,
                enter = fadeIn(tween(160)) + expandVertically(tween(200)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(150)),
            ) {
                OnboardingCard {
                    VelaGroupedField(
                        value = customKey,
                        onValueChange = { customKey = it.trim().take(200) },
                        placeholder = "sk-…",
                        label = "API Key",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Text(
                        text = "密钥只加密保存在这台手机里",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    VelaCapsuleButton(
                        text = "保存密钥并继续",
                        onClick = {
                            if (customKey.isNotBlank()) {
                                onSaveCustomKey(customKey)
                                customSaved = true
                                showCustom = false
                            }
                        },
                        enabled = customKey.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (customSaved && !deepSeekSignedIn) {
            OnboardingCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BlueCheckBadge(size = 30)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "已填入自定义 API Key",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "已保存到「模型与账号」，可以直接开始对话",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                Text(
                    text = "重新填写",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accentBlue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            customSaved = false
                            showCustom = true
                        }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
        }
    }
    OnboardingFooter(step = 2, nextEnabled = connected, onBack = onBack, onNext = onNext)
    }
}

@Composable
private fun BlueCheckBadge(size: Int = 24) {
    val colors = VelaThemeTokens.colors
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(colors.accentBlue),
        contentAlignment = Alignment.Center,
    ) {
        AgentGlyph("check", color = Color.White, modifier = Modifier.size((size * 0.55f).dp))
    }
}

// ---------------------------------------------------------------------------
// Step 4 · core permissions with real annotated OPPO screenshots
// ---------------------------------------------------------------------------

@Composable
private fun StepFourPermissions(
    resumeTick: Int,
    onZoom: (Int, String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = remember {
        listOf(
            GuidePage(R.drawable.guide_real_oppo_accessibility, "① 无障碍", "已下载的应用 → Vela 操作服务"),
            GuidePage(R.drawable.guide_real_oppo_notification, "② 通知使用权", "设备和应用通知 → 允许通知访问"),
        )
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val accessibilityReady = remember(resumeTick) { context.isQuickPermissionReady(QuickPermission.ACCESSIBILITY) }
    val listenerReady = remember(resumeTick) { context.isQuickPermissionReady(QuickPermission.NOTIFICATION_LISTENER) }
    val batteryReady = remember(resumeTick) { context.isQuickPermissionReady(QuickPermission.BATTERY) }

    Column(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            pages.forEachIndexed { index, page ->
                val selected = pagerState.currentPage == index
                Surface(
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) colors.brandPrimary else colors.surfaceElevated,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = page.tab,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) colors.onBrandPrimary else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                    )
                }
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(320.dp),
            pageSpacing = 12.dp,
        ) { pageIndex ->
            val page = pages[pageIndex]
            Surface(
                onClick = { onZoom(page.resId, page.caption) },
                shape = RoundedCornerShape(20.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.outlineSubtle),
                modifier = Modifier.fillMaxSize(),
            ) {
                Image(
                    painter = painterResource(page.resId),
                    contentDescription = page.caption,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pages.indices.forEach { index ->
                    Box(
                        Modifier
                            .size(if (pagerState.currentPage == index) 7.dp else 5.dp)
                            .clip(CircleShape)
                            .background(if (pagerState.currentPage == index) colors.accentBlue else colors.outlineSubtle),
                    )
                }
            }
            Text(
                text = "${pages[pagerState.currentPage].caption} · 点图放大",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceCard,
        ) {
            Column(Modifier.fillMaxWidth()) {
                PermissionStatusRow(
                    title = "无障碍操作服务",
                    ready = accessibilityReady,
                    onOpen = { context.openQuickPermissionPage(QuickPermission.ACCESSIBILITY) },
                )
                VelaHairline()
                PermissionStatusRow(
                    title = "通知使用权",
                    ready = listenerReady,
                    onOpen = { context.openQuickPermissionPage(QuickPermission.NOTIFICATION_LISTENER) },
                )
                VelaHairline()
                PermissionStatusRow(
                    title = "后台运行防杀",
                    ready = batteryReady,
                    onOpen = { context.openQuickPermissionPage(QuickPermission.BATTERY) },
                )
            }
        }
    }
    OnboardingFooter(step = 3, onBack = onBack, onNext = onNext)
    }
}

@Composable
private fun VelaHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp)
            .height(0.5.dp)
            .background(VelaThemeTokens.colors.outlineSubtle),
    )
}

@Composable
private fun PermissionStatusRow(
    title: String,
    ready: Boolean,
    onOpen: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (ready) colors.accentBlue else colors.warningContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (ready) {
                AgentGlyph("check", color = Color.White, modifier = Modifier.size(13.dp))
            } else {
                Box(Modifier.size(7.dp).clip(CircleShape).background(colors.warning))
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (ready) "已开启" else "去开启",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = if (ready) colors.accentBlue else colors.warning,
        )
        Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
    }
}

// ---------------------------------------------------------------------------
// Step 5 · brand-specific wireless debugging guide
// ---------------------------------------------------------------------------

private data class GuideStep(
    val text: String,
    val detail: String? = null,
    val badge: String? = null,
)

private enum class GuideBrand(val label: String, val steps: List<GuideStep>, val showWirelessImage: Boolean = false) {
    OPPO(
        label = "OPPO / 一加",
        showWirelessImage = true,
        steps = listOf(
            GuideStep("关于本机 → 版本信息 → 连点「版本号」7 次"),
            GuideStep("进入「开发者选项」→ 打开「无线调试」"),
            GuideStep("必开「禁止权限监控」", detail = "ColorOS 必开，不然后台服务会被拦", badge = "必开"),
            GuideStep("点「无线调试」左侧文字 → 使用配对码配对", detail = "点文字，不是点开关"),
        ),
    ),
    XIAOMI(
        label = "小米 / 红米",
        steps = listOf(
            GuideStep("我的设备 → 全部参数 → 连点「OS 版本」7 次"),
            GuideStep("更多设置 → 开发者选项 → 打开「无线调试」"),
            GuideStep("必开「USB 调试（安全设置）」", detail = "HyperOS 必开，否则无法模拟点击", badge = "必开"),
            GuideStep("点「无线调试」→ 使用配对码配对设备"),
        ),
    ),
    VIVO(
        label = "vivo / iQOO",
        steps = listOf(
            GuideStep("关于手机 → 软件信息 → 连点「软件版本号」7 次"),
            GuideStep("系统管理 → 开发者选项 → 打开「无线调试」"),
            GuideStep("点「无线调试」→ 使用配对码配对设备"),
        ),
    ),
    HUAWEI(
        label = "华为 / 通用",
        steps = listOf(
            GuideStep("设置 → 关于手机 → 连点「版本号」7 次"),
            GuideStep("系统和更新 → 开发人员选项 → 打开「无线调试」", detail = "需要 Android 11 及以上"),
            GuideStep("点「无线调试」→ 使用配对码配对设备"),
        ),
    );

    companion object {
        fun detect(manufacturer: String?, brand: String?): GuideBrand {
            val combined = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()
            return when {
                combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme") || combined.contains("oplus") -> OPPO
                combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") -> XIAOMI
                combined.contains("vivo") || combined.contains("iqoo") -> VIVO
                else -> HUAWEI
            }
        }
    }
}

@Composable
private fun StepFiveSecondary(
    resumeTick: Int,
    secondaryAvailable: Boolean,
    onZoom: (Int, String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onSkipSecondary: () -> Unit,
    onOpenDeveloperOptions: () -> Unit,
    onGoPairing: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val detected = remember { GuideBrand.detect(Build.MANUFACTURER, Build.BRAND) }
    var brand by rememberSaveable { mutableStateOf(detected) }
    val checked = remember(brand) { mutableStateListOf(*Array(brand.steps.size) { false }) }
    val secondaryReady = remember(resumeTick) { secondaryAvailable }

    Column(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GuideBrand.entries.forEach { option ->
                val selected = option == brand
                Surface(
                    onClick = { brand = option },
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) colors.brandPrimary else colors.surfaceElevated,
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) colors.onBrandPrimary else colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                    )
                }
            }
        }
        if (secondaryReady) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.accentBlueContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BlueCheckBadge(size = 22)
                    Text(
                        text = "后台副屏已就绪，不用再配对",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onAccentBlueContainer,
                    )
                }
            }
        }
        if (brand.showWirelessImage) {
            Surface(
                onClick = { onZoom(R.drawable.guide_real_oppo_wireless_debug, "OPPO / 一加 无线调试") },
                shape = RoundedCornerShape(20.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.outlineSubtle),
                modifier = Modifier.fillMaxWidth().height(218.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.guide_real_oppo_wireless_debug),
                    contentDescription = "OPPO / 一加 开发者选项无线调试真机标注图",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
            }
            Text(
                text = "OPPO / 一加 · 真机标注图 · 点图放大",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceCard,
        ) {
            Column(Modifier.fillMaxWidth()) {
                brand.steps.forEachIndexed { index, guideStep ->
                    val isChecked = checked.getOrElse(index) { false }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Checkbox) {
                                if (index in checked.indices) checked[index] = !checked[index]
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (isChecked) colors.accentBlue else Color.Transparent)
                                .border(
                                    width = 1.dp,
                                    color = if (isChecked) colors.accentBlue else colors.outlineSubtle,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isChecked) AgentGlyph("check", color = Color.White, modifier = Modifier.size(12.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${index + 1}. ${guideStep.text}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (guideStep.badge != null) FontWeight.SemiBold else FontWeight.Normal,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (guideStep.badge != null) {
                                    Surface(shape = RoundedCornerShape(999.dp), color = colors.warningContainer) {
                                        Text(
                                            text = guideStep.badge,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.warning,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            if (!guideStep.detail.isNullOrBlank()) {
                                Text(
                                    text = guideStep.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                    if (index < brand.steps.lastIndex) VelaHairline()
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceElevated,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AgentGlyph("shield", color = colors.textSecondary, modifier = Modifier.size(15.dp))
                Text(
                    text = "微信防风控贴士：配完可以关掉 USB 调试，副屏在手机重启前一直有效。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VelaCapsuleButton(
                        text = "去开发者选项",
                        onClick = onOpenDeveloperOptions,
                        primary = false,
                        modifier = Modifier.weight(1f),
                    )
                    VelaCapsuleButton(
                        text = "去配对后台副屏",
                        onClick = onGoPairing,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "上一步",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onBack)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "先跳过，用主屏就行",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onSkipSecondary)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                    Text(
                        text = "下一步 ›",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onNext)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
            }
    }
}

// ---------------------------------------------------------------------------
// Step 6 · quick starter tasks
// ---------------------------------------------------------------------------

@Composable
private fun StepSixStart(
    onBack: () -> Unit,
    onQuickTask: (OnboardingQuickTask) -> Unit,
    onComplete: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Column(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "挑一个马上试试",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = colors.surfaceCard,
        ) {
            Column(Modifier.fillMaxWidth()) {
                StarterTaskRow(
                    glyph = "phone",
                    title = "去学习通看作业",
                    subtitle = "自动把一句指令填进输入框，点发送就能派活",
                    onClick = { onQuickTask(OnboardingQuickTask.CHECK_HOMEWORK) },
                )
                VelaHairline()
                StarterTaskRow(
                    glyph = "spark",
                    title = "打开悬浮奶龙",
                    subtitle = "让奶龙停在任意界面，随时点它派活",
                    onClick = { onQuickTask(OnboardingQuickTask.OPEN_MASCOT) },
                )
                VelaHairline()
                StarterTaskRow(
                    glyph = "chat",
                    title = "去绑定微信助手",
                    subtitle = "在微信里发消息，切出微信自动办完回传",
                    onClick = { onQuickTask(OnboardingQuickTask.BIND_WECHAT) },
                )
            }
        }
        Text(
            text = "点「开始使用 Vela」后，进入对话、主动、文件、设置每个页面都会有一次轻量导览，跟着点几下就全认识了。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    OnboardingFooter(step = 6, onBack = onBack, onNext = onComplete)
    }
}

@Composable
private fun StarterTaskRow(
    glyph: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.accentBlueContainer),
            contentAlignment = Alignment.Center,
        ) {
            AgentGlyph(glyph, color = colors.accentBlue, modifier = Modifier.size(17.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
        Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
    }
}

// ---------------------------------------------------------------------------
// First-entry spotlight / per-tab tour coachmark
// ---------------------------------------------------------------------------

/** Where the glass bubble sits relative to the spotlight hole. */
enum class VelaTourBubbleSide { ABOVE, BELOW }

data class VelaTourCopy(
    val title: String,
    val body: String,
    val bubbleSide: VelaTourBubbleSide = VelaTourBubbleSide.ABOVE,
)

/** Chat tab first-entry tour: ① execution-channel capsule ② attachment + autonomy pills ③ drawer + new chat. */
val VelaChatTourSteps: List<VelaTourCopy> = listOf(
    VelaTourCopy(
        title = "发消息前，先选在哪儿执行",
        body = "输入框旁的「副屏 / 主屏」：副屏不抢屏幕，主屏会切过去代办，点一下就能切。",
        bubbleSide = VelaTourBubbleSide.ABOVE,
    ),
    VelaTourCopy(
        title = "附件和全局权限都在这一排",
        body = "「附件」独立在最左边，发 PDF、图片不用翻菜单；旁边的「全局权限」点一下就能改执行尺度。",
        bubbleSide = VelaTourBubbleSide.ABOVE,
    ),
    VelaTourCopy(
        title = "会话在左上，新建在右上",
        body = "左上角打开抽屉切换历史会话、换深浅色或进设置；右上角随时开一段新对话。",
        bubbleSide = VelaTourBubbleSide.BELOW,
    ),
)

@Composable
fun VelaSpotlightCoachmark(
    step: Int,
    target: Rect,
    onAdvance: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val copy = VelaChatTourSteps.getOrElse(step) { VelaChatTourSteps.last() }
    VelaTabTourCoachmark(
        step = step,
        total = VelaChatTourSteps.size,
        copy = copy,
        target = target,
        onAdvance = onAdvance,
        onSkip = onSkip,
        modifier = modifier,
    )
}

@Composable
fun VelaTabTourCoachmark(
    step: Int,
    total: Int,
    copy: VelaTourCopy,
    target: Rect,
    onAdvance: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String = "点一下继续",
) {
    val colors = VelaThemeTokens.colors
    val density = LocalDensity.current
    val scrim = Color.Black.copy(alpha = if (colors.isDark) 0.62f else 0.52f)
    val holePad = with(density) { 6.dp.toPx() }
    val holeRadius = with(density) { 20.dp.toPx() }
    val ringWidth = with(density) { 3.dp.toPx() }
    val hole = Rect(target.left - holePad, target.top - holePad, target.right + holePad, target.bottom + holePad)
    BackHandler(onBack = onSkip)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clickable(role = Role.Button, onClick = onAdvance),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            drawRect(color = scrim)
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(hole.left, hole.top),
                size = Size(hole.width, hole.height),
                cornerRadius = CornerRadius(holeRadius, holeRadius),
                blendMode = BlendMode.Clear,
            )
            drawRoundRect(
                color = colors.accentBlue,
                topLeft = Offset(hole.left, hole.top),
                size = Size(hole.width, hole.height),
                cornerRadius = CornerRadius(holeRadius, holeRadius),
                style = Stroke(width = ringWidth),
            )
        }

        val bubble: @Composable () -> Unit = {
            VelaLiquidGlassSurface(
                shape = RoundedCornerShape(22.dp),
                shadowElevation = 18.dp,
                modifier = Modifier.widthIn(max = 312.dp).fillMaxWidth(0.88f),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        repeat(total) { index ->
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (index == step) colors.accentBlue else colors.outlineSubtle),
                            )
                        }
                        Text(
                            text = "${step + 1} / $total",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "跳过",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button, onClick = onSkip)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        text = copy.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = copy.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Text(
                        text = if (step >= total - 1) "点一下完成" else actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentBlue,
                    )
                }
            }
        }

        when (copy.bubbleSide) {
            VelaTourBubbleSide.BELOW -> {
                val topOffset = (hole.bottom + with(density) { 14.dp.toPx() }).toInt().coerceAtLeast(0)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset { IntOffset(0, topOffset) }
                        .padding(horizontal = 6.dp),
                ) {
                    bubble()
                }
            }
            VelaTourBubbleSide.ABOVE -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 20.dp)
                        .padding(bottom = with(density) { (constraints.maxHeight - hole.top).coerceAtLeast(0f).toDp() } + 14.dp),
                ) {
                    bubble()
                }
            }
        }
    }
}
