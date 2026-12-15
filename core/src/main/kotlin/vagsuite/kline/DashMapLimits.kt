// Gauge range and alert limits of the live dashboard, taken from the maps of the open file. Port of DashMapLimits.cs
// (namespace VAGSuite there; lives in vagsuite.kline here with the live logger it serves).
// PORT: the C# read Tools.Instance globals (m_currentfile, m_symbols, codeBlockList, readdatafromfile) and the
// per-file tuning codeblock from the registry (TuningCodeBlock.ForFile). Here the caller passes the symbols, the
// tuning codeblock already chosen, and a function reading bytes of the open file.
package vagsuite.kline

import vagsuite.model.SymbolHelper
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max
import kotlin.math.min

/** Gauge range and alert limits of a dashboard tile taken from the open file's maps (NaN = none). */
class MapLimit {
    var GaugeLo: Double = Double.NaN
    var GaugeHi: Double = Double.NaN

    /** On the value (actual for a pair). */
    var AmberHi: Double = Double.NaN
    var RedHi: Double = Double.NaN

    /** "SVBL Boost limiter 2450 mbar, ..." */
    var Source: String = ""
}

/**
 * Reads, in the tuning codeblock of the file open in the suite, the maps that bound the live values:
 * boost (Boost limit map max = amber, SVBL = red), IQ (Driver wish max), SOI, N75 and injector duration
 * (min / max of their maps), engine speed (last rpm of the Torque limiter axis). Values are raw 16-bit
 * signed words x Correction + Offset, as the map viewer shows them.
 */
object DashMapLimits {
    /** The file name part of [currentFile] ("" when no file is open). */
    fun FileName(currentFile: String?): String {
        if (currentFile == null) return ""
        return currentFile.substringAfterLast('/').substringAfterLast('\\')
    }

    /**
     * Limits per channel key ("g11.3"); empty when no file is open.
     * @param symbols the symbols of the open file (C# Tools.Instance.m_symbols); null = none, nothing is read.
     * @param tuningCodeBlock the codeblock the Tuning buttons use (C# TuningCodeBlock.ForFile(file, codeBlockList)).
     * @param readData bytes of the open file at (address, length), null when unreadable
     *   (C# Tools.Instance.readdatafromfile(currentfile, address, length, currentFileType)).
     */
    fun Read(symbols: Iterable<SymbolHelper>?, tuningCodeBlock: Int, readData: (Int, Int) -> ByteArray?): MutableMap<String, MapLimit> {
        val r = LinkedHashMap<String, MapLimit>()
        if (symbols == null) return r
        val cb = tuningCodeBlock
        val ctx = Ctx(symbols, readData)

        // boost: amber at the boost limiter map's max, red at SVBL (overboost cut-off)
        val boost = MapLimit()
        var svbl = Double.NaN
        var limitMax = Double.NaN
        var targetMax = Double.NaN
        var rg = ctx.Range(cb, "SVBL")
        if (rg != null) { svbl = rg.max; Add(boost, rg.name, rg.max, "mbar") }
        rg = ctx.Range(cb, "Boost limit map")
        if (rg != null) { limitMax = rg.max; Add(boost, rg.name + " max", rg.max, "mbar") }
        rg = ctx.Range(cb, "Boost target map")
        if (rg != null) { targetMax = rg.max; Add(boost, rg.name + " max", rg.max, "mbar") }
        boost.AmberHi = limitMax
        boost.RedHi = svbl
        if (!svbl.isNaN() && !limitMax.isNaN() && limitMax >= svbl) boost.AmberHi = Double.NaN   // limiter at or above the cut-off: red only
        boost.GaugeHi = First(svbl, limitMax, targetMax)   // the gauge's low end stays at the default (900 mbar)
        if (boost.Source.length > 0) r["g11.3"] = boost

        ctx.Gauge(r, "g96.4", cb, "Driver wish", true, "mg/str")
        ctx.Gauge(r, "g4.2", cb, "Start of injection", false, "°")
        ctx.Gauge(r, "g11.4", cb, "N75 duty cycle", false, "%")
        ctx.Gauge(r, "g1.3", cb, "Injector duration", true, "°")

        // engine speed: the end of the torque limiter's rpm axis, its longest one (~20 speeds against 3 pressures).
        // Taken by length, not by label: in its SymbolHelper the axis descriptions don't go with the axis
        // addresses / lengths (X "Engine speed" points at the 3 pressures; the map viewer shows it right), and
        // the rpm axes of the driver wish / smoke limiter end on a 10000 /min filler.
        val ax = ctx.LongestAxisMax(cb, "Torque limiter")
        if (ax != null && ax.max >= 2500 && ax.max <= 8000) {
            val l = MapLimit()
            l.GaugeLo = 0.0
            l.GaugeHi = ax.max
            Add(l, ax.name + " rpm axis end", ax.max, "/min")
            r["g1.1"] = l
        }
        return r
    }

