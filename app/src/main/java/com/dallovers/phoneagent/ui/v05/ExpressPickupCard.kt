package com.dallovers.phoneagent.ui.v05

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dallovers.phoneagent.AgentGlyph
import com.dallovers.phoneagent.autonomy.ExpressPickup
import com.dallovers.phoneagent.ui.theme.VelaThemeTokens
import com.dallovers.phoneagent.v05.V05UiLogic
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Collapsible「今日待取快递」card pinned in the Proactive center. Keeps pickup codes one tap
 * away from the clipboard and lets the owner cross an item off as picked up.
 */
@Composable
fun ExpressPickupCard(
    pickups: List<ExpressPickup>,
    onMarkPickedUp: (ExpressPickup) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VelaThemeTokens.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var struck by remember { mutableStateOf(setOf<String>()) }
    if (pickups.isEmpty() && struck.isEmpty()) return
    val count = pickups.size

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = false) {
                contentDescription = "今日待取快递，共 $count 件，" + if (expanded) "已展开" else "已折叠"
            },
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.outlineSubtle),
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Surface(
                onClick = { expanded = !expanded },
                color = colors.surfaceCard,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.warningContainer,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AgentGlyph("file", color = colors.warning, modifier = Modifier.size(17.dp))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = V05UiLogic.pickupCardSummary(count),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (expanded) "点一下收起" else "点开看待取码和驿站",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                    AgentGlyph(
                        if (expanded) "chevron_up" else "chevron_down",
                        color = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (expanded) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                Column(
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .heightIn(max = 190.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    pickups.forEachIndexed { index, pickup ->
                        if (index > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineSubtle)
                        val isStruck = pickup.id in struck
                        val code = pickup.pickupCode.ifBlank { pickup.trackingNumber }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = pickup.pickupCode.ifBlank { "运单 ${pickup.trackingNumber.takeLast(8)}" },
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = if (isStruck) colors.textSecondary else colors.textPrimary,
                                    textDecoration = if (isStruck) TextDecoration.LineThrough else null,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val stationLine = V05UiLogic.pickupStationLine(pickup.station, pickup.company)
                                if (stationLine.isNotBlank()) {
                                    Text(
                                        text = stationLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        textDecoration = if (isStruck) TextDecoration.LineThrough else null,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isStruck) {
                                Text(
                                    text = "已取件 ✓",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.mintPulse,
                                    maxLines = 1,
                                )
                            } else {
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            if (code.isBlank()) return@OutlinedButton
                                            clipboard.setText(AnnotatedString(code))
                                            Toast.makeText(context, "取件码已复制", Toast.LENGTH_SHORT).show()
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.heightIn(min = 32.dp),
                                    ) {
                                        Text(
                                            text = if (pickup.pickupCode.isNotBlank()) "复制取件码" else "复制单号",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            if (pickup.id in struck) return@OutlinedButton
                                            struck = struck + pickup.id
                                            scope.launch {
                                                delay(320)
                                                onMarkPickedUp(pickup)
                                                delay(600)
                                                struck = struck - pickup.id
                                            }
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.heightIn(min = 32.dp),
                                    ) {
                                        Text("已取件", style = MaterialTheme.typography.labelMedium, color = colors.mintPulse)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                }
            }
        }
    }
}
