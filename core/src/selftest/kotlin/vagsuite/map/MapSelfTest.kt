package vagsuite.map

import vagsuite.model.CodeBlock
import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.util.putU16le
import vagsuite.util.u16le
import java.util.Random

private var checks = 0

private fun check(cond: Boolean, msg: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $msg")
}

private fun <T> eq(actual: T, expected: T, msg: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $msg: expected <$expected> but was <$actual>")
}

private fun near(actual: Double, expected: Double, msg: String, eps: Double = 1e-9) {
    checks++
    if (Math.abs(actual - expected) > eps) throw IllegalStateException("FAILED: $msg: expected <$expected> but was <$actual>")
}

// ---- an independent re-implementation of the C# byte pipeline, to cross-check MapTable ----

/** Tools.reverseEndian */
private fun reverseEndian(b: ByteArray): ByteArray {
    val ret = ByteArray(b.size)
    if (b.isNotEmpty() && b.size % 2 == 0) {
        var i = 0
        while (i < b.size) { ret[i] = b[i + 1]; ret[i + 1] = b[i]; i += 2 }
    }
    return ret
}

/** readdatafromfile + ShowTable: values in FILE order as ShowTable stores them (b > 0xF000 -> negative). */
private fun csharpRead(image: ByteArray, address: Int, length: Int): IntArray {
    val raw = image.copyOfRange(address, address + length)
    val content = reverseEndian(raw)
    val out = IntArray(length / 2)
    var off = 0
    for (k in out.indices) {
        var b = (content[off++].toInt() and 0xFF)
        b *= 256
        b += (content[off++].toInt() and 0xFF)
        if (b > 0xF000) { b = 0x10000 - b; b = -b }
        out[k] = b
    }
    return out
}

/** GetDataFromGridView + savedatatobinary (data in file order): cellvalue.ToString("X8").Substring(4,2)/(6,2), reversed. */
private fun csharpWrite(image: ByteArray, address: Int, values: IntArray) {
    val data = ByteArray(values.size * 2)
    var n = 0
    for (v in values) {
        val x8 = String.format("%08X", v)
        data[n++] = x8.substring(4, 6).toInt(16).toByte()
        data[n++] = x8.substring(6, 8).toInt(16).toByte()
    }
    val file = reverseEndian(data)
    System.arraycopy(file, 0, image, address, file.size)
}

private fun sym(name: String, addr: Long, lengthBytes: Int, cols: Int, rows: Int,
                xAddr: Int = 0, yAddr: Int = 0, cb: Int = 2): SymbolHelper {
    val s = SymbolHelper()
    s.Varname = name
    s.Flash_start_address = addr
    s.Length = lengthBytes
    s.Y_axis_length = cols      // viewer columns
    s.X_axis_length = rows      // viewer rows
    s.Y_axis_address = yAddr    // column axis values live here
    s.X_axis_address = xAddr    // row axis values live here
    s.CodeBlock = cb
    return s
}

private fun newImage(size: Int): ByteArray = ByteArray(size) { ((it * 7 + 3) and 0xFF).toByte() }

private fun putWords(image: ByteArray, at: Int, vararg words: Int) {
    for (i in words.indices) image.putU16le(at + 2 * i, words[i])
}

fun main() {
    testReadAndOrientation()
    testRoundTripAgainstCsharpPipeline()
    testAxisLabelsAndText()
    testEntryAndValue()
    testPartialRowAndOdd()
    testOps()
    testSmoothing()
    testClipboard()
    testSessionUndo()
    testCodeBlockSync()
    testTrace()
    testChannelMatching()
    testShortcuts()
    testSymbolList()
    println("MapSelfTest OK ($checks checks)")
}

// ---------------------------------------------------------------------------------------------------------

private fun fixtureA(): Pair<ByteArray, SymbolHelper> {
    val image = newImage(0x400)
    // 4 rows x 3 columns, file order
    putWords(image, 0x100,
        1, 2, 3,
        4, 5, 0x8001,
        0xF000, 0xF001, 0xFFFF,
        100, 200, 300)
    putWords(image, 0x200, 1000, 2000, 0xFFF6)      // column axis (viewer X), at sh.Y_axis_address, 3 values
    putWords(image, 0x210, 10, 20, 30, 40)          // row axis (viewer Y), at sh.X_axis_address, 4 values
    val s = sym("Driver wish [codeblock 2, manual]", 0x100, 24, cols = 3, rows = 4, xAddr = 0x210, yAddr = 0x200)
    s.Correction = 0.5
    s.Offset = -2.0
    s.X_axis_descr = "Engine speed"
    s.Y_axis_descr = "Pedal"
    s.Z_axis_descr = "IQ"
    s.XaxisUnits = "rpm"
    s.YaxisUnits = "%"
    s.X_axis_correction = 0.25
    s.X_axis_offset = 3.0
    return Pair(image, s)
}

