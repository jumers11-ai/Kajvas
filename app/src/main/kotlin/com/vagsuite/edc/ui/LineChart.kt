package com.vagsuite.edc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One curve: parallel arrays of time (s) and value. */
class ChartSeries(
    val name: String,
    val unit: String,
    val color: Color,
    val t: DoubleArray,
    val v: DoubleArray,
)

private val Palette = listOf(
    Color(0xFFFFB300), Color(0xFF4FC3F7), Color(0xFF81C784), Color(0xFFE57373),
    Color(0xFFBA68C8), Color(0xFFFFF176), Color(0xFF4DB6AC), Color(0xFFFF8A65),
)

fun chartColor(index: Int): Color = Palette[((index % Palette.size) + Palette.size) % Palette.size]

/**
 * Multi-channel line chart. Every curve is scaled to its own min..max so that rpm, boost and temperature can share
 * one plot; the legend lists the real range and last value. [windowSeconds] > 0 shows only the newest window.
 */
@Composable
fun LineChart(series: List<ChartSeries>, modifier: Modifier = Modifier, height: Dp = 220.dp, windowSeconds: Double = 0.0) {
    Column(modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .background(Color(0xFF0B1118)),
        ) {
            val w = size.width
            val h = size.height
            // grid
            for (i in 1..3) {
                val y = h * i / 4f
                drawLine(Color(0x22FFFFFF), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            var tMax = 0.0
            var tMin = Double.MAX_VALUE
            for (s in series) {
                if (s.t.isEmpty()) continue
                if (s.t.last() > tMax) tMax = s.t.last()
                if (s.t.first() < tMin) tMin = s.t.first()
            }
            if (tMin == Double.MAX_VALUE) return@Canvas
            if (windowSeconds > 0 && tMax - tMin > windowSeconds) tMin = tMax - windowSeconds
            val span = if (tMax - tMin < 1e-6) 1.0 else tMax - tMin
            for (s in series) {
                val n = minOf(s.t.size, s.v.size)
                if (n < 2) continue
                var lo = Double.MAX_VALUE
                var hi = -Double.MAX_VALUE
                for (i in 0 until n) {
                    if (s.t[i] < tMin) continue
                    val x = s.v[i]
                    if (x.isNaN()) continue
                    if (x < lo) lo = x
                    if (x > hi) hi = x
                }
                if (lo > hi) continue
                val range = if (hi - lo < 1e-9) 1.0 else hi - lo
                val path = Path()
                var started = false
                for (i in 0 until n) {
                    if (s.t[i] < tMin || s.v[i].isNaN()) continue
                    val px = ((s.t[i] - tMin) / span * w).toFloat()
                    val py = (h - 4f - ((s.v[i] - lo) / range * (h - 8f))).toFloat()
                    if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
                }
                drawPath(path, s.color, style = Stroke(width = 2f))
            }
        }
        for (s in series) {
            val n = minOf(s.t.size, s.v.size)
            if (n == 0) continue
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (i in 0 until n) { val x = s.v[i]; if (!x.isNaN()) { if (x < lo) lo = x; if (x > hi) hi = x } }
            Row(Modifier.padding(top = 2.dp)) {
                Box(Modifier.size(10.dp).background(s.color))
                Text(
                    text = "  ${s.name}: ${fmt(s.v[n - 1])} ${s.unit}   (min ${fmt(lo)}, max ${fmt(hi)})",
                    fontSize = 12.sp,
                )
            }
        }
    }
}

private fun fmt(x: Double): String = if (x.isNaN()) "-" else String.format(java.util.Locale.ROOT, "%.2f", x)
