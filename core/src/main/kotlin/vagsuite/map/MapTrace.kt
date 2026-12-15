package vagsuite.map

import java.util.Locale

// =========================================================================================================
// Log model as the trace needs it. The log viewer area has its own LogFile / LogChannel; to keep this layer
// independent of it the trace talks to these two small interfaces (adapt a LogChannel by delegating its
// Name, Unit, Time, ValueAt and IndexAtOrBefore). SimpleTraceChannel is a ready-made faithful implementation.
// =========================================================================================================

/** The part of C# LogChannel the map trace uses. [time] is in seconds (log time, before the log offset). */
interface TraceChannel {
    val name: String
    val unit: String
    val time: DoubleArray
    /** Value at time t (log time), linearly interpolated; NaN outside the samples. */
    fun valueAt(t: Double): Double
    /** Index of the last sample with time <= t (0 when t is before the first, -1 for no samples). */
    fun indexAtOrBefore(t: Double): Int
}

/** The part of C# LogFile the map trace uses. [offset] is added to every time when drawn, to line logs up. */
interface TraceLog {
    val offset: Double
    val channels: List<TraceChannel>
}

/** C# LogChannel.ValueAt / IndexAtOrBefore over plain sample arrays. */
class SimpleTraceChannel(
    override val name: String,
    override val unit: String,
    override val time: DoubleArray,
    val value: DoubleArray
) : TraceChannel {
    override fun valueAt(t: Double): Double {
        val n = time.size
        if (n == 0 || t < time[0] || t > time[n - 1]) return Double.NaN
        val i = indexAtOrBefore(t)
        if (i >= n - 1) return value[n - 1]
        val t0 = time[i]
        val t1 = time[i + 1]
        if (t1 <= t0) return value[i]
        return value[i] + (value[i + 1] - value[i]) * (t - t0) / (t1 - t0)
    }

    override fun indexAtOrBefore(t: Double): Int {
        var lo = 0
        var hi = time.size - 1
        if (hi < 0) return -1
        if (t <= time[0]) return 0
        if (t >= time[hi]) return hi
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (time[mid] <= t) lo = mid else hi = mid
        }
        return lo
    }
}

class SimpleTraceLog(
    val name: String = "",
    override var offset: Double = 0.0,
    override val channels: MutableList<TraceChannel> = ArrayList()
) : TraceLog

// =========================================================================================================
// LogTrace.cs: the shared state of the log viewer and the channel <-> axis matching
// =========================================================================================================

/** What kind of quantity an axis name/unit stands for (the branches of [LogTrace.autoChannel]). */
enum class AxisKind { EngineSpeed, AirMass, Quantity, Pressure, Temperature, VehicleSpeed, Other }

/**
 * Port of the static class LogTrace: what the log viewer shows (open logs, cursor, time range), the global
 * on/off switch, the channels chosen by hand per axis name, and the channel <-> map axis matching.
 */
object LogTrace {
    /** Channel name stored in [axisChannel] when the user switches an axis off. */
    const val NoChannel = "(none)"

    val logs: MutableList<TraceLog> = ArrayList()
    @Volatile var cursor: Double = Double.NaN
    @Volatile var rangeStart: Double = 0.0
    @Volatile var rangeEnd: Double = 0.0

    private val listeners = ArrayList<() -> Unit>()

    /** Registers a callback for "Changed" (logs, cursor, range or Enabled changed). */
    fun addChangedListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeChangedListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    private fun raiseChanged() { val copy = synchronized(listeners) { ArrayList(listeners) }; for (l in copy) l() }

    // PORT: the original keeps this switch in the registry (default on); here it lives in memory, default on.
    private var enabledValue = true

    /** Global switch of the trace on every map viewer. */
    var enabled: Boolean
        get() = enabledValue
        set(value) {
            if (value == enabledValue) return
            enabledValue = value
            raiseChanged()
        }

    /** Channel chosen by hand for an axis name (this session); missing = automatic. */
    val axisChannel: MutableMap<String, String> = HashMap()

    fun publish(current: List<TraceLog>, cursor: Double, t0: Double, t1: Double) {
        logs.clear()
        logs.addAll(current)
        this.cursor = cursor
        rangeStart = t0
        rangeEnd = t1
        raiseChanged()
    }

    /** The channel of a log that matches a map axis, by hand or by its name. */
    fun channelFor(log: TraceLog, axisName: String?, axisUnits: String?): TraceChannel? =
        channelFor(log.channels, axisName, axisUnits)

