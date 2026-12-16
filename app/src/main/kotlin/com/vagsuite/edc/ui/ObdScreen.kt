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
import com.vagsuite.edc.ObdBus
import com.vagsuite.edc.ObdRunner
import com.vagsuite.edc.Screen
import vagsuite.obd.ObdDtc

/**
 * Generyczne OBD-II przez interfejs typu ELM327.
 *
 * Ekran jest osobny od reszty rozmyślnie: to inny zakres i inny system numeracji kodów. Kody OBD-II (P0101) to
 * nie są pięciocyfrowe kody VAG-a (00561) z ekranu „Pamięć błędów” — mieszanie ich w jednej liście sugerowałoby,
 * że to ta sama informacja, a nie jest.
 *
 * Za to OBD-II działa na każdym aucie z gniazdem OBD-II, niezależnie od marki i rocznika, a ta sama warstwa
 * komunikacji jest podstawą pod nowsze protokoły grupy VAG.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObdScreen(state: AppState, onImportLabels: () -> Unit = {}) {
    val context = LocalContext.current
    val running = ObdBus.running
    var showAll by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("OBD-II", "Dane i kody usterek zgodne z normą, dowolna marka") {
            if (running) StatusPill("połączono", Live) else StatusPill("rozłączono", Muted)
        }

        InterfaceCard(state, busy = running)

        if (!state.interfaceKind.interpreter) {
            SectionCard("Ten ekran wymaga interfejsu OBD-II", accent = WarnAmber) {
                Text(
                    "Wybrany jest ${state.interfaceKind.label}. Tryb OBD-II potrzebuje adaptera ELM327 — " +
                        "po USB, Bluetoothie, Bluetoothie LE albo Wi-Fi.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        SectionCard("Połączenie") {
            Text(
                ObdBus.status.ifEmpty { "Zapłon włączony, adapter wpięty w gniazdo." },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (ObdBus.protocol.isNotBlank()) KeyValue("Protokół", ObdBus.protocol)
            ObdBus.vin?.let { KeyValue("VIN", it) }
            FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!running) {
                    Button(
                        enabled = state.interfaceKind.interpreter && state.busy == null,
                        onClick = {
                            val problem = ObdRunner.start(state, context)
                            if (problem != null) { state.logLine(problem, error = true); state.toast = problem }
                        },
                    ) { Text("Połącz", style = MaterialTheme.typography.labelLarge) }
                } else {
                    Button(onClick = { ObdRunner.stop(state) }) {
                        Text("Rozłącz", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(onClick = { ObdRunner.readDtcs() }) {
                        Text("Odczytaj kody", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(onClick = { ObdRunner.readVin() }) {
                        Text("Odczytaj VIN", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        if (running || ObdBus.values.isNotEmpty()) {
            SectionCard(
                "Dane na żywo",
                trailing = {
                    if (ObdBus.supported.isNotEmpty()) {
                        StatusPill(ObdBus.supported.size.toString() + " parametrów", MaterialTheme.colorScheme.primary)
                    }
                },
            ) {
                val values = ObdBus.values
                if (values.isEmpty()) {
                    Text(
                        "Czekam na pierwsze odczyty…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    for (v in values) {
                        if (v.value != null) {
                            Readout(v.name, formatValue(v.value), v.unit)
                        } else if (showAll) {
                            KeyValue(v.name, v.error ?: "brak", valueColor = Muted)
                        }
                    }
                    val missing = values.count { it.value == null }
                    if (missing > 0) {
                        OutlinedButton(onClick = { showAll = !showAll }, modifier = Modifier.padding(top = 8.dp)) {
                            Text(
                                if (showAll) "Ukryj nieodczytane ($missing)" else "Pokaż nieodczytane ($missing)",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                Text(
                    "To są wielkości z normy OBD-II, wspólne dla wszystkich marek. Firmowych bloków VAG-a — " +
                        "dawki, ciśnienia w szynie, korekt wtryskiwaczy — nie ma tu dlatego, że nie ma ich w " +
                        "normie; te chodzą po KW1281 i wymagają kabla KKL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        if (ObdBus.dtcs.isNotEmpty() || running) {
            SectionCard(
                "Kody usterek",
                trailing = {
                    if (ObdBus.dtcs.isNotEmpty()) StatusPill(ObdBus.dtcs.size.toString(), FailRed)
                },
            ) {
                val dtcs = ObdBus.dtcs
                if (dtcs.isEmpty()) {
                    Text(
                        "Brak odczytanych kodów. Naciśnij „Odczytaj kody”.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    for (d in dtcs) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.code, style = NumberStyle)
                                DtcDescription(state, d.code, obd = true)
                            }
                            StatusPill(
                                when (d.kind) {
                                    ObdDtc.Kind.Stored -> "zapisany"
                                    ObdDtc.Kind.Pending -> "oczekujący"
                                    ObdDtc.Kind.Permanent -> "trwały"
                                },
                                when (d.kind) {
                                    ObdDtc.Kind.Stored -> FailRed
                                    ObdDtc.Kind.Pending -> WarnAmber
                                    ObdDtc.Kind.Permanent -> Muted
                                },
                            )
                        }
                    }
                    Text(
                        "„Oczekujący” to usterka wykryta raz, jeszcze niepotwierdzona. „Trwały” sterownik kasuje " +
                            "wyłącznie sam, po serii przejazdów bez usterki — czyszczenie kodów go nie usuwa.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (running) {
                    DangerButton("Skasuj kody i zgaś kontrolkę", enabled = true) { ObdRunner.clearDtcs() }
                    Text(
                        "Kasowanie usuwa też gotowość testów pokładowych, przez co auto przez jakiś czas nie " +
                            "przejdzie badania emisji. Kod, którego przyczyna została, wróci.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WarnAmber,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    "Kody OBD-II (P0101) to inny system numeracji niż pięciocyfrowe kody VAG-a (00561) z ekranu " +
                        "„Pamięć błędów”. Opisów słownych aplikacja nie dopisuje — tak samo jak tam.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        DtcLabelsCard(state, onImportLabels)

        OutlinedButton(onClick = { state.go(Screen.Live) }, modifier = Modifier.padding(top = 4.dp)) {
            Text("Funkcje VAG-a (kabel KKL)", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Liczby bez nadmiaru miejsc po przecinku: obroty w całości, temperatury z jednym miejscem. */
private fun formatValue(v: Double): String =
    if (v == Math.floor(v) && Math.abs(v) < 1e9) String.format(java.util.Locale.ROOT, "%.0f", v)
    else String.format(java.util.Locale.ROOT, "%.1f", v)
