package vagsuite.logs

import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale

/** C#: FormatException thrown by the VCDS log reader ("Not a VCDS log...", "The log has no values."). */
class VcdsLogFormatException(message: String) : IllegalArgumentException(message)

/** [LogChannel.rangeStats] result (C# `out min, out max, out avg`). */
data class RangeStats(val min: Double, val max: Double, val avg: Double)

/** One logged value: its samples (time in seconds, value) and how it is drawn. */
class LogChannel {
    var Log: LogFile? = null
    var Name: String = ""
    var Unit: String = ""
    var Spec: String = ""          // VCDS spec range ("2850-3150"), may be empty
    var Group: String = ""         // "A", "B", "C" or ""
    var Time: DoubleArray = DoubleArray(0)
    var Value: DoubleArray = DoubleArray(0)
    var Min: Double = 0.0
    var Max: Double = 0.0

    // display
    var Visible: Boolean = false
    var Pane: Int = 0
    /** ARGB colour (C#: System.Drawing.Color); 0 = not set. */
    var Color: Int = 0

    /** Value at time t (log time, before the log offset), linearly interpolated.
     *  NaN outside the samples. */
    fun valueAt(t: Double): Double {
        val n = Time.size
        if (n == 0 || t < Time[0] || t > Time[n - 1]) return Double.NaN
        val i = indexAtOrBefore(t)
        if (i >= n - 1) return Value[n - 1]
        val t0 = Time[i]
        val t1 = Time[i + 1]
        if (t1 <= t0) return Value[i]
        return Value[i] + (Value[i + 1] - Value[i]) * (t - t0) / (t1 - t0)
    }

    /** Index of the last sample with Time <= t (0 when t is before the first). */
    fun indexAtOrBefore(t: Double): Int {
        var lo = 0
        var hi = Time.size - 1
        if (hi < 0) return -1
        if (t <= Time[0]) return 0
        if (t >= Time[hi]) return hi
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (Time[mid] <= t) lo = mid else hi = mid
        }
        return lo
    }

    /** Min, max and average of the samples between t0 and t1 (log time). Null if none. */
    fun rangeStats(t0: Double, t1: Double): RangeStats? {
        var min = Double.MAX_VALUE
        var max = -Double.MAX_VALUE // C#: double.MinValue
        var avg = 0.0
        var count = 0
        var i = indexAtOrBefore(t0)
        while (i >= 0 && i < Time.size) {
            if (Time[i] < t0) { i++; continue }
            if (Time[i] > t1) break
            val v = Value[i]
            if (v < min) min = v
            if (v > max) max = v
            avg += v
            count++
            i++
        }
        if (count == 0) return null
        avg /= count
        return RangeStats(min, max, avg)
    }
}

class LogMarker {
    var Time: Double = 0.0
    var Text: String = ""
}

/** A log file: its channels and markers. */
class LogFile {
    var Path: String = ""
    var Name: String = ""
    var Header: String = ""      // first line: date, VCDS version
    var Ecu: String = ""         // second line: part number, engine
    var Offset: Double = 0.0     // added to every time when drawn, to line logs up
    val Channels: MutableList<LogChannel> = ArrayList()
    val Markers: MutableList<LogMarker> = ArrayList()

    val StartTime: Double
        get() {
            var t = Double.MAX_VALUE
            for (c in Channels) if (c.Time.isNotEmpty() && c.Time[0] < t) t = c.Time[0]
            return if (t == Double.MAX_VALUE) 0.0 else t
        }

    val EndTime: Double
        get() {
            var t = -Double.MAX_VALUE // C#: double.MinValue
            for (c in Channels) if (c.Time.isNotEmpty() && c.Time[c.Time.size - 1] > t) t = c.Time[c.Time.size - 1]
            return if (t == -Double.MAX_VALUE) 0.0 else t
        }
}

/**
 * Reads VCDS measuring-block logs (.CSV).
 * Layout: line 1 date and version, line 2 ECU, then a header block where the row whose
 * cells say "STAMP" gives the time columns and the units, the row above with "TIME" gives the
 * spec ranges (classic groups) and the row above that the names. Every value column belongs to
 * the nearest time column on its left (one per group, or one per value in Advanced mode).
 *
 * PORT: the C# `Read(path)` opened a file (Windows-1252). Here the text comes from a `String`, a list of lines or an
 * InputStream ([read] decodes it as Windows-1252, honouring a UTF-8 / UTF-16 byte order mark like File.ReadAllLines).
 * `path` / `name` only fill [LogFile.Path] / [LogFile.Name]; `name` defaults to the file name of `path` without extension.
 * FormatException -> [VcdsLogFormatException].
 */
object VcdsLogReader {

    /** Reads a log from raw bytes of a file (Windows-1252 unless a BOM says otherwise). */
    fun read(input: InputStream, path: String = "", name: String? = null): LogFile {
        val bytes = input.readBytes()
        return parse(decode(bytes), path, name)
    }

