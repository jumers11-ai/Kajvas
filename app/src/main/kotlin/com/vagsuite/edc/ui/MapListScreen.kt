package com.vagsuite.edc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.Screen
import vagsuite.map.SymbolList
import vagsuite.map.TuningCodeBlocks
import vagsuite.map.TuningShortcuts
import vagsuite.model.SymbolHelper

/**
 * Przeglądarka map: na górze skróty „Tuning" ze wstążki wersji na Windows, pod nimi wszystkie mapy pliku
 * pogrupowane w kategorie, z wyszukiwarką i filtrem bloków kodu. Dotknięcie mapy otwiera edytor.
 *
 * Nazwy map pochodzą z parsera i zostają po angielsku — użytkownik porównuje je z wersją na Windows i po nich
 * szuka.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapListScreen(state: AppState) {
    val session = state.session
    val rev = state.revision

    if (session == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState("Najpierw otwórz wsad sterownika na ekranie wsadu.")
        }
        return
    }

    val symbols = session.parse.symbols
    val codeBlocks = session.parse.codeBlocks

    var query by remember { mutableStateOf("") }
    var filterCodeBlock by remember(rev) { mutableStateOf<Int?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    // Ukryte mapy otwarte w tej sesji przyciskiem „Tuning" zostają widoczne, dokładnie jak w wersji na Windows.
    val revealed = remember(rev) { mutableStateListOf<SymbolHelper>() }
    var expanded by remember(rev) { mutableStateOf<Set<String>>(emptySet()) }

    val isHidden: (SymbolHelper) -> Boolean =
        if (showHidden) ({ _: SymbolHelper -> false }) else state.isHidden

    val blockIds = remember(rev) { SymbolList.codeBlocksIn(symbols) }

    fun open(sh: SymbolHelper) {
        state.go(Screen.MapEditor(sh.Varname, sh.Flash_start_address))
    }

    // Obie listy powstają tutaj, w ciele funkcji: treść LazyColumn to zwykły LazyListScope, więc `remember` nie
    // może być w niej wywołane. `revealed.size` jest częścią klucza, bo mapa odkryta skrótem „Tuning" musi
    // pojawić się na liście i w wynikach wyszukiwania.
    val hits =
        if (query.isBlank()) emptyList()
        else remember(query, rev, filterCodeBlock, showHidden, revealed.size) {
            SymbolList.findByText(
                SymbolList.filterByCodeBlock(SymbolList.visible(symbols, isHidden, revealed), filterCodeBlock),
                query,
            )
        }
    val groups = remember(rev, filterCodeBlock, showHidden, revealed.size) {
        SymbolList.group(SymbolList.filterByCodeBlock(symbols, filterCodeBlock), isHidden, revealed)
    }

    LazyColumn(Modifier.fillMaxSize()) {

        item {
            ScreenHeader("Mapy", session.name, trailing = {
                StatusPill("mapy: ${symbols.size}", MaterialTheme.colorScheme.primary)
            })
        }

        item { VariantsCard(state) }
        item { PatchCard(state) }

        // ---------------- skróty tuningu
        item {
            SectionCard("Tuning") {
                val shortcutGroups = remember(rev, state.tuningCodeBlock) {
                    TuningShortcuts.groupNames(symbols, state.tuningCodeBlock)
                }
                if (codeBlocks.size > 1) {
                    Text(
                        "Blok kodu: " + TuningCodeBlocks.describe(state.tuningCodeBlock, codeBlocks),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (cb in TuningCodeBlocks.ids(codeBlocks)) {
                            FilterChip(
                                selected = cb == state.tuningCodeBlock,
                                onClick = { state.setTuningCodeBlock(cb) },
                                label = {
                                    if (cb == 0) Text("wszystkie", style = MaterialTheme.typography.labelMedium)
                                    else Text("blok $cb", style = MaterialTheme.typography.labelMedium)
                                },
                            )
                        }
                    }
                }
                for (g in shortcutGroups) {
                    // Nazwa grupy to etykieta interfejsu, więc tłumaczona; nazwy samych map zostają po angielsku.
                    Text(
                        tuningGroupPl(g),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (sc in TuningShortcuts.inGroup(g, symbols, state.tuningCodeBlock)) {
                            val res = TuningShortcuts.resolveWithReveal(symbols, sc.symbolName, state.tuningCodeBlock, state.isHidden)
                            val target = res.symbol
                            AssistChip(
                                enabled = target != null,
                                onClick = {
                                    if (target != null) {
                                        for (r in res.reveal) if (revealed.none { it === r }) revealed.add(r)
                                        open(target)
                                    }
                                },
                                label = { Text(sc.label, style = MaterialTheme.typography.labelMedium) },
                            )
                        }
                    }
                }
                if (shortcutGroups.isEmpty()) {
                    Text(
                        "Ten plik nie zawiera map, które znają skróty tuningu.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        // ---------------- wyszukiwarka i filtry
        item {
            SectionCard(
                "Wszystkie mapy",
                trailing = { Text(symbols.size.toString(), style = NumberStyle, color = Muted) },
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Szukaj nazwy, opisu, adresu…", style = MaterialTheme.typography.bodyMedium) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = filterCodeBlock == null,
                        onClick = { filterCodeBlock = null },
                        label = { Text("wszystkie bloki", style = MaterialTheme.typography.labelMedium) },
                    )
                    for (cb in blockIds) {
                        FilterChip(
                            selected = filterCodeBlock == cb,
                            onClick = { filterCodeBlock = cb },
                            label = { Text("blok $cb", style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                    FilterChip(
                        selected = showHidden,
                        onClick = { showHidden = !showHidden },
                        label = { Text("pokaż ukryte", style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }

        // ---------------- sama lista
        if (query.isNotBlank()) {
            item {
                Text(
                    plDopasowania(hits.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp),
                )
            }
            items(hits) { sh -> MapRow(sh) { open(sh) } }
        } else {
            for (group in groups) {
                val isOpen = expanded.contains(group.category) || (expanded.isEmpty() && group.expandedByDefault)
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 3.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .clickable {
                                expanded = if (isOpen) {
                                    // zwijanie: zapamiętaj jawnie bieżący stan każdej pozostałej kategorii
                                    groups.filter { it !== group && (expanded.contains(it.category) || (expanded.isEmpty() && it.expandedByDefault)) }
                                        .map { it.category }.toSet()
                                } else {
                                    expanded + group.category
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIconView(
                            AppIcon.Chevron,
                            MaterialTheme.colorScheme.primary,
                            Modifier.rotate(if (isOpen) 90f else 0f),
                            size = 18.dp,
                        )
                        Text(
                            group.category,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f).padding(start = 10.dp),
                        )
                        Text("${group.count}", style = NumberStyle, color = Muted)
                    }
                }
                if (isOpen) {
                    for (sub in group.subgroups) {
                        if (group.subgroups.size > 1 || sub.subcategory.isNotBlank()) {
                            item {
                                Text(
                                    sub.subcategory,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 22.dp, top = 8.dp, bottom = 2.dp),
                                )
                            }
                        }
                        items(sub.symbols) { sh -> MapRow(sh) { open(sh) } }
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { state.go(Screen.Files) }) {
                    Text("Wsad i sumy kontrolne", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = { state.go(Screen.Hex(0)) }) {
                    Text("Hex", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** Jedna mapa na liście: nazwa (z parsera, po angielsku), adres i blok kodu, a po prawej wymiary. */
