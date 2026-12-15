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
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.vagsuite.edc.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.logs.LogChannel
import vagsuite.logs.LogFile
import vagsuite.logs.VcdsLogReader
import vagsuite.logs.asTraceLog
import vagsuite.logs.channelNames
import vagsuite.map.LogTrace
import vagsuite.model.SymbolHelper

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
 * graph, and publishes the open log to [LogTrace] so every map viewer draws its path (frmLogViewer fed the static
 * LogTrace; MapViewerEx painted it). Panes, live reading and the dashboard of the Windows viewer are not ported.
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
    // Cursor in LOG time; NaN = no cursor, which is what LogTrace expects when nothing is picked.
    var cursorT by remember { mutableStateOf(Double.NaN) }
    var traceOn by remember { mutableStateOf(LogTrace.enabled) }
    // LogTrace.axisChannel is a plain HashMap, so a change in it is invisible to Compose: bumping this both
    // recomposes the picker and re-publishes, which is what tells the open map viewers to repaint.
    var axisRev by remember { mutableStateOf(0) }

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
            cursorT = Double.NaN
        }
    }

    // The visible time window, as the channel statistics below use it; LogTrace takes it as the range to draw.
    val tEnd = log?.EndTime ?: 0.0
    val tStart = log?.StartTime ?: 0.0
    val tFrom = if (window > 0 && tEnd - tStart > window) tEnd - window else tStart

    // LogTrace is global state shared with every open map viewer, so it is only ever written from an effect, never
    // from the composition. Re-published whenever the window, the cursor or a hand-picked axis changes; emptied only
    // when the log is really gone (log == null after "Close log"). Walking away to look at a map must NOT drop it —
    // that is the whole point of publishing, so there is no DisposableEffect here.
    LaunchedEffect(log, tFrom, tEnd, cursorT, axisRev) {
        val open = log
        if (open == null) {
            // No LogTrace.clear() exists in the core; an empty list is the documented equivalent and stops any
            // map viewer from painting a path of a log that is no longer open.
            LogTrace.publish(emptyList(), Double.NaN, 0.0, 0.0)
            return@LaunchedEffect
        }
        // LogTrace times are GRAPH times = log time + LogFile.Offset (MapTrace subtracts the offset again).
        LogTrace.publish(
            listOf(open.asTraceLog()),
            if (cursorT.isNaN()) Double.NaN else cursorT + open.Offset,
            tFrom + open.Offset,
            tEnd + open.Offset,
        )
    }

    LaunchedEffect(traceOn) { LogTrace.enabled = traceOn }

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

        SectionCard("Time cursor") {
            if (tEnd <= tStart) {
                Text("The log has no time range.", fontSize = 13.sp)
            } else {
                val at = if (cursorT.isNaN()) tStart else cursorT
                Slider(
                    value = at.toFloat(),
                    onValueChange = { cursorT = it.toDouble() },
                    valueRange = tStart.toFloat()..tEnd.toFloat(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (cursorT.isNaN()) "no cursor" else "%.2f s".format(cursorT),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.width(8.dp))
                    if (!cursorT.isNaN()) TextButton(onClick = { cursorT = Double.NaN }) { Text("Clear cursor") }
                }
                if (!cursorT.isNaN()) {
                    val shown = views.filter { it.visible }
                    if (shown.isEmpty()) {
                        Text("No channel is shown.", fontSize = 12.sp)
                    } else {
                        for (v in shown) {
                            KeyValue(v.channel.Name, "${lvFmt(v.channel.valueAt(cursorT))} ${v.channel.Unit}")
                        }
                    }
                }
                Text(
                    "Dragging the cursor moves the ring on every map that is traced.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        SectionCard("Map trace") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = traceOn, onCheckedChange = { traceOn = it })
                Text("  Draw this log on the maps", fontSize = 13.sp)
            }
            Text(
                "A map is traced only when a channel of this log matches its axes: the match is by axis name and " +
                    "unit (rpm, mg/stroke, mbar, °C, km/h), so a map whose axes name nothing this log recorded stays " +
                    "untraced. Maps with one axis value need no channel for it.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            OutlinedButton(onClick = { state.go(Screen.MapList) }, modifier = Modifier.padding(top = 8.dp)) {
                Text("Show on a map")
            }
            Text(
                "The log stays open while you look at a map; it is dropped only by Close log.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        LvAxisPicker(state, current, axisRev) { axisRev++ }

        // Min / max / avg are over the shown range, as the Windows viewer's Min / Max / Avg columns.
        val end = tEnd
        val from = tFrom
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
                // log = null makes the publishing effect run with an empty list, so no map keeps a stale path.
                log = null
                views.clear()
                cursorT = Double.NaN
                LogViewerInbox.clear()
            }) { Text("Close log") }
        }
    }
}

