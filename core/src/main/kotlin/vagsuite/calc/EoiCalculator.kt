package vagsuite.calc

import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.util.u8
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * End of injection (degrees ATDC) on an SOI map's axes, as eoi.py computes it
 * (utils.get_actual_duration and get_eoi), with the same arithmetic:
 * for each SOI cell the duration selector picks one or two duration maps from the SOI value,
 * the duration is their mean at that rpm / IQ, and EOI = duration - SOI.
 */
object EoiCalculator {
    const val SoiName = "Start of injection"
    const val EoiName = "End of injection"
    private const val SoiFactor = -0.023437
    private const val SoiOffset = 78.0
    private const val DurationFactor = 0.023437
    private const val IqFactor = 0.01

    class Result {
        var Rpm: IntArray = IntArray(0)                 // SOI map rows
        var Iq: DoubleArray = DoubleArray(0)            // SOI map columns
        var Soi: Array<DoubleArray> = emptyArray()      // [rpm][iq], degrees BTDC
        var Duration: Array<DoubleArray> = emptyArray()
        var Eoi: Array<DoubleArray> = emptyArray()      // degrees ATDC
    }

    /** SOI maps of the file ordered by codeblock, then address. */
    fun soiMaps(symbols: SymbolCollection): List<SymbolHelper> {
        val maps = ArrayList<SymbolHelper>()
        for (sh in symbols) if (sh.Varname.startsWith(SoiName)) maps.add(sh)
        maps.sortWith(Comparator { a, b ->
            val c = a.CodeBlock.compareTo(b.CodeBlock)
            if (c != 0) c else a.Flash_start_address.compareTo(b.Flash_start_address)
        })
        return maps
    }

    /** The default SOI map: 90 degC in the given codeblock, else in the first
     *  manual codeblock, else the first 90 degC map. */
    fun defaultSoi(maps: List<SymbolHelper>, codeBlock: Int): SymbolHelper? {
        for (sh in maps)
            if (sh.CodeBlock == codeBlock && sh.Varname.contains(" 90 ")) return sh
        return defaultSoi(maps)
    }

    /** The default SOI map: 90 degC, in the first manual codeblock if there is one. */
    fun defaultSoi(maps: List<SymbolHelper>): SymbolHelper? {
        var first90: SymbolHelper? = null
        for (sh in maps) {
            if (!sh.Varname.contains(" 90 ")) continue
            if (sh.Varname.contains("manual")) return sh
            if (first90 == null) first90 = sh
        }
        if (first90 != null) return first90
        return if (maps.isNotEmpty()) maps[maps.size - 1] else null
    }

    /** The EOI map's name for an SOI map: "Start of injection (SOI) 90 °C [...]"
     *  becomes "End of injection (EOI) 90 °C [...]". */
    fun eoiMapName(soi: SymbolHelper): String {
        val name = soi.Varname
        if (name.startsWith("$SoiName (SOI)")) return "$EoiName (EOI)" + name.substring("$SoiName (SOI)".length)
        if (name.startsWith(SoiName)) return EoiName + name.substring(SoiName.length)
        return "$EoiName ($name)"
    }

    /** @throws IllegalArgumentException (C#: ArgumentException) when the file/maps do not allow the computation. */
    fun compute(file: ByteArray, symbols: SymbolCollection, soi: SymbolHelper): Result {
        val cb = soi.CodeBlock
        val r = Result()
        val rpmRaw = axis(file, soi.X_axis_address)
        val iqRaw = axis(file, soi.Y_axis_address)
        r.Rpm = rpmRaw
        r.Iq = DoubleArray(iqRaw.size)
        for (j in iqRaw.indices) r.Iq[j] = iqRaw[j] * IqFactor
        r.Soi = Array(rpmRaw.size) { DoubleArray(0) }
        for (i in rpmRaw.indices) {
            r.Soi[i] = DoubleArray(iqRaw.size)
            for (j in iqRaw.indices)
                r.Soi[i][j] = int16(file, soi.Flash_start_address.toInt() + 2 * (i * iqRaw.size + j)) * SoiFactor + SoiOffset
        }

        // Selector: SOI breakpoints (descending) -> duration map index.
        val sel = selector(symbols, cb)
        val selRaw = axis(file, sel.X_axis_address)
        val selX = DoubleArray(selRaw.size)
        val selMap = IntArray(selRaw.size)
        for (k in selRaw.indices) {
            // Math.Round(x, 2, MidpointRounding.ToEven) = round-half-even(x * 100) / 100
            selX[k] = Math.rint((selRaw[k] * SoiFactor + SoiOffset) * 100.0) / 100.0
            selMap[k] = Math.rint(int16(file, sel.Flash_start_address.toInt() + 2 * k) / 256.0).toInt()
        }

        val durations = durations(file, symbols, cb)

        r.Duration = Array(rpmRaw.size) { DoubleArray(0) }
        r.Eoi = Array(rpmRaw.size) { DoubleArray(0) }
        for (i in rpmRaw.indices) {
            r.Duration[i] = DoubleArray(iqRaw.size)
            r.Eoi[i] = DoubleArray(iqRaw.size)
            for (j in iqRaw.indices) {
                val s = r.Soi[i][j]
                val (one, other) = selectDuration(s, selX, selMap)
                if (one >= durations.size || other >= durations.size)
                    throw IllegalArgumentException("the selector points to duration map " + max(one, other) + " but there are " + durations.size)
                val d = (durations[one].at(rpmRaw[i].toDouble(), r.Iq[j]) + durations[other].at(rpmRaw[i].toDouble(), r.Iq[j])) / 2
                r.Duration[i][j] = d
                r.Eoi[i][j] = -s + d
            }
        }
        return r
    }

