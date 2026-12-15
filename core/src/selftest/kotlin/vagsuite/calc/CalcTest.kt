package vagsuite.calc

import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.patch.TuningCodeBlock
import vagsuite.model.CodeBlock
import vagsuite.model.GearboxType
import vagsuite.util.u8

private fun check(cond: Boolean, msg: String) { if (!cond) throw IllegalStateException("FAIL: $msg") }
private fun near(a: Double, b: Double, eps: Double = 1e-9) = Math.abs(a - b) <= eps * Math.max(1.0, Math.abs(b))
private fun checkNear(a: Double, b: Double, msg: String, eps: Double = 1e-9) = check(near(a, b, eps), "$msg: got $a expected $b")

private fun put16(f: ByteArray, at: Int, v: Int) { f[at] = (v and 0xFF).toByte(); f[at + 1] = ((v shr 8) and 0xFF).toByte() }
private fun get16(f: ByteArray, at: Int): Int = (f.u8(at) or (f.u8(at + 1) shl 8)).toShort().toInt()

private fun sym(name: String, cb: Int, addr: Int, xAxis: Int = 0, yAxis: Int = 0, xLen: Int = 1, yLen: Int = 1, yUnits: String = ""): SymbolHelper {
    val s = SymbolHelper()
    s.Varname = name; s.CodeBlock = cb; s.Flash_start_address = addr.toLong()
    s.X_axis_address = xAxis; s.Y_axis_address = yAxis; s.X_axis_length = xLen; s.Y_axis_length = yLen; s.YaxisUnits = yUnits
    return s
}

private fun testIqAxis() {
    // hand-simulated (see C# IqAxis): stock 0 10 20 30 40 50 60 70, target 100 -> keep 5 -> 0 10 20 30 40 60 80 100
    val ax = DurationExtrapolator.iqAxis(doubleArrayOf(0.0, 10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 70.0), 100)
    check(ax.contentEquals(doubleArrayOf(0.0, 10.0, 20.0, 30.0, 40.0, 60.0, 80.0, 100.0)), "iqAxis hand case: ${ax.toList()}")
    // target not above the stock maximum
    try { DurationExtrapolator.iqAxis(doubleArrayOf(0.0, 10.0, 20.0), 20); throw IllegalStateException("no exception") }
    catch (e: IllegalArgumentException) { check(e.message == "the target IQ 20 must be above the map's stock maximum 20", "msg ${e.message}") }
    // property checks on random axes
    val rnd = java.util.Random(11)
    var ok = 0
    for (c in 0 until 500) {
        val n = 6 + rnd.nextInt(10)
        val stock = DoubleArray(n)
        var v = 0.0
        for (i in 0 until n) { v += (1 + rnd.nextInt(8)) * 5.0 / (1 + rnd.nextInt(2)); stock[i] = Math.floor(v) }
        for (i in 1 until n) if (stock[i] <= stock[i - 1]) stock[i] = stock[i - 1] + 1
        val target = stock[n - 1].toInt() + 1 + rnd.nextInt(60)
        val a = try { DurationExtrapolator.iqAxis(stock, target) } catch (e: IllegalArgumentException) { continue }
        ok++
        check(a.size == n, "same number of breakpoints")
        check(a[n - 1] == target.toDouble(), "ends at target")
        for (i in 1 until n) check(a[i] > a[i - 1], "strictly increasing")
        // a prefix of the stock axis (at least all stock points <= 20) is kept
        var keep = 0
        while (keep < n && a[keep] == stock[keep]) keep++
        check(keep >= 1, "at least one stock breakpoint kept")
    }
    check(ok > 100, "enough feasible random axes")
}

