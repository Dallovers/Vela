package com.dallovers.phoneagent.ui.proactive

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.overlay.MascotSkin
import com.dallovers.phoneagent.overlay.MascotSkinStore
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.ui.components.VelaCard
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "桌面奶龙" sheet: explains how the floating mascot works and lets the owner switch skins
 * or import a local GIF / WebP / `pet.json + spritesheet` pack (stored in filesDir only).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MascotSkinSheet(onDismiss: () -> Unit) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { MascotSkinStore(context) }
    var refresh by remember { mutableIntStateOf(0) }
    val skins = remember(refresh) { store.skins() }
    val current = remember(refresh) { store.currentSkin() }
    var busy by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.importImage(uri).getOrThrow() } }
            busy = false
            result.onSuccess { skin ->
                refresh++
                VelaMascotOverlay.reloadCurrentSkin()
                Toast.makeText(context, "换好了：${skin.name}", Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                Toast.makeText(context, error.message ?: "这个文件用不了，换一个试试", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val packPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.importPack(uri).getOrThrow() } }
            busy = false
            result.onSuccess { skin ->
                refresh++
                VelaMascotOverlay.reloadCurrentSkin()
                Toast.makeText(context, "新样子已经换上：${skin.name}", Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                Toast.makeText(context, error.message ?: "这个压缩包用不了，换一个试试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceCard) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "桌面奶龙",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
            Text(
                text = "打开 Vela 的辅助服务后，奶龙会待在屏幕边上。拖着能挪位置，松手会靠在边上半藏，不挡字；点一下能总结当前页面、帮你盯着更新、记日历或直接问 Vela；长按可以先藏起来，随时从通知栏叫回来。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )

            VelaCard(containerColor = colors.bgCanvas) {
                Text("现在用的是：${current.name}", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                Text(
                    text = "内置是奶龙（会呼吸、托腮思考、穿西装干活、开心大笑）。累了也可以换成本地动图。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            Text("换个样子", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            skins.forEach { skin ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = skin.name + if (skin.id == current.id) "（正在用）" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = when (skin) {
                                is MascotSkin.SpriteGrid -> if (skin.assetDir != null) "内置奶龙" else "精灵图皮肤"
                                is MascotSkin.AnimatedFile -> "本地动图"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                    if (skin.id != current.id) {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                store.select(skin)
                                refresh++
                                VelaMascotOverlay.reloadCurrentSkin()
                                Toast.makeText(context, "换好了：${skin.name}", Toast.LENGTH_SHORT).show()
                            },
                        ) { Text("用它") }
                    }
                    if (skin.id != store.defaultSkin.id) {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                if (store.deleteSkin(skin)) {
                                    refresh++
                                    VelaMascotOverlay.reloadCurrentSkin()
                                    Toast.makeText(context, "已删掉这个皮肤", Toast.LENGTH_SHORT).show()
                                }
                            },
                        ) { Text("删掉", color = colors.textSecondary) }
                    }
                }
                HorizontalDivider(color = colors.outlineSubtle)
            }

            TextButton(
                enabled = !busy,
                onClick = { imagePicker.launch(arrayOf("image/gif", "image/webp", "image/png")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("从手机里选一张动图（GIF / WebP）") }
            TextButton(
                enabled = !busy,
                onClick = { packPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("导入喜欢的桌宠包（压缩包里有 pet.json 和精灵图）") }
            Text(
                text = "导入的皮肤只存在这台手机上，不会上传，也不会混进 Vela 的安装包。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
    }
}
