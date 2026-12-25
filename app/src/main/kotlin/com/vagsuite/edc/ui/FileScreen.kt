package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vagsuite.edc.AppState
import com.vagsuite.edc.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.kline.FastGroup
import vagsuite.model.ChecksumResult
import vagsuite.model.ChecksumResultDetails
import vagsuite.patch.FastDiagPatch
import vagsuite.patch.FastDiagVar
import vagsuite.patch.FastDiagVars
import vagsuite.patch.HotStartFix

/**
 * Ekran wsadu: otwarcie pliku, jego dane, sprawdzenie i poprawienie sum kontrolnych, łatka szybkiej
 * diagnostyki, poprawka gorącego startu i zapis wyniku.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileScreen(state: AppState, onOpen: () -> Unit, onSaveAs: (ByteArray, String) -> Unit) {
    val session = state.session
    val rev = state.revision     // odczytane, żeby ekran przerysował się po edycji

    var checksum by remember { mutableStateOf<ChecksumResultDetails?>(null) }
    var dialog by remember { mutableStateOf<Triple<String, String, (() -> Unit)?>?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 10.dp)) {

        ScreenHeader(
            "Wsad",
            if (session == null) "Nie otwarto żadnego pliku" else session.name,
            trailing = {
                if (session != null && session.isModified) StatusPill("Zmieniony", WarnAmber)
            },
        )

        SectionCard(if (session == null) "Zacznij od wsadu" else "Wsad sterownika") {
            if (session == null) {
                MapSurface(null, Modifier.padding(vertical = 6.dp), height = 200.dp)
                Text(
                    "Otwórz plik .bin ze sterownika EDC15 albo EDC16. Aplikacja znajdzie w nim mapy, sprawdzi sumy " +
                        "kontrolne i pozwoli je edytować. Wsad możesz też odczytać wprost z auta.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrimaryButton(onClick = onOpen) {
                        Text("Otwórz wsad…", style = MaterialTheme.typography.labelLarge)
                    }
                    SoftButton(onClick = { state.goRoot(Screen.Ecu) }) {
                        Text("Odczytaj ze sterownika", style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                val surface = remember(session, rev) { surfaceOf(session) }
                if (surface != null) MapSurface(surface, Modifier.padding(bottom = 12.dp))
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatTile(session.parse.symbols.size.toString(), "mapy", Modifier.weight(1f))
                    StatTile(session.parse.codeBlocks.size.toString(), "bloki kodu", Modifier.weight(1f))
                    StatTile("${session.info.size / 1024}", "kB", Modifier.weight(1f))
                }
                KeyValue("Numer Bosch", session.info.boschNumber.ifBlank { "–" })
                KeyValue("Numer części", session.info.partnumber.ifBlank { "–" })
                KeyValue("Oprogramowanie", session.info.softwareNumber.ifBlank { "–" })
                if (session.info.info.isNotBlank()) {
                    // Opis z nagłówka wsadu — zostaje tak, jak zapisał go Bosch.
                    Text(
                        session.info.info,
                        style = TechStyle,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrimaryButton(onClick = onOpen) { Text("Otwórz…", style = MaterialTheme.typography.labelLarge) }
                    PrimaryButton(
                        onClick = { onSaveAs(session.image.copyOf(), suggestSaveName(session.name)) },
                    ) { Text("Zapisz jako…", style = MaterialTheme.typography.labelLarge) }
                    SoftButton(onClick = { state.go(Screen.MapList) }) {
                        Text("Mapy", style = MaterialTheme.typography.labelLarge)
                    }
                    SoftButton(onClick = { state.go(Screen.Hex(0)) }) {
                        Text("Hex", style = MaterialTheme.typography.labelLarge)
                    }
                    SoftButton(enabled = session.canUndo, onClick = { state.undo() }) {
                        Text(
                            "Cofnij" + (session.undoLabel?.let { ": $it" } ?: ""),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    SoftButton(enabled = session.canRedo, onClick = { state.redo() }) {
                        Text("Ponów", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        if (session != null && session.isEdc16) {
            SectionCard("Plik EDC16", accent = WarnAmber) {
                Text(
                    session.edc16?.label ?: "EDC16",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Parser EDC15 nie dotyka tego pliku \u2014 EDC16 ma inny uk\u0142ad i inny procesor " +
                        "(MPC5xx, big-endian), wi\u0119c jego wynik by\u0142by zbiorem przypadkowych " +
                        "adres\u00F3w. Mapy wczytasz z pliku definicji albo znajdziesz wyszukiwark\u0105.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                SoftButton(
                    onClick = { state.goRoot(Screen.Edc16) },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("Mapy EDC16", style = MaterialTheme.typography.labelLarge) }
            }
        }

        if (session != null) {
            val c = checksum
            SectionCard(
                "Sumy kontrolne",
                trailing = { if (c != null) StatusPill(checksumPill(c), checksumColour(c)) },
            ) {
                if (c == null) {
                    Text("Jeszcze nie sprawdzone.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        checksumText(c),
                        style = MaterialTheme.typography.bodyMedium,
                        color = checksumColour(c),
                    )
                    KeyValue("Układ", c.TypeResult.name)
                    KeyValue(
                        "Wynik",
                        "${c.NumberChecksumsOk} ok / ${c.NumberChecksumsFail} źle z ${c.NumberChecksumsTotal}",
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrimaryButton(enabled = session.supportsChecksumFix, onClick = {
                        state.runJob("Sprawdzanie sum kontrolnych…") {
                            val r = withContext(Dispatchers.Default) { session.verifyChecksums() }
                            checksum = r
                        }
                    }) { Text("Sprawdź", style = MaterialTheme.typography.labelLarge) }
                    PrimaryButton(enabled = session.supportsChecksumFix, onClick = {
                        state.runJob("Poprawianie sum kontrolnych…") {
                            val r = withContext(Dispatchers.Default) { session.fixChecksums("Poprawa sum kontrolnych") }
                            checksum = r
                            state.toast = if (r.CalculationOk) "Sumy kontrolne poprawione"
                            else "Nie udało się poprawić: ${r.CalculationResult.name}"
                        }
                    }) { Text("Popraw", style = MaterialTheme.typography.labelLarge) }
                }
                if (!session.supportsChecksumFix) {
                    Text(
                        "Zrobiona jest wy\u0142\u0105cznie korekcja sum EDC15P. Na pliku EDC16 wpisa\u0142aby " +
                            "wyliczone warto\u015Bci pod adresy EDC15, czyli po cichu uszkodzi\u0142a plik w " +
                            "miejscach bez zwi\u0105zku z sumami \u2014 dlatego te przyciski s\u0105 " +
                            "wy\u0142\u0105czone, a nie udaj\u0105, \u017Ce co\u015B poprawiaj\u0105. " +
                            "Sumy EDC16 popraw narz\u0119dziem, kt\u00F3re ten sterownik obs\u0142uguje, " +
                            "zanim wgrasz plik.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WarnAmber,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    "Zawsze popraw sumy kontrolne przed zapisem zmienionego wsadu do sterownika: EDC15 przy " +
                        "błędnej sumie kontrolnej odmawia przyjęcia wsadu albo działa nieprawidłowo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            SectionCard("Łatki") {
                Text(
                    "Łatka szybkiej diagnostyki dodaje szybką grupę logowania (96), którą ekran danych na żywo " +
                        "odczytuje z pełną prędkością. Obie łatki zmieniają kod, więc po nich trzeba poprawić " +
                        "sumy kontrolne.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SoftButton(onClick = {
                        state.runJob("Sprawdzanie zgodności…") {
                            val r = withContext(Dispatchers.Default) { FastDiagPatch.checkCompatibility(session.image) }
                            dialog = Triple("Łatka szybkiej diagnostyki", r.message, null)
                        }
                    }) { Text("Sprawdź szybką diagnostykę", style = MaterialTheme.typography.labelLarge) }

                    PrimaryButton(onClick = {
                        state.runJob("Nakładanie łatki szybkiej diagnostyki…") {
                            val vars = withContext(Dispatchers.Default) { loadFastDiagVars() }
                            val plan = withContext(Dispatchers.Default) {
                                FastDiagPatch.tryPlan(session.image, vars, continuous = false, fileName = session.name)
                            }
                            if (!plan.success) {
                                dialog = Triple("Łatka szybkiej diagnostyki", plan.message, null)
                            } else {
                                dialog = Triple("Nałożyć łatkę szybkiej diagnostyki?", plan.message) {
                                    dialog = null
                                    state.runJob("Nakładanie łatki…") {
                                        var msg = ""
                                        state.mutate("Łatka szybkiej diagnostyki") { img ->
                                            val res = FastDiagPatch.applyPatch(img, vars, false, session.name)
                                            msg = res.message
                                        }
                                        val fixed = withContext(Dispatchers.Default) { session.fixChecksums("Poprawa sum kontrolnych") }
                                        checksum = fixed
                                        state.toast = msg + " Sumy kontrolne poprawione."
                                        state.reparse()
                                    }
                                }
                            }
                        }
                    }) { Text("Nałóż szybką diagnostykę", style = MaterialTheme.typography.labelLarge) }

                    SoftButton(onClick = {
                        state.runJob("Sprawdzanie łatki…") {
                            val plan = withContext(Dispatchers.Default) { FastDiagPatch.tryRemovalPlan(session.image, session.name) }
                            if (!plan.success) {
                                dialog = Triple("Usunięcie łatki szybkiej diagnostyki", plan.message, null)
                            } else {
                                dialog = Triple("Usunąć łatkę szybkiej diagnostyki?", plan.message) {
                                    dialog = null
                                    state.runJob("Usuwanie…") {
                                        var msg = ""
                                        state.mutate("Usunięcie łatki szybkiej diagnostyki") { img ->
                                            msg = FastDiagPatch.removePatch(img, session.name).message
                                        }
                                        checksum = withContext(Dispatchers.Default) { session.fixChecksums("Poprawa sum kontrolnych") }
                                        state.toast = msg + " Sumy kontrolne poprawione."
                                        state.reparse()
                                    }
                                }
                            }
                        }
                    }) { Text("Usuń szybką diagnostykę", style = MaterialTheme.typography.labelLarge) }

                    PrimaryButton(onClick = {
                        state.runJob("Sprawdzanie map gorącego startu…") {
                            val preview = withContext(Dispatchers.Default) {
                                HotStartFix.apply(session.image.copyOf(), session.parse.symbols)
                            }
                            if (!preview.success || preview.nothingToChange) {
                                dialog = Triple("Poprawka gorącego startu", preview.message, null)
                            } else {
                                dialog = Triple("Nałożyć poprawkę gorącego startu?", preview.message) {
                                    dialog = null
                                    state.runJob("Nakładanie łatki…") {
                                        var msg = ""
                                        state.mutate("Poprawka gorącego startu") { img ->
                                            msg = HotStartFix.apply(img, session.parse.symbols).message
                                        }
                                        checksum = withContext(Dispatchers.Default) { session.fixChecksums("Poprawa sum kontrolnych") }
                                        state.toast = msg + " Sumy kontrolne poprawione."
                                    }
                                }
                            }
                        }
                    }) { Text("Poprawka gorącego startu", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }

    val d = dialog
    if (d != null) {
        ConfirmDialog(
            title = d.first,
            message = d.second,
            confirmLabel = if (d.third != null) "Zastosuj" else "OK",
            dismissLabel = if (d.third != null) "Anuluj" else null,
            destructive = d.third != null,
            onConfirm = { d.third?.invoke() ?: run { dialog = null } },
            onDismiss = { dialog = null },
        )
    }
}

private fun checksumColour(c: ChecksumResultDetails): androidx.compose.ui.graphics.Color =
    when (c.CalculationResult) {
        ChecksumResult.ChecksumOK -> OkGreen
        ChecksumResult.ChecksumFail -> FailRed
        else -> WarnAmber
    }

/** Krótki stan dla plakietki w nagłówku sekcji — ma się mieścić obok tytułu. */
private fun checksumPill(c: ChecksumResultDetails): String = when (c.CalculationResult) {
    ChecksumResult.ChecksumOK -> "Sumy OK"
    ChecksumResult.ChecksumFail -> "Błąd sum"
    ChecksumResult.ChecksumTypeError -> "Błąd układu"
    ChecksumResult.ChecksumTypeUnknown -> "Nieznany typ"
}

