package com.vagsuite.edc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AdaptBus
import com.vagsuite.edc.AdaptationRunner
import com.vagsuite.edc.AppState
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.LiveSession
import com.vagsuite.edc.moduleLabelPl
import com.vagsuite.edc.modulePl
import vagsuite.kline.EcuModules

/**
 * Wybór sterownika, do którego podłącza się aplikacja — odpowiednik listy „Wybierz sterownik" w VCDS.
 *
 * Lista jest podpowiedzią, nie granicą: auto odpowiada pod adresami swoich własnych sterowników, a tych bywa
 * mniej albo więcej niż w katalogu, więc adres można też wpisać ręcznie. Numer sterownika jest zapisem
 * szesnastkowym (stąd „46" to bajt 0x46), dokładnie tak, jak go drukuje VAG.
 */
@Composable
fun ModulePickerDialog(
    current: Int,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val typedAddress = EcuModules.parse(typed)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Sterownik", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(
                    "Diagnostyka — bloki pomiarowe i pamięć błędów — działa tak samo w każdym sterowniku. " +
                        "Edycja map oraz odczyt i zapis wsadu dotyczą wyłącznie silnika.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { v -> typed = v.filter { it.isLetterOrDigit() }.take(2) },
                        label = { Text("Inny adres (szesnastkowo)", style = MaterialTheme.typography.bodyMedium) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        textStyle = NumberStyle,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        enabled = typedAddress != null,
                        onClick = { typedAddress?.let { onPick(it) } },
                    ) { Text("Użyj", style = MaterialTheme.typography.labelLarge) }
                }
                if (typed.isNotEmpty() && typedAddress == null) {
                    Text(
                        "To nie jest adres sterownika. Wpisz dwie cyfry szesnastkowe, np. 01, 17, 4C.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WarnAmber,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outline),
                )
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    for (m in EcuModules.All) {
                        val on = m.address == current
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (on) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                .clickable { onPick(m.address) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = on, onClick = { onPick(m.address) })
                            Text(
                                m.code,
                                style = NumberStyle,
                                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(
                                    modulePl(m.address).ifEmpty { m.name },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (m.isEngine) {
                                    Text(
                                        "mapy, wsad i pełna diagnostyka",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    "Nie każde auto ma każdy z tych sterowników. Pod adresem, którego w aucie nie ma, nikt nie " +
                        "odpowie — i dokładnie to aplikacja wtedy pokaże, zamiast udawać, że sterownik istnieje.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij", style = MaterialTheme.typography.labelLarge) } },
    )
}

/**
 * Karta „Sterownik" wspólna dla ekranu danych na żywo i pamięci błędów: który sterownik jest wybrany, przycisk
 * zmiany i — gdy trwa odczyt na żywo — wyjaśnienie, dlaczego zmiana jest teraz zablokowana.
 *
 * Zmiana w trakcie odczytu jest niemożliwa z natury rzeczy: na kablu jest jedna sesja, a sesja jest nawiązana z
 * konkretnym sterownikiem. Zamiast po cichu zrywać połączenie, ekran daje przycisk zatrzymania.
 */
@Composable
fun ModuleCard(state: AppState) {
    var pickerOpen by remember { mutableStateOf(false) }
    // Każda z dwóch sesji wiąże się z konkretnym sterownikiem, więc obie blokują zmianę wyboru.
    val liveRunning = LiveBus.running
    val adaptRunning = AdaptBus.running
    val running = liveRunning || adaptRunning

    SectionCard(
        "Sterownik",
        trailing = {
            if (state.isEngineModule) StatusPill("silnik", MaterialTheme.colorScheme.primary)
            else StatusPill("diagnostyka", Live)
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(moduleLabelPl(state.moduleAddress), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (state.isEngineModule)
                        "Pełne nazwy kanałów, grupa szybka, mapy i wsad."
                    else
                        "Bloki pomiarowe i pamięć błędów. Nazw kanałów nie ma — plik etykiet w aplikacji " +
                            "opisuje wyłącznie silnik.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(enabled = !running, onClick = { pickerOpen = true }) {
                Text("Zmień…", style = MaterialTheme.typography.labelLarge)
            }
        }
        // Wybudzenie: 5-bodowe (EDC15 i starsze) albo szybkie (EDC16 i nowsze). Osobny przełącznik, bo pomyłka
        // daje tylko brak odpowiedzi, a automat zostawiłby użytkownika z komunikatem bez wskazówki.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Switch(
                checked = state.fastInit,
                onCheckedChange = { state.setFastInit(it) },
                enabled = !running,
            )
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    if (state.fastInit) "Nowszy sterownik (EDC16, KWP2000)" else "Starszy sterownik (EDC15, KW1281)",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (state.fastInit)
                        "Wybudzenie szybkie. Włącz dla EDC16 i nowszych — po zimnym starcie bywają głuche na " +
                            "wybudzenie 5-bodowe."
                    else
                        "Wybudzenie 5-bodowe. EDC15 nie znosi szybkiego, więc dla niego zostaw wyłączone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (running) {
            Text(
                if (adaptRunning)
                    "Trwa sesja adaptacji z tym sterownikiem. Sesja na kablu jest nawiązana z jednym " +
                        "sterownikiem, więc najpierw ją zamknij."
                else
                    "Trwa odczyt na żywo z tego sterownika. Sesja na kablu jest nawiązana z jednym " +
                        "sterownikiem, więc najpierw zatrzymaj odczyt.",
                style = MaterialTheme.typography.bodySmall,
                color = WarnAmber,
                modifier = Modifier.padding(top = 8.dp),
            )
            OutlinedButton(
                onClick = { if (adaptRunning) AdaptationRunner.stop(state) else LiveSession.stop(state) },
                modifier = Modifier.padding(top = 6.dp),
            ) {
                Text(
                    if (adaptRunning) "Zamknij sesję adaptacji" else "Zatrzymaj odczyt",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }

    if (pickerOpen) {
        ModulePickerDialog(
            current = state.moduleAddress,
            onDismiss = { pickerOpen = false },
            onPick = { address ->
                state.setModuleAddress(address)
                pickerOpen = false
            },
        )
    }
}
