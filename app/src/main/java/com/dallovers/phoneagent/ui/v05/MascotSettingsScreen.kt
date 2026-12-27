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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dallovers.phoneagent.autonomy.MascotSkinManifestParser
import com.dallovers.phoneagent.autonomy.SkinParseResult
import com.dallovers.phoneagent.overlay.MascotSkinStore
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.components.VelaSegmentedControl
import com.dallovers.phoneagent.ui.theme.VelaSpacing
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.MascotSettings
import com.dallovers.phoneagent.v05.MascotSize
import com.dallovers.phoneagent.v05.VelaV05Controller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 「桌面悬浮萌宠」设置与换肤页. Built-in preview is drawn natively (static + animated side by
 * side) so it works offline in both light and dark themes; custom GIF/WebP or a local sprite
 * pack is stored by URI in the owner's own phone and never uploaded.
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
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        notice = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(context, uri)
                    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                    val lower = name.lowercase()
                    val kind = when {
                        mime.contains("gif") || lower.endsWith(".gif") -> "GIF"
                        mime.contains("webp") || lower.endsWith(".webp") -> "WEBP"
                        else -> throw IllegalArgumentException("只支持 GIF 或 WebP 动图，换一个文件试试")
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
                notice = "换好了：$name"
                Toast.makeText(context, "换好了：$name", Toast.LENGTH_SHORT).show()
            }.onFailure { failure ->
                error = failure.message ?: "这个文件用不了，换一个试试"
            }
        }
    }

    val packPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        notice = null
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
                            } ?: throw IllegalArgumentException("压缩包里没找到 pet.json 或 manifest.json")
                        }
                        lower.endsWith(".json") || mime.contains("json") || mime.startsWith("text/") -> {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                readLimited(input).toString(Charsets.UTF_8)
                            } ?: throw IllegalArgumentException("这个配置文件打不开，换一个试试")
                        }
                        else -> throw IllegalArgumentException("请选择皮肤包的 .zip 或 pet.json 文件")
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
                notice = "新皮肤已经选好了：$name"
                Toast.makeText(context, "新皮肤已经选好了：$name", Toast.LENGTH_SHORT).show()
            }.onFailure { failure ->
                error = failure.message ?: "这个皮肤包用不了，换一个试试"
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = VelaSpacing.lg, vertical = VelaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "桌面悬浮萌宠",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
        )
        Text(
            text = "让奶龙待在屏幕边上陪你：不挡字、进微信和支付应用会自动隐身避让，点一下就能帮你看页面、盯更新或记日历。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        val nailongPreview = remember(context) { loadNailongFirstFrame(context) }
        // Built-in Nailong preview: static + animated, side by side.
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "奶龙桌宠（默认）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                V05Tag(text = "内置默认", container = colors.mintContainer, content = colors.onMintContainer)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PreviewTile(
                    label = "静态",
                    modifier = Modifier.weight(1f),
                ) { _ ->
                    if (nailongPreview != null) {
                        Image(
                            bitmap = nailongPreview,
                            contentDescription = "奶龙静态预览",
                            modifier = Modifier.fillMaxSize().padding(6.dp),
                        )
                    } else {
                        MintDragon(progress = 0f, bob = 0f, modifier = Modifier.fillMaxSize())
                    }
                }
                PreviewTile(
                    label = "动态",
                    modifier = Modifier.weight(1f),
                ) { bob ->
                    if (nailongPreview != null) {
                        Image(
                            bitmap = nailongPreview,
                            contentDescription = "奶龙动态预览",
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp)
                                .graphicsLayer {
                                    translationY = -bob * 6f
                                    scaleY = 1f + bob * 0.04f
                                },
                        )
                    } else {
                        MintDragon(progress = bob, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            Text(
                text = "桌面奶龙内置 9 套状态动作（待机、思考、穿西装干活、开心大笑等），切进微信或支付应用时会自动隐身。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }

        // Custom skin card
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            Text(
                text = "自定义换肤",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = "可以换上你喜欢的本地动图或桌宠皮肤，只保存在自己手机里，不会上传。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (settings.hasCustomSkin) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.bgCanvas,
                    border = BorderStroke(1.dp, colors.outlineSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (settings.customSkinKind == "GIF" || settings.customSkinKind == "WEBP") {
                            CustomAnimatedSkinPreview(
                                uri = settings.customSkinUri,
                                modifier = Modifier
                                    .size(58.dp)
                                    .background(colors.mintContainer, RoundedCornerShape(12.dp)),
                            )
                        } else {
                            Surface(shape = RoundedCornerShape(12.dp), color = colors.mintContainer, modifier = Modifier.size(58.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    V05Tag(text = "皮肤包", container = Color.Transparent, content = colors.onMintContainer)
                                }
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = settings.customSkinName.ifBlank { "自定义皮肤" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when (settings.customSkinKind) {
                                    "GIF" -> "本地 GIF 动图 · 仅保存在本机"
                                    "WEBP" -> "本地 WebP 动图 · 仅保存在本机"
                                    else -> "本地精灵皮肤包 · 仅保存在本机"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = { if (!busy) imagePicker.launch(arrayOf("image/*")) },
                enabled = !busy,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
            ) { Text("选择本地动图（GIF / WebP）") }
            OutlinedButton(
                onClick = { if (!busy) packPicker.launch(arrayOf("*/*")) },
                enabled = !busy,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
            ) { Text("选择精灵皮肤包（ZIP / pet.json）") }
            if (busy) {
                Text(
                    text = "正在检查这个文件…",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
            error?.let { message ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.dangerContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            notice?.let { message ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.mintContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onMintContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            if (settings.hasCustomSkin) {
                TextButton(
                    onClick = {
                        controller.resetMascotSkin()
                        notice = "已经换回默认的奶龙桌宠"
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("恢复默认奶龙") }
            }
        }

        // Switches card
        VelaCard(contentPadding = PaddingValues(14.dp)) {
            SettingSwitchRow(
                title = "打开桌面悬浮萌宠",
                subtitle = "开关打开后，桌宠会待在屏幕边上；首次使用需要按提示开启 Vela 的辅助服务。",
                checked = settings.enabled,
                onCheckedChange = { controller.setMascotEnabled(it) },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("桌宠大小", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                    Text("小一点不挡内容，大一点更容易点中。", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
                VelaSegmentedControl(
                    options = MascotSize.entries.map { it.label },
                    selectedIndex = MascotSize.entries.indexOf(settings.size),
                    onSelect = { index -> controller.setMascotSize(MascotSize.entries[index]) },
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
            SettingSwitchRow(
                title = "贴边半隐",
                subtitle = "松手后自动靠边藏起一半，不挡字；轻轻拖一下就能拉出来。",
                checked = settings.edgeHide,
                onCheckedChange = { controller.setMascotEdgeHide(it) },
            )
        }

        Text(
            text = "换肤只是换个样子，桌宠能帮你做的事和权限都不会变。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = VelaThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun PreviewTile(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (Float) -> Unit,
) {
    val colors = VelaThemeTokens.colors
    val transition = rememberInfiniteTransition(label = "mintDragonPreview")
    val bob by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bob",
    )
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = colors.mintContainer,
        border = BorderStroke(1.dp, colors.outlineSubtle),
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp),
                contentAlignment = Alignment.Center,
            ) {
                content(bob)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = colors.onMintContainer,
                textAlign = TextAlign.Center,
            )
        }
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
            V05Tag(text = "动图", container = Color.Transparent, content = VelaThemeTokens.colors.onMintContainer)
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
