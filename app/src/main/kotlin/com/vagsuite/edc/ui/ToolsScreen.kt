package com.vagsuite.edc.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import com.vagsuite.edc.AppState
import com.vagsuite.edc.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.calc.DurationExtrapolator
import vagsuite.calc.EoiCalculator
import vagsuite.model.SymbolHelper
import vagsuite.patch.HiddenMaps
import vagsuite.patch.TuningCodeBlock
import vagsuite.util.VINDecoder

/**
 * The tools hub: the viewers, the two calculators of the Windows app (EOI map and injector duration extrapolation),
 * the VIN decoder and the hidden-maps list.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ToolsScreen(state: AppState, onSaveAs: (ByteArray, String) -> Unit) {
    val session = state.session
    val rev = state.revision     // read so every tool recomputes after an edit

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        SectionCard("Viewers") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { state.go(Screen.Hex(0)) }) { Text("Hex viewer") }
                OutlinedButton(onClick = { state.go(Screen.LogViewer) }) { Text("Log viewer") }
            }
            Text(
                "The hex viewer shows the open image from 0x0. The log viewer opens VCDS measuring-block logs (.CSV) " +
                    "with its own Open log… button.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        ToolsEoiCard(state, session?.image, session?.parse?.symbols?.toList())
        ToolsExtrapolateCard(state)
        ToolsVinCard()
        ToolsHiddenMapsCard(state)
    }
}

// -------------------------------------------------------------------------------------------------- EOI calculator

/** frmSelectSoi + the read-only EOI viewer of frmMain: the end of injection on an SOI map's axes. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ToolsEoiCard(state: AppState, image: ByteArray?, symbols: List<SymbolHelper>?) {
    SectionCard("End of injection (EOI)") {
        if (image == null || symbols == null) {
            Text("Open a file first.", fontSize = 13.sp)
            return@SectionCard
        }
        val collection = state.session?.parse?.symbols
        if (collection == null) {
            Text("Open a file first.", fontSize = 13.sp)
            return@SectionCard
        }
        val maps = remember(state.revision, collection) { EoiCalculator.soiMaps(collection) }
        if (maps.isEmpty()) {
            Text("No start of injection maps found in this file.", fontSize = 13.sp)
            return@SectionCard
        }
        var soi by remember(maps) { mutableStateOf(EoiCalculator.defaultSoi(maps, state.tuningCodeBlock) ?: maps[0]) }
        var open by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<EoiCalculator.Result?>(null) }
        var failure by remember { mutableStateOf<String?>(null) }
        var show by remember { mutableStateOf("EOI") }

        Text("End of injection (degrees ATDC) from the duration maps and this SOI map:", fontSize = 13.sp)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(soi.Varname, fontSize = 12.sp)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (m in maps) DropdownMenuItem(
                    text = { Text(m.Varname, fontSize = 12.sp) },
                    onClick = { soi = m; open = false; result = null; failure = null },
                )
            }
        }
        Button(
            onClick = {
                // The grid is an interpolation over every cell of every duration map: CPU work, off the main thread.
                state.runJob("Computing the EOI…") {
                    try {
                        val r = withContext(Dispatchers.Default) {
                            EoiCalculator.compute(image, collection, soi)
                        }
                        result = r
                        failure = null
                    } catch (e: IllegalArgumentException) {
                        result = null
                        failure = "Cannot compute the EOI: ${e.message}"
                    }
                }
            },
            modifier = Modifier.padding(top = 8.dp),
        ) { Text("Show") }

        failure?.let { Text(it, fontSize = 13.sp, color = FailRed, modifier = Modifier.padding(top = 8.dp)) }

        val r = result
        if (r != null) {
            Text(EoiCalculator.eoiMapName(soi), fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (what in listOf("SOI", "Duration", "EOI")) {
                    FilterChip(selected = show == what, onClick = { show = what }, label = { Text(what) })
                }
            }
            val z = when (show) {
                "SOI" -> r.Soi
                "Duration" -> r.Duration
                else -> r.Eoi
            }
            Text(
                when (show) {
                    "SOI" -> "Start of injection, degrees BTDC"
                    "Duration" -> "Injector duration, degrees crank"
                    else -> "End of injection, degrees ATDC"
                } + " — rows ${soi.X_axis_descr.ifBlank { "rpm" }}, columns ${soi.Y_axis_descr.ifBlank { "IQ" }} (mg/stroke)",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            ToolsGrid(
                header = r.Iq.map { toolsNum(it) },
                rows = r.Rpm.map { it.toString() },
                cells = z,
            )
        }
    }
}

/** A map as a scrolling table: first column the row axis, first row the column axis. */
@Composable
private fun ToolsGrid(header: List<String>, rows: List<String>, cells: Array<DoubleArray>) {
    Column(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
        Row {
            Text("", Modifier.width(56.dp), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            for (h in header) Text(h, Modifier.width(52.dp), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        for (i in rows.indices) {
            Row {
                Text(rows[i], Modifier.width(56.dp), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                val line = if (i < cells.size) cells[i] else DoubleArray(0)
                for (j in header.indices)
                    Text(
                        if (j < line.size) toolsNum(line[j]) else "",
                        Modifier.width(52.dp),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
            }
        }
    }
}

private fun toolsNum(v: Double): String =
    if (v.isNaN()) "-" else String.format(java.util.Locale.ROOT, "%.2f", v)

// ------------------------------------------------------------------------------- injector duration extrapolation

/** frmExtrapolateDurations: target IQ, codeblocks, the SOI-axis box and the preview of the new IQ axes. */
@Composable
private fun ToolsExtrapolateCard(state: AppState) {
    SectionCard("Extrapolate injector durations") {
        val session = state.session
        if (session == null) {
            Text("Open a file first.", fontSize = 13.sp)
            return@SectionCard
        }
        val blocks = remember(state.revision) { DurationExtrapolator.codeBlocks(session.parse.symbols) }
        if (blocks.isEmpty()) {
            Text("no \"${DurationExtrapolator.MapName}\" maps found", fontSize = 13.sp)
            return@SectionCard
        }
        // The dialog's NumericUpDown: 1..300, 70 by default.
        var targetText by remember { mutableStateOf("70") }
        var blockIndex by remember { mutableStateOf(DurationExtrapolator.initialBlockIndex(blocks, state.tuningCodeBlock)) }
        var blocksOpen by remember { mutableStateOf(false) }
        var withSoi by remember { mutableStateOf(true) }
        var preview by remember { mutableStateOf<List<String>>(emptyList()) }
        var failure by remember { mutableStateOf<String?>(null) }

        val target = targetText.toIntOrNull()
        val valid = target != null && target >= 1 && target <= 300
        val chosen = DurationExtrapolator.selectedBlocks(blocks, blockIndex)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Extrapolate up to (mg/stroke):", fontSize = 13.sp, modifier = Modifier.width(170.dp))
            OutlinedTextField(
                value = targetText,
                onValueChange = { targetText = it.filter { c -> c.isDigit() }.take(3) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(100.dp),
            )
        }
        Box {
            OutlinedButton(onClick = { blocksOpen = true }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(toolsBlockLabel(state, blocks, blockIndex), fontSize = 12.sp)
            }
            DropdownMenu(expanded = blocksOpen, onDismissRequest = { blocksOpen = false }) {
                for (i in 0..blocks.size) DropdownMenuItem(
                    text = { Text(toolsBlockLabel(state, blocks, i), fontSize = 12.sp) },
                    onClick = { blockIndex = i; blocksOpen = false },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable { withSoi = !withSoi }.padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = withSoi, onCheckedChange = { withSoi = it })
            Text(
                "Extend the SOI maps' IQ axis up to the target too (as the durations; values resampled)",
                fontSize = 12.sp,
            )
        }
        Text(
            "Duration maps 00 to 04 get their IQ axis extended up to the target, with values interpolated below the " +
                "stock top IQ and extrapolated above it (as eoi.py -x). The open file is changed; each change is in " +
                "the transaction log.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        // The preview plans the whole change: pure arithmetic over the image, so never on the main thread.
        LaunchedEffect(targetText, blockIndex, withSoi, state.revision) {
            if (!valid) { preview = emptyList(); failure = "Cannot extrapolate: the target IQ must be 1 to 300 mg"; return@LaunchedEffect }
            try {
                val lines = withContext(Dispatchers.Default) {
                    val results = ArrayList<DurationExtrapolator.MapResult>()
                    val soiResults = ArrayList<DurationExtrapolator.SoiAxisResult>()
                    DurationExtrapolator.planWithSoi(session.image, session.parse.symbols, chosen, target!!, withSoi, results, soiResults)
                    DurationExtrapolator.previewLines(results, soiResults)
                }
                preview = lines
                failure = null
            } catch (e: IllegalArgumentException) {
                preview = emptyList()
                failure = "Cannot extrapolate: ${e.message}"
            }
        }

        failure?.let { Text(it, fontSize = 12.sp, color = FailRed, modifier = Modifier.padding(top = 8.dp)) }
        if (preview.isNotEmpty()) {
            Column(
                Modifier.padding(top = 8.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
            ) {
                for (l in preview) Text(l, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }

        Button(
            onClick = {
                state.runJob("Extrapolating the durations…") {
                    val results = ArrayList<DurationExtrapolator.MapResult>()
                    val soiResults = ArrayList<DurationExtrapolator.SoiAxisResult>()
                    val writes = withContext(Dispatchers.Default) {
                        DurationExtrapolator.planWithSoi(session.image, session.parse.symbols, chosen, target!!, withSoi, results, soiResults)
                    }
                    val note = "Extrapolated to $target mg"
                    // One undo step for the whole plan; the file must end up holding exactly the planned bytes.
                    val changed = state.mutate(note) { bytes -> DurationExtrapolator.applyTo(bytes, writes) }
                    for (r in results) state.logLine(r.Name + ": " + DurationExtrapolator.axisText(r.NewIq))
                    for (r in soiResults)
                        state.logLine(r.Name + ": " + (r.New?.let { DurationExtrapolator.axisText(it) } ?: r.Skipped ?: ""))
                    state.toast = if (!changed) "$note: nothing changed."
                    else "$note. Correct the checksums on the File screen before flashing."
                }
            },
            enabled = valid && failure == null,
            modifier = Modifier.padding(top = 8.dp),
        ) { Text("Extrapolate") }
        Text(
            "The checksums are not corrected here: check and correct them on the File screen before flashing.",
            fontSize = 12.sp,
            color = WarnAmber,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** "All codeblocks" (index 0) or "Codeblock " + the same label the map names use. */
private fun toolsBlockLabel(state: AppState, blocks: List<Int>, index: Int): String =
    if (index <= 0) "All codeblocks"
    else "Codeblock " + TuningCodeBlock.describe(blocks[index - 1], state.session?.parse?.codeBlocks)

// -------------------------------------------------------------------------------------------------- VIN decoder

/** frmDecodeVIN: the 17-character VIN and what it says about the car. */
@Composable
private fun ToolsVinCard() {
    SectionCard("VIN decoder") {
        var vin by remember { mutableStateOf("") }
        OutlinedTextField(
            value = vin,
            onValueChange = { vin = it.trim().take(17) },
            singleLine = true,
            label = { Text("VIN (17 characters)") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (vin.length != 17) {
            Text(
                "A VIN has 17 characters, for example WVWZZZ1KZ4B002803.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            return@SectionCard
        }
        val info = remember(vin) { VINDecoder().decodeVINNumber(vin) }
        Column(Modifier.padding(top = 8.dp)) {
            KeyValue("Concern", info.Concern.ifBlank { "-" }, mono = false)
            KeyValue("Make", info.Make.ifBlank { "-" }, mono = false)
            KeyValue("Model", info.Model.ifBlank { "-" }, mono = false)
            KeyValue("Platform", info.Platform.ifBlank { "-" }, mono = false)
            KeyValue("Model year", if (info.Makeyear == 0) "-" else info.Makeyear.toString())
            KeyValue("Plant", info.PlantInfo.ifBlank { "-" }, mono = false)
            KeyValue("Engine type", info.EngineType.ifBlank { "-" }, mono = false)
        }
    }
}

// ------------------------------------------------------------------------------------------------- hidden maps

/** The Edit dialog of HiddenMaps: the hidden names plus the open file's maps, with a search box. */
@Composable
private fun ToolsHiddenMapsCard(state: AppState) {
    SectionCard("Hidden maps") {
        var filter by remember { mutableStateOf("") }
        val all = remember(state.revision, state.hiddenMaps.size) {
            HiddenMaps.editCandidates(state.hiddenMaps, state.session?.parse?.symbols)
        }
        // The ticks the user is editing; Apply writes them back (the C# OK button).
        val ticked = remember(all) { mutableStateListOf<String>().apply { addAll(state.hiddenMaps) } }
        val shown = HiddenMaps.filterCandidates(all, filter)

        Text(
            "Hidden maps stay loaded — the tools and the tuning buttons still use them; they are only left out of the " +
                "map list. A name without its \"[codeblock …]\" part hides the map in every codeblock and every file.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            label = { Text("Filter") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Text("${ticked.size} hidden of ${all.size} names", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Divider(Modifier.padding(vertical = 4.dp))
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            for (name in shown.take(ToolsHiddenRowLimit)) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (ticked.contains(name)) ticked.remove(name) else ticked.add(name) }
                        .padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = ticked.contains(name),
                        onCheckedChange = { if (it) { if (!ticked.contains(name)) ticked.add(name) } else ticked.remove(name) },
                    )
                    Text(name, fontSize = 12.sp)
                }
            }
            if (shown.size > ToolsHiddenRowLimit)
                Text(
                    "… ${shown.size - ToolsHiddenRowLimit} more, narrow the filter",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            if (shown.isEmpty()) Text("No name matches the filter.", fontSize = 12.sp)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val result = HiddenMaps.applyEdit(state.hiddenMaps, ticked)
                if (result == null) state.toast = "The hidden maps are unchanged."
                else { state.setHidden(result); state.toast = "${result.size} maps hidden from the map list." }
            }) { Text("Apply") }
            OutlinedButton(onClick = { ticked.clear(); ticked.addAll(state.hiddenMaps) }) { Text("Revert") }
            OutlinedButton(onClick = { ticked.clear() }) { Text("Untick all") }
        }
    }
}

/** Rows drawn at once; the C# checklist had no limit, a phone needs one. */
private const val ToolsHiddenRowLimit = 200
