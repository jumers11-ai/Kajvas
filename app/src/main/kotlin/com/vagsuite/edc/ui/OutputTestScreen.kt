package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.KeepAliveService
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.moduleLabelPl
import com.vagsuite.edc.usb.UsbConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.kline.OutputTestNames
import vagsuite.kline.OutputTestSession
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Test elementów wykonawczych: sterownik po kolei włącza swoje wyjścia, a Ty patrzysz, czy coś się dzieje.
 *
 * Każdy krok TO PRAWDZIWE WŁĄCZENIE wyjścia — zaworu, przekaźnika, wskaźnika. Dlatego nic nie rusza się samo,
 * przyciski odblokowuje dopiero świadome potwierdzenie, a wyjście z ekranu kończy sesję i wychodzi z trybu testu.
 *
 * Stan sesji żyje tylko tu: sesja trwa, dopóki ekran jest otwarty. Zdarzenia z jej wątku idą kolejką i są
 * przepisywane do stanu Compose na wątku głównym, bo stan Compose nie jest do zapisu z obcego wątku.
 */
@Composable
fun OutputTestScreen(state: AppState) {
    val context = LocalContext.current
    val address = state.moduleAddress
    val label = moduleLabelPl(address)

    var confirmed by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf<OutputTestSession?>(null) }
    var status by remember { mutableStateOf("Nie połączono") }
    var kwpMode by remember { mutableStateOf(false) }
    var shownStep by remember { mutableStateOf(0) }
    var shownCode by remember { mutableStateOf(-1) }
    var shownActive by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val history = remember { mutableStateOf(listOf<String>()) }
    val events = remember { ConcurrentLinkedQueue<() -> Unit>() }

    // Zdarzenia z wątku sesji trafiają do kolejki; tu, na wątku głównym, zmieniają stan.
    LaunchedEffect(Unit) {
        while (true) {
            while (true) { (events.poll() ?: break).invoke() }
            kotlinx.coroutines.delay(100L)
        }
    }

    // Wyjście z ekranu = koniec testu: sesja wychodzi z trybu testu, zanim zamknie łączność.
    DisposableEffect(Unit) {
        onDispose {
            session?.Stop()
            KeepAliveService.stop(context)
        }
    }

    fun note(text: String) { history.value = (history.value + text).takeLast(30) }

    val connected = session != null
    val busyElsewhere = LiveBus.running || state.adaptSession != null || state.liveReader != null

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
        ScreenHeader("Testy wyjść", "Sterownik: $label")

        SectionCard("Zanim zaczniesz", accent = WarnAmber) {
            Text(
                "Każdy krok włącza prawdziwe wyjście sterownika: zawór, przekaźnik, wentylator, wskaźnik. " +
                    "Zapłon włączony, silnik wyłączony, nikt przy elementach wykonawczych i nic, co mogłoby się " +
                    "ruszyć w niepożądanym momencie. Nic nie włącza się samo — tylko po Twoim dotknięciu.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = confirmed, enabled = !connected, onCheckedChange = { confirmed = it })
                Text(
                    "Rozumiem, silnik jest wyłączony",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }

        SectionCard("Połączenie") {
            KeyValue("Stan", status, mono = false)
            state.rawKLineProblem("Testy wyjść")?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = WarnAmber, modifier = Modifier.padding(top = 6.dp))
            }
            if (busyElsewhere) {
                Text(
                    "Trwa odczyt na żywo albo sesja adaptacji — najpierw je zatrzymaj, kabel obsługuje jedną sesję naraz.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = confirmed && !connected && !busyElsewhere && state.busy == null &&
                        state.rawKLineProblem("Testy wyjść") == null,
                    onClick = {
                        problem = null; finished = null; shownStep = 0; shownCode = -1; shownActive = false
                        status = "Łączenie…"
                        val s = OutputTestSession({ UsbConnector.open(context) }, address, state.ecuFamily)
                        s.TraceSink = { text -> state.adaptLines.add("Zrzut K-line:\n$text") }
                        val l = object : OutputTestSession.Listener {
                            override fun Connected(text: String, kwp: Boolean) {
                                events.add {
                                    kwpMode = kwp
                                    status = "Połączono. Żadne wyjście nie jest jeszcze włączone."
                                }
                            }
                            override fun Shown(step: Int, code: Int, active: Boolean) {
                                events.add {
                                    shownStep = step; shownCode = code; shownActive = active
                                    note("#$step ${OutputTestNames.label(code)}" + if (active) " — włączone" else "")
                                }
                            }
                            override fun Activated(step: Int, code: Int) {
                                events.add { shownActive = true; note("#$step ${OutputTestNames.label(code)} — włączone") }
                            }
                            override fun Finished(reason: String) {
                                events.add { finished = reason; note("Koniec: $reason") }
                            }
                            override fun Refused(why: String) {
                                events.add { problem = why; note("Odmowa: $why") }
                            }
                            override fun Closed(why: String?) {
                                events.add {
                                    session = null
                                    status = why ?: "Rozłączono"
                                    if (why != null) problem = why
                                    KeepAliveService.stop(context)
                                }
                            }
                            override fun Log(line: String) { events.add { note(line) } }
                        }
                        session = s
                        state.runJob("Otwieranie kabla…") {
                            val denied = withContext(Dispatchers.IO) {
                                UsbConnector.ensurePermission(context)
                                    ?: KeepAliveService.startAndAwait(context, "Testy wyjść — $label")
                            }
                            if (denied != null) {
                                session = null; status = denied; problem = denied
                                KeepAliveService.stop(context)
                            } else s.Start(l)
                        }
                    },
                ) { Text("Połącz", style = MaterialTheme.typography.labelLarge) }
                OutlinedButton(
                    enabled = connected,
                    onClick = { session?.Stop(); status = "Zamykanie…" },
                ) { Text("Zakończ test", style = MaterialTheme.typography.labelLarge) }
            }
        }

        if (connected) {
            SectionCard(if (shownStep == 0) "Wyjścia" else "Wyjście $shownStep") {
                if (shownStep == 0 && finished == null) {
                    Text(
                        if (kwpMode) "Dotknij „Pokaż pierwsze wyjście”. Sterownik je tylko pokaże, nie włączy."
                        else "Dotknij „Włącz pierwsze wyjście”. To wyjście zadziała od razu.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else if (shownCode >= 0) {
                    Text(OutputTestNames.label(shownCode), style = MaterialTheme.typography.titleMedium)
                    StatusPill(
                        if (shownActive) "WŁĄCZONE" else "pokazane, nie włączone",
                        if (shownActive) WarnAmber else OkGreen,
                        Modifier.padding(top = 6.dp),
                    )
                }
                finished?.let {
                    Text("Koniec testu: $it.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (kwpMode && shownStep > 0 && finished == null) {
                        Button(enabled = !shownActive, onClick = { session?.Activate() }) {
                            Text("Włącz to wyjście", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    OutlinedButton(
                        enabled = finished == null && (!kwpMode || shownStep == 0 || shownActive),
                        onClick = { session?.Next() },
                    ) {
                        Text(
                            when {
                                shownStep == 0 && kwpMode -> "Pokaż pierwsze wyjście"
                                shownStep == 0 -> "Włącz pierwsze wyjście"
                                kwpMode -> "Następne wyjście"
                                else -> "Włącz następne wyjście"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                if (kwpMode && shownStep > 0 && !shownActive && finished == null) {
                    Text(
                        "Ten sterownik liczy naciśnięcia: przejście dalej bez włączenia wyjścia nie jest możliwe " +
                            "bez jego włączenia, więc najpierw „Włącz to wyjście”.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        problem?.let {
            SectionCard("Problem", accent = WarnAmber) { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }

        if (history.value.isNotEmpty()) {
            SectionCard("Przebieg") {
                for (line in history.value) Text(line, style = TechStyle)
            }
        }
    }
}
