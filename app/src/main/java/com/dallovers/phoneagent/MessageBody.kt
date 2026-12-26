package com.dallovers.phoneagent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dallovers.phoneagent.ui.chat.InlineMarkdownToken
import com.dallovers.phoneagent.ui.chat.MarkdownAlertKind
import com.dallovers.phoneagent.ui.chat.MarkdownBlock
import com.dallovers.phoneagent.ui.chat.MarkdownListItem
import com.dallovers.phoneagent.ui.chat.MarkdownTableAlign
import com.dallovers.phoneagent.ui.chat.MarkdownTableLayout
import com.dallovers.phoneagent.ui.chat.VelaMarkdownParser
import com.dallovers.phoneagent.ui.theme.VelaExtendedColors
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import kotlinx.coroutines.delay

/** Presentation only: original messages and exported code remain byte-for-byte intact. */
internal fun narrativeText(text: String): String =
    if ("\\n\\n" in text && "```" !in text && !Regex("[A-Za-z]:\\\\").containsMatchIn(text)) {
        text.replace("\\n", "\n")
    } else {
        text
    }

@Composable
internal fun MessageBody(text: String, modifier: Modifier = Modifier) {
    val colors = VelaThemeTokens.colors
    val bodyColor = colors.textPrimary
    val blocks = remember(text) { VelaMarkdownParser.parseBlocks(text) }

    SelectionContainer {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> MarkdownHeadingView(block, colors)
                    is MarkdownBlock.Paragraph -> Text(
                        text = rememberInlineAnnotated(block.text, colors),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                        color = bodyColor,
                    )
                    is MarkdownBlock.CodeBlock -> MarkdownCodeCard(block, colors)
                    is MarkdownBlock.Quote -> MarkdownQuoteCard(block, colors)
                    is MarkdownBlock.ListGroup -> MarkdownListGroupView(block.items, colors)
                    is MarkdownBlock.Table -> MarkdownTableCard(block, colors)
                    MarkdownBlock.Divider -> HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = colors.outlineSubtle,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownHeadingView(heading: MarkdownBlock.Heading, colors: VelaExtendedColors) {
    val style: TextStyle = when (heading.level) {
        1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
        2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp)
        3 -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp)
        else -> MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(top = if (heading.level <= 2) 4.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (heading.level == 2) {
            Box(
                Modifier
                    .width(3.5.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.mintPulse)
            )
        }
        Text(
            text = rememberInlineAnnotated(heading.text, colors),
            style = style,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun MarkdownListGroupView(items: List<MarkdownListItem>, colors: VelaExtendedColors) {
    val bodyColor = colors.textPrimary
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (item.indentLevel * 14).dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (item.checked) {
                    true -> Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = colors.mintContainer,
                        border = BorderStroke(1.dp, colors.mintPulse.copy(alpha = 0.55f)),
                        modifier = Modifier.padding(top = 3.dp).size(17.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AgentGlyph("check", color = colors.mintPulse, modifier = Modifier.size(12.dp))
                        }
                    }
                    false -> Box(
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .size(17.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceElevated),
                    )
                    null -> if (item.marker == "•") {
                        Box(
                            modifier = Modifier
                                .padding(top = 9.dp, start = 2.dp, end = 2.dp)
                                .size(5.5.dp)
                                .clip(CircleShape)
                                .background(colors.brandPrimary),
                        )
                    } else {
                        Text(
                            text = item.marker,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = colors.brandPrimary,
                            modifier = Modifier.padding(top = 1.dp).widthIn(min = 20.dp),
                        )
                    }
                }
                Text(
                    text = rememberInlineAnnotated(item.text, colors),
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                    color = if (item.checked == true) colors.textSecondary else bodyColor,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MarkdownQuoteCard(quote: MarkdownBlock.Quote, colors: VelaExtendedColors) {
    val (accent, container) = when (quote.alert) {
        MarkdownAlertKind.TIP -> colors.mintPulse to colors.mintContainer
        MarkdownAlertKind.WARNING -> colors.warning to colors.warningContainer
        MarkdownAlertKind.CAUTION -> colors.danger to colors.dangerContainer
        MarkdownAlertKind.IMPORTANT -> colors.brandPrimary to colors.skyContainer
        MarkdownAlertKind.NOTE -> colors.skyInfo to colors.skyContainer
        null -> colors.brandPrimary to colors.surfaceElevated
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = container,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.5.dp).fillMaxHeight().background(accent))
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (quote.alert != null) {
                    Text(
                        text = quote.alert.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                }
                if (quote.text.isNotBlank()) {
                    Text(
                        text = rememberInlineAnnotated(quote.text, colors),
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                        color = colors.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownCodeCard(block: MarkdownBlock.CodeBlock, colors: VelaExtendedColors) {
    val context = LocalContext.current
    var copied by remember(block.code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceCard.copy(alpha = if (colors.isDark) 0.45f else 0.65f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AgentGlyph("code", color = colors.textSecondary, modifier = Modifier.size(14.dp))
                    Text(
                        text = block.language.ifBlank { "代码" },
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (copied) colors.mintContainer else Color.Transparent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("代码", block.code))
                            copied = true
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AgentGlyph(
                            name = if (copied) "check" else "copy",
                            color = if (copied) colors.mintPulse else colors.brandPrimary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = if (copied) "已复制" else "复制代码",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (copied) colors.onMintContainer else colors.brandPrimary,
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.outlineSubtle)
            Text(
                text = block.code,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                ),
                color = colors.textPrimary,
            )
        }
    }
}

@Composable
private fun MarkdownTableCard(table: MarkdownBlock.Table, colors: VelaExtendedColors) {
    val colCount = table.headers.size
    val fontScale = LocalDensity.current.fontScale
    val columnWidths = remember(table, fontScale) {
        (0 until colCount).map { col ->
            val maxChars = maxOf(
                table.headers.getOrElse(col) { "" }.length,
                table.rows.maxOfOrNull { it.getOrElse(col) { "" }.length } ?: 0,
            )
            MarkdownTableLayout.columnWidthDp(maxChars, fontScale).dp
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            // Table Header Row
            Row(
                modifier = Modifier.background(colors.surfaceElevated),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                table.headers.forEachIndexed { colIndex, header ->
                    val align = table.alignments.getOrElse(colIndex) { MarkdownTableAlign.LEFT }
                    Text(
                        text = rememberInlineAnnotated(header, colors),
                        modifier = Modifier
                            .width(columnWidths[colIndex])
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        textAlign = align.toComposeAlign(),
                    )
                }
            }
            HorizontalDivider(color = colors.outlineSubtle)
            // Table Data Rows
            table.rows.forEachIndexed { rowIndex, row ->
                val stripeColor = if (rowIndex % 2 == 1) {
                    colors.bgCanvas
                } else {
                    colors.surfaceCard
                }
                if (rowIndex > 0) {
                    HorizontalDivider(color = colors.outlineSubtle)
                }
                Row(
                    modifier = Modifier.background(stripeColor),
                    verticalAlignment = Alignment.Top,
                ) {
                    row.forEachIndexed { colIndex, cell ->
                        val align = table.alignments.getOrElse(colIndex) { MarkdownTableAlign.LEFT }
                        Text(
                            text = rememberInlineAnnotated(cell, colors),
                            modifier = Modifier
                                .width(columnWidths[colIndex])
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                            color = colors.textPrimary,
                            textAlign = align.toComposeAlign(),
                        )
                    }
                }
            }
        }
    }
}

private fun MarkdownTableAlign.toComposeAlign(): TextAlign = when (this) {
    MarkdownTableAlign.LEFT -> TextAlign.Start
    MarkdownTableAlign.CENTER -> TextAlign.Center
    MarkdownTableAlign.RIGHT -> TextAlign.End
}

@Composable
private fun rememberInlineAnnotated(text: String, colors: VelaExtendedColors): AnnotatedString =
    remember(text, colors.isDark) {
        val tokens = VelaMarkdownParser.parseInline(text)
        buildAnnotatedString {
            tokens.forEach { token ->
                when (token) {
                    is InlineMarkdownToken.Plain -> append(token.text)
                    is InlineMarkdownToken.Bold -> {
                        pushStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                background = colors.mintContainer,
                            )
                        )
                        append(token.text)
                        pop()
                    }
                    is InlineMarkdownToken.Italic -> {
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append(token.text)
                        pop()
                    }
                    is InlineMarkdownToken.Code -> {
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                background = colors.surfaceElevated,
                                color = if (colors.isDark) colors.mintPulse else colors.brandPrimary,
                            )
                        )
                        append(" ${token.text} ")
                        pop()
                    }
                    is InlineMarkdownToken.Strike -> {
                        pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = colors.textSecondary))
                        append(token.text)
                        pop()
                    }
                    is InlineMarkdownToken.Link -> {
                        val linkStyles = TextLinkStyles(
                            style = SpanStyle(
                                color = colors.brandPrimary,
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Medium,
                            )
                        )
                        pushLink(LinkAnnotation.Url(token.url, styles = linkStyles))
                        append(token.label)
                        pop()
                    }
                }
            }
        }
    }
