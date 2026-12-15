package com.vagsuite.edc

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vagsuite.edc.net.InterfaceConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.obd.ObdDtc
import vagsuite.obd.ObdPid
import vagsuite.obd.ObdPids
import vagsuite.obd.ObdSession
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Jedna wartość pokazywana na ekranie OBD-II. */
class ObdValue(val name: String, val unit: String, val value: Double?, val error: String?)

/**
 * Stan sesji OBD-II, przepisywany na wątek główny tak samo jak [LiveBus] i [AdaptBus] i z tego samego powodu.
 */
object ObdBus {

    @Volatile private var rawRunning = false
    @Volatile private var rawStatus = ""
    @Volatile private var rawProtocol = ""
    @Volatile private var rawVin: String? = null
    private val rawValues = AtomicReference<List<ObdValue>>(emptyList())
    private val rawDtcs = AtomicReference<List<ObdDtc>>(emptyList())
    private val rawSupported = AtomicReference<List<ObdPid>>(emptyList())
    private val rawGeneration = AtomicInteger(0)

    val isRunningRaw: Boolean get() = rawRunning

    fun postRunning(v: Boolean) { rawRunning = v; rawGeneration.incrementAndGet() }
    fun postStatus(v: String) { rawStatus = v; rawGeneration.incrementAndGet() }
    fun postProtocol(v: String) { rawProtocol = v; rawGeneration.incrementAndGet() }
    fun postVin(v: String?) { rawVin = v; rawGeneration.incrementAndGet() }
    fun postValues(v: List<ObdValue>) { rawValues.set(v); rawGeneration.incrementAndGet() }
    fun postDtcs(v: List<ObdDtc>) { rawDtcs.set(v); rawGeneration.incrementAndGet() }
    fun postSupported(v: List<ObdPid>) { rawSupported.set(v); rawGeneration.incrementAndGet() }

    fun reset() {
        rawRunning = false
        rawStatus = ""
        rawProtocol = ""
        rawVin = null
        rawValues.set(emptyList())
        rawDtcs.set(emptyList())
        rawSupported.set(emptyList())
        rawGeneration.incrementAndGet()
        pump()
    }

    var generation: Int by mutableStateOf(0)
        private set
    var running: Boolean by mutableStateOf(false)
        private set
    var status: String by mutableStateOf("")
        private set
    var protocol: String by mutableStateOf("")
        private set
    var vin: String? by mutableStateOf(null)
        private set
    var values: List<ObdValue> by mutableStateOf(emptyList())
        private set
    var dtcs: List<ObdDtc> by mutableStateOf(emptyList())
        private set
    var supported: List<ObdPid> by mutableStateOf(emptyList())
        private set

    fun pump() {
        val g = rawGeneration.get()
        if (g == generation) return
        generation = g
        running = rawRunning
        status = rawStatus
        protocol = rawProtocol
        vin = rawVin
        values = rawValues.get()
        dtcs = rawDtcs.get()
        supported = rawSupported.get()
    }
}

/**
 * Sesja OBD-II na interfejsie typu ELM327 — połączenie, odpytywanie wybranych parametrów w pętli, kody usterek.
 *
 * Osobno od sesji K-line, bo to inny świat: tu protokół prowadzi adapter, a aplikacja tylko zadaje pytania.
 * Wspólne zostaje tylko to, co i tak musi być wspólne: jedno połączenie naraz i usługa pierwszoplanowa, żeby
 * Android nie uśpił procesu w trakcie jazdy próbnej.
 */
object ObdRunner {

    private val stopping = AtomicBoolean(false)
    @Volatile private var worker: Thread? = null
    @Volatile private var session: ObdSession? = null

    /** Parametry wybrane do odpytywania; puste = wszystkie zgłoszone przez sterownik. */
    @Volatile var selected: List<Int> = emptyList()

    /** Polecenie „odczytaj kody" / „skasuj kody" wykonywane między turami odpytywania. */
    private val wantDtcs = AtomicBoolean(false)
    private val wantClear = AtomicBoolean(false)
    private val wantVin = AtomicBoolean(false)

    val running: Boolean get() = worker != null

    fun readDtcs() { wantDtcs.set(true) }
    fun clearDtcs() { wantClear.set(true) }
    fun readVin() { wantVin.set(true) }

