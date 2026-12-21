package com.vagsuite.edc.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import vagsuite.session.ImagePatch

/**
 * Łatka pliku z opisu dostarczonego przez użytkownika (adres; bajty oryginału; bajty po zmianie).
 * Aplikacja nie ma własnych bajtów łatki: zależą od wersji oprogramowania i muszą pochodzić od kogoś, kto je
 * sprawdził na ławie. Pilnuje tylko, żeby łatka trafiła w dokładnie ten plik, dla którego powstała.
 */
@Composable
fun PatchCard(state: AppState) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: Exception) { null }
            if (text == null) state.toast = "Nie udało się odczytać opisu łatki."
            else state.loadPatch(text, uri.lastPathSegment?.substringAfterLast('/') ?: "łatka")
        }
    }
    val patch = state.patch
    val report = state.patchState()

    SectionCard("Łatka pliku (np. wiele zestawów map)") {
        Text(
            "Wczytaj opis łatki przygotowany i sprawdzony na ławie dla Twojej wersji oprogramowania. Aplikacja " +
                "nie ma własnych bajtów łatki: sprawdza, że w pliku są dokładnie bajty oryginału, wpisuje zmianę " +
                "jednym krokiem cofania i poprawia sumy kontrolne (EDC15).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            OutlinedButton(onClick = { launcher.launch(arrayOf("*/*")) }) {
                Text("Wczytaj opis łatki", style = MaterialTheme.typography.labelLarge)
            }
            if (patch != null && report != null) {
                OutlinedButton(enabled = report.state == ImagePatch.State.Original, onClick = { state.applyPatch() }) {
                    Text("Zastosuj", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(enabled = report.state == ImagePatch.State.Patched, onClick = { state.revertPatch() }) {
                    Text("Zdejmij", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (patch != null && report != null) {
            val st = when (report.state) {
                ImagePatch.State.Original -> "Plik pasuje do łatki i nie jest załatany."
                ImagePatch.State.Patched -> "Plik jest już załatany."
                ImagePatch.State.Mismatch -> "Plik NIE pasuje do tej łatki — nie zostanie zmieniony."
            }
            Text("${patch.name}: $st", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            for (pr in report.problems.take(5)) Text("• $pr", style = TechStyle)
        }
        if (state.patchMessage.isNotBlank()) {
            Text(state.patchMessage, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