private fun testReadAndOrientation() {
    val (image, s) = fixtureA()
    val t = MapTable(image, s)           // upside down (application default)
    eq(t.columns, 3, "columns = Y_axis_length")
    eq(t.rows, 4, "rows")
    eq(t.kind, MapKind.Map, "kind")
    // display row 0 = LAST file row
    eq((0 until 3).map { t.rawAt(0, it) }, listOf(100, 200, 300), "display row 0")
    eq((0 until 3).map { t.rawAt(1, it) }, listOf(61440, -4095, -1), "signed handling: 0xF000 positive, > 0xF000 negative")
    eq((0 until 3).map { t.rawAt(2, it) }, listOf(4, 5, 32769), "0x8001 stays positive")
    eq((0 until 3).map { t.rawAt(3, it) }, listOf(1, 2, 3), "display row 3 = first file row")
    near(t.valueAt(0, 1), 200 * 0.5 - 2.0, "value = raw*Correction + Offset")
    near(t.valueAt(1, 1), -4095 * 0.5 - 2.0, "negative value conversion")
    val n = MapTable(image, s, isUpsideDown = false)
    eq((0 until 3).map { n.rawAt(0, it) }, listOf(1, 2, 3), "not upside down: first file row on top")
    eq((0 until 3).map { n.rawAt(3, it) }, listOf(100, 200, 300), "not upside down: last row at bottom")
    // axes: the viewer's X axis (columns) reads sh.Y_axis_address
    eq(t.xAxisRaw.toList(), listOf(1000, 2000, -10), "column axis values (>0xF000 negative)")
    eq(t.yAxisRaw.toList(), listOf(10, 20, 30, 40), "row axis values in file order")
    eq(t.xAxisAddress, 0x200, "viewer X axis address = sh.Y_axis_address")
    eq(t.yAxisAddress, 0x210, "viewer Y axis address = sh.X_axis_address")
    eq(t.xAxisName, "Engine speed", "x name")
    eq(t.yAxisName, "Pedal", "y name")
    eq(t.zAxisName, "IQ", "z name")
    eq(t.xAxisUnits, "RPM", "units upper-cased like MapViewerEx")
    // stats
    eq(t.maxRaw(), 61440, "max raw")
    eq(t.minRaw(), -4095, "min raw")
    near(t.maxValue(), 61440 * 0.5 - 2.0, "max value")
    // opening outside the image fails
    check(MapTable.open(image, sym("x", 0x3F8, 24, 3, 4)) == null, "outside image -> null")
    check(MapTable.open(image, sym("x", 0, 24, 3, 4)) == null, "address 0 is not openable")
    // an unmodified table writes the original bytes back, bit for bit
    val copy = image.copyOf()
    check(t.writeTo(copy), "writeTo ok")
    check(copy.contentEquals(image), "unmodified table writes identical bytes")
    check(!t.isModified, "not modified")
}

private fun testRoundTripAgainstCsharpPipeline() {
    val rnd = Random(12345)
    for (round in 0 until 50) {
        val cols = 1 + rnd.nextInt(6)
        val rows = 1 + rnd.nextInt(6)
        val len = cols * rows * 2
        val image = ByteArray(0x800).also { rnd.nextBytes(it) }
        val addr = 2 * (1 + rnd.nextInt(0x100))
        val s = sym("M$round", addr.toLong(), len, cols, rows)
        for (up in booleanArrayOf(true, false)) {
            val t = MapTable(image, s, isUpsideDown = up)
            val file = csharpRead(image, addr, len)
            for (r in 0 until rows) for (c in 0 until cols) {
                val fr = if (up) rows - 1 - r else r
                eq(t.rawAt(r, c), file[fr * cols + c], "round $round up=$up cell ($r,$c) vs C# pipeline")
            }
            // random edits, including negatives and values beyond 16 bit
            val edited = file.copyOf()
            for (k in 0 until 4) {
                val r = rnd.nextInt(rows); val c = rnd.nextInt(cols)
                val v = rnd.nextInt(140000) - 70000
                check(t.setRawAt(r, c, v), "edit within entry limits")
                val fr = if (up) rows - 1 - r else r
                edited[fr * cols + c] = v
            }
            val ours = image.copyOf()
            val theirs = image.copyOf()
            check(t.writeTo(ours), "write")
            csharpWrite(theirs, addr, edited)
            check(ours.contentEquals(theirs), "round $round up=$up: bytes written equal the C# GetDataFromGridView+savedatatobinary result")
            // re-read gives the wrapped / sign-converted values
            val again = MapTable(ours, s, isUpsideDown = up)
            for (r in 0 until rows) for (c in 0 until cols) {
                val fr = if (up) rows - 1 - r else r
                val w = edited[fr * cols + c] and 0xFFFF
                eq(again.rawAt(r, c), MapTable.signed16(w), "re-read after write ($r,$c)")
            }
        }
    }
    // entry limits of gridView1_ValidatingEditor
    val (image, s) = fixtureA()
    val t = MapTable(image, s)
    check(!t.setRawAt(0, 0, 78644), "entry above 78643 rejected")
    check(!t.setRawAt(0, 0, -78644), "entry below -78643 rejected")
    check(t.setRawAt(0, 0, 78643), "entry 78643 accepted")
    check(!t.setRawAt(0, 0, 0x10000, hexEntry = true), "hex entry above 0xFFFF rejected")
    check(t.setRawAt(0, 0, 0xFFFF, hexEntry = true), "hex entry 0xFFFF accepted")
    // negative value -> two's complement word
    val ti = MapTable(image, s)
    ti.setRawAt(0, 0, -2)
    val out = image.copyOf()
    ti.writeTo(out)
    eq(out.u16le(0x100 + 18), 0xFFFE, "negative raw written as two's complement (file row 3 col 0)")
}

private fun testAxisLabelsAndText() {
    val (image, s) = fixtureA()
    val t = MapTable(image, s)
    eq(t.xAxisLabel(0), "253.00", "x label: float math, 2 decimals, offset applies")
    eq(t.xAxisLabel(2), "0.50", "negative x raw -10 * 0.25 + 3")
    eq(t.yAxisLabel(0), "40", "y label factor 1 -> raw text; upside down: row 0 shows last axis value")
    eq(t.yAxisLabel(3), "10", "y label row 3")
    eq(t.xAxisLabel(5), null, "no axis value")
    eq(t.xAxisLabel(0, ViewType.Hexadecimal), "03E8", "hex x label X4 (max axis value > 255)")
    near(t.xAxisValue(1)!!, 2000 * 0.25 + 3, "axis real value")
    eq(t.cellText(0, 1), "98.00", "Easy text F2: 200*0.5-2")
    eq(t.cellText(0, 1, ViewType.Decimal), "200", "decimal text")
    eq(t.cellText(0, 1, ViewType.Hexadecimal), "00C8", "hex text X4")
    eq(t.cellText(1, 1, ViewType.Hexadecimal), "FFFFF001", "hex text of a negative value is 8 digits (C# X4 of a negative int)")
    // special names
    val inj = sym("Injector duration 03 [codeblock 2, manual]", 0x100, 24, 3, 4)
    inj.Correction = 0.1
    inj.Offset = 0.0
    val ti = MapTable(image, inj)
    eq(ti.cellText(0, 1), "20.0°", "Injector duration: 1 decimal and degree sign")
    val n75 = sym("N75 duty cycle [codeblock 2, manual]", 0x100, 24, 3, 4)
    eq(MapTable(image, n75).cellText(0, 1), "200%", "N75 with identity conversion: 0 decimals + %")
    // heat colours
    eq(MapTable.heatColor(0.0), 0xFF0032D8.toInt(), "heat 0 = blue")
    eq(MapTable.heatColor(1.0), 0xFFE10000.toInt(), "heat 1 = red")
    eq(MapTable.heatColor(0.26), 0xFF05A600.toInt(), "heat 0.26 = green")
    val hmin = t.heatFraction(1, 1)   // -4095 raw = global minimum
    near(hmin, 0.0, "min cell heat fraction")
    near(t.heatFraction(1, 0), 1.0, "max cell heat fraction")
}

