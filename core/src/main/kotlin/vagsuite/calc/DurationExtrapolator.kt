package vagsuite.calc

import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.util.u8
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.truncate

/**
 * Extends the IQ axis of the injector duration maps up to a target IQ (mg/stroke), as
 * eoi.py -x does (extrapolate.py), computing the same values bit for bit.
 *
 * Each map keeps its number of breakpoints: the stock breakpoints are kept from the bottom
 * up, the rest are re-spaced as whole numbers up to the target. Values are the stock column
 * interpolated onto the new breakpoints; above the stock top IQ they continue from the last
 * stock value along a least-squares line through the top FitPoints stock points.
 *
 * Pure logic: the C# companion dialog (frmExtrapolateDurations) is not ported; what it computed from the logic
 * (codeblock list, initial selection, selected blocks, preview text) is available as [initialBlockIndex],
 * [selectedBlocks] and [previewLines] below.
 */
object DurationExtrapolator {
    const val FitPoints = 4
    // Stock breakpoints up to this IQ (idle and part load) are always kept.
    const val KeepBelow = 20.0
    // Duration maps 0 to 4 (in name order) are extrapolated, as with eoi.py -x.
    const val MapCount = 5
    const val MapName = "Injector duration"

    private const val ValueFactor = 0.023437 // raw -> degrees crank
    private const val AxisFactor = 0.01      // raw -> mg/stroke

    /** One block of bytes to write: little-endian int16 values at an address. */
    class Write {
        var Name: String = ""
        var Address: Int = 0
        var Raw: ShortArray = ShortArray(0)
    }

    /** A duration map with its stock and new IQ axis (for display). */
    class MapResult {
        var Name: String = ""
        var StockIq: DoubleArray = DoubleArray(0)
        var NewIq: DoubleArray = DoubleArray(0)
    }

    /** The duration maps eoi.py -x extrapolates in one codeblock: those whose name
     *  contains "Injector duration", sorted by name (ordinal), the first MapCount. */
    fun durationMaps(symbols: SymbolCollection, codeBlock: Int): List<SymbolHelper> {
        val maps = ArrayList<SymbolHelper>()
        for (sh in symbols) {
            if (sh.CodeBlock == codeBlock && sh.Varname.contains(MapName)) maps.add(sh)
        }
        maps.sortWith(Comparator { a, b -> a.Varname.compareTo(b.Varname) }) // string.CompareOrdinal
        while (maps.size > MapCount) maps.removeAt(maps.size - 1)
        return maps
    }

    /** Codeblocks that hold duration maps, in ascending order. */
    fun codeBlocks(symbols: SymbolCollection): List<Int> {
        val blocks = ArrayList<Int>()
        for (sh in symbols) {
            if (sh.Varname.contains(MapName) && !blocks.contains(sh.CodeBlock)) blocks.add(sh.CodeBlock)
        }
        blocks.sort()
        return blocks
    }

    /** Everything to write to extrapolate the duration maps of these codeblocks
     *  up to target. Throws IllegalArgumentException (C#: ArgumentException) when it cannot be done; nothing is written. */
    fun plan(file: ByteArray, symbols: SymbolCollection, codeBlocks: List<Int>, target: Int, results: MutableList<MapResult>?): List<Write> {
        val writes = ArrayList<Write>()
        for (cb in codeBlocks) {
            for (sh in durationMaps(symbols, cb)) {
                val nIq = readInt16(file, sh.X_axis_address - 2)
                val nRpm = readInt16(file, sh.Y_axis_address - 2)
                val iq = DoubleArray(nIq)
                for (i in 0 until nIq) iq[i] = readInt16(file, sh.X_axis_address + 2 * i) * AxisFactor
                // Stored IQ x rpm: one line per IQ breakpoint.
                val lines = Array(nIq) { DoubleArray(nRpm) }
                for (i in 0 until nIq) {
                    for (j in 0 until nRpm)
                        lines[i][j] = readInt16(file, sh.Flash_start_address.toInt() + 2 * (i * nRpm + j)) * ValueFactor
                }
                val extrapolated: ExtrapolatedMap
                try {
                    extrapolated = extrapolateMap(iq, lines, target)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException(sh.Varname + ": " + e.message)
                }
                val newIq = extrapolated.newIq
                val newLines = extrapolated.newLines
                // As eoi.py: the values as they read back once stored, then their raw form.
                val rawAxis = ShortArray(nIq)
                val storedIq = DoubleArray(nIq)
                for (i in 0 until nIq) {
                    storedIq[i] = Math.rint(newIq[i] * 100) * AxisFactor
                    rawAxis[i] = toInt16(Math.rint(storedIq[i] * 100), sh.Varname + " IQ axis")
                }
                val rawLines = ShortArray(nIq * nRpm)
                for (i in 0 until nIq)
                    for (j in 0 until nRpm) {
                        val stored = Math.rint(newLines[i][j] / ValueFactor) * ValueFactor
                        rawLines[i * nRpm + j] = toInt16(Math.rint(stored / ValueFactor), sh.Varname)
                    }
                val axis = Write()
                axis.Name = sh.Varname + " IQ axis"
                axis.Address = sh.X_axis_address
                axis.Raw = rawAxis
                writes.add(axis)
                val map = Write()
                map.Name = sh.Varname
                map.Address = sh.Flash_start_address.toInt()
                map.Raw = rawLines
                writes.add(map)
                if (results != null) {
                    val r = MapResult()
                    r.Name = sh.Varname
                    r.StockIq = iq
                    r.NewIq = storedIq
                    results.add(r)
                }
            }
        }
        if (writes.size == 0) throw IllegalArgumentException("no \"$MapName\" maps found")
        return writes
    }