    private fun selector(symbols: SymbolCollection, cb: Int): SymbolHelper {
        val named = ArrayList<SymbolHelper>()
        for (sh in symbols) if (sh.CodeBlock == cb && sh.Varname.contains("Selector for")) named.add(sh)
        if (named.size > 0) {
            named.sortWith(Comparator { a, b -> a.Varname.compareTo(b.Varname) }) // string.CompareOrdinal
            return named[0]
        }
        for (sh in symbols)
            if (sh.CodeBlock == cb && sh.X_axis_length == 6 && sh.Y_axis_length == 1 && sh.YaxisUnits == "Grad KW") return sh
        throw IllegalArgumentException("no duration selector found in codeblock $cb")
    }

    // utils.select_duration_at: returns (one, other)
    private fun selectDuration(soi: Double, x: DoubleArray, line: IntArray): Pair<Int, Int> {
        val n = x.size
        if (soi > x[0]) return Pair(line[0], line[0])
        if (soi < x[n - 1]) return Pair(line[n - 1], line[n - 1])
        for (i in 1 until n)
            if (soi > x[i]) return Pair(line[i - 1], line[i])
        return Pair(line[n - 1], line[n - 1]) // soi equal to the last breakpoint (eoi.py fails there)
    }

    private class Duration {
        var Iq: DoubleArray = DoubleArray(0)            // grid axis 0
        var Rpm: DoubleArray = DoubleArray(0)           // grid axis 1
        var Z: Array<DoubleArray> = emptyArray()        // [iq][rpm]

        /** Map.at(rpm, iq): scipy linear on (IQ, rpm), nearest outside. */
        fun at(rpm: Double, iq: Double): Double = gridNN(Iq, Rpm, Z, iq, rpm)
    }

    private fun durations(file: ByteArray, symbols: SymbolCollection, cb: Int): List<Duration> {
        val maps = ArrayList<SymbolHelper>()
        for (sh in symbols) if (sh.CodeBlock == cb && sh.Varname.contains(DurationExtrapolator.MapName)) maps.add(sh)
        maps.sortWith(Comparator { a, b -> a.Varname.compareTo(b.Varname) }) // string.CompareOrdinal
        val list = ArrayList<Duration>()
        for (sh in maps) {
            val iq = axis(file, sh.X_axis_address)
            val rpm = axis(file, sh.Y_axis_address)
            val d = Duration()
            d.Iq = DoubleArray(iq.size)
            for (i in iq.indices) d.Iq[i] = iq[i] * IqFactor
            d.Rpm = DoubleArray(rpm.size)
            for (j in rpm.indices) d.Rpm[j] = rpm[j].toDouble()
            d.Z = Array(iq.size) { DoubleArray(0) }
            for (i in iq.indices) {
                d.Z[i] = DoubleArray(rpm.size)
                for (j in rpm.indices)
                    d.Z[i][j] = int16(file, sh.Flash_start_address.toInt() + 2 * (i * rpm.size + j)) * DurationFactor
            }
            list.add(d)
        }
        return list
    }

