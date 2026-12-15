package com.vagsuite.edc.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.vagsuite.edc.AppState
import com.vagsuite.edc.FlashPrompt
import com.vagsuite.edc.FlashStatus
import com.vagsuite.edc.KeepAliveService
import com.vagsuite.edc.usb.UsbConnector
import com.vagsuite.edc.usb.UsbSerialTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import vagsuite.flash.CallbackLog
import vagsuite.flash.Edc15FlashTester
import vagsuite.flash.Edc15FlashVM
import vagsuite.flash.ILog
import vagsuite.flash.KwpCommon
import vagsuite.flash.QuietLog
import vagsuite.parser.Edc15pParser
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The size an EDC15 external flash image must have. A file of any other size is not a full flash image and
 * cannot be checksum-checked at all, so it is refused here as well as in [Edc15FlashTester.LoadEdc15Flash].
 */
private const val EcuFlashBytes = 0x80000

/** Seconds the ECU is left without power in the ignition off / on cycle (C# IgnitionBar.OffSeconds). */
private const val EcuIgnitionOffSeconds = 5

/**
 * How long a question may wait for an answer before the job gives up on it. Generous, because the user may be
 * reading the message or have the screen off; bounded, because a parked K-line thread holds the port, the
 * foreground service and its six-hour wake lock.
 */
private const val EcuPromptTimeoutMinutes = 10L