    /** The IQ axis of a codeblock's SOI maps (one axis shared by all of them). */
    class SoiAxisResult {
        var Name: String = ""
        var Stock: DoubleArray = DoubleArray(0)
        var New: DoubleArray? = null     // null when left as is
        var Skipped: String? = null      // why it is left as is
        var Maps: Int = 0                // SOI maps resampled onto the new axis
    }

    /** Extends the IQ axis of the SOI maps up to the target with the same rule as the
     *  duration maps (IqAxis: stock ... 45 50 60 70 gives ... 40 50 60 70 80 for 80 mg), and
     *  resamples every SOI map on that axis: each rpm row is interpolated onto the new
     *  breakpoints, so kept breakpoints keep their values, and above the stock top IQ the last
     *  stock column is repeated (what the ECU already used there). An axis is left as is when
     *  it already reaches the target. */
    fun planSoiAxes(file: ByteArray, symbols: SymbolCollection, codeBlocks: List<Int>, target: Int, results: MutableList<SoiAxisResult>?): List<Write> {
        val writes = ArrayList<Write>()
        for (cb in codeBlocks) {
            // SOI maps of the codeblock by IQ axis address
            val addresses = ArrayList<Int>()
            val mapsByAxis = ArrayList<MutableList<SymbolHelper>>()
            for (sh in symbols) {
                if (sh.CodeBlock != cb || !sh.Varname.startsWith(EoiCalculator.SoiName)) continue
                var k = addresses.indexOf(sh.Y_axis_address)
                if (k < 0) { addresses.add(sh.Y_axis_address); mapsByAxis.add(ArrayList()); k = addresses.size - 1 }
                mapsByAxis[k].add(sh)
            }
            for (a in addresses.indices) {
                val address = addresses[a]
                val maps = mapsByAxis[a]
                val first = maps[0].Varname
                val bracket = first.lastIndexOf('[')
                val r = SoiAxisResult()
                r.Name = "SOI IQ axis " + (if (bracket >= 0) first.substring(bracket) else "[codeblock $cb]") +
                    (if (addresses.size > 1) " 0x" + Integer.toHexString(address).uppercase() else "")
                val n = readInt16(file, address - 2)
                if (n < 2 || n > 64) throw IllegalArgumentException(r.Name + ": bad length " + n)
                val stock = DoubleArray(n)
                for (i in 0 until n) stock[i] = readInt16(file, address + 2 * i) * AxisFactor
                r.Stock = stock
                if (results != null) results.add(r)
                if (stock[n - 1] >= target) {
                    r.Skipped = if (stock[n - 1] == target.toDouble()) "already ends at $target mg" else "left as is: it already reaches " + pyG(stock[n - 1]) + " mg"
                    continue
                }
                val newIq: DoubleArray
                try { newIq = iqAxis(stock, target) }
                catch (e: IllegalArgumentException) { r.Skipped = "left as is: " + e.message; continue }

                val rawAxis = ShortArray(n)
                val storedIq = DoubleArray(n)
                for (i in 0 until n) {
                    rawAxis[i] = toInt16(Math.rint(newIq[i] * 100), r.Name)
                    storedIq[i] = rawAxis[i] * AxisFactor
                }
                val axis = Write()
                axis.Name = r.Name
                axis.Address = address
                axis.Raw = rawAxis
                writes.add(axis)

                // values are stored rpm x IQ, one row of n per rpm breakpoint
                for (sh in maps) {
                    val nRpm = readInt16(file, sh.X_axis_address - 2)
                    if (nRpm <= 0 || nRpm > 64) throw IllegalArgumentException(sh.Varname + ": bad rpm axis length " + nRpm)
                    val rawMap = ShortArray(nRpm * n)
                    val row = DoubleArray(n)
                    for (i in 0 until nRpm) {
                        for (j in 0 until n) row[j] = readInt16(file, sh.Flash_start_address.toInt() + 2 * (i * n + j)).toDouble()
                        for (j in 0 until n)
                            rawMap[i * n + j] = toInt16(roundAwayFromZero(npInterp(storedIq[j], stock, row)), sh.Varname)
                    }
                    val w = Write()
                    w.Name = sh.Varname
                    w.Address = sh.Flash_start_address.toInt()
                    w.Raw = rawMap
                    writes.add(w)
                }
                r.New = storedIq
                r.Maps = maps.size
            }
        }
        return writes
    }

