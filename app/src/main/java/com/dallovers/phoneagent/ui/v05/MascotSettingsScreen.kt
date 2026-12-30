package com.dallovers.phoneagent.ui.v05

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.autonomy.MascotSkinManifestParser
import com.dallovers.phoneagent.autonomy.SkinParseResult
import com.dallovers.phoneagent.overlay.MascotSkinStore
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.ui.components.VelaFloatingToast
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaRow
import com.dallovers.phoneagent.ui.settings.VelaSwitchRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.MascotSize
import com.dallovers.phoneagent.v05.VelaV05Controller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 「桌面悬浮萌宠」v0.7: one calm animated preview, plain hairline rows, zero stacked cards.
 * Built-in preview is drawn natively and works offline in light and dark; custom GIF/WebP or a
 * local sprite pack is stored by URI on the owner's phone and never uploaded.
 */
@Composable
fun MascotSettingsScreen(
    controller: VelaV05Controller,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by controller.mascot.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(context, uri)
                    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                    val lower = name.lowercase()
                    val kind = when {
                        mime.contains("gif") || lower.endsWith(".gif") -> "GIF"
                        mime.contains("webp") || lower.endsWith(".webp") -> "WEBP"
                        else -> throw IllegalArgumentException("这个文件不是能用的动图，换一个试试")
                    }
                    // Validate that the image can actually be decoded before remembering it.
                    runCatching {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri))
                    }.getOrElse { throw IllegalArgumentException("这张动图打不开，换一个文件试试") }
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    name to kind
                }
            }
            busy = false
            result.onSuccess { (name, kind) ->
                controller.setMascotCustomSkin(uri.toString(), name, kind)
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        MascotSkinStore(context).importImage(uri)
                        VelaMascotOverlay.reloadCurrentSkin()
                    }
                }
                flash = "换好了：$name"
            }.onFailure { failure ->
                error = failure.message ?: "这个文件用不了，换一个试试"
            }
        }
    }

    val packPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = queryDisplayName(context, uri)
                    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                    val lower = fileName.lowercase()
                    val parser = MascotSkinManifestParser()
                    val jsonText = when {
                        lower.endsWith(".zip") || mime.contains("zip") -> {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                ZipInputStream(input).use { zip ->
                                    var found: String? = null
                                    while (true) {
                                        val entry = zip.nextEntry ?: break
                                        if (entry.isDirectory) continue
                                        val entryName = entry.name.lowercase()
                                        if (entryName.endsWith("pet.json") || entryName.endsWith("manifest.json")) {
                                            found = readLimited(zip).toString(Charsets.UTF_8)
                                            break
                                        }
                                    }
                                    found
                                }
                            } ?: throw IllegalArgumentException("这个皮肤包里没找到需要的配置文件，换一个试试")
                        }
                        lower.endsWith(".json") || mime.contains("json") || mime.startsWith("text/") -> {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                readLimited(input).toString(Charsets.UTF_8)
                            } ?: throw IllegalArgumentException("这个配置文件打不开，换一个试试")
                        }
                        else -> throw IllegalArgumentException("这个文件不是桌宠皮肤包，换一个试试")
                    }
                    val manifest = when (val parsed = parser.parse(jsonText)) {
                        is SkinParseResult.Success -> parsed.manifest
                        is SkinParseResult.Invalid -> throw IllegalArgumentException(parsed.reason)
                    }
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    manifest.displayName.ifBlank { fileName.ifBlank { "自定义皮肤包" } } to "PACK"
                }
            }
            busy = false
            result.onSuccess { (name, kind) ->
                controller.setMascotCustomSkin(uri.toString(), name, kind)
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        MascotSkinStore(context).importPack(uri)
                        VelaMascotOverlay.reloadCurrentSkin()
                    }
                }
                flash = "新皮肤已经选好了：$name"
            }.onFailure { failure ->
                error = failure.message ?: "这个皮肤包用不了，换一个试试"
            }
        }
    }

    val nailongPreview = remember(context) { loadNailongFirstFrame(context) }
    val transition = rememberInfiniteTransition(label = "mascotPreview")
    val bob by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bob",
    )

    Box(modifier = modifier.fillMaxSize().background(colors.bgCanvas)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 6.dp, bottom = 36.dp),
        ) {
            VelaGroupLabel(text = "奶龙桌宠", topPadding = 4.dp)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = colors.surfaceCard,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (nailongPreview != null) {
                            Image(
                                bitmap = nailongPreview,
                                contentDescription = "奶龙预览",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp)
                                    .graphicsLayer {
                                        translationY = -bob * 5f
                                        scaleY = 1f + bob * 0.03f
                                    },
                            )
                        } else {
                            MintDragon(progress = bob, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Text(
                        text = "默认奶龙",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
            }

            if (settings.hasCustomSkin) {
                VelaGroupLabel(text = "当前皮肤", topPadding = 20.dp)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (settings.customSkinKind == "GIF" || settings.customSkinKind == "WEBP") {
                        CustomAnimatedSkinPreview(
                            uri = settings.customSkinUri,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceElevated),
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceElevated,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                V05Tag(text = "皮肤包", container = Color.Transparent, content = colors.textSecondary)
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = settings.customSkinName.ifBlank { "自定义皮肤" },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (settings.customSkinKind == "GIF" || settings.customSkinKind == "WEBP") "本地动图" else "本地皮肤包",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            VelaGroupLabel(text = "自定义换肤", topPadding = 22.dp)
            VelaRow(
                glyph = "image",
                title = "选择本地动图",
                onClick = { if (!busy) imagePicker.launch(arrayOf("image/*")) },
            )
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "folder",
                title = "选择桌宠皮肤包",
                onClick = { if (!busy) packPicker.launch(arrayOf("*/*")) },
            )
            if (settings.hasCustomSkin) {
                VelaHairline(startIndent = 35.dp)
                VelaRow(
                    glyph = "close",
                    title = "恢复默认奶龙",
                    onClick = {
                        controller.resetMascotSkin()
                        error = null
                        flash = "已经换回默认的奶龙桌宠"
                    },
                    showChevron = false,
                )
            }
            if (busy) {
                Text(
                    text = "正在检查这个文件…",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }

            VelaGroupLabel(text = "显示", topPadding = 22.dp)
            VelaSwitchRow(
                title = "打开桌面悬浮萌宠",
                checked = settings.enabled,
                onCheckedChange = { controller.setMascotEnabled(it) },
            )
            VelaHairline()
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "桌宠大小",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary,
                )
                VelaSegmentedControl(
                    options = MascotSize.entries.map { it.label },
                    selectedIndex = MascotSize.entries.indexOf(settings.size),
                    onSelect = { index -> controller.setMascotSize(MascotSize.entries[index]) },
                )
            }
            VelaHairline()
            VelaSwitchRow(
                title = "贴边半隐",
                checked = settings.edgeHide,
                onCheckedChange = { controller.setMascotEdgeHide(it) },
            )
            Spacer(Modifier.height(12.dp))
        }

        VelaFloatingToast(
            message = flash,
            onDismiss = { flash = null },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

/** Native vector illustration of Vela's mint dragon; [progress] 0..1 drives breathing + tail sway. */
@Composable
private fun MintDragon(
    progress: Float,
    modifier: Modifier = Modifier,
    bob: Float = progress,
) {
    val t = progress.coerceIn(0f, 1f)
    Canvas(modifier) {
        val u = size.minDimension / 100f
        val originX = (size.width - 100f * u) / 2f
        val originY = (size.height - 100f * u) / 2f + (1f - bob) * 2.2f * u
        fun p(x: Float, y: Float) = Offset(originX + x * u, originY + y * u)
        val body = Color(0xFF22C58B)
        val bodyDark = Color(0xFF0E9F76)
        val belly = Color(0xFFE3FBF1)
        val ink = Color(0xFF083B32)
        val blush = Color(0xFFFF9BB1)

        // Tail (sways with progress)
        val tail = Path().apply {
            val sway = (t - 0.5f) * 10f
            moveTo(originX + 66f * u, originY + 70f * u)
            quadraticTo(
                originX + (82f + sway * 0.4f) * u, originY + (76f + sway * 0.2f) * u,
                originX + (84f + sway) * u, originY + (58f - sway * 0.4f) * u,
            )
            quadraticTo(
                originX + (82f + sway * 0.6f) * u, originY + (74f + sway * 0.2f) * u,
                originX + 64f * u, originY + 80f * u,
            )
            close()
        }
        drawPath(tail, bodyDark)
        // Little tail tip spark
        drawCircle(Color(0xFF8CF5CF), radius = 4.2f * u, center = p(84f + (t - 0.5f) * 10f, 58f - (t - 0.5f) * 4f))

        // Feet
        drawRoundRect(bodyDark, topLeft = p(32f, 80f), size = Size(16f * u, 9f * u), cornerRadius = CornerRadius(4.5f * u))
        drawRoundRect(bodyDark, topLeft = p(54f, 80f), size = Size(16f * u, 9f * u), cornerRadius = CornerRadius(4.5f * u))

        // Body
        drawRoundRect(body, topLeft = p(27f, 49f), size = Size(52f * u, 38f * u), cornerRadius = CornerRadius(19f * u))
        // Belly
        drawRoundRect(belly, topLeft = p(38f, 59f), size = Size(30f * u, 22f * u), cornerRadius = CornerRadius(11f * u))
        // Belly lines
        drawLine(bodyDark.copy(alpha = 0.28f), p(46f, 67f), p(60f, 67f), 1.1f * u, StrokeCap.Round)
        drawLine(bodyDark.copy(alpha = 0.28f), p(48f, 73f), p(58f, 73f), 1.1f * u, StrokeCap.Round)

        // Tiny wings
        val wing = Path().apply {
            moveTo(originX + 30f * u, originY + 55f * u)
            quadraticTo(originX + 13f * u, originY + 47f * u, originX + 18f * u, originY + 64f * u)
            quadraticTo(originX + 22f * u, originY + 67f * u, originX + 31f * u, originY + 64f * u)
            close()
        }
        drawPath(wing, Color(0xFF7FE6C3))

        // Head
        drawCircle(body, radius = 23f * u, center = p(48f, 38f))
        // Horns
        val leftHorn = Path().apply {
            moveTo(originX + 33f * u, originY + 21f * u)
            lineTo(originX + 29f * u, originY + 9f * u)
            lineTo(originX + 40f * u, originY + 17f * u)
            close()
        }
        val rightHorn = Path().apply {
            moveTo(originX + 57f * u, originY + 18f * u)
            lineTo(originX + 66f * u, originY + 8f * u)
            lineTo(originX + 65f * u, originY + 22f * u)
            close()
        }
        drawPath(leftHorn, bodyDark)
        drawPath(rightHorn, bodyDark)
        // Snout highlight
        drawRoundRect(belly, topLeft = p(38f, 38f), size = Size(24f * u, 14f * u), cornerRadius = CornerRadius(7f * u))
        // Eyes (blink on second half of cycle)
        val blink = if (t > 0.82f) 0.18f else 1f
        drawOval(ink, topLeft = p(37f, 32f - (1f - blink) * 2f), size = Size(5.8f * u, 8f * u * blink))
        drawOval(ink, topLeft = p(55f, 31f - (1f - blink) * 2f), size = Size(5.8f * u, 8f * u * blink))
        drawCircle(Color.White, radius = 1.25f * u, center = p(39.2f, 34.2f))
        drawCircle(Color.White, radius = 1.25f * u, center = p(57.2f, 33.2f))
        // Nostrils
        drawCircle(ink.copy(alpha = 0.55f), radius = 1.1f * u, center = p(46f, 43f))
        drawCircle(ink.copy(alpha = 0.55f), radius = 1.1f * u, center = p(54f, 43f))
        // Cheeks
        drawCircle(blush.copy(alpha = 0.55f), radius = 3.2f * u, center = p(33f, 42f))
        drawCircle(blush.copy(alpha = 0.55f), radius = 3.2f * u, center = p(65f, 41f))
        // Smile
        drawArc(
            color = ink.copy(alpha = 0.65f),
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = p(44.5f, 40f),
            size = Size(11f * u, 7f * u),
            style = Stroke(width = 1.5f * u, cap = StrokeCap.Round),
        )
        // Soft belly shadow / ground
        drawOval(
            color = bodyDark.copy(alpha = 0.18f),
            topLeft = p(24f, 89f),
            size = Size(52f * u, 5f * u),
        )
    }
}

@Composable
private fun CustomAnimatedSkinPreview(
    uri: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val drawable by produceState<Drawable?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri)))
            }.getOrNull()
        }
    }
    if (drawable == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            V05Tag(text = "动图", container = Color.Transparent, content = VelaThemeTokens.colors.textSecondary)
        }
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "当前自定义动图预览"
            }
        },
        update = { view ->
            view.setImageDrawable(drawable)
            (drawable as? AnimatedImageDrawable)?.start()
        },
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val fromProvider = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return fromProvider?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "自定义皮肤"
}

private fun readLimited(input: InputStream, limit: Int = 512 * 1024): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > limit) throw IllegalArgumentException("文件有点大，换一个小一点的皮肤包试试")
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun loadNailongFirstFrame(context: Context): ImageBitmap? = runCatching {
    context.assets.open("mascot/nailong/spritesheet.webp").use { input ->
        val sheet = BitmapFactory.decodeStream(input) ?: return@use null
        val cellW = (sheet.width / 8).coerceAtLeast(1)
        val cellH = (sheet.height / 11).coerceAtLeast(1)
        val cropped = Bitmap.createBitmap(sheet, 0, 0, cellW, cellH)
        if (cropped !== sheet) sheet.recycle()
        cropped.asImageBitmap()
    }
}.getOrNull()