    private fun First(vararg v: Double): Double {
        for (x in v) if (!x.isNaN()) return x
        return Double.NaN
    }

    /** C# v.ToString("0.##", InvariantCulture). */
    private fun Fmt(v: Double): String {
        if (v.isNaN()) return "NaN"
        if (v.isInfinite()) return if (v > 0) "Infinity" else "-Infinity"
        return BigDecimal(java.lang.Double.toString(v)).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private fun Add(l: MapLimit, what: String, v: Double, unit: String) {
        if (l.Source.length > 0) l.Source += ", "
        l.Source += what + " " + Fmt(v) + " " + unit
    }

    /** "Boost limit map [codeblock 3, 4x4]" -> "Boost limit map". */
    private fun Clean(varname: String): String {
        val i = varname.indexOf(" [")
        return (if (i > 0) varname.substring(0, i) else varname).trim()
    }

    /** Signed 16-bit word, high byte first (readdatafromfile already swapped EDC15's bytes). */
    private fun Word(d: ByteArray, i: Int): Int {
        val v = (d[i].toInt() and 0xFF) * 256 + (d[i + 1].toInt() and 0xFF)
        return if (v > 32000) v - 65536 else v   // as the map viewer
    }

    private class Rng(val min: Double, val max: Double, val name: String)
    private class Axis(val max: Double, val name: String)

    private class Ctx(val symbols: Iterable<SymbolHelper>, val readData: (Int, Int) -> ByteArray?) {
        /** Gauge on the min / max of the maps (from 0 when [fromZero]). */
        fun Gauge(r: MutableMap<String, MapLimit>, key: String, cb: Int, prefix: String, fromZero: Boolean, unit: String) {
            val rg = Range(cb, prefix)
            if (rg == null || rg.max <= rg.min) return
            val l = MapLimit()
            l.GaugeLo = if (fromZero) min(0.0, rg.min) else rg.min
            l.GaugeHi = rg.max
            Add(l, rg.name + " min", rg.min, unit)
            Add(l, "max", rg.max, unit)
            r[key] = l
        }

        /** The maps of the codeblock whose name starts with [prefix] (any codeblock when none does). */
        fun Maps(cb: Int, prefix: String): List<SymbolHelper> {
            val inBlock = ArrayList<SymbolHelper>()
            val any = ArrayList<SymbolHelper>()
            for (sh in symbols) {
                if (sh.Length < 2 || sh.Flash_start_address <= 0) continue
                if (!sh.Varname.startsWith(prefix, ignoreCase = true)) continue
                any.add(sh)
                if (sh.CodeBlock == cb) inBlock.add(sh)
            }
            return if (inBlock.size > 0) inBlock else any
        }

        fun Range(cb: Int, prefix: String): Rng? {
            var mn = Double.MAX_VALUE
            var mx = -Double.MAX_VALUE                       // C# double.MinValue
            var name = ""
            for (sh in Maps(cb, prefix)) {
                val d = readData(sh.Flash_start_address.toInt(), sh.Length) ?: continue
                val corr = if (sh.Correction == 0.0) 1.0 else sh.Correction
                var i = 0
                while (i + 1 < d.size) {
                    val v = Word(d, i) * corr + sh.Offset
                    if (v < mn) mn = v
                    if (v > mx) mx = v
                    i += 2
                }
                if (name.length == 0) name = Clean(sh.Varname)
            }
            return if (name.length > 0 && mn <= mx) Rng(mn, mx, name) else null
        }

        /** Largest value of the longer axis of the maps named exactly [mapName]. */
        fun LongestAxisMax(cb: Int, mapName: String): Axis? {
            var mx = -Double.MAX_VALUE                       // C# double.MinValue
            var name = ""
            for (sh in Maps(cb, mapName)) {
                if (!Clean(sh.Varname).equals(mapName, ignoreCase = true)) continue
                val x = sh.X_axis_length >= sh.Y_axis_length
                val addr = if (x) sh.X_axis_address else sh.Y_axis_address
                val len = if (x) sh.X_axis_length else sh.Y_axis_length
                var corr = if (x) sh.X_axis_correction else sh.Y_axis_correction
                val off = if (x) sh.X_axis_offset else sh.Y_axis_offset
                if (addr <= 0 || len < 4) continue
                if (corr == 0.0) corr = 1.0
                val d = readData(addr, len * 2) ?: continue
                var i = 0
                while (i + 1 < d.size) { mx = max(mx, Word(d, i) * corr + off); i += 2 }
                name = Clean(sh.Varname)
            }
            return if (name.length > 0 && mx > -Double.MAX_VALUE) Axis(mx, name) else null
        }
    }
}
