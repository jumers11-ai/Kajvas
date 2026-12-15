// Self-test of the K-line port (no ECU, no cable): MeasuredValue formulas, fast group (vars file) decoding,
// LiveLogWriter CSV, DashMapLimits, and the KW1281 / KWP2000 sessions + LiveReader against SimulatedKw1281Ecu.
// Run: java -cp OUT.jar:<core/src/main/resources>:kotlin-stdlib.jar vagsuite.kline.KLineSelfTestKt
package vagsuite.kline

import vagsuite.io.SerialTransport
import vagsuite.model.SymbolHelper
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

private fun expect(c: Boolean, msg: String) { if (!c) throw IllegalStateException("FAIL: $msg") }
private fun near(a: Double, b: Double, msg: String, eps: Double = 1e-9) {
    expect(abs(a - b) <= eps, "$msg: got $a expected $b")
}
private fun pass(name: String) = println("PASS  $name")
private inline fun <reified T : Throwable> expectThrows(msg: String, f: () -> Unit): T {
    try { f() } catch (e: Throwable) {
        if (e is T) return e
        throw IllegalStateException("FAIL: $msg threw ${e.javaClass.simpleName}: ${e.message}")
    }
    throw IllegalStateException("FAIL: $msg did not throw")
}
private fun waitFor(what: String, timeoutMs: Long = 30000, cond: () -> Boolean) {
    val end = System.nanoTime() + timeoutMs * 1_000_000L
    while (!cond()) {
        if (System.nanoTime() > end) throw IllegalStateException("FAIL: timeout waiting for $what")
        Thread.sleep(5)
    }
}
private fun w(b: Int): String = String.format("%02X", b)

// ---------------------------------------------------------------------------------------------- pure helpers

private fun testMeasuredValue() {
    fun chk(f: Int, a: Int, b: Int, value: Double, unit: String) {
        val m = MeasuredValue.Decode(f, a, b)
        expect(m.Known, "formula ${w(f)} known")
        near(m.Value, value, "formula ${w(f)}($a,$b)")
        expect(m.Unit == unit, "formula ${w(f)} unit '${m.Unit}' != '$unit'")
        expect(m.Formula == f && m.A == a && m.B == b, "formula ${w(f)} fields")
    }
    chk(0x01, 100, 31, 620.0, "/min")
    chk(0x02, 50, 100, 10.0, "%")
    chk(0x03, 10, 100, 2.0, "deg")
    chk(0x04, 10, 137, 1.0, "ATDC")
    chk(0x04, 10, 117, 1.0, "BTDC")
    chk(0x05, 10, 120, 20.0, "degC")
    chk(0x05, 10, 90, -10.0, "degC")
    chk(0x06, 100, 140, 14.0, "V")
    chk(0x07, 100, 50, 50.0, "km/h")
    chk(0x08, 10, 10, 10.0, "")
    chk(0x0C, 200, 100, 20.0, "Ohm")
    chk(0x0F, 100, 50, 50.0, "ms")
    chk(0x12, 100, 25, 100.0, "mbar")
    chk(0x17, 128, 64, 32.0, "%")
    chk(0x27, 100, 128, 50.0, "mg/str")
    chk(0x33, 255, 228, 100.0, "mg/str")
    chk(0x21, 200, 50, 25.0, "%")
    chk(0x21, 0, 3, 300.0, "%")
    chk(0x14, 100, 192, 50.0, "%")
    chk(0x22, 100, 148, 20.0, "degKW")
    chk(0x31, 10, 40, 10.0, "mg/str")
    val u = MeasuredValue.Decode(0x99, 1, 2)
    expect(!u.Known, "unknown formula")
    expect(u.toString() == "f99 01 02", "unknown toString: ${u}")
    expect(MeasuredValue.Decode(0x01, 100, 31).toString() == "620 /min", "toString")
    expect(MeasuredValue.Decode(0x06, 1, 1).toString() == "0.001 V", "toString small: ${MeasuredValue.Decode(0x06, 1, 1)}")
    expect(MeasuredValue.Decode(0x05, 3, 99).toString() == "-0.3 degC", "toString negative: ${MeasuredValue.Decode(0x05, 3, 99)}")
    val tr = MeasuredValue.FromTriplets(byteArrayOf(9, 1, 100, 31.toByte(), 0x21, 200.toByte(), 50, 0x77), 1)
    expect(tr.size == 2 && tr[0].Value == 620.0 && tr[1].Value == 25.0, "FromTriplets with offset, trailing byte ignored: ${tr.size}")
    expect(MeasuredValue.FromTriplets(ByteArray(6), 1).size == 1, "FromTriplets needs i+2 < size")
    expect(KLineLink.Hex(byteArrayOf(0x01, 0xAB.toByte(), 0x00)) == "01 AB 00", "Hex")
    pass("MeasuredValue.Decode (all 18 formulas), ToString, FromTriplets, Hex")
}

private val Factors = doubleArrayOf(1.008, 0.02346, -0.023839, 0.009953125, 0.01, 0.9996, 1.00269, 0.009960937, 0.01, 0.10062, 0.0253, 0.10062, 0.10062)
private val Offsets = doubleArrayOf(0.0, 0.0, 79.05, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -274.5, 0.0, -274.5, -274.5)

