package com.vagsuite.edc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.LiveSession
import vagsuite.map.CellFormat
import vagsuite.map.CellRef
import vagsuite.map.CellSelection
import vagsuite.map.MapEditSession
import vagsuite.map.MapOps
import vagsuite.map.MapTable
import vagsuite.map.LogTrace
import vagsuite.kline.FastGroup
import vagsuite.kline.LiveReader
import vagsuite.kline.MeasuringBlocks
import vagsuite.map.MapTrace
import vagsuite.map.ToolbarOp
import vagsuite.map.TracePoint
import vagsuite.map.ViewType
import java.util.Locale

/*
 * Edytor mapy: tabela z mapą ciepła jak w oryginale, nagłówki osi, zaznaczenie komórek i operacje z paska
 * narzędzi wersji na Windows. Przy uruchomionym odczycie na żywo komórka, w której silnik jest w tej chwili,
 * ma biały pierścień, a ostatnia droga jest obrysowana (to „ślad na mapie" z wersji na Windows).
 *
 * Nazwy map, osi i kanałów pochodzą z parsera i z logu — zostają po angielsku, bo po nich użytkownik porównuje
 * wsad z wersją na Windows. Po polsku są tylko etykiety i opisy wokół nich.
 */

/** Zaznaczenie: niebieski, żeby nie mylił się z cyjanem śladu z logu ani z białym pierścieniem na żywo. */

