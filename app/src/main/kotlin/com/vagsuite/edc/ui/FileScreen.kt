package com.vagsuite.edc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * The file screen: open an image, see what it is, check and correct its checksums, apply the fast-diag and
 * hot-start patches, and save the result.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileScreen(state: AppState, onOpen: () -> Unit, onSaveAs: (ByteArray, String) -> Unit) {
    val session = state.session
    val rev = state.revision     // read so the screen recomposes after an edit

    var checksum by remember { mutableStateOf<ChecksumResultDetails?>(null) }
    var dialog by remember { mutableStateOf<Triple<String, String, (() -> Unit)?>?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        SectionCard("ECU image") {
            if (session == null) {
                Text(
                    "No file open. Open a 512 KB EDC15P image (.bin), or read one from the ECU on the ECU screen.",
                    fontSize = 13.sp,
                )
                Button(onClick = onOpen, modifier = Modifier.padding(top = 10.dp)) { Text("Open image…") }
            } else {
                KeyValue("File", session.name, mono = false)
                KeyValue("Size", "${session.info.size} bytes (0x%X)".format(session.info.size))
                KeyValue("Bosch number", session.info.boschNumber.ifBlank { "-" })
                KeyValue("Part number", session.info.partnumber.ifBlank { "-" })
                KeyValue("Software number", session.info.softwareNumber.ifBlank { "-" })
                KeyValue("Maps found", session.parse.symbols.size.toString())
                KeyValue("Code blocks", session.parse.codeBlocks.size.toString())
                KeyValue("Modified", if (session.isModified) "yes" else "no")
                if (session.info.info.isNotBlank()) {
                    Text(
                        session.info.info,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = onOpen) { Text("Open…") }
                    Button(
                        onClick = { onSaveAs(session.image.copyOf(), suggestSaveName(session.name)) },
                    ) { Text("Save as…") }
                    OutlinedButton(onClick = { state.go(Screen.MapList) }) { Text("Maps") }
                    OutlinedButton(onClick = { state.go(Screen.Hex(0)) }) { Text("Hex") }
                    OutlinedButton(enabled = session.canUndo, onClick = { state.undo() }) {
                        Text("Undo" + (session.undoLabel?.let { ": $it" } ?: ""))
                    }
                    OutlinedButton(enabled = session.canRedo, onClick = { state.redo() }) { Text("Redo") }
                }
            }
        }

        if (session != null) {
            SectionCard("Checksums") {
                val c = checksum
                if (c == null) {
                    Text("Not checked yet.", fontSize = 13.sp)
                } else {
                    val colour = when {
                        c.CalculationResult == ChecksumResult.ChecksumOK -> OkGreen
                        c.CalculationResult == ChecksumResult.ChecksumFail -> FailRed
                        else -> WarnAmber
                    }
                    Text(checksumText(c), color = colour, fontSize = 13.sp)
                    KeyValue("Type", c.TypeResult.name)
                    KeyValue("Checksums", "${c.NumberChecksumsOk} ok / ${c.NumberChecksumsFail} bad of ${c.NumberChecksumsTotal}")
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = {
                        state.runJob("Checking the checksums…") {
                            val r = withContext(Dispatchers.Default) { session.verifyChecksums() }
                            checksum = r
                        }
                    }) { Text("Verify") }
                    Button(onClick = {
                        state.runJob("Correcting the checksums…") {
                            val r = withContext(Dispatchers.Default) { session.fixChecksums() }
                            checksum = r
                            state.toast = if (r.CalculationOk) "Checksums corrected" else "Could not correct: ${r.CalculationResult.name}"
                        }
                    }) { Text("Correct") }
                }
                Text(
                    "Always correct the checksums before writing an edited image to the ECU: EDC15 refuses or " +
                        "misbehaves on a bad checksum.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            SectionCard("Patches") {
                Text(
                    "The fast-diag patch adds the fast logging group (96) the live screen reads at full speed. " +
                        "Both patches change the code, so the checksums must be corrected afterwards.",
                    fontSize = 12.sp,
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = {
                        state.runJob("Checking compatibility…") {
                            val r = withContext(Dispatchers.Default) { FastDiagPatch.checkCompatibility(session.image) }
                            dialog = Triple("Fast diag patch", r.message, null)
                        }
                    }) { Text("Check fast diag") }

                    Button(onClick = {
                        state.runJob("Applying the fast diag patch…") {
                            val vars = withContext(Dispatchers.Default) { loadFastDiagVars() }
                            val plan = withContext(Dispatchers.Default) {
                                FastDiagPatch.tryPlan(session.image, vars, continuous = false, fileName = session.name)
                            }
                            if (!plan.success) {
                                dialog = Triple("Fast diag patch", plan.message, null)
                            } else {
                                dialog = Triple("Apply the fast diag patch?", plan.message) {
                                    dialog = null
                                    state.runJob("Patching…") {
                                        var msg = ""
                                        state.mutate("Fast diag patch") { img ->
                                            val res = FastDiagPatch.applyPatch(img, vars, false, session.name)
                                            msg = res.message
                                        }
                                        val fixed = withContext(Dispatchers.Default) { session.fixChecksums() }
                                        checksum = fixed
                                        state.toast = msg + " Checksums corrected."
                                        state.reparse()
                                    }
                                }
                            }
                        }
                    }) { Text("Apply fast diag") }

                    OutlinedButton(onClick = {
                        state.runJob("Checking the patch…") {
                            val plan = withContext(Dispatchers.Default) { FastDiagPatch.tryRemovalPlan(session.image, session.name) }
                            if (!plan.success) {
                                dialog = Triple("Remove fast diag patch", plan.message, null)
                            } else {
                                dialog = Triple("Remove the fast diag patch?", plan.message) {
                                    dialog = null
                                    state.runJob("Removing…") {
                                        var msg = ""
                                        state.mutate("Remove fast diag patch") { img ->
                                            msg = FastDiagPatch.removePatch(img, session.name).message
                                        }
                                        checksum = withContext(Dispatchers.Default) { session.fixChecksums() }
                                        state.toast = msg + " Checksums corrected."
                                        state.reparse()
                                    }
                                }
                            }
                        }
                    }) { Text("Remove fast diag") }

                    Button(onClick = {
                        state.runJob("Checking the hot-start maps…") {
                            val preview = withContext(Dispatchers.Default) {
                                HotStartFix.apply(session.image.copyOf(), session.parse.symbols)
                            }
                            if (!preview.success || preview.nothingToChange) {
                                dialog = Triple("Hot start fix", preview.message, null)
                            } else {
                                dialog = Triple("Apply the hot start fix?", preview.message) {
                                    dialog = null
                                    state.runJob("Patching…") {
                                        var msg = ""
                                        state.mutate("Hot start fix") { img ->
                                            msg = HotStartFix.apply(img, session.parse.symbols).message
                                        }
                                        checksum = withContext(Dispatchers.Default) { session.fixChecksums() }
                                        state.toast = msg + " Checksums corrected."
                                    }
                                }
                            }
                        }
                    }) { Text("Hot start fix") }
                }
            }
        }
    }

    val d = dialog
    if (d != null) {
        ConfirmDialog(
            title = d.first,
            message = d.second,
            confirmLabel = if (d.third != null) "Apply" else "OK",
            dismissLabel = if (d.third != null) "Cancel" else null,
            destructive = d.third != null,
            onConfirm = { d.third?.invoke() ?: run { dialog = null } },
            onDismiss = { dialog = null },
        )
    }
}

private fun checksumText(c: ChecksumResultDetails): String = when (c.CalculationResult) {
    ChecksumResult.ChecksumOK -> "All checksums are correct."
    ChecksumResult.ChecksumFail -> "At least one checksum does not match."
    ChecksumResult.ChecksumTypeError -> "The checksum layout was recognised but could not be processed."
    ChecksumResult.ChecksumTypeUnknown -> "Unknown checksum layout: this image is not a supported EDC15P type."
}

private fun suggestSaveName(name: String): String {
    val base = name.substringBeforeLast('.', name)
    return "$base-edited.bin"
}

/**
 * The variable list the fast-diag patch builds its code from. The same file the Windows app looks for
 * (fastdiag_vars.txt) ships inside the app, and the live reader decodes group 96 with the same list.
 */
private fun loadFastDiagVars(): FastDiagVars {
    val fg: FastGroup = FastGroup.Load()
    val vars = fg.Vars.map { FastDiagVar(it.Group, it.Address, it.Word) }
    return FastDiagVars(fg.Numbers.toList(), vars)
}
