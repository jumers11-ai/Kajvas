package com.vagsuite.edc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.LiveBus
import vagsuite.map.CellRef
import vagsuite.map.CellSelection
import vagsuite.map.MapEditSession
import vagsuite.map.MapOps
import vagsuite.map.MapTable
import vagsuite.map.LogTrace
import vagsuite.map.MapTrace
import vagsuite.map.ToolbarOp
import vagsuite.map.TracePoint
import vagsuite.map.ViewType

/**
 * The map editor: the table with the original's heat colouring, axis headers, a cell selection and the edit
 * operations of the Windows toolbar. While a live session is running, the cell the engine is in right now is
 * ringed and the recent path is shaded (the "map trace" of the Windows app).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapEditorScreen(state: AppState, symbolName: String, address: Long) {
    val session = state.session
    if (session == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No file open.") }
        return
    }

    // The symbol is looked up by address first: two maps can share a name across code blocks.
    val symbol = remember(symbolName, address, state.revision) {
        session.parse.symbols.firstOrNull { it.Flash_start_address == address && it.Varname == symbolName }
            ?: session.parse.symbols.firstOrNull { it.Flash_start_address == address }
            ?: MapTable.findByName(session.parse.symbols, symbolName)
    }
    if (symbol == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("This map is no longer in the file.") }
        return
    }

    var viewType by remember { mutableStateOf(ViewType.Easy) }
    // One edit session per opened map. `state.revision` IS a key: MapTable copies the cells out of the image when
    // it is built, so without it an undo, a patch or a checksum correction made elsewhere would stay invisible and
    // "Save into image" would write the stale cells back over it. Our own saves commit the table first, so
    // rebuilding after one yields the same values.
    val edit = remember(symbol.Varname, symbol.Flash_start_address, state.revision) {
        MapEditSession(MapTable(session.image, symbol, session.parse.symbols), viewType)
    }
    edit.viewType = viewType
    val table = edit.table

    var anchor by remember { mutableStateOf<CellRef?>(null) }
    var focus by remember { mutableStateOf<CellRef?>(null) }
    var opsVersion by remember { mutableStateOf(0) }     // bumped after each edit so the grid redraws
    var dialog by remember { mutableStateOf<EditDialog?>(null) }
    var traceOn by remember { mutableStateOf(true) }
    var logTraceOn by remember { mutableStateOf(true) }
    // Bumped by LogTrace whenever the log viewer publishes a log, a cursor or a window, so the path redraws.
    var logTraceVersion by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val l: () -> Unit = { logTraceVersion++ }
        LogTrace.addChangedListener(l)
        onDispose { LogTrace.removeChangedListener(l) }
    }

    val selection: CellSelection = remember(anchor, focus, opsVersion) {
        val a = anchor
        val f = focus
        when {
            a != null && f != null -> CellSelection.rect(a.row, a.col, f.row, f.col)
            a != null -> CellSelection.single(a.row, a.col)
            else -> CellSelection(emptyList())
        }
    }

    // ---- live trace: the current cell comes from the running live session, if any
    val trace = remember(symbol.Varname, symbol.Flash_start_address, state.revision) { MapTrace(table) }
    // Reading `generation` is what subscribes this screen to the live run: it is bumped for every group read,
    // and without it the ringed cell and the trail would freeze until something else recomposed the editor.
    val liveGeneration = LiveBus.generation
    // The recorded logs the log viewer published, placed on THIS map. Rebuilt only when the log, the cursor or
    // the image changes: it is the same work the Windows map viewer did on every repaint, over a log already in
    // memory.
    val logFrames = remember(logTraceVersion, trace, logTraceOn, state.revision) {
        if (!logTraceOn || !LogTrace.enabled) emptyList()
        else runCatching { trace.traceAll() }.getOrDefault(emptyList())
    }
    // Which cells the log ever reached, as row*1024+col keys, so the grid can shade them without a list scan.
    val logPathCells = remember(logFrames) {
        val set = HashSet<Long>()
        for (f in logFrames) for (p in f.path) set.add(p.nearestRow.toLong() * 1024L + p.nearestCol)
        set
    }
    val logCursor = remember(logFrames) { logFrames.firstNotNullOfOrNull { it.cursor } }

    // tracePointFor appends to the trail, so it must not run during composition: otherwise every unrelated
    // recomposition (a view-type chip, a cell tap, a toolbar press) would add another trail point and the shaded
    // path would be made of taps rather than of samples.
    var livePoint by remember { mutableStateOf<TracePoint?>(null) }
    LaunchedEffect(liveGeneration, traceOn, trace) {
        livePoint = if (traceOn && trace.isAvailable) LiveBus.tracePointFor(trace) else null
    }

    fun applyResult(r: vagsuite.map.OpResult) {
        opsVersion++
        if (!r.ok && r.message.isNotBlank()) state.toast = r.message
        else if (r.changed > 0) state.toast = "${r.changed} cell${if (r.changed == 1) "" else "s"} changed"
    }

    fun saveToImage() {
        val ok = state.mutate("Edit ${symbol.Varname}") { img -> table.writeTo(img) }
        if (ok) {
            table.commit()
            opsVersion++
            state.toast = "Written into the image — correct the checksums before flashing."
        } else {
            state.toast = "Nothing to save."
        }
    }

    Column(Modifier.fillMaxSize()) {

        // ---------------- header
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(symbol.Varname, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(
                "0x%X   %d x %d   %s".format(
                    symbol.Flash_start_address, table.rows, table.columns,
                    if (symbol.CodeBlock != 0) "block ${symbol.CodeBlock}" else "",
                ) + (if (table.zAxisName.isNotBlank()) "   ${table.zAxisName}" else ""),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF8AA4B8),
            )
            if (logFrames.isNotEmpty()) {
                val f = logFrames.first()
                val xc = f.xChannel
                val yc = f.yChannel
                Text(
                    if (xc == null || yc == null)
                        "log: no channel matches this map's axes (" +
                            table.xAxisName.ifBlank { "x" } + " / " + table.yAxisName.ifBlank { "y" } + ")"
                    else "log: ${xc.name} / ${yc.name}   ${logPathCells.size} of ${table.rows * table.columns} cells used" +
                        (f.label?.let { "   $it" } ?: ""),
                    fontSize = 11.sp,
                    color = if (xc == null || yc == null) WarnAmber else Color(0xFF9AD0F5),
                )
            }
            val lp = livePoint
            if (lp != null) {
                Text(
                    "live: %s %.0f / %s %.0f → cell r%d c%d (%.2f)".format(
                        table.xAxisName.ifBlank { "x" }, lp.xValue,
                        table.yAxisName.ifBlank { "y" }, lp.yValue,
                        lp.nearestRow, lp.nearestCol, lp.tableValue,
                    ),
                    fontSize = 11.sp,
                    color = WarnAmber,
                )
            }
        }

        // ---------------- the grid
        Box(Modifier.weight(1f).fillMaxWidth()) {
            MapGrid(
                table = table,
                viewType = viewType,
                version = opsVersion,
                selection = selection,
                logPathCells = logPathCells,
                logCursorRow = logCursor?.nearestRow ?: -1,
                logCursorCol = logCursor?.nearestCol ?: -1,
                traceRow = livePoint?.nearestRow ?: -1,
                traceCol = livePoint?.nearestCol ?: -1,
                trailCells = if (livePoint != null) trace.trail().map { it.nearestRow to it.nearestCol } else emptyList(),
                onCellDown = { r, c -> anchor = CellRef(r, c); focus = null },
                onCellDrag = { r, c -> focus = CellRef(r, c) },
            )
        }

        Divider()

        // ---------------- the toolbar
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                if (selection.isEmpty) "Tap a cell; long-press and drag to select a block (a plain drag scrolls)."
                else "${selection.size} cell${if (selection.size == 1) "" else "s"} selected" +
                    "  (r${selection.minRow}-${selection.maxRow}, c${selection.minCol}-${selection.maxCol})",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val on = !selection.isEmpty
                OutlinedButton(enabled = on, onClick = { dialog = EditDialog.Add }) { Text("+ / −") }
                OutlinedButton(enabled = on, onClick = { dialog = EditDialog.Percent }) { Text("× %") }
                OutlinedButton(enabled = on, onClick = { dialog = EditDialog.Set }) { Text("Set") }
                OutlinedButton(enabled = on, onClick = { applyResult(edit.execute(selection, ToolbarOp.Addition, 1.0)) }) { Text("+1") }
                OutlinedButton(enabled = on, onClick = { applyResult(edit.execute(selection, ToolbarOp.Addition, -1.0)) }) { Text("−1") }
                OutlinedButton(enabled = on, onClick = { applyResult(edit.smoothLinear(selection)) }) { Text("Smooth") }
                OutlinedButton(enabled = on, onClick = { applyResult(edit.smoothProportional(selection)) }) { Text("Smooth %") }
                OutlinedButton(enabled = on, onClick = { applyResult(edit.edit { MapOps.setZero(it, selection) }) }) { Text("0") }
                OutlinedButton(enabled = on, onClick = { applyResult(edit.edit { MapOps.setMaximum(it, selection) }) }) { Text("max") }
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (vt in listOf(ViewType.Easy, ViewType.Decimal, ViewType.Hexadecimal)) {
                    FilterChip(
                        selected = viewType == vt,
                        onClick = { viewType = vt },
                        label = { Text(vt.name.lowercase(), fontSize = 11.sp) },
                    )
                }
                if (trace.isAvailable) {
                    FilterChip(selected = traceOn, onClick = { traceOn = !traceOn }, label = { Text("live trace", fontSize = 11.sp) })
                    if (LogTrace.logs.isNotEmpty()) {
                        FilterChip(
                            selected = logTraceOn,
                            onClick = { logTraceOn = !logTraceOn },
                            label = { Text("log trace", fontSize = 11.sp) },
                        )
                    }
                }
                AssistChip(onClick = { if (edit.undo()) opsVersion++ }, label = { Text("undo", fontSize = 11.sp) })
                AssistChip(onClick = { if (edit.redo()) opsVersion++ }, label = { Text("redo", fontSize = 11.sp) })
                AssistChip(onClick = { edit.revertAll(); opsVersion++ }, label = { Text("revert", fontSize = 11.sp) })
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = table.isModified, onClick = { saveToImage() }) { Text("Save into image") }
                OutlinedButton(onClick = { state.back() }) { Text("Back") }
                OutlinedButton(onClick = {
                    state.go(com.vagsuite.edc.Screen.Hex(table.address))
                }) { Text("Hex here") }
            }
        }
    }

    // ---------------- value dialogs
    when (dialog) {
        EditDialog.Add -> ValueDialog(
            title = "Add to the selection",
            hint = "Added to the displayed value (use a minus sign to subtract).",
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            applyResult(edit.execute(selection, ToolbarOp.Addition, v))
        }
        EditDialog.Percent -> ValueDialog(
            title = "Multiply the selection",
            hint = "Per cent of the current value: 105 adds 5 %.",
            initial = "105",
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            applyResult(edit.execute(selection, ToolbarOp.Multiply, v))
        }
        EditDialog.Set -> ValueDialog(
            title = "Set the selection",
            hint = "Every selected cell takes this displayed value.",
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            applyResult(edit.execute(selection, ToolbarOp.Fill, v))
        }
        null -> {}
    }
}

private enum class EditDialog { Add, Percent, Set }

@Composable
private fun ValueDialog(
    title: String,
    hint: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onValue: (Double) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(hint, fontSize = 12.sp)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.replace(',', '.').trim().toDoubleOrNull()
                if (v != null) onValue(v) else onDismiss()
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The table itself. Cells are fixed-size so the row/column headers can stay in step with the scrolled body,
 * and so a big map (e.g. 16 x 25) scrolls smoothly instead of being re-measured.
 */
