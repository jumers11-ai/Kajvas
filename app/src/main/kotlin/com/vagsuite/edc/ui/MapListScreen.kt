package com.vagsuite.edc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.Screen
import vagsuite.map.SymbolList
import vagsuite.map.TuningCodeBlocks
import vagsuite.map.TuningShortcuts
import vagsuite.model.SymbolHelper

/**
 * The map browser: the Tuning shortcuts of the Windows ribbon at the top, then every map of the file grouped by
 * category, with a search box and a code-block filter. Tapping a map opens the editor.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapListScreen(state: AppState) {
    val session = state.session
    val rev = state.revision

    if (session == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Open an ECU image on the File screen first.")
        }
        return
    }

    val symbols = session.parse.symbols
    val codeBlocks = session.parse.codeBlocks

    var query by remember { mutableStateOf("") }
    var filterCodeBlock by remember(rev) { mutableStateOf<Int?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    // Hidden maps a Tuning button opened in this session stay visible, exactly as the Windows app does.
    val revealed = remember(rev) { mutableStateListOf<SymbolHelper>() }
    var expanded by remember(rev) { mutableStateOf<Set<String>>(emptySet()) }

    val isHidden: (SymbolHelper) -> Boolean =
        if (showHidden) ({ _: SymbolHelper -> false }) else state.isHidden

    val blockIds = remember(rev) { SymbolList.codeBlocksIn(symbols) }

    fun open(sh: SymbolHelper) {
        state.go(Screen.MapEditor(sh.Varname, sh.Flash_start_address))
    }

    // Both lists are built here, in the composable body: LazyColumn's content lambda is a plain LazyListScope
    // receiver, so `remember` cannot be called inside it. `revealed.size` is part of the key because a Tuning
    // shortcut un-hiding a map has to show up in the list and in the search results.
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

        // ---------------- tuning shortcuts
        item {
            SectionCard("Tuning") {
                val shortcutGroups = remember(rev, state.tuningCodeBlock) {
                    TuningShortcuts.groupNames(symbols, state.tuningCodeBlock)
                }
                if (codeBlocks.size > 1) {
                    Text(
                        "Code block: " + TuningCodeBlocks.describe(state.tuningCodeBlock, codeBlocks),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (cb in TuningCodeBlocks.ids(codeBlocks)) {
                            FilterChip(
                                selected = cb == state.tuningCodeBlock,
                                onClick = { state.setTuningCodeBlock(cb) },
                                label = { Text(if (cb == 0) "all" else "block $cb") },
                            )
                        }
                    }
                }
                for (g in shortcutGroups) {
                    Text(g, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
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
                                label = { Text(sc.label, fontSize = 12.sp) },
                            )
                        }
                    }
                }
                if (shortcutGroups.isEmpty()) Text("This file has no maps the tuning shortcuts know.", fontSize = 12.sp)
            }
        }

        // ---------------- search + filters
        item {
            SectionCard("All maps (${symbols.size})") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search name, description, address…") },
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
                        label = { Text("all blocks") },
                    )
                    for (cb in blockIds) {
                        FilterChip(
                            selected = filterCodeBlock == cb,
                            onClick = { filterCodeBlock = cb },
                            label = { Text("block $cb") },
                        )
                    }
                    FilterChip(
                        selected = showHidden,
                        onClick = { showHidden = !showHidden },
                        label = { Text("show hidden") },
                    )
                }
            }
        }

        // ---------------- the list itself
        if (query.isNotBlank()) {
            item {
                Text(
                    "${hits.size} match" + if (hits.size == 1) "" else "es",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 2.dp),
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
                            .clickable {
                                expanded = if (isOpen) {
                                    // collapsing: remember every other category's current state explicitly
                                    groups.filter { it !== group && (expanded.contains(it.category) || (expanded.isEmpty() && it.expandedByDefault)) }
                                        .map { it.category }.toSet()
                                } else {
                                    expanded + group.category
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            (if (isOpen) "▾ " else "▸ ") + group.category,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Text("${group.count}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Divider()
                }
                if (isOpen) {
                    for (sub in group.subgroups) {
                        if (group.subgroups.size > 1 || sub.subcategory.isNotBlank()) {
                            item {
                                Text(
                                    sub.subcategory,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 22.dp, top = 6.dp, bottom = 2.dp),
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
                TextButton(onClick = { state.go(Screen.Files) }) { Text("File & checksums") }
                TextButton(onClick = { state.go(Screen.Hex(0)) }) { Text("Hex") }
            }
        }
    }
}

/** One map in the list: name, dimensions, address and code block. */
@Composable
private fun MapRow(sh: SymbolHelper, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 26.dp, end = 16.dp, top = 7.dp, bottom = 7.dp),
    ) {
        Text(sh.Varname, fontSize = 13.sp)
        Text(
            buildString {
                append(dimensionText(sh))
                append("   0x")
                append(java.lang.Long.toHexString(sh.Flash_start_address).uppercase())
                append("   ")
                append(sh.Length)
                append(" B")
                if (sh.CodeBlock != 0) {
                    append("   block ")
                    append(sh.CodeBlock)
                }
            },
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = Color(0xFF8AA4B8),
        )
    }
    Divider(color = Color(0x14FFFFFF))
}

private fun dimensionText(sh: SymbolHelper): String = when {
    sh.Is3D -> "${sh.Y_axis_length}x${sh.X_axis_length} 3D"
    sh.Is2D -> "${sh.Y_axis_length}x${sh.X_axis_length} 2D"
    sh.Is1D -> "${sh.Length / 2} 1D"
    else -> "${sh.Length / 2} values"
}