private fun testInterp() {
    val xp = doubleArrayOf(10.0, 20.0, 30.0, 40.0)
    val fp = doubleArrayOf(1.0, 2.0, 3.0, 4.0)
    checkNear(DurationExtrapolator.npInterp(25.0, xp, fp), 2.5, "interp mid")
    checkNear(DurationExtrapolator.npInterp(5.0, xp, fp), 1.0, "interp below")
    checkNear(DurationExtrapolator.npInterp(50.0, xp, fp), 4.0, "interp above")
    checkNear(DurationExtrapolator.npInterp(30.0, xp, fp), 3.0, "interp exact")
    checkNear(DurationExtrapolator.fitSlope(xp, fp), 0.1, "slope")
    val r = DurationExtrapolator.resampleColumn(xp, fp, doubleArrayOf(15.0, 40.0, 50.0, 60.0))
    check(near(r[0], 1.5) && near(r[1], 4.0) && near(r[2], 5.0) && near(r[3], 6.0), "resample ${r.toList()}")
    check(DurationExtrapolator.pyG(70.0) == "70" && DurationExtrapolator.pyG(0.5) == "0.5" && DurationExtrapolator.pyG(12.345678912) == "12.345679" &&
        DurationExtrapolator.pyG(0.1 + 0.2) == "0.3", "pyG")
    check(DurationExtrapolator.axisText(doubleArrayOf(0.0, 12.5, 30.0)) == "0 12.5 30", "axisText")
}

