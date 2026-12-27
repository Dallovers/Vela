package com.dallovers.phoneagent.ui.settings

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.view.ViewTreeObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.AgentState
import com.dallovers.phoneagent.ModelProfile
import com.dallovers.phoneagent.ModelSettings
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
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
        name = "自定义 OpenAI 兼容",
        subtitle = "自己填接口和模型",
        endpoint = "",
        model = "",
        keyUrl = "",
    ),
)

private val ClipboardKeyPattern = Regex("^sk-[A-Za-z0-9_\\-]{12,}$")

/**
 * v0.6 beginner-friendly「模型与账号」configuration page:
 * - top card: one-tap DeepSeek account browser sign-in + balance/recharge/sign-out;
 * - below: one-tap provider presets, manual API Key, key help link, clipboard key detection and
 *   a collapsed advanced block for Base URL / model / thinking.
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
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.brandPrimary,
        unfocusedBorderColor = colors.outlineSubtle,
        focusedContainerColor = colors.surfaceElevated,
        unfocusedContainerColor = colors.surfaceElevated,
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        focusedLabelColor = colors.brandPrimary,
        unfocusedLabelColor = colors.textSecondary,
        cursorColor = colors.brandPrimary,
    )
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = colors.surfaceCard,
        checkedTrackColor = colors.brandPrimary,
    )

    var showKey by rememberSaveable { mutableStateOf(false) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    var clipboardKey by remember { mutableStateOf<String?>(null) }
    var dismissedClipboardKey by rememberSaveable { mutableStateOf<String?>(null) }
    var hintMessage by remember { mutableStateOf<String?>(null) }
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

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
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 1. Primary card: DeepSeek account one-tap browser sign-in
        VelaCard(contentPadding = PaddingValues(16.dp)) {
            if (deepSeekState.signedIn) {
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
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.surfaceElevated) {
                        Text(
                            text = "已登录",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BalanceTile(
                        label = "充值余额",
                        value = deepSeekState.rechargedBalance,
                        loading = deepSeekState.busy && deepSeekState.rechargedBalance.isBlank(),
                        modifier = Modifier.weight(1f),
                    )
                    BalanceTile(
                        label = "赠送余额",
                        value = deepSeekState.bonusBalance,
                        loading = deepSeekState.busy && deepSeekState.bonusBalance.isBlank(),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { scope.launch { onDeepSeekRefresh() } },
                        enabled = !deepSeekState.busy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        if (deepSeekState.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.onBrandPrimary,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("刷新中…")
                        } else {
                            Text("刷新余额")
                        }
                    }
                    OutlinedButton(
                        onClick = onDeepSeekOpenRecharge,
                        border = BorderStroke(1.dp, colors.textSecondary.copy(alpha = 0.28f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("去充值") }
                }
                TextButton(
                    onClick = onDeepSeekSignOut,
                    enabled = !deepSeekState.busy,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("退出账号", color = colors.textSecondary) }
            } else {
                Text(
                    text = "用 DeepSeek 账号一键登录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "在浏览器中登录 DeepSeek，无需手动填写密钥，密码不经过 Vela",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Button(
                    onClick = onDeepSeekSignIn,
                    enabled = !deepSeekState.busy && !deepSeekState.waitingBrowser,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (deepSeekState.waitingBrowser) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.onBrandPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("请在浏览器里完成登录…")
                    } else {
                        Text("用 DeepSeek 账号登录")
                    }
                }
                if (deepSeekState.waitingBrowser) {
                    TextButton(
                        onClick = onDeepSeekCancelSignIn,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("取消登录", color = colors.textSecondary) }
                }
            }
            deepSeekState.error?.let { error ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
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
        }

        // 2. Manual API Key / provider presets
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "手动填入 API Key / 其他模型",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        VelaModelPresets.chunked(2).forEach { rowPresets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowPresets.forEach { preset ->
                    val selected = activePreset.id == preset.id
                    Surface(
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
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) colors.mintContainer else colors.surfaceCard,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.brandPrimary.copy(alpha = 0.45f) else colors.outlineSubtle,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 68.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) colors.onMintContainer else colors.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    AgentGlyph("check", color = colors.onMintContainer, modifier = Modifier.size(15.dp))
                                }
                            }
                            Text(
                                text = preset.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) colors.onMintContainer.copy(alpha = 0.82f) else colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (rowPresets.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        VelaCard(contentPadding = PaddingValues(14.dp)) {
            OutlinedTextField(
                value = key,
                onValueChange = {
                    onKey(it)
                    hintMessage = null
                },
                enabled = !state.running,
                label = { Text("API Key") },
                placeholder = { Text("粘贴你的密钥") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = {
                        val text = readClipboard()
                        if (text.isNullOrBlank()) {
                            hintMessage = "剪贴板里没有文字，请先复制密钥"
                        } else {
                            onKey(text)
                            clipboardKey = null
                            hintMessage = "密钥已粘贴，点「测试连接」试试"
                        }
                    }, enabled = !state.running) { Text("粘贴") }
                },
                shape = RoundedCornerShape(10.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            clipboardKey?.let { detected ->
                Surface(
                    onClick = { useClipboardKey() },
                    shape = RoundedCornerShape(12.dp),
                    color = colors.mintContainer,
                    border = BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "检测到剪贴板密钥，一键填入并测试连接",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onMintContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "填入",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onMintContainer,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        dismissedClipboardKey = detected
                        clipboardKey = null
                    },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) { Text("不用这条", color = colors.textSecondary, style = MaterialTheme.typography.labelSmall) }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (activePreset.keyUrl.isNotBlank()) {
                    TextButton(
                        onClick = { openUrl(activePreset.keyUrl) },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("去官网获取密钥") }
                } else {
                    Text(
                        text = "去你选的服务商控制台复制密钥",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (activePreset.keyUrl.isNotBlank()) Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { showKey = !showKey },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (showKey) "隐藏密钥" else "显示密钥") }
            }
            hintMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Text(
                text = "密钥只会加密保存在这台手机里。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)

            // Advanced section collapsed by default
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { advancedOpen = !advancedOpen }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "高级设置",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = model.ifBlank { "未选择模型" },
                    style = MaterialTheme.typography.labelSmall,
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
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = {
                            onEndpoint(it)
                            hintMessage = null
                        },
                        enabled = !state.running,
                        label = { Text("接口地址（Base URL）") },
                        placeholder = { Text("https://api.deepseek.com") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = { onModel(it) },
                        enabled = !state.running,
                        label = { Text("模型名称") },
                        placeholder = { Text("deepseek-chat") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = thinking,
                                enabled = !state.running,
                                role = Role.Switch,
                                onValueChange = onThinking,
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("深度思考", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                            Text(
                                text = "想得更细，但要多等一会儿",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(checked = thinking, onCheckedChange = null, colors = switchColors)
                    }
                }
            }

            Button(
                onClick = { onSave(draft) },
                enabled = !state.running && endpoint.isNotBlank() && model.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("保存配置") }
            OutlinedButton(
                onClick = {
                    hintMessage = "正在测试连接…"
                    onTest(draft)
                },
                enabled = !state.running && endpoint.isNotBlank() && model.isNotBlank() && key.isNotBlank(),
                border = BorderStroke(1.dp, colors.textSecondary.copy(alpha = 0.28f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("测试连接") }
            modelStatus?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (listOf("失败", "错误", "不能", "请").any { text.contains(it) }) colors.danger else colors.textSecondary,
                )
            }
        }

        // 3. Saved profiles
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "常用配置",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            OutlinedTextField(
                value = profileName,
                onValueChange = { onProfileName(it.take(40)) },
                enabled = !state.running,
                label = { Text("配置名称") },
                placeholder = { Text("比如：日常聊天、手机操控") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { onSaveProfile(profileName.trim(), draft) },
                enabled = !state.running && profileName.isNotBlank() && endpoint.isNotBlank() && model.isNotBlank(),
                border = BorderStroke(1.dp, colors.textSecondary.copy(alpha = 0.28f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("保存为常用配置") }
            if (profiles.isEmpty()) {
                Text(
                    text = "还没有保存的常用配置。起个名字保存后，下次点一下就能切换。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                profiles.forEachIndexed { index, profile ->
                    if (index > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.running) {
                                    onUseProfile(profile)
                                    hintMessage = "已切换到「${profile.name}」"
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = profile.settings.model.ifBlank { "未填写模型" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = {
                                    confirmDeleteId = if (confirmDeleteId == profile.id) null else profile.id
                                },
                                enabled = !state.running,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("删除", color = colors.textSecondary, style = MaterialTheme.typography.labelMedium) }
                        }
                        if (confirmDeleteId == profile.id) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surfaceElevated,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "只删除「${profile.name}」，正在用的配置不受影响。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { confirmDeleteId = null },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text("保留", color = colors.textSecondary) }
                                    TextButton(
                                        onClick = {
                                            onDeleteProfile(profile)
                                            confirmDeleteId = null
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text("删除配置", color = colors.danger) }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun BalanceTile(
    label: String,
    value: String,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
        if (loading) {
            VelaSkeletonBlock(modifier = Modifier.width(78.dp).height(24.dp), shape = RoundedCornerShape(6.dp))
        } else {
            Text(
                text = value.ifBlank { "--" },
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
