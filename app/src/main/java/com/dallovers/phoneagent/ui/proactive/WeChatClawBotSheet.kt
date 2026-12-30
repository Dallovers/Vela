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
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.dallovers.phoneagent.ui.components.VelaSkeletonBlock
import com.dallovers.phoneagent.ui.settings.VelaCapsuleButton
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaRow
import com.dallovers.phoneagent.ui.settings.VelaSwitchRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

/**
 * v0.7 Apple-minimal sheet for binding and managing the official WeChat ClawBot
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
    var confirmUnbind by remember { mutableStateOf(false) }

    fun fetchNewQr() {
        if (loadingQr) return
        loadingQr = true
        statusText = "正在申请绑定二维码…"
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
                    statusText = "用微信扫一扫；同机可先存到相册，再从扫一扫的相册里选"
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
                    statusText = "已扫到，请在微信里点「确认登录」"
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
                    statusText = "已连上，在微信里把文件、聊天或图片转发给助手就行"
                    statusIsError = false
                    refreshTick++
                    break
                }
                ClawBotLoginStatus.EXPIRED -> {
                    statusText = state.userMessage.ifBlank { "二维码已过期，重新生成一个" }
                    statusIsError = true
                    qrCode = null
                    break
                }
                ClawBotLoginStatus.ALREADY_BOUND -> {
                    statusText = state.userMessage.ifBlank { "这个微信号已经连过助手了，如需更换请重新生成" }
                    statusIsError = false
                    qrCode = null
                    break
                }
                ClawBotLoginStatus.VERIFY_CODE_NEEDED, ClawBotLoginStatus.ERROR -> {
                    statusText = state.userMessage.ifBlank { "绑定没成功，重新生成二维码再试" }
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
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.surfaceCard,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(
                    text = "关闭",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                )
                Text(
                    text = "微信官方助手",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            VelaHairline(startIndent = 0.dp)

            if (isBound) {
                VelaSwitchRow(
                    title = if (config.enabled) "已连接 · 正在后台接收" else "已连接 · 已暂停同步",
                    subtitle = "在微信里转发内容给助手，Vela 会帮你整理要点",
                    checked = config.enabled,
                    onCheckedChange = { enabled ->
                        store.saveConfig(config.copy(enabled = enabled))
                        if (enabled) ProactiveRuntime.wakeWeChatBotPolling(app)
                        refreshTick++
                    },
                )
                VelaHairline()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VelaCapsuleButton(
                        text = if (testingSend) "发送中…" else "发测试消息",
                        onClick = {
                            val token = store.loadBotToken().orEmpty()
                            val latest = store.config()
                            if (latest.lastUserId.isBlank() || latest.lastContextToken.isBlank()) {
                                statusText = "先在微信里给助手发一句「你好」，之后就能互发消息了"
                                statusIsError = false
                                return@VelaCapsuleButton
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
                                statusText = if (res.success) "测试消息已发到微信里的助手窗口" else res.errorMessage
                                statusIsError = !res.success
                            }
                        },
                        enabled = !testingSend,
                        primary = false,
                        modifier = Modifier.weight(1f),
                    )
                    VelaCapsuleButton(
                        text = "断开并解绑",
                        onClick = { confirmUnbind = !confirmUnbind },
                        primary = false,
                        destructive = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (confirmUnbind) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "断开后会清除本机的助手凭据，需要重新扫码绑定。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            VelaCapsuleButton(
                                text = "确认断开",
                                onClick = {
                                    store.clear()
                                    qrCode = null
                                    qrBitmap = null
                                    confirmUnbind = false
                                    statusText = "已断开并清除本机凭据"
                                    statusIsError = false
                                    refreshTick++
                                },
                                destructive = true,
                            )
                            VelaCapsuleButton(
                                text = "再想想",
                                onClick = { confirmUnbind = false },
                                primary = false,
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "用微信扫码绑定官方助手，不读取微信聊天界面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp),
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
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val bmp = qrBitmap
                        Box(
                            modifier = Modifier.size(234.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null) {
                                // QR codes always need a light quiet zone to scan reliably.
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = androidx.compose.ui.graphics.Color.White,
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
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (bmp != null) {
                                VelaCapsuleButton(
                                    text = "保存到相册",
                                    onClick = {
                                        val saved = saveQrToGallery(context, bmp)
                                        Toast.makeText(
                                            context,
                                            if (saved) "已存到相册，去微信「扫一扫 → 相册」即可绑定" else "保存失败，可以先截屏或复制链接",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            VelaCapsuleButton(
                                text = "复制链接",
                                onClick = {
                                    val link = qrCode?.qrcodeImgContent.orEmpty()
                                    if (link.isNotBlank()) {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("微信绑定链接", link))
                                        Toast.makeText(context, "已复制绑定链接，可发给微信文件传输助手打开", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                primary = false,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = "重新生成二维码",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = colors.accentBlue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) { fetchNewQr() }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    VelaCapsuleButton(
                        text = "生成绑定二维码",
                        onClick = { fetchNewQr() },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
            }

            if (statusText.isNotBlank()) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusIsError) colors.danger else colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                )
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