private fun testPlan() {
    // One codeblock-2 duration map "Injector duration 00": IQ axis (X) of 8 breakpoints, rpm axis (Y) of 2, Z stored [iq][rpm].
    val f = ByteArray(0x1000)
    val iqRaw = intArrayOf(0, 1000, 2000, 3000, 4000, 5000, 6000, 7000)   // 0..70 mg
    val rpmRaw = intArrayOf(1000, 3000)
    put16(f, 0x100 - 2, 8); for (i in iqRaw.indices) put16(f, 0x100 + 2 * i, iqRaw[i])
    put16(f, 0x120 - 2, 2); for (i in rpmRaw.indices) put16(f, 0x120 + 2 * i, rpmRaw[i])
    val zRaw = Array(8) { i -> IntArray(2) { j -> 1000 + 100 * i + 10 * j } }
    for (i in 0 until 8) for (j in 0 until 2) put16(f, 0x200 + 2 * (i * 2 + j), zRaw[i][j])
    val syms = SymbolCollection()
    syms.add(sym("Injector duration 00 [manual]", 2, 0x200, xAxis = 0x100, yAxis = 0x120, xLen = 8, yLen = 2))
    // an SOI map in the same codeblock sharing a 5-point IQ axis at 0x140 (0.. 40 mg), 2 rpm rows at 0x160
    put16(f, 0x140 - 2, 5); for (i in 0 until 5) put16(f, 0x140 + 2 * i, 1000 * i)
    put16(f, 0x160 - 2, 2); put16(f, 0x160, 1000); put16(f, 0x162, 2000)
    for (i in 0 until 2) for (j in 0 until 5) put16(f, 0x300 + 2 * (i * 5 + j), 100 * (j + 1) + i)
    syms.add(sym("Start of injection (SOI) 90 [manual]", 2, 0x300, xAxis = 0x160, yAxis = 0x140, xLen = 2, yLen = 5))

    check(DurationExtrapolator.codeBlocks(syms) == listOf(2), "codeBlocks")
    check(DurationExtrapolator.initialBlockIndex(listOf(2), 7) == 1 && DurationExtrapolator.selectedBlocks(listOf(2, 3), 2) == listOf(3) &&
        DurationExtrapolator.selectedBlocks(listOf(2, 3), 0) == listOf(2, 3), "dialog helpers")
    val results = ArrayList<DurationExtrapolator.MapResult>()
    val soi = ArrayList<DurationExtrapolator.SoiAxisResult>()
    val writes = DurationExtrapolator.planWithSoi(f, syms, listOf(2), 100, true, results, soi)
    check(writes.size == 4, "axis+map for duration, axis+map for SOI, got ${writes.size}")
    // duration axis: same as the hand case above (x100 raw): 0 10 20 30 40 60 80 100
    check(writes[0].Raw.map { it.toInt() }.toIntArray().contentEquals(intArrayOf(0, 1000, 2000, 3000, 4000, 6000, 8000, 10000)), "axis raw ${writes[0].Raw.toList()}")
    check(results.size == 1 && results[0].NewIq.contentEquals(doubleArrayOf(0.0, 10.0, 20.0, 30.0, 40.0, 60.0, 80.0, 100.0)), "new iq ${results[0].NewIq.toList()}")
    // values: stock rows are linear in IQ (+100 raw per 10 mg), so interpolation is exact and the extrapolation continues the line
    val z = writes[1].Raw
    val vf = 0.023437
    for (i in 0 until 8) for (j in 0 until 2) {
        val iq = results[0].NewIq[i]
        val expectedDeg = (1000 + 10 * j + 100 * (iq / 10)) * vf
        val stored = Math.rint(expectedDeg / vf)         // as stored in the file
        // the plan rounds the (interpolated) double; with exactly linear data this is within one count of the ideal value
        check(Math.abs(z[i * 2 + j] - stored) <= 1.0, "value [$i][$j] = ${z[i * 2 + j]} expected about $stored")
    }
    // SOI axis: stock 0 10 20 30 40 (5 points), target 100 -> 5 whole-number breakpoints, last = 100, rows resampled
    check(soi.size == 1 && soi[0].New != null && soi[0].New!![4] == 100.0, "soi axis ${soi.firstOrNull()?.New?.toList()}")
    val soiAxis = writes[2]
    check(soiAxis.Address == 0x140 && soiAxis.Raw.size == 5 && soiAxis.Raw[4].toInt() == 10000, "soi axis write")
    val soiMap = writes[3]
    check(soiMap.Raw.size == 10 && soiMap.Raw[4].toInt() == 500 /* top IQ: last stock value repeated */, "soi map write ${soiMap.Raw.toList()}")
    // apply + suiteBytes
    val g = f.copyOf()
    DurationExtrapolator.applyTo(g, writes)
    check(get16(g, 0x100 + 2 * 7) == 10000 && get16(g, 0x200 + 2 * 15) == writes[1].Raw[15].toInt(), "applyTo")
    val sb = DurationExtrapolator.suiteBytes(writes[0])
    check(sb[0].toInt() == 0 && sb[1].toInt() == 0 && (sb[2].toInt() and 0xFF) == 0x03 && (sb[3].toInt() and 0xFF) == 0xE8, "suiteBytes high byte first")
    // preview text as the dialog
    val lines = DurationExtrapolator.previewLines(results, soi)
    check(lines[0] == "Injector duration 00 [manual]" && lines[1] == "  stock IQ: 0 10 20 30 40 50 60 70" && lines[2] == "  new IQ:   0 10 20 30 40 60 80 100", "preview $lines")
    // already at/above target -> SOI axis left as is
    val soi2 = ArrayList<DurationExtrapolator.SoiAxisResult>()
    DurationExtrapolator.planSoiAxes(f, syms, listOf(2), 40, soi2)
    check(soi2[0].New == null && soi2[0].Skipped == "already ends at 40 mg", "skipped: ${soi2[0].Skipped}")
    DurationExtrapolator.planSoiAxes(f, syms, listOf(2), 30, soi2)
    check(soi2[1].Skipped == "left as is: it already reaches 40 mg", "skipped: ${soi2[1].Skipped}")
    // no duration maps
    try { DurationExtrapolator.plan(f, SymbolCollection(), listOf(2), 100, null); throw IllegalStateException("no exception") }
    catch (e: IllegalArgumentException) { check(e.message == "no \"Injector duration\" maps found", "msg ${e.message}") }
}