private fun checksumText(c: ChecksumResultDetails): String = when (c.CalculationResult) {
    ChecksumResult.ChecksumOK -> "Wszystkie sumy kontrolne są poprawne."
    ChecksumResult.ChecksumFail -> "Co najmniej jedna suma kontrolna się nie zgadza."
    ChecksumResult.ChecksumTypeError -> "Układ sum kontrolnych został rozpoznany, ale nie dało się go przetworzyć."
    ChecksumResult.ChecksumTypeUnknown -> "Nieznany układ sum kontrolnych: ten wsad nie jest obsługiwanym typem EDC15P."
}

private fun suggestSaveName(name: String): String {
    val base = name.substringBeforeLast('.', name)
    return "$base-edited.bin"
}

/**
 * Lista zmiennych, z której łatka szybkiej diagnostyki buduje swój kod. Ten sam plik, którego szuka wersja na
 * Windows (fastdiag_vars.txt), jest w aplikacji, a odczyt na żywo dekoduje grupę 96 wg tej samej listy.
 */
private fun loadFastDiagVars(): FastDiagVars {
    val fg: FastGroup = FastGroup.Load()
    val vars = fg.Vars.map { FastDiagVar(it.Group, it.Address, it.Word) }
    return FastDiagVars(fg.Numbers.toList(), vars)
}