/** Liczba w komórce i w nagłówku osi: mniejsza niż NumberStyle, bo komórka ma 54 x 30 dp. */
private val CellNumberStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 10.sp)
private val AxisNumberStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 10.sp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapEditorScreen(state: AppState, symbolName: String, address: Long) {
    val context = LocalContext.current
    val session = state.session
    if (session == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyState("Nie otwarto pliku.") }
        return
    }

    // Symbol szukany najpierw po adresie: dwie mapy mogą mieć tę samą nazwę w różnych blokach kodu.
    val symbol = remember(symbolName, address, state.revision) {
        session.parse.symbols.firstOrNull { it.Flash_start_address == address && it.Varname == symbolName }
            ?: session.parse.symbols.firstOrNull { it.Flash_start_address == address }
            ?: MapTable.findByName(session.parse.symbols, symbolName)
    }
    if (symbol == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState("Tej mapy nie ma już w pliku.")
        }
        return
    }

    var viewType by remember { mutableStateOf(ViewType.Easy) }
    // Jedna sesja edycji na otwartą mapę. `state.revision` JEST kluczem: MapTable kopiuje komórki z wsadu przy
    // budowie, więc bez tego cofnięcie, łatka albo poprawa sum kontrolnych zrobione gdzie indziej byłyby
    // niewidoczne, a „Zapisz do wsadu" nadpisałoby je starymi komórkami. Nasze własne zapisy najpierw zatwierdzają
    // tabelę, więc przebudowa po zapisie daje te same wartości.
    val edit = remember(symbol.Varname, symbol.Flash_start_address, state.revision) {
        // Format komórki bierze się z symbolu: mapy EDC16 są big-endian, mapy EDC15 little-endian. Pusta
        // wartość = format EDC15, czyli zachowanie sprzed dodania EDC16.
        val fmt = CellFormat.parse(symbol.CellFmt) ?: CellFormat.Edc15
        MapEditSession(MapTable(session.image, symbol, session.parse.symbols, cell = fmt), viewType)
    }
    edit.viewType = viewType
    val table = edit.table

    var anchor by remember { mutableStateOf<CellRef?>(null) }
    var focus by remember { mutableStateOf<CellRef?>(null) }
    var opsVersion by remember { mutableStateOf(0) }     // zwiększane po każdej edycji, żeby siatka się przerysowała
    var dialog by remember { mutableStateOf<EditDialog?>(null) }
    var traceOn by remember { mutableStateOf(true) }
    var logTraceOn by remember { mutableStateOf(true) }
    // Zwiększane przez LogTrace, gdy podgląd logu opublikuje log, kursor albo okno — wtedy droga się przerysuje.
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

    // ---- ślad na żywo: bieżąca komórka pochodzi z uruchomionego odczytu na żywo, jeśli taki trwa
    val trace = remember(symbol.Varname, symbol.Flash_start_address, state.revision) { MapTrace(table) }
    // Odczyt `generation` to właśnie zapisanie tego ekranu na odczyt na żywo: rośnie przy każdym odczycie grupy,
    // a bez niego komórka z pierścieniem i ogon śladu stałyby w miejscu do czasu, aż coś innego przerysuje edytor.
    val liveGeneration = LiveBus.generation
    // Nagrane logi opublikowane przez podgląd logu, naniesione na TĘ mapę. Przeliczane tylko przy zmianie logu,
    // kursora albo wsadu: to ta sama praca, którą podgląd map w wersji na Windows robił przy każdym odrysowaniu,
    // na logu już wczytanym do pamięci.
    val logFrames = remember(logTraceVersion, trace, logTraceOn, state.revision) {
        if (!logTraceOn || !LogTrace.enabled) emptyList()
        else runCatching { trace.traceAll() }.getOrDefault(emptyList())
    }
    // Które komórki log w ogóle odwiedził, jako klucze wiersz*1024+kolumna, żeby siatka mogła je podbarwić bez
    // przeszukiwania listy.
    val logPathCells = remember(logFrames) {
        val set = HashSet<Long>()
        for (f in logFrames) for (p in f.path) set.add(p.nearestRow.toLong() * 1024L + p.nearestCol)
        set
    }
    val logCursor = remember(logFrames) { logFrames.firstNotNullOfOrNull { it.cursor } }

    // tracePointFor dopisuje do ogona śladu, więc nie może działać w trakcie komponowania: inaczej każde
    // niezwiązane przekomponowanie (zmiana widoku, dotknięcie komórki, przycisk operacji) dokładałoby kolejny
    // punkt i obrysowana droga powstawałaby z dotknięć, a nie z próbek.
    var livePoint by remember { mutableStateOf<TracePoint?>(null) }
    LaunchedEffect(liveGeneration, traceOn, trace) {
        livePoint = if (traceOn && trace.isAvailable) LiveBus.tracePointFor(trace) else null
    }

    fun applyResult(r: vagsuite.map.OpResult) {
        opsVersion++
        if (!r.ok && r.message.isNotBlank()) state.toast = r.message
        else if (r.changed > 0) state.toast = "Zmieniono " + plKomorek(r.changed)
    }

    // Bloki pomiarowe, które niosą kanały pasujące do osi TEJ mapy — żeby „Śledź teraz" nie wymagało od
    // użytkownika ustalania numerów grup. Liczone raz na mapę; katalog zależy tylko od pliku etykiet.
    val blocksForThisMap = remember(symbol.Varname, symbol.Flash_start_address, state.useFastGroup) {
        val catalogue = MeasuringBlocks.catalogue(
            LiveReader.LoadLabels(),
            if (state.useFastGroup) runCatching { FastGroup.Load() }.getOrNull() else null,
        )
        MeasuringBlocks.blocksForAxes(
            catalogue,
            table.xAxisName, table.xAxisUnits,
            table.yAxisName, table.yAxisUnits,
        )
    }

    fun traceNow() {
        if (LiveBus.running) {
            LiveSession.stop(state)
            return
        }
        if (blocksForThisMap.isEmpty()) {
            state.toast = "Nie wiadomo, który blok pomiarowy niesie osie tej mapy " +
                "(${table.xAxisName.ifBlank { "oś X" }} / ${table.yAxisName.ifBlank { "oś Y" }}). " +
                "Uruchom odczyt na ekranie „Na żywo” i wybierz bloki ręcznie."
            return
        }
        // Osie mapy to parametry silnika, więc ślad na żywo zawsze idzie ze sterownika 01 — gdyby wybrany był
        // inny, odczyt oddałby wielkości, które z tą mapą nie mają nic wspólnego.
        if (!state.isEngineModule) {
            state.setModuleAddress(vagsuite.kline.EcuModules.EngineAddress)
            state.logLine("Ślad na mapie: przełączono na sterownik 01 — silnik.")
        }
        val started = LiveSession.start(
            state,
            context,
            blocksForThisMap,
            "Ślad na mapie ${symbol.Varname} przez kabel KKL",
        )
        // Ślad włącza się tylko wtedy, gdy odczyt naprawdę ruszył — inaczej mapa pokazywałaby pierścień
        // śledzenia przy nieistniejącym połączeniu. Powód odmowy trafia do logu w LiveSession.
        traceOn = started
        if (started) {
            state.toast = "Czytam " +
                blocksForThisMap.joinToString(", ") { String.format(Locale.ROOT, "%03d", it) } +
                " — wartości pojawią się na mapie po połączeniu."
        }
    }

    fun saveToImage() {
        val ok = state.mutate("Edycja ${symbol.Varname}") { img -> table.writeTo(img) }
        if (ok) {
            table.commit()
            opsVersion++
            state.toast = "Zapisano do wsadu — popraw sumy kontrolne przed zapisem do sterownika."
        } else {
            state.toast = "Nie ma czego zapisać."
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {

        // ---------------- nagłówek: nazwa mapy i jej dane
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(22.dp).background(MaterialTheme.colorScheme.primary))
                Text(
                    symbol.Varname,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 10.dp).weight(1f),
                )
                if (table.isModified) StatusPill("Zmieniona", WarnAmber)
            }
            Text(
                "0x%X   %d x %d   %s".format(
                    symbol.Flash_start_address, table.rows, table.columns,
                    if (symbol.CodeBlock != 0) "blok ${symbol.CodeBlock}" else "",
                ) + (if (table.zAxisName.isNotBlank()) "   ${table.zAxisName}" else ""),
                style = TechStyle,
                modifier = Modifier.padding(start = 13.dp, top = 2.dp),
            )
            if (logFrames.isNotEmpty()) {
                val f = logFrames.first()
                val xc = f.xChannel
                val yc = f.yChannel
                Text(
                    // Nazwy kanałów i osi pochodzą z logu i z parsera — nie tłumaczymy ich.
                    if (xc == null || yc == null)
                        "log: żaden kanał nie pasuje do osi tej mapy (" +
                            table.xAxisName.ifBlank { "x" } + " / " + table.yAxisName.ifBlank { "y" } + ")"
                    else "log: ${xc.name} / ${yc.name}   wykorzystane komórki: ${logPathCells.size} z ${table.rows * table.columns}" +
                        (f.label?.let { "   $it" } ?: ""),
                    style = TechStyle,
                    color = if (xc == null || yc == null) WarnAmber else Live,
                    modifier = Modifier.padding(start = 13.dp, top = 2.dp),
                )
            }
            val lp = livePoint
            if (lp != null) {
                Text(
                    "na żywo: %s %.0f / %s %.0f → komórka w%d k%d (%.2f)".format(
                        table.xAxisName.ifBlank { "x" }, lp.xValue,
                        table.yAxisName.ifBlank { "y" }, lp.yValue,
                        lp.nearestRow, lp.nearestCol, lp.tableValue,
                    ),
                    style = TechStyle,
                    color = Live,
                    modifier = Modifier.padding(start = 13.dp, top = 2.dp),
                )
            }
        }
        EditorHairline()

        // ---------------- siatka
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

        EditorHairline()

        // ---------------- pasek operacji
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                if (selection.isEmpty)
                    "Dotknij komórki; przytrzymaj i przeciągnij, żeby zaznaczyć blok (zwykłe przeciągnięcie przewija)."
                else "Zaznaczono " + plKomorek(selection.size) +
                    "  (w${selection.minRow}–${selection.maxRow}, k${selection.minCol}–${selection.maxCol})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Etykiety operacji są celowo krótkie, żeby cały pasek mieścił się w jednym–dwóch wierszach na 360 dp.
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val on = !selection.isEmpty
                SoftButton(enabled = on, onClick = { dialog = EditDialog.Add }) { OpLabel("+ / −") }
                SoftButton(enabled = on, onClick = { dialog = EditDialog.Percent }) { OpLabel("× %") }
                SoftButton(enabled = on, onClick = { dialog = EditDialog.Set }) { OpLabel("Ustaw") }
                SoftButton(enabled = on, onClick = { applyResult(edit.execute(selection, ToolbarOp.Addition, 1.0)) }) { OpLabel("+1") }
                SoftButton(enabled = on, onClick = { applyResult(edit.execute(selection, ToolbarOp.Addition, -1.0)) }) { OpLabel("−1") }
                SoftButton(enabled = on, onClick = { applyResult(edit.smoothLinear(selection)) }) { OpLabel("Wygładź") }
                SoftButton(enabled = on, onClick = { applyResult(edit.smoothProportional(selection)) }) { OpLabel("Wygładź %") }
                SoftButton(enabled = on, onClick = { applyResult(edit.edit { MapOps.setZero(it, selection) }) }) { OpLabel("0") }
                SoftButton(enabled = on, onClick = { applyResult(edit.edit { MapOps.setMaximum(it, selection) }) }) { OpLabel("max") }
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (vt in listOf(ViewType.Easy, ViewType.Decimal, ViewType.Hexadecimal)) {
                    FilterChip(
                        selected = viewType == vt,
                        onClick = { viewType = vt },
                        label = { ChipLabel(viewTypeLabel(vt)) },
                    )
                }
                if (trace.isAvailable) {
                    FilterChip(selected = traceOn, onClick = { traceOn = !traceOn }, label = { ChipLabel("ślad na żywo") })
                    if (LogTrace.logs.isNotEmpty()) {
                        FilterChip(
                            selected = logTraceOn,
                            onClick = { logTraceOn = !logTraceOn },
                            label = { ChipLabel("ślad z logu") },
                        )
                    }
                }
                AssistChip(onClick = { if (edit.undo()) opsVersion++ }, label = { ChipLabel("cofnij") })
                AssistChip(onClick = { if (edit.redo()) opsVersion++ }, label = { ChipLabel("ponów") })
                AssistChip(onClick = { edit.revertAll(); opsVersion++ }, label = { ChipLabel("przywróć") })
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(enabled = table.isModified, onClick = { saveToImage() }) { OpLabel("Zapisz do wsadu") }
                // Jedno dotknięcie: połącz ze sterownikiem i pokaż bieżące wartości na tej mapie.
                if (trace.isAvailable) {
                    if (LiveBus.running) {
                        SoftButton(onClick = { traceNow() }) { OpLabel("Zatrzymaj ślad") }
                    } else {
                        PrimaryButton(
                            onClick = { traceNow() },
                            colors = ButtonDefaults.buttonColors(containerColor = Live, contentColor = MaterialTheme.colorScheme.onSecondary),
                        ) { OpLabel("Śledź teraz") }
                    }
                }
                SoftButton(onClick = { state.back() }) { OpLabel("Wstecz") }
                SoftButton(onClick = {
                    state.go(com.vagsuite.edc.Screen.Hex(table.address))
                }) { OpLabel("Hex tutaj") }
            }
        }
    }

    // ---------------- okna wartości
    when (dialog) {
        EditDialog.Add -> ValueDialog(
            title = "Dodaj do zaznaczenia",
            hint = "Wartość dodawana do wyświetlanej wartości komórki (minus odejmuje).",
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            applyResult(edit.execute(selection, ToolbarOp.Addition, v))
        }
        EditDialog.Percent -> ValueDialog(
            title = "Przemnóż zaznaczenie",
            hint = "Procent bieżącej wartości: 105 dodaje 5 %.",
            initial = "105",
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            applyResult(edit.execute(selection, ToolbarOp.Multiply, v))
        }
        EditDialog.Set -> ValueDialog(
            title = "Ustaw zaznaczenie",
            hint = "Każda zaznaczona komórka przyjmie tę wyświetlaną wartość.",
            onDismiss = { dialog = null },
        ) { v ->
            dialog = null
            applyResult(edit.execute(selection, ToolbarOp.Fill, v))
        }
        null -> {}
    }
}