/**
 * The ECU screen: reads the 512 KB EDC15 flash over the KKL cable and writes an image back — the Android
 * counterpart of the Windows app's `frmEcuFlash`, driving [Edc15FlashTester] in-process instead of kw1281.exe.
 *
 * Everything that touches the cable runs on [Dispatchers.IO]; the core's log lines, progress percentages and
 * prompts are handed to the UI through the queues in `state.flash` and turned into Compose state by one pump
 * coroutine on the main thread, so no Compose state is ever written from the K-line thread. All of that job
 * state lives in `state.flash` rather than here, so an activity recreation mid-write reattaches to the
 * running job instead of showing a dead screen with an unusable Stop button — see `FlashJob`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EcuScreen(state: AppState, onSaveDump: (ByteArray, String) -> Unit) {
    val context = LocalContext.current

    // A write must stay visible: with the screen off the user has no progress, no Stop button and no sign that
    // the ECU is mid-erase, which is exactly when someone unplugs the cable. Released as soon as the job ends.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(state.flash.running) {
        view.keepScreenOn = state.flash.running
        onDispose { view.keepScreenOn = false }
    }
    val j = state.flash
    val session = state.session

    val variants = listOf(
        Edc15FlashVM.Variant.P, Edc15FlashVM.Variant.V, Edc15FlashVM.Variant.VM, Edc15FlashVM.Variant.Auto,
    )
    val variantNames = listOf("EDC15P", "EDC15V", "EDC15VM", "Auto (try P, V, VM)")
    val speeds = listOf(
        Edc15FlashVM.FlashSpeed.Low, Edc15FlashVM.FlashSpeed.Medium,
        Edc15FlashVM.FlashSpeed.High, Edc15FlashVM.FlashSpeed.Turbo,
    )
    val speedNames = listOf("low (10400)", "medium (38400)", "high (124800)", "turbo (250000)")

    var refreshTick by remember { mutableStateOf(0) }
    val devices = remember(refreshTick) {
        runCatching { UsbConnector.describeDevices(context) }.getOrElse { emptyList() }
    }

    // The ongoing notification this screen promises is only shown if the user let us post it. The
    // foreground service itself does not need the permission, so the job is never gated on it.
    var notifyGranted by remember { mutableStateOf(ecuMayPostNotifications(context)) }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifyGranted = granted
    }
    LaunchedEffect(Unit) {
        if (!notifyGranted) notifyLauncher.launch("android.permission.POST_NOTIFICATIONS")
    }

    // ---- the pump: the only place that moves worker output into Compose state
    LaunchedEffect(Unit) {
        while (true) {
            var line = j.lines.poll()
            while (line != null) {
                val trimmed = line.trim()
                val pct = ecuPercentOf(trimmed)
                // The core reports progress as bare "42%" lines (C# OnOutput): they drive the bar
                // instead of filling the log.
                if (pct >= 0) j.percent = pct else state.logLine(line, error = ecuLineIsFailure(trimmed))
                line = j.lines.poll()
            }
            if (j.dismissPrompt.getAndSet(false)) {
                j.prompts.clear()
                j.prompt = null
            }
            if (j.prompt == null) j.prompts.poll()?.let { j.prompt = it }
            j.correctedImage.getAndSet(null)?.let { j.correctedBytes = it }
            if (j.running) j.elapsedMs = System.currentTimeMillis() - j.startedAtMs
            delay(100)
        }
    }

    // The ignition off / on cycle after a finished job, as MPPS does it (C# IgnitionBar).
    var ignitionLeft by remember { mutableStateOf(EcuIgnitionOffSeconds) }
    LaunchedEffect(j.ignitionStep) {
        if (j.ignitionStep == 2) {
            ignitionLeft = EcuIgnitionOffSeconds
            while (ignitionLeft > 0) {
                delay(1000)
                ignitionLeft -= 1
            }
            j.ignitionStep = 3
        }
    }

    // An adapter was unplugged while an index past the end was selected.
    LaunchedEffect(devices.size) {
        if (j.deviceIndex >= devices.size) j.deviceIndex = 0
    }

    /**
     * Publishes a question and parks the calling (K-line) thread until the dialog answers it. On timeout the
     * stop flag is set before answering "no": the core checks it at the top of its first connect attempt, so
     * an unanswered checksum prompt cannot turn into a silent write of the file as-is.
     */
    fun askOnUi(title: String, message: String, confirm: String, dismiss: String): Boolean {
        val reply = ArrayBlockingQueue<Boolean>(1)
        j.prompts.add(FlashPrompt(title, message, confirm, dismiss, destructive = true) { reply.offer(it) })
        val answer = reply.poll(EcuPromptTimeoutMinutes, TimeUnit.MINUTES)
        if (answer == null) {
            // Returning false here would be ambiguous: the core reads a false from confirmChecksumCorrection as
            // "the user chose to write the file unchanged" and carries on. An unanswered prompt must end the job
            // instead, and the stale dialog has to go, or it would block every later prompt including Stop.
            j.stopRequested.set(true)
            j.dismissPrompt.set(true)
            j.lines.add(
                "No answer to \"$title\" within $EcuPromptTimeoutMinutes minutes: stopped before anything " +
                    "was written to the ECU."
            )
            throw java.io.InterruptedIOException(
                "No answer to \"$title\" — stopped before anything was written to the ECU."
            )
        }
        return answer
    }

    /** Publishes a warning the user must see but that the core does not act on; does not block the job. */
    fun warnOnUi(title: String, message: String) {
        j.prompts.add(FlashPrompt(title, message, "OK", null, false) { })
    }

    /** Publishes a question the screen itself asks; [action] runs only if the user confirms it. */
    fun confirmOnUi(title: String, message: String, confirm: String, dismiss: String, action: () -> Unit) {
        j.prompts.add(FlashPrompt(title, message, confirm, dismiss, destructive = true) { if (it) action() })
    }

    val log: ILog = remember(j.verboseLog) {
        val sink: (String) -> Unit = { line ->
            // Latched on the worker thread, not in the pump: a write that fails has to know this the moment
            // it is caught, which can be before the pump has drained the queue.
            if (ecuIsPointOfNoReturn(line)) j.pastPointOfNoReturn = true
            j.lines.add(line)
        }
        // Verbose = the C# "Debug" tick: every trace line. Off, QuietLog drops the same wake-up / block
        // traffic the Windows log hid, so the interesting lines are not buried.
        if (j.verboseLog) CallbackLog(sink) else QuietLog(sink)
    }

    /**
     * Opens the cable, runs [block] against a fresh [Edc15FlashTester] and always closes the port again.
     * The foreground service and its wake lock are held for the whole session so a sleeping phone cannot kill
     * a running write — and nothing touches the ECU until the service is confirmed to be in the foreground.
     */
    suspend fun <T> withCable(keepAliveText: String, block: (Edc15FlashTester) -> T): T =
        withContext(Dispatchers.IO) {
            // Ask for the cable's permission first. Besides being needed to open the port, the call itself is
            // what lets a connectedDevice foreground service start on Android 14+; without it the service below
            // is refused and the job would fail with a message about notifications instead of about the cable.
            UsbConnector.ensurePermission(context, deviceIndex = j.deviceIndex)?.let { throw java.io.IOException(it) }
            val problem = KeepAliveService.startAndAwait(context, keepAliveText)
            if (problem != null) {
                // It may still have reached the foreground just after the wait expired; stopping it here is what
                // releases the 6-hour wake lock, since the finally below is not entered on this path.
                KeepAliveService.stop(context)
                throw java.io.IOException(
                    "The foreground service that keeps this job alive did not start ($problem). Nothing was " +
                        "sent to the ECU: without it Android may kill the app in the middle of a write. " +
                        "Allow notifications for VAGEDCSuite+ and try again."
                )
            }
            try {
                // Cable-level notes (latency timer, DTR/RTS, buffer purge) belong in the same log as the
                // protocol, because they explain a slow or failing link. Passed in at construction: the latency
                // warning is raised while the port is being opened, before any later assignment would take effect.
                val transport = UsbConnector.open(
                    context,
                    deviceIndex = j.deviceIndex,
                    note = { note -> j.lines.add(note) },
                )
                try {
                    block(Edc15FlashTester(KwpCommon(transport), log))
                } finally {
                    try { transport.close() } catch (_: Exception) { }
                }
            } finally {
                KeepAliveService.stop(context)
            }
        }

    fun beginJob(label: String, isWrite: Boolean) {
        j.stopRequested.set(false)
        j.pastPointOfNoReturn = false
        j.percent = 0
        j.startedAtMs = System.currentTimeMillis()
        j.elapsedMs = 0
        j.running = true
        j.isWrite = isWrite
        j.ignitionStep = 0
        if (isWrite) {
            // A correction belongs to one write; stale bytes must not be offered as "what was written".
            j.correctedBytes = null
            j.correctedImage.set(null)
            j.correctedWritten = false
        }
        j.status = if (isWrite) "$label in progress: do not unplug the cable or turn the ignition off."
        else "$label in progress…"
        j.statusKind = if (isWrite) FlashStatus.Warn else FlashStatus.Normal
        state.logLine(label)
    }

    fun startRead() {
        val name = suggestEcuReadName()
        state.runJob("Reading the ECU flash…") {
            beginJob("Read", isWrite = false)
            try {
                val bytes = withCable("Reading the ECU flash — do not unplug anything") { tester ->
                    tester.DumpEdc15Flash(
                        variant = variants[j.variantIndex],
                        filename = name,
                        onChecksumWarning = { message ->
                            // Informational only (see DumpEdc15Flash's KDoc): the read already finished,
                            // so show it but never block the session or retry by ourselves.
                            warnOnUi("The read may be corrupted", message)
                        },
                        isStopRequested = { j.stopRequested.get() },
                        flashSpeed = speeds[j.speedIndex],
                        // The ECU type chooses the security key answered to a real seed (recovery mode);
                        // Auto is not a key and leaves the connect variant's key in place.
                        keyVariant = variants[j.variantIndex],
                        forceRecovery = j.forceRecovery,
                    )
                }
                // Identity matters: AppState marks the dump saved by comparing the array it wrote with this
                // one, so it is handed on without copying.
                state.pendingDump = bytes
                j.dumpName = name
                // What ECU this image came from, so a later write can refuse a file from another one.
                val parser = Edc15pParser()
                val ident = withContext(Dispatchers.Default) {
                    runCatching { parser.extractBoschPartnumber(bytes) }.getOrDefault("") to
                        runCatching { parser.extractSoftwareNumber(bytes) }.getOrDefault("")
                }
                j.dumpBosch = ident.first
                j.dumpSoftware = ident.second
                j.percent = 100
                j.status = "Read done: ${bytes.size} bytes. Save it before anything else."
                j.statusKind = FlashStatus.Ok
                j.ignitionJob = "Read"
                j.ignitionStep = 1
            } catch (e: Exception) {
                j.status = "Read failed: see the log (tick Verbose and retry for the full trace)."
                j.statusKind = FlashStatus.Fail
                throw e
            } finally {
                j.running = false
                j.isWrite = false
            }
        }
    }

    fun startWrite(image: ByteArray, name: String) {
        state.runJob("Writing the ECU flash…") {
            beginJob("Write", isWrite = true)
            try {
                withCable("Writing the ECU flash — do not unplug anything") { tester ->
                    tester.LoadEdc15Flash(
                        variant = variants[j.variantIndex],
                        image = image,
                        confirmChecksumCorrection = { message ->
                            // The two choices the core itself offers, and nothing else: correct the
                            // checksums, or write the file exactly as it is. Never answered for the user.
                            askOnUi("Checksums do not match", message, "Correct and write", "Write as-is")
                        },
                        isStopRequested = { j.stopRequested.get() },
                        forceFullWrite = j.forceFullWrite,
                        flashSpeed = speeds[j.speedIndex],
                        // Only the per-sector paths can verify; the UI disables the toggle for a full
                        // write, and this keeps the call honest about what will actually happen.
                        verify = j.verify && !j.forceFullWrite,
                        // Never pre-authorized: an unverifiable file is only written after the user has
                        // seen the core's own reason and said yes to it.
                        allowUnverifiedChecksum = false,
                        confirmWriteUnverified = {
                            askOnUi(
                                "This file cannot be verified",
                                "The checksum layout of $name is not one this app recognizes, so it can be " +
                                    "neither checked nor corrected and might not be a valid EDC15 flash image " +
                                    "at all.\n\nWrite it to the ECU anyway?",
                                "Write unverified", "Cancel",
                            )
                        },
                        keyVariant = variants[j.variantIndex],
                        forceRecovery = j.forceRecovery,
                        filename = name,
                        onImageCorrected = { corrected -> j.correctedImage.set(corrected) },
                    )
                }
                j.percent = 100
                j.status = "Write done."
                j.statusKind = FlashStatus.Ok
                j.writeIncomplete = false
                if (j.correctedBytes != null || j.correctedImage.get() != null) j.correctedWritten = true
                j.ignitionJob = "Write"
                j.ignitionStep = 1
            } catch (e: Exception) {
                if (j.pastPointOfNoReturn) {
                    // Erasing had begun, so what is in the ECU now is neither the old image nor the new one.
                    j.writeIncomplete = true
                    j.status = "Write failed after the erase began: the ECU flash is incomplete."
                } else {
                    j.status = "Write failed: see the log (tick Verbose and retry for the full trace)."
                }
                j.statusKind = FlashStatus.Fail
                throw e
            } finally {
                j.running = false
                j.isWrite = false
            }
        }
    }

    fun confirmWrite() {
        val s = session
        if (s == null) {
            state.toast = "No file is open: open a 512 KB EDC15 image, or read one from the ECU first."
            return
        }
        if (s.image.size != EcuFlashBytes) {
            state.toast = "${s.name} is ${s.image.size / 1024} KB; only 512 KB EDC15 flash files can be written."
            return
        }
        if (!state.pendingDumpSaved && !j.backupAcknowledged) {
            state.toast = "Read the ECU and save that .bin first, or tick the backup confirmation."
            return
        }
        // A file from a different ECU is the classic way to brick one, and the parser already knows both
        // identities when this session read the ECU: refuse, don't warn.
        val mismatch = ecuIdentMismatch(
            j.dumpBosch, j.dumpSoftware, s.info.boschNumber, s.info.softwareNumber,
        )
        if (mismatch != null) {
            warnOnUi("That file is from another ECU", mismatch)
            return
        }
        // Copy the image now: the confirmation is answered later, and nothing must be able to edit the
        // bytes between the question and the write.
        val image = s.image.copyOf()
        val name = s.name
        confirmOnUi(
            "Write the ECU?",
            "Write $name into the ECU?\n\n" +
                "- Read the ECU and keep that .bin first, if not done yet.\n" +
                "- Battery charged or on a charger, ignition on, engine off, lights and fan off.\n" +
                "- Keep the phone on its charger and do not unplug the OTG adapter or the cable.\n" +
                "- Do not unplug the cable or turn the ignition off until it is done: an interrupted " +
                "write needs the ECU opened and put in boot mode to recover.",
            "Write the ECU", "Cancel",
        ) { startWrite(image, name) }
    }

    val busy = state.busy != null || j.running
    val statusColor = when (j.statusKind) {
        FlashStatus.Warn -> WarnAmber
        FlashStatus.Ok -> OkGreen
        FlashStatus.Fail -> FailRed
        FlashStatus.Normal -> MaterialTheme.colorScheme.onSurface
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {

        SectionCard("Cable") {
            if (devices.isEmpty()) {
                Text(
                    "No USB serial adapter attached. Plug the KKL cable in through an OTG adapter, then Refresh.",
                    fontSize = 13.sp,
                    color = WarnAmber,
                )
            } else {
                devices.forEachIndexed { i, d ->
                    Text(
                        (if (devices.size > 1 && i == j.deviceIndex) "> " else "") + d,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (devices.size > 1) {
                    // More than one adapter: which one is the KKL cable is the user's call, not ours.
                    EcuChoice("Adapter", devices, j.deviceIndex.coerceIn(0, devices.size - 1), !busy) {
                        j.deviceIndex = it
                    }
                }
            }
            if (!notifyGranted) {
                Text(
                    "Notifications are off, so the ongoing \"K-line session\" notification will not be visible. " +
                        "The job still runs; allow notifications to be able to see it.",
                    fontSize = 11.sp,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            OutlinedButton(
                enabled = !busy,
                onClick = { refreshTick += 1 },
                modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp),
            ) { Text("Refresh") }
        }

        SectionCard("Options") {
            EcuChoice("ECU type", variantNames, j.variantIndex, !busy) { j.variantIndex = it }
            EcuChoice("Link speed", speedNames, j.speedIndex, !busy) { j.speedIndex = it }
            Text(
                "Link speed of the flash loader. Recovery mode forces the KWP2000 wake-up at 10400 baud for an " +
                    "ECU stuck in its boot stub; a normal speed already detects recovery by itself.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            EcuToggle("Force full write (whole-chip erase, every chunk)", j.forceFullWrite, !busy) {
                j.forceFullWrite = it
            }
            EcuToggle("Force recovery mode (ECU in its boot stub)", j.forceRecovery, !busy) { j.forceRecovery = it }
            EcuToggle("Verify written sectors", j.verify && !j.forceFullWrite, !busy && !j.forceFullWrite) {
                j.verify = it
            }
            if (j.forceFullWrite) {
                Text(
                    "A full write erases the whole chip and writes it back through the whole-chip loader, which " +
                        "has no verify step — only the per-sector write can verify.",
                    fontSize = 11.sp,
                    color = WarnAmber,
                )
            }
            EcuToggle("Verbose log (every trace line)", j.verboseLog, !busy) { j.verboseLog = it }
        }

        SectionCard("Read / write") {
            Text(j.status, fontSize = 13.sp, color = statusColor)
            EcuProgressBar(j.percent, Modifier.padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${j.percent} %", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Text(ecuElapsedText(j.elapsedMs), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
            if (!state.pendingDumpSaved) {
                EcuToggle("I have a backup of the original image", j.backupAcknowledged, !busy) {
                    j.backupAcknowledged = it
                }
                Text(
                    "A write is only offered once this session's read has been saved to a file, or you confirm " +
                        "that a backup of the ECU's original image exists.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    enabled = !busy && devices.isNotEmpty(),
                    onClick = { startRead() },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Read ECU…") }
                Button(
                    enabled = !busy && devices.isNotEmpty(),
                    onClick = { confirmWrite() },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Write ECU…") }
                OutlinedButton(
                    enabled = j.running,
                    onClick = {
                        if (j.isWrite) {
                            // The Windows panel simply refused to stop a write. Here the core's own stop
                            // points are honoured, but the user must first be told what stopping costs.
                            confirmOnUi(
                                "Stop the write?",
                                "The write only stops where the loader can stop safely, so it may not stop " +
                                    "before the next sector is written. Once erasing has begun the flash is " +
                                    "incomplete and the engine will not start until a write finishes — the ECU " +
                                    "stays reachable over this same cable, because the loader reconnects in " +
                                    "recovery mode by itself.\n\nStop anyway?",
                                "Stop the write", "Keep writing",
                            ) {
                                j.stopRequested.set(true)
                                state.logLine("Stop requested.")
                            }
                        } else {
                            j.stopRequested.set(true)
                            state.logLine("Stopped.")
                            j.status = "Stopped."
                            j.statusKind = FlashStatus.Normal
                        }
                    },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Stop") }
            }
            Text(
                "The screen keeps a foreground notification and a wake lock for the whole session. Do not unplug " +
                    "the cable, the OTG adapter or the charger, and do not turn the ignition off while a job runs.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        if (j.writeIncomplete) {
            SectionCard("The ECU flash is incomplete") {
                Text(
                    "The write failed after the erase had begun, so what is in the ECU now is neither the old " +
                        "image nor the new one and the engine will not start.\n\n" +
                        "Leave the ignition on and the cable plugged in, and run the write again: the loader " +
                        "detects an ECU sitting in its boot stub and reconnects in recovery mode by itself. " +
                        "Do not disconnect the battery.\n\n" +
                        "This notice stays until a write finishes.",
                    fontSize = 13.sp,
                    color = FailRed,
                )
            }
        }

        state.pendingDump?.let { bytes ->
            SectionCard("The read image") {
                KeyValue("Bytes", "${bytes.size} (0x%X)".format(bytes.size))
                KeyValue("Suggested name", j.dumpName, mono = false)
                if (j.dumpBosch.isNotBlank()) KeyValue("Bosch number", j.dumpBosch)
                if (j.dumpSoftware.isNotBlank()) KeyValue("Software number", j.dumpSoftware)
                Text(
                    if (state.pendingDumpSaved) "Saved to a file."
                    else "Save it to a file before you change anything: it is the only copy of what was in the ECU.",
                    fontSize = 12.sp,
                    color = if (state.pendingDumpSaved) OkGreen else WarnAmber,
                    modifier = Modifier.padding(top = 6.dp),
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = !busy,
                        onClick = { onSaveDump(bytes, j.dumpName) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Save as…") }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { state.adoptImage(bytes.copyOf(), j.dumpName) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Open in the editor") }
                }
            }
        }

        j.correctedBytes?.let { bytes ->
            SectionCard("Corrected image") {
                Text(
                    if (j.correctedWritten) "The checksums were corrected before the write: this is the image " +
                        "that was written to the ECU. The open file on disk is unchanged."
                    else "The checksums were corrected: this is the image the write uses, not the open file. " +
                        "The open file on disk is unchanged.",
                    fontSize = 12.sp,
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = !busy,
                        onClick = { onSaveDump(bytes, suggestEcuCorrectedName()) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Save as…") }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { state.adoptImage(bytes.copyOf(), suggestEcuCorrectedName()) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Open in the editor") }
                }
            }
        }

        if (j.ignitionStep > 0) {
            SectionCard("Ignition") {
                when (j.ignitionStep) {
                    1 -> {
                        Text("${j.ignitionJob} done: turn the ignition OFF", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Leave the cable plugged in. Tap the button once the ignition is off.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { j.ignitionStep = 2 },
                            modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp),
                        ) { Text("Ignition is OFF") }
                    }
                    2 -> {
                        Text("Keep the ignition OFF", fontWeight = FontWeight.SemiBold)
                        Text("Keep the ignition off: $ignitionLeft s.", fontSize = 12.sp)
                        EcuProgressBar(
                            (EcuIgnitionOffSeconds - ignitionLeft) * 100 / EcuIgnitionOffSeconds,
                            Modifier.padding(top = 8.dp),
                        )
                    }
                    else -> {
                        Text("Turn the ignition back ON", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Then tap the button: the ECU starts again from a clean power-up.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { j.ignitionStep = 0 },
                            modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp),
                        ) { Text("Ignition is ON") }
                    }
                }
            }
        }

        SectionCard("Log") {
            val listState = rememberLazyListState()
            LaunchedEffect(state.log.size) {
                if (state.log.size > 0) listState.scrollToItem(state.log.size - 1)
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(260.dp)) {
                items(state.log) { l ->
                    Text(
                        l.text,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (l.error) FailRed else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Divider(color = Color(0x14FFFFFF))
            OutlinedButton(
                onClick = { state.clearLog() },
                modifier = Modifier.padding(top = 8.dp).heightIn(min = 40.dp),
            ) { Text("Clear") }
        }
    }

    j.prompt?.let { p ->
        AlertDialog(
            onDismissRequest = {
                // A question with two answers is never answered by tapping outside it; an informational
                // warning has nothing to answer, so it can be dismissed that way.
                if (p.dismissLabel == null) j.prompt = null
            },
            title = { Text(p.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { Text(p.message, fontSize = 14.sp) }
            },
            confirmButton = {
                TextButton(onClick = {
                    j.prompt = null
                    p.onAnswer(true)
                }) {
                    Text(
                        p.confirmLabel,
                        color = if (p.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            },
            dismissButton = p.dismissLabel?.let { label ->
                {
                    TextButton(onClick = {
                        j.prompt = null
                        p.onAnswer(false)
                    }) { Text(label) }
                }
            },
        )
    }
}

// ---------------------------------------------------------------- small pieces

/** A labelled drop-down; a plain button plus a menu, because the screen must work at 360 dp. */
@Composable
private fun EcuChoice(label: String, options: List<String>, selected: Int, enabled: Boolean, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Box {
            OutlinedButton(
                enabled = enabled,
                onClick = { open = true },
                modifier = Modifier.heightIn(min = 40.dp),
            ) { Text(options.getOrElse(selected) { "-" }, fontSize = 13.sp) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, name ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            open = false
                            onPick(i)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun EcuToggle(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onChange)
        Text(
            label,
            fontSize = 13.sp,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The flat progress bar of the Windows panel (C# FlatProgress): green once it reaches 100 %. */
@Composable
private fun EcuProgressBar(percent: Int, modifier: Modifier = Modifier) {
    val p = percent.coerceIn(0, 100)
    Box(
        modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0x22FFFFFF)),
    ) {
        if (p > 0) {
            Box(
                Modifier
                    .fillMaxWidth(p / 100f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (p >= 100) OkGreen else MaterialTheme.colorScheme.primary),
            )
        }
    }
}

private fun ecuElapsedText(ms: Long): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}

/** "42%" on a line of its own is progress, not a log line (C# frmEcuFlash.OnOutput). */
private fun ecuPercentOf(trimmed: String): Int {
    if (trimmed.length < 2 || trimmed.length > 4 || !trimmed.endsWith("%")) return -1
    val n = trimmed.substring(0, trimmed.length - 1).toIntOrNull() ?: return -1
    return n.coerceIn(0, 100)
}

/**
 * True for the two stage lines that mean flash contents are now being destroyed and a failure from here on
 * leaves an incomplete image: `WriteFlash`'s "Erasing..." (whole-chip) and
 * `WritePerSectorToRunningLoader`'s "Writing N of M sector(s) (...)..." (per-sector). Both are stage lines
 * that `QuietLog` passes through; the per-sector "Erasing sector at ..." trace is filtered out, so it cannot
 * be used for this.
 */
private fun ecuIsPointOfNoReturn(line: String): Boolean =
    // contains, not startsWith: CallbackLog buffers unterminated Write() fragments, so a stage line can arrive
    // with something glued in front of it. Missing the latch here would cost the user the "flash is incomplete"
    // warning at the one moment it matters.
    line.contains("Erasing...") || (line.contains("Writing ") && line.contains(" sector(s)"))

/** The red set of C# frmEcuFlash.ColorOf: lines that report a failure rather than progress. */
private fun ecuLineIsFailure(line: String): Boolean {
    val l = line.lowercase()
    if (l.contains("retrying") || l.contains("trying next")) return false
    return l.startsWith("caught:") || l.contains("fail") || l.contains("error") || l.contains("unable") ||
        l.contains("did not") || l.contains("mismatch") || l.contains("refus")
}

/**
 * The reason the open file does not belong to the ECU that was read in this session, or null when nothing
 * contradicts it. Only numbers both sides actually carry are compared: a blank one is unknown, not a conflict.
 */
private fun ecuIdentMismatch(
    dumpBosch: String, dumpSoftware: String, fileBosch: String, fileSoftware: String,
): String? {
    val boschClash = dumpBosch.isNotBlank() && fileBosch.isNotBlank() && dumpBosch.trim() != fileBosch.trim()
    val softwareClash = dumpSoftware.isNotBlank() && fileSoftware.isNotBlank() &&
        dumpSoftware.trim() != fileSoftware.trim()
    if (!boschClash && !softwareClash) return null
    return "The ECU read in this session is Bosch ${dumpBosch.ifBlank { "?" }}, software " +
        "${dumpSoftware.ifBlank { "?" }}, but the open file is Bosch ${fileBosch.ifBlank { "?" }}, software " +
        "${fileSoftware.ifBlank { "?" }}.\n\nThat is not the same ECU, so this file is not written. Open the " +
        "file that belongs to this ECU, or read it again if you believe the numbers are wrong."
}

/** Below Android 13 nothing is asked for; from 13 the ongoing notification needs the runtime permission. */
private fun ecuMayPostNotifications(context: android.content.Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, "android.permission.POST_NOTIFICATIONS") ==
        PackageManager.PERMISSION_GRANTED

private fun suggestEcuReadName(): String =
    "EDC15-read-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".bin"

private fun suggestEcuCorrectedName(): String =
    "EDC15-corrected-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".bin"
