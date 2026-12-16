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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    val variantNames = listOf("EDC15P", "EDC15V", "EDC15VM", "Auto (próbuj P, V, VM)")
    val speeds = listOf(
        Edc15FlashVM.FlashSpeed.Low, Edc15FlashVM.FlashSpeed.Medium,
        Edc15FlashVM.FlashSpeed.High, Edc15FlashVM.FlashSpeed.Turbo,
    )
    val speedNames = listOf("niska (10400)", "średnia (38400)", "wysoka (124800)", "turbo (250000)")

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
                "Brak odpowiedzi na „$title” w ciągu $EcuPromptTimeoutMinutes minut: zatrzymano, zanim " +
                    "cokolwiek zostało zapisane do sterownika."
            )
            throw java.io.InterruptedIOException(
                "Brak odpowiedzi na „$title” — zatrzymano, zanim cokolwiek zostało zapisane do sterownika."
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
    suspend fun <T> withCable(
        keepAliveText: String,
        block: (Edc15FlashTester, vagsuite.kline.EcuIdentity?, vagsuite.io.SerialTransport) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            // Ask for the cable's permission first. Besides being needed to open the port, the call itself is
            // what lets a connectedDevice foreground service start on Android 14+; without it the service below
            // is refused and the job would fail with a message about notifications instead of about the cable.
            // Twarda blokada: odczyt i zapis wsadu idą loaderem w RAM-ie sterownika, z własnym taktowaniem i
            // surowymi bajtami. Interpreter OBD-II nie ma jak tego przepuścić, a próba zapisu przez niego
            // skończyłaby się przerwaniem w połowie kasowania pamięci — czyli sterownikiem do wyjęcia.
            vagsuite.io.InterfaceLimits.needsRawKLine(state.interfaceKind, "Odczyt i zapis wsadu")
                ?.let { throw java.io.IOException(it) }
            UsbConnector.ensurePermission(context, deviceIndex = j.deviceIndex)?.let { throw java.io.IOException(it) }
            val problem = KeepAliveService.startAndAwait(context, keepAliveText)
            if (problem != null) {
                // It may still have reached the foreground just after the wait expired; stopping it here is what
                // releases the 6-hour wake lock, since the finally below is not entered on this path.
                KeepAliveService.stop(context)
                throw java.io.IOException(
                    "Usługa pierwszoplanowa, która podtrzymuje to zadanie, nie wystartowała ($problem). Do " +
                        "sterownika nie wysłano niczego: bez niej Android może zamknąć aplikację w środku " +
                        "zapisu. Zezwól aplikacji VAG Anything Tool na powiadomienia i spróbuj ponownie."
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
                    // Najpierw pytamy sterownik, czym jest — zamiast pytać o to użytkownika. Sonda tylko czyta
                    // identyfikację i dzieli to samo otwarcie kabla (opakowanie nie zamyka portu), bo drugie
                    // otwarcie urządzenia USB jedno po drugim potrafi się nie udać.
                    var identity: vagsuite.kline.EcuIdentity? = null
                    if (j.identifyEcu) {
                        val id = vagsuite.kline.EcuIdentify.Probe(
                            { vagsuite.io.NonClosingTransport(transport) },
                            vagsuite.kline.EcuModules.EngineAddress,
                        ) { line -> j.lines.add(line) }
                        identity = id
                        j.identity = id.label + (if (id.text.isNotBlank()) "  ·  " + id.text else "")
                        if (id.certain && id.family == vagsuite.kline.EcuFamily.Edc16 && j.flashFamilyIndex == 0) {
                            // EDC16 ma własną ścieżkę wsadu, której ta aplikacja nie zawiera. Posłanie mu
                            // kluczy EDC15 to rozmowa z kimś, kto ich nie zna.
                            throw java.io.IOException(
                                "Podłączony sterownik to " + id.label + ", a odczyt i zapis wsadu obsługuje tu " +
                                    "EDC15 i ME7. Do sterownika nie wysłano niczego poza odczytem identyfikacji.",
                            )
                        }
                        if (!id.certain) {
                            j.lines.add(
                                "Identyfikacja nie zawiera nazwy rodziny — zakładam EDC15, bo odpowiedział " +
                                    "protokołem " + id.protocol + ". Jeśli to inny sterownik, przerwij teraz.",
                            )
                        }
                    }
                    block(Edc15FlashTester(KwpCommon(transport), log), identity, transport)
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
        j.status = if (isWrite) "$label w toku: nie odłączaj kabla i nie wyłączaj zapłonu."
        else "$label w toku…"
        j.statusKind = if (isWrite) FlashStatus.Warn else FlashStatus.Normal
        state.logLine(label)
    }

    /**
     * Odczyt wsadu ME7 — ta sama czynność co dla EDC15, tylko innym protokołem.
     *
     * Wywoływane wyłącznie wtedy, gdy sterownik SAM się tak przedstawił. Rozmiar pamięci rozpoznaje się
     * pytaniem do sterownika, a nie wyborem w interfejsie.
     *
     * O sekwencji zamykającej: w ME7 samo zalogowanie ustawia bit, który przy kolejnym cyklu kluczyka zapisuje
     * kod P0602. Gasi go dopiero trzykrotne zgodne sprawdzenie sumy kontrolnej. Dlatego jej wynik jest tu
     * zgłaszany osobno i głośno — nieudany odczyt z zgaszoną flagą to tylko nieudany odczyt, a z ustawioną
     * zostawia w aucie kod, którego ta aplikacja nie umie skasować.
     */
    fun readMe7(transport: vagsuite.io.SerialTransport): ByteArray {
        val link = vagsuite.kline.KLineLink(vagsuite.io.NonClosingTransport(transport), 9600, true, false)
        try {
            val s = vagsuite.kline.EcuConnect.Open(
                link, vagsuite.kline.EcuConnect.DefaultEngineAddress(vagsuite.kline.EcuFamily.Me7),
                vagsuite.kline.EcuFamily.Me7,
            ) as? vagsuite.kline.Kwp2000Session
                ?: throw java.io.IOException(
                    "Sterownik ME7 nie odpowiedział protokołem KWP2000. Przy zatrzymanym silniku spróbuj " +
                        "ponownie — z pracującym silnikiem ME7 zostaje przy KW1281.",
                )
            try {
                val reader = vagsuite.flash.Me7FlashReader(s) { line -> j.lines.add(line) }
                val result = reader.ReadAuto(
                    isStopRequested = { j.stopRequested.get() },
                    onProgress = { got, total ->
                        j.percent = if (total > 0) (got.toLong() * 100 / total).toInt() else 0
                    },
                )
                for (note in result.notes) j.lines.add(note)
                if (!result.flagCleared) {
                    warnOnUi(
                        "Zostaw to przeczytane",
                        "Odczyt się udał, ale nie udało się zgasić bitu, który ustawia logowanie w ME7. Przy " +
                            "kolejnym cyklu kluczyka sterownik może zapisać kod P0602. Tej aplikacji nie da się " +
                            "nim posłużyć do skasowania — potrzebne jest oprogramowanie posługujące się " +
                            "protokołem programowania VAG.",
                    )
                }
                return result.data
            } finally {
                try { s.Dispose() } catch (_: Exception) { }
            }
        } catch (e: vagsuite.flash.Me7ReadFailed) {
            for (note in e.notes) j.lines.add(note)
            throw java.io.IOException(
                "Odczyt ME7 nie powiódł się: ${e.message}. " +
                    if (e.flagCleared)
                        "Bit ustawiany przez logowanie został zgaszony, więc w aucie nie zostaje nic po tej próbie."
                    else
                        "UWAGA: bitu ustawianego przez logowanie NIE udało się zgasić — przy kolejnym cyklu " +
                            "kluczyka sterownik może zapisać kod P0602.",
            )
        } finally {
            try { link.close() } catch (_: Exception) { }
        }
    }

    fun startRead() {
        val name = suggestEcuReadName()
        state.runJob("Odczyt pamięci sterownika…") {
            beginJob("Odczyt", isWrite = false)
            try {
                val bytes = withCable("Odczyt pamięci sterownika — nie odłączaj niczego") { tester, id, transport ->
                    // Wymuszenie użytkownika wygrywa z rozpoznaniem: to ono jest wyjściem na wsad, który nie
                    // podaje nazwy rodziny. Przy „automatycznie" decyduje pewne rozpoznanie.
                    val me7 = j.flashFamilyIndex == 2 ||
                        (j.flashFamilyIndex == 0 && id != null && id.certain &&
                            id.family == vagsuite.kline.EcuFamily.Me7)
                    if (me7) {
                        readMe7(transport)
                    } else tester.DumpEdc15Flash(
                        variant = variants[j.variantIndex],
                        filename = name,
                        onChecksumWarning = { message ->
                            // Informational only (see DumpEdc15Flash's KDoc): the read already finished,
                            // so show it but never block the session or retry by ourselves.
                            warnOnUi("Odczyt może być uszkodzony", message)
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
                j.status = "Odczyt zakończony: ${bytes.size} bajtów. Zapisz go do pliku, zanim zrobisz cokolwiek innego."
                j.statusKind = FlashStatus.Ok
                j.ignitionJob = "Odczyt"
                j.ignitionStep = 1
            } catch (e: Exception) {
                j.status = "Odczyt nieudany: zajrzyj do logu (zaznacz „Szczegółowy log” i powtórz, żeby " +
                    "zobaczyć pełny ślad)."
                j.statusKind = FlashStatus.Fail
                throw e
            } finally {
                j.running = false
                j.isWrite = false
            }
        }
    }

    fun startWrite(image: ByteArray, name: String) {
        state.runJob("Zapis pamięci sterownika…") {
            beginJob("Zapis", isWrite = true)
            try {
                withCable("Zapis pamięci sterownika — nie odłączaj niczego") { tester, id, _ ->
                    // Zapis do ME7 nie jest zaimplementowany i nie wolno go udawać: w ME7 jego przerwanie
                    // zostawia ustawiony bit zapisujący kod P0602, a wyjście z tego wymaga pełnej sekwencji
                    // zamykającej z kasowaniem sektorów. Odczyt — owszem, zapis — nie.
                    if (j.flashFamilyIndex == 2 ||
                        (j.flashFamilyIndex == 0 && id != null && id.certain &&
                            id.family == vagsuite.kline.EcuFamily.Me7)
                    ) {
                        throw java.io.IOException(
                            "Sterownik ME7" + (if (id != null) " (" + id.label + ")" else "") +
                                ". Odczyt wsadu ME7 działa, ale ZAPIS nie " +
                                "jest tu zaimplementowany — przerwany zapis ME7 zostawia w sterowniku stan, " +
                                "z którego ta aplikacja nie umie wyjść. Do sterownika nie wysłano niczego.",
                        )
                    }
                    tester.LoadEdc15Flash(
                        variant = variants[j.variantIndex],
                        image = image,
                        confirmChecksumCorrection = { message ->
                            // The two choices the core itself offers, and nothing else: correct the
                            // checksums, or write the file exactly as it is. Never answered for the user.
                            askOnUi("Sumy kontrolne się nie zgadzają", message, "Popraw i zapisz", "Zapisz bez zmian")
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
                                "Tego pliku nie da się sprawdzić",
                                "Układ sum kontrolnych pliku $name nie jest układem, który ta aplikacja " +
                                    "rozpoznaje, więc nie da się go ani sprawdzić, ani poprawić — ten plik może " +
                                    "w ogóle nie być prawidłowym wsadem EDC15.\n\nMimo to zapisać go do " +
                                    "sterownika?",
                                "Zapisz niesprawdzony", "Anuluj",
                            )
                        },
                        keyVariant = variants[j.variantIndex],
                        forceRecovery = j.forceRecovery,
                        filename = name,
                        onImageCorrected = { corrected -> j.correctedImage.set(corrected) },
                    )
                }
                j.percent = 100
                j.status = "Zapis zakończony."
                j.statusKind = FlashStatus.Ok
                j.writeIncomplete = false
                if (j.correctedBytes != null || j.correctedImage.get() != null) j.correctedWritten = true
                j.ignitionJob = "Zapis"
                j.ignitionStep = 1
            } catch (e: Exception) {
                if (j.pastPointOfNoReturn) {
                    // Erasing had begun, so what is in the ECU now is neither the old image nor the new one.
                    j.writeIncomplete = true
                    j.status = "Zapis nie powiódł się po rozpoczęciu kasowania: pamięć sterownika jest niekompletna."
                } else {
                    j.status = "Zapis nieudany: zajrzyj do logu (zaznacz „Szczegółowy log” i powtórz, żeby " +
                        "zobaczyć pełny ślad)."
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
            state.toast = "Nie jest otwarty żaden plik: otwórz wsad EDC15 o rozmiarze 512 kB albo najpierw " +
                "odczytaj go ze sterownika."
            return
        }
        if (s.image.size != EcuFlashBytes) {
            state.toast = "${s.name} ma ${s.image.size / 1024} kB; zapisać można tylko pliki wsadu EDC15 " +
                "o rozmiarze 512 kB."
            return
        }
        if (!state.pendingDumpSaved && !j.backupAcknowledged) {
            state.toast = "Najpierw odczytaj sterownik i zapisz ten plik .bin albo zaznacz potwierdzenie " +
                "kopii zapasowej."
            return
        }
        // A file from a different ECU is the classic way to brick one, and the parser already knows both
        // identities when this session read the ECU: refuse, don't warn.
        val mismatch = ecuIdentMismatch(
            j.dumpBosch, j.dumpSoftware, s.info.boschNumber, s.info.softwareNumber,
        )
        if (mismatch != null) {
            warnOnUi("Ten plik pochodzi z innego sterownika", mismatch)
            return
        }
        // Copy the image now: the confirmation is answered later, and nothing must be able to edit the
        // bytes between the question and the write.
        val image = s.image.copyOf()
        val name = s.name
        confirmOnUi(
            "Zapisać do sterownika?",
            "Zapisać plik $name do sterownika?\n\n" +
                "- Najpierw odczytaj sterownik i zachowaj ten plik .bin, jeśli jeszcze tego nie zrobiono.\n" +
                "- Akumulator naładowany albo podłączony do prostownika, zapłon włączony, silnik zgaszony, " +
                "światła i dmuchawa wyłączone.\n" +
                "- Telefon zostaw na ładowarce i nie odłączaj przejściówki USB-OTG ani kabla.\n" +
                "- Nie odłączaj kabla i nie wyłączaj zapłonu, dopóki zapis się nie skończy: po przerwanym " +
                "zapisie odzyskanie sterownika wymaga jego otwarcia i wprowadzenia w tryb rozruchowy.",
            "Zapisz do sterownika", "Anuluj",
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

        ScreenHeader(
            "Sterownik silnika",
            "Odczyt i zapis wsadu przez kabel KKL: EDC15 i Bosch ME7 — zawsze sterownik 01, niezależnie od " +
                "wyboru sterownika do diagnostyki",
        ) {
            // Stan zadania jednym rzutem oka, także gdy treść jest przewinięta poza pasek postępu.
            StatusPill(ecuStateLabel(j.running, j.isWrite, j.statusKind), statusColor)
        }

        SectionCard("Kabel") {
            if (devices.isEmpty()) {
                Text(
                    "Nie podłączono żadnej przejściówki USB-szeregowej. Podłącz kabel KKL przez przejściówkę " +
                        "USB-OTG, a potem naciśnij „Odśwież”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = WarnAmber,
                )
            } else {
                devices.forEachIndexed { i, d ->
                    Text(
                        (if (devices.size > 1 && i == j.deviceIndex) "> " else "") + d,
                        style = TechStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (devices.size > 1) {
                    // More than one adapter: which one is the KKL cable is the user's call, not ours.
                    EcuChoice("Przejściówka", devices, j.deviceIndex.coerceIn(0, devices.size - 1), !busy) {
                        j.deviceIndex = it
                    }
                }
            }
            if (!notifyGranted) {
                Text(
                    "Powiadomienia są wyłączone, więc trwające powiadomienie „Sesja K-line” nie będzie widoczne. " +
                        "Zadanie i tak działa; zezwól na powiadomienia, żeby móc je obserwować.",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            OutlinedButton(
                enabled = !busy,
                onClick = { refreshTick += 1 },
                modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp),
            ) { Text("Odśwież", style = MaterialTheme.typography.labelLarge) }
        }

        SectionCard("Co działa dla której rodziny") {
            KeyValue("EDC15 (P, V, VM)", "odczyt i zapis", mono = false)
            KeyValue("Bosch ME7", "odczyt wsadu", mono = false)
            KeyValue("EDC16 i nowsze", "brak", mono = false)
            Text(
                "Rodzinę aplikacja rozpoznaje sama, pytając sterownik o identyfikację — normalnie nie trzeba " +
                    "niczego wybierać. Jest jeden wyjątek: część wsadów ME7 w ogóle nie podaje nazwy rodziny i " +
                    "wtedy rozpoznanie wypada jako niepewne, a aplikacja zakłada EDC15. Na taki przypadek jest " +
                    "wymuszenie poniżej.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            EcuChoice(
                "Rodzina sterownika",
                listOf("Automatycznie (zalecane)", "Wymuś EDC15", "Wymuś ME7"),
                j.flashFamilyIndex,
                !busy,
            ) { j.flashFamilyIndex = it }
            if (j.flashFamilyIndex == 2) {
                Text(
                    "Wymuszone ME7: odczyt pójdzie ścieżką KWP2000 (sesja rozwojowa, dostęp zabezpieczający, " +
                        "upload). Rób to przy ZATRZYMANYM silniku — z pracującym ME7 zostaje przy KW1281. " +
                        "Zapisu ME7 nadal nie ma.",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (j.flashFamilyIndex == 1) {
                Text(
                    "Wymuszone EDC15: aplikacja wyśle klucze EDC15 nawet wtedy, gdy sterownik przedstawi się " +
                        "jako co innego.",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarnAmber,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        SectionCard("Opcje") {
            EcuToggle("Rozpoznaj sterownik automatycznie przed startem", j.identifyEcu, !busy) {
                j.identifyEcu = it
            }
            Text(
                if (j.identifyEcu)
                    "Przed odczytem i przed zapisem aplikacja pyta sterownik, czym jest — sam odczyt " +
                        "identyfikacji, nic więcej. Gdy odpowie, że nie jest EDC15, zatrzymuje się, zamiast " +
                        "wysyłać mu klucze logowania, których nie zna."
                else
                    "Rozpoznawanie wyłączone: aplikacja wyśle klucze EDC15 bez sprawdzenia, czym jest " +
                        "podłączony sterownik.",
                style = MaterialTheme.typography.labelSmall,
                color = if (j.identifyEcu) MaterialTheme.colorScheme.onSurfaceVariant else WarnAmber,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            if (j.identity.isNotBlank()) {
                KeyValue("Ostatnio rozpoznany", j.identity, mono = false)
            }
            EcuChoice("Wariant EDC15", variantNames, j.variantIndex, !busy) { j.variantIndex = it }
            Text(
                "Domyślnie „Auto”: wariant dobiera się sam, próbując P, V i VM po kolei. Ustawiaj ręcznie tylko " +
                    "wtedy, gdy wiesz, że trzeba go wymusić.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            EcuChoice("Prędkość łącza", speedNames, j.speedIndex, !busy) { j.speedIndex = it }
            Text(
                "Prędkość łącza programu ładującego. Tryb awaryjny wymusza wybudzenie KWP2000 przy 10400 bodów " +
                    "dla sterownika zatrzymanego w swoim programie rozruchowym; przy zwykłej prędkości tryb " +
                    "awaryjny wykrywany jest sam.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            EcuToggle("Wymuś pełny zapis (kasowanie całej kości, każdy blok)", j.forceFullWrite, !busy) {
                j.forceFullWrite = it
            }
            EcuToggle(
                "Wymuś tryb awaryjny (sterownik w programie rozruchowym)",
                j.forceRecovery,
                !busy,
            ) { j.forceRecovery = it }
            EcuToggle("Sprawdzaj zapisane sektory", j.verify && !j.forceFullWrite, !busy && !j.forceFullWrite) {
                j.verify = it
            }
            if (j.forceFullWrite) {
                Text(
                    "Pełny zapis kasuje całą kość i zapisuje ją z powrotem programem ładującym dla całej kości, " +
                        "który nie ma kroku sprawdzania — sprawdzić potrafi tylko zapis sektor po sektorze.",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarnAmber,
                )
            }
            EcuToggle("Szczegółowy log (każda linia śladu)", j.verboseLog, !busy) { j.verboseLog = it }
        }

        SectionCard("Odczyt / zapis") {
            Text(j.status, style = MaterialTheme.typography.bodyMedium, color = statusColor)
            ProgressBar(
                j.percent,
                Modifier.padding(top = 8.dp),
                color = if (j.percent >= 100) OkGreen else MaterialTheme.colorScheme.primary,
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${j.percent} %", style = NumberStyle)
                Text(ecuElapsedText(j.elapsedMs), style = NumberStyle)
            }
            if (!state.pendingDumpSaved) {
                EcuToggle("Mam kopię zapasową oryginalnego wsadu", j.backupAcknowledged, !busy) {
                    j.backupAcknowledged = it
                }
                Text(
                    "Zapis jest dostępny dopiero wtedy, gdy odczyt z tej sesji został zapisany do pliku albo gdy " +
                        "potwierdzisz, że kopia zapasowa oryginalnego wsadu ze sterownika istnieje.",
                    style = MaterialTheme.typography.labelSmall,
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
                ) { Text("Odczytaj sterownik…", style = MaterialTheme.typography.labelLarge) }
                // Zapis do sterownika jest jedyną akcją w aplikacji, która może zniszczyć sterownik —
                // ma własny, czerwony przycisk, żeby nie dało się go pomylić z odczytem.
                DangerButton(
                    "Zapisz do sterownika…",
                    enabled = !busy && devices.isNotEmpty(),
                ) { confirmWrite() }
                OutlinedButton(
                    enabled = j.running,
                    onClick = {
                        if (j.isWrite) {
                            // The Windows panel simply refused to stop a write. Here the core's own stop
                            // points are honoured, but the user must first be told what stopping costs.
                            confirmOnUi(
                                "Zatrzymać zapis?",
                                "Zapis zatrzymuje się tylko tam, gdzie program ładujący może zatrzymać się " +
                                    "bezpiecznie, więc może nie zatrzymać się przed zapisaniem kolejnego " +
                                    "sektora. Gdy kasowanie już się zaczęło, pamięć sterownika jest " +
                                    "niekompletna i silnik nie zapali, dopóki zapis się nie dokończy — " +
                                    "sterownik pozostaje osiągalny przez ten sam kabel, bo program ładujący " +
                                    "sam łączy się ponownie w trybie awaryjnym.\n\nMimo to zatrzymać?",
                                "Zatrzymaj zapis", "Zapisuj dalej",
                            ) {
                                j.stopRequested.set(true)
                                state.logLine("Zażądano zatrzymania.")
                            }
                        } else {
                            j.stopRequested.set(true)
                            state.logLine("Zatrzymano.")
                            j.status = "Zatrzymano."
                            j.statusKind = FlashStatus.Normal
                        }
                    },
                    modifier = Modifier.heightIn(min = 40.dp),
                ) { Text("Zatrzymaj", style = MaterialTheme.typography.labelLarge) }
            }
            Text(
                "Ten ekran trzyma powiadomienie pierwszoplanowe i blokadę uśpienia przez całą sesję. Nie " +
                    "odłączaj kabla, przejściówki USB-OTG ani ładowarki i nie wyłączaj zapłonu, dopóki zadanie " +
                    "trwa.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        if (j.writeIncomplete) {
            // Najważniejszy komunikat w całej aplikacji: dopóki tu stoi, w sterowniku nie ma kompletnego wsadu.
            SectionCard(
                "Pamięć sterownika jest niekompletna",
                accent = FailRed,
                trailing = { StatusPill("Niekompletny", FailRed) },
            ) {
                Text(
                    "Zapis nie powiódł się po rozpoczęciu kasowania, więc w sterowniku nie ma teraz ani starego, " +
                        "ani nowego wsadu i silnik nie zapali.\n\n" +
                        "Zostaw włączony zapłon i podłączony kabel, i uruchom zapis ponownie: program ładujący " +
                        "wykrywa sterownik zatrzymany w swoim programie rozruchowym i sam łączy się ponownie " +
                        "w trybie awaryjnym. Nie odłączaj akumulatora.\n\n" +
                        "Ten komunikat pozostanie tutaj, dopóki jakiś zapis się nie powiedzie.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FailRed,
                )
            }
        }

        state.pendingDump?.let { bytes ->
            SectionCard("Odczytany wsad") {
                KeyValue("Bajty", "${bytes.size} (0x%X)".format(bytes.size))
                KeyValue("Proponowana nazwa", j.dumpName, mono = false)
                if (j.dumpBosch.isNotBlank()) KeyValue("Numer Boscha", j.dumpBosch)
                if (j.dumpSoftware.isNotBlank()) KeyValue("Numer oprogramowania", j.dumpSoftware)
                Text(
                    if (state.pendingDumpSaved) "Zapisano do pliku."
                    else "Zapisz go do pliku, zanim cokolwiek zmienisz: to jedyna kopia tego, co było " +
                        "w sterowniku.",
                    style = MaterialTheme.typography.bodySmall,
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
                    ) { Text("Zapisz jako…", style = MaterialTheme.typography.labelLarge) }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { state.adoptImage(bytes.copyOf(), j.dumpName) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Otwórz w edytorze", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }

        j.correctedBytes?.let { bytes ->
            SectionCard("Poprawiony wsad") {
                Text(
                    if (j.correctedWritten) "Sumy kontrolne poprawiono przed zapisem: to jest ten wsad, który " +
                        "został zapisany do sterownika. Otwarty plik na dysku pozostaje bez zmian."
                    else "Sumy kontrolne poprawiono: to jest wsad, którego użyje zapis, a nie otwarty plik. " +
                        "Otwarty plik na dysku pozostaje bez zmian.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = !busy,
                        onClick = { onSaveDump(bytes, suggestEcuCorrectedName()) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Zapisz jako…", style = MaterialTheme.typography.labelLarge) }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { state.adoptImage(bytes.copyOf(), suggestEcuCorrectedName()) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("Otwórz w edytorze", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }

        if (j.ignitionStep > 0) {
            SectionCard("Zapłon") {
                when (j.ignitionStep) {
                    1 -> {
                        Text(
                            "${j.ignitionJob} zakończony: WYŁĄCZ zapłon",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "Zostaw podłączony kabel. Naciśnij przycisk, gdy zapłon będzie wyłączony.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { j.ignitionStep = 2 },
                            modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp),
                        ) { Text("Zapłon jest WYŁĄCZONY", style = MaterialTheme.typography.labelLarge) }
                    }
                    2 -> {
                        Text("Trzymaj zapłon WYŁĄCZONY", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Trzymaj zapłon wyłączony: $ignitionLeft s.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        ProgressBar(
                            (EcuIgnitionOffSeconds - ignitionLeft) * 100 / EcuIgnitionOffSeconds,
                            Modifier.padding(top = 8.dp),
                        )
                    }
                    else -> {
                        Text("WŁĄCZ zapłon z powrotem", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Potem naciśnij przycisk: sterownik startuje od nowa z czystego załączenia zasilania.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { j.ignitionStep = 0 },
                            modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp),
                        ) { Text("Zapłon jest WŁĄCZONY", style = MaterialTheme.typography.labelLarge) }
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
                        style = TechStyle,
                        color = if (l.error) FailRed else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outline),
            )
            OutlinedButton(
                onClick = { state.clearLog() },
                modifier = Modifier.padding(top = 8.dp).heightIn(min = 40.dp),
            ) { Text("Wyczyść", style = MaterialTheme.typography.labelLarge) }
        }
    }

    j.prompt?.let { p ->
        // Celowo nie ConfirmDialog: tam dotknięcie poza oknem zawsze wywołuje onDismiss, a tutaj pytanie
        // z dwiema odpowiedziami nie może zostać odpowiedziane przypadkowym dotknięciem tła.
        AlertDialog(
            onDismissRequest = {
                // A question with two answers is never answered by tapping outside it; an informational
                // warning has nothing to answer, so it can be dismissed that way.
                if (p.dismissLabel == null) j.prompt = null
            },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(p.title, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(p.message, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    j.prompt = null
                    p.onAnswer(true)
                }) {
                    Text(
                        p.confirmLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (p.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            },
            dismissButton = p.dismissLabel?.let { label ->
                {
                    TextButton(onClick = {
                        j.prompt = null
                        p.onAnswer(false)
                    }) { Text(label, style = MaterialTheme.typography.labelLarge) }
                }
            },
        )
    }
}

// ---------------------------------------------------------------- small pieces

/** Krótka nazwa stanu zadania na plakietkę w nagłówku. */
private fun ecuStateLabel(running: Boolean, isWrite: Boolean, kind: FlashStatus): String = when {
    running && isWrite -> "Zapis"
    running -> "Odczyt"
    kind == FlashStatus.Ok -> "Gotowe"
    kind == FlashStatus.Fail -> "Błąd"
    kind == FlashStatus.Warn -> "Uwaga"
    else -> "Bezczynny"
}

/** A labelled drop-down; a plain button plus a menu, because the screen must work at 360 dp. */
@Composable
private fun EcuChoice(label: String, options: List<String>, selected: Int, enabled: Boolean, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(110.dp),
        )
        Box {
            OutlinedButton(
                enabled = enabled,
                onClick = { open = true },
                modifier = Modifier.heightIn(min = 40.dp),
            ) { Text(options.getOrElse(selected) { "-" }, style = MaterialTheme.typography.bodyMedium) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, name ->
                    DropdownMenuItem(
                        text = { Text(name, style = MaterialTheme.typography.bodyMedium) },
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
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
 *
 * Te wzorce dotyczą linii generowanych przez rdzeń (po angielsku) — nie wolno ich tłumaczyć.
 */
private fun ecuIsPointOfNoReturn(line: String): Boolean =
    // contains, not startsWith: CallbackLog buffers unterminated Write() fragments, so a stage line can arrive
    // with something glued in front of it. Missing the latch here would cost the user the "flash is incomplete"
    // warning at the one moment it matters.
    line.contains("Erasing...") || (line.contains("Writing ") && line.contains(" sector(s)"))

/**
 * The red set of C# frmEcuFlash.ColorOf: lines that report a failure rather than progress.
 *
 * Dopasowuje angielskie linie rdzenia — wzorce zostają po angielsku.
 */
private fun ecuLineIsFailure(line: String): Boolean {
    val l = line.lowercase()
    if (l.contains("retrying") || l.contains("trying next") || l.contains("ponawiam")) return false
    // Angielskie słowa pochodzą z dziennika rdzenia (jego komunikatów nie tłumaczymy, bo po nich rozpoznawane są
    // etapy zapisu), polskie — z linii dokładanych przez interfejs.
    return l.startsWith("caught:") || l.contains("fail") || l.contains("error") || l.contains("unable") ||
        l.contains("did not") || l.contains("mismatch") || l.contains("refus") ||
        l.contains("nie udało") || l.contains("błąd") || l.contains("nie powiod") ||
        l.contains("przekroczony") || l.contains("brak odpowiedzi") || l.contains("nie przyznano")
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
    return "Sterownik odczytany w tej sesji to Bosch ${dumpBosch.ifBlank { "?" }}, oprogramowanie " +
        "${dumpSoftware.ifBlank { "?" }}, a otwarty plik to Bosch ${fileBosch.ifBlank { "?" }}, oprogramowanie " +
        "${fileSoftware.ifBlank { "?" }}.\n\nTo nie jest ten sam sterownik, więc ten plik nie zostanie " +
        "zapisany. Otwórz plik, który należy do tego sterownika, albo odczytaj go ponownie, jeśli uważasz, " +
        "że numery są błędne."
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