/** Etykieta przycisku operacji — jeden styl dla całego paska, żeby wiersze miały równą wysokość. */
@Composable
private fun OpLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun ChipLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium)
}

/** Włosowa linia nad i pod siatką — tylko tam, gdzie naprawdę rozdziela treść. */
@Composable
private fun EditorHairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
}

/** Nazwa widoku wartości: „łatwy" to skalowana wartość fizyczna, dec/hex to surowy bajt. */
private fun viewTypeLabel(vt: ViewType): String = when (vt) {
    ViewType.Easy -> "łatwy"
    ViewType.Decimal -> "dec"
    ViewType.Hexadecimal -> "hex"
    else -> vt.name.lowercase()
}

/** Polska odmiana rzeczownika „komórka" po liczbie. */
private fun plKomorek(n: Int): String {
    val last = n % 10
    val lastTwo = n % 100
    return when {
        n == 1 -> "1 komórkę"
        last in 2..4 && lastTwo !in 12..14 -> "$n komórki"
        else -> "$n komórek"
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
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(hint, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = NumberStyle,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // Przecinek dziesiętny jest po polsku naturalny, więc przyjmujemy oba separatory.
                val v = text.replace(',', '.').trim().toDoubleOrNull()
                if (v != null) onValue(v) else onDismiss()
            }) { Text("Zastosuj", style = MaterialTheme.typography.labelLarge) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Anuluj", style = MaterialTheme.typography.labelLarge) }
        },
    )
}

