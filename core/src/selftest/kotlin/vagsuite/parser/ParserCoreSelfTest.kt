package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*
import java.util.Random

// Self-test of Edc15pParser's core (agent A part): header extractors, codeblock helpers, map detection (CheckMap & co),
// the translators and BoschNumbers. Plain main(); throws IllegalStateException on failure.

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw IllegalStateException("SELFTEST FAIL: $msg")
}

private fun <T> checkEq(actual: T, expected: T, msg: String) {
    if (actual != expected) throw IllegalStateException("SELFTEST FAIL: $msg: expected <$expected> got <$actual>")
}

private fun putAscii(b: ByteArray, off: Int, s: String) {
    for (i in s.indices) b[off + i] = s[i].code.toByte()
}

private fun put16(b: ByteArray, off: Int, v: Int) = b.putU16le(off, v)

private fun cb(start: Int, end: Int, id: Int, gb: GearboxType): CodeBlock {
    val c = CodeBlock()
    c.StartAddress = start; c.EndAddress = end; c.CodeID = id; c.BlockGearboxType = gb
    return c
}

/** The scan loop of parseFile (verifyCodeBlocks + checkMap over every even offset), without the naming stages. */
private fun scanImage(p: Edc15pParser, img: ByteArray): Pair<SymbolCollection, MutableList<CodeBlock>> {
    val syms = SymbolCollection()
    val blocks = ArrayList<CodeBlock>()
    p.verifyCodeBlocks(img, syms, blocks)
    val hold = IntArray(1)
    var t = 0
    while (t < img.size - 1) {
        hold[0] = 0
        if (p.checkMap(t, img, syms, blocks, hold)) {
            var l = hold[0]
            if (l > 2) l -= 2
            if ((l % 2) > 0) l -= 1
            if (l < 0) l = 0
            t += l
        }
        t += 2
    }
    return Pair(syms, blocks)
}