private fun testEoi() {
    val f = ByteArray(0x2000)
    // SOI map: rpm axis (X) 2, IQ axis (Y) 2
    put16(f, 0x100 - 2, 2); put16(f, 0x100, 1000); put16(f, 0x102, 2000)
    put16(f, 0x110 - 2, 2); put16(f, 0x110, 500); put16(f, 0x112, 1000)
    val soiRaw = intArrayOf(2000, 2500, 3000, 3500)
    for (k in 0 until 4) put16(f, 0x200 + 2 * k, soiRaw[k])
    // selector: 6 SOI breakpoints, X axis raw -> 78 - raw*0.023437
    val selRaw = intArrayOf(0, 1000, 2000, 3000, 4000, 5000)
    put16(f, 0x300 - 2, 6); for (k in 0 until 6) put16(f, 0x300 + 2 * k, selRaw[k])
    val selLine = intArrayOf(0, 0, 0, 256, 256, 256)
    for (k in 0 until 6) put16(f, 0x310 + 2 * k, selLine[k])
    // two duration maps: IQ axis (X) of 2 points 0..15 mg, rpm axis (Y) 0..4000, Z [iq][rpm]
    fun durMap(base: Int, z: IntArray) {
        put16(f, base - 2, 2); put16(f, base, 0); put16(f, base + 2, 1500)
        put16(f, base + 0x10 - 2, 2); put16(f, base + 0x10, 0); put16(f, base + 0x12, 4000)
        for (k in 0 until 4) put16(f, base + 0x20 + 2 * k, z[k])
    }
    durMap(0x400, intArrayOf(1000, 2000, 3000, 4000))
    durMap(0x500, intArrayOf(500, 600, 700, 800))
    val syms = SymbolCollection()
    val soiSym = sym("Start of injection (SOI) 90 °C [manual]", 2, 0x200, xAxis = 0x100, yAxis = 0x110, xLen = 2, yLen = 2)
    syms.add(soiSym)
    syms.add(sym("Start of injection (SOI) 50 °C [manual]", 2, 0x210, xAxis = 0x100, yAxis = 0x110, xLen = 2, yLen = 2))
    syms.add(sym("Selector for injector duration", 2, 0x310, xAxis = 0x300, xLen = 6))
    syms.add(sym("Injector duration 00", 2, 0x400 + 0x20, xAxis = 0x400, yAxis = 0x410, xLen = 2, yLen = 2))
    syms.add(sym("Injector duration 01", 2, 0x500 + 0x20, xAxis = 0x500, yAxis = 0x510, xLen = 2, yLen = 2))
    check(EoiCalculator.soiMaps(syms).size == 2, "soiMaps")
    check(EoiCalculator.defaultSoi(EoiCalculator.soiMaps(syms), 2) === soiSym, "defaultSoi 90 degC")
    check(EoiCalculator.eoiMapName(soiSym) == "End of injection (EOI) 90 °C [manual]", "eoiMapName ${EoiCalculator.eoiMapName(soiSym)}")
    check(EoiCalculator.eoiMapName(sym("Start of injection other", 2, 0)) == "End of injection other", "eoiMapName 2")
    check(EoiCalculator.eoiMapName(sym("Foo", 2, 0)) == "End of injection (Foo)", "eoiMapName 3")

    val r = EoiCalculator.compute(f, syms, soiSym)
    check(r.Rpm.contentEquals(intArrayOf(1000, 2000)) && near(r.Iq[0], 5.0) && near(r.Iq[1], 10.0), "axes")
    for (k in 0 until 4) checkNear(r.Soi[k / 2][k % 2], soiRaw[k] * -0.023437 + 78, "soi[$k]")
    // independent bilinear model of the duration maps: D(iq, rpm), IQ in 0..15, rpm 0..4000
    fun bil(z: IntArray, iq: Double, rpm: Double): Double {
        val a = iq / 15.0; val b = rpm / 4000.0
        return ((z[0] * (1 - a) * (1 - b)) + (z[1] * (1 - a) * b) + (z[2] * a * (1 - b)) + (z[3] * a * b)) * 0.023437
    }
    val z0 = intArrayOf(1000, 2000, 3000, 4000); val z1 = intArrayOf(500, 600, 700, 800)
    // selector line: soi cells 0,1 (31.1 / 19.4 deg) -> maps (0,1); cells 2,3 (7.7 / -4.0 deg) -> maps (1,1)
    for (i in 0 until 2) for (j in 0 until 2) {
        val k = i * 2 + j
        val rpm = r.Rpm[i].toDouble(); val iq = r.Iq[j]
        val expected = if (k < 2) (bil(z0, iq, rpm) + bil(z1, iq, rpm)) / 2 else bil(z1, iq, rpm)
        checkNear(r.Duration[i][j], expected, "duration[$i][$j]", 1e-9)
        checkNear(r.Eoi[i][j], -r.Soi[i][j] + expected, "eoi[$i][$j]")
    }
    // viewer content: raw = round((eoi + 100) / 0.01), big endian, clamped
    val vc = EoiCalculator.viewerContent(r.Eoi)
    check(vc.size == 8, "viewer size")
    val raw00 = Math.rint((r.Eoi[0][0] + 100) / 0.01).toInt()
    check((vc.u8(0) shl 8 or vc.u8(1)) == raw00, "viewer raw")
    val clamp = EoiCalculator.viewerContent(arrayOf(doubleArrayOf(-500.0, 1e6)))
    check(clamp.u8(0) == 0 && clamp.u8(1) == 0 && (clamp.u8(2) shl 8 or clamp.u8(3)) == 32000, "viewer clamp")

    // grid interpolation: inside, outside (nearest) and descending axes
    val gx = doubleArrayOf(0.0, 10.0); val gy = doubleArrayOf(0.0, 100.0)
    val z = arrayOf(doubleArrayOf(0.0, 10.0), doubleArrayOf(20.0, 30.0))
    checkNear(EoiCalculator.gridNN(gx, gy, z, 5.0, 50.0), 15.0, "grid centre")
    checkNear(EoiCalculator.gridNN(gx, gy, z, -5.0, 120.0), 10.0, "grid nearest outside")
    checkNear(EoiCalculator.gridNN(doubleArrayOf(10.0, 0.0), gy, arrayOf(z[1], z[0]), 5.0, 50.0), 15.0, "grid descending")
    check(EoiCalculator.gridNN(gx, gy, z, Double.NaN, 1.0).isNaN(), "grid NaN")

    // errors
    try { EoiCalculator.compute(f, SymbolCollection().also { it.add(soiSym) }, soiSym); throw IllegalStateException("no exception") }
    catch (e: IllegalArgumentException) { check(e.message == "no duration selector found in codeblock 2", "msg ${e.message}") }
    try { EoiCalculator.compute(ByteArray(16), syms, soiSym); throw IllegalStateException("no exception") }
    catch (e: IllegalArgumentException) { check(e.message!!.startsWith("address 0x"), "msg ${e.message}") }
}

