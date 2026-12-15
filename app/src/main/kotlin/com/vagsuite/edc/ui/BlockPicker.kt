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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import vagsuite.kline.MeasuringBlock

/**
 * Picks which measuring blocks the live reader cycles through — the Android counterpart of typing a group number
 * into VCDS. For the engine the blocks come from the app's label file; for every other controller only the
 * numbers are offered, because that label file describes the engine alone. A group the list does not name can
 * still be added by number, because a controller answers a group whether or not a label for it exists.
 */
@Composable
fun BlockPickerDialog(
    catalogue: List<MeasuringBlock>,
    initiallySelected: List<Int>,
    onDismiss: () -> Unit,
    onConfirm: (List<Int>) -> Unit,
) {
    // Kept in the order the user picked: the reader reads them in turn, so the order sets the sampling rhythm.
    val selected = remember { mutableStateListOf<Int>().apply { addAll(initiallySelected) } }
    val manual = remember { mutableStateListOf<Int>().apply { addAll(initiallySelected.filter { g -> catalogue.none { it.group == g } }) } }
    var typed by remember { mutableStateOf("") }

    val shown = remember(catalogue, manual.size) { vagsuite.kline.MeasuringBlocks.withManual(catalogue, manual) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Bloki pomiarowe", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(
                    "Każdy zaznaczony blok to jedna grupa, o którą sterownik jest pytany w kółko. " +
                        "Im mniej bloków, tym szybciej odświeża się każdy z nich.",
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
                        onValueChange = { v -> typed = v.filter { it.isDigit() }.take(3) },
                        label = { Text("Dodaj grupę numerem", style = MaterialTheme.typography.bodyMedium) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = NumberStyle,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = {
                        val g = typed.toIntOrNull()
                        if (g != null && g in 1..255) {
                            if (shown.none { it.group == g }) manual.add(g)
                            if (!selected.contains(g)) selected.add(g)
                        }
                        typed = ""
                    }) { Text("Dodaj", style = MaterialTheme.typography.labelLarge) }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outline),
                )
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    for (b in shown) {
                        val on = selected.contains(b.group)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (on) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                .clickable { if (on) selected.remove(b.group) else selected.add(b.group) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = on,
                                onCheckedChange = { if (on) selected.remove(b.group) else selected.add(b.group) },
                            )
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        String.format(java.util.Locale.ROOT, "%03d", b.group),
                                        style = NumberStyle,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (b.fast) {
                                        StatusPill(
                                            "szybka",
                                            WarnAmber,
                                            Modifier.padding(start = 8.dp),
                                        )
                                    }
                                    if (on) {
                                        // Numer kolejności odczytu: czytnik pyta o grupy po kolei.
                                        Text(
                                            "  #" + (selected.indexOf(b.group) + 1),
                                            style = NumberStyle,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                // Nazwy kanałów zostają po angielsku — pochodzą z pliku etykiet.
                                Text(
                                    if (b.channels.isEmpty())
                                        "Bez nazw kanałów — grupa i tak jest czytana, jako " +
                                            String.format(java.util.Locale.ROOT, "%03d", b.group) + ".1, .2, …"
                                    else b.channels.joinToString(", "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (selected.isEmpty()) {
                    Text(
                        "Wybierz co najmniej jeden blok.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = WarnAmber,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { onConfirm(selected.toList()) },
            ) { Text("Użyj tych", style = MaterialTheme.typography.labelLarge) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj", style = MaterialTheme.typography.labelLarge) } },
    )
}
