package com.vagsuite.edc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
 * Wybór interfejsu diagnostycznego — jednego dla całej aplikacji.
 *
 * Karta mówi wprost, co dany interfejs potrafi, bo to jest jedyna rzecz, którą trzeba o nich wiedzieć: kabel KKL
 * przepuszcza surowe bajty K-line i dzięki temu działają firmowe funkcje VAG-a, a ELM327 jest interpreterem i
 * udostępnia tylko OBD-II. Podłączenie (USB, Bluetooth, LE, Wi-Fi) niczego w tym nie zmienia — to różnica w
 * kablu, nie w możliwościach.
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

        if (expanded) {
            for (k in InterfaceKind.entries) {
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !busy) { state.setInterfaceKind(k) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = k == kind, enabled = !busy, onClick = { state.setInterfaceKind(k) })
                    Column(Modifier.weight(1f).padding(start = 6.dp)) {
                        Text(k.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (k.rawKLine) "pełne funkcje VAG-a" else "generyczne OBD-II",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            when (kind.transport) {
                InterfaceKind.Transport.BluetoothSpp, InterfaceKind.Transport.BluetoothLe -> {
                    val le = kind.transport == InterfaceKind.Transport.BluetoothLe
                    val chosen = if (le) state.bleAddress else state.btAddress
                    val problem = BluetoothConnector.problem(context)
                    if (problem != null) {
                        Text(
                            problem,
                            style = MaterialTheme.typography.bodySmall,
                            color = WarnAmber,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    val paired = remember(kind, problem) { BluetoothConnector.paired(context) }
                    Text(
                        "Adapter trzeba najpierw sparować w ustawieniach telefonu (PIN zwykle 1234 albo 0000). " +
                            "Aplikacja niczego nie wyszukuje sama — dlatego nie prosi o dostęp do lokalizacji.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (paired.isEmpty()) {
                        Text(
                            "Brak sparowanych urządzeń.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                            modifier = Modifier.padding(top = 6.dp),
                        )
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
                        // Rodzaj urządzenia zgłoszony przez system bywa inny niż wybrany tryb — wtedy lepiej
                        // powiedzieć to teraz niż po nieudanej próbie połączenia.
                        val picked = paired.firstOrNull { it.address == chosen }
                        if (picked != null && picked.le != le) {
                            Text(
                                if (le) "To urządzenie system widzi jako klasyczne — wybierz „ELM327 (Bluetooth)”."
                                else "To urządzenie system widzi jako LE — wybierz „ELM327 (Bluetooth LE)”.",
                                style = MaterialTheme.typography.bodySmall,
                                color = WarnAmber,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }

                InterfaceKind.Transport.Wifi -> {
                    OutlinedTextField(
                        value = state.wifiAddress,
                        onValueChange = { state.setWifiAddress(it.trim()) },
                        label = { Text("Adres adaptera (host:port)", style = MaterialTheme.typography.bodyMedium) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        textStyle = NumberStyle,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Text(
                        "Telefon musi być połączony z siecią Wi-Fi adaptera. Gdy jednocześnie jest w zasięgu " +
                            "sieci z internetem, Android potrafi przełączyć na nią ruch i połączenie nie dojdzie.",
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
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            Text(
                "Interfejsów Ross-Tech (HEX-V2, HEX-NET) nie da się tu użyć: producent podaje, że nie potrafią " +
                    "pracować jako zwykła przelotka szeregowa i nie współpracują z oprogramowaniem innym niż VCDS.",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}