    /** Same for a plain channel list (a live session without log file). */
    fun channelFor(channels: List<TraceChannel>, axisName: String?, axisUnits: String?): TraceChannel? {
        val chosen = axisChannel[axisName ?: ""]
        if (chosen != null) {
            if (chosen == NoChannel) return null
            for (c in channels) if (c.name == chosen) return c
            return null
        }
        return autoChannel(channels, axisName, axisUnits)
    }

    private fun has(s: String, vararg words: String): Boolean {
        for (w in words) if (s.contains(w)) return true
        return false
    }

    private fun axisText(axisName: String?, axisUnits: String?): String =
        ((axisName ?: "") + " " + (axisUnits ?: "")).lowercase(Locale.ROOT)

    /** Which branch of the matching an axis name/unit falls into (null when the axis text is blank). */
    fun classifyAxis(axisName: String?, axisUnits: String?): AxisKind? {
        val a = axisText(axisName, axisUnits)
        if (a.trim().isEmpty()) return null
        return when {
            has(a, "rpm", "engine speed", "/min") -> AxisKind.EngineSpeed
            has(a, "mg/h", "maf", "air mass", "airmass", "airflow", "air flow") -> AxisKind.AirMass
            has(a, "mg/st", "quantity", "iq ", "iq(", " iq") || a.startsWith("iq") -> AxisKind.Quantity
            has(a, "mbar", "boost", "pressure", "press") -> AxisKind.Pressure
            has(a, "°c", "temp") -> AxisKind.Temperature
            has(a, "km/h", "vehicle speed") -> AxisKind.VehicleSpeed
            else -> AxisKind.Other
        }
    }

    fun autoChannel(log: TraceLog, axisName: String?, axisUnits: String?): TraceChannel? =
        autoChannel(log.channels, axisName, axisUnits)

    /**
     * Guesses the channel from the axis name: engine speed, injected quantity, pressure, temperature, air mass,
     * vehicle speed; else the most shared words. Highest score wins, the first of equal scores. Channel names
     * and units are compared lower-cased; the axis text is "<name> <units>" lower-cased.
     */
    fun autoChannel(channels: List<TraceChannel>, axisName: String?, axisUnits: String?): TraceChannel? {
        val a = axisText(axisName, axisUnits)
        if (a.trim().isEmpty()) return null
        var best: TraceChannel? = null
        var bestScore = 0
        for (c in channels) {
            val n = c.name.lowercase(Locale.ROOT)
            val u = c.unit.lowercase(Locale.ROOT)
            var score = 0
            if (has(a, "rpm", "engine speed", "/min")) {
                if (u == "/min" || u == "rpm") score = 10
                if (has(n, "engine speed", "rpm")) score += 5
            } else if (has(a, "mg/h", "maf", "air mass", "airmass", "airflow", "air flow")) {
                // before the quantity: "Airflow mg/stroke" (IQ by MAF limiter) is an air mass, not an IQ.
                // Only an air mass channel fits (never the injected quantity nor the intake air temperature).
                val air = has(n, "air mass", "airmass", "air flow", "airflow", "maf")
                if (air && has(u, "mg/h", "mg/str", "mg/st", "mg/hub")) score = 10
                if (score > 0 && has(n, "actual")) score += 2
            } else if (has(a, "mg/st", "quantity", "iq ", "iq(", " iq") || a.startsWith("iq")) {
                if (has(u, "mg/str", "mg/st", "mg/hub")) score = 10
                if (has(n, "quant", "qty")) score += 5
                if (has(n, "limit")) score -= 3
            } else if (has(a, "mbar", "boost", "pressure", "press")) {
                if (u == "mbar" || u == "hpa") score = 10
                if (score > 0 && has(a, "atmos", "ambient") == has(n, "atmos", "ambient")) score += 3   // a pressure channel only
                if (score > 0 && has(n, "actual")) score += 2
            } else if (has(a, "°c", "temp")) {
                if (u.contains("°c") || u.contains("degc")) score = 10   // VCDS: °C, live logger: degC
                if (score > 0 && (if (has(a, "fuel")) has(n, "fuel") else if (has(a, "intake", "air")) has(n, "intake", "air") else has(n, "coolant"))) score += 3   // a temperature only
            } else if (has(a, "km/h", "vehicle speed")) {
                if (u == "km/h") score = 10
            } else {
                for (w in a.split(' ', '(', ')', '.', '/').filter { it.isNotEmpty() })
                    if (w.length > 2 && n.contains(w)) score += 2
            }
            if (score > bestScore) { bestScore = score; best = c }
        }
        return best
    }
}

