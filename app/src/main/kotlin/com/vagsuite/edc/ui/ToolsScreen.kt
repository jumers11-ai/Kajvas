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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.unit.dp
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
fun ToolsScreen(state: AppState) {
    val session = state.session
    val rev = state.revision     // read so every tool recomputes after an edit

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        ScreenHeader("Narzędzia", "Kalkulatory, dekoder VIN i podglądy")

        SectionCard("Strojenie na żywo — pierwszy krok") {
            Text(
                "Sprawdzenie, czy sterownik w ogóle przyjmuje zapis do pamięci. To pierwsza z trzech rzeczy, " +
                    "których wymaga strojenie na żywo; dwie pozostałe to miejsce w RAM-ie na mapę i łatka, " +
                    "która każe sterownikowi czytać ją z RAM-u zamiast z flasha.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { state.goRoot(Screen.RamProbe) },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Próba zapisu do pamięci", style = MaterialTheme.typography.labelLarge) }
        }

        SectionCard("Podglądy") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { state.go(Screen.Hex(0)) },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Podgląd szesnastkowy", style = MaterialTheme.typography.labelLarge) }
                OutlinedButton(
                    onClick = { state.go(Screen.LogViewer) },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Podgląd logu", style = MaterialTheme.typography.labelLarge) }
            }
            Text(
                "Podgląd szesnastkowy pokazuje otwarty wsad od adresu 0x0. Podgląd logu otwiera logi bloków " +
                    "pomiarowych z VCDS (.CSV) własnym przyciskiem „Otwórz log…”.",
                style = MaterialTheme.typography.bodySmall,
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
    SectionCard("Koniec wtrysku (EOI)") {
        if (image == null || symbols == null) {
            Text("Najpierw otwórz plik.", style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        val collection = state.session?.parse?.symbols
        if (collection == null) {
            Text("Najpierw otwórz plik.", style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        val maps = remember(state.revision, collection) { EoiCalculator.soiMaps(collection) }
        if (maps.isEmpty()) {
            Text(
                "W tym pliku nie znaleziono map początku wtrysku.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@SectionCard
        }
        var soi by remember(maps) { mutableStateOf(EoiCalculator.defaultSoi(maps, state.tuningCodeBlock) ?: maps[0]) }
        var open by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<EoiCalculator.Result?>(null) }
        var failure by remember { mutableStateOf<String?>(null) }
        var show by remember { mutableStateOf("EOI") }

        Text(
            "Koniec wtrysku (stopnie ATDC, po GMP) z map czasów wtrysku i tej mapy początku wtrysku:",
            style = MaterialTheme.typography.bodyMedium,
        )
        Box {
            OutlinedButton(
                onClick = { open = true },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 40.dp),
            ) {
                // Nazwa mapy pochodzi z parsera i służy do porównania z wersją na Windows — nie tłumaczymy jej.
                Text(soi.Varname, style = TechStyle, color = MaterialTheme.colorScheme.onSurface)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (m in maps) DropdownMenuItem(
                    text = { Text(m.Varname, style = TechStyle, color = MaterialTheme.colorScheme.onSurface) },
                    onClick = { soi = m; open = false; result = null; failure = null },
                )
            }
        }
        Button(
            onClick = {
                // The grid is an interpolation over every cell of every duration map: CPU work, off the main thread.
                state.runJob("Obliczanie EOI…") {
                    try {
                        val r = withContext(Dispatchers.Default) {
                            EoiCalculator.compute(image, collection, soi)
                        }
                        result = r
                        failure = null
                    } catch (e: IllegalArgumentException) {
                        result = null
                        failure = "Nie można obliczyć EOI: ${e.message}"
                    }
                }
            },
            modifier = Modifier.padding(top = 8.dp).heightIn(min = 40.dp),
        ) { Text("Pokaż", style = MaterialTheme.typography.labelLarge) }

        failure?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = FailRed,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        val r = result
        if (r != null) {
            Text(
                EoiCalculator.eoiMapName(soi),
                style = TechStyle,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 10.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Klucze zostają angielskie (sterują wyborem), widoczna jest tylko polska etykieta.
                for (what in listOf("SOI", "Duration", "EOI")) {
                    FilterChip(
                        selected = show == what,
                        onClick = { show = what },
                        label = { Text(toolsSeriesLabel(what), style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
            val z = when (show) {
                "SOI" -> r.Soi
                "Duration" -> r.Duration
                else -> r.Eoi
            }
            Text(
                when (show) {
                    "SOI" -> "Początek wtrysku, stopnie BTDC (przed GMP)"
                    "Duration" -> "Czas wtrysku, stopnie obrotu wału"
                    else -> "Koniec wtrysku, stopnie ATDC (po GMP)"
                } + " — wiersze ${soi.X_axis_descr.ifBlank { "rpm" }}, kolumny " +
                    "${soi.Y_axis_descr.ifBlank { "IQ" }} (mg/skok)",
                style = MaterialTheme.typography.bodySmall,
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

/** Polska etykieta na przełącznik serii; klucz pozostaje angielski. */
private fun toolsSeriesLabel(key: String): String = when (key) {
    "SOI" -> "SOI"
    "Duration" -> "Czas wtrysku"
    else -> "EOI"
}

/** A map as a scrolling table: first column the row axis, first row the column axis. */
@Composable
private fun ToolsGrid(header: List<String>, rows: List<String>, cells: Array<DoubleArray>) {
    Column(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
        Row {
            Text("", Modifier.width(56.dp), style = TechStyle)
            for (h in header) Text(h, Modifier.width(52.dp), style = TechStyle)
        }
        for (i in rows.indices) {
            Row {
                Text(rows[i], Modifier.width(56.dp), style = TechStyle)
                val line = if (i < cells.size) cells[i] else DoubleArray(0)
                for (j in header.indices)
                    Text(
                        if (j < line.size) toolsNum(line[j]) else "",
                        Modifier.width(52.dp),
                        style = NumberStyle,
                        color = MaterialTheme.colorScheme.onSurface,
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
    SectionCard("Ekstrapolacja czasów wtrysku") {
        val session = state.session
        if (session == null) {
            Text("Najpierw otwórz plik.", style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        val blocks = remember(state.revision) { DurationExtrapolator.codeBlocks(session.parse.symbols) }
        if (blocks.isEmpty()) {
            Text(
                "nie znaleziono map „${DurationExtrapolator.MapName}”",
                style = MaterialTheme.typography.bodyMedium,
            )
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
            Text(
                "Ekstrapoluj do (mg/skok):",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(150.dp),
            )
            OutlinedTextField(
                value = targetText,
                onValueChange = { targetText = it.filter { c -> c.isDigit() }.take(3) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = NumberStyle,
                modifier = Modifier.width(100.dp),
            )
        }
        Box {
            OutlinedButton(
                onClick = { blocksOpen = true },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 40.dp),
            ) {
                Text(toolsBlockLabel(state, blocks, blockIndex), style = MaterialTheme.typography.bodyMedium)
            }
            DropdownMenu(expanded = blocksOpen, onDismissRequest = { blocksOpen = false }) {
                for (i in 0..blocks.size) DropdownMenuItem(
                    text = {
                        Text(toolsBlockLabel(state, blocks, i), style = MaterialTheme.typography.bodyMedium)
                    },
                    onClick = { blockIndex = i; blocksOpen = false },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable { withSoi = !withSoi }.heightIn(min = 40.dp).padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = withSoi, onCheckedChange = { withSoi = it })
            Text(
                "Rozszerz też oś dawki wtrysku map początku wtrysku do wartości docelowej (tak jak czasy " +
                    "wtrysku; wartości przepróbkowane)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            "Mapy czasów wtrysku od 00 do 04 dostają oś dawki wtrysku rozszerzoną do wartości docelowej, " +
                "z wartościami interpolowanymi poniżej fabrycznej górnej dawki i ekstrapolowanymi powyżej niej " +
                "(jak eoi.py -x). Otwarty plik zostaje zmieniony; każda zmiana trafia do dziennika transakcji.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        // The preview plans the whole change: pure arithmetic over the image, so never on the main thread.
        LaunchedEffect(targetText, blockIndex, withSoi, state.revision) {
            if (!valid) {
                preview = emptyList()
                failure = "Nie można ekstrapolować: docelowa dawka wtrysku musi wynosić od 1 do 300 mg"
                return@LaunchedEffect
            }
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
                failure = "Nie można ekstrapolować: ${e.message}"
            }
        }

        failure?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = FailRed,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (preview.isNotEmpty()) {
            Column(
                Modifier.padding(top = 8.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
            ) {
                for (l in preview) Text(l, style = TechStyle, color = MaterialTheme.colorScheme.onSurface)
            }
        }

        Button(
            onClick = {
                state.runJob("Ekstrapolacja czasów wtrysku…") {
                    val results = ArrayList<DurationExtrapolator.MapResult>()
                    val soiResults = ArrayList<DurationExtrapolator.SoiAxisResult>()
                    val writes = withContext(Dispatchers.Default) {
                        DurationExtrapolator.planWithSoi(session.image, session.parse.symbols, chosen, target!!, withSoi, results, soiResults)
                    }
                    val note = "Ekstrapolowano do $target mg"
                    // One undo step for the whole plan; the file must end up holding exactly the planned bytes.
                    val changed = state.mutate(note) { bytes -> DurationExtrapolator.applyTo(bytes, writes) }
                    for (r in results) state.logLine(r.Name + ": " + DurationExtrapolator.axisText(r.NewIq))
                    for (r in soiResults)
                        state.logLine(r.Name + ": " + (r.New?.let { DurationExtrapolator.axisText(it) } ?: r.Skipped ?: ""))
                    state.toast = if (!changed) "$note: nic się nie zmieniło."
                    else "$note. Popraw sumy kontrolne na ekranie pliku przed zapisem do sterownika."
                }
            },
            enabled = valid && failure == null,
            modifier = Modifier.padding(top = 8.dp).heightIn(min = 40.dp),
        ) { Text("Ekstrapoluj", style = MaterialTheme.typography.labelLarge) }
        Text(
            "Sumy kontrolne nie są tu poprawiane: sprawdź je i popraw na ekranie pliku przed zapisem do " +
                "sterownika.",
            style = MaterialTheme.typography.bodySmall,
            color = WarnAmber,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** "All codeblocks" (index 0) or "Codeblock " + the same label the map names use. */
private fun toolsBlockLabel(state: AppState, blocks: List<Int>, index: Int): String =
    if (index <= 0) "Wszystkie bloki kodu"
    else "Blok kodu " + TuningCodeBlock.describe(blocks[index - 1], state.session?.parse?.codeBlocks)

// -------------------------------------------------------------------------------------------------- VIN decoder

/** frmDecodeVIN: the 17-character VIN and what it says about the car. */
@Composable
private fun ToolsVinCard() {
    SectionCard("Dekoder VIN") {
        var vin by remember { mutableStateOf("") }
        OutlinedTextField(
            value = vin,
            onValueChange = { vin = it.trim().take(17) },
            singleLine = true,
            label = { Text("VIN (17 znaków)", style = MaterialTheme.typography.bodySmall) },
            textStyle = NumberStyle,
            modifier = Modifier.fillMaxWidth(),
        )
        if (vin.length != 17) {
            Text(
                "VIN ma 17 znaków, na przykład WVWZZZ1KZ4B002803.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            return@SectionCard
        }
        val info = remember(vin) { VINDecoder().decodeVINNumber(vin) }
        // Etykiety po polsku, wartości dokładnie takie, jakie zwraca rdzeń.
        Column(Modifier.padding(top = 8.dp)) {
            KeyValue("Koncern", info.Concern.ifBlank { "-" }, mono = false)
            KeyValue("Marka", info.Make.ifBlank { "-" }, mono = false)
            KeyValue("Model", info.Model.ifBlank { "-" }, mono = false)
            KeyValue("Platforma", info.Platform.ifBlank { "-" }, mono = false)
            KeyValue("Rok modelowy", if (info.Makeyear == 0) "-" else info.Makeyear.toString())
            KeyValue("Fabryka", info.PlantInfo.ifBlank { "-" }, mono = false)
            KeyValue("Typ silnika", info.EngineType.ifBlank { "-" }, mono = false)
        }
    }
}

// ------------------------------------------------------------------------------------------------- hidden maps

/** The Edit dialog of HiddenMaps: the hidden names plus the open file's maps, with a search box. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolsHiddenMapsCard(state: AppState) {
    SectionCard("Ukryte mapy") {
        var filter by remember { mutableStateOf("") }
        val all = remember(state.revision, state.hiddenMaps.size) {
            HiddenMaps.editCandidates(state.hiddenMaps, state.session?.parse?.symbols)
        }
        // Zaznaczenia, które użytkownik właśnie edytuje; „Zastosuj" zapisuje je z powrotem (przycisk OK z wersji
        // na Windows). Klucz to Unit, a nie `all`: lista kandydatów zmienia się po każdym zastosowaniu, a
        // kluczowanie na niej kasowałoby zaznaczenia w trakcie edycji. Przycisk „Przywróć" wczytuje stan zapisany.
        val ticked = remember { mutableStateListOf<String>().apply { addAll(state.hiddenMaps) } }
        val shown = HiddenMaps.filterCandidates(all, filter)

        Text(
            "Ukryte mapy pozostają wczytane — narzędzia i przyciski tuningu nadal z nich korzystają; są tylko " +
                "pomijane na liście map. Nazwa bez członu „[codeblock …]” ukrywa mapę w każdym bloku kodu " +
                "i w każdym pliku.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            label = { Text("Filtr", style = MaterialTheme.typography.bodySmall) },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        KeyValue("Ukrytych nazw", "${ticked.size} / ${all.size}")
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline),
        )
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            for (name in shown.take(ToolsHiddenRowLimit)) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (ticked.contains(name)) ticked.remove(name) else ticked.add(name) }
                        .heightIn(min = 40.dp)
                        .padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = ticked.contains(name),
                        onCheckedChange = { if (it) { if (!ticked.contains(name)) ticked.add(name) } else ticked.remove(name) },
                    )
                    // Nazwa mapy z parsera — zostaje bez tłumaczenia.
                    Text(name, style = TechStyle, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (shown.size > ToolsHiddenRowLimit)
                Text(
                    "… jeszcze ${shown.size - ToolsHiddenRowLimit}, zawęź filtr",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            if (shown.isEmpty()) {
                Text("Żadna nazwa nie pasuje do filtra.", style = MaterialTheme.typography.bodySmall)
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    val result = HiddenMaps.applyEdit(state.hiddenMaps, ticked)
                    if (result == null) state.toast = "Ukryte mapy bez zmian."
                    else { state.setHidden(result); state.toast = "Ukrytych map na liście: ${result.size}." }
                },
                modifier = Modifier.heightIn(min = 40.dp),
            ) { Text("Zastosuj", style = MaterialTheme.typography.labelLarge) }
            OutlinedButton(
                onClick = { ticked.clear(); ticked.addAll(state.hiddenMaps) },
                modifier = Modifier.heightIn(min = 40.dp),
            ) { Text("Przywróć", style = MaterialTheme.typography.labelLarge) }
            OutlinedButton(
                onClick = { ticked.clear() },
                modifier = Modifier.heightIn(min = 40.dp),
            ) { Text("Odznacz wszystkie", style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** Rows drawn at once; the C# checklist had no limit, a phone needs one. */
private const val ToolsHiddenRowLimit = 200
