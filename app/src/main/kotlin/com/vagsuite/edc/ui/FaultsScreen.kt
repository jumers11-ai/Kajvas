package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.LiveSession
import com.vagsuite.edc.Screen
import com.vagsuite.edc.usb.UsbConnector
import com.vagsuite.edc.KeepAliveService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.kline.FaultCodeSession

/**
 * Pamięć błędów sterownika 01 (silnik): odczyt i kasowanie.
 *
 * Kody pokazywane są w notacji, której używa VCDS i kw1281test — numer kodu, typ błędu i „-10" przy błędzie
 * sporadycznym. Opisów słownych nie ma celowo: ich źródłem są pliki etykiet VCDS, których ta aplikacja nie
 * zawiera, a wymyślony opis usterki w aucie byłby gorszy niż jego brak.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaultsScreen(state: AppState) {
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }

    /** Jedna krótka sesja na kablu: odczyt albo kasowanie. */
    fun run(clear: Boolean) {
        if (LiveBus.running) {
            state.toast = "Najpierw zatrzymaj odczyt na żywo — na kablu może być tylko jedna sesja."
            return
        }
        state.runJob(if (clear) "Kasowanie błędów…" else "Odczyt błędów…") {
            // Ta sama kolejność co przy odczycie na żywo: uprawnienie USB (na Androidzie 14+ warunek
            // uruchomienia usługi pierwszoplanowej), potem usługa, i dopiero wtedy kabel.
            val problem = withContext(Dispatchers.IO) {
                val denied = UsbConnector.ensurePermission(context)
                denied ?: KeepAliveService.startAndAwait(context, "Pamięć błędów przez kabel KKL")
            }
            if (problem != null) {
                state.logLine(problem, error = true)
                state.toast = problem
                KeepAliveService.stop(context)
                return@runJob
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    val session = FaultCodeSession({ UsbConnector.open(context) })
                    session.Log = { line -> state.liveLines.add(line) }
                    session.TraceSink = { text -> state.liveLines.add("Zrzut K-line:\n$text") }
                    if (clear) session.Clear() else session.Read()
                }
                state.faults = result
                state.faultsAfterClear = clear
                state.toast = when {
                    result.codes.isEmpty() && clear -> "Skasowano — sterownik nie zgłasza już żadnych błędów."
                    result.codes.isEmpty() -> "Sterownik nie ma zapisanych błędów."
                    clear -> "Po kasowaniu nadal zapisanych: ${result.codes.size}. Te usterki są obecne teraz."
                    else -> "Zapisanych błędów: ${result.codes.size}."
                }
            } finally {
                KeepAliveService.stop(context)
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenHeader(
            "Pamięć błędów",
            "Sterownik 01 — silnik",
            trailing = {
                val f = state.faults
                when {
                    f == null -> StatusPill("nie czytano", MaterialTheme.colorScheme.onSurfaceVariant)
                    f.codes.isEmpty() -> StatusPill("brak błędów", OkGreen)
                    else -> StatusPill("błędów: ${f.codes.size}", FailRed)
                }
            },
        )

        SectionCard("Odczyt") {
            Text(
                "Zapłon włączony, silnik może pracować. Odczyt nie zmienia niczego w sterowniku.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(enabled = !LiveBus.running, onClick = { run(clear = false) }) {
                    Text("Odczytaj błędy", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    enabled = !LiveBus.running && state.faults != null,
                    onClick = { confirmClear = true },
                ) { Text("Skasuj błędy", style = MaterialTheme.typography.labelLarge) }
                OutlinedButton(onClick = { state.goRoot(Screen.Live) }) {
                    Text("Na żywo", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (LiveBus.running) {
                Text(
                    "Trwa odczyt na żywo. Zatrzymaj go, zanim sięgniesz po pamięć błędów — kabel obsługuje " +
                        "tylko jedną sesję naraz.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = { LiveSession.stop(state) },
                    modifier = Modifier.padding(top = 6.dp),
                ) { Text("Zatrzymaj odczyt na żywo", style = MaterialTheme.typography.labelLarge) }
            }
        }

        val f = state.faults
        if (f != null) {
            SectionCard(
                if (state.faultsAfterClear) "Po skasowaniu" else "Zapisane błędy",
                accent = if (f.codes.isEmpty()) OkGreen else FailRed,
            ) {
                if (f.ecu.isNotBlank()) {
                    Text(f.ecu, style = TechStyle, modifier = Modifier.padding(bottom = 8.dp))
                }
                if (f.codes.isEmpty()) {
                    Text(
                        if (state.faultsAfterClear) "Sterownik nie zgłasza już żadnych błędów."
                        else "Sterownik nie ma zapisanych błędów.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OkGreen,
                    )
                } else {
                    if (state.faultsAfterClear) {
                        Text(
                            "Te kody wróciły zaraz po skasowaniu, czyli usterka występuje teraz, a nie jest " +
                                "pamiątką po czymś, co minęło.",
                            style = MaterialTheme.typography.bodySmall,
                            color = WarnAmber,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    for (c in f.codes) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(c.toString(), style = NumberStyle)
                                Text(
                                    "kod %05d, typ błędu %02d".format(c.dtc, c.faultType),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                if (c.intermittent) "sporadyczny" else "trwały",
                                if (c.intermittent) WarnAmber else FailRed,
                            )
                        }
                    }
                    Text(
                        "Numer kodu to pięciocyfrowy kod VAG — po nim znajdziesz opis usterki. Aplikacja nie " +
                            "dopisuje własnych opisów, bo ich źródłem są pliki etykiet VCDS, których tu nie ma, " +
                            "a zgadnięty opis usterki w aucie bywa gorszy niż jego brak.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }

        SectionCard("Dziennik") {
            if (state.log.isEmpty()) {
                Text("Nic jeszcze nie zapisano.", style = MaterialTheme.typography.bodySmall)
            } else {
                for (line in state.log.takeLast(40)) {
                    Text(
                        line.text,
                        style = TechStyle,
                        color = if (line.error) FailRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            OutlinedButton(onClick = { state.clearLog() }, modifier = Modifier.padding(top = 6.dp)) {
                Text("Wyczyść", style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "Skasować pamięć błędów?",
            message = "Kasowanie usuwa zapisane kody razem z warunkami, w jakich wystąpiły — po tym nie da się " +
                "już sprawdzić, co i kiedy się zdarzyło.\n\n" +
                "Usterka, która nadal występuje, zapisze się ponownie od razu po skasowaniu. Jeśli chcesz " +
                "zachować historię, najpierw spisz kody z listy.",
            confirmLabel = "Skasuj",
            destructive = true,
            onConfirm = {
                confirmClear = false
                run(clear = true)
            },
            onDismiss = { confirmClear = false },
        )
    }
}
