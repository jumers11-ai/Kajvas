package com.vagsuite.edc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Hex dump of the image: 16 bytes per row, tap a byte to change it, "Go" jumps to a hex address. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HexScreen(
    image: ByteArray,
    revision: Int,
    initialAddress: Int,
    onBack: () -> Unit,
    onPoke: (address: Int, value: Int) -> Unit,
) {
    val rows = (image.size + 15) / 16
    // Jeden wspólny stan przewijania w poziomie dla wszystkich wierszy (patrz niżej).
    val bytesScroll = rememberScrollState()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (initialAddress / 16).coerceIn(0, maxOf(0, rows - 1)))
    val scope = rememberCoroutineScope()
    var goto by remember { mutableStateOf("") }
    var editAddress by remember { mutableStateOf(-1) }
    var editValue by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Podgląd szesnastkowy", "Otwarty wsad, 16 bajtów w wierszu") {
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 40.dp)) {
                Text("Wstecz", style = MaterialTheme.typography.labelLarge)
            }
        }
        SectionCard("Adres") {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = goto,
                    onValueChange = { goto = it.filter { c -> c.isLetterOrDigit() }.take(8) },
                    label = { Text("Adres (hex)", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    // Adres jest daną techniczną: zawsze krojem o stałej szerokości.
                    textStyle = NumberStyle,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val a = goto.toIntOrNull(16)
                        if (a != null) scope.launch { listState.scrollToItem((a / 16).coerceIn(0, maxOf(0, rows - 1))) }
                    },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Skocz", style = MaterialTheme.typography.labelLarge) }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
            items(rows) { row ->
                // reading `revision` makes the row redraw after an edit/undo
                val rev = revision
                val base = row * 16
                // Wiersz 16 bajtów z adresem i kolumną ASCII ma około 460 dp, więc na telefonie 360 dp trzeba go
                // przewijać w poziomie — inaczej kolumna ASCII jest ucięta. Wszystkie wiersze dzielą jeden stan
                // przewijania, żeby adresy, bajty i znaki zostawały w jednej kolumnie.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(bytesScroll)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = String.format("%05X", base),
                        style = TechStyle,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    val sb = StringBuilder()
                    for (i in 0 until 16) {
                        val a = base + i
                        if (a >= image.size) break
                        val b = image[a].toInt() and 0xFF
                        Text(
                            text = String.format("%02X", b),
                            style = TechStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .clickable {
                                    editAddress = a
                                    editValue = String.format("%02X", b)
                                }
                                .padding(horizontal = 2.dp, vertical = 3.dp),
                        )
                        sb.append(if (b in 32..126) b.toChar() else '.')
                    }
                    Text(
                        text = sb.toString() + if (rev < 0) " " else "",
                        style = TechStyle,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }

    if (editAddress >= 0) {
        AlertDialog(
            onDismissRequest = { editAddress = -1 },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    String.format("Bajt pod adresem 0x%05X", editAddress),
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                OutlinedTextField(
                    value = editValue,
                    onValueChange = { editValue = it.filter { c -> c.isLetterOrDigit() }.take(2) },
                    label = { Text("Wartość (hex)", style = MaterialTheme.typography.bodySmall) },
                    textStyle = NumberStyle,
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = editValue.toIntOrNull(16)
                    if (v != null) onPoke(editAddress, v)
                    editAddress = -1
                }) { Text("Ustaw", style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { editAddress = -1 }) {
                    Text("Anuluj", style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }
}