    /** RegularGridInterpolatorNNextrapol for one point on ascending or descending
     *  axes (scipy 1.11 2-D fast path, then nearest where linear is out of bounds). */
    fun gridNN(gx: DoubleArray, gy: DoubleArray, z: Array<DoubleArray>, p0: Double, p1: Double): Double {
        val descX = gx.size > 1 && gx[1] < gx[0]
        val descY = gy.size > 1 && gy[1] < gy[0]
        val ax = ascending(gx, descX)
        val ay = ascending(gy, descY)
        val nx = ax.size
        val ny = ay.size
        val v = { i0: Int, j0: Int ->
            var i = wrap(i0, nx)
            var j = wrap(j0, ny)
            if (descX) i = nx - 1 - i
            if (descY) j = ny - 1 - j
            z[i][j]
        }
        if (p0.isNaN() || p1.isNaN()) return Double.NaN
        var i0 = -1
        var i1 = -1
        var y0 = 0.0
        var y1 = 0.0
        if (nx > 1) { i0 = findInterval(ax, p0); y0 = (p0 - ax[i0]) / (ax[i0 + 1] - ax[i0]) }
        if (ny > 1) { i1 = findInterval(ay, p1); y1 = (p1 - ay[i1]) / (ay[i1 + 1] - ay[i1]) }
        val oob = p0 < ax[0] || p0 > ax[nx - 1] || p1 < ay[0] || p1 > ay[ny - 1]
        var linear: Double
        if (oob) linear = Double.NaN
        else if (ny == 1) linear = if (i0 >= 0) v(i0, 0) * (1.0 - y0) + v(i0 + 1, 0) * y0 else Double.NaN
        else if (nx == 1) linear = if (i1 >= 0) v(0, i1) * (1.0 - y1) + v(0, i1 + 1) * y1 else Double.NaN
        else {
            linear = 0.0
            linear += v(i0, i1) * (1.0 - y0) * (1.0 - y1)
            linear += v(i0, i1 + 1) * (1.0 - y0) * y1
            linear += v(i0 + 1, i1) * y0 * (1.0 - y1)
            linear += v(i0 + 1, i1 + 1) * y0 * y1
        }
        if (!linear.isNaN()) return linear
        return v(if (y0 <= 0.5) i0 else i0 + 1, if (y1 <= 0.5) i1 else i1 + 1)
    }

    private fun ascending(a: DoubleArray, desc: Boolean): DoubleArray {
        val c = a.copyOf()
        if (desc) c.reverse()
        return c
    }

    private fun wrap(i: Int, n: Int): Int = if (i < 0) max(n + i, 0) else min(i, n - 1)

    // The last i <= n-2 with x[i] <= v (0 below the axis, n-2 above it).
    private fun findInterval(x: DoubleArray, v: Double): Int {
        val n = x.size
        if (v < x[0]) return 0
        if (v >= x[n - 1]) return n - 2
        for (i in n - 2 downTo 0) if (x[i] <= v) return i
        return 0
    }

    private fun axis(file: ByteArray, address: Int): IntArray {
        val n = int16(file, address - 2)
        if (n <= 0 || n > 64) throw IllegalArgumentException("bad axis length $n at 0x" + Integer.toHexString(address).uppercase())
        val a = IntArray(n)
        for (i in 0 until n) a[i] = int16(file, address + 2 * i)
        return a
    }

    private fun int16(file: ByteArray, address: Int): Int {
        if (address < 0 || address + 1 >= file.size)
            throw IllegalArgumentException("address 0x" + Integer.toHexString(address).uppercase() + " is outside the file")
        return (file.u8(address) or (file.u8(address + 1) shl 8)).toShort().toInt()
    }

    /** The EOI map as MapViewerEx content: 16-bit cells, high byte first (as
     *  readdatafromfile returns them), value = raw * ViewerFactor + ViewerOffset. */
    const val ViewerFactor = 0.01
    const val ViewerOffset = -100.0

    fun viewerContent(eoi: Array<DoubleArray>): ByteArray {
        val rows = eoi.size
        val cols = eoi[0].size
        val b = ByteArray(rows * cols * 2)
        for (i in 0 until rows)
            for (j in 0 until cols) {
                val raw = Math.rint((eoi[i][j] - ViewerOffset) / ViewerFactor)
                val v = max(0.0, min(32000.0, raw)).toInt() // the viewer reads raw > 32000 as negative
                b[2 * (i * cols + j)] = (v shr 8).toByte()
                b[2 * (i * cols + j) + 1] = (v and 0xFF).toByte()
            }
        return b
    }
}