// =========================================================================================================
// MapViewerEx.LogTrace.cs: where a (x, y) pair lands on the table
// =========================================================================================================

/** One neighbouring cell of a traced position with its bilinear weight and real value (raw*correction+offset). */
data class TraceCell(val row: Int, val col: Int, val weight: Double, val value: Double)

/**
 * A traced position on a map.
 *
 * Axis indexes are indexes into the AXIS ARRAYS ([MapTable.xAxisRaw] / [MapTable.yAxisRaw]); the table rows
 * and columns are given in [cells]/[nearestRow]/[nearestCol] in DISPLAY coordinates (the Y axis index is turned
 * into a display row with the upside-down rule of the viewer).
 *
 * @property fx fractional column index (0..nx-1), @property fy fractional index on the Y axis (0..ny-1)
 * @property xIndex0 / [xIndex1] the two columns that enclose fx (equal at the far end); same for y
 * @property ax weight of xIndex1 (fx - xIndex0), @property ay weight of yIndex1
 * @property cells the four neighbours, in the order (x0,y0) (x1,y0) (x0,y1) (x1,y1), weights (1-ax)(1-ay), ax(1-ay), (1-ax)ay, ax*ay
 * @property nearestRow / [nearestCol] the cell nearest to the point (the one the viewer outlines)
 * @property tableValue the table value in real units at that point, interpolated between the 4 cells
 * @property time sample time of this point (NaN when not time-stamped)
 */
data class TracePoint(
    val xValue: Double, val yValue: Double,
    val fx: Double, val fy: Double,
    val xIndex0: Int, val xIndex1: Int, val yIndex0: Int, val yIndex1: Int,
    val ax: Double, val ay: Double,
    val cells: List<TraceCell>,
    val nearestRow: Int, val nearestCol: Int,
    val tableValue: Double,
    val time: Double = Double.NaN
)

/** What the trace shows for one log: the path of the range, the cursor point, its trail and the label. */
class LogTraceFrame(
    val log: TraceLog,
    val xChannel: TraceChannel?,
    val yChannel: TraceChannel?,
    val path: List<TracePoint>,
    val cursor: TracePoint?,
    val trail: List<TracePoint>,
    val label: String?
)

/**
 * The geometry of the log trace on a [MapTable] (BuildTraceGrid / TableValueAt / Place / AxisIndex), without the
 * painting. [update] is the live entry point (feed the current x and y channel values), [traceLog] replays a log
 * the way the viewer draws it.
 *
 * The axes are searched in their real units (see [MapTable.axisReal]): the X axis is the column axis, the Y axis
 * the row axis. An axis with a single value needs no channel (its index is 0).
 */
class MapTrace(val table: MapTable, val trailSeconds: Double = TrailSeconds) {
    /** Number of columns / Y axis positions that take part: min(axis length, table size). */
    val nx: Int = minOf(table.xAxisRaw.size, table.columns)
    val ny: Int = minOf(table.yAxisRaw.size, table.rows)

    /** False when the viewer would not trace this map (no axis values or no cells). */
    val isAvailable: Boolean = nx >= 1 && ny >= 1

    /** Axis values in real units, axis index order. */
    val xAxis: DoubleArray = DoubleArray(nx) { table.axisReal(table.xAxisRaw[it], table.xAxisCorrection, table.xAxisOffset) }
    val yAxis: DoubleArray = DoubleArray(ny) { table.axisReal(table.yAxisRaw[it], table.yAxisCorrection, table.yAxisOffset) }

    private val history = ArrayList<TracePoint>()

    /** Display row of Y axis index [j] (the viewer's `m_isUpsideDown ? ny - 1 - j : j`). */
    fun rowOfYIndex(j: Int): Int = if (table.isUpsideDown) ny - 1 - j else j

    /** CellReal: raw * correction + offset of the cell at axis indexes (i, j); NaN for a missing cell. */
    fun cellReal(i: Int, j: Int): Double {
        val row = rowOfYIndex(j)
        if (!table.hasCell(row, i)) return Double.NaN
        return table.rawAt(row, i) * table.correction + table.offset
    }

    /** Table value (real units) at fractional axis indexes, interpolated between the 4 cells (TableValueAt). */
    fun tableValueAt(fx: Double, fy: Double): Double =
        if (!isAvailable) Double.NaN else point(Double.NaN, Double.NaN, fx, fy, Double.NaN).tableValue

