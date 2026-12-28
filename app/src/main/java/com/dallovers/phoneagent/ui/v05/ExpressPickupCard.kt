package com.dallovers.phoneagent.ui.v05

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
import com.dallovers.phoneagent.ui.settings.VelaHairline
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
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AgentGlyph("file", color = colors.textSecondary, modifier = Modifier.size(19.dp))
                Text(
                    text = V05UiLogic.pickupCardSummary(count),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AgentGlyph(
                    if (expanded) "chevron_up" else "chevron_down",
                    color = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                VelaHairline(startIndent = 14.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    pickups.forEachIndexed { index, pickup ->
                        if (index > 0) VelaHairline(startIndent = 0.dp)
                        val isStruck = pickup.id in struck
                        val code = pickup.pickupCode.ifBlank { pickup.trackingNumber }
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = pickup.pickupCode.ifBlank { "运单 ${pickup.trackingNumber.takeLast(8)}" },
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = if (isStruck) colors.textSecondary else colors.textPrimary,
                                    textDecoration = if (isStruck) TextDecoration.LineThrough else null,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isStruck) {
                                    Text(
                                        text = "已取件 ✓",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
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
                            if (!isStruck) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (pickup.pickupCode.isNotBlank()) "复制取件码" else "复制单号",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.accentBlue,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable(role = Role.Button) {
                                                if (code.isBlank()) return@clickable
                                                clipboard.setText(AnnotatedString(code))
                                                Toast.makeText(context, "取件码已复制", Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(horizontal = 6.dp, vertical = 14.dp),
                                    )
                                    Box(Modifier.weight(1f))
                                    Text(
                                        text = "已取件",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.textSecondary,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable(role = Role.Button) {
                                                if (pickup.id in struck) return@clickable
                                                struck = struck + pickup.id
                                                scope.launch {
                                                    delay(320)
                                                    onMarkPickedUp(pickup)
                                                    delay(600)
                                                    struck = struck - pickup.id
                                                }
                                            }
                                            .padding(horizontal = 6.dp, vertical = 14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
