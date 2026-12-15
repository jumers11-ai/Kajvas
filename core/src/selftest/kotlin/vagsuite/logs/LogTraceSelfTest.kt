package vagsuite.logs

import vagsuite.map.LogTrace
import vagsuite.map.MapTable
import vagsuite.map.MapTrace
import vagsuite.model.SymbolHelper
import vagsuite.model.SymbolCollection

private var checks = 0

private fun check(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> eq(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — expected <$expected> but was <$actual>")
}

/**
 * A 4 x 4 map whose X axis is engine speed 1000..4000 and whose Y axis is injected quantity 10..40, so a log of
 * those two channels can be placed on it. Cells hold the row index, which makes a traced cell easy to identify.
 */
private fun buildMap(): MapTable {
    val image = ByteArray(0x80000) { 0 }
    val mapAt = 0x1000
    val speedAt = 0x2000
    val quantityAt = 0x2100

    // MapTable reads each 16-bit word the way the ECU stores it and swaps the pair back, so a word is written
    // low byte first here.
    fun word(at: Int, v: Int) {
        image[at] = (v and 0xFF).toByte()
        image[at + 1] = ((v shr 8) and 0xFF).toByte()
    }

    for (r in 0 until 4) for (c in 0 until 4) word(mapAt + (r * 4 + c) * 2, r * 10 + c)
    for (i in 0 until 4) {
        word(speedAt + i * 2, 1000 + i * 1000)
        word(quantityAt + i * 2, 10 + i * 10)
    }

    // The viewer's X axis takes its VALUES from Y_axis_address and its NAME from X_axis_descr — the quirk of the
    // Windows viewer that MapTable reproduces (see its KDoc). So the engine speed, which is to run along the
    // columns, is stored at Y_axis_address.
    val sh = SymbolHelper().apply {
        Varname = "TRACETEST"
        Flash_start_address = mapAt.toLong()
        Length = 32
        Is3D = true
        X_axis_length = 4
        Y_axis_length = 4
        Y_axis_address = speedAt
        X_axis_address = quantityAt
        X_axis_descr = "Engine speed"
        XaxisUnits = "/min"
        Y_axis_descr = "Injected quantity"
        YaxisUnits = "mg/str"
        Correction = 1.0
    }
    return MapTable(image, sh, SymbolCollection().apply { add(sh) })
}

/**
 * A VCDS-style CSV of the two channels, walking the map diagonally.
 *
 * The row order is the one the reader anchors on: it finds the row whose cells say STAMP (the units), reads the
 * spec ranges from the row above it (the one with TIME) and the channel names from the row above that, with the
 * group line above those again.
 */
private fun buildCsv(): String = buildString {
    append("Tuesday,15,December,2026,19:00:00,,VCDS-Lite Version: 1.2\n")   // date and version
    append("Address 01: Engine,Labels: 038-906-019-ASZ.lbl,,\n")            // the ECU
    append(",,Group A: 'Engine speed / Injected quantity',\n")              // groups
    append(",,Engine speed,Injected quantity\n")                            // names
    append(",TIME,,\n")                                                     // spec ranges
    append("Marker,STAMP,/min,mg/str\n")                                    // units
    // four samples on the diagonal: (1000,10) (2000,20) (3000,30) (4000,40)
    for (i in 0 until 4) {
        append(",%.2f,%d,%d\n".format(java.util.Locale.ROOT, i.toDouble(), 1000 + i * 1000, 10 + i * 10))
    }
}

fun main() {
    val table = buildMap()
    check(table.rows == 4 && table.columns == 4, "the test map is 4 x 4")
    eq(table.xAxisValues().toList(), listOf(1000.0, 2000.0, 3000.0, 4000.0), "engine speed runs along the columns")
    eq(table.yAxisValues().toList(), listOf(10.0, 20.0, 30.0, 40.0), "injected quantity runs down the rows")

    val log = VcdsLogReader.parse(buildCsv(), "trace-test.csv")
    check(log.Channels.size >= 2, "the log has both channels, got ${log.Channels.map { it.Name }}")
    val speed = log.Channels.first { it.Name == "Engine speed" }
    eq(speed.Unit, "/min", "the unit comes from the STAMP row")
    eq(speed.Value.size, 4, "four samples were parsed")
    eq(speed.Value[3], 4000.0, "the last engine-speed sample")

    // the adapter must hand the log's own arrays over unchanged
    val asTrace = log.asTraceLog()
    eq(asTrace.channels.size, log.Channels.size, "every channel is adapted")
    val tc = asTrace.channels.first { it.name == speed.Name }
    eq(tc.unit, speed.Unit, "the unit survives the adapter")
    eq(tc.valueAt(3.0), speed.valueAt(3.0), "valueAt agrees with the log")
    eq(tc.indexAtOrBefore(2.5), speed.indexAtOrBefore(2.5), "indexAtOrBefore agrees with the log")

    // publish it the way the log viewer does, then place it on the map the way the editor does
    LogTrace.publish(listOf(asTrace), 3.0, 0.0, 3.0)
    LogTrace.enabled = true
    val trace = MapTrace(table)
    check(trace.isAvailable, "the map can be traced")

    val frames = trace.traceAll()
    eq(frames.size, 1, "one frame for one log")
    val f = frames[0]
    check(f.xChannel != null, "a channel was matched to the X axis")
    check(f.yChannel != null, "a channel was matched to the Y axis")
    eq(f.xChannel!!.name, speed.Name, "the X axis took the engine-speed channel")

    // the path must cover the diagonal and nothing else
    val cells = f.path.map { it.nearestRow to it.nearestCol }.toSet()
    eq(cells.size, 4, "the diagonal visits four cells, got $cells")
    // Row 0 is the first axis row or the last, depending on the map's orientation, so accept either diagonal.
    val straight = (0 until 4).all { cells.contains(it to it) }
    val flipped = (0 until 4).all { cells.contains((3 - it) to it) }
    check(straight || flipped, "the path runs along a diagonal, got $cells")

    // the cursor sits at the last sample
    check(f.cursor != null, "the cursor is placed")
    eq(f.cursor!!.xValue, 4000.0, "the cursor is at the last engine speed")
    eq(f.cursor!!.yValue, 40.0, "the cursor is at the last injected quantity")

    // a cursor outside the log's time must not throw
    LogTrace.publish(listOf(asTrace), Double.NaN, 0.0, 3.0)
    val noCursor = trace.traceAll()[0]
    check(noCursor.cursor == null, "NaN means no cursor")
    check(noCursor.path.isNotEmpty(), "the path is drawn without a cursor")

    // closing the log clears what the maps draw
    LogTrace.publish(emptyList(), Double.NaN, 0.0, 0.0)
    eq(trace.traceAll().size, 0, "an empty publish removes the path")

    println("LogTraceSelfTest OK ($checks checks)")
}