private fun testFastGroup() {
    val g = FastGroup.Load()                        // classpath resource /kline/fastdiag_vars.txt
    expect(g.Numbers == listOf(96), "numbers ${g.Numbers}")
    expect(g.Has(96) && !g.Has(1), "Has")
    expect(g.Vars.size == 13, "13 vars: ${g.Vars.size}")
    expect(g.DataLength(96) == 26, "13 words = 26 bytes (the file comment says 29 = block length: 26 + counter, title, ETX): ${g.DataLength(96)}")
    val v0 = g.Vars[0]
    expect(v0.Group == 96 && v0.Address == 0xF94A && v0.Word && v0.Unit == "/min" && v0.Factor == 1.008 && v0.Offset == 0.0, "var 0")
    expect(v0.Name == "096.1 g1.1 type0x01 id0x0F10", "name 0: ${v0.Name}")
    expect(g.Vars[3].Name == "096.4 Injected quantity (final)", "name 3: ${g.Vars[3].Name}")
    expect(g.Vars[2].Factor == -0.023839 && g.Vars[2].Offset == 79.05 && g.Vars[2].Address == 0xC5BE, "var 2")
    expect(g.Vars[9].Offset == -274.5 && g.Vars[9].Unit == "degC", "var 9")

    // synthetic 29-byte block (26 data bytes) in the order of the vars file, last word negative (signed words)
    val raw = intArrayOf(3200, 300, 800, 4000, 5000, 1020, 1016, 2000, 1000, 2200, 400, 2100, 0xFFF0)
    val d = ByteArray(26)
    for (i in 0 until 13) { d[2 * i] = (raw[i] and 0xFF).toByte(); d[2 * i + 1] = ((raw[i] shr 8) and 0xFF).toByte() }
    val vals = g.Decode(96, d)
    expect(vals.size == 13, "13 values")
    for (i in 0 until 13) {
        val signed = if (raw[i] >= 0x8000) raw[i] - 0x10000 else raw[i]
        near(vals[i].Value, signed * Factors[i] + Offsets[i], "value $i")
        expect(vals[i].Known && vals[i].Formula == 0xFF && vals[i].Name == g.Vars[i].Name && vals[i].Unit == g.Vars[i].Unit, "meta $i")
    }
    near(vals[12].Value, -16 * 0.10062 - 274.5, "negative word")
    // 29 bytes (the block length mistaken for the data length) -> refusal, still in step
    val e = expectThrows<KLineException>("29 data bytes") { g.Decode(96, ByteArray(29)) }
    expect(e.InSync && !e.NoAnswer && e.message.contains("29 data bytes instead of 26"), "refusal: ${e.message}")

    // text loader: bytes unsigned, defaults, headers, errors
    val t = FastGroup.Load("C000 b flag\nC002 w two | V | 0.5 1   # comment\n\n", "t.txt")
    expect(t.Numbers == listOf(96) && t.DataLength(96) == 3, "default group")
    expect(t.Vars[0].Name == "096.1 flag" && t.Vars[0].Unit == "raw" && t.Vars[0].Factor == 1.0, "defaults")
    val tv = t.Decode(96, byteArrayOf(200.toByte(), 0xFE.toByte(), 0xFF.toByte()))
    near(tv[0].Value, 200.0, "byte unsigned"); near(tv[1].Value, -2 * 0.5 + 1, "word signed with factor/offset")
    val h = FastGroup.Load("[90]\nC000 b a\n[91]\nC001 w b\n", "h.txt")
    expect(h.Numbers == listOf(90, 91) && h.VarsOf(91)[0].Name == "091.1 b" && h.DataLength(90) == 1, "headers")
    fun bad(text: String, what: String) { expectThrows<FormatException>(what) { FastGroup.Load(text, "x") } }
    bad("[100]\nC000 b a", "group 100")
    bad("[85]\nC000 b a", "group 85")
    bad("[125]\nC000 b a", "group 125")
    bad("[90\nC000 b a", "no closing bracket")
    bad("[90]\nC000 b a\n[90]\nC001 b b", "group twice")
    bad("ZZZZ w x", "bad address")
    bad("10000 w x", "address > FFFF")
    bad("C000 x name", "bad kind")
    bad("C000", "no kind")
    bad("C000 w n | u | 1", "one factor only")
    bad("C000 w n | u | 1 two", "factor not a number")
    bad("# only a comment", "no variable")
    bad("[90]\nC000 b a\n[91]\n", "group without variable")
    val big = StringBuilder(); for (i in 0 until 21) big.append("C0${"%02X".format(i * 2)} w v$i\n")
    bad(big.toString(), "more than 40 bytes")
    pass("FastGroup: fastdiag_vars.txt (13 words), 26-byte decode, signed words, 29-byte refusal, loader errors")
}

private fun testLabelsAndDerived() {
    val l = LiveReader.LoadLabels()!!
    expect(l["001.1"] == "Engine speed" && l["018.4"] == "PD valve status cyl 4" && l["013.1"] == "Idle smooth run cyl 1", "labels")
    expect(!l.containsKey("014.1") && l.size == 64, "labels size ${l.size}")
    val m = LiveReader.LoadLabels("001.1 Engine speed # c\n  002.2   Foo bar  \n#x\nbad\n\n003.3 \n")
    expect(m.size == 2 && m["001.1"] == "Engine speed" && m["002.2"] == "Foo bar", "LoadLabels(text): $m")
    expect(LiveReader.LoadLabelsResource("/kline/nothing.txt") == null, "missing resource -> null")

    fun mv(name: String, v: Double, unit: String) = MeasuredValue(0xFF, 0, 0, v, unit, true, name)
    val a = arrayListOf(mv("096.2 Spec. inj. duration (g1.3)", 7.038, "degKW"), mv("096.3 Spec start of inj. (g4.2)", 59.5, "degBTDC"))
    val r = LiveReader.AddDerived(a)!!
    expect(r.size == 3 && r[2].Name == LiveReader.EoiName && r[2].Unit == "degATDC" && abs(r[2].Value - (7.038 - 59.5)) < 1e-12, "EOI derived")
    expect(LiveReader.AddDerived(arrayListOf(mv("a (g1.3)", 1.0, "x")))!!.size == 1, "needs both")
    expect(LiveReader.AddDerived(arrayListOf(mv("a (g1.3)", 1.0, "x"), mv("b (g4.2)", 2.0, "raw")))!!.size == 2, "raw values ignored")
    expect(LiveReader.AddDerived(null) == null, "null")
    pass("labels loader (resource + text), AddDerived")
}