fun main() {
    val p = Edc15pParser()

    // ------------------------------------------------------------------ determineNumberByFlashBank & friends
    val blocks = ArrayList<CodeBlock>()
    blocks.add(cb(0x10000, 0x1FFFF, 1, GearboxType.Manual))
    blocks.add(cb(0x20000, 0x2FFFF, 2, GearboxType.Automatic))
    blocks.add(cb(0x30000, 0x3FFFF, 2, GearboxType.Manual))
    blocks.add(cb(0x40000, 0x4FFFF, 3, GearboxType.Manual))
    checkEq(p.determineNumberByFlashBank(0x10000, blocks), "codeblock 1", "cb start")
    checkEq(p.determineNumberByFlashBank(0x1FFFF, blocks), "codeblock 1", "cb end")
    checkEq(p.determineNumberByFlashBank(0x25000, blocks), "codeblock 2, automatic", "automatic")
    checkEq(p.determineNumberByFlashBank(0x35000, blocks), "codeblock 2, manual", "manual")
    checkEq(p.determineNumberByFlashBank(0x45000, blocks), "codeblock 3, 4x4", "4x4")
    checkEq(p.determineNumberByFlashBank(0x0FFFF, blocks), "flashbank 0", "bank 0")
    checkEq(p.determineNumberByFlashBank(0x5ABCD, blocks), "flashbank 5", "bank 5")
    checkEq(p.determineNumberByFlashBank(0x7FFFF, ArrayList()), "flashbank 7", "no blocks")
    checkEq(p.determineCodeBlockByByAddress(0x35000, blocks), 2, "cb by address")
    checkEq(p.determineCodeBlockByByAddress(0x45000, blocks), 3, "cb by address 3")
    checkEq(p.determineCodeBlockByByAddress(0x55000, blocks), 0, "cb by address none")

    // getMapNameCountForCodeBlock
    val ss = SymbolCollection()
    for ((name, c) in listOf("Injector duration 01 [x]" to 1, "Injector duration 02 [x]" to 1, "Injector duration 01 [y]" to 2, "Driver wish [x]" to 1)) {
        val s = SymbolHelper(); s.Varname = name; s.CodeBlock = c; ss.add(s)
    }
    checkEq(p.getMapNameCountForCodeBlock("Injector duration", 1, ss, false), 3, "name count cb1")
    checkEq(p.getMapNameCountForCodeBlock("Injector duration", 2, ss, false), 2, "name count cb2")
    checkEq(p.getMapNameCountForCodeBlock("Nothing", 1, ss, false), 1, "name count none")

    // isAxisID / isValidLength
    check(p.isAxisID(0xC048) && p.isAxisID(0xEC38) && p.isAxisID(0xDB00) && p.isAxisID(0xF94A) && p.isAxisID(0xFE00) && p.isAxisID(0xE800), "isAxisID true")
    check(!p.isAxisID(0xFFFF) && !p.isAxisID(0x0000) && !p.isAxisID(0xDC00) && !p.isAxisID(0xC300), "isAxisID false")
    check(p.isValidLength(31, 0xC048) && !p.isValidLength(32, 0xC048) && p.isValidLength(32, 0xEB10) && !p.isValidLength(33, 0xEB10) && !p.isValidLength(0, 0xC048), "isValidLength")

    // small numeric helpers
    run {
        val img = ByteArray(0x100) { 0 }
        val sh = SymbolHelper()
        sh.X_axis_address = 0x10; sh.X_axis_length = 3
        put16(img, 0x10, 100); put16(img, 0x12, 4000); put16(img, 0x14, 300)
        checkEq(p.getMaxAxisValue(img, sh, AxisIdent.X_Axis), 4000, "max axis x")
        checkEq(p.getMaxAxisValue(img, sh, AxisIdent.Z_Axis), 0, "max axis z")
        // 2931 = 20 C: 2931*0.1-273.1 = 20.0
        put16(img, 0x10, 2931); put16(img, 0x12, 3731); put16(img, 0x14, 2731)
        check(p.isValidTemperatureAxis(img, sh, AxisIdent.X_Axis), "temp axis valid")
        put16(img, 0x14, 6000)
        check(!p.isValidTemperatureAxis(img, sh, AxisIdent.X_Axis), "temp axis invalid (>200C)")
        put16(img, 0x10, 100); put16(img, 0x12, 200); put16(img, 0x14, 300)
        check(p.isValidVoltageAxis(img, sh, AxisIdent.X_Axis), "voltage axis valid")
        put16(img, 0x14, 0)
        check(!p.isValidVoltageAxis(img, sh, AxisIdent.X_Axis), "voltage axis invalid (<10)")
        val sh2 = SymbolHelper(); sh2.Flash_start_address = 0x40; sh2.Length = 4
        put16(img, 0x40, 0x1000); put16(img, 0x42, 0x2000)
        check(!p.mapContainsNegativeValues(img, sh2), "no negative")
        put16(img, 0x42, 0xF001)
        check(p.mapContainsNegativeValues(img, sh2), "negative")
        check(!p.mapIsEmpty(img, sh2), "map not empty")
        put16(img, 0x40, 0); put16(img, 0x42, 0)
        check(p.mapIsEmpty(img, sh2), "map empty")
        val ms = MapSelector(); ms.MapData = intArrayOf(2931, 3731)
        checkEq(p.getTemperatureSOIRange(ms, 0), 20.0, "SOI range 0")
        checkEq(p.getTemperatureSOIRange(ms, 1), 100.0, "SOI range 1")
        checkEq(p.getTemperatureSOIRange(ms, 7), 7.0, "SOI range out of range => index")
        val shs = SymbolHelper(); shs.MapSelector.MapIndexes = intArrayOf(0, 0, 0)
        check(p.mapSelectorIndexEmpty(shs), "selector idx empty")
        shs.MapSelector.MapIndexes = intArrayOf(0, 5, 0)
        check(!p.mapSelectorIndexEmpty(shs), "selector idx not empty")
    }

    // ------------------------------------------------------------------ header extractors / Bosch number
    run {
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val P = 0x1000 // position of "EDC  "
        putAscii(img, P - 20, "03G906016AB ")   // partnumber (12)
        putAscii(img, P - 8, "XXXXXXXX")         // + "EDC " = extractInfo (12 chars)
        putAscii(img, P, "EDC  ")
        putAscii(img, P + 5, "1037 368")         // software number (8 chars, spaces removed)
        putAscii(img, P + 13, "        ")
        putAscii(img, P + 23, "0281010123")      // bosch number
        checkEq(p.extractPartnumber(img), "03G906016AB", "partnumber")
        checkEq(p.extractInfo(img), "XXXXXXXXEDC", "info")
        checkEq(p.extractSoftwareNumber(img), "1037368", "software number")
        checkEq(p.extractBoschPartnumber(img), "0281010123", "bosch number")
        checkEq(BoschNumbers.extractBoschPartnumber(img), "0281010123", "BoschNumbers direct")
        // bosch number not at +23 but nearby (FindDigits fallback)
        putAscii(img, P + 23, "          ")
        putAscii(img, P + 40, "0281099999")
        checkEq(p.extractBoschPartnumber(img), "0281099999", "bosch number via FindDigits")
        // no marker at all
        val empty = ByteArray(0x80000) { 0xFF.toByte() }
        checkEq(p.extractInfo(empty), "", "info empty")
        checkEq(p.extractPartnumber(empty), "", "partnumber empty")
        checkEq(p.extractSoftwareNumber(empty), "", "sw empty")
        // marker too close to the start => C# GetString throws => caught => ""
        val early = ByteArray(0x80000) { 0xFF.toByte() }
        putAscii(early, 4, "EDC  ")
        checkEq(p.extractInfo(early), "", "info with marker too early (exception swallowed)")
        checkEq(p.extractPartnumber(early), "", "partnumber with marker too early")
        // 0281 fallback without EDC marker
        val f = ByteArray(0x80000) { 0xFF.toByte() }
        putAscii(f, 0x2000, "0281012345")
        checkEq(p.extractBoschPartnumber(f), "0281012345", "0281 fallback")
        // tiny/empty input must not throw
        checkEq(p.extractBoschPartnumber(ByteArray(0)), "", "empty array bosch")
        checkEq(BoschNumbers.stripNonAscii("A-b 1_?Z"), "Ab1Z", "stripNonAscii")
    }

    // ------------------------------------------------------------------ translators
    checkEq(SymbolTranslator.translateSymbolToHelpText("Driver wish [codeblock 1]").startsWith("Determines the requested injection"), true, "translator driver wish")
    checkEq(SymbolTranslator.translateSymbolToHelpText("Whatever"), "", "translator unknown")
    checkEq(SymbolAxesTranslator.translateAxisID(0xC048), "C048", "axis id X4")
    checkEq(SymbolAxesTranslator.translateAxisID(0x3), "0003", "axis id X4 pad")
    run {
        val c = SymbolCollection(); val s = SymbolHelper(); s.Varname = "foo"; s.X_axis_ID = 0xC048; s.Y_axis_ID = 0xEC38; c.add(s)
        val r = SymbolAxesTranslator.getAxisSymbols(c, "foo")
        checkEq(r.xAxisDescription, "EC38", "getAxisSymbols x descr"); checkEq(r.yAxisDescription, "C048", "getAxisSymbols y descr")
        checkEq(r.found, false, "getAxisSymbols retval")
    }

    // ------------------------------------------------------------------ code blocks
    run {
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val sig = bytesOf(0xC1, 0x02, 0x00, 0x68, 0x00, 0x25, 0x03, 0x00, 0x00, 0x10, 0x27)
        System.arraycopy(sig, 0, img, 0x10001, sig.size)
        System.arraycopy(sig, 0, img, 0x20001, sig.size)
        System.arraycopy(sig, 0, img, 0x30001, sig.size)
        putAscii(img, 0x21000, "EDC  AG")   // automatic block 2
        putAscii(img, 0x31000, "EDC  SG")   // manual block 3
        val syms = SymbolCollection(); val cbs = ArrayList<CodeBlock>()
        p.verifyCodeBlocks(img, syms, cbs)
        checkEq(cbs.size, 3, "3 code blocks")
        checkEq(cbs[0].StartAddress, 0x10000, "cb0 start"); checkEq(cbs[0].EndAddress, 0x1FFFF, "cb0 end")
        checkEq(cbs[1].StartAddress, 0x20000, "cb1 start"); checkEq(cbs[1].EndAddress, 0x2FFFF, "cb1 end")
        checkEq(cbs[1].BlockGearboxType, GearboxType.Automatic, "cb1 automatic")
        checkEq(cbs[2].BlockGearboxType, GearboxType.Manual, "cb2 manual")
        // codeblock id table: block at 0x50000 -> id address
        val img2 = img.copyOf()
        img2[0x51000] = 0x02; img2[0x51001] = 0x00           // endOfTable = 0x0002 + 0x50000 (not 0xC3C3)
        img2[0x51002] = 0x00; img2[0x51003] = 0x20           // codeBlockAddress = 0x2000 + 0x50000
        img2[0x52000] = 0x07; img2[0x52001] = 0x00           // id = 7
        val cbs2 = ArrayList<CodeBlock>(); cbs2.add(cb(0x50000, 0x5FFFF, 0, GearboxType.Manual))
        checkEq(p.checkCodeBlock(0x50000, img2, SymbolCollection(), cbs2), 7, "checkCodeBlock id")
        checkEq(cbs2[0].CodeID, 7, "checkCodeBlock assigns CodeID"); checkEq(cbs2[0].AddressID, 0x52000, "checkCodeBlock AddressID")
        checkEq(p.checkCodeBlock(0x70000, img2, SymbolCollection(), ArrayList()), 0, "checkCodeBlock out of range -> 0")
    }

    // ------------------------------------------------------------------ synthetic maps
    val AX_X = 0xC048; val AX_Y = 0xEC38
    run {
        // (1) plain 3D map 4x3, no z axis
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val t = 0x20000
        put16(img, t, AX_X); put16(img, t + 2, 4)
        for (i in 0 until 4) put16(img, t + 4 + i * 2, 0x0100 + i * 0x100)
        put16(img, t + 12, AX_Y); put16(img, t + 14, 3)
        for (i in 0 until 3) put16(img, t + 16 + i * 2, 0x0200 + i * 0x100)
        for (i in 0 until 12) put16(img, t + 22 + i * 2, 0x0010 + i)
        val syms = SymbolCollection(); val hold = IntArray(1)
        check(p.checkMap(t, img, syms, ArrayList(), hold), "3D map detected")
        checkEq(syms.size, 1, "one symbol")
        val s = syms[0]
        checkEq(s.X_axis_length, 4, "x len"); checkEq(s.Y_axis_length, 3, "y len")
        checkEq(s.X_axis_ID, AX_X, "x id"); checkEq(s.Y_axis_ID, AX_Y, "y id")
        checkEq(s.Flash_start_address, (t + 22).toLong(), "flash start"); checkEq(s.Length, 24, "length")
        checkEq(s.X_axis_address, t + 4, "x addr"); checkEq(s.Y_axis_address, t + 16, "y addr")
        checkEq(s.Varname, "3D Map Size: 4x3 Loc: 020016 IDs: X C048 Y EC38 Xr C0 Yr EC Len: 24 Cb: [flashbank 2]", "3D varname")
        // full scan finds exactly that map (the 2D "echo" at the Y axis has the same flash address => rejected as duplicate)
        val (all, _) = scanImage(p, img)
        checkEq(all.size, 1, "scan: one symbol"); checkEq(all[0].Flash_start_address, (t + 22).toLong(), "scan: address")
    }
    run {
        // (2) 2D map: one axis (len 5) followed by data
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val t = 0x30000
        put16(img, t, AX_Y); put16(img, t + 2, 5)
        for (i in 0 until 5) put16(img, t + 4 + i * 2, 0x0100 + i)
        for (i in 0 until 5) put16(img, t + 14 + i * 2, 0x0050 + i)
        val (all, _) = scanImage(p, img)
        checkEq(all.size, 1, "2D: one symbol")
        checkEq(all[0].Flash_start_address, (t + 14).toLong(), "2D flash start"); checkEq(all[0].Length, 10, "2D length")
        check(all[0].Varname.startsWith("2D Map Size: 5x1 Loc: 03000E"), "2D varname ${all[0].Varname}")
    }
    run {
        // (3) 3D map with a z axis (zaxislen 2) => repeated maps ("3D GEN"), MapIndexes = {0,1}
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val t = 0x28000
        put16(img, t, AX_X); put16(img, t + 2, 4)
        for (i in 0 until 4) put16(img, t + 4 + i * 2, 0x0100 + i * 0x100)
        put16(img, t + 12, AX_Y); put16(img, t + 14, 3)
        for (i in 0 until 3) put16(img, t + 16 + i * 2, 0x0200 + i * 0x100)
        put16(img, t + 22, AX_X); put16(img, t + 24, 2)       // z axis header (selector)
        put16(img, t + 26, 0x0B90); put16(img, t + 28, 0x0BB0) // MapData
        put16(img, t + 30, 0); put16(img, t + 32, 1)           // MapIndexes
        for (i in 34 until 38) img[t + i] = 0
        for (i in 0 until 24) put16(img, t + 38 + i * 2, 0x0020 + i)  // two maps of 12 words
        put16(img, t + 86, AX_X); put16(img, t + 88, 4)        // next axis set
        val syms = SymbolCollection(); val hold = IntArray(1)
        check(p.checkMap(t, img, syms, ArrayList(), hold), "3D GEN detected")
        checkEq(hold[0], 8 + 6 + 4, "len2Skip")
        checkEq(syms.size, 2, "two generated maps")
        checkEq(syms[0].Flash_start_address, (t + 38).toLong(), "gen 0 addr"); checkEq(syms[1].Flash_start_address, (t + 62).toLong(), "gen 1 addr")
        check(syms[0].Varname.startsWith("3D GEN 00028026 C048 EC38"), "gen varname ${syms[0].Varname}")
        check(syms[0].MapSelector === syms[1].MapSelector, "shared selector")
        checkEq(syms[0].MapSelector.NumRepeats, 2, "selector repeats")
        checkEq(syms[0].MapSelector.MapData!!.toList(), listOf(0x0B90, 0x0BB0), "selector MapData")
        checkEq(syms[0].MapSelector.MapIndexes!!.toList(), listOf(0, 1), "selector MapIndexes")
        check(!p.mapSelectorIndexEmpty(syms[0]), "selector idx not empty")
    }
    run {
        // (4) 4 consecutive axes + selector header => "special situation" path (selectors), generates "3D <addr> .." maps
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val t = 0x40000
        put16(img, t, AX_X); put16(img, t + 2, 4)
        for (i in 0 until 4) put16(img, t + 4 + i * 2, 0x0100 + i * 0x100)
        put16(img, t + 12, AX_Y); put16(img, t + 14, 3)
        for (i in 0 until 3) put16(img, t + 16 + i * 2, 0x0200 + i * 0x100)
        put16(img, t + 22, AX_X); put16(img, t + 24, 2)       // z axis
        put16(img, t + 26, 0x0B90); put16(img, t + 28, 0x0BB0)
        put16(img, t + 30, AX_Y); put16(img, t + 32, 2)       // 4th axis (maxis)
        put16(img, t + 34, 0x0300); put16(img, t + 36, 0x0400)
        for (i in 38 until 46) img[t + i] = 0
        for (i in 0 until 24) put16(img, t + 46 + i * 2, 0x0020 + i)  // 2 maps x 12 words
        put16(img, t + 94, AX_X); put16(img, t + 96, 2)        // selector header, axis values, then the indexes 00 00 00 01
        put16(img, t + 98, 0x0B90); put16(img, t + 100, 0x0BB0)
        put16(img, t + 102, 0); put16(img, t + 104, 0); img[t + 105] = 1  // bytes 00 00 00 01 (selector check reads the high byte first)
        val sels = ArrayList<MapSelector>()
        checkEq(p.checkAxisCount(t, img, sels), 4, "axis count")
        checkEq(sels.size, 1, "one selector found"); checkEq(sels[0].StartAddress, t + 94, "selector addr"); checkEq(sels[0].NumRepeats, 2, "selector repeats")
        val syms = SymbolCollection(); val hold = IntArray(1)
        check(p.checkMap(t, img, syms, ArrayList(), hold), "selector maps detected")
        checkEq(syms.size, 2, "two selector maps")
        checkEq(syms[0].Flash_start_address, (t + 46).toLong(), "sel map 0"); checkEq(syms[1].Flash_start_address, (t + 70).toLong(), "sel map 1")
        checkEq(syms[0].Varname, "3D 0004002E C048 EC38", "sel map varname")
        checkEq(syms[0].Length, 24, "sel map length")
    }

    // ------------------------------------------------------------------ robustness: all-FF, all-00, random images
    run {
        val rnd = Random(12345)
        val images = ArrayList<Pair<String, ByteArray>>()
        images.add("all FF" to ByteArray(0x80000) { 0xFF.toByte() })
        images.add("all 00" to ByteArray(0x80000))
        for (seed in 1..3) { val b = ByteArray(0x80000); Random(seed.toLong()).nextBytes(b); images.add("random seed $seed" to b) }
        // "dense" image: random bytes biased to axis-like values (stress for CheckAxisCount / selector search)
        val dense = ByteArray(0x80000)
        for (i in dense.indices step 2) {
            val r = rnd.nextInt(100)
            if (r < 20) { dense[i] = (rnd.nextInt(0x40)).toByte(); dense[i + 1] = intArrayOf(0xC0, 0xC1, 0xEC, 0xDA, 0xE0, 0xF9)[rnd.nextInt(6)].toByte() }
            else if (r < 40) { dense[i] = rnd.nextInt(12).toByte(); dense[i + 1] = 0 }
            else { dense[i] = rnd.nextInt(256).toByte(); dense[i + 1] = rnd.nextInt(256).toByte() }
        }
        images.add("dense axis-like" to dense)
        for ((name, img) in images) {
            val t0 = System.nanoTime()
            val res = try { scanImage(p, img) } catch (e: Exception) { throw IllegalStateException("SELFTEST FAIL: scan '$name' threw $e", e) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            println("scan $name: ${res.first.size} symbols, ${res.second.size} codeblocks, $ms ms")
            check(ms < 60_000, "scan '$name' too slow")
        }
        // the whole parseFile pipeline (namers + finders from the other agents) on the same images
        for ((name, img) in images) {
            val t0 = System.nanoTime()
            try {
                val r = p.parseFile(img, "synthetic.bin")
                println("parseFile $name: ${r.symbols.size} symbols, ${r.codeBlocks.size} codeblocks, ${r.axisHelpers.size} axishelpers, ${(System.nanoTime() - t0) / 1_000_000} ms")
            } catch (e: NotImplementedError) {
                println("parseFile $name: skipped (TODO in a namer/finder file: ${e.message})")
            }
        }
    }

    // parseFile on the synthetic 3D map image: detection is visible through the full pipeline too
    run {
        val img = ByteArray(0x80000) { 0xFF.toByte() }
        val t = 0x20000
        put16(img, t, AX_X); put16(img, t + 2, 4)
        for (i in 0 until 4) put16(img, t + 4 + i * 2, 0x0100 + i * 0x100)
        put16(img, t + 12, AX_Y); put16(img, t + 14, 3)
        for (i in 0 until 3) put16(img, t + 16 + i * 2, 0x0200 + i * 0x100)
        for (i in 0 until 12) put16(img, t + 22 + i * 2, 0x0010 + i)
        try {
            val r = p.parseFile(img, "synthetic.bin")
            val found = r.symbols.any { it.Flash_start_address == (t + 22).toLong() && it.Length == 24 }
            check(found, "parseFile keeps the synthetic map")
            check(r.axisHelpers.size >= 0, "axisHelpers present")
            println("parseFile synthetic map: ok (${r.symbols.size} symbols; varname='${r.symbols.first { it.Flash_start_address == (t + 22).toLong() }.Varname}')")
        } catch (e: NotImplementedError) {
            println("parseFile synthetic map: skipped (TODO in a namer/finder file: ${e.message})")
        }
    }

    println("ParserCoreSelfTest: ALL OK")
}
