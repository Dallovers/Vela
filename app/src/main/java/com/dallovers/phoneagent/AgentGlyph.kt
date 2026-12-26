package com.dallovers.phoneagent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Small native line glyphs. Accessible names live on their parent buttons. */
@Composable
internal fun AgentGlyph(
    name: String,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Canvas(modifier.size(22.dp)) {
        val unit = size.width / 24f
        val stroke = Stroke(1.75f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x: Float, y: Float, ex: Float, ey: Float) = drawLine(
            color,
            Offset(x * unit, y * unit),
            Offset(ex * unit, ey * unit),
            1.75f * unit,
            StrokeCap.Round,
        )
        when (name) {
            "mic" -> {
                drawRoundRect(color, Offset(9f * unit, 2f * unit), Size(6f * unit, 12f * unit), CornerRadius(3f * unit), style = stroke)
                drawArc(color, 0f, 180f, false, Offset(5f * unit, 5f * unit), Size(14f * unit, 13f * unit), style = stroke)
                line(12f, 18f, 12f, 22f)
            }
            "close" -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            "image", "camera", "file" -> {
                drawRoundRect(color, Offset(3f * unit, 5f * unit), Size(18f * unit, 15f * unit), CornerRadius(2f * unit), style = stroke)
                when (name) {
                    "camera" -> {
                        drawCircle(color, 4f * unit, Offset(12f * unit, 12f * unit), style = stroke)
                        line(9f, 3f, 15f, 3f)
                    }
                    "image" -> {
                        line(4f, 18f, 10f, 12f)
                        line(10f, 12f, 14f, 16f)
                        line(14f, 16f, 17f, 13f)
                        drawCircle(color, 1.5f * unit, Offset(16f * unit, 9f * unit))
                    }
                    else -> {
                        line(7f, 10f, 17f, 10f)
                        line(7f, 14f, 14f, 14f)
                    }
                }
            }
            "more" -> for (x in listOf(5f, 12f, 19f)) drawCircle(color, 1.7f * unit, Offset(x * unit, 12f * unit))
            "menu" -> {
                line(4f, 6f, 20f, 6f)
                line(4f, 12f, 20f, 12f)
                line(4f, 18f, 16f, 18f)
            }
            "plus" -> {
                line(5f, 12f, 19f, 12f)
                line(12f, 5f, 12f, 19f)
            }
            "send" -> {
                line(12f, 20f, 12f, 4f)
                line(5f, 11f, 12f, 4f)
                line(19f, 11f, 12f, 4f)
            }
            "back" -> {
                line(4f, 12f, 20f, 12f)
                line(4f, 12f, 11f, 5f)
                line(4f, 12f, 11f, 19f)
            }
            "new" -> {
                line(14f, 5f, 19f, 10f)
                line(8f, 16f, 8f, 12f)
                line(8f, 12f, 17f, 3f)
                line(17f, 3f, 21f, 7f)
                line(21f, 7f, 12f, 16f)
                line(12f, 16f, 8f, 16f)
                line(4f, 5f, 4f, 21f)
                line(4f, 21f, 20f, 21f)
                line(20f, 21f, 20f, 14f)
            }
            "stop" -> drawRoundRect(color, Offset(6f * unit, 6f * unit), Size(12f * unit, 12f * unit), CornerRadius(2f * unit))
            "phone" -> {
                drawRoundRect(color, Offset(6f * unit, 2f * unit), Size(12f * unit, 20f * unit), CornerRadius(3f * unit), style = stroke)
                line(10f, 18f, 14f, 18f)
            }
            "check" -> {
                line(5f, 12f, 10f, 17f)
                line(10f, 17f, 20f, 6f)
            }
            "chat" -> {
                drawRoundRect(color, Offset(3.5f * unit, 4f * unit), Size(17f * unit, 13.5f * unit), CornerRadius(4f * unit), style = stroke)
                line(8f, 17.5f, 6f, 21f)
                line(6f, 21f, 12f, 17.5f)
            }
            "spark" -> {
                val star = Path().apply {
                    moveTo(12f * unit, 3f * unit)
                    quadraticTo(12.6f * unit, 11.4f * unit, 21f * unit, 12f * unit)
                    quadraticTo(12.6f * unit, 12.6f * unit, 12f * unit, 21f * unit)
                    quadraticTo(11.4f * unit, 12.6f * unit, 3f * unit, 12f * unit)
                    quadraticTo(11.4f * unit, 11.4f * unit, 12f * unit, 3f * unit)
                    close()
                }
                drawPath(star, color, style = stroke)
            }
            "control" -> {
                drawRoundRect(color, Offset(3.5f * unit, 3.5f * unit), Size(7f * unit, 7f * unit), CornerRadius(2.2f * unit), style = stroke)
                drawRoundRect(color, Offset(13.5f * unit, 3.5f * unit), Size(7f * unit, 7f * unit), CornerRadius(2.2f * unit), style = stroke)
                drawRoundRect(color, Offset(3.5f * unit, 13.5f * unit), Size(7f * unit, 7f * unit), CornerRadius(2.2f * unit), style = stroke)
                drawRoundRect(color, Offset(13.5f * unit, 13.5f * unit), Size(7f * unit, 7f * unit), CornerRadius(2.2f * unit), style = stroke)
            }
            "folder" -> {
                val folder = Path().apply {
                    moveTo(3.5f * unit, 6.5f * unit)
                    lineTo(9.5f * unit, 6.5f * unit)
                    lineTo(11.5f * unit, 8.8f * unit)
                    lineTo(20.5f * unit, 8.8f * unit)
                    lineTo(20.5f * unit, 19f * unit)
                    lineTo(3.5f * unit, 19f * unit)
                    close()
                }
                drawPath(folder, color, style = stroke)
            }
            "display" -> {
                drawRoundRect(color, Offset(3f * unit, 4f * unit), Size(13f * unit, 16f * unit), CornerRadius(2.5f * unit), style = stroke)
                drawRoundRect(color, Offset(11f * unit, 6.5f * unit), Size(10f * unit, 13.5f * unit), CornerRadius(2.2f * unit), style = stroke)
            }
            "shield" -> {
                val shield = Path().apply {
                    moveTo(12f * unit, 3f * unit)
                    lineTo(19.5f * unit, 6.2f * unit)
                    lineTo(19.5f * unit, 12.2f * unit)
                    quadraticTo(19.5f * unit, 17.8f * unit, 12f * unit, 21f * unit)
                    quadraticTo(4.5f * unit, 17.8f * unit, 4.5f * unit, 12.2f * unit)
                    lineTo(4.5f * unit, 6.2f * unit)
                    close()
                }
                drawPath(shield, color, style = stroke)
            }
            "search" -> {
                drawCircle(color, 6.5f * unit, Offset(10.5f * unit, 10.5f * unit), style = stroke)
                line(15.5f, 15.5f, 20.5f, 20.5f)
            }
            "grid" -> {
                for (row in listOf(6f, 12f, 18f)) {
                    for (col in listOf(6f, 12f, 18f)) {
                        drawCircle(color, 1.35f * unit, Offset(col * unit, row * unit))
                    }
                }
            }
            "settings" -> {
                drawCircle(color, 3.3f * unit, Offset(12f * unit, 12f * unit), style = stroke)
                drawCircle(color, 7.6f * unit, Offset(12f * unit, 12f * unit), style = stroke)
                line(12f, 2.5f, 12f, 4.5f)
                line(12f, 19.5f, 12f, 21.5f)
                line(2.5f, 12f, 4.5f, 12f)
                line(19.5f, 12f, 21.5f, 12f)
            }
            "chevron_down" -> {
                line(6.5f, 9.5f, 12f, 15f)
                line(12f, 15f, 17.5f, 9.5f)
            }
            "chevron_up" -> {
                line(6.5f, 14.5f, 12f, 9f)
                line(12f, 9f, 17.5f, 14.5f)
            }
            "copy" -> {
                drawRoundRect(color, Offset(8f * unit, 8f * unit), Size(12f * unit, 12f * unit), CornerRadius(2.2f * unit), style = stroke)
                line(5f, 15f, 5f, 5f)
                line(5f, 5f, 15f, 5f)
            }
            "play" -> {
                val play = Path().apply {
                    moveTo(7f * unit, 5f * unit)
                    lineTo(19f * unit, 12f * unit)
                    lineTo(7f * unit, 19f * unit)
                    close()
                }
                drawPath(play, color, style = stroke)
            }
            "code" -> {
                line(8.5f, 7f, 3.5f, 12f)
                line(3.5f, 12f, 8.5f, 17f)
                line(15.5f, 7f, 20.5f, 12f)
                line(20.5f, 12f, 15.5f, 17f)
            }
            "pin" -> {
                line(8f, 4.5f, 16f, 4.5f)
                line(9.5f, 4.5f, 8.5f, 12f)
                line(14.5f, 4.5f, 15.5f, 12f)
                line(6.5f, 12f, 17.5f, 12f)
                line(12f, 12f, 12f, 20f)
            }
            "sliders" -> {
                line(4f, 7f, 20f, 7f)
                line(4f, 12f, 20f, 12f)
                line(4f, 17f, 20f, 17f)
                drawCircle(color, 2.2f * unit, Offset(9f * unit, 7f * unit))
                drawCircle(color, 2.2f * unit, Offset(15.5f * unit, 12f * unit))
                drawCircle(color, 2.2f * unit, Offset(10.5f * unit, 17f * unit))
            }
            "moon" -> {
                val moon = Path().apply {
                    moveTo(19.5f * unit, 14.5f * unit)
                    quadraticTo(14f * unit, 14.8f * unit, 11.2f * unit, 11.2f * unit)
                    quadraticTo(8.5f * unit, 7.6f * unit, 10.6f * unit, 4f * unit)
                    quadraticTo(5.2f * unit, 5.2f * unit, 4.5f * unit, 11.4f * unit)
                    quadraticTo(4f * unit, 17.8f * unit, 10.4f * unit, 19.6f * unit)
                    quadraticTo(16.2f * unit, 21f * unit, 19.5f * unit, 14.5f * unit)
                    close()
                }
                drawPath(moon, color, style = stroke)
            }
            "sun" -> {
                drawCircle(color, 4.2f * unit, Offset(12f * unit, 12f * unit), style = stroke)
                line(12f, 3f, 12f, 5.2f)
                line(12f, 18.8f, 12f, 21f)
                line(3f, 12f, 5.2f, 12f)
                line(18.8f, 12f, 21f, 12f)
                line(5.6f, 5.6f, 7.2f, 7.2f)
                line(16.8f, 16.8f, 18.4f, 18.4f)
                line(18.4f, 5.6f, 16.8f, 7.2f)
                line(7.2f, 16.8f, 5.6f, 18.4f)
            }
            "bell" -> {
                val bell = Path().apply {
                    moveTo(6f * unit, 16f * unit)
                    lineTo(6f * unit, 10.5f * unit)
                    quadraticTo(6f * unit, 4.5f * unit, 12f * unit, 4.5f * unit)
                    quadraticTo(18f * unit, 4.5f * unit, 18f * unit, 10.5f * unit)
                    lineTo(18f * unit, 16f * unit)
                    lineTo(20f * unit, 17.8f * unit)
                    lineTo(4f * unit, 17.8f * unit)
                    close()
                }
                drawPath(bell, color, style = stroke)
                line(10f, 20.5f, 14f, 20.5f)
            }
            "lock" -> {
                drawRoundRect(color, Offset(5f * unit, 10.5f * unit), Size(14f * unit, 10f * unit), CornerRadius(2.5f * unit), style = stroke)
                drawArc(color, 180f, 180f, false, Offset(8f * unit, 4.5f * unit), Size(8f * unit, 11f * unit), style = stroke)
            }
            "user" -> {
                drawCircle(color, 3.6f * unit, Offset(12f * unit, 8f * unit), style = stroke)
                val body = Path().apply {
                    moveTo(5.2f * unit, 19.5f * unit)
                    quadraticTo(5.8f * unit, 14.5f * unit, 12f * unit, 14.5f * unit)
                    quadraticTo(18.2f * unit, 14.5f * unit, 18.8f * unit, 19.5f * unit)
                }
                drawPath(body, color, style = stroke)
            }
            else -> {
                drawCircle(color, 7f * unit, style = stroke)
                drawCircle(color, 2f * unit)
            }
        }
    }
}
