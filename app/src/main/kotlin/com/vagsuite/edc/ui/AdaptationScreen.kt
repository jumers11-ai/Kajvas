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
import androidx.compose.material3.TextButton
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
import com.vagsuite.edc.AdaptBus
import com.vagsuite.edc.AdaptationRunner
import com.vagsuite.edc.AppState
import com.vagsuite.edc.LiveBus
import com.vagsuite.edc.LiveSession
import com.vagsuite.edc.Screen
import com.vagsuite.edc.moduleLabelPl

/**
 * Kanały adaptacyjne: odczyt, test wartości i zapis — odpowiednik funkcji 10 w VCDS.
 *
 * To jedyny ekran w aplikacji, który zmienia sterownik na stałe, więc cała jego budowa jest podporządkowana
 * jednej zasadzie: nic nie da się zapisać przypadkiem. Zapis wymaga wcześniejszego odczytu kanału (żeby było
 * wiadomo, z czego na co), jest za potwierdzeniem pokazującym obie wartości, po zapisie następuje odczyt
 * kontrolny, a każda zmiana trafia do trwałego dziennika razem ze starą wartością.
 *
 * Sesja jest trzymana otwarta, bo blok testowy (22) działa wyłącznie w jej trakcie: sterownik zapomina wartość
 * testową, gdy tylko komunikacja się skończy. Na tym polega różnica między „Testuj" a „Zapisz" i dlatego jedno
 * nie zastępuje drugiego.
 *
 * Znaczenia kanałów ani jednostek aplikacja nie podaje — są w plikach etykiet VCDS, których nie zawiera. Numer
 * kanału i surowa wartość to dokładnie to, czym operuje sterownik.
 */
