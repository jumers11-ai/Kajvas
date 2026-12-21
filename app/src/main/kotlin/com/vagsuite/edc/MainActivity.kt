package com.vagsuite.edc

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vagsuite.edc.ui.Edc16Screen
import com.vagsuite.edc.ui.EcuScreen
import com.vagsuite.edc.ui.AdaptationScreen
import com.vagsuite.edc.ui.OutputTestScreen
import com.vagsuite.edc.ui.ObdScreen
import com.vagsuite.edc.ui.RamProbeScreen
import com.vagsuite.edc.ui.FaultsScreen
import com.vagsuite.edc.ui.FileScreen
import com.vagsuite.edc.ui.HexScreen
import com.vagsuite.edc.ui.LiveScreen
import com.vagsuite.edc.ui.LogViewerInbox
import com.vagsuite.edc.ui.LogViewerScreen
import com.vagsuite.edc.ui.MapEditorScreen
import com.vagsuite.edc.ui.MapListScreen
import com.vagsuite.edc.ui.ToolsScreen
import com.vagsuite.edc.ui.VagTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VagTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    App()
                }
            }
        }
    }
}

@Composable
private fun App(state: AppState = viewModel()) {
    val snackbar = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            state.openFile(uri, displayNameOf(context, uri))
        }
    }

    // "Save as" for the working image and for an ECU dump. The bytes wait in the ViewModel, not here: the picker
    // is another activity and this one can be recreated behind it (see AppState.pendingSave).
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val payload = state.pendingSave
        state.pendingSave = null
        if (uri != null && payload != null) {
            state.writeTo(uri, payload.first, payload.second)
        } else if (uri != null) {
            // The picker created the file but the bytes are gone: say so, or the user keeps an empty .bin and
            // believes it is their backup.
            state.toast = "Zapis się nie udał — aplikacja uruchomiła się ponownie, gdy okno wyboru pliku było " +
                "otwarte. Utworzony przed chwilą plik jest pusty; naciśnij „Zapisz jako…” jeszcze raz."
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        val payload = state.pendingSave
        state.pendingSave = null
        if (uri != null && payload != null) {
            state.writeTo(uri, payload.first, payload.second)
        } else if (uri != null) {
            state.toast = "Zapis się nie udał — aplikacja uruchomiła się ponownie, gdy okno wyboru pliku było " +
                "otwarte. Utworzony przed chwilą plik jest pusty; nagranie nadal jest w pamięci, naciśnij " +
                "„Zapisz CSV” jeszcze raz."
        }
    }

    fun saveCsv(bytes: ByteArray, suggestedName: String) {
        state.pendingSave = bytes to "log"
        csvLauncher.launch(suggestedName)
    }

    fun saveAs(bytes: ByteArray, suggestedName: String, what: String) {
        state.pendingSave = bytes to what
        saveLauncher.launch(suggestedName)
    }

    // A VCDS log is text, not an ECU image, so it gets its own picker and goes to the log viewer's inbox.
    // Plik z opisami kodów usterek. Aplikacja nie zawiera bazy opisów dla kodów spoza normy, więc dostarcza ją
    // użytkownik — plik zostaje zapisany i wczytuje się przy każdym starcie.
    // Definicje map EDC16. Adresy map zależą od wersji oprogramowania sterownika, więc dostarcza je użytkownik;
    // aplikacja nie ma i nie udaje, że ma, wbudowanej listy adresów dla EDC16.
    val mapDefsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            state.runJob("Wczytywanie definicji map\u2026") {
                val name = displayNameOf(context, uri)
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                if (text == null) {
                    state.toast = "Nie uda\u0142o si\u0119 odczyta\u0107 pliku z definicjami."
                } else {
                    state.importMapDefinitions(text, name)
                }
            }
        }
    }

    val labelsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            state.runJob("Wczytywanie opisów kodów…") {
                val name = displayNameOf(context, uri)
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                if (text == null) {
                    state.toast = "Nie udało się odczytać pliku z opisami."
                } else {
                    val n = state.importDtcLabels(text, name)
                    state.toast =
                        if (n == 0) "W tym pliku nie znalazłem żadnej linii z kodem i opisem."
                        else "Wczytano $n opisów kodów z pliku $name."
                }
            }
        }
    }

    // Opisy zapisane wcześniej muszą być na miejscu, zanim pokaże się pierwszy kod.
    androidx.compose.runtime.LaunchedEffect(Unit) { state.loadDtcLabels() }

    val logLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            state.runJob("Wczytywanie logu…") {
                val name = displayNameOf(context, uri)
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                if (text == null) {
                    state.toast = "Nie udało się odczytać logu."
                } else {
                    LogViewerInbox.deliver(text, name)
                    state.goRoot(Screen.LogViewer)
                }
            }
        }
    }

    LaunchedEffect(state.toast) {
        val t = state.toast
        if (t != null) {
            snackbar.showSnackbar(t)
            state.toast = null
        }
    }

    // One pump for the whole app: it copies what the K-line reader thread posted into Compose state on the main
    // thread, which is what lets both the live screen and an open map editor follow the same run.
    LiveBusPump(state)

    BackHandler(enabled = true) {
        if (state.busy != null) {
            state.toast = "Zadanie w toku — najpierw je zatrzymaj."
        } else if (!state.back()) {
            // nothing to go back to: leave the app
            (context as? ComponentActivity)?.finish()
        }
    }

    Scaffold(
        topBar = { if (state.simulation) SimulationBanner() },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { BottomBar(state) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state.screen) {
                is Screen.Files -> FileScreen(
                    state = state,
                    onOpen = { openLauncher.launch(arrayOf("*/*")) },
                    onSaveAs = { bytes, name -> saveAs(bytes, name, "wsad") },
                )
                is Screen.MapList -> MapListScreen(state)
                is Screen.MapEditor -> MapEditorScreen(state, s.symbolName, s.address)
                is Screen.Live -> LiveScreen(state, onSaveCsv = { bytes, name -> saveCsv(bytes, name) })
                is Screen.Ecu -> EcuScreen(state, onSaveDump = { bytes, name -> saveAs(bytes, name, "odczyt ze sterownika") })
                is Screen.LogViewer -> LogViewerScreen(state, onPick = { logLauncher.launch(arrayOf("*/*")) })
                is Screen.Faults -> FaultsScreen(state, onImportLabels = { labelsLauncher.launch(arrayOf("*/*")) })
                is Screen.Adaptation -> AdaptationScreen(state)
                is Screen.Obd -> ObdScreen(state, onImportLabels = { labelsLauncher.launch(arrayOf("*/*")) })
                is Screen.RamProbe -> RamProbeScreen(state)
                is Screen.OutputTest -> OutputTestScreen(state)
                is Screen.Edc16 -> Edc16Screen(state, onImportDefs = { mapDefsLauncher.launch(arrayOf("*/*")) })
                is Screen.Tools -> ToolsScreen(state)
                is Screen.Hex -> {
                    val session = state.session
                    if (session == null) {
                        Text("Nie otwarto żadnego wsadu.", Modifier.padding(16.dp))
                    } else {
                        HexScreen(
                            image = session.image,
                            revision = state.revision,
                            initialAddress = s.address,
                            onBack = { state.back() },
                            onPoke = { address, value ->
                                state.mutate("Zmiana bajtu pod 0x%05X".format(address)) { it[address] = value.toByte() }
                            },
                        )
                    }
                }
            }

            val busy = state.busy
            if (busy != null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(42.dp))
                        Text(busy, color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            }
        }
    }
}