/**
 * Sama tabela. Komórki mają stały rozmiar, żeby nagłówki wierszy i kolumn trzymały się przewijanej treści
 * i żeby duża mapa (np. 16 x 25) przewijała się płynnie, zamiast być mierzona od nowa.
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

    val headerBg = MaterialTheme.colorScheme.surfaceVariant
    val headerFg = MaterialTheme.colorScheme.onSurfaceVariant
    val liveHeaderBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    val emptyCellBg = MaterialTheme.colorScheme.surface
    val cellShape = RoundedCornerShape(6.dp)

    Column(Modifier.fillMaxSize()) {
        // nagłówki kolumn (oś X podglądu) — nazwa osi z parsera, liczby monospace
        Row(Modifier.fillMaxWidth()) {
            Box(
                Modifier.width(headerW).height(cellH).background(headerBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    axisShort(table.xAxisName, table.xAxisUnits),
                    style = MaterialTheme.typography.labelSmall,
                    color = headerFg,
                    textAlign = TextAlign.Center,
                )
            }
            Row(Modifier.horizontalScroll(hScroll)) {
                for (c in 0 until table.columns) {
                    Box(
                        Modifier
                            .size(cellW, cellH)
                            .background(if (c == traceCol) liveHeaderBg else headerBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            table.xAxisLabel(c, viewType) ?: "",
                            style = AxisNumberStyle,
                            color = headerFg,
                        )
                    }
                }
            }
        }

        Row(Modifier.weight(1f)) {
            // nagłówki wierszy (oś Y podglądu)
            Column(Modifier.width(headerW).verticalScroll(vScroll)) {
                for (r in 0 until table.rows) {
                    Box(
                        Modifier
                            .size(headerW, cellH)
                            .background(if (r == traceRow) liveHeaderBg else headerBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            table.yAxisLabel(r, viewType) ?: "",
                            style = AxisNumberStyle,
                            color = headerFg,
                        )
                    }
                }
            }

            // komórki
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
                        // Dopiero po przytrzymaniu, nie przy każdym przeciągnięciu: inaczej ten węzeł połyka każde
                        // przeciągnięcie, kontenery przewijania wokół siatki nie dostają żadnego i mapy szerszej
                        // albo wyższej od ekranu nie da się przewinąć.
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
                                val base = if (has) Color(table.heatColorAt(r, c, viewType)) else emptyCellBg
                                val isSel = selected.contains(r to c)
                                val isTrace = r == traceRow && c == traceCol
                                val inTrail = trail.contains(r to c)
                                val onLogPath = logPathCells.contains(r.toLong() * 1024L + c)
                                val isLogCursor = r == logCursorRow && c == logCursorCol
                                Box(
                                    Modifier
                                        .size(cellW, cellH)
                                        .padding(1.dp)
                                        .background(base, cellShape)
                                        // Komórka, do której dotarł nagrany log, jest podbarwiona cyjanem, żeby
                                        // obszar faktycznie używany przez silnik było widać na pierwszy rzut oka.
                                        .then(if (onLogPath) Modifier.background(Live.copy(alpha = 0.20f), cellShape) else Modifier)
                                        .then(
                                            when {
                                                isTrace -> Modifier.border(2.5.dp, Color.White, cellShape)
                                                isLogCursor -> Modifier.border(2.5.dp, Live, cellShape)
                                                isSel -> Modifier.border(2.5.dp, SelectionBlue, cellShape)
                                                inTrail -> Modifier.border(1.dp, Color.White.copy(alpha = 0.53f), cellShape)
                                                else -> Modifier
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (has) {
                                        Text(
                                            table.cellText(r, c, viewType) ?: "",
                                            style = CellNumberStyle,
                                            // Na żółtych i zielonych komórkach biała cyfra ginęła.
                                            color = if (0.30f * base.red + 0.59f * base.green + 0.11f * base.blue > 0.52f)
                                                Color(0xFF10151A) else Color.White,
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
                "wiersze: " + axisShort(table.yAxisName, table.yAxisUnits),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 2.dp),
            )
        }
    }
}

private fun axisShort(name: String, units: String): String {
    val n = name.ifBlank { "" }
    return if (units.isBlank()) n else if (n.isBlank()) units else "$n\n$units"
}