private fun testLiveLogWriter() {
    val sw = StringWriter()
    val fields = HashMap<Int, List<MeasuredValue>>()
    fields[1] = listOf(MeasuredValue.Decode(0x01, 100, 31), MeasuredValue.Decode(0x99, 1, 2))
    fields[3] = listOf(MeasuredValue(0xFF, 0, 0, 0.0, "V", true, "x,y\"z"))
    val lw = LiveLogWriter("t.csv", sw, "038906019EP, R4", listOf(1, 3), fields, LocalDateTime.of(2026, 12, 14, 10, 30, 5))
    expect(lw.HasGroup(1) && lw.HasGroup(3) && !lw.HasGroup(2), "HasGroup")
    lw.Write(1, 0.5, listOf(MeasuredValue.Decode(0x01, 100, 31), MeasuredValue.Decode(0x99, 1, 2)), null)
    lw.Write(3, 1.234, listOf(MeasuredValue(0xFF, 0, 0, 12.3456, "V", true, "n")), "lap 1")
    lw.Write(7, 2.0, listOf(MeasuredValue.Decode(0x01, 1, 1)), null)          // not a column group: ignored
    expect(lw.Rows == 2, "Rows ${lw.Rows}")
    lw.Dispose()
    val lines = sw.toString().split("\r\n")
    val expected = listOf(
        "Monday,14,December,2026,10:30:05,VAGEDCSuite+ live logger (KW1281)",
        "038906019EP  R4,",
        "",
        ",Group 001:,'001,,Group 003:,'003",
        ",,001.1,001.2,,x y z",
        ",TIME,,,TIME,",
        "Marker,STAMP, /min,,STAMP, V",
        ",0.50,620,,,",
        "lap 1,1.23,,,1.23,12.346",
        "")
    expect(lines == expected, "CSV:\n" + lines.joinToString("\n") + "\nexpected:\n" + expected.joinToString("\n"))
    // OutputStream flavour: Windows-1252 bytes
    val bo = ByteArrayOutputStream()
    val lw2 = LiveLogWriter("u.csv", bo, "caf\u00E9", listOf(1), mapOf(1 to listOf(MeasuredValue.Decode(0x01, 1, 1))))
    lw2.Dispose()
    val bytes = bo.toByteArray()
    expect(bytes.indexOf(0xE9.toByte()) > 0, "cp1252 e-acute byte")
    pass("LiveLogWriter CSV layout (header rows, marker, rounding, Rows), cp1252 stream")
}

private fun testDashMapLimits() {
    val img = ByteArray(0x3000)
    fun put(addr: Int, vararg words: Int) { var a = addr; for (x in words) { img[a] = (x shr 8).toByte(); img[a + 1] = x.toByte(); a += 2 } }
    fun sym(name: String, addr: Int, len: Int, cb: Int, corr: Double = 1.0): SymbolHelper {
        val s = SymbolHelper(); s.Varname = name; s.Flash_start_address = addr.toLong(); s.Length = len; s.CodeBlock = cb; s.Correction = corr; return s
    }
    val read: (Int, Int) -> ByteArray? = { a, n -> if (a < 0 || a + n > img.size) null else img.copyOfRange(a, a + n) }
    put(0x1000, 2450)
    put(0x1100, 1000, 1500, 2000, 2200)
    put(0x1200, 500, 9999)
    put(0x1300, 1100, 2100)
    put(0x1400, 0, 400, 1000)
    put(0x1500, 0xFFF6, 300)
    put(0x1600, 100, 100)
    for (i in 0 until 20) put(0x2000 + 2 * i, 800 + 200 * i)
    val syms = ArrayList<SymbolHelper>()
    syms.add(sym("SVBL [codeblock 2]", 0x1000, 2, 2))
    syms.add(sym("Boost limit map [codeblock 2, 2x2]", 0x1100, 8, 2))
    syms.add(sym("Boost limit map [codeblock 3, 4x4]", 0x1200, 4, 3))      // other codeblock: ignored, codeblock 2 has one
    syms.add(sym("Boost target map [codeblock 2]", 0x1300, 4, 2))
    syms.add(sym("Driver wish [codeblock 2]", 0x1400, 6, 2, 0.1))
    syms.add(sym("Start of injection [codeblock 2]", 0x1500, 4, 2, 0.1))
    syms.add(sym("Injector duration [codeblock 2]", 0x1600, 4, 2))         // constant: max <= min, no gauge
    val tl = sym("Torque limiter [codeblock 2]", 0x1700, 6, 2)
    tl.X_axis_length = 20; tl.Y_axis_length = 3; tl.X_axis_address = 0x2000; tl.Y_axis_address = 0x2800
    syms.add(tl)
    syms.add(sym("Unrelated", 0x1800, 4, 2))
    val r = DashMapLimits.Read(syms, 2, read)
    val b = r["g11.3"]!!
    expect(b.RedHi == 2450.0 && b.AmberHi == 2200.0 && b.GaugeHi == 2450.0 && b.GaugeLo.isNaN(), "boost limits")
    expect(b.Source == "SVBL 2450 mbar, Boost limit map max 2200 mbar, Boost target map max 2100 mbar", "boost source: ${b.Source}")
    val dw = r["g96.4"]!!
    expect(dw.GaugeLo == 0.0 && dw.GaugeHi == 100.0 && dw.Source == "Driver wish min 0 mg/str, max 100 mg/str", "driver wish: ${dw.GaugeLo} ${dw.GaugeHi} ${dw.Source}")
    val soi = r["g4.2"]!!
    near(soi.GaugeLo, -1.0, "soi lo (signed word -10 * 0.1)"); near(soi.GaugeHi, 30.0, "soi hi")
    expect(soi.Source == "Start of injection min -1 \u00B0, max 30 \u00B0", "soi source: ${soi.Source}")
    expect(!r.containsKey("g1.3") && !r.containsKey("g11.4"), "constant map / missing map: no gauge")
    val rpm = r["g1.1"]!!
    expect(rpm.GaugeLo == 0.0 && rpm.GaugeHi == 4600.0 && rpm.Source == "Torque limiter rpm axis end 4600 /min", "rpm: ${rpm.GaugeHi} ${rpm.Source}")
    expect(r.keys.toList() == listOf("g11.3", "g96.4", "g4.2", "g1.1"), "order ${r.keys}")
    // limiter at or above the cut-off: red only; 10000 filler on the rpm axis: no engine speed gauge
    put(0x1000, 1500)
    put(0x2000 + 2 * 19, 10000)
    val r2 = DashMapLimits.Read(syms, 2, read)
    val b2 = r2["g11.3"]!!
    expect(b2.AmberHi.isNaN() && b2.RedHi == 1500.0 && b2.GaugeHi == 1500.0, "amber dropped")
    expect(!r2.containsKey("g1.1"), "rpm filler")
    expect(DashMapLimits.Read(null, 2, read).isEmpty() && DashMapLimits.Read(ArrayList(), 2, read).isEmpty(), "no symbols")
    expect(DashMapLimits.FileName("C:\\a\\b.bin") == "b.bin" && DashMapLimits.FileName("/x/y.bin") == "y.bin" && DashMapLimits.FileName(null) == "", "FileName")
    pass("DashMapLimits (boost amber/red, gauges, signed words, codeblock choice, rpm axis)")
}

