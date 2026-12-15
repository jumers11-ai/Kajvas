// Writes live measuring blocks in the VCDS log format (.CSV), so the suite's log viewer opens them.
// Port of LiveLogWriter.cs. PORT: writes to a java.io.Writer / OutputStream supplied by the caller instead of a file path.
package vagsuite.kline

import java.io.BufferedWriter
import java.io.Closeable
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * VCDS layout: a date line, an ECU line, an empty line, then four header rows (group, names,
 * TIME + spec, Marker + STAMP + units) and one row per read. Each group has its own TIME
 * column followed by its values; a row only fills the group that was read.
 *
 * [Path] is only a label (what the file would be called); the CSV goes to [writer], which this object owns
 * and closes in [Dispose]. Lines end with CRLF as StreamWriter.WriteLine did on Windows.
 *
 * @param groups Groups in column order, each once.
 * @param fields A first read of every group: gives the value count and units.
 * @param started Date and time in the first line: when the log started.
 */
class LiveLogWriter(
    val Path: String,
    private val w: Writer,
    ecu: String,
    groups: List<Int>,
    fields: Map<Int, List<MeasuredValue>>,
    started: LocalDateTime = LocalDateTime.now()
) : Closeable {

    /** The CSV goes to [output] as Windows-1252 text (the C# StreamWriter encoding). */
    constructor(
        path: String,
        output: OutputStream,
        ecu: String,
        groups: List<Int>,
        fields: Map<Int, List<MeasuredValue>>,
        started: LocalDateTime = LocalDateTime.now()
    ) : this(path, BufferedWriter(OutputStreamWriter(output, KLineNum.Cp1252)), ecu, groups, fields, started)

    private val timeCol = HashMap<Int, Int>()
    private val fieldCount = HashMap<Int, Int>()
    private val columns: Int
    private val firstTimeCol: Int

    var Rows: Int = 0

    private fun WriteLine(s: String) {
        w.write(s)
        w.write(NewLine)
    }

    init {
        var col = 1                                     // column 0 is Marker
        for (g in groups) {
            timeCol[g] = col
            fieldCount[g] = fields[g]!!.size
            col += 1 + fields[g]!!.size
        }
        columns = col
        firstTimeCol = timeCol[groups[0]]!!

        WriteLine(started.format(DateTimeFormatter.ofPattern("EEEE,dd,MMMM,yyyy,HH:mm:ss", Locale.US))
            + ",VAGEDCSuite+ live logger (KW1281)")
        WriteLine(Clean(ecu) + ",")
        WriteLine("")

        val groupRow = Row()
        val names = Row()
        val timeRow = Row()
        val units = Row()
        units[0] = "Marker"
        for (g in groups) {
            val c = timeCol[g]!!
            groupRow[c] = "Group " + String.format(Locale.ROOT, "%03d", g) + ":"
            groupRow[c + 1] = "'" + String.format(Locale.ROOT, "%03d", g)
            timeRow[c] = "TIME"
            units[c] = "STAMP"
            val f = fields[g]!!
            for (i in 0 until f.size) {
                val nm = f[i].Name
                names[c + 1 + i] = if (nm != null) Clean(nm) else FieldName(g, i)
                units[c + 1 + i] = if (f[i].Known) " " + Clean(f[i].Unit) else ""
            }
        }
        for (r in arrayOf(groupRow, names, timeRow, units)) WriteLine(r.joinToString(","))
    }

    private fun Row(): Array<String> = Array(columns) { "" }

    fun HasGroup(g: Int): Boolean = timeCol.containsKey(g)

    /** [seconds]: time of the read since the start of the log. */
    fun Write(group: Int, seconds: Double, values: List<MeasuredValue>, marker: String?) {
        val c = timeCol[group] ?: return
        val r = Row()
        r[c] = String.format(Locale.ROOT, "%.2f", seconds)
        if (!marker.isNullOrEmpty()) {
            r[0] = Clean(marker)
            // the log viewer takes a marker's time from the first TIME column, as in VCDS logs
            r[firstTimeCol] = r[c]
        }
        val n = minOf(values.size, fieldCount[group]!!)
        for (i in 0 until n) {
            val v = values[i]
            r[c + 1 + i] = if (v.Known) KLineNum.Round3Str(v.Value) else ""
        }
        WriteLine(r.joinToString(","))
        Rows++
    }

    fun Dispose() {
        try { w.close() } catch (e: Exception) { }
    }

    override fun close() { Dispose() }

    companion object {
        private const val NewLine = "\r\n"

        /** The channel name used in the log and the logger window: "001.1" = group 1, value 1. */
        fun FieldName(group: Int, index: Int): String {
            return String.format(Locale.ROOT, "%03d", group) + "." + (index + 1)
        }

        private fun Clean(s: String?): String {
            val sb = StringBuilder()
            for (ch in s ?: "") sb.append(if (ch.code < 0x20 || ch == ',' || ch == '"') ' ' else ch)
            return sb.toString().trim()
        }
    }
}
