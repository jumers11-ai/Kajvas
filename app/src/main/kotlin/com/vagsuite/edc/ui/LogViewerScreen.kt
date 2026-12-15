package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.logs.LogChannel
import vagsuite.logs.LogFile
import vagsuite.logs.VcdsLogReader

/**
 * Where the activity drops the CSV it read for the log viewer.
 *
 * The document picker of the activity routes everything to `AppState.openFile`, which only takes 512 KB ECU images, so
 * a log cannot travel that way. Until `AppState` gains a field of its own, the coordinator reads the picked document
 * and puts its text here (off the main thread — reading a document blocks); the screen picks it up on the next frame.
 */
object LogViewerInbox {
    /** The complete text of the picked VCDS .CSV, or null when nothing was picked yet. */
    var csvText: String? = null
        private set

    /** The document's display name, shown as the log's name. */
    var csvName: String = "log.csv"
        private set

    /** Snapshot state so that a hand-over while the screen is on top recomposes it; also distinguishes two
     *  picks of the same file. */
    var stamp: Int by mutableStateOf(0)
        private set

    /** Called by the activity once it has read the picked document (off the main thread). */
    fun deliver(text: String, name: String) {
        csvText = text
        csvName = name
        stamp++
    }

    fun clear() {
        csvText = null
        stamp++
    }
}

/** Screen-local view state of one channel (the C# ListView's checkbox, colour and pane columns). */
private class LvChannelView(val channel: LogChannel, val color: Color, visible: Boolean) {
    /** Snapshot state: ticking a channel must redraw the graph. */
    var visible: Boolean by mutableStateOf(visible)
}

/**
 * The Android counterpart of frmLogViewer's file side: opens VCDS measuring-block logs (.CSV) and plots the channels,
 * with the channel list (value / unit / min / max / avg over the shown range) that the Windows viewer put left of the
 * graph. Panes, live reading, the dashboard and the map trace of the Windows viewer are not part of this screen.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogViewerScreen(state: AppState, onPick: () -> Unit) {
    var log by remember { mutableStateOf<LogFile?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadedStamp by remember { mutableStateOf(-1) }
    val views = remember { mutableStateListOf<LvChannelView>() }
    // 0 = the whole log, as the Windows viewer's "Fit".
    var window by remember { mutableStateOf(0.0) }

    // Parsing a log is pure CPU over a whole file, so it never runs on the main thread.
    LaunchedEffect(LogViewerInbox.stamp) {
        val text = LogViewerInbox.csvText
        if (text == null || LogViewerInbox.stamp == loadedStamp) return@LaunchedEffect
        loadedStamp = LogViewerInbox.stamp
        val name = LogViewerInbox.csvName
        state.runJob("Reading $name…") {
            val parsed = try {
                withContext(Dispatchers.Default) { VcdsLogReader.parse(text, name, name.substringBeforeLast('.')) }
            } catch (e: Exception) {
                error = "$name: ${e.message}"
                log = null
                views.clear()
                return@runJob
            }
            error = null
            log = parsed
            views.clear()
            parsed.Channels.forEachIndexed { i, c -> views.add(LvChannelView(c, chartColor(i), c.Visible)) }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        val current = log
        if (current == null) {
            SectionCard("Log viewer") {
                Text(
                    "Open VCDS measuring-block logs (.CSV) with Open log…",
                    fontSize = 13.sp,
                )
                error?.let {
                    Text(it, fontSize = 13.sp, color = FailRed, modifier = Modifier.padding(top = 8.dp))
                }
                Button(onClick = onPick, modifier = Modifier.padding(top = 10.dp)) { Text("Open log…") }
                Text(
                    "A .CSV picked here is handed to this screen by the app; ECU images (.bin) are opened on the File screen.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            return@Column
        }

        SectionCard(current.Name) {
            KeyValue("Header", current.Header.trim(',', ' '), mono = false)
            if (current.Ecu.isNotBlank()) KeyValue("ECU", current.Ecu, mono = false)
            KeyValue("Channels", current.Channels.size.toString())
            KeyValue("Length", "%.2f s".format(current.EndTime - current.StartTime))
            if (current.Markers.isNotEmpty()) KeyValue("Markers", current.Markers.size.toString())
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPick) { Text("Open log…") }
                OutlinedButton(onClick = { for (v in views) v.visible = true }) { Text("Show all") }
                OutlinedButton(onClick = { for (v in views) v.visible = false }) { Text("Hide all") }
            }
        }

        SectionCard("Graph") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (w in LvWindows) {
                    FilterChip(
                        selected = window == w,
                        onClick = { window = w },
                        label = { Text(if (w == 0.0) "Whole log" else "${w.toInt()} s") },
                    )
                }
            }
            val series = views.filter { it.visible && it.channel.Time.isNotEmpty() }
                .map { ChartSeries(it.channel.Name, it.channel.Unit, it.color, it.channel.Time, it.channel.Value) }
            if (series.isEmpty()) {
                Text("No channel is shown. Tick one below.", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            } else {
                // Every curve has its own scale, so rpm, boost and temperature can share one plot (the Windows
                // viewer stacked them in panes instead; panes are not ported).
                LineChart(series, Modifier.padding(top = 8.dp).fillMaxWidth(), windowSeconds = window)
            }
        }

        // Min / max / avg are over the shown range, as the Windows viewer's Min / Max / Avg columns.
        val end = current.EndTime
        val from = if (window > 0 && end - current.StartTime > window) end - window else current.StartTime
        SectionCard(if (window > 0) "Channels (min / max / avg over the last ${window.toInt()} s)" else "Channels (min / max / avg over the whole log)") {
            for (v in views) {
                val c = v.channel
                val stats = c.rangeStats(from, end)
                Row(
                    Modifier.fillMaxWidth().clickable { v.visible = !v.visible }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = v.visible, onCheckedChange = { v.visible = it })
                    Column(Modifier.padding(start = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.size(10.dp).background(v.color))
                            Text(
                                "  ${c.Name}${if (c.Group.isNotBlank()) "  (group ${c.Group})" else ""}",
                                fontSize = 13.sp,
                            )
                        }
                        Text(
                            "last ${lvFmt(c.Value.lastOrNull())} ${c.Unit}   min ${lvFmt(stats?.min)}   max ${lvFmt(stats?.max)}   avg ${lvFmt(stats?.avg)}" +
                                if (c.Spec.isNotBlank()) "   spec ${c.Spec}" else "",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (current.Markers.isNotEmpty()) {
            SectionCard("Markers") {
                for (m in current.Markers) KeyValue("%.2f s".format(m.Time), m.Text, mono = false)
            }
        }

        error?.let {
            SectionCard("Log viewer") { Text(it, fontSize = 13.sp, color = FailRed) }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            TextButton(onClick = {
                log = null
                views.clear()
                LogViewerInbox.clear()
            }) { Text("Close log") }
        }
    }
}

/** The time windows offered instead of the Windows viewer's free zoom. */
private val LvWindows = listOf(0.0, 10.0, 30.0, 60.0, 120.0)

private fun lvFmt(x: Double?): String =
    if (x == null || x.isNaN()) "-" else String.format(java.util.Locale.ROOT, "%.2f", x)