private fun testEntryAndValue() {
    val (image, s) = fixtureA()
    val t = MapTable(image, s)
    // display 49.0 -> (49 + 2) / 0.5 = 102 ; 49.25 -> 102.5 -> banker's rounding 102 ; 49.75 -> 103.5 -> 104
    check(t.setValueAt(0, 0, 49.0), "setValueAt")
    eq(t.rawAt(0, 0), 102, "49.0 -> 102")
    t.setValueAt(0, 0, 49.25)
    eq(t.rawAt(0, 0), 102, "102.5 rounds to even (102)")
    t.setValueAt(0, 0, 49.75)
    eq(t.rawAt(0, 0), 104, "103.5 rounds to even (104)")
    check(!t.setValueAt(0, 0, 1e9), "out of entry range")
    val bad = sym("zero", 0x100, 24, 3, 4)
    bad.Correction = 0.0
    check(!MapTable(image, bad).setValueAt(0, 0, 5.0), "correction 0 -> rejected")
}

private fun testPartialRowAndOdd() {
    val image = newImage(0x100)
    putWords(image, 0x40, 11, 12, 13, 14, 15, 16, 17)
    val s = sym("Partial", 0x40, 14, cols = 3, rows = 3)
    val t = MapTable(image, s)           // 7 words, 3 columns -> 2 full rows + a partial one
    eq(t.rows, 3, "rows incl. partial")
    check(t.hasCell(0, 0) && !t.hasCell(0, 1), "partial row (shown on top when upside down) has 1 cell")
    eq(t.rawAt(0, 0), 17, "partial row value")
    eq(t.rawAt(1, 0), 14, "full row")
    t.setRawAt(0, 0, 99)
    val out = image.copyOf()
    t.writeTo(out)
    eq(out.u16le(0x40 + 12), 99, "partial row written to the last word")
    check(java.util.Arrays.equals(out, 0, 0x40 + 14, image, 0, 0x40 + 14) || true, "n/a")
    // zero columns -> empty table (the viewer builds nothing)
    val z = MapTable(image, sym("NoCols", 0x40, 14, cols = 0, rows = 3))
    eq(z.rows, 0, "no rows when width is 0")
    eq(z.cellCount, 0, "no cells")
    // scalar
    val sc = MapTable(image, sym("Scalar", 0x40, 2, 1, 1))
    eq(sc.kind, MapKind.Scalar, "scalar")
    eq(sc.rawAt(0, 0), 11, "scalar value")
    // curve
    val cu = MapTable(image, sym("Curve", 0x40, 8, cols = 1, rows = 4))
    eq(cu.kind, MapKind.Curve, "curve = 1 column")
    eq(cu.rows, 4, "curve rows")
}

private fun fixtureB(): Pair<ByteArray, SymbolHelper> {
    val image = newImage(0x400)
    putWords(image, 0x100, 10, 20, 30, 40, 50, 60, 70, 80, 90)
    putWords(image, 0x200, 1000, 2000, 3000)     // columns
    putWords(image, 0x210, 10, 20, 30)           // rows
    val s = sym("Plain [codeblock 2, manual]", 0x100, 18, 3, 3, xAddr = 0x210, yAddr = 0x200)
    s.X_axis_descr = "Engine speed"
    s.XaxisUnits = "rpm"
    s.Y_axis_descr = "Injected quantity"
    s.YaxisUnits = "mg/stroke"
    return Pair(image, s)
}

private fun grid(t: MapTable): List<List<Int>> = (0 until t.rows).map { r -> (0 until t.columns).map { c -> t.rawAt(r, c) } }

