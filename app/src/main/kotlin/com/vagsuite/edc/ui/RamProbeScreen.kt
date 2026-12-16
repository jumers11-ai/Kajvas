package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.LiveSession
import com.vagsuite.edc.Screen
import com.vagsuite.edc.usb.UsbConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.kline.EngineRunningException
import vagsuite.kline.RamProbeResult
import vagsuite.kline.RamProbeSession
import vagsuite.kline.RamScanResult

/**
 * Sprawdzenie, czy sterownik przyjmuje zapis do pamięci — pierwszy krok w stronę strojenia na żywo.
 *
 * Po co osobny ekran: strojenie na żywo wymaga trzech rzeczy naraz — drogi zapisu do pamięci, miejsca w RAM-ie
 * na mapę i łatki w oprogramowaniu, która każe sterownikowi czytać tę mapę z RAM-u zamiast z flasha. Tylko
 * pierwsza z nich da się sprawdzić bez ruszania firmware'u i tylko na konkretnym sterowniku, bo odpowiedzi
 * udziela on sam. Ten ekran o to pyta i nic więcej nie udaje.
 *
 * Czego ten ekran NIE robi: nie zmienia map, nie stroi niczego i nie wie, co oznacza jakikolwiek adres.
 */
@Composable
fun RamProbeScreen(state: AppState) {
    val context = LocalContext.current
    var addressText by remember { mutableStateOf("") }
    var flipBit by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RamProbeResult?>(null) }
    var scan by remember { mutableStateOf<RamScanResult?>(null) }
    var useLogin by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    val login = if (useLogin) {
        val code = state.loginCode.trim().toIntOrNull()
        val shop = state.workshopCode.trim().toIntOrNull()
        if (code != null && shop != null) code to shop else null
    } else null

    val address = addressText.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
        ?.takeIf { it in 0..0xFFFF }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("Próba zapisu do pamięci", "Czy ten sterownik w ogóle pozwala pisać do RAM-u")

        SectionCard("Co to sprawdza", accent = WarnAmber) {
            Text(
                "Strojenie na żywo potrzebuje trzech rzeczy naraz: drogi zapisu do pamięci, wolnego miejsca w " +
                    "RAM-ie na mapę oraz łatki, która każe sterownikowi czytać tę mapę z RAM-u zamiast z flasha. " +
                    "EDC15 czyta mapy z flasha, więc bez łatki sam zapis do RAM-u mapy nie zmieni.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Ten ekran sprawdza wyłącznie pierwszą z nich i tylko na Twoim sterowniku, bo odpowiedzi udziela " +
                    "on sam — potwierdzeniem albo odmową. Nic tu nie stroi map i nic nie zapisuje do flasha.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Aplikacja nie wie, co oznacza jakikolwiek adres — podajesz go Ty, bo to Ty znasz swoje " +
                    "oprogramowanie. W EDC15P RAM to zakres C000–FDFF.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        SectionCard("Adres") {
            OutlinedTextField(
                value = addressText,
                onValueChange = { v -> addressText = v.filter { it.isLetterOrDigit() }.take(6) },
                label = { Text("Adres szesnastkowo, np. C200", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                textStyle = NumberStyle,
                modifier = Modifier.fillMaxWidth(),
            )
            if (addressText.isNotEmpty() && address == null) {
                Text(
                    "To nie jest adres 16-bitowy. Wpisz od jednej do czterech cyfr szesnastkowych.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        SectionCard("Jak sprawdzić") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Switch(checked = flipBit, onCheckedChange = { flipBit = it })
                Text(
                    "Odwróć jeden bit zamiast zapisać tę samą wartość",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Text(
                if (flipBit)
                    "Zapisze wartość z odwróconym najmłodszym bitem, sprawdzi ją odczytem i przywróci poprzednią. " +
                        "Rozstrzyga także to, czy zapis FAKTYCZNIE dochodzi — kosztem jednego zmienionego bajtu " +
                        "na czas jednej wymiany."
                else
                    "Zapisze tę samą wartość, która tam już jest: rozstrzyga, czy sterownik przyjmuje blok " +
                        "zapisu, i nie zmienia niczego nawet na chwilę. Nie rozstrzyga, czy bajty faktycznie " +
                        "trafiają pod adres, bo zapisana wartość jest nieodróżnialna od poprzedniej.",
                style = MaterialTheme.typography.bodySmall,
                color = if (flipBit) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                "Przed próbą aplikacja odczytuje obroty z bloku 001 i przy pracującym silniku odmawia. To nie " +
                    "jest ostrzeżenie do zignorowania, tylko odczyt: zapis w nieznane miejsce pamięci " +
                    "pracującego sterownika może zaburzyć cokolwiek.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (LiveBus.running) {
            SectionCard("Trwa odczyt na żywo", accent = WarnAmber) {
                Text(
                    "Na kablu może być tylko jedna sesja.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = { LiveSession.stop(state) },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("Zatrzymaj odczyt", style = MaterialTheme.typography.labelLarge) }
            }
        }

        SectionCard("Zanim sprawdzisz pojedynczy adres") {
            Text(
                "Odmowa pod jednym adresem nie mowi, czy chroniony jest ten adres, czy sterownik nie obsluguje " +
                    "odczytu pamieci w ogole. Skan sprawdza caly zakres C000\u2013FDFF samym ODCZYTEM, wiec " +
                    "niczego nie zmienia, i te dwie rzeczy rozroznia: zaden adres \u2014 bloku nie ma, " +
                    "czesc adresow \u2014 reszta jest chroniona.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Switch(checked = useLogin, onCheckedChange = { useLogin = it })
                Text(
                    "Zaloguj sie kodem przed dostepem do pamieci",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (useLogin) {
                Text(
                    if (login != null)
                        "Uzyje kodu " + state.loginCode + " i kodu warsztatu " + state.workshopCode +
                            " (zmienisz je na ekranie Adaptacje)."
                    else
                        "Brakuje kodu logowania albo kodu warsztatu \u2014 ustaw je na ekranie Adaptacje.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (login != null) MaterialTheme.colorScheme.onSurfaceVariant else WarnAmber,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            OutlinedButton(
                enabled = !LiveBus.running && state.busy == null && state.interfaceKind.rawKLine &&
                    (!useLogin || login != null),
                onClick = {
                    result = null
                    scan = null
                    problem = null
                    state.runJob("Skanowanie pamieci\u2026") {
                        val outcome = withContext(Dispatchers.IO) {
                            try {
                                val denied = UsbConnector.ensurePermission(context)
                                if (denied != null) return@withContext Result.failure(java.io.IOException(denied))
                                val session = RamProbeSession({ UsbConnector.open(context) }, state.moduleAddress)
                                session.Log = { line -> state.liveLines.add(line) }
                                Result.success(session.Scan(0xC000, 0xFDFF, 32, login))
                            } catch (e: Throwable) {
                                Result.failure(e)
                            }
                        }
                        outcome.fold(
                            onSuccess = { r ->
                                scan = r
                                state.logLine(r.verdict)
                                if (r.readable.isNotEmpty() && addressText.isBlank()) {
                                    addressText = "%04X".format(r.readable.first())
                                }
                            },
                            onFailure = { e ->
                                problem = e.message ?: "Skan nie doszedl do skutku."
                                state.logLine(problem ?: "", error = true)
                            },
                        )
                    }
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Przeskanuj pamiec (tylko odczyt)", style = MaterialTheme.typography.labelLarge) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = address != null && !LiveBus.running && state.busy == null &&
                    state.interfaceKind.rawKLine,
                onClick = {
                    result = null
                    scan = null
                    problem = null
                    val at = address ?: return@Button
                    state.runJob("Próba zapisu do pamięci…") {
                        val outcome = withContext(Dispatchers.IO) {
                            try {
                                val denied = UsbConnector.ensurePermission(context)
                                if (denied != null) return@withContext Result.failure(java.io.IOException(denied))
                                val session = RamProbeSession({ UsbConnector.open(context) }, state.moduleAddress)
                                session.Log = { line -> state.liveLines.add(line) }
                                session.TraceSink = { text -> state.liveLines.add("Zrzut K-line:\n$text") }
                                Result.success(
                                    session.Probe(
                                        at,
                                        if (flipBit) RamProbeSession.Mode.FlipOneBit
                                        else RamProbeSession.Mode.SameValue,
                                        login,
                                    ),
                                )
                            } catch (e: Throwable) {
                                Result.failure(e)
                            }
                        }
                        outcome.fold(
                            onSuccess = { r ->
                                result = r
                                state.logLine(r.verdict)
                            },
                            onFailure = { e ->
                                problem = when (e) {
                                    is EngineRunningException ->
                                        "Silnik pracuje (" + "%.0f".format(e.rpm) + " obr/min). Wyłącz silnik, " +
                                            "zostaw zapłon i spróbuj ponownie — przy pracującym silniku ta próba " +
                                            "nie zostanie wykonana."
                                    else -> e.message ?: "Próba nie doszła do skutku."
                                }
                                state.logLine(problem ?: "", error = true)
                            },
                        )
                    }
                },
            ) { Text("Sprawdź", style = MaterialTheme.typography.labelLarge) }

            OutlinedButton(onClick = { state.go(Screen.Tools) }) {
                Text("Narzędzia", style = MaterialTheme.typography.labelLarge)
            }
        }

        if (!state.interfaceKind.rawKLine) {
            SectionCard("Ta próba wymaga kabla KKL", accent = WarnAmber) {
                Text(
                    "Blok zapisu do pamięci jest funkcją KW1281. Wybrany jest ${state.interfaceKind.label}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        problem?.let { text ->
            SectionCard("Nie wykonano", accent = FailRed) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = FailRed)
            }
        }

        scan?.let { r ->
            SectionCard(
                "Wynik skanu",
                accent = if (r.readable.isEmpty()) WarnAmber else OkGreen,
                trailing = {
                    StatusPill(
                        r.readable.size.toString() + "/" + r.tried,
                        if (r.readable.isEmpty()) WarnAmber else OkGreen,
                    )
                },
            ) {
                Text(r.verdict, style = MaterialTheme.typography.bodyMedium)
                if (r.loginAccepted) KeyValue("Logowanie", "przyjete", valueColor = OkGreen)
                if (r.readable.isNotEmpty()) {
                    KeyValue("Pierwszy czytelny", "%04X".format(r.readable.first()))
                    KeyValue("Ostatni czytelny", "%04X".format(r.readable.last()))
                    Text(
                        r.readable.joinToString(" ") { "%04X".format(it) },
                        style = TechStyle,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text(
                        "Jesli nie probowales jeszcze z logowaniem, wlacz je powyzej i przeskanuj jeszcze raz: " +
                            "czesc sterownikow oddaje pamiec dopiero po zalogowaniu.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (r.ecu.isNotBlank()) Text(r.ecu, style = TechStyle, modifier = Modifier.padding(top = 4.dp))
            }
        }

        result?.let { r ->
            SectionCard(
                "Wynik",
                accent = if (r.accepted) OkGreen else WarnAmber,
                trailing = {
                    if (r.accepted) StatusPill("przyjęty", OkGreen) else StatusPill("odmowa", WarnAmber)
                },
            ) {
                Text(r.verdict, style = MaterialTheme.typography.bodyMedium)
                KeyValue("Adres", "%04X".format(r.address))
                KeyValue("Przed próbą", "%02X".format(r.before))
                if (r.landed != null) {
                    KeyValue("Po zapisie", "%02X".format(r.after), valueColor = if (r.landed == true) OkGreen else WarnAmber)
                    KeyValue("Przywrócone", if (r.restored) "tak" else "NIE", valueColor = if (r.restored) OkGreen else FailRed)
                }
                KeyValue("Obroty przed próbą", "%.0f".format(r.engineRpm))
                if (r.ecu.isNotBlank()) Text(r.ecu, style = TechStyle, modifier = Modifier.padding(top = 4.dp))
                if (!r.restored) {
                    Text(
                        "Poprzedniej wartości NIE udało się przywrócić. Zanotuj adres i wartość sprzed próby, " +
                            "zanim zamkniesz ten ekran.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FailRed,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    if (r.accepted)
                        "Co z tego wynika: droga zapisu istnieje. Do strojenia na żywo brakuje jeszcze łatki, " +
                            "która każe sterownikowi czytać mapę z RAM-u — bez niej zapis niczego w mapie nie zmieni."
                    else
                        "Co z tego wynika: pod tym adresem strojenie na żywo nie przejdzie. Odmowa bywa " +
                            "kwestią adresu, a bywa kwestią oprogramowania — warto sprawdzić inny adres w RAM-ie.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