private fun testTuningCodeBlock() {
    fun cb(id: Int, gb: GearboxType = GearboxType.Manual) = CodeBlock().also { it.CodeID = id; it.BlockGearboxType = gb }
    val blocks = listOf(cb(3), cb(1, GearboxType.Automatic), cb(2), cb(3))
    check(TuningCodeBlock.ids(blocks) == listOf(1, 2, 3), "ids sorted distinct")
    check(TuningCodeBlock.forFile(3, 1, blocks) == 3, "stored wins")
    check(TuningCodeBlock.forFile(9, 1, blocks) == 1, "last when stored missing in file")
    check(TuningCodeBlock.forFile(null, null, blocks) == 2, "default 2")
    check(TuningCodeBlock.forFile(null, null, listOf(cb(5), cb(4))) == 4, "first when 2 missing")
    check(TuningCodeBlock.forFile(3, 3, emptyList()) == 2, "no blocks -> 2")
    check(TuningCodeBlock.describe(1, blocks) == "1 (automatic)" && TuningCodeBlock.describe(2, blocks) == "2 (manual)" &&
        TuningCodeBlock.describe(3, blocks) == "3 (4x4)" && TuningCodeBlock.describe(7, blocks) == "7" && TuningCodeBlock.describe(4, listOf(cb(4))) == "4", "describe")
    check(TuningCodeBlock.dialogLabels(blocks) == listOf("Codeblock 1 (automatic)", "Codeblock 2 (manual)", "Codeblock 3 (4x4)"), "labels")
}

fun main() {
    testIqAxis()
    testInterp()
    testPlan()
    testEoi()
    testTuningCodeBlock()
    println("CalcTest OK")
}