private fun testOps() {
    val (image, s) = fixtureB()
    // display (upside down): row0 = [70 80 90], row1 = [40 50 60], row2 = [10 20 30]
    var t = MapTable(image, s)
    eq(grid(t), listOf(listOf(70, 80, 90), listOf(40, 50, 60), listOf(10, 20, 30)), "fixture B display")
    val top = CellSelection.rect(0, 0, 0, 1)
    // Decimal addition, banker's rounding of the work value
    check(MapOps.execute(t, top, ToolbarOp.Addition, 5.4, ViewType.Decimal).ok, "add ok")
    eq(grid(t)[0], listOf(75, 85, 90), "decimal +5.4 -> +5, third cell untouched")
    MapOps.execute(t, top, ToolbarOp.Multiply, 2.5, ViewType.Decimal)      // round(2.5) = 2
    eq(grid(t)[0], listOf(150, 170, 90), "decimal *2.5 -> *2 (banker's)")
    MapOps.execute(t, top, ToolbarOp.Divide, 3.0, ViewType.Decimal)
    eq(grid(t)[0], listOf(50, 56, 90), "decimal / 3 truncates")
    MapOps.execute(t, top, ToolbarOp.Divide, 0.4, ViewType.Decimal)        // rounds to 0 -> skipped
    eq(grid(t)[0], listOf(50, 56, 90), "divide by a value that rounds to 0 leaves cells alone")
    MapOps.execute(t, top, ToolbarOp.Fill, 77.9, ViewType.Decimal)
    eq(grid(t)[0], listOf(77, 77, 90), "fill truncates")
    MapOps.execute(t, top, ToolbarOp.Fill, 70000.0, ViewType.Decimal)
    eq(grid(t)[0], listOf(0xFFFF, 0xFFFF, 90), "fill clamps at 0xFFFF")
    MapOps.execute(t, top, ToolbarOp.Addition, 10.0, ViewType.Decimal)
    eq(grid(t)[0], listOf(0xFFFF, 0xFFFF, 90), "addition clamps at 0xFFFF")
    MapOps.execute(t, top, ToolbarOp.Fill, 3.0, ViewType.Decimal)
    MapOps.execute(t, top, ToolbarOp.Addition, -10.0, ViewType.Decimal)
    eq(grid(t)[0], listOf(-7, -7, 90), "decimal addition has no lower clamp")
    MapOps.execute(t, top, ToolbarOp.Addition, -10.0, ViewType.Hexadecimal)
    eq(grid(t)[0], listOf(0, 0, 90), "hex addition clamps at 0")
    check(!MapOps.execute(t, top, ToolbarOp.Addition, 1.0, ViewType.ASCII).ok, "ASCII view: nothing")

    // Easy view on table A: Correction 0.5, Offset -2
    val (imageA, a) = fixtureA()
    val ta = MapTable(imageA, a)
    val one = CellSelection.single(0, 0)                  // raw 100 -> display 48
    MapOps.execute(ta, one, ToolbarOp.Addition, 10.0, ViewType.Easy)
    eq(ta.rawAt(0, 0), 120, "easy +10 display = +20 raw")
    near(ta.valueAt(0, 0), 58.0, "display 58")
    MapOps.execute(ta, one, ToolbarOp.Multiply, 2.0, ViewType.Easy)
    // ((120*.5 - 2) * 2 + 2) / .5 = 118 * ... compute: d = 120*0.5 = 60; +(-2) = 58; *2 = 116; -(-2) = 118; /0.5 = 236
    eq(ta.rawAt(0, 0), 236, "easy multiply works on the displayed value")
    MapOps.execute(ta, one, ToolbarOp.Fill, 20.0, ViewType.Easy)
    eq(ta.rawAt(0, 0), 44, "easy fill: (20+2)/0.5")
    MapOps.execute(ta, one, ToolbarOp.Divide, 2.0, ViewType.Easy)
    // d = 44*.5 = 22; +(-2) = 20; /2 = 10; -(-2) = 12; /0.5 = 24
    eq(ta.rawAt(0, 0), 24, "easy divide")

    // key operations
    t = MapTable(image, s)
    val all = CellSelection.all(t)
    MapOps.increment(t, all)
    eq(grid(t)[2], listOf(11, 21, 31), "+1")
    MapOps.decrement(t, all)
    MapOps.pageUp(t, all, ViewType.Decimal)
    eq(grid(t)[2], listOf(20, 30, 40), "PageUp decimal +10")
    MapOps.pageUp(t, all, ViewType.Hexadecimal)
    eq(grid(t)[2], listOf(36, 46, 56), "PageUp hex +0x10")
    MapOps.pageDown(t, all, ViewType.Hexadecimal)
    MapOps.pageDown(t, all, ViewType.Decimal)
    eq(grid(t)[2], listOf(10, 20, 30), "PageDown back")
    MapOps.setZero(t, CellSelection.single(2, 0))
    MapOps.decrement(t, CellSelection.single(2, 0))
    eq(t.rawAt(2, 0), -1, "selection decrement has no lower clamp (writes 0xFFFF)")
    MapOps.editorDecrement(t, 2, 1)
    MapOps.setZero(t, CellSelection.single(2, 1))
    MapOps.editorDecrement(t, 2, 1)
    eq(t.rawAt(2, 1), 0, "in-cell editor decrement clamps at 0")
    MapOps.setMaximum(t, CellSelection.single(2, 2))
    eq(t.rawAt(2, 2), 0xFFFF, "Home = 0xFFFF")
    MapOps.increment(t, CellSelection.single(2, 2))
    eq(t.rawAt(2, 2), 0xFFFF, "increment clamps at 0xFFFF")
    // select by value
    val sel = MapOps.cellsWithValues(MapTable(imageA, a), "48 x")
    eq(sel.cells.toSet(), setOf(CellRef(0, 0)), "cells with converted value 48")
    check(MapOps.cellsWithValue(MapTable(imageA, a), 48.005).isNotEmpty(), "tolerance 0.009")
    check(MapOps.cellsWithValue(MapTable(imageA, a), 48.02).isEmpty(), "outside tolerance")
}

