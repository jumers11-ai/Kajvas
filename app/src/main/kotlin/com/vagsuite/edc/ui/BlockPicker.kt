package com.vagsuite.edc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vagsuite.kline.MeasuringBlock

/**
 * Picks which measuring blocks the live reader cycles through — the Android counterpart of typing a group number
 * into VCDS. Blocks come from the app's label file; a group it does not name can still be added by number,
 * because an EDC15 answers a group whether or not a label for it exists.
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
        title = { Text("Measuring blocks") },
        text = {
            Column {
                Text(
                    "Each tick is one group the reader asks the engine controller for, over and over. Fewer " +
                        "blocks means a faster refresh for each of them.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { v -> typed = v.filter { it.isDigit() }.take(3) },
                        label = { Text("Add group by number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = {
                        val g = typed.toIntOrNull()
                        if (g != null && g in 1..255) {
                            if (shown.none { it.group == g }) manual.add(g)
                            if (!selected.contains(g)) selected.add(g)
                        }
                        typed = ""
                    }) { Text("Add") }
                }
                Divider(Modifier.padding(vertical = 6.dp))
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    for (b in shown) {
                        val on = selected.contains(b.group)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { if (on) selected.remove(b.group) else selected.add(b.group) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = on,
                                onCheckedChange = { if (on) selected.remove(b.group) else selected.add(b.group) },
                            )
                            Column(Modifier.weight(1f)) {
                                Row {
                                    Text(
                                        String.format(java.util.Locale.ROOT, "%03d", b.group),
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                    )
                                    if (b.fast) {
                                        Text(
                                            "  fast",
                                            fontSize = 11.sp,
                                            color = WarnAmber,
                                        )
                                    }
                                    if (on) {
                                        Text(
                                            "  #${selected.indexOf(b.group) + 1}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Text(
                                    if (b.channels.isEmpty()) "no channel names in the label file — reads as 0${b.group}.1, .2, …"
                                    else b.channels.joinToString(", "),
                                    fontSize = 11.sp,
                                    color = Color(0xFF8AA4B8),
                                )
                            }
                        }
                    }
                }
                if (selected.isEmpty()) {
                    Text("Pick at least one block.", fontSize = 12.sp, color = WarnAmber, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { onConfirm(selected.toList()) },
            ) { Text("Use these") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
