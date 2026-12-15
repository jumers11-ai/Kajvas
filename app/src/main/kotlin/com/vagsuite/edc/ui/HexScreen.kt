package com.vagsuite.edc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (initialAddress / 16).coerceIn(0, maxOf(0, rows - 1)))
    val scope = rememberCoroutineScope()
    var goto by remember { mutableStateOf("") }
    var editAddress by remember { mutableStateOf(-1) }
    var editValue by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Hex viewer") },
                navigationIcon = { TextButton(onClick = onBack) { Text("<") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = goto,
                    onValueChange = { goto = it.filter { c -> c.isLetterOrDigit() }.take(8) },
                    label = { Text("Address (hex)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    val a = goto.toIntOrNull(16)
                    if (a != null) scope.launch { listState.scrollToItem((a / 16).coerceIn(0, maxOf(0, rows - 1))) }
                }) { Text("Go") }
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(rows) { row ->
                    // reading `revision` makes the row redraw after an edit/undo
                    val rev = revision
                    val base = row * 16
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = String.format("%05X", base),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFF8AA4B8),
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        val sb = StringBuilder()
                        for (i in 0 until 16) {
                            val a = base + i
                            if (a >= image.size) break
                            val b = image[a].toInt() and 0xFF
                            Text(
                                text = String.format("%02X", b),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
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
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFF8AA4B8),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
        }
    }

    if (editAddress >= 0) {
        AlertDialog(
            onDismissRequest = { editAddress = -1 },
            title = { Text(String.format("Byte at 0x%05X", editAddress)) },
            text = {
                OutlinedTextField(
                    value = editValue,
                    onValueChange = { editValue = it.filter { c -> c.isLetterOrDigit() }.take(2) },
                    label = { Text("Value (hex)") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = editValue.toIntOrNull(16)
                    if (v != null) onPoke(editAddress, v)
                    editAddress = -1
                }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { editAddress = -1 }) { Text("Cancel") } },
        )
    }
}