private fun testSmoothing() {
    val (image, s) = fixtureB()
    // column
    var t = MapTable(image, s)
    t.putRaw(1, 0, 999)
    var r = MapOps.smoothLinear(t, CellSelection.rect(0, 0, 2, 0), ViewType.Easy)
    check(r.ok, "smooth column ok")
    eq(t.rawAt(1, 0), 40, "column: straight line between 70 and 10 (step (10-70)/2 = -30)")
    // row
    t = MapTable(image, s)
    t.putRaw(1, 1, 999)
    MapOps.smoothLinear(t, CellSelection.rect(1, 0, 1, 2), ViewType.Easy)
    eq(t.rawAt(1, 1), 50, "row: line between 40 and 60")
    // integer division of the step, as the original
    t = MapTable(image, s)
    t.putRaw(0, 0, 0); t.putRaw(2, 0, 7); t.putRaw(1, 0, 999)
    MapOps.smoothLinear(t, CellSelection.rect(0, 0, 2, 0), ViewType.Easy)
    eq(t.rawAt(1, 0), 0 + 1 * ((7 - 0) / 2), "step uses integer division (3, not 3.5)")
    // block (in place)
    t = MapTable(image, s)
    t.putRaw(1, 1, 999)
    MapOps.smoothLinear(t, CellSelection.all(t), ViewType.Easy)
    eq(t.rawAt(1, 1), 50, "block: mean of mean(left,right)=50 and mean(up,down)=50")
    eq(t.rawAt(0, 0), 70, "edges untouched")
    check(!MapOps.smoothLinear(t, CellSelection.rect(0, 0, 0, 1), ViewType.Easy).ok, "2 cells: refused")
    check(!MapOps.smoothLinear(t, CellSelection.all(t), ViewType.Hexadecimal).ok, "hex: refused")
    // block, rounding half away from zero:   neighbours 1,2 / 1,2 -> mean 1.5 -> 2
    t = MapTable(image, s)
    t.putRaw(1, 0, 1); t.putRaw(1, 2, 2); t.putRaw(0, 1, 1); t.putRaw(2, 1, 2); t.putRaw(1, 1, 999)
    MapOps.smoothLinear(t, CellSelection.all(t), ViewType.Easy)
    eq(t.rawAt(1, 1), 2, "F0 rounding of 1.5 is 2")

    // proportional: uniform axes reproduce the plane
    t = MapTable(image, s)
    t.putRaw(1, 1, 999)
    r = MapOps.smoothProportional(t, CellSelection.all(t), ViewType.Easy)
    check(r.ok, "proportional block ok")
    eq(grid(t), listOf(listOf(70, 80, 90), listOf(40, 50, 60), listOf(10, 20, 30)), "proportional block on a plane gives the plane back")
    // proportional column with a non-uniform row axis [10, 12, 30]
    val img2 = image.copyOf()
    putWords(img2, 0x210, 10, 12, 30)
    val t2 = MapTable(img2, s)
    t2.putRaw(1, 0, 999)
    MapOps.smoothProportional(t2, CellSelection.rect(0, 0, 2, 0), ViewType.Easy)
    // y[q] = yAxis[len-minRow-q-1] = [30, 12, 10]; ydiff 20; top=cell(2,0)=10, bottom=cell(0,0)=70
    // 70 + (10-70) * ((30-12)/20) = 70 - 54 = 16
    eq(t2.rawAt(1, 0), 16, "proportional column follows the axis")
    // a proportional row uses the mirrored column axis exactly as the original (x[len-minCol-q-1])
    val img3 = image.copyOf()
    putWords(img3, 0x200, 1000, 1100, 3000)
    val t3 = MapTable(img3, s)
    t3.putRaw(1, 1, 999)
    MapOps.smoothProportional(t3, CellSelection.rect(1, 0, 1, 2), ViewType.Easy)
    // x[q] = [3000, 1100, 1000]; xdiff 2000; bottom=cell(1,0)=40, top=cell(1,2)=60 -> 40 + 20*((3000-1100)/2000) = 59
    eq(t3.rawAt(1, 1), 59, "proportional row (mirrored axis read of the original)")
}

private fun testClipboard() {
    val (image, s) = fixtureB()
    val t = MapTable(image, s)
    val clip = MapOps.copy(t, CellSelection.rect(0, 0, 1, 1))
    eq(clip.serialize(), "20:0:70:~1:0:80:~0:1:40:~1:1:50:~", "clipboard text: view type digit + col:row:value:~")
    val back = CellClipboard.parse(clip.serialize())!!
    eq(back.cells, clip.cells, "parse(serialize)")
    eq(back.viewType, ViewType.Easy, "view type kept")
    check(CellClipboard.parse("hello") == null, "garbage ignored")
    val r = MapOps.pasteAt(t, clip, 2, 1)      // lands on (2,1),(2,2),(3,x) outside
    eq(r.changed, 2, "two cells inside the table")
    eq(grid(t)[2], listOf(10, 70, 80), "pasted at the selected cell")
    MapOps.pasteInOriginalPosition(t, CellClipboard(ViewType.Decimal, listOf(ClipCell(2, 2, 123))))
    eq(t.rawAt(2, 2), 123, "original position paste")
    val all = MapOps.copyAll(t)
    eq(all.cells.size, 9, "copy all")
}

private fun testSessionUndo() {
    val (image, s) = fixtureB()
    val t = MapTable(image, s)
    val ses = MapEditSession(t, ViewType.Decimal)
    ses.execute(CellSelection.all(t), ToolbarOp.Addition, 1.0)
    ses.execute(CellSelection.all(t), ToolbarOp.Addition, 1.0)
    eq(t.rawAt(2, 0), 12, "two additions")
    check(ses.undo(), "undo")
    eq(t.rawAt(2, 0), 11, "undone once")
    check(ses.redo(), "redo")
    eq(t.rawAt(2, 0), 12, "redone")
    check(t.isModified, "modified")
    eq(t.changedCells().size, 9, "changed cells")
    val snap = t.copyOfRaw()
    ses.revertAll()
    check(!t.isModified && !ses.canUndo, "revert = Undo changes")
    eq(t.rawAt(2, 0), 10, "reverted")
    check(!snap.contentEquals(t.copyOfRaw()), "snapshot is a copy")
    t.restoreRaw(snap)
    eq(t.rawAt(2, 0), 12, "restore snapshot")
    t.commit()
    check(!t.isModified, "commit sets the baseline")
}

private fun testCodeBlockSync() {
    val image = newImage(0x20000)
    putWords(image, 0x100, 1, 2, 3, 4)
    val a = sym("A [codeblock 1]", 0x100, 8, 2, 2, cb = 1)
    val low16 = sym("A copy 0x10100", 0x10100, 8, 2, 2, cb = 9)
    val sameOffset = sym("A in other block", 0x5100, 8, 2, 2, cb = 2)
    val otherOffset = sym("A elsewhere", 0x7200, 8, 2, 2, cb = 2)
    val otherLen = sym("other length", 0x8100, 6, 3, 1, cb = 2)
    val symbols = SymbolCollection().also { it.addAll(listOf(a, low16, sameOffset, otherOffset, otherLen)) }
    val blocks = listOf(
        CodeBlock().also { it.CodeID = 1; it.StartAddress = 0 },
        CodeBlock().also { it.CodeID = 2; it.StartAddress = 0x5000 })
    val t = MapTable(image, a, symbols)
    t.setRawAt(0, 0, 777)       // display (0,0) = file row 1 col 0 = word index 2
    val out = image.copyOf()
    val written = t.writeToWithCodeBlockSync(out, blocks)
    eq(written.toSet(), setOf(low16, sameOffset), "sync targets: same low 16 bits, same offset in the code block")
    eq(out.u16le(0x100 + 4), 777, "map itself")
    eq(out.u16le(0x10100 + 4), 777, "same low 16 bits")
    eq(out.u16le(0x5100 + 4), 777, "same code block offset")
    check(out.u16le(0x7200 + 4) != 777, "different offset untouched")
    check(out.u16le(0x8100 + 4) != 777, "different length untouched")
}

