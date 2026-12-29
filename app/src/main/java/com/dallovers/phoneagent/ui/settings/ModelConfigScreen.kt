package com.dallovers.phoneagent.ui.settings

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewTreeObserver
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ModelProfile
import com.dallovers.phoneagent.ModelSettings
import com.dallovers.phoneagent.ui.components.VelaActionSheet
import com.dallovers.phoneagent.ui.components.VelaGroupedField
import com.dallovers.phoneagent.ui.components.VelaHoldConfirmButton
import com.dallovers.phoneagent.ui.components.VelaJellySwitch
import com.dallovers.phoneagent.ui.components.VelaMorphSubmitButton
import com.dallovers.phoneagent.ui.components.VelaParticleBurst
import com.dallovers.phoneagent.ui.components.VelaSheetAction
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.components.VelaSubmitPhase
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ModelProviderPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val endpoint: String,
    val model: String,
    val keyUrl: String,
    val recommended: Boolean = false,
)

val VelaModelPresets: List<ModelProviderPreset> = listOf(
    ModelProviderPreset(
        id = "deepseek",
        name = "DeepSeek 官方",
        subtitle = "推荐 · 官方直连",
        endpoint = "https://api.deepseek.com",
        model = "deepseek-chat",
        keyUrl = "https://platform.deepseek.com/api_keys",
        recommended = true,
    ),
    ModelProviderPreset(
        id = "qwen",
        name = "通义千问",
        subtitle = "阿里云百炼",
        endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        model = "qwen-plus",
        keyUrl = "https://bailian.console.aliyun.com/",
    ),
    ModelProviderPreset(
        id = "doubao",
        name = "豆包",
        subtitle = "火山方舟",
        endpoint = "https://ark.cn-beijing.volces.com/api/v3",
        model = "doubao-1-5-pro-32k-250115",
        keyUrl = "https://console.volcengine.com/ark",
    ),
    ModelProviderPreset(
        id = "zhipu",
        name = "智谱 GLM",
        subtitle = "智谱开放平台",
        endpoint = "https://open.bigmodel.cn/api/paas/v4",
        model = "glm-4-flash",
        keyUrl = "https://open.bigmodel.cn/usercenter/apikeys",
    ),
    ModelProviderPreset(
        id = "custom",
        name = "自定义",
        subtitle = "自己填接口和模型",
        endpoint = "",
        model = "",
        keyUrl = "",
    ),
)

private val ClipboardKeyPattern = Regex("^sk-[A-Za-z0-9_\\-]{12,}$")

/**
 * v0.7 Apple-minimal「模型与账号」page:
 * - DeepSeek account sign-in / balances / recharge / sign-out confirmation;
 * - horizontal provider pills, one borderless API Key slot, collapsed advanced settings;
 * - saved profiles as a plain hairline list with action-sheet delete.
 */
