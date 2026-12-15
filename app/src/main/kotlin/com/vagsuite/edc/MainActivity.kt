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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import com.vagsuite.edc.ui.EcuScreen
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
            state.toast = "Save failed - the app restarted while the file picker was open. Tap Save as... again; " +
                "the file that was just created is empty."
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        val payload = state.pendingSave
        state.pendingSave = null
        if (uri != null && payload != null) {
            state.writeTo(uri, payload.first, payload.second)
        } else if (uri != null) {
            state.toast = "Save failed - the app restarted while the file picker was open. The file that was " +
                "just created is empty; the recording is still in memory, tap Save CSV again."
        }
    }

    fun saveCsv(bytes: ByteArray, suggestedName: String) {
        state.pendingSave = bytes to "the log"
        csvLauncher.launch(suggestedName)
    }

    fun saveAs(bytes: ByteArray, suggestedName: String, what: String) {
        state.pendingSave = bytes to what
        saveLauncher.launch(suggestedName)
    }

    // A VCDS log is text, not an ECU image, so it gets its own picker and goes to the log viewer's inbox.
    val logLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            state.runJob("Reading the log…") {
                val name = displayNameOf(context, uri)
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                if (text == null) {
                    state.toast = "Could not read the log."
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
            state.toast = "A job is running — stop it first."
        } else if (!state.back()) {
            // nothing to go back to: leave the app
            (context as? ComponentActivity)?.finish()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { BottomBar(state) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state.screen) {
                is Screen.Files -> FileScreen(
                    state = state,
                    onOpen = { openLauncher.launch(arrayOf("*/*")) },
                    onSaveAs = { bytes, name -> saveAs(bytes, name, "the image") },
                )
                is Screen.MapList -> MapListScreen(state)
                is Screen.MapEditor -> MapEditorScreen(state, s.symbolName, s.address)
                is Screen.Live -> LiveScreen(state, onSaveCsv = { bytes, name -> saveCsv(bytes, name) })
                is Screen.Ecu -> EcuScreen(state, onSaveDump = { bytes, name -> saveAs(bytes, name, "the ECU dump") })
                is Screen.LogViewer -> LogViewerScreen(state, onPick = { logLauncher.launch(arrayOf("*/*")) })
                is Screen.Tools -> ToolsScreen(state, onSaveAs = { bytes, name -> saveAs(bytes, name, "the file") })
                is Screen.Hex -> {
                    val session = state.session
                    if (session == null) {
                        Text("No file open.", Modifier.padding(16.dp))
                    } else {
                        HexScreen(
                            image = session.image,
                            revision = state.revision,
                            initialAddress = s.address,
                            onBack = { state.back() },
                            onPoke = { address, value ->
                                state.mutate("Edit byte at 0x%05X".format(address)) { it[address] = value.toByte() }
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

@Composable
private fun BottomBar(state: AppState) {
    val hasFile = state.session != null
    // While a read/write or a parse is running, switching screens would cancel the pump that carries the
    // worker's questions to the dialogs (see EcuScreen), so the tabs are locked until it finishes.
    val idle = state.busy == null
    NavigationBar {
        NavigationBarItem(
            selected = state.screen is Screen.Files,
            enabled = idle,
            onClick = { state.goRoot(Screen.Files) },
            icon = { Text("📁", fontSize = 18.sp) },
            label = { Text("File") },
        )
        NavigationBarItem(
            selected = state.screen is Screen.MapList || state.screen is Screen.MapEditor,
            enabled = hasFile && idle,
            onClick = { state.goRoot(Screen.MapList) },
            icon = { Text("▦", fontSize = 18.sp) },
            label = { Text("Maps") },
        )
        NavigationBarItem(
            selected = state.screen is Screen.Live,
            enabled = idle,
            onClick = { state.goRoot(Screen.Live) },
            icon = { Text("📈", fontSize = 18.sp) },
            label = { Text("Live") },
        )
        NavigationBarItem(
            selected = state.screen is Screen.Ecu,
            enabled = idle,
            onClick = { state.goRoot(Screen.Ecu) },
            icon = { Text("⇄", fontSize = 18.sp) },
            label = { Text("ECU") },
        )
        NavigationBarItem(
            selected = state.screen is Screen.Tools || state.screen is Screen.Hex || state.screen is Screen.LogViewer,
            enabled = idle,
            onClick = { state.goRoot(Screen.Tools) },
            icon = { Text("🛠", fontSize = 18.sp) },
            label = { Text("Tools") },
        )
    }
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
            kotlinx.coroutines.delay(if (LiveBus.isRunningRaw) 100L else 400L)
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