    fun read(bytes: ByteArray, path: String = "", name: String? = null): LogFile = parse(decode(bytes), path, name)

    /** Parses the complete text of a log file (lines separated by CR, LF or CRLF). */
    fun parse(text: String, path: String = "", name: String? = null): LogFile = parse(splitLines(text.removePrefix("\uFEFF")), path, name)

    /** Parses the lines of a log file (without line terminators). */
    fun parse(lines: List<String>, path: String = "", name: String? = null): LogFile {
        val log = LogFile()
        log.Path = path
        log.Name = name ?: fileNameWithoutExtension(path)
        if (lines.isNotEmpty()) log.Header = lines[0]
        if (lines.size > 1) log.Ecu = lines[1].trim(',', ' ').replace(",,", "  ")

        val sep = detectSeparator(lines)
        val rows = ArrayList<Array<String>>(lines.size)
        for (l in lines) rows.add(split(l, sep))

        // the units row: time columns say "STAMP"
        var unitsRow = -1
        var rr = 0
        while (rr < rows.size && rr < 40) {
            if (trimmed(rows[rr]).indexOf("STAMP") >= 0) { unitsRow = rr; break }
            rr++
        }
        if (unitsRow < 1) throw VcdsLogFormatException("Not a VCDS log: no TIME/STAMP header found.")

        val units = trimmed(rows[unitsRow])
        val timeRow = trimmed(rows[unitsRow - 1])
        val namesRow = if (unitsRow >= 2) trimmed(rows[unitsRow - 2]) else emptyArray()
        val groupRow = if (unitsRow >= 3) trimmed(rows[unitsRow - 3]) else emptyArray()

        // Names are in the row above TIME (classic groups); if that row is empty under the
        // values, the names are in the TIME row itself and there is no spec row.
        var namesAbove = false
        for (c in units.indices)
            if (units[c] != "STAMP" && cell(namesRow, c).isNotEmpty() && cell(timeRow, c) != "TIME") { namesAbove = true; break }

        val markerCol = if (cell(units, 0).equals("Marker", ignoreCase = true)) 0 else -1

        // columns
        val valueCols = ArrayList<Int>()
        val timeColOf = ArrayList<Int>()
        var maxCol = 0
        for (r in rows) if (r.size > maxCol) maxCol = r.size
        var currentTime = -1
        var currentGroup = ""
        for (c in 0 until maxCol) {
            if (c == markerCol) continue
            val g = cell(groupRow, c)
            if (g.startsWith("Group ", ignoreCase = true)) currentGroup = g.substring(6).trimEnd(':').trim()
            if (cell(units, c) == "STAMP") { currentTime = c; continue }
            if (currentTime < 0) continue
            val chName = if (namesAbove) cell(namesRow, c) else cell(timeRow, c)
            if (chName.isEmpty() || chName == "TIME") continue
            val ch = LogChannel()
            ch.Log = log
            ch.Name = chName
            ch.Unit = guessUnit(chName, cell(units, c).trim())
            ch.Spec = if (namesAbove) cell(timeRow, c) else ""
            ch.Group = currentGroup
            ch.Visible = true
            log.Channels.add(ch)
            valueCols.add(c)
            timeColOf.add(currentTime)
        }

        // data
        val ts = Array(valueCols.size) { ArrayList<Double>() }
        val vs = Array(valueCols.size) { ArrayList<Double>() }
        val firstTimeCol = if (timeColOf.size > 0) timeColOf[0] else 1
        for (r in unitsRow + 1 until rows.size) {
            val row = rows[r]
            if (row.size <= 1) continue
            for (i in 0 until valueCols.size) {
                val t = tryNumber(cell(row, timeColOf[i]), sep) ?: continue
                val v = tryNumber(cell(row, valueCols[i]), sep) ?: continue
                ts[i].add(t)
                vs[i].add(v)
            }
            if (markerCol >= 0 && cell(row, markerCol).trim().isNotEmpty()) {
                val t = tryNumber(cell(row, firstTimeCol), sep)
                if (t != null) {
                    val m = LogMarker()
                    m.Time = t
                    m.Text = cell(row, markerCol).trim()
                    log.Markers.add(m)
                }
            }
        }
        for (i in log.Channels.size - 1 downTo 0) {
            val ch = log.Channels[i]
            ch.Time = ts[i].toDoubleArray()
            ch.Value = vs[i].toDoubleArray()
            if (ch.Time.isEmpty()) { log.Channels.removeAt(i); continue }
            ch.Min = Double.MAX_VALUE; ch.Max = -Double.MAX_VALUE // C#: double.MinValue
            for (v in ch.Value) { if (v < ch.Min) ch.Min = v; if (v > ch.Max) ch.Max = v }
        }
        if (log.Channels.size == 0) throw VcdsLogFormatException("The log has no values.")
        addInjectedQuantity(log)
        return log
    }