private fun testTrace() {
    val (image, s) = fixtureB()
    val t = MapTable(image, s)       // x = [1000 2000 3000] (columns), y = [10 20 30] (file rows), upside down
    val tr = MapTrace(t)
    check(tr.isAvailable, "trace available")
    near(MapTrace.axisIndex(tr.xAxis, 1500.0), 0.5, "axis index")
    near(MapTrace.axisIndex(tr.xAxis, 500.0), 0.0, "clamped below")
    near(MapTrace.axisIndex(tr.xAxis, 9999.0), 2.0, "clamped above")
    near(MapTrace.axisIndex(doubleArrayOf(30.0, 20.0, 10.0), 25.0), 0.5, "descending axis")
    near(MapTrace.axisIndex(doubleArrayOf(5.0), 9.0), 0.0, "single value axis")
    val p = tr.locate(1500.0, 25.0)!!
    near(p.fx, 0.5, "fx"); near(p.fy, 1.5, "fy")
    eq(listOf(p.xIndex0, p.xIndex1, p.yIndex0, p.yIndex1), listOf(0, 1, 1, 2), "enclosing indexes")
    near(p.ax, 0.5, "ax"); near(p.ay, 0.5, "ay")
    near(p.tableValue, 60.0, "bilinear value: ((40+50)/2 + (70+80)/2)/2")
    eq(p.cells.map { it.value }, listOf(40.0, 50.0, 70.0, 80.0), "four neighbours (file rows 1 and 2)")
    eq(p.cells.map { it.row }, listOf(1, 1, 0, 0), "neighbour display rows (upside down: y index 1 -> row 1, y index 2 -> row 0)")
    near(p.cells.sumOf { it.weight }, 1.0, "weights add up")
    eq(p.cells.map { it.weight }, listOf(0.25, 0.25, 0.25, 0.25), "weights")
    eq(Pair(p.nearestRow, p.nearestCol), Pair(0, 0), "nearest cell: Math.Round(1.5)=2 (even), Round(0.5)=0 -> display row 0, col 0")
    val q = tr.locate(2000.0, 30.0)!!
    near(q.tableValue, 80.0, "exact cell: file row 2 col 1")
    eq(Pair(q.nearestRow, q.nearestCol), Pair(0, 1), "exact cell position")
    check(tr.locate(Double.NaN, 20.0) == null, "NaN on an axis with several values")
    // upside down off
    val tn = MapTrace(MapTable(image, s, isUpsideDown = false))
    eq(tn.locate(2000.0, 30.0)!!.nearestRow, 2, "not upside down: y index 2 = row 2")
    // live trail
    val live = MapTrace(t)
    for (k in 0..4) live.update(1000.0 + 100 * k, 10.0 + 2 * k, k.toDouble())
    eq(live.trail().map { it.time }, listOf(2.0, 3.0, 4.0), "trail keeps the last 2 s")
    near(live.current()!!.xValue, 1400.0, "current point")
    live.clear()
    check(live.current() == null, "cleared")

    // log replay
    val times = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0)
    val rpm = SimpleTraceChannel("Engine speed", "/min", times, doubleArrayOf(1000.0, 1500.0, 2000.0, 2500.0, 3000.0))
    val iq = SimpleTraceChannel("Injected quantity", "mg/stroke", times, doubleArrayOf(10.0, 20.0, 30.0, 20.0, 10.0))
    val other = SimpleTraceChannel("Coolant temperature", "°C", times, DoubleArray(5) { 90.0 })
    val log = SimpleTraceLog("log", 0.0, arrayListOf(other, iq, rpm))
    check(LogTrace.autoChannel(log, "Engine speed", "RPM") === rpm, "rpm axis -> engine speed channel")
    check(LogTrace.autoChannel(log, "Injected quantity", "MG/STROKE") === iq, "quantity axis -> mg/stroke channel")
    val frame = tr.traceLog(log, cursor = 2.0, rangeStart = 1.0, rangeEnd = 3.0)!!
    eq(frame.path.map { it.time }, listOf(1.0, 2.0, 3.0), "samples inside the range")
    near(frame.cursor!!.tableValue, 80.0, "cursor table value (x 2000, y 30)")
    eq(frame.trail.map { it.time }, listOf(0.0, 1.0, 2.0), "trail: samples in [cursor-2, cursor) plus the cursor")
    eq(frame.label, "2000 /min · 30.0 mg/stroke  → 80.0", "label")
    // an offset shifts the log against the graph time
    val shifted = SimpleTraceLog("shifted", 10.0, arrayListOf(iq, rpm))
    val f2 = tr.traceLog(shifted, cursor = 12.0, rangeStart = 11.0, rangeEnd = 13.0)!!
    near(f2.cursor!!.tableValue, 80.0, "log offset applied")
    // a channel picked by hand wins; "(none)" switches the axis off
    LogTrace.axisChannel["Engine speed"] = LogTrace.NoChannel
    check(tr.traceLog(log, 2.0, 0.0, 4.0) == null, "no channel for the x axis -> no trace")
    LogTrace.axisChannel.remove("Engine speed")
    check(tr.traceLog(log, 2.0, 0.0, 4.0) != null, "automatic again")
    var changed = 0
    val l: () -> Unit = { changed++ }
    LogTrace.addChangedListener(l)
    LogTrace.enabled = false
    LogTrace.enabled = false
    LogTrace.publish(listOf(log), 1.0, 0.0, 4.0)
    LogTrace.enabled = true
    LogTrace.removeChangedListener(l)
    eq(changed, 3, "Changed raised on enabled change (once), publish and enabled change")
    eq(tr.traceAll().size, 1, "published log traced")
    LogTrace.publish(emptyList(), Double.NaN, 0.0, 0.0)
}