    /** Math.Round(x, MidpointRounding.AwayFromZero) as in .NET Core 3+: ModF, then +sign when |fraction| >= 0.5. */
    private fun roundAwayFromZero(x: Double): Double {
        if (x.isNaN() || x.isInfinite()) return x
        var value = truncate(x)
        val fraction = x - value
        if (Math.abs(fraction) >= 0.5) value += Math.signum(fraction)
        return value
    }

    /** The bytes of a write as the suite's savedatatobinary takes them (high byte
     *  first; it swaps them to the file's little-endian order). */
    fun suiteBytes(w: Write): ByteArray {
        val b = ByteArray(w.Raw.size * 2)
        for (i in w.Raw.indices) {
            val v = w.Raw[i].toInt() and 0xFFFF
            b[2 * i] = (v shr 8).toByte()
            b[2 * i + 1] = (v and 0xFF).toByte()
        }
        return b
    }

    /** Apply writes to an in-memory file image (little-endian). */
    fun applyTo(file: ByteArray, writes: Iterable<Write>) {
        for (w in writes)
            for (i in w.Raw.indices) {
                val v = w.Raw[i].toInt() and 0xFFFF
                file[w.Address + 2 * i] = (v and 0xFF).toByte()
                file[w.Address + 2 * i + 1] = (v shr 8).toByte()
            }
    }

    private fun readInt16(file: ByteArray, address: Int): Int {
        if (address < 0 || address + 1 >= file.size)
            throw IllegalArgumentException("address 0x" + Integer.toHexString(address).uppercase() + " is outside the file")
        return (file.u8(address) or (file.u8(address + 1) shl 8)).toShort().toInt()
    }

    private fun toInt16(raw: Double, what: String): Short {
        if (raw < Short.MIN_VALUE || raw > Short.MAX_VALUE)
            throw IllegalArgumentException(what + ": value " + dotnetDouble(raw) + " does not fit in a 16-bit cell")
        return raw.toInt().toShort() // (short)raw truncates toward zero
    }

    /** double.ToString() for the (integral, rounded) values in the error message above. */
    private fun dotnetDouble(v: Double): String =
        if (v == truncate(v) && Math.abs(v) < 1e15) String.format(java.util.Locale.ROOT, "%.0f", v) else v.toString()

    // Python's x % m for positive values.
    private fun isMultiple(x: Double, m: Double): Boolean = x % m == 0.0