/** One map axis of the opened image, as [LogTrace] sees it: its name is the key of `LogTrace.axisChannel`. */
private class LvAxis(val name: String, val units: String)

/**
 * The distinct axis names of the opened image's maps.
 *
 * MapTable takes the viewer's axis name from `X_axis_descr` / `Y_axis_descr` and upper-cases the units exactly like
 * this, and asks `LogTrace.channelFor(log, axisName, axisUnits)`; `axisChannel` is keyed by that same name. So a
 * choice made here reaches the map editor without any convention of our own.
 */
private fun lvAxes(symbols: List<SymbolHelper>): List<LvAxis> {
    val out = ArrayList<LvAxis>()
    val seen = HashSet<String>()
    for (s in symbols) {
        val pairs = listOf(
            s.X_axis_descr to s.XaxisUnits.uppercase(java.util.Locale.ROOT),
            s.Y_axis_descr to s.YaxisUnits.uppercase(java.util.Locale.ROOT),
        )
        for ((name, units) in pairs) {
            if (name.isBlank() || !seen.add(name)) continue
            // An axis the matching cannot classify at all is only matched by shared words; still offer it.
            out.add(LvAxis(name, units))
        }
    }
    out.sortBy { it.name.lowercase(java.util.Locale.ROOT) }
    return out
}

/** Hand-picked channel per map axis (`LogTrace.axisChannel`), as the Windows viewer's axis context menu. */
@Composable
private fun LvAxisPicker(state: AppState, log: LogFile, rev: Int, onChanged: () -> Unit) {
    val session = state.session
    val axes = remember(session, state.revision) { lvAxes(session?.parse?.symbols ?: emptyList()) }
    SectionCard("Channel for a map axis") {
        if (session == null) {
            Text(
                "Open an ECU image on the File screen to choose channels for its map axes.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        if (axes.isEmpty()) {
            Text("This image has no named map axes.", fontSize = 13.sp)
            return@SectionCard
        }
        Text(
            "Automatic is the name-and-unit match; pick a channel to override it for every map with that axis, " +
                "or (none) to leave the axis unmatched.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (a in axes) key(a.name) { LvAxisRow(log, a, rev, onChanged) }
    }
}

@Composable
private fun LvAxisRow(log: LogFile, axis: LvAxis, rev: Int, onChanged: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chosen = remember(rev, axis.name) { LogTrace.axisChannel[axis.name] }
    val auto = remember(rev, axis.name, log) { LogTrace.autoChannel(log.asTraceLog(), axis.name, axis.units)?.name }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            axis.name + if (axis.units.isNotBlank()) "  [${axis.units}]" else "",
            fontSize = 13.sp,
        )
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text(
                    when (chosen) {
                        null -> "Automatic: " + (auto ?: "no matching channel")
                        LogTrace.NoChannel -> LogTrace.NoChannel
                        else -> chosen
                    },
                    fontSize = 13.sp,
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text("Automatic (" + (auto ?: "no matching channel") + ")") },
                    onClick = { LogTrace.axisChannel.remove(axis.name); open = false; onChanged() },
                )
                DropdownMenuItem(
                    text = { Text(LogTrace.NoChannel) },
                    onClick = { LogTrace.axisChannel[axis.name] = LogTrace.NoChannel; open = false; onChanged() },
                )
                for (n in log.channelNames()) {
                    DropdownMenuItem(
                        text = { Text(n) },
                        onClick = { LogTrace.axisChannel[axis.name] = n; open = false; onChanged() },
                    )
                }
            }
        }
    }
}

/** The time windows offered instead of the Windows viewer's free zoom. */
private val LvWindows = listOf(0.0, 10.0, 30.0, 60.0, 120.0)

private fun lvFmt(x: Double?): String =
    if (x == null || x.isNaN()) "-" else String.format(java.util.Locale.ROOT, "%.2f", x)
