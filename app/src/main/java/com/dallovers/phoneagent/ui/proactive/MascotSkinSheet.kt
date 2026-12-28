package com.dallovers.phoneagent.ui.proactive

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.overlay.MascotSkinStore
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.ui.settings.VelaGroupLabel
import com.dallovers.phoneagent.ui.settings.VelaHairline
import com.dallovers.phoneagent.ui.settings.VelaRow
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "桌面奶龙" sheet: lets the owner switch skins or import a local GIF / WebP / pack
 * (stored in filesDir only). Rebuilt in v0.7 as a clean hairline list.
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .padding(bottom = 18.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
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
                    text = "桌面奶龙",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            VelaHairline(startIndent = 0.dp)

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("正在使用", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    Text(
                        text = current.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                    )
                }
            }

            VelaGroupLabel(text = "换个样子", topPadding = 12.dp)
            skins.forEachIndexed { index, skin ->
                val isCurrent = skin.id == current.id
                if (index > 0) VelaHairline(startIndent = 35.dp)
                VelaRow(
                    glyph = when {
                        skin.assetBase != null -> "spark"
                        skin.isSingleImage -> "image"
                        else -> "folder"
                    },
                    title = skin.name,
                    subtitle = when {
                        skin.assetBase != null -> "内置"
                        skin.isSingleImage -> "本地动图"
                        else -> "皮肤包"
                    },
                    titleWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    onClick = {
                        if (!busy && !isCurrent) {
                            store.select(skin)
                            refresh++
                            VelaMascotOverlay.reloadCurrentSkin()
                            Toast.makeText(context, "换好了：${skin.name}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isCurrent) {
                                AgentGlyph("check", color = colors.accentBlue, modifier = Modifier.size(16.dp))
                            }
                            if (skin.id != store.defaultSkin.id) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = !busy, role = Role.Button) {
                                            if (store.deleteSkin(skin)) {
                                                refresh++
                                                VelaMascotOverlay.reloadCurrentSkin()
                                                Toast.makeText(context, "已删掉这个皮肤", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        .semantics { contentDescription = "删除皮肤 ${skin.name}" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AgentGlyph("close", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    },
                    showChevron = false,
                )
            }

            VelaGroupLabel(text = "添加", topPadding = 20.dp)
            VelaRow(
                glyph = "image",
                title = "从手机里选动图",
                onClick = { if (!busy) imagePicker.launch(arrayOf("image/gif", "image/webp", "image/png")) },
            )
            VelaHairline(startIndent = 35.dp)
            VelaRow(
                glyph = "folder",
                title = "选择桌宠皮肤包",
                onClick = { if (!busy) packPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
            )
        }
    }
}