// ---------------------------------------------------------------------------------------------- sessions

private fun expectedTriplet(g: Int): List<String> = when (g) {
    1 -> listOf("620 /min", "25 %", "20 degKW", "20 degC")
    2 -> listOf("700 /min", "14 V", "50 km/h", "100 mbar")
    3 -> listOf("1 ATDC", "32 %", "50 mg/str", "10 mg/str")
    else -> throw IllegalArgumentException()
}

private fun checkFast(values: List<MeasuredValue>, answerIndex: Int, what: String) {
    expect(values.size == 13, "$what: 13 values, got ${values.size}")
    val raw = SimulatedKw1281Ecu().FastRaw.copyOf()
    raw[0] = 3000 + answerIndex % 1000
    for (i in 0 until 13) near(values[i].Value, raw[i] * Factors[i] + Offsets[i], "$what value $i", 1e-9)
}

private fun testKw1281Standard() {
    val sim = SimulatedKw1281Ecu()
    val link = KLineLink(sim, 9600, true, false)
    expect(sim.DtrOn && !sim.RtsOn && sim.BaudHistory == listOf(9600), "link init: dtr/rts/baud")
    val t0 = System.nanoTime()
    val s = KLineConnect.Open(link, 0x01, false, false)
    val secs = (System.nanoTime() - t0) / 1e9
    expect(secs > 2.1 && secs < 4.0, "5-baud init takes 0.3 + 1.8 s + ECU answer: $secs")
    expect(s is Kw1281Session && s.Protocol == "KW1281", "KW1281 session")
    expect(sim.ProtocolErrors.isEmpty(), "wake: ${sim.ProtocolErrors}")
    expect(sim.WakeLog == listOf("address 01 parity odd baud 9600 answer KW1281"), "wake log: ${sim.WakeLog}")
    expect(link.Echo, "echo detected")
    val kw = s as Kw1281Session
    val ident = kw.Identify()                        // the identification that came with the wake-up
    val expIdent = listOf("038906019EP", "R4 2.0l EDC  G000SG", "0026", "\u0001\u0002A")
    expect(ident == expIdent, "wake ident: $ident")
    expect(sim.TitlesSeen == listOf(0x09, 0x09, 0x09, 0x09), "ACKs after 4 ident blocks: ${sim.TitlesSeen}")
    val ident2 = kw.Identify()                       // now a ReadIdent (00) request
    expect(ident2 == expIdent && sim.TitlesSeen.contains(0x00), "ident via request 00: $ident2")

    for (g in 1..3) {
        val v = kw.ReadGroup(g)
        expect(v.map { it.toString() } == expectedTriplet(g), "group $g: ${v.map { it.toString() }}")
    }
    // refused group: NAK, session stays in step
    val e = expectThrows<KLineException>("group 77") { kw.ReadGroup(77) }
    expect(e.InSync && !e.NoAnswer && e.message == "group 77 refused (NAK)", "refusal: ${e.message}")
    expect(kw.ReadGroup(1).size == 4, "still in step after a refusal")
    kw.KeepAlive()
    expect(sim.TitlesSeen.last() == 0x09, "keep alive is an ACK")

    val fc = kw.ReadFaultCodes()
    expect(fc.size == 2 && fc[0].toList() == listOf(0x0201, 0x23) && fc[1].toList() == listOf(0x1234, 0x91), "fault codes: ${fc.map { it.toList() }}")
    expect(kw.ClearFaultCodes().size == 2, "clear fault codes")
    expect(kw.ReadRam(0xC030, 4) == null, "ReadRam NAK -> null")
    sim.RamAnswers = true
    val ram = kw.ReadRam(0xC030, 4)!!
    expect(ram.size == 4 && (0 until 4).all { (ram[it].toInt() and 0xFF) == sim.RamByte(0xC030 + it) }, "ReadRam bytes")
    val fm = kw.ReadMemoryFast(0xC030, 8)!!
    expect(fm.size == 8 && (0 until 8).all { (fm[it].toInt() and 0xFF) == sim.RamByte(0xC030 + it) }, "ReadMemoryFast bytes (address little endian, pad byte skipped)")
    sim.Patched = false
    expect(kw.ReadMemoryFast(0xC030, 8) == null, "ReadMemoryFast NAK -> null")
    sim.Patched = true

    // fast group 96, standard (complemented) answer: the 25 ms probe finds no streamed byte
    kw.Fast = FastGroup.Load()
    val f0 = kw.ReadGroup(96)
    checkFast(f0, 0, "fast #0")
    expect(kw.StreamedFastGroups == false && kw.ContinuousFastGroups == null, "standard fast group detected: ${kw.StreamedFastGroups}")
    checkFast(kw.ReadGroup(96), 1, "fast #1")
    expect(kw.ReadGroup(2).size == 4, "non fast group while Fast is set")
    sim.FastDataLength = 24
    val e2 = expectThrows<KLineException>("fast size") { kw.ReadGroup(96) }
    expect(e2.InSync && e2.message.contains("24 data bytes instead of 26"), "size mismatch: ${e2.message}")
    sim.FastDataLength = 26
    checkFast(kw.ReadGroup(96), 3, "fast after mismatch (in step)")
    sim.Patched = false
    val e3 = expectThrows<KLineException>("fast group on an unpatched ECU") { kw.ReadGroup(96) }
    expect(e3.InSync && e3.message == "group 96 refused (NAK)", "unpatched: ${e3.message}")
    sim.Patched = true

    // 150 reads: the block counter wraps (2 blocks per read), the simulator checks every counter
    for (i in 0 until 150) expect(kw.ReadGroup(1).size == 4, "read $i")
    expect(sim.ProtocolErrors.isEmpty(), "protocol errors: ${sim.ProtocolErrors}")

    // a wrong complement from the ECU: out of step (InSync false), the live reader would reconnect
    sim.CorruptComplement = true
    val e4 = expectThrows<KLineException>("complement") { kw.ReadGroup(1) }
    expect(!e4.InSync && !e4.NoAnswer && e4.message.startsWith("KW1281 complement"), "complement: ${e4.message}")
    kw.Dispose()
    link.Dispose()
    expect(sim.CloseCount == 1, "transport closed by KLineLink.Dispose")
    pass("Kw1281Session over 5-baud init: ident, groups 1-3, refusal, KeepAlive, fault codes, RAM, fast read, fast group 96 (standard), counter wrap, bad complement")
}