@Composable
fun AdaptationScreen(state: AppState) {
    val context = LocalContext.current
    val running = AdaptBus.running
    val liveRunning = LiveBus.running

    var channelText by remember { mutableStateOf("") }
    var valueText by remember { mutableStateOf("") }
    var confirmSave by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }

    val channel = channelText.trim().toIntOrNull()?.takeIf { it in 0..255 }
    val newValue = valueText.trim().toIntOrNull()?.takeIf { it in 0..65535 }
    val wsc = state.workshopCode.trim().toIntOrNull() ?: 0

    // Odczyt dotyczy tego kanału, który jest w polu: wartość odczytana z innego kanału nie opisuje tego.
    val storedHere = if (channel != null && AdaptBus.channel == channel) AdaptBus.stored else AdaptBus.NONE
    val testedHere = if (channel != null && AdaptBus.channel == channel) AdaptBus.tested else AdaptBus.NONE
    val canWrite = running && channel != null && newValue != null && storedHere != AdaptBus.NONE

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            "Adaptacje",
            "Sterownik " + moduleLabelPl(state.moduleAddress),
        ) {
            when {
                running && AdaptBus.loggedIn -> StatusPill("zalogowano", OkGreen)
                running -> StatusPill("połączono", Live)
                else -> StatusPill("rozłączono", Muted)
            }
        }

        SectionCard("Zanim zmienisz wartość", accent = FailRed) {
            Text(
                "Zapis kanału adaptacyjnego zmienia sterownik na stałe — zostaje po wyłączeniu zapłonu i po " +
                    "odłączeniu akumulatora. Wpisanie wartości do niewłaściwego kanału potrafi popsuć działanie " +
                    "auta, a w sterownikach związanych z immobilizerem zablokować uruchomienie silnika.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Aplikacja nie zna znaczenia kanałów ani ich dopuszczalnych zakresów: pokazuje numer i surową " +
                    "wartość, czyli to, czym operuje sterownik. Zmieniaj tylko kanał, o którym wiesz z " +
                    "dokumentacji swojego auta, co robi. Każdą zmianę zapisuję w dzienniku razem ze starą " +
                    "wartością — to jest to, czym da się ją cofnąć.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        ModuleCard(state)

        SectionCard("Połączenie") {
            Text(
                if (running) AdaptBus.status.ifEmpty { "Połączono" } else "Zapłon włączony, silnik może pracować.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (AdaptBus.ident.isNotBlank()) {
                Text(AdaptBus.ident, style = TechStyle, modifier = Modifier.padding(top = 4.dp))
            }
            if (liveRunning && !running) {
                Text(
                    "Trwa odczyt na żywo, a na kablu może być tylko jedna sesja.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = { LiveSession.stop(state) },
                    modifier = Modifier.padding(top = 6.dp),
                ) { Text("Zatrzymaj odczyt na żywo", style = MaterialTheme.typography.labelLarge) }
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!running) {
                    Button(
                        enabled = !liveRunning && state.busy == null,
                        onClick = {
                            val problem = AdaptationRunner.start(state, context)
                            if (problem != null) state.logLine(problem, error = true)
                        },
                    ) { Text("Połącz", style = MaterialTheme.typography.labelLarge) }
                } else {
                    OutlinedButton(onClick = { AdaptationRunner.stop(state) }) {
                        Text("Rozłącz", style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(onClick = { showLogin = !showLogin }) {
                        Text(
                            (if (showLogin) "Ukryj " else "") +
                                if (AdaptBus.isKwp) "dostęp zabezpieczający" else "logowanie",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            Text(
                "Rozłączenie kasuje wartość testowaną — sterownik wraca do tej, którą ma zapisaną.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        val unknown = AdaptBus.unknownSave
        if (unknown != null) {
            SectionCard("Nieznany wynik zapisu", accent = FailRed) {
                Text(unknown, style = MaterialTheme.typography.bodyMedium, color = FailRed)
            }
        }

        if (running && showLogin) {
            SectionCard(if (AdaptBus.isKwp) "Dostęp zabezpieczający" else "Logowanie") {
                Text(
                    if (AdaptBus.isKwp)
                        "Ten sterownik rozmawia protokołem KWP2000, w którym zapis kanału odblokowuje dostęp " +
                            "zabezpieczający (usługa 27), a nie logowanie. To inny mechanizm i INNY kod niż " +
                            "kod logowania ze starszych sterowników — aplikacja go nie zna i nie zgaduje."
                    else
                        "Część kanałów sterownik udostępnia dopiero po zalogowaniu. Kod jest przypisany do " +
                            "modelu i sterownika — aplikacja go nie zna i nie zgaduje.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.loginCode,
                        onValueChange = { v -> state.setLoginCode(v.filter { it.isDigit() }.take(5)) },
                        label = {
                            Text(
                                if (AdaptBus.isKwp) "Kod dostępu zabezpieczającego" else "Kod logowania",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = NumberStyle,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = state.loginCode.toIntOrNull() != null,
                        onClick = {
                            state.loginCode.toIntOrNull()?.let { AdaptationRunner.login(state, it, wsc) }
                        },
                    ) {
                        Text(
                            if (AdaptBus.isKwp) "Odblokuj" else "Zaloguj",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }

        PresetsCard(state, onPick = { c, v -> channelText = c.toString(); valueText = v.toString() })

        SectionCard("Kanał") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = channelText,
                    onValueChange = { v -> channelText = v.filter { it.isDigit() }.take(3) },
                    label = { Text("Numer kanału", style = MaterialTheme.typography.bodyMedium) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = NumberStyle,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = running && channel != null,
                    onClick = { channel?.let { AdaptationRunner.read(state, it) } },
                ) { Text("Odczytaj", style = MaterialTheme.typography.labelLarge) }
            }
            if (storedHere != AdaptBus.NONE) {
                KeyValue("Wartość w sterowniku", storedHere.toString())
            }
            if (testedHere != AdaptBus.NONE) {
                KeyValue("Wartość testowana", testedHere.toString(), valueColor = WarnAmber)
                Text(
                    "Wartość testowana działa tylko do końca tej sesji i nie jest zapisana.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                )
            }
            if (running && channel != null && storedHere == AdaptBus.NONE) {
                Text(
                    "Odczytaj kanał, zanim coś w nim zmienisz — bez tego nie wiadomo, z jakiej wartości " +
                        "wychodzisz i nie ma czym cofnąć zmiany.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        SectionCard("Nowa wartość") {
            OutlinedTextField(
                value = valueText,
                onValueChange = { v -> valueText = v.filter { it.isDigit() }.take(5) },
                label = { Text("Wartość 0–65535", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = NumberStyle,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = canWrite,
                    onClick = {
                        if (channel != null && newValue != null) AdaptationRunner.test(state, channel, newValue)
                    },
                ) { Text("Testuj", style = MaterialTheme.typography.labelLarge) }
                DangerButton("Zapisz", enabled = canWrite) { confirmSave = true }
            }
            Text(
                "„Testuj” wysyła wartość do sterownika, ale jej nie zapisuje — auto pracuje z nią tak długo, " +
                    "jak trwa sesja, a po rozłączeniu wraca do swojej. „Zapisz” wpisuje wartość na stałe.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.workshopCode,
                    onValueChange = { v -> state.setWorkshopCode(v.filter { it.isDigit() }.take(7)) },
                    label = { Text("Kod warsztatu (WSC)", style = MaterialTheme.typography.bodyMedium) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = NumberStyle,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                if (AdaptBus.isKwp)
                    "W tym sterowniku kod warsztatu do zapisu odczytuję wprost z niego i odsyłam bez zmian — " +
                        "dzięki temu zapis nie nadpisuje cudzego wpisu. Pole poniżej dotyczy starszych sterowników."
                else
                    "Kod warsztatu idzie razem z zapisem — sterownik zapamiętuje, kto zmieniał. Nie jest hasłem " +
                        "i nie wpływa na samą wartość.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        SectionCard(
            "Dziennik zmian",
            trailing = {
                if (state.adaptJournal.isNotEmpty()) {
                    StatusPill(state.adaptJournal.size.toString(), MaterialTheme.colorScheme.primary)
                }
            },
        ) {
            if (state.adaptJournal.isEmpty()) {
                Text(
                    "Pusty. Każdy zapis trafi tu razem ze starą wartością, datą i sterownikiem — także wtedy, " +
                        "gdy wynik zapisu nie był pewny.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                for (c in state.adaptJournal.take(30)) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(
                            moduleLabelPl(c.address) + "  ·  kanał " + c.channel,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "${c.from.takeIf { it != AdaptBus.NONE } ?: "?"} → ${c.to}" +
                                when {
                                    c.readBack == null -> "  (niepotwierdzone)"
                                    c.readBack == c.to -> "  (potwierdzone)"
                                    else -> "  (sterownik pokazuje ${c.readBack})"
                                },
                            style = NumberStyle,
                            color = if (c.readBack == c.to) OkGreen else WarnAmber,
                        )
                        Text(
                            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale("pl"))
                                .format(java.util.Date(c.time)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (c.from != AdaptBus.NONE) {
                            TextButton(onClick = {
                                // Celowo tylko wypełnia pola: cofnięcie zmiany to też zapis i przechodzi przez
                                // to samo potwierdzenie co każdy inny.
                                channelText = c.channel.toString()
                                valueText = c.from.toString()
                            }) {
                                Text("Wpisz starą wartość", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                TextButton(onClick = { state.clearAdaptJournal() }) {
                    Text("Wyczyść dziennik", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        OutlinedButton(onClick = { state.go(Screen.Live) }, modifier = Modifier.padding(top = 4.dp)) {
            Text("Dane na żywo", style = MaterialTheme.typography.labelLarge)
        }
    }

    if (confirmSave && channel != null && newValue != null) {
        ConfirmDialog(
            title = "Zapisać kanał $channel?",
            message = "Sterownik " + moduleLabelPl(state.moduleAddress) + ", kanał $channel: " +
                "wartość zostanie zmieniona z $storedHere na $newValue na stałe. " +
                "Po zapisie odczytam kanał ponownie i pokażę, co sterownik faktycznie ma. " +
                "Stara wartość trafi do dziennika zmian.",
            confirmLabel = "Zapisz",
            destructive = true,
            onConfirm = {
                confirmSave = false
                AdaptationRunner.save(state, channel, newValue, storedHere, wsc)
            },
            onDismiss = { confirmSave = false },
        )
    }
}