    private fun point(xValue: Double, yValue: Double, fx: Double, fy: Double, time: Double): TracePoint {
        val i0 = minOf(Math.floor(fx).toInt(), nx - 1)
        val j0 = minOf(Math.floor(fy).toInt(), ny - 1)
        val i1 = minOf(i0 + 1, nx - 1)
        val j1 = minOf(j0 + 1, ny - 1)
        val ax = fx - i0
        val ay = fy - j0
        val v00 = cellReal(i0, j0)
        val v10 = cellReal(i1, j0)
        val v01 = cellReal(i0, j1)
        val v11 = cellReal(i1, j1)
        val value = (v00 * (1 - ax) + v10 * ax) * (1 - ay) + (v01 * (1 - ax) + v11 * ax) * ay
        val cells = listOf(
            TraceCell(rowOfYIndex(j0), i0, (1 - ax) * (1 - ay), v00),
            TraceCell(rowOfYIndex(j0), i1, ax * (1 - ay), v10),
            TraceCell(rowOfYIndex(j1), i0, (1 - ax) * ay, v01),
            TraceCell(rowOfYIndex(j1), i1, ax * ay, v11)
        )
        // Math.Round (banker's rounding) of the fractional index picks the outlined cell
        val nearX = Math.rint(fx).toInt().coerceIn(0, nx - 1)
        val nearY = Math.rint(fy).toInt().coerceIn(0, ny - 1)
        return TracePoint(xValue, yValue, fx, fy, i0, i1, j0, j1, ax, ay, cells, rowOfYIndex(nearY), nearX, value, time)
    }

    /**
     * Where the pair ([xValue], [yValue]) (real units of the two axes: e.g. engine speed and injected quantity)
     * lands on the table. Null when the trace is not available or a value is NaN on an axis that has more than
     * one value (Place returns false then). Values beyond the axis ends are clamped to the end cell.
     */
    fun locate(xValue: Double, yValue: Double, time: Double = Double.NaN): TracePoint? {
        if (!isAvailable) return null
        var fx = 0.0
        var fy = 0.0
        if (nx > 1) {
            if (xValue.isNaN()) return null
            fx = axisIndex(xAxis, xValue)
        }
        if (ny > 1) {
            if (yValue.isNaN()) return null
            fy = axisIndex(yAxis, yValue)
        }
        return point(xValue, yValue, fx, fy, time)
    }

    /**
     * Live update: locates the pair, appends it to the trail history (points older than [trailSeconds] before
     * this one are dropped) and returns it. [timeSeconds] defaults to the monotonic clock.
     */
    fun update(xValue: Double, yValue: Double, timeSeconds: Double = System.nanoTime() / 1e9): TracePoint? {
        val p = locate(xValue, yValue, timeSeconds) ?: return null
        history.add(p)
        val limit = timeSeconds - trailSeconds
        var drop = 0
        while (drop < history.size && history[drop].time < limit) drop++
        if (drop > 0) history.subList(0, drop).clear()
        return p
    }

    /** The trail: the points of the last [trailSeconds] up to and including the newest, oldest first. */
    fun trail(): List<TracePoint> = ArrayList(history)

    /** The newest traced point, or null. */
    fun current(): TracePoint? = history.lastOrNull()

    fun clear() { history.clear() }

    // ---------- log replay (PaintLogTrace without the painting) ----------

    /**
     * What the viewer draws for [log]: the samples inside the time range ([rangeStart], [rangeEnd] are graph times
     * = log time + log offset), the cursor point with the trail of the last [trailSeconds] before it, and the
     * label text ("<x value> <unit> · <y value> <unit>  → <table value>"). Null when the log has no channel for an
     * axis that needs one. The channel matching is [LogTrace.channelFor] (hand-picked or automatic).
     */
    fun traceLog(
        log: TraceLog,
        cursor: Double = LogTrace.cursor,
        rangeStart: Double = LogTrace.rangeStart,
        rangeEnd: Double = LogTrace.rangeEnd
    ): LogTraceFrame? {
        if (!isAvailable) return null
        // an axis with one value needs no channel
        val cx = if (nx > 1) LogTrace.channelFor(log, table.xAxisName, table.xAxisUnits) else null
        val cy = if (ny > 1) LogTrace.channelFor(log, table.yAxisName, table.yAxisUnits) else null
        if ((nx > 1 && cx == null) || (ny > 1 && cy == null)) return null
        val clock = cx ?: cy ?: return null

        val path = ArrayList<TracePoint>()
        val t0 = rangeStart - log.offset
        val t1 = rangeEnd - log.offset
        for (i in clock.time.indices) {
            val t = clock.time[i]
            if (t < t0 || t > t1) continue
            val p = place(cx, cy, t)
            if (p != null) path.add(p)
        }
        if (cursor.isNaN()) return LogTraceFrame(log, cx, cy, path, null, emptyList(), null)
        val tc = cursor - log.offset
        val pc = place(cx, cy, tc) ?: return LogTraceFrame(log, cx, cy, path, null, emptyList(), null)
        val trail = ArrayList<TracePoint>()
        var i = clock.indexAtOrBefore(tc - trailSeconds)
        while (i >= 0 && i < clock.time.size && clock.time[i] < tc) {
            if (clock.time[i] >= tc - trailSeconds) {
                val p = place(cx, cy, clock.time[i])
                if (p != null) trail.add(p)
            }
            i++
        }
        trail.add(pc)
        val label = (if (cx != null) formatValue(cx.valueAt(tc)) + " " + cx.unit else "") +
            (if (cx != null && cy != null) " · " else "") +
            (if (cy != null) formatValue(cy.valueAt(tc)) + " " + cy.unit else "") +
            "  → " + formatValue(pc.tableValue)
        return LogTraceFrame(log, cx, cy, path, pc, trail, label)
    }