private fun testKw1281Streamed() {
    val sim = SimulatedKw1281Ecu()
    sim.Echo = false                                  // a cable without echo: the first byte after the inverted KB2 is ECU data
    sim.Streamed = true
    val link = KLineLink(sim, 9600, true, false)
    val kw = KLineConnect.Open(link, 0x01, false, false) as Kw1281Session
    expect(!link.Echo, "no echo detected")
    kw.Fast = FastGroup.Load()
    checkFast(kw.ReadGroup(96), 0, "streamed #0")
    expect(kw.StreamedFastGroups == true && kw.ContinuousFastGroups == null, "streamed detected")
    val t0 = System.nanoTime()
    checkFast(kw.ReadGroup(96), 1, "streamed #1")        // waits 150 ms for a continuous answer, finds none
    val ms = (System.nanoTime() - t0) / 1e6
    expect(kw.ContinuousFastGroups == false && ms >= 140, "not continuous after the 150 ms probe ($ms ms)")
    for (i in 2 until 22) checkFast(kw.ReadGroup(96), i, "streamed #$i")
    expect(kw.ReadGroup(1).map { it.toString() } == expectedTriplet(1), "group 1 on a no-echo cable")
    expect(kw.Identify().size == 4 && kw.Identify().size == 4, "ident without echo (wake ident, then request 00)")
    expect(sim.ProtocolErrors.isEmpty(), "protocol errors: ${sim.ProtocolErrors}")
    kw.Dispose(); link.Dispose()
    expect(sim.TitlesSeen.last() == 0x06, "EndOutput sent")
    pass("Kw1281Session no-echo cable (pending byte) + streamed fast group (option C)")
}

private fun testKw1281Continuous() {
    val sim = SimulatedKw1281Ecu()
    sim.Streamed = true; sim.Continuous = true
    val link = KLineLink(sim, 9600, true, false)
    val kw = KLineConnect.Open(link, 0x01, false, false) as Kw1281Session
    kw.Fast = FastGroup.Load()
    var next = 0
    for (i in 0 until 130) {
        val v = kw.ReadGroup(96)
        checkFast(v, next, "continuous #$i (answer $next)")
        next++
        if (i == 5 || i == 70) {
            // another group while answers stream in: the rest of the chain is drained first, then the request goes out
            expect(kw.ReadGroup(1).map { it.toString() } == expectedTriplet(1), "group 1 between continuous answers")
            next = sim.AnswerCount
        }
    }
    expect(kw.ContinuousFastGroups == true && kw.StreamedFastGroups == true, "continuous detected")
    expect(sim.ProtocolErrors.isEmpty(), "protocol errors: ${sim.ProtocolErrors}")
    kw.Dispose(); link.Dispose()
    pass("Kw1281Session continuous fast group (option 3): 130 answers in order, chain drained before another request, counter stop answers")
}