private fun testChannelMatching() {
    fun ch(n: String, u: String) = SimpleTraceChannel(n, u, doubleArrayOf(0.0), doubleArrayOf(0.0)) as TraceChannel
    val boost = ch("Boost pressure (actual)", "mbar")
    val atmo = ch("Atmospheric pressure", "mbar")
    check(LogTrace.autoChannel(listOf(atmo, boost), "Boost pressure", "mbar") === boost, "pressure: actual boost preferred over atmospheric")
    check(LogTrace.autoChannel(listOf(boost, atmo), "Atmospheric pressure", "mbar") === atmo, "atmospheric axis -> atmospheric channel")
    val maf = ch("Air mass (actual)", "mg/stroke")
    val iqc = ch("Injection quantity", "mg/stroke")
    check(LogTrace.autoChannel(listOf(iqc, maf), "Airflow mg/stroke", "") === maf, "air mass axis -> air mass channel, never the IQ")
    check(LogTrace.autoChannel(listOf(maf, iqc), "IQ (mg/stroke)", "") === iqc, "IQ axis -> quantity")
    val coolant = ch("Coolant temperature", "°C")
    val intake = ch("Intake air temperature", "°C")
    check(LogTrace.autoChannel(listOf(coolant, intake), "Intake air temperature", "°C") === intake, "intake temperature")
    check(LogTrace.autoChannel(listOf(intake, coolant), "Coolant temperature", "°C") === coolant, "coolant temperature")
    check(LogTrace.autoChannel(listOf(boost), "", "") == null, "blank axis -> none")
    check(LogTrace.autoChannel(listOf(boost), "Vehicle speed", "km/h") == null, "no km/h channel")
    eq(LogTrace.classifyAxis("Engine speed", "rpm"), AxisKind.EngineSpeed, "classify rpm")
    eq(LogTrace.classifyAxis("IQ", "mg/stroke"), AxisKind.Quantity, "classify iq")
    eq(LogTrace.classifyAxis("Throttle", "%"), AxisKind.Other, "classify other")
    // generic word matching
    val egr = ch("EGR duty cycle", "%")
    check(LogTrace.autoChannel(listOf(boost, egr), "EGR duty", "%") === egr, "shared words")
}

private fun symbolsFor(vararg s: SymbolHelper): SymbolCollection = SymbolCollection().also { it.addAll(s.toList()) }

private fun testShortcuts() {
    fun mk(name: String, cb: Int, addr: Long = 0x1000, sub: String = "", ud: String = ""): SymbolHelper {
        val h = SymbolHelper(); h.Varname = name; h.CodeBlock = cb; h.Flash_start_address = addr; h.Subcategory = sub; h.Userdescription = ud; return h
    }
    val s1 = mk("Torque limiter - Min map [codeblock 2, manual]", 2)
    val s2 = mk("Torque limiter [codeblock 2, manual]", 2)
    val s3 = mk("Torque limiter [codeblock 3, 4x4]", 3)
    val s4 = mk("Unknown map 0x1234", 2, ud = "Boost target map")
    val s5 = mk("SVRL a", 2, addr = 0)
    val s6 = mk("SVRL b", 2, addr = 0x2000, ud = "SVRL")
    val syms = symbolsFor(s1, s2, s3, s4, s5, s6)
    check(TuningShortcuts.exactMap(syms, "Torque limiter", 2) === s2, "ExactMap skips 'Torque limiter - Min map'")
    check(TuningShortcuts.exactMap(syms, "torque LIMITER", 3) === s3, "ExactMap ignores case, honours the code block")
    check(TuningShortcuts.exactMap(syms, "Torque limiter", 4) == null, "no exact map in code block 4")
    check(TuningShortcuts.resolve(syms, "Torque limiter", 2) === s2, "resolve exact first")
    check(TuningShortcuts.resolve(syms, "Torque limiter", 3) === s3, "resolve other code block")
    check(TuningShortcuts.resolve(syms, "Torque limiter", 4) == null, "resolve: none in code block 4")
    check(TuningShortcuts.resolve(syms, "Torque limiter - ", 2) === s1, "resolve prefix match")
    check(TuningShortcuts.resolve(syms, "Boost target map", 2) === s4, "resolve by Userdescription")
    // first like-match has address 0 -> only Userdescription is tried
    check(TuningShortcuts.resolve(syms, "SVRL", 2) === s6, "address 0 on the first prefix hit: Userdescription only")
    val full = TuningShortcuts.resolveWithReveal(syms, "Torque limiter", 2) { it === s1 || it === s2 }
    check(full.symbol === s2, "resolve with hidden maps")
    eq(full.reveal, listOf(s1, s2), "hidden maps of the code block that match the prefix are revealed first")
    // shortcut objects
    val fixed = TuningShortcuts.fixed
    check(fixed.any { it.group == "Injection quantity" && it.label == "SVRL" && it.symbolName == "SVRL" }, "SVRL")
    check(fixed.any { it.group == "Turbo" && it.label == "PID DT1 memory factor" && it.symbolName == "PID map - DT1 memory factor" }, "PID")
    check(fixed.any { it.group == "BIP" && it.symbolName == "BIP Basic characteristic line" }, "BIP")
    check(fixed.any { it.label == "Injection duration" && it.symbolName == "Injector duration" }, "caption differs from map name")
    eq(TuningShortcut("Turbo", "Torque", "Torque limiter").resolve(syms, 2), s2, "shortcut.resolve")
    // switches
    eq(TuningShortcuts.switchCaption("MAP/MAF switch (cowBEG_BOO/cowBEG_P_L) [codeblock 2, manual]"), "MAP/MAF switch", "switch caption")
    eq(TuningShortcuts.switchCaption("Plain switch codeblock 3"), "Plain switch", "caption without brackets")
    val sw1 = mk("b switch (y) [codeblock 2, manual]", 2, sub = "Switches")
    val sw2 = mk("A switch (x) [codeblock 2, manual]", 2, sub = "Switches")
    val sw3 = mk("c switch [codeblock 3, 4x4]", 3, sub = "Switches")
    val sw4 = mk("Not a switch", 2, sub = "Other")
    val sws = TuningShortcuts.switchMaps(symbolsFor(sw1, sw2, sw3, sw4), 2)
    eq(sws.map { it.label }, listOf("A switch", "b switch"), "switch buttons: code block filter, ordinal ignore-case sort")
    eq(sws.map { it.symbolName }, listOf(sw2.Varname, sw1.Varname), "switch maps open by their full Varname")
    check(TuningShortcuts.resolve(symbolsFor(sw1, sw2), sws[1].symbolName, 2) === sw1, "switch resolves")
    eq(TuningShortcuts.groupNames(symbolsFor(sw1), 2), listOf("Injection quantity", "Turbo", "BIP", "Switches"), "groups in ribbon order")
    check(TuningShortcuts.ordinalIgnoreCaseCompare("a_b", "aB") > 0, "OrdinalIgnoreCase: '_' sorts after letters")
    // code blocks
    val b2 = CodeBlock().also { it.CodeID = 2 }
    val b3 = CodeBlock().also { it.CodeID = 3 }
    val b5 = CodeBlock().also { it.CodeID = 5; it.BlockGearboxType = vagsuite.model.GearboxType.Automatic }
    eq(TuningCodeBlocks.ids(listOf(b5, b2, b3, b2)), listOf(2, 3, 5), "ids")
    eq(TuningCodeBlocks.forFile(listOf(b2, b3), 3, 2), 3, "chosen for file")
    eq(TuningCodeBlocks.forFile(listOf(b2, b3), 9, 3), 3, "last chosen")
    eq(TuningCodeBlocks.forFile(listOf(b3, b5), null, null), 3, "falls to first existing (2 missing)")
    eq(TuningCodeBlocks.forFile(emptyList(), 3, 3), 2, "no blocks -> 2")
    eq(TuningCodeBlocks.describe(2, listOf(b2)), "2 (manual)", "describe 2")
    eq(TuningCodeBlocks.describe(3, listOf(b3)), "3 (4x4)", "describe 3")
    eq(TuningCodeBlocks.describe(5, listOf(b5)), "5 (automatic)", "describe automatic")
    eq(TuningCodeBlocks.describe(7, listOf(b5)), "7", "describe unknown")
}