@Composable
private fun MapGrid(
    table: MapTable,
    viewType: ViewType,
    version: Int,
    selection: CellSelection,
    logPathCells: Set<Long>,
    logCursorRow: Int,
    logCursorCol: Int,
    traceRow: Int,
    traceCol: Int,
    trailCells: List<Pair<Int, Int>>,
    onCellDown: (Int, Int) -> Unit,
    onCellDrag: (Int, Int) -> Unit,
) {
    val cellW = 54.dp
    val cellH = 30.dp
    val headerW = 52.dp
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    val cellWpx = with(androidx.compose.ui.platform.LocalDensity.current) { cellW.toPx() }
    val cellHpx = with(androidx.compose.ui.platform.LocalDensity.current) { cellH.toPx() }

    val selected = remember(selection, version) { selection.cells.map { it.row to it.col }.toHashSet() }
    val trail = remember(trailCells) { trailCells.toHashSet() }

    Column(Modifier.fillMaxSize()) {
        // column headers (the viewer's X axis)
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(headerW).height(cellH), contentAlignment = Alignment.Center) {
                Text(axisShort(table.xAxisName, table.xAxisUnits), fontSize = 9.sp, textAlign = TextAlign.Center)
            }
            Row(Modifier.horizontalScroll(hScroll)) {
                for (c in 0 until table.columns) {
                    Box(
                        Modifier
                            .size(cellW, cellH)
                            .background(if (c == traceCol) Color(0x33FFB300) else Color(0x11FFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            table.xAxisLabel(c, viewType) ?: "",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFBFD3E3),
                        )
                    }
                }
            }
        }

        Row(Modifier.weight(1f)) {
            // row headers (the viewer's Y axis)
            Column(Modifier.width(headerW).verticalScroll(vScroll)) {
                for (r in 0 until table.rows) {
                    Box(
                        Modifier
                            .size(headerW, cellH)
                            .background(if (r == traceRow) Color(0x33FFB300) else Color(0x11FFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            table.yAxisLabel(r, viewType) ?: "",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFBFD3E3),
                        )
                    }
                }
            }

            // the cells
            Box(
                Modifier
                    .weight(1f)
                    .horizontalScroll(hScroll)
                    .verticalScroll(vScroll),
            ) {
                Column(
                    Modifier.pointerInput(table, version) {
                        detectTapGestures(onPress = { pos: Offset ->
                            val c = (pos.x / cellWpx).toInt()
                            val r = (pos.y / cellHpx).toInt()
                            if (table.hasCell(r, c)) onCellDown(r, c)
                        })
                    }.pointerInput(table, version) {
                        // After a long press, not on any drag: otherwise this node swallows every drag and the
                        // horizontal/vertical scroll containers around the grid never see one, leaving a map
                        // wider or taller than the screen impossible to scroll.
                        detectDragGesturesAfterLongPress(
                            onDragStart = { pos: Offset ->
                                val c = (pos.x / cellWpx).toInt()
                                val r = (pos.y / cellHpx).toInt()
                                if (table.hasCell(r, c)) onCellDown(r, c)
                            },
                            onDrag = { change, _ ->
                                val c = (change.position.x / cellWpx).toInt()
                                val r = (change.position.y / cellHpx).toInt()
                                if (table.hasCell(r, c)) onCellDrag(r, c)
                            },
                        )
                    },
                ) {
                    for (r in 0 until table.rows) {
                        Row {
                            for (c in 0 until table.columns) {
                                val has = table.hasCell(r, c)
                                val base = if (has) Color(table.heatColorAt(r, c, viewType)) else Color(0xFF101820)
                                val isSel = selected.contains(r to c)
                                val isTrace = r == traceRow && c == traceCol
                                val inTrail = trail.contains(r to c)
                                val onLogPath = logPathCells.contains(r.toLong() * 1024L + c)
                                val isLogCursor = r == logCursorRow && c == logCursorCol
                                Box(
                                    Modifier
                                        .size(cellW, cellH)
                                        .background(base)
                                        // A cell the recorded log reached is tinted, so the area the engine
                                        // actually uses stands out from the rest of the map at a glance.
                                        .then(if (onLogPath) Modifier.background(Color(0x3329B6F6)) else Modifier)
                                        .then(
                                            when {
                                                isTrace -> Modifier.border(2.dp, Color.White)
                                                isLogCursor -> Modifier.border(2.dp, Color(0xFF29B6F6))
                                                isSel -> Modifier.border(2.dp, Color(0xFF4FC3F7))
                                                inTrail -> Modifier.border(1.dp, Color(0x88FFFFFF))
                                                else -> Modifier.border(1.dp, Color(0x22000000))
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (has) {
                                        Text(
                                            table.cellText(r, c, viewType) ?: "",
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color.White,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (table.yAxisName.isNotBlank()) {
            Text(
                "rows: " + axisShort(table.yAxisName, table.yAxisUnits),
                fontSize = 9.sp,
                color = Color(0xFF8AA4B8),
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

private fun axisShort(name: String, units: String): String {
    val n = name.ifBlank { "" }
    return if (units.isBlank()) n else if (n.isBlank()) units else "$n\n$units"
}