private fun testKwpFastInit() {
    val sim = SimulatedKw1281Ecu()
    sim.RejectSession89 = true; sim.PendingOnGroup2 = true
    val link = KLineLink(sim, 10400, true, false)
    val s = KLineConnect.Open(link, 0x01, true, false)
    expect(s is Kwp2000Session && s.Protocol == "KWP2000" && sim.FastInitSeen, "fast init session")
    expect(sim.KwpRequests[0].toList() == listOf(0x81), "StartCommunication")
    val k = s as Kwp2000Session
    expect(k.StartDiagnosticSession() == 0x81, "falls back on 10 81 when 10 89 is refused")
    expect(sim.KwpRequests.map { it.toList() }.takeLast(2) == listOf(listOf(0x10, 0x89), listOf(0x10, 0x81)), "session requests")
    val id = k.Identify()
    expect(id[0].startsWith("1A 9B: 038906019EP EDC15 R4 2.0l   [5A 9B 30 33 38"), "ident 9B: ${id[0]}")
    expect(id[1] == "1A 9A: VAG ECU   [5A 9A 56 41 47 20 45 43 55]", "ident 9A: ${id[1]}")
    expect(id[2] == "1A 91: ECU refused service 1A, code 12", "ident 91: ${id[2]}")
    expect(k.ReadGroup(1).map { it.toString() } == expectedTriplet(1), "group 1 (padding cells removed)")
    expect(k.ReadGroup(2).map { it.toString() } == expectedTriplet(2), "group 2 after a 'response pending' answer")
    val e = expectThrows<KLineException>("group 99") { k.ReadGroup(99) }
    expect(e.message == "ECU refused service 21, code 11", "refusal: ${e.message}")
    val before = sim.TesterBytes
    val e2 = expectThrows<KLineException>("10 85") { k.Request(0x10, 0x85) }
    expect(e2.message.startsWith("programming session (10 85) blocked") && sim.TesterBytes == before, "10 85 never reaches the wire")
    k.KeepAlive()
    expect(sim.KwpRequests.last().toList() == listOf(0x3E, 0x01), "keep alive 3E 01")
    expect(sim.P3Violations == 0 && sim.GapViolations == 0, "P3 / P4 timing violations: ${sim.P3Violations} / ${sim.GapViolations}")
    expect(sim.MinKwpGapMs >= 4.5, "P4: bytes of a request at least 5 ms apart: ${sim.MinKwpGapMs}")
    sim.GapCheck = false
    k.P4 = -1                                         // whole frame at once (WriteFrame)
    k.KeepAlive()
    k.Dispose()
    expect(sim.KwpRequests.last().toList() == listOf(0x82) && sim.SessionEnded, "StopCommunication")
    expect(sim.ProtocolErrors.isEmpty(), "protocol errors: ${sim.ProtocolErrors}")
    link.Dispose()
    pass("Kwp2000Session after fast init: framing, checksums, P3/P4 timing, fallback session, ident, groups, pending answer, 10 85 blocked")
}

private fun testKwpSlowInitViaOpen() {
    val sim = SimulatedKw1281Ecu()
    sim.WakeScript.add(SimulatedKw1281Ecu.Wake.KW1281)
    sim.WakeScript.add(SimulatedKw1281Ecu.Wake.KWP2031)
    val link = KLineLink(sim, 9600, true, false)
    val t0 = System.nanoTime()
    val s = KLineConnect.Open(link, 0x01, false, true)
    val secs = (System.nanoTime() - t0) / 1e9
    expect(s is Kwp2000Session, "KWP2000 session after the second wake-up")
    expect(secs > 5.5, "two 5-baud inits + 1 s pause: $secs")
    expect(sim.WakeLog == listOf("address 01 parity odd baud 9600 answer KW1281", "address 01 parity odd baud 10400 answer KWP2031"), "wake log: ${sim.WakeLog}")
    expect(sim.BaudHistory == listOf(9600, 9600, 10400), "bauds: ${sim.BaudHistory}")
    expect(sim.TitlesSeen.last() == 0x06, "the KW1281 session was ended with EndOutput before the second wake-up")
    expect(sim.KwpRequests.map { it.toList() } == listOf(listOf(0x10, 0x89)), "diagnostic session started: ${sim.KwpRequests.map { it.toList() }}")
    val k = s as Kwp2000Session
    expect(k.Identify()[0].startsWith("1A 9B: 038906019EP"), "ident after 5-baud KWP init")
    k.Dispose()
    expect(sim.ProtocolErrors.isEmpty(), "protocol errors: ${sim.ProtocolErrors}")
    link.Dispose()
    pass("KLineConnect.Open(kwp=true): KW1281 at 9600, EndOutput, pause, KWP2000 (KW2031, inverted address) at 10400")
}

private fun testWakeFailures() {
    // another speed: the sync byte is garbage
    val sim = SimulatedKw1281Ecu()
    val link = KLineLink(sim, 10400, true, false)
    val e = expectThrows<KLineException>("wrong baud") { KLineConnect.Open(link, 0x01, false, false) }
    expect(e.WakeUp && e.message.startsWith("sync byte 80 instead of 55") && e.message.contains("10400"), "wrong baud: ${e.message}")
    link.Dispose()
    // an ECU that does not answer at all: the sync read times out (ReadByte throws before the deadline test, as in C#)
    val sim2 = SimulatedKw1281Ecu()
    sim2.Silent = true
    val link2 = KLineLink(sim2, 9600, true, false)
    val t0 = System.nanoTime()
    val e2 = expectThrows<KLineException>("silent ECU") { KLineConnect.Open(link2, 0x01, false, false) }
    val secs = (System.nanoTime() - t0) / 1e9
    expect(e2.NoAnswer && e2.message.startsWith("no answer from the ECU within") && secs > 3.0, "silent: ${e2.message} after $secs s")
    link2.Dispose()
    pass("wake-up failures: wrong baud (WakeUp), silent ECU (NoAnswer)")
}

