package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.KeepAliveService
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.LiveSession
import com.vagsuite.edc.Screen
import com.vagsuite.edc.moduleLabelPl
import com.vagsuite.edc.usb.UsbConnector
import vagsuite.kline.FastGroup
import vagsuite.kline.LiveReader
import vagsuite.kline.MeasuringBlocks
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
    var confirmBasic by remember { mutableStateOf(false) }
    val selectedGroups = remember(state.liveGroups) { parseGroups(state.liveGroups) }
    var devices by remember { mutableStateOf(listOf<String>()) }
    val shown = remember { mutableStateListOf<String>() }
    var windowSeconds by remember { mutableStateOf(30.0) }
    // The recording is kept in memory and offered as a file when it stops: a content Uri cannot be opened from
    // the reader thread without the picker, and a long run should not be lost if the user never picks a folder.
    // It lives in AppState because the reader thread opens it while the UI reads its size.

    LaunchedEffectRefreshDevices(context) { devices = it }

    fun start() {
        if (selectedGroups.isEmpty()) {
            state.toast = "Wybierz najpierw co najmniej jeden blok pomiarowy."
            pickerOpen = true
            return
        }
        shown.clear()
        LiveSession.start(state, context, selectedGroups, "Zapis danych na żywo przez kabel KKL")
    }

    fun stop() {
        // LiveSession.stop dołącza wątek poza głównym i zwalnia usługę pierwszoplanową; wolno je wywołać także
        // wtedy, gdy czytnik już sam się zakończył.
        LiveSession.stop(state)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {

        ScreenHeader(
            "Sterownik " + moduleLabelPl(state.moduleAddress),
            "Dane na żywo z bloków pomiarowych",
        ) {
            when {
                LiveBus.recordingTo != null -> StatusPill("nagrywanie", FailRed)
                LiveBus.running -> StatusPill("na żywo", Live)
                else -> StatusPill("rozłączono", Muted)
            }
        }

        // Pozostałe ekrany diagnostyki: osobno od przycisków odczytu, bo to przejścia, a nie akcje.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NavTile(AppIcon.Fault, "Błędy", Modifier.weight(1f)) { state.goRoot(Screen.Faults) }
            NavTile(AppIcon.Sliders, "Adaptacje", Modifier.weight(1f)) { state.goRoot(Screen.Adaptation) }
            NavTile(AppIcon.Actuator, "Testy wyjść", Modifier.weight(1f)) { state.goRoot(Screen.OutputTest) }
            NavTile(AppIcon.Obd, "OBD-II", Modifier.weight(1f)) { state.goRoot(Screen.Obd) }
        }

        // W trakcie odczytu interfejsu ani sterownika nie da się zmienić, więc te karty ustępują miejsca pomiarom.
        if (!LiveBus.running) LiveSetupCards(state)

        if (state.basicSetting && LiveBus.running) {
            SectionCard("Tryb podstawowy pracuje", accent = FailRed) {
                Text(
                    "Sterownik wykonuje teraz procedurę przypisaną do czytanych grup — w zależności od grupy " +
                        "może zmieniać dawkę, ruszać zaworem EGR albo sterowaniem doładowania. Tryb kończy się " +
                        "w chwili zatrzymania odczytu. Nazw kanałów tu nie ma: plik etykiet opisuje zwykłe bloki " +
                        "pomiarowe, a ta sama grupa w trybie podstawowym może nieść co innego.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FailRed,
                )
            }
        }

        // Cyjan jest tu kolorem danych na żywo, więc cała sekcja połączenia dostaje go jako akcent.
        SectionCard("Połączenie", accent = if (LiveBus.running) Live else MaterialTheme.colorScheme.outline) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusLamp(LiveBus.running, if (LiveBus.running) Live else Muted)
                Text(
                    LiveBus.status,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (LiveBus.running) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Readout("Tempo odczytu", plFmt1(LiveBus.rate), "odczytów/s", Live, Modifier.weight(1f))
                    Readout("Czas pracy", plFmt1(LiveBus.clock), "s", Live, Modifier.weight(1f))
                }
                // Co z czego wynika: tempo dzieli się przez liczbę czytanych grup, bo każda idzie po kolei.
                val groups = selectedGroups.size.coerceAtLeast(1)
                val perValue = if (LiveBus.rate > 0.0) LiveBus.rate / groups else 0.0
                Text(
                    "Każda wartość odświeża się " + plFmt1(perValue) + " raz na sekundę: tempo powyżej dzieli " +
                        "się przez liczbę czytanych grup (teraz $groups). Jedna grupa = najpłynniej.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (perValue < 2.0) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                val latency = com.vagsuite.edc.usb.UsbSerialTransport.LatencyState
                if (latency.isNotBlank()) {
                    KeyValue("Licznik opóźnienia przejściówki", latency)
                    if (!latency.startsWith("1 ms")) {
                        Hint(
                            "Przy niewłaściwym liczniku każda z 21 operacji odczytu na grupę kosztuje 16 ms " +
                                "zamiast 1 ms — to różnica między około 60 a 380 ms na grupę. Kabel z układem " +
                                "FTDI pozwala to ustawić; pozostałe nie.",
                        )
                    }
                }
            }
            if (devices.isEmpty() && !state.simulation) {
                Text(
                    "Nie znaleziono przejściówki USB-szeregowej. Podłącz kabel KKL do telefonu przez " +
                        "przejściówkę USB-OTG; przy pierwszym podłączeniu Android poprosi o uprawnienie.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                // Nazwy urządzeń pochodzą ze sterownika USB — zostają takie, jakie zwraca system.
                for (d in devices) Text(d, style = TechStyle, modifier = Modifier.padding(top = 4.dp))
            }

            if (LiveBus.ecuIdent.isNotBlank()) {
                // Identyfikacja sterownika: numer części i numer oprogramowania prosto ze sterownika, bez tłumaczenia.
                Text(
                    LiveBus.ecuIdent,
                    style = TechStyle,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        SectionCard("Bloki pomiarowe") {
            // Które bloki są czytane i przycisk wyboru: odpowiednik wpisania numeru grupy w VCDS.
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Kolejność odczytu", style = MaterialTheme.typography.labelMedium)
                    Text(
                        if (selectedGroups.isEmpty()) "nie wybrano jeszcze żadnego"
                        else selectedGroups.joinToString(", ") { String.format(Locale.ROOT, "%03d", it) },
                        style = if (selectedGroups.isEmpty()) MaterialTheme.typography.bodySmall else NumberStyle,
                        color = if (selectedGroups.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Live,
                    )
                }
                SoftButton(enabled = !LiveBus.running, onClick = { pickerOpen = true }) {
                    Text("Wybierz…", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (state.isEngineModule) {
                // Grupa szybka to blok RAM-u sterownika silnika z łatką — w innym sterowniku nie ma czego
                // dekodować, więc przełącznik w ogóle się tam nie pokazuje.
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = state.useFastGroup,
                        onCheckedChange = { state.setUseFastGroup(it) },
                        enabled = !LiveBus.running,
                    )
                    Text(
                        "Dekoduj grupę szybką (96) listą zmiennych z łatki",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            } else {
                Hint(
                    "Numery grup w tym sterowniku znaczą co innego niż w silniku, a nazw jego kanałów " +
                        "aplikacja nie zna. Wartości i jednostki są prawidłowe — przychodzą ze sterownika. " +
                        "Grupa, której sterownik nie zna, zostanie odrzucona i trafi do logu, więc listę " +
                        "można bezpiecznie sprawdzać po kolei.",
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            // Tryb podstawowy (blok 28). Nie jest to inny sposób patrzenia na te same liczby — sterownik
            // wykonuje w nim procedurę przypisaną do grupy, więc włączenie idzie przez potwierdzenie.
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = state.basicSetting,
                    onCheckedChange = { on -> if (on) confirmBasic = true else state.setBasicSetting(false) },
                    enabled = !LiveBus.running,
                )
                Text(
                    "Tryb podstawowy (blok 28) — sterownik wykonuje procedurę grupy",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.basicSetting) WarnAmber else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!LiveBus.running) {
                    PrimaryButton(onClick = { start() }) { Text("Start", style = MaterialTheme.typography.labelLarge) }
                } else {
                    PrimaryButton(onClick = { stop() }) { Text("Stop", style = MaterialTheme.typography.labelLarge) }
                }
                SoftButton(
                    enabled = LiveBus.running && LiveBus.recordingTo == null,
                    onClick = {
                        val name = "live-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".csv"
                        state.liveReader?.StartRecording(name)
                    },
                ) { Text("Nagrywaj", style = MaterialTheme.typography.labelLarge) }
                SoftButton(
                    enabled = LiveBus.recordingTo != null,
                    onClick = { state.liveReader?.StopRecording() },
                ) { Text("Zakończ nagrywanie", style = MaterialTheme.typography.labelLarge) }
                SoftButton(
                    enabled = LiveBus.running,
                    onClick = { state.liveReader?.AddMarker("znacznik") },
                ) { Text("Znacznik", style = MaterialTheme.typography.labelLarge) }
                SoftButton(onClick = { state.go(Screen.MapList) }, enabled = state.session != null) {
                    Text("Mapy", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        val rec = state.liveRecording
        if (rec != null && LiveBus.recordingTo == null && rec.size() > 0) {
            SectionCard("Nagranie", accent = OkGreen) {
                Text(
                    "Nagrano " + LiveBus.recordedRows + " wierszy (" + (rec.size() / 1024) + " KB), czeka na zapis.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = OkGreen,
                )
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(onClick = {
                        val name = "VCDS-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".csv"
                        onSaveCsv(rec.toByteArray(), name)
                    }) { Text("Zapisz CSV…", style = MaterialTheme.typography.labelLarge) }
                    SoftButton(onClick = {
                        // Hand the recording to the log viewer rather than publishing it here: the viewer is
                        // the single place that publishes to LogTrace, and from there it lands on any map
                        // whose axes match the log's channels.
                        val name = "live-" + SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
                        LogViewerInbox.deliver(String(rec.toByteArray(), Charsets.UTF_8), name)
                        state.goRoot(Screen.LogViewer)
                    }) { Text("Pokaż na mapie", style = MaterialTheme.typography.labelLarge) }
                    SoftButton(onClick = { state.liveRecording = null }) {
                        Text("Odrzuć", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // ---------------- the chart
        val names = remember(gen) { LiveBus.channelNames() }
        LaunchedEffect(names) {
            // Start with the first four channels, as a phone screen cannot hold more legibly. In an effect, not in
            // the composition body: writing state while composing forces an extra pass.
            if (shown.isEmpty() && names.isNotEmpty()) shown.addAll(names.take(4))
        }
        if (names.isNotEmpty()) {
            val gauges = names.filter { shown.contains(it) }.take(4)
            if (gauges.isNotEmpty()) {
                SectionCard("Wskaźniki", accent = Live) {
                    for (pair in gauges.chunked(2)) {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (n in pair) {
                                val latest = LiveBus.latest(n)
                                val range = LiveBus.rangeOf(n)
                                val span = if (range == null) 0.0 else range.second - range.first
                                val at = if (range == null || span < 1e-9 || latest.first.isNaN()) 0.0
                                else (latest.first - range.first) / span
                                GaugeTile(
                                    name = n,
                                    value = if (latest.first.isNaN()) "-" else plShort(latest.first),
                                    unit = latest.second,
                                    fraction = at.toFloat(),
                                    min = if (range == null) "" else plShort(range.first),
                                    max = if (range == null) "" else plShort(range.second),
                                    color = chartColor(names.indexOf(n)),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text(
                        "Łuk pokazuje zakres widziany od startu odczytu, nie zakres fabryczny.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard("Wykres", accent = Live) {
                val series = remember(gen, shown.size, windowSeconds) {
                    names.filter { shown.contains(it) }.mapIndexedNotNull { _, n ->
                        val snap = LiveBus.samplesOf(n) ?: return@mapIndexedNotNull null
                        ChartSeries(n, snap.unit, chartColor(names.indexOf(n)), snap.time, snap.value)
                    }
                }
                if (series.isEmpty()) {
                    Text("Zaznacz kanał na liście poniżej.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LineChart(series, windowSeconds = windowSeconds)
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (w in listOf(10.0, 30.0, 60.0, 0.0)) {
                        FilterChip(
                            selected = windowSeconds == w,
                            onClick = { windowSeconds = w },
                            label = {
                                Text(
                                    if (w == 0.0) "całość" else "${w.toInt()} s",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                        )
                    }
                }
            }

            SectionCard("Parametry (${names.size})", accent = Live) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Zaznacz, co rysuje wykres. Do CSV trafia każdy kanał czytanych bloków.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { shown.clear(); shown.addAll(names) }) {
                        Text("Wszystkie", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = { shown.clear() }) {
                        Text("Żadne", style = MaterialTheme.typography.labelMedium)
                    }
                }
                for (n in names) {
                    val latest = LiveBus.latest(n)
                    val stats = LiveBus.rangeOf(n)
                    val on = shown.contains(n)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                            .clickable { if (on) shown.remove(n) else shown.add(n) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = on,
                            onCheckedChange = { if (on) shown.remove(n) else shown.add(n) },
                        )
                        // Nazwa kanału zostaje po angielsku: pochodzi z pliku etykiet i służy do porównania
                        // z wersją na Windows. Wartość dużym krojem — to się czyta w aucie, z odległości ręki.
                        Readout(
                            name = n,
                            value = if (latest.first.isNaN()) "-" else plFmt2(latest.first),
                            unit = latest.second,
                            color = if (on) chartColor(names.indexOf(n)) else Live,
                            modifier = Modifier.weight(1f),
                        )
                        if (stats != null) {
                            Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                                Text("min " + plFmt2(stats.first), style = NumberStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("maks " + plFmt2(stats.second), style = NumberStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        if (LiveBus.running) LiveSetupCards(state)

        // ---------------- the log
        SectionCard("Log") {
            if (state.log.isEmpty()) {
                EmptyState("Log jest pusty — tu trafiają komunikaty sterownika i kabla.")
            } else {
                for (line in state.log.takeLast(60)) {
                    Text(
                        line.text,
                        style = TechStyle,
                        color = if (line.error) FailRed else MaterialTheme.colorScheme.onSurface,
                    )
                }
                SoftButton(onClick = { state.clearLog() }, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Wyczyść", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline),
        )
        Text(
            "Do odczytu wartości wystarczy kabel; grupa szybka (96) wymaga łatki szybkiej diagnostyki " +
                "w sterowniku silnika (ekran Wsad). CSV zawiera każdy kanał czytanych bloków, tak jak log " +
                "z VCDS. Nie zostawiaj pracującego silnika bez nadzoru podczas nagrywania.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
        )
        Spacer(Modifier.height(4.dp))
    }

    if (confirmBasic) {
        ConfirmDialog(
            title = "Włączyć tryb podstawowy?",
            message = "W trybie podstawowym sterownik nie tylko podaje wartości — wykonuje procedurę " +
                "przypisaną do czytanej grupy. W silniku bywa to pomiar ilości wtrysku, ruch zaworu EGR albo " +
                "sterowanie doładowaniem; w innych sterownikach odpowiednio co innego. Rób to przy aucie " +
                "stojącym bezpiecznie, z dala od wentylatora i ruchomych części, i tylko dla grupy, o której " +
                "wiesz, co robi. Tryb trwa tak długo, jak trwa odczyt.",
            confirmLabel = "Włącz",
            destructive = true,
            onConfirm = { confirmBasic = false; state.setBasicSetting(true) },
            onDismiss = { confirmBasic = false },
        )
    }

    if (pickerOpen) {
        // Built once per opening: the catalogue depends only on the shipped label file and the fast-group list.
        val catalogue = remember(state.useFastGroup, state.moduleAddress) {
            if (state.isEngineModule)
                MeasuringBlocks.catalogue(
                    LiveReader.LoadLabels(),
                    if (state.useFastGroup) runCatching { FastGroup.Load() }.getOrNull() else null,
                )
            else MeasuringBlocks.generic()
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

/** Czym i z czym się łączymy: interfejs oraz sterownik. */
@Composable
private fun LiveSetupCards(state: AppState) {
    InterfaceCard(state, busy = LiveBus.running)

    if (!state.interfaceKind.rawKLine) {
        SectionCard("Ten ekran wymaga kabla KKL", accent = WarnAmber) {
            Text(
                "Wybrany jest ${state.interfaceKind.label} — interpreter OBD-II. Bloki pomiarowe VAG-a, " +
                    "pamięć błędów sterowników, adaptacje i wsad potrzebują kabla przepuszczającego surowe " +
                    "bajty K-line. Generyczne dane i kody P są na ekranie OBD-II.",
                style = MaterialTheme.typography.bodyMedium,
            )
            SoftButton(
                onClick = { state.goRoot(Screen.Obd) },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Przejdź do OBD-II", style = MaterialTheme.typography.labelLarge) }
        }
    }

    ModuleCard(state)
}

/** Refreshes the adapter list once when the screen appears. */
@Composable
private fun LaunchedEffectRefreshDevices(context: android.content.Context, onResult: (List<String>) -> Unit) {
    LaunchedEffect(Unit) {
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

/* Wartości pokazywane użytkownikowi mają przecinek dziesiętny; w CSV i w adresach zostaje kropka. */
private val PlLocale = Locale("pl")

private fun plFmt1(x: Double): String = if (x.isNaN()) "-" else String.format(PlLocale, "%.1f", x)

private fun plFmt2(x: Double): String = if (x.isNaN()) "-" else String.format(PlLocale, "%.2f", x)

/** Liczba na wskaźnik: im większa, tym mniej miejsc po przecinku, żeby zmieściła się w łuku. */
private fun plShort(x: Double): String {
    val a = kotlin.math.abs(x)
    return String.format(PlLocale, if (a >= 100) "%.0f" else if (a >= 10) "%.1f" else "%.2f", x)
}
