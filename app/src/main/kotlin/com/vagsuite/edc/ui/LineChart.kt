package com.vagsuite.edc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One curve: parallel arrays of time (s) and value. */
class ChartSeries(
    val name: String,
    val unit: String,
    val color: Color,
    val t: DoubleArray,
    val v: DoubleArray,
)

/*
 * Paleta serii. Krzywe leżą na stałym grafitowym polu wykresu (patrz niżej), więc każdy kolor musi mieć kontrast
 * właśnie z grafitem, a nie z tłem motywu. Barwy przyciemnione w oryginale (fiolet, zieleń, czerwień) zostały
 * rozjaśnione, a blady żółty przesunięty w stronę cytrynowej — na grafitowym tle ledwo odróżniał się od bursztynu.
 * Kolejność dobrana tak, żeby dwa sąsiednie kanały nigdy nie wypadły w tym samym odcieniu.
 */
private val Palette = listOf(
    Color(0xFFFFB300), // bursztyn
    Color(0xFF6FD3FF), // błękit
    Color(0xFF8FE08F), // zieleń
    Color(0xFFFF8A80), // czerwień
    Color(0xFFD08BE8), // fiolet
    Color(0xFFE8E04A), // cytryna
    Color(0xFF5FD0C4), // morski
    Color(0xFFFFA06B), // pomarańcz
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
                .clip(RoundedCornerShape(6.dp))
                // Pole wykresu zostaje grafitowe także w wariancie jasnym: paleta serii jest dobrana pod ciemne tło,
                // a na jasnym bursztyn i cytryna zlałyby się z papierem.
                .background(Graphite)
                .border(1.dp, Hairline, RoundedCornerShape(6.dp)),
        ) {
            val w = size.width
            val h = size.height
            // grid
            for (i in 1..3) {
                val y = h * i / 4f
                drawLine(Hairline, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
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
            // Legenda dwuwierszowa: na wąskim telefonie nazwa kanału i trzy liczby nie mieszczą się w jednej linii.
            Column(Modifier.fillMaxWidth().padding(top = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(s.color))
                    // Nazwa kanału zostaje po angielsku — pochodzi z pliku etykiet i z parsera logu.
                    Text(
                        "  " + s.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "ost. " + fmt(s.v[n - 1]) + (if (s.unit.isNotBlank()) " " + s.unit else ""),
                        style = NumberStyle,
                        color = s.color,
                    )
                }
                Text(
                    "min " + fmt(lo) + "   maks " + fmt(hi),
                    style = NumberStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}

/** Liczby w interfejsie mają przecinek dziesiętny; kropka zostaje tylko w danych technicznych (hex, CSV). */
private fun fmt(x: Double): String = if (x.isNaN()) "-" else String.format(java.util.Locale("pl"), "%.2f", x)
