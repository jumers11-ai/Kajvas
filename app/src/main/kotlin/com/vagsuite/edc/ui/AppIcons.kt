package com.vagsuite.edc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Ikony aplikacji: jedna rodzina, siatka 24×24, kreska 1,8 o okrągłych końcach. */
enum class AppIcon { File, Maps, Gauge, Chip, Tools, Fault, Sliders, Actuator, Obd, Chevron }

@Composable
fun AppIconView(icon: AppIcon, color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) { drawAppIcon(icon, color) }
}

private fun DrawScope.drawAppIcon(icon: AppIcon, color: Color) {
    val u = size.width / 24f
    val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)

    fun line(vararg p: Float) {
        val path = Path()
        path.moveTo(p[0] * u, p[1] * u)
        var i = 2
        while (i < p.size) { path.lineTo(p[i] * u, p[i + 1] * u); i += 2 }
        drawPath(path, color, style = stroke)
    }
    fun closed(vararg p: Float) = line(*p, p[0], p[1])
    fun ring(x: Float, y: Float, r: Float) = drawCircle(color, r * u, Offset(x * u, y * u), style = stroke)
    fun dot(x: Float, y: Float, r: Float) = drawCircle(color, r * u, Offset(x * u, y * u))
    fun box(x: Float, y: Float, w: Float, h: Float, r: Float) = drawRoundRect(
        color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u, r * u), style = stroke,
    )

    when (icon) {
        AppIcon.File -> {
            closed(6f, 3.5f, 13.5f, 3.5f, 18.5f, 8.5f, 18.5f, 20.5f, 6f, 20.5f)
            line(13.5f, 3.5f, 13.5f, 8.5f, 18.5f, 8.5f)
            line(9.5f, 13f, 15f, 13f)
            line(9.5f, 16.5f, 13f, 16.5f)
        }
        // powierzchnia mapy w rzucie: to jest to, co się tu edytuje
        AppIcon.Maps -> {
            closed(12f, 4f, 21f, 9f, 12f, 14f, 3f, 9f)
            line(3f, 13f, 12f, 18f, 21f, 13f)
            line(3f, 17f, 12f, 22f, 21f, 17f)
        }
        AppIcon.Gauge -> {
            drawArc(color, 150f, 240f, false, Offset(3f * u, 4f * u), Size(18f * u, 18f * u), style = stroke)
            line(12f, 13f, 16f, 8.5f)
            dot(12f, 13f, 1.5f)
        }
        AppIcon.Chip -> {
            box(6.5f, 6.5f, 11f, 11f, 2f)
            for (k in listOf(9.5f, 14.5f)) {
                line(k, 3f, k, 6f); line(k, 18f, k, 21f); line(3f, k, 6f, k); line(18f, k, 21f, k)
            }
            dot(12f, 12f, 1.4f)
        }
        AppIcon.Tools -> {
            box(3.5f, 3.5f, 7f, 7f, 2f); box(13.5f, 3.5f, 7f, 7f, 2f); box(3.5f, 13.5f, 7f, 7f, 2f)
            line(17f, 13.8f, 17f, 20.2f); line(13.8f, 17f, 20.2f, 17f)
        }
        AppIcon.Fault -> {
            closed(12f, 4f, 21f, 19.5f, 3f, 19.5f)
            line(12f, 10f, 12f, 14f); dot(12f, 16.8f, 1.1f)
        }
        AppIcon.Sliders -> {
            line(4f, 8f, 13f, 8f); ring(15.5f, 8f, 2.4f); line(18f, 8f, 20f, 8f)
            line(4f, 16f, 6f, 16f); ring(8.5f, 16f, 2.4f); line(11f, 16f, 20f, 16f)
        }
        AppIcon.Actuator -> {
            line(13f, 3f, 5.5f, 13.5f, 11.5f, 13.5f, 10.5f, 21f, 18.5f, 10.5f, 12.5f, 10.5f, 13f, 3f)
        }
        AppIcon.Chevron -> line(9f, 5.5f, 15.5f, 12f, 9f, 18.5f)
        // obrys gniazda diagnostycznego
        AppIcon.Obd -> {
            closed(3f, 7f, 21f, 7f, 18.5f, 17f, 5.5f, 17f)
            for (k in listOf(8f, 12f, 16f)) dot(k, 10.4f, 0.95f)
            for (k in listOf(9.4f, 12f, 14.6f)) dot(k, 13.8f, 0.95f)
        }
    }
}