/** Pasek widoczny na każdym ekranie, żeby nikt nie wziął wymyślonych danych za dane z samochodu. */
@Composable
private fun SimulationBanner() {
    androidx.compose.material3.Surface(color = com.vagsuite.edc.ui.WarnAmber) {
        Text(
            "TRYB SYMULACJI — to nie jest prawdziwy sterownik",
            style = MaterialTheme.typography.labelLarge,
            color = androidx.compose.ui.graphics.Color.Black,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 16.dp),
        )
    }
}

@Composable
private fun BottomBar(state: AppState) {
    val hasFile = state.session != null
    // W trakcie odczytu, zapisu albo parsowania zmiana ekranu zerwałaby pompę, która przenosi pytania wątku
    // roboczego do okien dialogowych (patrz EcuScreen), więc zakładki są wtedy zablokowane.
    val idle = state.busy == null
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        // Ikony rysowane znakiem, nie emoji: mają być jednobarwne i brać kolor z motywu, a nie wnosić własnej
        // kolorystyki na grafitowy panel.
        NavTab(state, Screen.Files, "▤", "Wsad", enabled = idle,
            selected = state.screen is Screen.Files)
        NavTab(state, Screen.MapList, "▦", "Mapy", enabled = hasFile && idle,
            selected = state.screen is Screen.MapList || state.screen is Screen.MapEditor)
        NavTab(state, Screen.Live, "∿", "Na żywo", enabled = idle,
            selected = state.screen is Screen.Live || state.screen is Screen.Faults ||
                state.screen is Screen.Adaptation || state.screen is Screen.Obd || state.screen is Screen.OutputTest)
        NavTab(state, Screen.Ecu, "⇅", "Sterownik", enabled = idle,
            selected = state.screen is Screen.Ecu)
        NavTab(state, Screen.Tools, "⚙", "Narzędzia", enabled = idle,
            selected = state.screen is Screen.Tools || state.screen is Screen.Hex ||
                state.screen is Screen.LogViewer || state.screen is Screen.RamProbe)
    }
}

