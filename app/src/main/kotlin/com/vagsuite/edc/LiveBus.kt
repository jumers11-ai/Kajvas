package com.vagsuite.edc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import vagsuite.kline.MeasuredValue
import vagsuite.map.LogTrace
import vagsuite.map.MapTrace
import vagsuite.map.SimpleTraceChannel
import vagsuite.map.TraceChannel
import vagsuite.map.TracePoint

/**
 * The live reading in one place, so that the live screen and every open map editor see the same samples.
 *
 * The Windows app kept the live run in the log viewer and let the map viewers read it (frmLogViewer.Live.cs ->
 * MapViewerEx.LogTrace). Here the reader thread pushes samples in and the UI pulls them out; there is one run at a
 * time, so a plain object is enough.
 *
 * Thread safety: [push] runs on the reader thread, everything else on the UI thread, so the sample buffers are
 * guarded by [lock]. [generation] is Compose state and is what makes the UI recompose.
 */
object LiveBus {

    /** One recorded channel: its samples grow while the run lasts. */
    class Channel(val name: String, val unit: String) {
        var times = DoubleArray(1024)
        var values = DoubleArray(1024)
        var count = 0
            internal set

        fun add(t: Double, v: Double) {
            if (count == times.size) {
                times = times.copyOf(count * 2)
                values = values.copyOf(count * 2)
            }
            times[count] = t
            values[count] = v
            count++
        }

        /** The newest value, NaN when nothing has been read yet. Call under [lock]: the reader thread replaces
         *  `values` when the buffer grows, so an unguarded read could pair a new count with the old array. */
        val last: Double get() = if (count == 0) Double.NaN else values[count - 1]

        fun snapshot(): SimpleTraceChannel =
            SimpleTraceChannel(name, unit, times.copyOf(count), values.copyOf(count))
    }

    private val lock = Any()
    private val channelsByName = LinkedHashMap<String, Channel>()

    // ------------------------------------------------------------------ what the reader thread writes
    // Plain atomics and @Volatile fields, never Compose state: snapshot state must not be written off the main
    // thread, and `generation++` from the reader would be a read-modify-write whose bumps can be lost, which would
    // stall the chart and the map trace mid-run. [pump] copies these into the state below, on the main thread.
    private val rawGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile private var rawRunning: Boolean = false

    @Volatile private var rawStatus: String = "Not connected"

    @Volatile private var rawRate: Double = 0.0

    @Volatile private var rawClock: Double = 0.0

    @Volatile private var rawRecordingTo: String? = null

    @Volatile private var rawRecordedRows: Int = 0

    @Volatile private var rawEcuIdent: String = ""

    // ------------------------------------------------------------------ what the UI reads
    /** Bumped on every batch of samples: read it in a composable to follow the run. */
    var generation: Int by mutableStateOf(0)
        private set

    /** True while a reader is connected and looping. */
    var running: Boolean by mutableStateOf(false)
        private set

    /** What the live screen shows next to the state lamp ("Reading", "Link lost", an error). */
    var status: String by mutableStateOf("Not connected")
        private set

    /** Reads per second, as the Windows bar showed them. */
    var rate: Double by mutableStateOf(0.0)
        private set

    /** Seconds since the run started (the reader's clock). */
    var clock: Double by mutableStateOf(0.0)
        private set

    var recordingTo: String? by mutableStateOf(null)
        private set

    var recordedRows: Int by mutableStateOf(0)
        private set

    /** The controller's identification, as the ECU answers it on connect (part number, software, coding). */
    var ecuIdent: String by mutableStateOf("")
        private set

    /** Set by the UI when it starts or gives up on a run; safe from either thread. */
    fun postRunning(value: Boolean) {
        rawRunning = value
    }

    /** Set by the UI or by the reader's callbacks; safe from either thread. */
    fun postStatus(text: String) {
        rawStatus = text
    }

    fun postRate(value: Double) {
        rawRate = value
    }

    /** Set from the reader thread when the controller has answered its identification. */
    fun postEcuIdent(text: String) {
        rawEcuIdent = text
    }

    fun postRecording(path: String?, rows: Int = rawRecordedRows) {
        rawRecordingTo = path
        rawRecordedRows = rows
    }