    /** New IQ breakpoints, as many as stock, ending at target (a whole number above
     *  the stock maximum). See extrapolate.iq_axis. */
    fun iqAxis(stock: DoubleArray, target: Int): DoubleArray {
        val n = stock.size
        if (target <= stock[n - 1])
            throw IllegalArgumentException("the target IQ $target must be above the map's stock maximum " + pyG(stock[n - 1]))
        var below = 0
        for (i in 0 until n - 1) if (stock[i] <= KeepBelow) below++
        val floor = max(1, below)

        var found = false
        var bestTier = 0
        var bestKeep = 0
        var bestMaxGap = 0.0
        var bestPoints: DoubleArray? = null
        val tiers = ArrayList<Int>()
        val maxGaps = ArrayList<Double>()
        val keeps = ArrayList<Int>()
        val pointsList = ArrayList<DoubleArray>()
        for (keep in floor until n) {
            val last = stock[keep - 1]
            if (last != truncate(last)) continue
            val count = n - keep
            val step = (target - last) / count
            val points = DoubleArray(count)
            val tier: Int
            if (step == truncate(step)) {
                for (i in 1..count) points[i - 1] = last + step * i
                tier = if (isMultiple(step, 5.0)) 0 else 1
            } else {
                for (i in 1..count) points[i - 1] = Math.rint(last + (target - last) * i / count)
                tier = 2
            }
            var minGap = Double.MAX_VALUE
            var maxGap = -Double.MAX_VALUE // C#: double.MinValue
            var prev = last
            for (p in points) {
                val g = p - prev
                if (g < minGap) minGap = g
                if (g > maxGap) maxGap = g
                prev = p
            }
            val prevGap = if (keep >= 2) last - stock[keep - 2] else 0.0
            if (minGap < prevGap || minGap <= 0) continue
            tiers.add(tier)
            maxGaps.add(maxGap)
            keeps.add(keep)
            pointsList.add(points)
        }
        if (tiers.size == 0)
            throw IllegalArgumentException("cannot spread $n whole-number breakpoints up to $target")
        var finest = Double.MAX_VALUE
        for (g in maxGaps) if (g < finest) finest = g
        for (c in 0 until tiers.size) {
            val tier = if (maxGaps[c] <= 1.5 * finest) tiers[c] else 3
            // Key (tier, max gap, -keep), smallest first.
            if (!found || tier < bestTier || (tier == bestTier && (maxGaps[c] < bestMaxGap || (maxGaps[c] == bestMaxGap && keeps[c] > bestKeep)))) {
                found = true
                bestTier = tier
                bestMaxGap = maxGaps[c]
                bestKeep = keeps[c]
                bestPoints = pointsList[c]
            }
        }
        val axis = DoubleArray(n)
        System.arraycopy(stock, 0, axis, 0, bestKeep)
        System.arraycopy(bestPoints!!, 0, axis, bestKeep, bestPoints.size)
        return axis
    }

    /** Least-squares slope through the top FitPoints points, plain sums in a fixed
     *  order (as extrapolate.fit_slope). */
    fun fitSlope(iq: DoubleArray, values: DoubleArray): Double {
        val n = min(FitPoints, iq.size)
        val off = iq.size - n
        var sx = 0.0
        var sy = 0.0
        for (i in 0 until n) { sx += iq[off + i]; sy += values[off + i] }
        val mx = sx / n
        val my = sy / n
        var sxy = 0.0
        var sxx = 0.0
        for (i in 0 until n) {
            val dx = iq[off + i] - mx
            sxy += dx * (values[off + i] - my)
            sxx += dx * dx
        }
        return sxy / sxx
    }

    /** np.interp(x, xp, fp) for one x, xp ascending (numpy 1.26 arr_interp). */
    fun npInterp(x: Double, xp: DoubleArray, fp: DoubleArray): Double {
        val n = xp.size
        if (n == 1) return fp[0]
        if (x.isNaN()) return x
        if (x < xp[0]) return fp[0]
        if (x > xp[n - 1]) return fp[n - 1]
        var j = 0
        for (k in n - 1 downTo 0) if (xp[k] <= x) { j = k; break }
        if (j == n - 1 || xp[j] == x) return fp[j]
        val slope = (fp[j + 1] - fp[j]) / (xp[j + 1] - xp[j])
        var r = slope * (x - xp[j]) + fp[j]
        if (r.isNaN()) {
            r = slope * (x - xp[j + 1]) + fp[j + 1]
            if (r.isNaN() && fp[j] == fp[j + 1]) r = fp[j]
        }
        return r
    }

    /** One rpm column of durations on the new IQ axis. */
    fun resampleColumn(stockIq: DoubleArray, column: DoubleArray, newIq: DoubleArray): DoubleArray {
        val top = stockIq[stockIq.size - 1]
        val slope = fitSlope(stockIq, column)
        val result = DoubleArray(newIq.size)
        for (i in newIq.indices) {
            val q = newIq[i]
            result[i] = if (q <= top) npInterp(q, stockIq, column) else column[column.size - 1] + slope * (q - top)
        }
        return result
    }