@Composable
fun ModelConfigScreen(
    state: AgentState,
    profiles: List<ModelProfile>,
    endpoint: String,
    onEndpoint: (String) -> Unit,
    model: String,
    onModel: (String) -> Unit,
    key: String,
    onKey: (String) -> Unit,
    thinking: Boolean,
    onThinking: (Boolean) -> Unit,
    profileName: String,
    onProfileName: (String) -> Unit,
    deepSeekState: DeepSeekAccountUiState,
    onDeepSeekSignIn: () -> Unit,
    onDeepSeekRefresh: suspend () -> Unit,
    onDeepSeekSignOut: () -> Unit,
    onDeepSeekCancelSignIn: () -> Unit = {},
    onDeepSeekOpenRecharge: () -> Unit = {},
    onUseProfile: (ModelProfile) -> Unit,
    onDeleteProfile: (ModelProfile) -> Unit,
    onSave: (ModelSettings) -> Unit,
    onSaveProfile: (String, ModelSettings) -> Unit,
    onTest: (ModelSettings) -> Unit,
    statusMessage: String = "",
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var showKey by rememberSaveable { mutableStateOf(false) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    var clipboardKey by remember { mutableStateOf<String?>(null) }
    var dismissedClipboardKey by rememberSaveable { mutableStateOf<String?>(null) }
    var hintMessage by remember { mutableStateOf<String?>(null) }
    var pendingDeleteProfile by remember { mutableStateOf<ModelProfile?>(null) }
    var savePhase by remember { mutableStateOf(VelaSubmitPhase.IDLE) }
    var profileSavePhase by remember { mutableStateOf(VelaSubmitPhase.IDLE) }
    var justSignedIn by remember { mutableStateOf(false) }
    var signInBurstKey by remember { mutableIntStateOf(0) }
    var wasSignedIn by remember { mutableStateOf(deepSeekState.signedIn) }

    LaunchedEffect(deepSeekState.signedIn) {
        if (deepSeekState.signedIn && !wasSignedIn) {
            justSignedIn = true
            signInBurstKey += 1
            delay(2400)
            justSignedIn = false
        }
        wasSignedIn = deepSeekState.signedIn
    }

    fun readClipboard(): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return null
        if (clipboard.itemCount <= 0) return null
        return clipboard.getItemAt(0).text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun checkClipboardKey() {
        val text = readClipboard() ?: return
        if (text.matches(ClipboardKeyPattern) && text != key && text != dismissedClipboardKey) {
            clipboardKey = text
        }
    }

    val view = LocalView.current
    DisposableEffect(lifecycleOwner, view) {
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) view.post { checkClipboardKey() }
        }
        // Android 10+ only allows clipboard reads once the window has focus.
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) checkClipboardKey()
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
        }
    }

    val activePreset = remember(endpoint) {
        VelaModelPresets.firstOrNull { it.id != "custom" && it.endpoint == endpoint.trim() }
            ?: VelaModelPresets.last()
    }
    val draft = ModelSettings(endpoint.trim(), model.trim(), key.trim(), thinking)
    val modelStatus = statusMessage.takeIf {
        it.isNotBlank() && listOf("模型", "配置", "密钥", "接口").any { word -> it.contains(word) }
    }

    fun openUrl(url: String) {
        if (url.isBlank()) return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }.onFailure {
            hintMessage = "打不开浏览器，请手动在浏览器里打开官网。"
        }
    }

    fun useClipboardKey() {
        val detected = clipboardKey ?: return
        onKey(detected)
        clipboardKey = null
        hintMessage = if (endpoint.isBlank() || model.isBlank()) {
            "密钥已填入，先选一个模型厂商再点「测试连接」"
        } else {
            "密钥已填入，正在测试连接…"
        }
        if (endpoint.isNotBlank() && model.isNotBlank()) {
            onTest(draft.copy(apiKey = detected))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 36.dp),
    ) {
        // 1. DeepSeek account card (single hero card, no inner boxes)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceCard,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (deepSeekState.signedIn) {
                    if (justSignedIn) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = colors.accentBlueContainer,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    AgentGlyph("check", color = colors.onAccentBlueContainer, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = "登录成功，已用上 DeepSeek 账号",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onAccentBlueContainer,
                                    )
                                }
                            }
                            VelaParticleBurst(
                                triggerKey = signInBurstKey,
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).size(96.dp),
                                particleColor = colors.accentBlue,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "DeepSeek 账号",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = deepSeekState.accountLabel.ifBlank { "已登录" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val primaryBalance = deepSeekState.rechargedBalance.ifBlank { deepSeekState.bonusBalance }
                    val secondaryBalance = if (deepSeekState.rechargedBalance.isNotBlank() && deepSeekState.bonusBalance.isNotBlank()) {
                        deepSeekState.bonusBalance
                    } else {
                        ""
                    }
                    val hasBalance = primaryBalance.isNotBlank()
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "账户余额",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                        when {
                            deepSeekState.busy && !hasBalance -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VelaSkeletonBlock(
                                    modifier = Modifier.width(116.dp).height(26.dp),
                                    shape = RoundedCornerShape(7.dp),
                                )
                                Text(
                                    text = "正在刷新余额…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            hasBalance -> {
                                Text(
                                    text = primaryBalance,
                                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (secondaryBalance.isNotBlank()) {
                                    Text(
                                        text = "赠送余额 $secondaryBalance",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = "暂未查到余额",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "账号已连上，点「刷新余额」再试一次",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 46.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.brandPrimary.copy(alpha = if (deepSeekState.busy) 0.38f else 1f))
                                .clickable(enabled = !deepSeekState.busy, role = Role.Button) {
                                    scope.launch { onDeepSeekRefresh() }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (deepSeekState.busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.8.dp,
                                    color = colors.onBrandPrimary,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = if (deepSeekState.busy) "正在刷新…" else "刷新余额",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onBrandPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        VelaCapsuleButton(
                            text = "去充值",
                            onClick = onDeepSeekOpenRecharge,
                            primary = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    VelaHoldConfirmButton(
                        label = "按住 1.5 秒退出账号",
                        holdingLabel = "继续按住退出…",
                        onConfirmed = onDeepSeekSignOut,
                        enabled = !deepSeekState.busy,
                        holdDurationMs = 1500L,
                    )
                } else {
                    Text(
                        text = "用 DeepSeek 账号登录",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "在浏览器里登录，密码不经过 Vela",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    VelaMorphSubmitButton(
                        label = if (deepSeekState.waitingBrowser) "请在浏览器里完成登录…" else "用 DeepSeek 账号登录",
                        phase = if (deepSeekState.busy || deepSeekState.waitingBrowser) VelaSubmitPhase.LOADING else VelaSubmitPhase.IDLE,
                        onClick = onDeepSeekSignIn,
                        enabled = !deepSeekState.busy && !deepSeekState.waitingBrowser,
                        successLabel = "登录成功",
                        minWidth = 240.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (deepSeekState.waitingBrowser) {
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
                }
                deepSeekState.error?.let { error ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (error.contains("不足")) colors.warningContainer else colors.dangerContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (error.contains("不足")) colors.warning else colors.danger,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }

        // 2. Provider pills (single horizontal row, no tiles)
        VelaGroupLabel(text = "模型厂商", topPadding = 22.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VelaModelPresets.forEach { preset ->
                VelaPillChoice(
                    label = preset.name,
                    selected = activePreset.id == preset.id,
                    onClick = {
                        hintMessage = null
                        if (preset.id == "custom") {
                            onEndpoint("")
                            onModel("")
                            advancedOpen = true
                        } else {
                            onEndpoint(preset.endpoint)
                            onModel(preset.model)
                            advancedOpen = false
                        }
                    },
                )
            }
        }

        // 3. API Key slot: one gray rounded field with inline paste / show-hide
        VelaGroupLabel(text = "API Key", topPadding = 20.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceElevated)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (key.isEmpty()) {
                    Text(
                        text = "粘贴你的密钥",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                BasicTextField(
                    value = key,
                    onValueChange = {
                        onKey(it)
                        hintMessage = null
                    },
                    enabled = !state.running,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentBlue),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                text = "粘贴",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.accentBlue,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = !state.running, role = Role.Button) {
                        val text = readClipboard()
                        if (text.isNullOrBlank()) {
                            hintMessage = "剪贴板里没有文字，请先复制密钥"
                        } else {
                            onKey(text)
                            clipboardKey = null
                            hintMessage = "密钥已粘贴，点「测试连接」试试"
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 12.dp),
            )
            Text(
                text = if (showKey) "隐藏" else "显示",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) { showKey = !showKey }
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
        Text(
            text = "密钥只加密保存在这台手机里",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
        )

        clipboardKey?.let { detected ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.accentBlueContainer,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "检测到剪贴板里的密钥",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onAccentBlueContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "不用",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                dismissedClipboardKey = detected
                                clipboardKey = null
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                    Text(
                        text = "填入并测试",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onAccentBlueContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { useClipboardKey() }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (activePreset.keyUrl.isNotBlank()) {
                Text(
                    text = "去官网获取密钥",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentBlue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) { openUrl(activePreset.keyUrl) }
                        .padding(start = 4.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                )
            } else {
                Text(
                    text = "去你选的服务商控制台复制密钥",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 10.dp),
                )
            }
        }
        hintMessage?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
        }

        // 4. Advanced (collapsed)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { advancedOpen = !advancedOpen }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "高级设置",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = model.ifBlank { "未选择模型" },
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 150.dp),
            )
            AgentGlyph(
                if (advancedOpen) "chevron_up" else "chevron_down",
                color = colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        if (advancedOpen) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VelaGroupedField(
                    value = endpoint,
                    onValueChange = {
                        onEndpoint(it)
                        hintMessage = null
                    },
                    placeholder = "https://api.deepseek.com",
                    label = "接口地址",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                VelaGroupedField(
                    value = model,
                    onValueChange = { onModel(it) },
                    placeholder = "deepseek-chat",
                    label = "模型名称",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
                JellySwitchRow(
                    title = "深度思考",
                    checked = thinking,
                    onCheckedChange = onThinking,
                    enabled = !state.running,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        VelaMorphSubmitButton(
            label = "保存配置",
            phase = savePhase,
            onClick = {
                onSave(draft)
                savePhase = VelaSubmitPhase.LOADING
                scope.launch {
                    delay(450)
                    savePhase = VelaSubmitPhase.SUCCESS
                    delay(1500)
                    savePhase = VelaSubmitPhase.IDLE
                }
            },
            enabled = !state.running && endpoint.isNotBlank() && model.isNotBlank(),
            successLabel = "已保存",
            minWidth = 250.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        VelaCapsuleButton(
            text = "测试连接",
            onClick = {
                hintMessage = "正在测试连接…"
                onTest(draft)
            },
            enabled = !state.running && endpoint.isNotBlank() && model.isNotBlank() && key.isNotBlank(),
            primary = false,
            modifier = Modifier.fillMaxWidth(),
        )
        modelStatus?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (listOf("失败", "错误", "不能", "请").any { text.contains(it) }) colors.danger else colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }
        if (endpoint.isNotBlank() || model.isNotBlank() || key.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            VelaHoldConfirmButton(
                label = "按住 1.5 秒重置模型配置",
                holdingLabel = "继续按住重置…",
                onConfirmed = {
                    onEndpoint("")
                    onModel("")
                    onKey("")
                    hintMessage = "模型配置已清空，可以重新选择厂商或填写密钥"
                },
                enabled = !state.running,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 5. Saved profiles
        VelaGroupLabel(text = "常用配置", topPadding = 24.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceElevated)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (profileName.isEmpty()) {
                    Text(
                        text = "配置名称，比如：日常聊天",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                BasicTextField(
                    value = profileName,
                    onValueChange = { onProfileName(it.take(40)) },
                    enabled = !state.running,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentBlue),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            VelaMorphSubmitButton(
                label = "保存",
                phase = profileSavePhase,
                onClick = {
                    onSaveProfile(profileName.trim(), draft)
                    profileSavePhase = VelaSubmitPhase.LOADING
                    scope.launch {
                        delay(360)
                        profileSavePhase = VelaSubmitPhase.SUCCESS
                        delay(1300)
                        profileSavePhase = VelaSubmitPhase.IDLE
                    }
                },
                enabled = !state.running && profileName.isNotBlank() && endpoint.isNotBlank() && model.isNotBlank(),
                successLabel = "已存",
                minWidth = 88.dp,
                height = 44.dp,
            )
        }
        if (profiles.isEmpty()) {
            Text(
                text = "保存后，下次点一下就能切换",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, top = 10.dp),
            )
        } else {
            Spacer(Modifier.height(6.dp))
            profiles.forEachIndexed { index, profile ->
                if (index > 0) VelaHairline()
                VelaRow(
                    title = profile.name,
                    subtitle = profile.settings.model.ifBlank { "未填写模型" },
                    onClick = {
                        if (!state.running) {
                            onUseProfile(profile)
                            hintMessage = "已切换到「${profile.name}」"
                        }
                    },
                    showChevron = true,
                    trailing = {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !state.running, role = Role.Button) { pendingDeleteProfile = profile }
                                .semantics { contentDescription = "删除常用配置 ${profile.name}" },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                        }
                    },
                )
            }
        }
    }

    pendingDeleteProfile?.let { profile ->
        VelaActionSheet(
            title = "删除常用配置？",
            message = "只删除「${profile.name}」，正在用的配置不受影响。",
            actions = listOf(
                VelaSheetAction(label = "删除配置", destructive = true) {
                    onDeleteProfile(profile)
                    pendingDeleteProfile = null
                },
            ),
            onDismiss = { pendingDeleteProfile = null },
        )
    }
}


@Composable
private fun JellySwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) colors.textPrimary else colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        VelaJellySwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