    /**
     * Copies what the reader thread has posted into Compose state. Called from a main-thread effect that runs for
     * the whole app ([com.vagsuite.edc.LiveBusPump]), so every screen — the live view and any open map editor —
     * follows the same run.
     */
    fun pump() {
        val g = rawGeneration.get()
        if (generation != g) generation = g
        if (running != rawRunning) running = rawRunning
        if (status != rawStatus) status = rawStatus
        if (rate != rawRate) rate = rawRate
        if (clock != rawClock) clock = rawClock
        if (recordingTo != rawRecordingTo) recordingTo = rawRecordingTo
        if (recordedRows != rawRecordedRows) recordedRows = rawRecordedRows
        if (ecuIdent != rawEcuIdent) ecuIdent = rawEcuIdent
    }

    /** True while the reader thread believes it is running — readable from any thread. */
    val isRunningRaw: Boolean get() = rawRunning

    /** Channel names in the order they first appeared. */
    fun channelNames(): List<String> = synchronized(lock) { channelsByName.keys.toList() }

    fun channel(name: String): Channel? = synchronized(lock) { channelsByName[name] }

    /** The newest value and unit of a channel, read under the lock — what the UI should display. */
    fun latest(name: String): Pair<Double, String> = synchronized(lock) {
        val ch = channelsByName[name] ?: return Pair(Double.NaN, "")
        Pair(ch.last, ch.unit)
    }

    /** A channel's min and max so far, or null when it has no samples. Read under the lock. */
    fun rangeOf(name: String): Pair<Double, Double>? = synchronized(lock) {
        val ch = channelsByName[name] ?: return null
        var lo = Double.MAX_VALUE
        var hi = -Double.MAX_VALUE
        for (i in 0 until ch.count) {
            val v = ch.values[i]
            if (v.isNaN()) continue
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        if (lo > hi) null else Pair(lo, hi)
    }

    /** A channel's samples, copied under the lock — what the UI should chart. */
    fun samplesOf(name: String): SimpleTraceChannel? = synchronized(lock) { channelsByName[name]?.snapshot() }

    fun lastOf(name: String): Double = synchronized(lock) { channelsByName[name]?.last ?: Double.NaN }

    fun sampleCount(): Int = synchronized(lock) { channelsByName.values.firstOrNull()?.count ?: 0 }

    /** Snapshots every channel for drawing or for the map trace. */
    fun snapshot(): List<SimpleTraceChannel> = synchronized(lock) { channelsByName.values.map { it.snapshot() } }

    /** Called by the reader thread for one group read. */
    fun push(time: Double, values: List<MeasuredValue>) {
        synchronized(lock) {
            for (m in values) {
                if (!m.Known) continue
                val name = m.Name ?: continue
                val ch = channelsByName.getOrPut(name) { Channel(name, m.Unit) }
                ch.add(time, m.Value)
            }
        }
        rawClock = time
        rawGeneration.incrementAndGet()
    }

    fun reset() {
        synchronized(lock) { channelsByName.clear() }
        rawClock = 0.0
        rawRate = 0.0
        rawRecordedRows = 0
        rawRecordingTo = null
        rawEcuIdent = ""
        rawGeneration.incrementAndGet()
        traceCache.clear()
    }

    // ------------------------------------------------------------------ the map trace
    /** Which live channel feeds which map axis, remembered per map so the pick is stable while the run goes on.
     *  Keyed by the map's name and address, not by the MapTrace instance: the editor rebuilds its MapTrace
     *  whenever the image changes, and instance keys would pile up dead entries. */
    private val traceCache = HashMap<String, Pair<String?, String?>>()

    /**
     * The cell the engine is in right now for [trace]'s map, or null while no run is going or no live channel
     * matches the map's axes. The channels are matched by name and unit exactly as the Windows map trace did
     * ([LogTrace.autoChannel]).
     */
    fun tracePointFor(trace: MapTrace): TracePoint? {
        if (!rawRunning && sampleCount() == 0) return null
        val table = trace.table
        val key = table.name + "@" + table.address
        val pick = traceCache.getOrPut(key) {
            val snap: List<TraceChannel> = snapshot()
            if (snap.isEmpty()) return null
            val x = LogTrace.autoChannel(snap, table.xAxisName, table.xAxisUnits)?.name
            val y = LogTrace.autoChannel(snap, table.yAxisName, table.yAxisUnits)?.name
            Pair(x, y)
        }
        val xName = pick.first ?: return null
        val yName = pick.second ?: return null
        val xv = lastOf(xName)
        val yv = lastOf(yName)
        if (xv.isNaN() || yv.isNaN()) return null
        return trace.update(xv, yv)
    }

    /** Forgets the channel pick of every map (after the group sequence changed). */
    fun clearTraceCache() = traceCache.clear()
}