    /** Group 008 logs the driver's request and the two limiters (torque by rpm,
     *  smoke by MAF); the ECU injects the smallest, so it is added as its own channel. */
    private fun addInjectedQuantity(log: LogFile) {
        var req: LogChannel? = null
        var torque: LogChannel? = null
        var maf: LogChannel? = null
        for (c in log.Channels) {
            val n = c.Name.lowercase(Locale.ROOT)
            if (!n.startsWith("iq")) continue
            if (n.contains("driver")) req = c
            else if (n.contains("rpm") || n.contains("torq")) torque = c
            else if (n.contains("maf")) maf = c
        }
        if (req == null || torque == null || maf == null) return
        val q = LogChannel()
        q.Log = log
        q.Name = "Injected quantity (min 008)"
        q.Unit = req.Unit
        q.Spec = ""
        q.Group = req.Group
        q.Visible = true
        q.Time = req.Time.clone()
        q.Value = DoubleArray(q.Time.size)
        q.Min = Double.MAX_VALUE; q.Max = -Double.MAX_VALUE // C#: double.MinValue
        for (i in q.Time.indices) {
            var v = req.Value[i]
            val t = torque.valueAt(q.Time[i])
            val m = maf.valueAt(q.Time[i])
            if (!t.isNaN()) v = Math.min(v, t)
            if (!m.isNaN()) v = Math.min(v, m)
            q.Value[i] = v
            if (v < q.Min) q.Min = v
            if (v > q.Max) q.Max = v
        }
        log.Channels.add(log.Channels.indexOf(maf) + 1, q)
    }

    /** VCDS leaves the unit of some values empty (the pressures of group 011 are mbar),
     *  so they couldn't share a scale. */
    private fun guessUnit(name: String, unit: String): String {
        if (unit.isNotEmpty()) return unit
        val n = name.lowercase(Locale.ROOT)
        if (n.contains("press")) return "mbar"
        return unit
    }

    private fun detectSeparator(lines: List<String>): Char {
        var commas = 0
        var semis = 0
        var i = 0
        while (i < lines.size && i < 12) {
            for (ch in lines[i]) { if (ch == ',') commas++ else if (ch == ';') semis++ }
            i++
        }
        return if (semis > commas) ';' else ','
    }

    private fun split(line: String, sep: Char): Array<String> {
        // VCDS doesn't quote fields; handle simple quotes anyway
        if (line.indexOf('"') < 0) return line.split(sep).toTypedArray()
        val cells = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        for (ch in line) {
            if (ch == '"') quoted = !quoted
            else if (ch == sep && !quoted) { cells.add(sb.toString()); sb.setLength(0) }
            else sb.append(ch)
        }
        cells.add(sb.toString())
        return cells.toTypedArray()
    }

    private fun trimmed(cells: Array<String>): Array<String> = Array(cells.size) { cells[it].trim() }

    private fun cell(row: Array<String>, c: Int): String = if (c >= 0 && c < row.size) row[c] else ""

    // double.TryParse(s, NumberStyles.Float, CultureInfo.InvariantCulture): optional sign, digits with optional '.',
    // optional exponent, surrounding white space; also "NaN" / "Infinity" (Kotlin's toDouble would also take hex floats,
    // 'f'/'d' suffixes etc., which .NET rejects).
    private val numberRegex = Regex("^[+-]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?$")

    private fun tryNumber(s0: String, sep: Char): Double? {
        var s = s0.trim()
        if (sep == ';') s = s.replace(',', '.')
        if (numberRegex.matches(s)) return s.toDouble()
        when (s.lowercase(Locale.ROOT)) {
            "nan" -> return Double.NaN
            "infinity", "+infinity" -> return Double.POSITIVE_INFINITY
            "-infinity" -> return Double.NEGATIVE_INFINITY
        }
        return null
    }

    private fun fileNameWithoutExtension(path: String): String {
        val slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'))
        val file = path.substring(slash + 1)
        val dot = file.lastIndexOf('.')
        return if (dot >= 0) file.substring(0, dot) else file
    }

    /** What StreamReader.ReadLine does: lines end at CR, LF or CRLF; no empty line after the final terminator. */
    private fun splitLines(text: String): List<String> {
        val lines = ArrayList<String>()
        var start = 0
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (ch == '\r' || ch == '\n') {
                lines.add(text.substring(start, i))
                if (ch == '\r' && i + 1 < n && text[i + 1] == '\n') i++
                start = i + 1
            }
            i++
        }
        if (start < n) lines.add(text.substring(start))
        return lines
    }

    private fun decode(b: ByteArray): String {
        fun u(i: Int) = b[i].toInt() and 0xFF
        if (b.size >= 3 && u(0) == 0xEF && u(1) == 0xBB && u(2) == 0xBF) return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (b.size >= 2 && u(0) == 0xFE && u(1) == 0xFF) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.size >= 2 && u(0) == 0xFF && u(1) == 0xFE) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        return String(b, Charset.forName("windows-1252"))
    }
}
