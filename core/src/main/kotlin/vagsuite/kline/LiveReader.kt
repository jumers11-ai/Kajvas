// Reads measuring groups in a loop on a worker thread (KW1281, 9600 baud) and optionally records
// them with LiveLogWriter. Events are raised on the worker thread: the UI marshals them.
// Port of LiveReader.cs. PORT: C# events -> LiveReaderListener; the serial port is opened by a caller supplied
// factory (once per connection attempt, closed by KLineLink.Dispose as in C#); the recording goes to an
// OutputStream supplied by the caller; the trace folder is replaced by TraceSink.
package vagsuite.kline

import vagsuite.io.SerialTransport
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** The events of the C# LiveReader, same names. Raised on the worker thread. */
interface LiveReaderListener {
    /** The ECU identification (text lines only). */
    fun Connected(text: String) {}

    /** One group read: values, or the error of a refused group. Time in s since Start. */
    fun GroupRead(group: Int, time: Double, values: List<MeasuredValue>?, error: String?, rate: Double) {}

    fun RecordingStarted(path: String) {}

    fun RecordingStopped(path: String, rows: Int) {}

    /** The link was lost after a good start; the reader reconnects by itself. */
    fun LinkLost(text: String) {}

    /** The worker ended: null after Stop, else the error. */
    fun Ended(error: String?) {}
}

/**
 * @param openPort opens the (already configured) serial transport of the cable; called once per connection
 *   attempt, the transport is closed when that attempt ends ([KLineLink.Dispose]), like the C# SerialPort.
 *   (An Android implementation that keeps the USB device open can hand out a wrapper whose close() does nothing.)
 * @param sequence the groups to read in turn.
 * @param address the controller to wake up, as [EcuModules] numbers them; the engine by default. Any other
 *   controller is read exactly the same way, but it answers its OWN groups: a group number means something
 *   different in each controller, and [Labels] (an engine label file) must not be passed for another one.
 */
