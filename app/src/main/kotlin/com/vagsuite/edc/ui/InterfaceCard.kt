package com.vagsuite.edc.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.net.BluetoothConnector
import vagsuite.io.InterfaceKind

/**
 * Wybór interfejsu diagnostycznego — w dwóch krokach, bo takie są naprawdę dwa pytania.
 *
 * Najpierw RODZAJ, bo on decyduje o możliwościach: kabel KKL przepuszcza surowe bajty K-line i dzięki temu
 * działają firmowe funkcje VAG-a, a ELM327 jest interpreterem i udostępnia tylko OBD-II. Dopiero potem sposób
 * POŁĄCZENIA z ELM327 (kabel, Bluetooth, Bluetooth LE, Wi-Fi), który o możliwościach nie decyduje w niczym — to
 * ten sam układ, tylko inaczej wpięty.
 */
@Composable
fun InterfaceCard(state: AppState, busy: Boolean = false) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val kind = state.interfaceKind

    SectionCard(
        "Interfejs",
        trailing = {
            if (kind.rawKLine) StatusPill("pełne funkcje", OkGreen) else StatusPill("tylko OBD-II", WarnAmber)
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(kind.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (kind.rawKLine)
                        "Bloki pomiarowe VAG-a, pamięć błędów sterowników, adaptacje, tryb podstawowy, odczyt i " +
                            "zapis wsadu."
                    else
                        "Generyczne OBD-II: dane na żywo i kody P. Funkcje VAG-a wymagają kabla KKL — ten " +
                            "interfejs sam prowadzi protokół i nie udostępnia pojedynczych bajtów K-line.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(enabled = !busy, onClick = { expanded = !expanded }) {
                Text(if (expanded) "Zwiń" else "Zmień…", style = MaterialTheme.typography.labelLarge)
            }
        }

        // Symulacja jest na wierzchu karty, nie za „Zmień…", bo ma być widać, że jest włączona.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Switch(
                checked = state.simulation,
                enabled = !busy,
                onCheckedChange = { state.setSimulation(it) },
            )
            Column(Modifier.padding(start = 10.dp)) {
                Text("Tryb symulacji", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Łączy ze sterownikami udawanymi przez aplikację — bez kabla i bez auta.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.simulation) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Switch(
                    checked = state.simEngineRunning,
                    enabled = !busy,
                    onCheckedChange = { state.setSimEngineRunning(it) },
                )
                Text(
                    "Silnik pracuje (obroty > 0)",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            OutlinedButton(enabled = !busy, onClick = { state.resetSimulation() }, modifier = Modifier.padding(top = 6.dp)) {
                Text("Przywróć stan modułów", style = MaterialTheme.typography.labelLarge)
            }
            Text(
                "Błędy, adaptacje i wartości są wymyślone; zapamiętują się między połączeniami, aż do przywrócenia. " +
                    "Nie ma w symulacji odczytu ani zapisu wsadu, a kodowania aplikacja jeszcze nie ma.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        if (!expanded) return@SectionCard

        // ---------------------------------------------------------------- krok 1: rodzaj
        Text(
            "Rodzaj interfejsu",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 12.dp),
        )
        ChoiceRow(
            selected = kind.rawKLine,
            enabled = !busy,
            title = "Kabel KKL",
            subtitle = "Pełne funkcje VAG-a: mapy, wsad, błędy sterowników, adaptacje",
            onClick = { state.setInterpreter(false) },
        )
        ChoiceRow(
            selected = kind.interpreter,
            enabled = !busy,
            title = "ELM327",
            subtitle = "Generyczne OBD-II — dane na żywo i kody P, dowolna marka",
            onClick = { state.setInterpreter(true) },
        )

        // ---------------------------------------------------------------- krok 2: połączenie
        if (kind.interpreter) {
            Text(
                "Jak podłączony jest ELM327",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 14.dp),
            )
            Text(
                "Sposób podłączenia nie zmienia możliwości — to ten sam układ, tylko inaczej wpięty.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (k in InterfaceKind.entries.filter { it.interpreter }) {
                ChoiceRow(
                    selected = k == kind,
                    enabled = !busy,
                    title = when (k.transport) {
                        InterfaceKind.Transport.Usb -> "Kabel USB"
                        InterfaceKind.Transport.BluetoothSpp -> "Bluetooth"
                        InterfaceKind.Transport.BluetoothLe -> "Bluetooth LE"
                        InterfaceKind.Transport.Wifi -> "Wi-Fi"
                    },
                    subtitle = when (k.transport) {
                        InterfaceKind.Transport.Usb -> "Przez przejściówkę USB-OTG"
                        InterfaceKind.Transport.BluetoothSpp -> "Najczęstszy wariant; parowanie z PIN-em"
                        InterfaceKind.Transport.BluetoothLe -> "Nowsze adaptery, także te „z iPhone'em”"
                        InterfaceKind.Transport.Wifi -> "Adapter stawia własną sieć"
                    },
                    onClick = { state.setInterfaceKind(k) },
                )
            }

            Text(
                "Jeśli nie wiesz, który to wariant: adapter wpinany w gniazdo i parowany w ustawieniach " +
                    "telefonu to Bluetooth, a gdy telefon nie chce go sparować i widać go dopiero w aplikacji — " +
                    "Bluetooth LE. Adapter, po którym w telefonie pojawia się nowa sieć Wi-Fi, to Wi-Fi.",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        // ---------------------------------------------------------------- szczegóły wybranego połączenia
        when (kind.transport) {
            InterfaceKind.Transport.BluetoothSpp, InterfaceKind.Transport.BluetoothLe ->
                BluetoothPicker(state, busy, le = kind.transport == InterfaceKind.Transport.BluetoothLe)

            InterfaceKind.Transport.Wifi -> {
                OutlinedTextField(
                    value = state.wifiAddress,
                    onValueChange = { state.setWifiAddress(it.trim()) },
                    label = { Text("Adres adaptera (host:port)", style = MaterialTheme.typography.bodyMedium) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    textStyle = NumberStyle,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                Text(
                    "Telefon musi być połączony z siecią Wi-Fi adaptera. Gdy jednocześnie jest w zasięgu sieci " +
                        "z internetem, Android potrafi przełączyć na nią ruch i połączenie nie dojdzie.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                TextButton(
                    enabled = !busy,
                    onClick = {
                        state.setWifiAddress(
                            com.vagsuite.edc.net.InterfaceConnector.DefaultWifiHost + ":" +
                                com.vagsuite.edc.net.InterfaceConnector.DefaultWifiPort,
                        )
                    },
                ) { Text("Wstaw adres domyślny", style = MaterialTheme.typography.labelLarge) }
            }

            InterfaceKind.Transport.Usb -> {
                Text(
                    "Podłącz przez przejściówkę USB-OTG. Uprawnienie do urządzenia Android przyzna przy " +
                        "pierwszym połączeniu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }

        Text(
            "Interfejsów Ross-Tech (HEX-V2, HEX-NET) nie da się tu użyć: producent podaje, że nie potrafią " +
                "pracować jako zwykła przelotka szeregowa i nie współpracują z oprogramowaniem innym niż VCDS.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

/** Jeden wiersz wyboru z opisem — żeby oba kroki wyglądały i działały tak samo. */
@Composable
private fun ChoiceRow(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, enabled = enabled, onClick = onClick)
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Wybór sparowanego adaptera Bluetooth wraz z prośbą o uprawnienie.
 *
 * Od Androida 12 dostęp do Bluetootha jest uprawnieniem przyznawanym w czasie działania — sama deklaracja w
 * manifeście nic nie daje, aplikacja musi o nie poprosić. Dlatego jest tu przycisk, a nie samo zdanie „brak
 * uprawnienia": informacja bez sposobu jej załatwienia byłaby ślepą uliczką.
 *
 * Aplikacja prosi wyłącznie o połączenie z urządzeniem już sparowanym w systemie. Nie prosi o skanowanie
 * otoczenia, bo niczego nie wyszukuje — a to właśnie skanowanie pociąga za sobą dostęp do lokalizacji.
 */
@Composable
private fun BluetoothPicker(state: AppState, busy: Boolean, le: Boolean) {
    val context = LocalContext.current
    // Zmieniane po powrocie z okna uprawnień: lista sparowanych urządzeń jest nieczytelna bez uprawnienia, więc
    // musi zostać zbudowana od nowa dopiero po jego przyznaniu.
    var refresh by remember { mutableStateOf(0) }
    var denied by remember { mutableStateOf(false) }

    val permission = BluetoothConnector.permission()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh++
        denied = !granted
    }

    val problem = remember(refresh, le) { BluetoothConnector.problem(context) }
    val hasPermission = remember(refresh) { BluetoothConnector.hasPermission(context) }
    val chosen = if (le) state.bleAddress else state.btAddress

    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        if (!hasPermission && permission != null) {
            Text(
                "Aplikacja nie ma jeszcze dostępu do Bluetootha. Od Androida 12 trzeba go przyznać osobno — " +
                    "dotyczy wyłącznie łączenia się z adapterem, który sam sparowałeś.",
                style = MaterialTheme.typography.bodyMedium,
                color = WarnAmber,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = { launcher.launch(permission) }) {
                    Text("Przyznaj dostęp", style = MaterialTheme.typography.labelLarge)
                }
                if (denied) {
                    OutlinedButton(onClick = { openAppSettings(context) }) {
                        Text("Otwórz ustawienia", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (denied) {
                Text(
                    "Android nie pokazał pytania — to znaczy, że uprawnienie zostało wcześniej odrzucone na " +
                        "stałe. Trzeba je włączyć ręcznie: Ustawienia → Uprawnienia → Urządzenia w pobliżu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            return@Column
        }

        if (problem != null) {
            Text(problem, style = MaterialTheme.typography.bodyMedium, color = WarnAmber)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { refresh++ }) {
                    Text("Sprawdź ponownie", style = MaterialTheme.typography.labelLarge)
                }
            }
            return@Column
        }

        val paired = remember(refresh, le) { BluetoothConnector.paired(context) }
        Text(
            "Adapter trzeba najpierw sparować w ustawieniach telefonu (PIN zwykle 1234 albo 0000).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (paired.isEmpty()) {
            Text(
                "Brak sparowanych urządzeń.",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                modifier = Modifier.padding(top = 6.dp),
            )
            OutlinedButton(onClick = { refresh++ }, modifier = Modifier.padding(top = 6.dp)) {
                Text("Odśwież listę", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            for (d in paired) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !busy) {
                            if (le) state.setBleAddress(d.address) else state.setBtAddress(d.address)
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = d.address == chosen,
                        enabled = !busy,
                        onClick = {
                            if (le) state.setBleAddress(d.address) else state.setBtAddress(d.address)
                        },
                    )
                    Column(Modifier.weight(1f).padding(start = 6.dp)) {
                        Text(d.name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            d.address + (if (d.le) "  ·  LE" else "  ·  klasyczny"),
                            style = TechStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // Rodzaj urządzenia zgłoszony przez system bywa inny niż wybrany wariant — lepiej powiedzieć to
            // teraz niż po nieudanej próbie połączenia.
            val picked = paired.firstOrNull { it.address == chosen }
            if (picked != null && picked.le != le) {
                Text(
                    if (le) "To urządzenie system widzi jako klasyczne — wybierz „Bluetooth”."
                    else "To urządzenie system widzi jako LE — wybierz „Bluetooth LE”.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            OutlinedButton(onClick = { refresh++ }, modifier = Modifier.padding(top = 6.dp)) {
                Text("Odśwież listę", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Otwiera ekran uprawnień aplikacji — jedyną drogę, gdy uprawnienie odrzucono na stałe. */
private fun openAppSettings(context: android.content.Context) {
    try {
        val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        intent.data = android.net.Uri.fromParts("package", context.packageName, null)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Exception) {
        // Brak ekranu ustawień zdarza się na przerobionych wersjach Androida; zostaje instrukcja słowna wyżej.
    }
}
