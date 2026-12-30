package com.dallovers.phoneagent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dallovers.phoneagent.TaskSession
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens

/**
 * Quick-tools hub: plain grouped list (no tile grid, no verbose captions) that mirrors the
 * iOS-minimal settings language used across v0.7.
 */
@Composable
fun VelaAllFeaturesScreen(
    currentSession: TaskSession?,
    pendingProactiveCount: Int,
    secondaryAvailable: Boolean,
    onOpenCurrentChat: () -> Unit,
    onOpenSessionDetail: () -> Unit,
    onOpenProactive: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDemoStudio: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 36.dp),
    ) {
        if (currentSession != null) {
            Spacer(Modifier.height(6.dp))
            VelaRow(
                glyph = "chat",
                title = currentSession.title,
                subtitle = "继续刚才的对话",
                titleWeight = FontWeight.SemiBold,
                onClick = onOpenCurrentChat,
            )
        }

        VelaGroupLabel(text = "常用", topPadding = 16.dp)
        VelaRow(
            glyph = "display",
            title = "后台副屏",
            value = if (secondaryAvailable) "已就绪" else "未连接",
            onClick = onOpenControl,
        )
        VelaHairline(startIndent = 35.dp)
        VelaRow(glyph = "spark", title = "模型与账号", onClick = onOpenModels)
        VelaHairline(startIndent = 35.dp)
        VelaRow(glyph = "user", title = "主人记忆", onClick = onOpenMemory)
        VelaHairline(startIndent = 35.dp)
        VelaRow(glyph = "folder", title = "我的文件", onClick = onOpenFiles)

        VelaGroupLabel(text = "提醒")
        VelaRow(
            glyph = "bell",
            title = "主动提醒",
            value = if (pendingProactiveCount > 0) "$pendingProactiveCount 条待确认" else null,
            onClick = onOpenProactive,
        )
        VelaHairline(startIndent = 35.dp)
        VelaRow(glyph = "file", title = "运行记录", onClick = onOpenLogs)

        VelaGroupLabel(text = "外观与演示")
        VelaRow(
            glyph = if (colors.isDark) "moon" else "sun",
            title = "外观主题",
            onClick = onOpenAppearance,
        )
        VelaHairline(startIndent = 35.dp)
        VelaRow(glyph = "play", title = "比赛演示台", onClick = onOpenDemoStudio)

        VelaGroupLabel(text = "更多")
        VelaRow(glyph = "settings", title = "设置", onClick = onOpenSettings)
    }
}
