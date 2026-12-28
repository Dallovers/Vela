package com.dallovers.phoneagent.ui.proactive

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentApplication
import com.dallovers.phoneagent.autonomy.ClawBotLoginStatus
import com.dallovers.phoneagent.autonomy.ClawBotQrCode
import com.dallovers.phoneagent.autonomy.ClawBotQrResult
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

/**
 * Solid-surface UI 2.0 sheet for binding and managing the official WeChat ClawBot
 * (Tencent iLink Bot HTTPS protocol, Member C v9). Zero accessibility touching,
 * zero virtual display, zero WeChat risk-control exposure.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeChatClawBotSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? AgentApplication ?: return
    val store = app.weChatBotAccountStore
    val client = app.weChatBotClient
    val colors = VelaThemeTokens.colors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var refreshTick by remember { mutableIntStateOf(0) }
    val config = remember(refreshTick) { store.config() }
    val hasToken = remember(refreshTick) { !store.loadBotToken().isNullOrBlank() }
    val isBound = hasToken && config.botId.isNotBlank()

    var qrCode by remember { mutableStateOf<ClawBotQrCode?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadingQr by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var statusIsError by remember { mutableStateOf(false) }
    var testingSend by remember { mutableStateOf(false) }

    fun fetchNewQr() {
        if (loadingQr) return
        loadingQr = true
        statusText = "正在向微信官方申请绑定二维码…"
        statusIsError = false
        qrCode = null
        qrBitmap = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { client.fetchQrCode() }
            when (result) {
                is ClawBotQrResult.Ready -> {
                    val bmp = withContext(Dispatchers.IO) { renderQrBitmap(result.qrCode.qrcodeImgContent) }
                    qrCode = result.qrCode
                    qrBitmap = bmp
                    statusText = "请用微信扫一扫；同机绑定可先点「保存到相册」，再在微信扫一扫里选相册"
                    statusIsError = false
                }
                is ClawBotQrResult.Failure -> {
                    statusText = result.reason
                    statusIsError = true
                }
            }
            loadingQr = false
        }
    }

    // Automatically poll QR scan status while a fresh QR code is shown.
    LaunchedEffect(qrCode?.qrcode) {
        val activeQr = qrCode ?: return@LaunchedEffect
        var pollBaseUrl = ""
        while (isActive && qrCode?.qrcode == activeQr.qrcode) {
            val state = withContext(Dispatchers.IO) {
                client.pollQrStatus(activeQr.qrcode, pollBaseUrl = pollBaseUrl)
            }
            when (state.status) {
                ClawBotLoginStatus.WAIT -> {
                    delay(1_800L)
                }
                ClawBotLoginStatus.SCANNED -> {
                    statusText = "已扫到二维码，请在微信里点「确认登录」…"
                    statusIsError = false
                    delay(1_200L)
                }
                ClawBotLoginStatus.REDIRECT -> {
                    if (state.redirectHost.isNotBlank()) pollBaseUrl = state.redirectHost
                    delay(800L)
                }
                ClawBotLoginStatus.CONFIRMED -> {
                    val saved = store.saveBotToken(state.botToken)
                    if (!saved) {
                        statusText = "本机加密存储暂不可用，凭据未能保存，请稍后再试"
                        statusIsError = true
                        qrCode = null
                        break
                    }
                    store.saveConfig(
                        store.config().copy(
                            enabled = true,
                            baseUrl = state.baseUrl,
                            botId = state.botId,
                            lastUserId = state.userId.ifBlank { store.config().lastUserId },
                        ),
                    )
                    ProactiveRuntime.wakeWeChatBotPolling(app)
                    qrCode = null
                    qrBitmap = null
                    statusText = "微信官方助手已连上！以后在微信里直接把文件、聊天或图片转发给它就行"
                    statusIsError = false
                    refreshTick++
                    break
                }
                ClawBotLoginStatus.EXPIRED -> {
                    statusText = state.userMessage.ifBlank { "二维码已过期，点下面重新生成一个" }
                    statusIsError = true
                    qrCode = null
                    break
                }
                ClawBotLoginStatus.ALREADY_BOUND -> {
                    statusText = state.userMessage.ifBlank { "这个微信号已经连过微信助手了，如需更换请先重新生成" }
                    statusIsError = false
                    qrCode = null
                    break
                }
                ClawBotLoginStatus.VERIFY_CODE_NEEDED, ClawBotLoginStatus.ERROR -> {
                    statusText = state.userMessage.ifBlank { "绑定没成功，请重新生成二维码再试" }
                    statusIsError = true
                    qrCode = null
                    break
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceCard,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "微信官方助手（安全直连）",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "走微信官方助手通道，不碰微信界面、不消红点。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }

            if (isBound) {
                VelaCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = config.enabled,
                                role = Role.Switch,
                                onValueChange = { enabled ->
                                    store.saveConfig(config.copy(enabled = enabled))
                                    if (enabled) ProactiveRuntime.wakeWeChatBotPolling(app)
                                    refreshTick++
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (config.enabled) "已连接 · 正在后台接收转发消息" else "已连接 · 暂时暂停同步",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "在微信里把群消息、课件或截屏转发给助手，Vela 会帮你整理要点",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(checked = config.enabled, onCheckedChange = null)
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val token = store.loadBotToken().orEmpty()
                                val latest = store.config()
                                if (latest.lastUserId.isBlank() || latest.lastContextToken.isBlank()) {
                                    statusText = "先在微信里给刚连上的助手发一句「你好」，之后就能双向互发消息啦"
                                    statusIsError = false
                                    return@OutlinedButton
                                }
                                testingSend = true
                                statusText = "正在发一条问候消息到你的微信…"
                                statusIsError = false
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        client.sendMessage(
                                            botToken = token,
                                            baseUrl = latest.baseUrl,
                                            toUserId = latest.lastUserId,
                                            contextToken = latest.lastContextToken,
                                            text = "你好，Vela 微信官方助手已连通！以后看到课件文件、群通知或截屏，直接转发给我就行～",
                                        )
                                    }
                                    testingSend = false
                                    statusText = if (res.success) "测试消息已发到你微信里的助手窗口" else res.errorMessage
                                    statusIsError = !res.success
                                }
                            },
                            enabled = !testingSend,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (testingSend) "发送中…" else "发测试消息") }

                        OutlinedButton(
                            onClick = {
                                store.clear()
                                qrCode = null
                                qrBitmap = null
                                statusText = "已断开微信助手并清除本机加密凭据"
                                statusIsError = false
                                refreshTick++
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("断开并解绑", color = colors.danger) }
                    }
                }
            } else {
                VelaCard {
                    Text(
                        text = "怎么用",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "1. 点下面生成绑定二维码，用微信扫一扫确认；\n2. 微信里会出现专属助手窗口，把群消息、课件或图片转发给它就行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )

                    if (loadingQr) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            // Fixed 234dp placeholder matches the real QR plate so nothing shifts when loaded.
                            Box(
                                modifier = Modifier.size(234.dp).padding(12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                VelaSkeletonBlock(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp),
                                    shape = RoundedCornerShape(12.dp),
                                )
                            }
                        }
                    } else if (qrCode != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val bmp = qrBitmap
                            Box(
                                modifier = Modifier.size(234.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (bmp != null) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = androidx.compose.ui.graphics.Color.White,
                                        border = BorderStroke(1.dp, colors.outlineSubtle),
                                        modifier = Modifier.padding(12.dp),
                                    ) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "微信官方助手绑定二维码",
                                            modifier = Modifier.size(210.dp),
                                        )
                                    }
                                } else {
                                    VelaSkeletonBlock(
                                        modifier = Modifier.padding(12.dp).fillMaxWidth().heightIn(min = 210.dp),
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (bmp != null) {
                                    Button(
                                        onClick = {
                                            val saved = saveQrToGallery(context, bmp)
                                            Toast.makeText(
                                                context,
                                                if (saved) "二维码已存到相册，去微信「扫一扫 → 相册」即可绑定" else "保存失败，可以先截屏或复制链接",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.brandPrimary,
                                            contentColor = colors.onBrandPrimary,
                                        ),
                                        modifier = Modifier.weight(1f),
                                    ) { Text("保存到相册") }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val link = qrCode?.qrcodeImgContent.orEmpty()
                                        if (link.isNotBlank()) {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("微信绑定链接", link))
                                            Toast.makeText(context, "已复制绑定链接，可发给微信文件传输助手打开", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("复制链接") }
                            }
                            TextButton(
                                onClick = { fetchNewQr() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { Text("重新生成二维码") }
                        }
                    } else {
                        Button(
                            onClick = { fetchNewQr() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("生成绑定二维码") }
                    }
                }
            }

            if (statusText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (statusIsError) colors.dangerContainer else colors.surfaceElevated,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) colors.danger else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

private fun renderQrBitmap(content: String): Bitmap? {
    val trimmed = content.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("data:image", ignoreCase = true) && trimmed.contains(",")) {
        val rawBase64 = trimmed.substringAfter(",")
        val bytes = runCatching { Base64.decode(rawBase64, Base64.DEFAULT) }.getOrNull()
        if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
    }
    // If server returns a direct PNG/JPG QR image URL, try decoding it first; otherwise encode the URL as a crisp QR matrix.
    if (trimmed.startsWith("https://", ignoreCase = true) &&
        (trimmed.endsWith(".png", ignoreCase = true) || trimmed.endsWith(".jpg", ignoreCase = true) || trimmed.endsWith(".webp", ignoreCase = true))
    ) {
        val downloaded = runCatching {
            URL(trimmed).openConnection().apply {
                connectTimeout = 8_000
                readTimeout = 8_000
            }.getInputStream().use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (downloaded != null) return downloaded
    }
    val matrix = QrCodeMatrix.encode(trimmed) ?: return null
    val quiet = 4
    val totalModules = matrix.size + quiet * 2
    val scale = (560 / totalModules).coerceAtLeast(6)
    val imgSize = totalModules * scale
    val bitmap = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)
    val paint = Paint().apply {
        color = Color.BLACK
        style = Paint.Style.FILL
        isAntiAlias = false
    }
    for (r in matrix.indices) {
        for (c in matrix.indices) {
            if (matrix[r][c]) {
                val left = (c + quiet) * scale.toFloat()
                val top = (r + quiet) * scale.toFloat()
                canvas.drawRect(left, top, left + scale, top + scale, paint)
            }
        }
    }
    return bitmap
}

private fun saveQrToGallery(context: Context, bitmap: Bitmap): Boolean = runCatching {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Vela_WeChat_Bind_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Vela")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
    try {
        resolver.openOutputStream(uri)?.use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        } ?: return@runCatching false
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } catch (_: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        false
    }
}.getOrDefault(false)