class LiveReader(
    private val openPort: () -> SerialTransport,
    sequence: List<Int>,
    private val address: Int = EcuModules.EngineAddress,
    /**
     * Wybudzenie szybkie (ISO 14230) zamiast 5-bodowego — dla nowszych sterowników, np. EDC16, które po zimnym
     * starcie ignorują wybudzenie 5-bodowe. Dla EDC15 musi zostać wyłączone.
     */
    private val fastInit: Boolean = false,
) {
    private val sequence: List<Int> = ArrayList(sequence)
    private val sync = Any()
    private var worker: Thread? = null
    @Volatile private var stopRequested = false
    private var recordStartPath: String? = null
    private var recordStartOpener: ((String) -> OutputStream)? = null
    private var recordStopRequested = false
    private val markers = java.util.ArrayDeque<String>()

    private val listeners = CopyOnWriteArrayList<LiveReaderListener>()

    fun AddListener(l: LiveReaderListener) { listeners.add(l) }
    fun RemoveListener(l: LiveReaderListener) { listeners.remove(l) }

    /** Convenience: the single listener (replaces all others when set). */
    var Listener: LiveReaderListener?
        get() = listeners.firstOrNull()
        set(value) { listeners.clear(); if (value != null) listeners.add(value) }

    /** Fast group of a patched ECU (raw RAM block), null = standard groups only. */
    var Fast: FastGroup? = null

    /** Receives the text of the K-line trace on a lost link or a stop on error: the last ~4000 trace lines (every
     *  byte, ~4 s) plus a "--- reason" line, lines ended by LF. null = no trace is collected.
     *  (C#: TraceFolder + file klinetrace-*.txt.) */
    @Volatile var TraceSink: ((String) -> Unit)? = null

    private val trace = java.util.ArrayDeque<String>()

    /** Suggested file name ("klinetrace-yyyyMMdd-HHmmss.txt") of the last trace passed to [TraceSink], null if none. */
    @Volatile var LastTrace: String? = null

    /** Where [StartRecording] opens its output when called without an opener (null: a plain file at the path). */
    var RecordingOpener: ((String) -> OutputStream)? = null

    /** Channel names by "ggg.n" (live_labels.txt), null = plain "ggg.n". */
    var Labels: Map<String, String>? = null

    /**
     * Czyta grupy w trybie podstawowym (blok 28) zamiast zwykłego pomiaru (blok 29).
     *
     * To tryb AKTYWNY: sterownik wykonuje procedurę przypisaną do danej grupy — w EDC15 może to być pomiar
     * ilości wtrysku, ruch zaworu EGR albo sterowanie dawką doładowania. Trwa tylko tak długo, jak długo grupy są
     * czytane, więc zatrzymanie czytnika kończy go. Ustawiać przed [Start]; wyłącznie KW1281.
     */
    var BasicSetting: Boolean = false

    private fun AddTrace(line: String) {
        trace.addLast(line)
        while (trace.size > TraceLines) trace.removeFirst()
    }

    private fun DumpTrace(why: String) {
        val sink = TraceSink
        if (sink == null || trace.isEmpty()) return
        try {
            val name = "klinetrace-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)) + ".txt"
            val lines = ArrayList<String>(trace)
            lines.add("--- $why")
            val sb = StringBuilder()
            for (l in lines) sb.append(l).append('\n')
            sink(sb.toString())
            LastTrace = name
        } catch (e: Exception) { }
        trace.clear()
    }

    /**
     * "001.1" -> "001.1 Engine speed". A fast-group value named after a group slot ("096.1 g1.1 ...")
     * gets that slot's label: "096.1 Engine speed (g1.1)", or "(g1.1 raw)" when the vars file gives no scaling.
     */
    private fun ApplyLabels(g: Int, values: MutableList<MeasuredValue>?): MutableList<MeasuredValue>? {
        val labels = Labels
        if (labels == null || values == null) return values
        for (i in 0 until values.size) {
            val m = values[i].copy()                        // C# struct copy
            val nm = m.Name
            if (nm == null) {
                val key = LiveLogWriter.FieldName(g, i)
                val label = labels[key]
                if (label != null) m.Name = "$key $label"
            } else {
                val s = SlotRef.find(nm)
                val sp = nm.indexOf(' ')
                if (s != null && sp > 0) {
                    val label = labels[String.format(Locale.ROOT, "%03d", s.groupValues[1].toInt()) + "." + s.groupValues[2]]
                    if (label != null)
                        m.Name = nm.substring(0, sp) + " " + label + " (" + s.value + (if (m.Unit == "raw") " raw)" else ")")
                }
            }
            values[i] = m
        }
        return values
    }

    fun Start() {
        val t = Thread { Work() }
        worker = t
        t.isDaemon = true
        t.name = "K-line live reader"
        t.start()
    }

    fun Stop() { stopRequested = true }

    fun Join(ms: Int): Boolean {
        val t = worker ?: return true
        t.join(ms.toLong())
        return !t.isAlive
    }

    /** Recording starts once every group was read once (the header needs the value counts).
     *  [path] is the name reported by RecordingStarted/Stopped; the CSV goes to the stream [opener] returns for it
     *  (called on the worker thread when the recording starts), else to [RecordingOpener], else to a file at [path]. */
    fun StartRecording(path: String, opener: ((String) -> OutputStream)? = null) {
        synchronized(sync) { recordStartPath = path; recordStartOpener = opener; recordStopRequested = false }
    }

    fun StopRecording() { synchronized(sync) { recordStartPath = null; recordStartOpener = null; recordStopRequested = true } }

    /** Written on the next recorded row (ignored when not recording). */
    fun AddMarker(text: String) { synchronized(sync) { markers.addLast(text) } }

    private fun Printable(s: String): String {
        val sb = StringBuilder()
        for (ch in s) if (ch.code >= 0x20 && ch.code < 0x7F) sb.append(ch)
        return sb.toString().trim()
    }

    private fun Raise(f: (LiveReaderListener) -> Unit) {
        for (l in listeners) f(l)
    }

    private fun Work() {
        var error: String? = null
        var writer: LiveLogWriter? = null
        val distinct = ArrayList<Int>()
        for (g in sequence) if (!distinct.contains(g)) distinct.add(g)
        val last = HashMap<Int, List<MeasuredValue>>()
        var clockStart = 0L                                // nanoTime of the first connection
        var clockStarted = false                           // C#: clock != null
        var logStart = 0.0
        var ecu = ""
        var i = 0
        var wakeFails = 0                                  // failed wake-ups before the first connection
        try {
            while (!stopRequested) {
                try {
                    val link = KLineLink(openPort(), 9600, true, false)
                    try {
                        if (TraceSink != null) link.Trace = { line -> AddTrace(line) }
                        // An ECU still sending (fast group stream, a repeated block: after a link loss, or a
                        // session left open when the suite was closed while reading) would garble the 5-baud
                        // wake-up. Wait for 300 ms of silence (at most 6 s), also before the first connection.
                        val quiet = System.nanoTime()
                        var busy = 0
                        while (link.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) busy++
                        if (busy > 0) AddTrace("$busy byte(s) on the line before the wake-up")
                        val s = KLineConnect.Open(link, address, fastInit, false)
                        try {
                            // The fast group is a raw RAM block of a patched ENGINE controller, decoded with that
                            // patch's own variable list: handing it to another controller would decode whatever
                            // that controller returns as engine variables, i.e. plausible nonsense.
                            if (s is Kw1281Session && address == EcuModules.EngineAddress) s.Fast = Fast
                            // A KWP2000 controller refuses measuring blocks (7F 21 11) until the diagnostic
                            // session is open; KW1281 needs nothing of the sort.
                            if (s is Kwp2000Session) s.StartDiagnosticSession()
                            // the last ident block is the binary coding: keep the text lines only
                            val text = ArrayList<String>()
                            for (l in s.Identify()) if (l.isNotEmpty() && Printable(l) == l.trim()) text.add(l.trim())
                            ecu = text.joinToString("  ")
                            Raise { it.Connected(ecu) }
                            if (!clockStarted) { clockStart = System.nanoTime(); clockStarted = true }

                            val recent = java.util.ArrayDeque<Double>()    // read times over the last 3 s
                            while (!stopRequested) {
                                val g = sequence[i++ % sequence.size]
                                var values: MutableList<MeasuredValue>? = null
                                var groupError: String? = null
                                try {
                                    val read = if (BasicSetting) {
                                        // Blok 28 istnieje tylko w KW1281. Cichy powrót do zwykłego odczytu
                                        // byłby kłamstwem: interfejs pokazywałby tryb podstawowy, a sterownik
                                        // nic by w nim nie robił.
                                        if (s !is Kw1281Session) throw KLineException(
                                            "basic settings need KW1281; this controller answers " + s.Protocol,
                                        )
                                        s.ReadBasicSetting(g)
                                    } else s.ReadGroup(g)
                                    values = AddDerived(ApplyLabels(g, read))
                                }
                                catch (e: KLineException) {
                                    // out of step with the ECU (echo, complement, block end...): reconnect, as for no answer
                                    if (!e.InSync) throw e
                                    groupError = e.message
                                }
                                val t = (System.nanoTime() - clockStart) / 1e9
                                if (values != null) last[g] = values

                                var startPath: String? = null
                                var startOpener: ((String) -> OutputStream)? = null
                                var marker: String? = null
                                val stopRec: Boolean
                                synchronized(sync) {
                                    stopRec = recordStopRequested
                                    recordStopRequested = false
                                    if (recordStartPath != null && writer == null && last.size == distinct.size) {
                                        startPath = recordStartPath
                                        startOpener = recordStartOpener
                                        recordStartPath = null
                                        recordStartOpener = null
                                        markers.clear()
                                    }
                                    if (markers.size > 0 && values != null && writer != null) marker = markers.removeFirst()
                                    if (writer == null) markers.clear()
                                }
                                if (stopRec && writer != null) {
                                    CloseWriter(writer!!)
                                    writer = null
                                }
                                if (startPath != null) {
                                    val sp: String = startPath!!
                                    // PORT: Directory.CreateDirectory + new StreamWriter(path) -> a caller supplied OutputStream
                                    val out = (startOpener ?: RecordingOpener ?: DefaultFileOpener)(sp)
                                    writer = LiveLogWriter(sp, out, ecu, distinct, last)
                                    logStart = t
                                    Raise { it.RecordingStarted(sp) }
                                }
                                val wr = writer
                                if (wr != null && values != null) wr.Write(g, t - logStart, values, marker)

                                recent.addLast(t)
                                while (recent.size > 1 && t - recent.peekFirst() > 3) recent.removeFirst()
                                val rate = if (recent.size > 1) (recent.size - 1) / (t - recent.peekFirst()) else 0.0
                                val vals = values
                                val ge = groupError
                                Raise { it.GroupRead(g, t, vals, ge, rate) }
                            }
                        } finally {
                            s.Dispose()                       // EndOutput
                        }
                    } finally {
                        link.Dispose()
                    }
                } catch (e: KLineException) {
                    // Before the first connection, a failure is a setup problem: give up.
                    // Afterwards (a byte lost while driving, an ECU timeout), reconnect: the
                    // clock and the recording go on, the graphs just show a gap.
                    if (stopRequested) throw e
                    if (!clockStarted) {
                        // Before the first connection a failure is a setup problem (port, cable, ignition), but a
                        // wrong or missing sync byte can also be an ECU not back to idle yet (a session left open
                        // by a suite closed while reading): try the wake-up 3 times, 3 s apart, then give up.
                        if (!e.WakeUp || ++wakeFails >= 3) throw e
                        DumpTrace("wake-up $wakeFails/3: " + e.message)
                        val wf = wakeFails
                        Raise { it.LinkLost("wake-up $wf/3 failed (" + e.message + "), trying again in 3 s") }
                        var w = 0
                        while (w < 30 && !stopRequested) { Thread.sleep(100); w++ }
                        continue
                    }
                    DumpTrace("link lost: " + e.message)
                    val lt = LastTrace
                    Raise { it.LinkLost(e.message + (if (lt != null) "  (trace: $lt)" else "")) }
                    var w = 0
                    while (w < 30 && !stopRequested) { Thread.sleep(100); w++ }   // the ECU's own timeout
                }
            }
        } catch (e: Exception) {
            error = if (e is KLineException || e is IOException || e is SecurityException) e.message
                    else e.javaClass.simpleName + ": " + e.message
        } finally {
            if (error != null) DumpTrace("stopped: $error")
            val wr = writer
            if (wr != null) CloseWriter(wr)
            val er = error
            Raise { it.Ended(er) }
        }
    }

    private fun CloseWriter(w: LiveLogWriter) {
        val path = w.Path
        val rows = w.Rows
        w.Dispose()
        Raise { it.RecordingStopped(path, rows) }
    }

    companion object {
        private const val TraceLines = 4000

        const val EoiName = "End of injection (calc)"

        private val SlotRef = Regex("\\bg(\\d+)\\.(\\d+)\\b")

        /** PORT: default recording target when the caller gave none: a plain file (parent folders created). */
        private val DefaultFileOpener: (String) -> OutputStream = { p ->
            val f = File(p)
            f.absoluteFile.parentFile?.mkdirs()
            FileOutputStream(f)
        }

        /** The default channel names (resources/kline/live_labels.txt on the classpath); null when the resource is missing. */
        fun LoadLabels(): Map<String, String>? = LoadLabelsResource("/kline/live_labels.txt")

        /** Like [LoadLabels] for another classpath resource; null when it is missing. */
        fun LoadLabelsResource(resource: String): Map<String, String>? {
            val st = LiveReader::class.java.getResourceAsStream(resource) ?: return null
            return LoadLabels(st.use { String(it.readBytes(), Charsets.UTF_8) })
        }

        /** Reads "ggg.n name" lines ('#' = comment) from the text of a labels file. */
        fun LoadLabels(text: String): MutableMap<String, String> {
            val d = HashMap<String, String>()
            for (raw in (if (text.startsWith("﻿")) text.substring(1) else text).lines()) {
                var line = raw
                val hash = line.indexOf('#')
                if (hash >= 0) line = line.substring(0, hash)
                line = line.trim()
                val sp = line.indexOf(' ')
                if (sp > 0) d[line.substring(0, sp)] = line.substring(sp + 1).trim()
            }
            return d
        }

        /**
         * Values computed on the PC from the same read: end of injection = injector duration (g1.3, deg crank)
         * - start of injection (g4.2, deg BTDC), in deg ATDC as edc15-eoi (utils.get_eoi). The ECU does not
         * send it. Added only when both are in the read (fast group 96), so the K-line traffic is unchanged.
         */
        fun AddDerived(values: MutableList<MeasuredValue>?): MutableList<MeasuredValue>? {
            if (values == null) return values
            var soi = Double.NaN
            var dur = Double.NaN
            for (m in values) {
                val nm = m.Name
                if (!m.Known || nm == null || m.Unit == "raw") continue
                if (nm.endsWith("(g4.2)")) soi = m.Value
                else if (nm.endsWith("(g1.3)")) dur = m.Value
            }
            if (soi.isNaN() || dur.isNaN()) return values
            val e = MeasuredValue()
            e.Known = true
            e.Formula = 0xFF
            e.Name = EoiName
            e.Unit = "degATDC"
            e.Value = dur - soi
            values.add(e)
            return values
        }
    }
}