    /** C# `out double[] newIq, out double[][] newLines`. */
    class ExtrapolatedMap(val newIq: DoubleArray, val newLines: Array<DoubleArray>)

    /** New IQ axis and lines (stored IQ x rpm) reaching target. */
    fun extrapolateMap(stockIq: DoubleArray, lines: Array<DoubleArray>, target: Int): ExtrapolatedMap {
        val newIq = iqAxis(stockIq, target)
        val nRpm = lines[0].size
        val newLines = Array(newIq.size) { DoubleArray(nRpm) }
        for (j in 0 until nRpm) {
            val column = DoubleArray(stockIq.size)
            for (i in stockIq.indices) column[i] = lines[i][j]
            val resampled = resampleColumn(stockIq, column, newIq)
            for (i in newIq.indices) newLines[i][j] = resampled[i]
        }
        return ExtrapolatedMap(newIq, newLines)
    }

    /** Python's {:g} for the axis values shown (they have at most 2 decimals): C# `v.ToString("0.######", Invariant)`. */
    fun pyG(v: Double): String {
        if (v.isNaN()) return "NaN"
        if (v.isInfinite()) return if (v > 0) "Infinity" else "-Infinity"
        // .NET formats a double with custom format strings from its 15 significant digit representation,
        // rounds half away from zero at the last requested decimal and drops trailing zeros.
        val neg = v < 0 || (v == 0.0 && 1.0 / v < 0)
        var d = BigDecimal(Math.abs(v))
        if (d.signum() != 0) d = d.round(java.math.MathContext(15, RoundingMode.HALF_UP))
        d = d.setScale(6, RoundingMode.HALF_UP)
        var s = d.toPlainString()
        if (s.contains('.')) s = s.trimEnd('0').trimEnd('.')
        return if (neg) "-$s" else s
    }

    fun axisText(axis: DoubleArray): String = axis.joinToString(" ") { pyG(it) }

    // ---------------------------------------------------------------------------------------------------------------
    // What the C# dialog frmExtrapolateDurations derived from the logic (UI-free).
    // ---------------------------------------------------------------------------------------------------------------

    /** Index into the "All codeblocks" + [blocks] combo box (0 = all codeblocks) the dialog selects first:
     *  the selected (tuning) codeblock, else codeblock 2 (manual), else all codeblocks (0). */
    fun initialBlockIndex(blocks: List<Int>, selectedBlock: Int): Int {
        var first = blocks.indexOf(selectedBlock)
        if (first < 0) first = blocks.indexOf(2)
        return first + 1
    }

    /** The codeblocks the dialog's combo box selection stands for (0 = all of [blocks]). */
    fun selectedBlocks(blocks: List<Int>, comboIndex: Int): List<Int> {
        if (comboIndex <= 0) return ArrayList(blocks)
        return arrayListOf(blocks[comboIndex - 1])
    }

    /** The dialog's preview text, one entry per line. */
    fun previewLines(results: List<MapResult>, soiResults: List<SoiAxisResult>): List<String> {
        val lines = ArrayList<String>()
        for (r in results) {
            lines.add(r.Name)
            lines.add("  stock IQ: " + axisText(r.StockIq))
            lines.add("  new IQ:   " + axisText(r.NewIq))
        }
        for (r in soiResults) {
            lines.add(r.Name)
            lines.add("  stock IQ: " + axisText(r.Stock))
            val nw = r.New
            lines.add(if (nw != null) "  new IQ:   " + axisText(nw) + "   (" + r.Maps + " SOI maps resampled)" else "  " + r.Skipped)
        }
        return lines
    }

    /** The dialog's `Plan`: duration maps plus (when [includeSoi]) the SOI axes; [soiResults] receives the SOI axis results. */
    fun planWithSoi(file: ByteArray, symbols: SymbolCollection, codeBlocks: List<Int>, target: Int, includeSoi: Boolean,
                    results: MutableList<MapResult>?, soiResults: MutableList<SoiAxisResult>): List<Write> {
        val writes = ArrayList(plan(file, symbols, codeBlocks, target, results))
        soiResults.clear()
        if (includeSoi) writes.addAll(planSoiAxes(file, symbols, codeBlocks, target, soiResults))
        return writes
    }
}