// ---------------------------------------------------------------------------------------------- LiveReader

private class GR(val group: Int, val time: Double, val values: List<MeasuredValue>?, val error: String?, val rate: Double)

private class Rec : LiveReaderListener {
    val connected = CopyOnWriteArrayList<String>()
    val groups = CopyOnWriteArrayList<GR>()
    val recStarted = CopyOnWriteArrayList<String>()
    val recStopped = CopyOnWriteArrayList<Pair<String, Int>>()
    val linkLost = CopyOnWriteArrayList<String>()
    val ended = CopyOnWriteArrayList<String?>()
    @Volatile var endedFlag = false
    override fun Connected(text: String) { connected.add(text) }
    override fun GroupRead(group: Int, time: Double, values: List<MeasuredValue>?, error: String?, rate: Double) { groups.add(GR(group, time, values, error, rate)) }
    override fun RecordingStarted(path: String) { recStarted.add(path) }
    override fun RecordingStopped(path: String, rows: Int) { recStopped.add(path to rows) }
    override fun LinkLost(text: String) { linkLost.add(text) }
    override fun Ended(error: String?) { ended.add(error); endedFlag = true }
}

private fun testLiveReader() {
    val sim = SimulatedKw1281Ecu()
    val opened = java.util.concurrent.atomic.AtomicInteger()
    val reader = LiveReader({ opened.incrementAndGet(); sim }, listOf(1, 2, 96))
    val rec = Rec()
    val traces = CopyOnWriteArrayList<String>()
    reader.AddListener(rec)
    reader.Fast = FastGroup.Load()
    reader.Labels = LiveReader.LoadLabels()
    reader.TraceSink = { traces.add(it) }
    reader.Start()
    waitFor("first groups") { rec.groups.size >= 6 }
    expect(rec.connected == listOf("038906019EP  R4 2.0l EDC  G000SG  0026"), "ident text lines only (binary coding block dropped): ${rec.connected}")
    expect(opened.get() == 1 && sim.DtrOn && !sim.RtsOn && sim.BaudHistory == listOf(9600), "port opened once at 9600, DTR on, RTS off")

    // recording into a caller supplied stream, with a marker
    val csv = ByteArrayOutputStream()
    reader.StartRecording("live-test.csv") { csv }
    waitFor("recording started") { rec.recStarted.isNotEmpty() }
    expect(rec.recStarted[0] == "live-test.csv", "RecordingStarted path")
    reader.AddMarker("lap 1")
    val n0 = rec.groups.size
    waitFor("reads while recording") { rec.groups.size >= n0 + 12 }
    reader.StopRecording()
    waitFor("recording stopped") { rec.recStopped.isNotEmpty() }
    val (stoppedPath, rows) = rec.recStopped[0]
    expect(stoppedPath == "live-test.csv" && rows >= 10, "RecordingStopped $stoppedPath $rows")
    val lines = String(csv.toByteArray(), Charsets.ISO_8859_1).split("\r\n")
    expect(lines.last() == "", "CSV ends with CRLF")
    expect(Regex("^[A-Z][a-z]+,\\d\\d,[A-Z][a-z]+,\\d{4},\\d\\d:\\d\\d:\\d\\d,VAGEDCSuite\\+ live logger \\(KW1281\\)$").matches(lines[0]), "CSV date line: ${lines[0]}")
    expect(lines[1] == "038906019EP  R4 2.0l EDC  G000SG  0026,", "CSV ecu line: ${lines[1]}")
    expect(lines[2] == "", "CSV blank line")
    expect(lines[3].contains("Group 001:") && lines[3].contains("Group 002:") && lines[3].contains("Group 096:"), "group row: ${lines[3]}")
    expect(lines[4].contains("001.1 Engine speed,001.2 Injected quantity") && lines[4].contains("096.1 Engine speed (g1.1)") && lines[4].endsWith("End of injection (calc)"), "names row: ${lines[4]}")
    expect(lines[6].startsWith("Marker,STAMP, /min, %, degKW, degC,STAMP,"), "units row: ${lines[6]}")
    val data = lines.subList(7, lines.size - 1)
    expect(data.size == rows, "rows written ${data.size} == reported $rows")
    expect(data.all { it.split(",").size == 26 }, "every row has 26 columns (marker + 3 groups: 5 + 5 + 15)")
    val marked = data.filter { it.split(",")[0] == "lap 1" }
    expect(marked.size == 1, "exactly one marker row: ${marked.size}")
    val mc = marked[0].split(",")
    expect(mc[1].isNotEmpty() && (mc[6].isEmpty() || mc[6] == mc[1]) && (mc[11].isEmpty() || mc[11] == mc[1]), "marker row time in the first TIME column: $marked")
    val g1row = data.first { val c = it.split(","); c[1].isNotEmpty() && c[0].isEmpty() }.split(",")
    expect(g1row.subList(2, 6) == listOf("620", "25", "20", "20"), "group 1 values in the CSV: $g1row")

    // keep reading: the block counter wraps, the trace ring buffer overflows
    waitFor("330 reads", 60000) { rec.groups.size >= 330 }
    val r96 = rec.groups.filter { it.group == 96 }
    val first96 = r96[0].values!!
    expect(first96.size == 14 && first96[13].Name == LiveReader.EoiName, "group 96: 13 values + derived EOI: ${first96.size}")
    expect(first96[0].Name == "096.1 Engine speed (g1.1)" && first96[1].Name == "096.2 Spec. inj. duration (g1.3)" && first96[2].Name == "096.3 Spec start of inj. (g4.2)", "labels on fast names: ${first96.take(3).map { it.Name }}")
    expect(first96[3].Name == "096.4 Injected quantity (final)", "name without slot kept: ${first96[3].Name}")
    near(first96[13].Value, 300 * 0.02346 - (800 * -0.023839 + 79.05), "EOI value", 1e-9)
    val g1 = rec.groups.first { it.group == 1 }.values!!
    expect(g1.map { it.Name } == listOf("001.1 Engine speed", "001.2 Injected quantity", "001.3 Spec. inj. duration", "001.4 Coolant temp"), "labels on group 1: ${g1.map { it.Name }}")
    val g2 = rec.groups.first { it.group == 2 }.values!!
    expect(g2[0].Name == "002.1 Engine speed", "group 2 label")
    for (i in 0 until r96.size) near(r96[i].values!![0].Value, (3000 + i) * 1.008, "answer $i of group 96 in order")
    expect(rec.groups.zipWithNext().all { (a, b) -> b.time >= a.time } && rec.groups.all { it.error == null }, "times monotonic, no errors")
    expect(rec.groups.takeLast(50).all { it.rate > 0 }, "rate reported")
    expect(rec.groups.map { it.group }.take(6) == listOf(1, 2, 96, 1, 2, 96), "sequence order")
    expect(sim.ProtocolErrors.isEmpty(), "protocol errors: ${sim.ProtocolErrors}")

    // the link dies: LinkLost with a trace of the last 4000 lines
    sim.Silent = true
    waitFor("link lost") { rec.linkLost.isNotEmpty() }
    reader.Stop()
    waitFor("ended") { rec.endedFlag }
    expect(reader.Join(5000), "worker joined")
    expect(rec.linkLost[0].startsWith("no answer from the ECU within") && rec.linkLost[0].contains("(trace: klinetrace-") && rec.linkLost[0].endsWith(".txt)"), "link lost message: ${rec.linkLost[0]}")
    expect(reader.LastTrace!!.startsWith("klinetrace-"), "LastTrace ${reader.LastTrace}")
    expect(traces.size >= 1, "trace sink called")
    val tl = traces[0].split("\n").filter { it.isNotEmpty() }
    expect(tl.size == 4001 && tl.last().startsWith("--- link lost: no answer from the ECU within"), "trace: ring buffer of 4000 lines + reason, got ${tl.size}: ${tl.last()}")
    expect(tl[0].contains("TX") || tl[0].contains("RX"), "trace line format: ${tl[0]}")
    expect(rec.ended == listOf<String?>(null), "Ended(null) after Stop: ${rec.ended}")
    expect(sim.CloseCount >= 1, "transport closed")
    pass("LiveReader end-to-end: connect, labels, derived EOI, recording + marker into a stream, counter wrap, link loss + trace ring buffer, Stop")
}