@Composable
private fun MapRow(sh: SymbolHelper, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(sh.Varname, style = MaterialTheme.typography.titleSmall)
            Text(
                buildString {
                    append("0x")
                    append(java.lang.Long.toHexString(sh.Flash_start_address).uppercase())
                    append("  ")
                    append(sh.Length)
                    append(" B")
                    if (sh.CodeBlock != 0) {
                        append("  blok ")
                        append(sh.CodeBlock)
                    }
                },
                style = TechStyle,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            dimensionText(sh),
            style = NumberStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

/** Polska odmiana po liczbie wyników: 1 dopasowanie, 2–4 dopasowania, 5+ dopasowań. */
private fun plDopasowania(n: Int): String {
    val last = n % 10
    val lastTwo = n % 100
    return when {
        n == 1 -> "1 dopasowanie"
        last in 2..4 && lastTwo !in 12..14 -> "$n dopasowania"
        else -> "$n dopasowań"
    }
}

private fun dimensionText(sh: SymbolHelper): String = when {
    sh.Is3D -> "${sh.Y_axis_length}x${sh.X_axis_length} 3D"
    sh.Is2D -> "${sh.Y_axis_length}x${sh.X_axis_length} 2D"
    sh.Is1D -> "${sh.Length / 2} 1D"
    else -> "${sh.Length / 2} wart."
}

/**
 * Polskie nazwy grup skrótów „Tuning". Klucze to stałe z [TuningShortcuts] — to etykiety interfejsu, w odróżnieniu
 * od nazw samych map, które zostają po angielsku, bo służą do wyszukiwania i do porównania z wersją na Windows.
 * Nazwa spoza słownika pokazuje się bez zmian.
 */
private fun tuningGroupPl(group: String): String = when (group) {
    TuningShortcuts.GroupInjection -> "Dawka wtrysku"
    TuningShortcuts.GroupTurbo -> "Doładowanie"
    TuningShortcuts.GroupBip -> "Początek wtrysku (BIP)"
    TuningShortcuts.GroupSwitches -> "Przełączniki"
    else -> group
}
