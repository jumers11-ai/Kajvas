package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import vagsuite.session.MapVariants

/**
 * Warianty zestawu map w otwartym pliku: zapamiętaj stan wszystkich map pod nazwą, przełączaj się między
 * stanami, porównuj, co się różni. Zastosowanie wariantu to jeden krok cofania.
 *
 * To warianty PLIKU, a nie przełącznik w sterowniku: nic nie trafia do samochodu, dopóki wsad nie zostanie
 * zapisany do sterownika zwykłą drogą.
 */
@Composable
fun VariantsCard(state: AppState) {
    val rev = state.variantsRevision            // czytane, żeby karta odświeżała się po każdej zmianie
    val variants = state.variants ?: return
    var name by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var comparing by remember { mutableStateOf<String?>(null) }
    var diff by remember { mutableStateOf<List<MapVariants.MapDiff>>(emptyList()) }

    SectionCard("Warianty zestawu map", trailing = {
        StatusPill("zapisane: ${variants.names.size}", MaterialTheme.colorScheme.primary)
    }) {
        Text(
            "Zapamiętaj stan wszystkich map pod nazwą (np. seryjny, eco, sport), przełączaj się między nimi i " +
                "porównuj, co się różni. To warianty pliku — do samochodu trafia dopiero zapisany wsad.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nazwa wariantu") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                enabled = name.isNotBlank(),
                onClick = { message = state.captureVariant(name); if (message?.startsWith("Zapamiętano") == true) name = "" },
                modifier = Modifier.padding(start = 8.dp),
            ) { Text("Zapamiętaj", style = MaterialTheme.typography.labelLarge) }
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }

        for (n in variants.names) {
            val v = variants[n] ?: continue
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Text(n, style = MaterialTheme.typography.titleSmall)
                Text("${v.bytes} B w ${v.regions.size} obszarach", style = TechStyle)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    OutlinedButton(onClick = { message = state.applyVariant(n) }) {
                        Text("Zastosuj", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(onClick = {
                        if (comparing == n) comparing = null
                        else { comparing = n; diff = variants.diff(n, null) }
                    }) { Text(if (comparing == n) "Ukryj" else "Różnice", style = MaterialTheme.typography.labelLarge) }
                    OutlinedButton(onClick = { state.deleteVariant(n); if (comparing == n) comparing = null }) {
                        Text("Usuń", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (comparing == n) {
                    if (diff.isEmpty()) {
                        Text("Bieżący plik jest taki sam jak ten wariant.", style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp))
                    } else {
                        Text("Różni się od bieżącego pliku: ${diff.size} map", style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp))
                        for (d in diff.take(25)) {
                            Text("%s  @%X  %d B z %d".format(d.name, d.address, d.changedBytes, d.length), style = TechStyle)
                        }
                        if (diff.size > 25) Text("…i ${diff.size - 25} kolejnych", style = TechStyle)
                    }
                }
            }
        }
    }
}