private fun testLiveReaderFailures() {
    // wrong baud for the ECU: sync byte is not 55 -> WakeUp -> "wake-up 1/3" LinkLost, then Stop
    val sim = SimulatedKw1281Ecu()
    sim.ExpectedKw1281Baud = 10400
    val reader = LiveReader({ sim }, listOf(1))
    val rec = Rec()
    val traces = CopyOnWriteArrayList<String>()
    reader.Listener = rec
    reader.TraceSink = { traces.add(it) }
    reader.Start()
    waitFor("wake-up retry") { rec.linkLost.isNotEmpty() }
    reader.Stop()
    waitFor("ended") { rec.endedFlag }
    expect(rec.linkLost[0].startsWith("wake-up 1/3 failed (sync byte 80 instead of 55") && rec.linkLost[0].endsWith("trying again in 3 s"), "wake-up message: ${rec.linkLost[0]}")
    expect(rec.ended == listOf<String?>(null) && rec.connected.isEmpty(), "ended cleanly, never connected")
    expect(traces.size == 1 && traces[0].contains("--- wake-up 1/3: sync byte 80"), "trace of the failed wake-up")

    // an ECU that never answers: setup problem, the reader gives up with the error
    val sim2 = SimulatedKw1281Ecu()
    sim2.Silent = true
    val reader2 = LiveReader({ sim2 }, listOf(1))
    val rec2 = Rec()
    val traces2 = CopyOnWriteArrayList<String>()
    reader2.AddListener(rec2)
    reader2.TraceSink = { traces2.add(it) }
    reader2.Start()
    waitFor("ended with error") { rec2.endedFlag }
    expect(rec2.ended[0] != null && rec2.ended[0]!!.startsWith("no answer from the ECU within"), "error: ${rec2.ended}")
    expect(traces2.size == 1 && traces2[0].contains("--- stopped: no answer from the ECU"), "trace on stop with error")
    expect(sim2.CloseCount >= 1, "port closed")
    pass("LiveReader failures: wake-up retry message, give-up error with trace")
}

fun main() {
    val wd = Thread { Thread.sleep(240_000); System.err.println("WATCHDOG: self-test hung"); Runtime.getRuntime().halt(2) }
    wd.isDaemon = true; wd.start()
    testMeasuredValue()
    testFastGroup()
    testLabelsAndDerived()
    testLiveLogWriter()
    testDashMapLimits()
    testKw1281Standard()
    testKw1281Streamed()
    testKw1281Continuous()
    testKwpFastInit()
    testKwpSlowInitViaOpen()
    testWakeFailures()
    testLiveReader()
    testLiveReaderFailures()
    println("ALL K-LINE SELF-TESTS PASSED")
}
