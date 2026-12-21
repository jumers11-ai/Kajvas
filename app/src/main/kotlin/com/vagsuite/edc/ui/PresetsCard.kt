package com.vagsuite.edc.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState

/**
 * Presety adaptacji (np. komfort, tempomat) z pliku użytkownika. Wybranie presetu tylko wypełnia pola kanału
 * i wartości; zapis nadal idzie zwykłym testem i potwierdzeniem. Aplikacja nie ma własnych numerów kanałów.
 */
@Composable
fun PresetsCard(state: AppState, onPick: (channel: Int, value: Int) -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: Exception) { null }
            if (text == null) state.toast = "Nie udało się odczytać pliku z presetami."
            else state.importPresets(text, uri.lastPathSegment?.substringAfterLast('/') ?: "presety")
        }
    }
    val mine = state.presets.filter { it.address == state.moduleAddress }

    SectionCard("Presety (komfort, tempomat…)") {
        Text(
            "Preset to zapisany zestaw „kanał + wartość” dla tego sterownika, z Twojego pliku. Numery kanałów " +
                "zależą od modelu i oprogramowania, więc aplikacja ich nie zgaduje. Wybranie presetu tylko " +
                "wypełnia pola poniżej — wartość nadal przechodzi test i zapis z potwierdzeniem.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = { launcher.launch(arrayOf("*/*")) }, modifier = Modifier.padding(top = 8.dp)) {
            Text("Wczytaj plik z presetami", style = MaterialTheme.typography.labelLarge)
        }
        if (state.presetsMessage.isNotBlank()) {
            Text(state.presetsMessage, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
        if (state.presets.isNotEmpty() && mine.isEmpty()) {
            Text("Żaden z wczytanych presetów nie jest dla wybranego sterownika.", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp))
        }
        for (p in mine) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleSmall)
                Text("kanał ${p.channel} → ${p.value}" + if (p.note.isNotBlank()) "  ·  ${p.note}" else "", style = TechStyle)
                OutlinedButton(onClick = { onPick(p.channel, p.value) }) {
                    Text("Wpisz do pól", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
