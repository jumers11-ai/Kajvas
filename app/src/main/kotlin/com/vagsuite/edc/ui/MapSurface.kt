package com.vagsuite.edc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vagsuite.map.CellFormat
import vagsuite.map.MapTable
import vagsuite.session.FileSession
import kotlin.math.exp

/** Siatka wysokości 0..1: `z[wiersz][kolumna]`. */
class SurfaceData(val z: Array<FloatArray>)

/** Kształt pokazywany, gdy żaden plik nie jest otwarty: typowa mapa z grzbietem i spadkiem przy obrotach. */
private val DemoSurface = SurfaceData(
    Array(12) { r ->
        FloatArray(15) { c ->
            val x = c / 14f
            val y = 1f - r / 11f
            val ridge = exp(-((x - 0.62f) * (x - 0.62f)) / 0.085f)
            (0.04f + 0.86f * y * ridge + 0.10f * x).coerceIn(0f, 1f)
        }
    },
)

/**
 * Powierzchnia największej mapy otwartego pliku, albo null, gdy plik nie ma żadnej o sensownym kształcie.
 * To prawdziwe wartości z pliku, tylko przeskalowane do 0..1.
 */
fun surfaceOf(session: FileSession): SurfaceData? {
    val symbol = session.parse.symbols
        .filter { it.Is3D && it.X_axis_length in 6..24 && it.Y_axis_length in 6..24 }
        .maxByOrNull { it.Length } ?: return null
    return try {
        val table = MapTable(
            session.image, symbol, session.parse.symbols,
            cell = CellFormat.parse(symbol.CellFmt) ?: CellFormat.Edc15,
        )
        val raw = Array(table.rows) { r -> FloatArray(table.columns) { c -> table.valueAt(r, c).toFloat() } }
        val lo = raw.minOf { row -> row.min() }
        val hi = raw.maxOf { row -> row.max() }
        if (hi - lo < 1e-6f) null
        else SurfaceData(Array(raw.size) { r -> FloatArray(raw[r].size) { c -> (raw[r][c] - lo) / (hi - lo) } })
    } catch (e: Exception) {
        null
    }
}

/** Mapa narysowana jako powierzchnia w rzucie ukośnym, w kolorach edytora map. */
@Composable
fun MapSurface(data: SurfaceData?, modifier: Modifier = Modifier, height: Dp = 170.dp) {
    val z = (data ?: DemoSurface).z
    val line = if (isDark()) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.6f)
    val path = remember { Path() }
    Canvas(modifier.fillMaxWidth().height(height)) {
        val rows = z.size
        val cols = z[0].size
        // Rzut: kolumny idą w prawo i w dół, wiersze w lewo i w dół; wysokość unosi punkt do góry.
        val lift = size.height * 0.46f
        val halfW = size.width * 0.47f
        val halfH = (size.height - lift) * 0.46f
        fun at(r: Int, c: Int): Offset {
            val u = c / (cols - 1f)
            val v = r / (rows - 1f)
            return Offset(
                size.width / 2f + (u - v) * halfW,
                lift + (u + v) * halfH - z[r][c] * lift * 0.96f,
            )
        }
        // od najdalszej do najbliższej komórki, więc bliższe zasłaniają dalsze
        for (sum in 0..(rows + cols - 4)) {
            for (r in 0 until rows - 1) {
                val c = sum - r
                if (c < 0 || c >= cols - 1) continue
                val a = at(r, c)
                val b = at(r, c + 1)
                val d = at(r + 1, c + 1)
                val e = at(r + 1, c)
                path.reset()
                path.moveTo(a.x, a.y); path.lineTo(b.x, b.y); path.lineTo(d.x, d.y); path.lineTo(e.x, e.y)
                path.close()
                val mean = (z[r][c] + z[r][c + 1] + z[r + 1][c + 1] + z[r + 1][c]) / 4f
                drawPath(path, heatColor(mean.toDouble()))
                drawPath(path, line, style = Stroke(width = 1.dp.toPx() * 0.7f))
            }
        }
    }
}