    /** All logs the log viewer published through [LogTrace.publish], in order (the index picks the colour). */
    fun traceAll(): List<LogTraceFrame> {
        val out = ArrayList<LogTraceFrame>()
        if (!LogTrace.enabled) return out
        for (log in LogTrace.logs.toList()) traceLog(log)?.let { out.add(it) }
        return out
    }

    /** Place(): position of the log at time [t] (log time); null when a channel has no value there. */
    private fun place(cx: TraceChannel?, cy: TraceChannel?, t: Double): TracePoint? {
        var fx = 0.0
        var fy = 0.0
        var xv = Double.NaN
        var yv = Double.NaN
        if (cx != null) {
            val v = cx.valueAt(t)
            if (v.isNaN()) return null
            xv = v
            fx = axisIndex(xAxis, v)
        }
        if (cy != null) {
            val v = cy.valueAt(t)
            if (v.isNaN()) return null
            yv = v
            fy = axisIndex(yAxis, v)
        }
        return point(xv, yv, fx, fy, t)
    }

    companion object {
        /** Seconds of trail behind the cursor. */
        const val TrailSeconds = 2.0

        /** ARGB colours of the traced logs (index = log order, wrapping); light and dark skin variants. */
        val TraceColors: IntArray = intArrayOf(
            0xFF0032C8.toInt(), 0xFFC800A0.toInt(), 0xFF008C8C.toInt(), 0xFF783C00.toInt())
        val TraceColorsDark: IntArray = intArrayOf(
            0xFF5AC8FF.toInt(), 0xFFFF6EE6.toInt(), 0xFF78FFA0.toInt(), 0xFFFFC85A.toInt())

        /** Fractional index of [v] on the axis (clamped to its ends); works for ascending and descending axes. */
        fun axisIndex(axis: DoubleArray, v: Double): Double {
            val n = axis.size
            if (n <= 1) return 0.0
            val up = axis[n - 1] >= axis[0]
            if (if (up) v <= axis[0] else v >= axis[0]) return 0.0
            if (if (up) v >= axis[n - 1] else v <= axis[n - 1]) return (n - 1).toDouble()
            for (i in 0 until n - 1) {
                val a = axis[i]
                val b = axis[i + 1]
                val inside = if (up) (v >= a && v <= b) else (v <= a && v >= b)
                if (inside) return if (b == a) i.toDouble() else i + (v - a) / (b - a)
            }
            return (n - 1).toDouble()
        }

        /** Screen position of a fractional index between the cell centres (for the UI to draw the ring). */
        fun lerp(centers: FloatArray, fi: Double): Float {
            val i = Math.floor(fi).toInt()
            if (i >= centers.size - 1) return centers[centers.size - 1]
            if (i < 0) return centers[0]
            return (centers[i] + (centers[i + 1] - centers[i]) * (fi - i)).toFloat()
        }

        /** LogGraph.FormatValue: "-" for NaN, else F0 (>= 1000), F1 (>= 10) or F2, invariant culture. */
        fun formatValue(v: Double): String {
            if (v.isNaN()) return "-"
            val a = Math.abs(v)
            val decimals = if (a >= 1000) 0 else if (a >= 100) 1 else if (a >= 10) 1 else 2
            return fmtFixed(v, decimals)
        }
    }
}
