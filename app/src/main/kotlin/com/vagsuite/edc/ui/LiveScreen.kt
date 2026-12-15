package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.KeepAliveService
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.Screen
import com.vagsuite.edc.usb.UsbConnector
import vagsuite.kline.FastGroup
import vagsuite.kline.LiveReader
import vagsuite.kline.LiveReaderListener
import vagsuite.kline.MeasuringBlocks
import vagsuite.kline.MeasuredValue
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live measuring blocks over the KKL cable: the Android counterpart of the live bar of the Windows log viewer
 * (frmLogViewer.Live.cs). The reader runs on its own thread inside the core; this screen starts and stops it,
 * shows the values and the chart, and can record a VCDS-style CSV.
 *
 * The samples go into [LiveBus], so an open map editor shows the live cell at the same time.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveScreen(state: AppState, onSaveCsv: (ByteArray, String) -> Unit) {
    val context = LocalContext.current
    val gen = LiveBus.generation          // read so the screen follows the run

    // The reader belongs to AppState, not to this screen: opening a map to watch the live cell move means
    // leaving this screen, and a reader tied to the composition would be stopped on the way there. It is read at
    // each point of use, because a plain var captured during composition can be stale.
    var pickerOpen by remember { mutableStateOf(false) }
    val selectedGroups = remember(state.liveGroups) { parseGroups(state.liveGroups) }
    var devices by remember { mutableStateOf(listOf<String>()) }
    val shown = remember { mutableStateListOf<String>() }
    var windowSeconds by remember { mutableStateOf(30.0) }
    // The recording is kept in memory and offered as a file when it stops: a content Uri cannot be opened from
    // the reader thread without the picker, and a long run should not be lost if the user never picks a folder.
    // It lives in AppState because the reader thread opens it while the UI reads its size.

    LaunchedEffectRefreshDevices(context) { devices = it }

    fun start() {
        if (state.liveReader != null) return
        val sequence = selectedGroups
        if (sequence.isEmpty()) {
            state.toast = "Pick at least one measuring block first."
            pickerOpen = true
            return
        }
        LiveBus.reset()
        LiveBus.postStatus("Connecting…")
        LiveBus.postRunning(true)
        shown.clear()

        val r = LiveReader({ UsbConnector.open(context) }, sequence)
        // Group 96 of a patched ECU is a raw RAM block: it only decodes with the same variable list the patch
        // was built from (fastdiag_vars.txt, shipped in the app).
        if (state.useFastGroup) {
            try {
                r.Fast = FastGroup.Load()
            } catch (e: Exception) {
                state.liveLines.add("Could not load the fast-group variables: ${e.message}")
            }
        }
        r.Labels = LiveReader.LoadLabels()
        r.TraceSink = { text -> state.liveLines.add("K-line trace:\n$text") }
        r.RecordingOpener = { _ ->
            val buf = ByteArrayOutputStream()
            state.liveRecording = buf
            buf as OutputStream
        }
        r.Listener = object : LiveReaderListener {
            override fun Connected(text: String) {
                // Called on the reader thread: only the plain fields of LiveBus may be touched from here.
                LiveBus.postStatus("Connected to 01 — Engine")
                LiveBus.postEcuIdent(text)
                state.liveLines.add("01 — Engine: $text")
            }

            override fun GroupRead(group: Int, time: Double, values: List<MeasuredValue>?, error: String?, rate: Double) {
                LiveBus.postRate(rate)
                if (error != null) {
                    state.liveLines.add("group $group: $error")
                    return
                }
                if (values != null) LiveBus.push(time, values)
            }

            override fun RecordingStarted(path: String) {
                LiveBus.postRecording(path)
                state.liveLines.add("Recording to $path")
            }

            override fun RecordingStopped(path: String, rows: Int) {
                LiveBus.postRecording(null, rows)
                state.liveLines.add("Recording stopped: $rows rows")
            }

            override fun LinkLost(text: String) {
                LiveBus.postStatus("Link lost — reconnecting")
                state.liveLines.add(text)
            }

            override fun Ended(error: String?) {
                LiveBus.postRunning(false)
                LiveBus.postStatus(error ?: "Stopped")
                if (error != null) state.liveLines.add(error)
            }
        }
        state.liveReader = r
        state.runJob("Opening the cable…") {
            // UsbConnector.ensurePermission also satisfies Android 14+'s prerequisite for a connectedDevice
            // foreground service; without it startForeground is refused and the process would be killed.
            val problem = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val denied = UsbConnector.ensurePermission(context)
                if (denied != null) denied else KeepAliveService.startAndAwait(context, "Live logging over the KKL cable")
            }
            if (problem != null) {
                LiveBus.postRunning(false)
                LiveBus.postStatus(problem)
                state.logLine(problem, error = true)
                state.liveReader = null
                KeepAliveService.stop(context)
            } else {
                r.Start()
            }
        }
    }

    fun stop() {
        // stopLiveReader joins off the main thread and releases the keep-alive service; it is safe to call when
        // the reader has already ended by itself.
        state.stopLiveReader()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {

        SectionCard("Controller 01 — Engine") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(if (LiveBus.running) OkGreen else Color(0xFF555555)),
                )
                Text(
                    "  " + LiveBus.status +
                        (if (LiveBus.running) "   %.1f reads/s   %.1f s".format(LiveBus.rate, LiveBus.clock) else ""),
                    fontSize = 13.sp,
                )
            }
            if (devices.isEmpty()) {
                Text(
                    "No USB serial adapter found. Plug the KKL cable into the phone with an OTG adapter; " +
                        "Android asks for permission the first time.",
                    fontSize = 12.sp,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 6.dp),
                )
            } else {
                for (d in devices) Text(d, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 4.dp))
            }

            if (LiveBus.ecuIdent.isNotBlank()) {
                Text(
                    LiveBus.ecuIdent,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            // Which blocks are read, and the button that picks them: the counterpart of typing a group number
            // into VCDS.
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Measuring blocks", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (selectedGroups.isEmpty()) "none picked yet"
                        else selectedGroups.joinToString(", ") { String.format(Locale.ROOT, "%03d", it) },
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF8AA4B8),
                    )
                }
                OutlinedButton(enabled = !LiveBus.running, onClick = { pickerOpen = true }) { Text("Choose…") }
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = state.useFastGroup,
                    onCheckedChange = { state.setUseFastGroup(it) },
                    enabled = !LiveBus.running,
                )
                Text(
                    "  decode the fast group (96) with the patch's variable list",
                    fontSize = 12.sp,
                )
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!LiveBus.running) {
                    Button(onClick = { start() }) { Text("Start") }
                } else {
                    Button(onClick = { stop() }) { Text("Stop") }
                }
                OutlinedButton(
                    enabled = LiveBus.running && LiveBus.recordingTo == null,
                    onClick = {
                        val name = "live-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".csv"
                        state.liveReader?.StartRecording(name)
                    },
                ) { Text("Record") }
                OutlinedButton(
                    enabled = LiveBus.recordingTo != null,
                    onClick = { state.liveReader?.StopRecording() },
                ) { Text("Stop recording") }
                OutlinedButton(
                    enabled = LiveBus.running,
                    onClick = { state.liveReader?.AddMarker("marker") },
                ) { Text("Marker") }
                OutlinedButton(onClick = { state.go(Screen.MapList) }, enabled = state.session != null) { Text("Maps") }
            }
            val rec = state.liveRecording
            if (rec != null && LiveBus.recordingTo == null && rec.size() > 0) {
                Column(Modifier.padding(top = 8.dp)) {
                    Text(
                        "Recorded ${LiveBus.recordedRows} rows (${rec.size() / 1024} KB), waiting to be saved.",
                        fontSize = 12.sp,
                        color = OkGreen,
                    )
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val name = "VCDS-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".csv"
                            onSaveCsv(rec.toByteArray(), name)
                        }) { Text("Save CSV…") }
                        OutlinedButton(onClick = {
                            // Hand the recording to the log viewer rather than publishing it here: the viewer is
                            // the single place that publishes to LogTrace, and from there it lands on any map
                            // whose axes match the log's channels.
                            val name = "live-" + SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
                            LogViewerInbox.deliver(String(rec.toByteArray(), Charsets.UTF_8), name)
                            state.goRoot(Screen.LogViewer)
                        }) { Text("Trace on a map") }
                        OutlinedButton(onClick = { state.liveRecording = null }) { Text("Discard") }
                    }
                }
            }
        }

        // ---------------- the chart
        val names = remember(gen) { LiveBus.channelNames() }
        androidx.compose.runtime.LaunchedEffect(names) {
            // Start with the first four channels, as a phone screen cannot hold more legibly. In an effect, not in
            // the composition body: writing state while composing forces an extra pass.
            if (shown.isEmpty() && names.isNotEmpty()) shown.addAll(names.take(4))
        }
        if (names.isNotEmpty()) {
            SectionCard("Chart") {
                val series = remember(gen, shown.size, windowSeconds) {
                    names.filter { shown.contains(it) }.mapIndexedNotNull { _, n ->
                        val snap = LiveBus.samplesOf(n) ?: return@mapIndexedNotNull null
                        ChartSeries(n, snap.unit, chartColor(names.indexOf(n)), snap.time, snap.value)
                    }
                }
                if (series.isEmpty()) {
                    Text("Pick a channel below.", fontSize = 12.sp)
                } else {
                    LineChart(series, windowSeconds = windowSeconds)
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (w in listOf(10.0, 30.0, 60.0, 0.0)) {
                        FilterChip(
                            selected = windowSeconds == w,
                            onClick = { windowSeconds = w },
                            label = { Text(if (w == 0.0) "all" else "${w.toInt()} s", fontSize = 11.sp) },
                        )
                    }
                }
            }

            SectionCard("Parameters (${names.size})") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Tick what the chart draws. Every channel of the blocks being read goes into the CSV.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { shown.clear(); shown.addAll(names) }) { Text("All", fontSize = 11.sp) }
                    TextButton(onClick = { shown.clear() }) { Text("None", fontSize = 11.sp) }
                }
                for (n in names) {
                    val latest = LiveBus.latest(n)
                    val stats = LiveBus.rangeOf(n)
                    val on = shown.contains(n)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { if (on) shown.remove(n) else shown.add(n) }
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = on,
                            onCheckedChange = { if (on) shown.remove(n) else shown.add(n) },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(n, fontSize = 12.sp)
                            if (stats != null) {
                                Text(
                                    "min %.2f   max %.2f".format(stats.first, stats.second),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF8AA4B8),
                                )
                            }
                        }
                        Text(
                            if (latest.first.isNaN()) "-" else "%.2f %s".format(latest.first, latest.second),
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = if (on) chartColor(names.indexOf(n)) else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // ---------------- the log
        SectionCard("Log") {
            if (state.log.isEmpty()) {
                Text("Nothing logged yet.", fontSize = 12.sp)
            } else {
                for (line in state.log.takeLast(60)) {
                    Text(
                        line.text,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (line.error) FailRed else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            OutlinedButton(onClick = { state.clearLog() }, modifier = Modifier.padding(top = 6.dp)) { Text("Clear") }
        }

        Divider()
        Text(
            "Reading values needs only the cable; the fast group (96) needs the fast-diag patch in the ECU " +
                "(File screen). The CSV holds every channel of the blocks being read, as a VCDS log does. " +
                "Keep the engine supervised while logging.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
    }

    if (pickerOpen) {
        // Built once per opening: the catalogue depends only on the shipped label file and the fast-group list.
        val catalogue = remember(state.useFastGroup) {
            MeasuringBlocks.catalogue(
                LiveReader.LoadLabels(),
                if (state.useFastGroup) runCatching { FastGroup.Load() }.getOrNull() else null,
            )
        }
        BlockPickerDialog(
            catalogue = catalogue,
            initiallySelected = selectedGroups,
            onDismiss = { pickerOpen = false },
            onConfirm = { picked ->
                state.setLiveGroups(picked.joinToString(","))
                pickerOpen = false
            },
        )
    }
}

/** Refreshes the adapter list once when the screen appears. */
@Composable
private fun LaunchedEffectRefreshDevices(context: android.content.Context, onResult: (List<String>) -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) {
        onResult(
            try {
                UsbConnector.describeDevices(context)
            } catch (e: Exception) {
                emptyList()
            },
        )
    }
}

/** "96,96,11" -> [96, 96, 11]; the Windows app accepted the same comma-separated list. */
private fun parseGroups(text: String): List<Int> =
    text.split(',', ' ', ';')
        .mapNotNull { it.trim().toIntOrNull() }
        .filter { it in 0..255 }