@Composable
private fun RowScope.NavTab(
    state: AppState,
    target: Screen,
    glyph: String,
    label: String,
    enabled: Boolean,
    selected: Boolean,
) {
    NavigationBarItem(
        selected = selected,
        enabled = enabled,
        onClick = { state.goRoot(target) },
        icon = { Text(glyph, style = MaterialTheme.typography.titleMedium) },
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = MaterialTheme.colorScheme.primary,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

/**
 * Copies [LiveBus]'s reader-thread fields and the reader's log lines into Compose state while a run is going. Ten times a second is enough
 * for a chart and a map-trace cell, and it keeps the reader thread free of snapshot writes.
 */
@Composable
private fun LiveBusPump(state: AppState) {
    // Keyed on Unit, so it runs for the whole life of the composition: the reader's fields are plain atomics, not
    // snapshot state, so nothing here could recompose to restart a keyed effect when a run begins.
    LaunchedEffect(Unit) {
        while (true) {
            LiveBus.pump()
            state.drainLiveLines()
            // A reader that ended by itself (cable pulled, ignition off, wake-up given up) leaves its object in
            // place: without this the Start button would silently do nothing and the keep-alive service would
            // hold its wake lock with no reachable Stop. postRunning(true) happens before the reader is stored,
            // so this cannot fire during start-up.
            if (!LiveBus.isRunningRaw && state.liveReader != null) state.stopLiveReader()
            // To samo dla sesji adaptacji: gdy jej wątek się skończył, trzeba zwolnić usługę pierwszoplanową i
            // jej wake lock, bo inaczej trzymałyby się bez niczego, co mogłoby je zwolnić.
            AdaptBus.pump()
            if (!AdaptBus.isRunningRaw && state.adaptSession != null) state.stopAdaptation()
            ObdBus.pump()
            kotlinx.coroutines.delay(
                if (LiveBus.isRunningRaw || AdaptBus.isRunningRaw || ObdBus.isRunningRaw) 100L else 400L,
            )
        }
    }
}

private fun displayNameOf(context: android.content.Context, uri: Uri): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) {
                    val n = c.getString(i)
                    if (!n.isNullOrBlank()) return n
                }
            }
        }
    } catch (_: Exception) {
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "image.bin"
}