    /** @return komunikat, gdy startu nie da się zlecić, albo null. */
    fun start(state: AppState, context: Context): String? {
        if (worker != null) return "Połączenie OBD-II już trwa."
        if (state.liveReader != null) return "Trwa odczyt na żywo przez kabel — najpierw go zatrzymaj."
        if (state.adaptSession != null) return "Trwa sesja adaptacji — najpierw ją zamknij."
        vagsuite.io.InterfaceLimits.needsInterpreter(state.interfaceKind, "Tryb OBD-II")?.let { return it }

        val kind = state.interfaceKind
        val address = state.interfaceAddress
        ObdBus.reset()
        ObdBus.postStatus("Łączenie…")
        ObdBus.postRunning(true)
        stopping.set(false)

        state.runJob("Łączenie z interfejsem…") {
            val problem = withContext(Dispatchers.IO) {
                // Przy USB to samo uprawnienie co przy kablu; przy Bluetoothie i Wi-Fi nic takiego nie trzeba.
                val denied = if (kind.transport == vagsuite.io.InterfaceKind.Transport.Usb)
                    com.vagsuite.edc.usb.UsbConnector.ensurePermission(context) else null
                denied ?: KeepAliveService.startAndAwait(context, "OBD-II — " + kind.label)
            }
            if (problem != null) {
                ObdBus.postRunning(false)
                ObdBus.postStatus(problem)
                state.logLine(problem, error = true)
                KeepAliveService.stop(context)
            } else {
                val t = Thread({ run(state, context, kind, address) }, "obd")
                t.isDaemon = true
                worker = t
                t.start()
            }
        }
        return null
    }

    fun stop(state: AppState) {
        stopping.set(true)
        ObdBus.postRunning(false)
        KeepAliveService.stop(state.getApplication())
    }

    private fun run(state: AppState, context: Context, kind: vagsuite.io.InterfaceKind, address: String) {
        var why: String? = null
        var io: vagsuite.io.SerialTransport? = null
        try {
            val transport = InterfaceConnector.open(context, kind, address) { note -> state.obdLines.add(note) }
            io = transport
            // ELM327 po USB pracuje najczęściej na 38400; Bluetooth i Wi-Fi tego nie dotyczy.
            if (kind.transport == vagsuite.io.InterfaceKind.Transport.Usb) {
                try { transport.baudRate = 38400 } catch (_: Exception) { }
            }
            val s = ObdSession(transport)
            s.Trace = { line -> state.obdLines.add(line) }
            session = s

            ObdBus.postStatus("Rozpoznawanie adaptera…")
            val protocol = s.Connect()
            ObdBus.postProtocol(protocol)
            state.obdLines.add("Adapter: ${s.elm.Version.ifBlank { "nieznany" }}, protokół: ${protocol.ifBlank { "nieznany" }}")
            ObdBus.postStatus("Sprawdzanie dostępnych parametrów…")
            val supported = s.Probe()
            ObdBus.postSupported(supported)
            if (supported.isEmpty()) {
                state.obdLines.add(
                    "Sterownik nie zgłosił żadnych parametrów OBD-II. Na starszych autach zdarza się to przy " +
                        "wyłączonym zapłonie albo gdy auto w ogóle nie obsługuje generycznego OBD-II.",
                )
            }
            ObdBus.postStatus("Połączono — " + kind.label)

            while (!stopping.get()) {
                if (wantClear.getAndSet(false)) {
                    ObdBus.postStatus("Kasowanie kodów…")
                    s.ClearDtcs()
                    state.obdLines.add("Skasowano kody i zgaszono kontrolkę.")
                    ObdBus.postDtcs(s.ReadDtcs())
                    ObdBus.postStatus("Połączono — " + kind.label)
                }
                if (wantDtcs.getAndSet(false)) {
                    ObdBus.postStatus("Odczyt kodów…")
                    ObdBus.postDtcs(s.ReadDtcs())
                    ObdBus.postStatus("Połączono — " + kind.label)
                }
                if (wantVin.getAndSet(false)) {
                    ObdBus.postVin(s.ReadVin())
                }
                val pids = if (selected.isEmpty()) supported
                else supported.filter { selected.contains(it.pid) }
                if (pids.isEmpty()) {
                    Thread.sleep(300)
                    continue
                }
                val out = ArrayList<ObdValue>(pids.size)
                for (p in pids) {
                    if (stopping.get()) break
                    val r = s.Read(p)
                    out.add(ObdValue(p.name, p.unit, r.value, r.error))
                }
                ObdBus.postValues(out)
            }
        } catch (e: Throwable) {
            why = e.message ?: e.toString()
            state.obdLines.add("Połączenie OBD-II zakończone: $why")
        } finally {
            session = null
            try { io?.close() } catch (_: Exception) { }
            worker = null
            ObdBus.postRunning(false)
            ObdBus.postStatus(why ?: "Rozłączono")
        }
    }
}