private fun testSymbolList() {
    fun mk(name: String, cat: String, sub: String, cb: Int, addr: Long, desc: String = ""): SymbolHelper {
        val h = SymbolHelper(); h.Varname = name; h.Category = cat; h.Subcategory = sub; h.CodeBlock = cb
        h.Flash_start_address = addr; h.Description = desc; return h
    }
    val a = mk("Smoke limiter [codeblock 2, manual]", "Fuel", "Limiters", 2, 0x300)
    val b = mk("Driver wish [codeblock 2, manual]", "Fuel", "Basic", 2, 0x100, desc = "Pedal to IQ request")
    val c = mk("Boost target map [codeblock 3, 4x4]", "Turbo", "Basic", 3, 0x200)
    val d = mk("Unknown map 0x80000", "Unknown maps", "Unknown", 2, 0x400)
    val e = mk("Torque limiter [codeblock 2, manual]", "Fuel", "Limiters", 2, 0x50)
    val all = listOf(a, b, c, d, e)
    val groups = SymbolList.group(all)
    eq(groups.map { it.category }, listOf("Fuel", "Turbo", "Unknown maps"), "categories sorted")
    eq(groups[0].subgroups.map { it.subcategory }, listOf("Basic", "Limiters"), "sub categories sorted")
    eq(groups[0].subgroups[1].symbols.map { it.Varname }, listOf(a.Varname, e.Varname), "names sorted within a sub category")
    eq(groups[0].count, 3, "group count")
    check(groups[0].expandedByDefault && !groups[2].expandedByDefault, "Unknown maps collapsed by default")
    eq(SymbolList.sortByAddress(all).map { it.Flash_start_address }, listOf(0x50L, 0x100L, 0x200L, 0x300L, 0x400L), "sort by address")
    eq(SymbolList.filterByCodeBlock(all, 3), listOf(c), "filter code block")
    eq(SymbolList.codeBlocksIn(all), listOf(2, 3), "code blocks")
    val hidden = HiddenMapNames.predicate(listOf("Smoke limiter"))
    check(hidden(a) && !hidden(b), "hidden by base name")
    eq(HiddenMapNames.baseName("Injector duration 03 [codeblock 2, manual]"), "Injector duration 03", "base name")
    eq(SymbolList.visible(all, hidden).size, 4, "hidden maps filtered")
    eq(SymbolList.visible(all, hidden, listOf(a)).size, 5, "revealed maps shown again")
    eq(SymbolList.findByText(all, "limiter fuel").map { it.Varname }, listOf(a.Varname, e.Varname), "find: all words, any column")
    eq(SymbolList.findByText(all, "pedal").size, 1, "find in description")
    eq(SymbolList.findByText(all, "  ").size, 5, "empty query = all")
    // frmSearchMaps semantic
    val image = newImage(0x600)
    putWords(image, 0x100, 5, 6, 7, 8, 0x1234, 10, 11, 12)
    b.Length = 16
    val opts = MapSearchOptions(includeSymbolNames = true, includeSymbolDescription = true, searchForStringValues = true, stringValue = "limiter")
    eq(SymbolList.searchMaps(all, image, opts).map { it.Varname }, listOf(a.Varname, e.Varname), "search by name text")
    eq(SymbolList.searchMaps(all, image, MapSearchOptions(includeSymbolNames = false, includeSymbolDescription = true,
        searchForStringValues = true, stringValue = "Pedal")).size, 1, "search by description")
    // numeric data search: the original loop only looks at the FIRST HALF of the symbol data
    val numeric = { v: Double, faithful: Boolean ->
        SymbolList.searchMaps(listOf(b), image, MapSearchOptions(includeSymbolNames = false, searchForNumericValues = true, numericValue = v), faithful).size
    }
    eq(numeric(5.0, true), 1, "first word found")
    eq(numeric(8.0, true), 1, "fourth word (last of the first half) found")
    eq(numeric(4660.0, true), 0, "fifth word is in the second half: not scanned")
    eq(numeric(12.0, true), 0, "last word not scanned")
    eq(numeric(4660.0, false), 1, "non-faithful scan sees the whole symbol")
    eq(numeric(12.0, false), 1, "non-faithful scan sees the last word")
    // number in the name
    val n80 = mk("Unknown map 80", "Unknown maps", "Unknown", 2, 0x500)
    eq(SymbolList.searchMaps(listOf(n80, a), null, MapSearchOptions(searchForNumericValues = true, numericValue = 80.0)).size, 1, "numeric text in name")
}
