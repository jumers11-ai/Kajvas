package vagsuite.patch

import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.util.VINDecoder
import vagsuite.util.u16le
import vagsuite.util.u8
import java.security.MessageDigest
import java.util.Random

/*
 * Self-test of Edc15pFamily, FastDiagPatch, HotStartFix, HiddenMaps and VINDecoder.
 *
 * NO real ECU dump is available. The "EDC15P images" below are SYNTHETIC: random bytes with exactly the bytes the C# checks
 * (SW string, hook originals, 0xC3 filler runs, KW1281 timing tables, S0BG baud opcodes). The MD5 driver fingerprint of a
 * platform cannot be satisfied by a synthetic image (it is the MD5 of the real driver code), so the test overwrites the
 * mutable `Platform.DriverFingerprint` with the MD5 of its own synthetic driver ranges. Everything else (offset
 * translation, assembler bytes, planning, removal) runs unmodified.
 * The expected assembler bytes come from an independent Python re-implementation of the C# (PatchSelfTestData).
 */

private fun fail(msg: String): Nothing = throw IllegalStateException("SELFTEST FAILED: $msg")
private fun check(cond: Boolean, msg: String) { if (!cond) fail(msg) }
private fun <T> eq(actual: T, expected: T, what: String) { if (actual != expected) fail("$what: expected <$expected> got <$actual>") }
private fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
private fun hexOf(b: ByteArray): String = b.joinToString("") { String.format("%02x", it.toInt() and 0xFF) }
private fun expectIAE(what: String, containing: String, block: () -> Unit) {
    try { block() } catch (e: IllegalArgumentException) {
        check((e.message ?: "").contains(containing), "$what: message '${e.message}' does not contain '$containing'")
        return
    }
    fail("$what: expected IllegalArgumentException")
}

private class SynthImage(val p: Edc15pFamily.Platform, val sw: String) {
    val file = ByteArray(0x80000)
    var tables = IntArray(0)

    init {
        val rnd = Random(0xED15)
        rnd.nextBytes(file)
        for (i in 0 until 10) file[Edc15pFamily.SwOffset + i] = sw[i].code.toByte()
        // original hook CMPB RL6,#0x7D
        val hook = p.c(FastDiagPatch.HookOffset)
        byteArrayOf(0x47, 0xFC.toByte(), 0x7D, 0x00).copyInto(file, hook)
        // original stream hook MOV R2,0x13EA (the platform's address of the timing table pointer)
        val sh = p.c(FastDiagPatch.StreamHookOffset)
        val r = p.r(0x13EA)
        byteArrayOf(0xF2.toByte(), 0xF2.toByte(), r.toByte(), (r shr 8).toByte()).copyInto(file, sh)
        // 0xC3 filler runs
        for (i in p.GroupCode until 0x4BFFA) file[i] = 0xC3.toByte()
        // KW1281 baud settings: E6 5A 33 00 (MOV S0BG,#0x33 is "E6 5A 33 00")
        for (ep in intArrayOf(0x3009E, 0x301B6, 0x30ED2, 0x314E4)) {
            val o = p.c(ep)
            file[o - 2] = 0xE6.toByte(); file[o - 1] = 0x5A; file[o] = 0x33; file[o + 1] = 0x00
        }
        // three codeblock windows: 1 and 2 used (leading page not 0xC3), 3 unused (0xC3 filler, pointer 0xC3C3)
        val ts = ArrayList<Int>()
        for (k in 0 until 3) {
            val w = Edc15pFamily.Windows[k]
            val ptrAt = w + p.r(0x13EA)
            if (k < 2) {
                file[w - 0x4000] = 0x00
                val ptr = 0x3000 + 0x40 * k
                file[ptrAt] = ptr.toByte(); file[ptrAt + 1] = (ptr shr 8).toByte()
                val t = w + ptr
                putW(t, 200); putW(t + 2, 18); putW(t + 6, 8); putW(t + 10, 24)
                ts.add(t)
            } else {
                for (i in 0 until 0x100) file[w - 0x4000 + i] = 0xC3.toByte()
                file[ptrAt] = 0xC3.toByte(); file[ptrAt + 1] = 0xC3.toByte()
            }
        }
        tables = ts.toIntArray()
        // the driver fingerprint of this synthetic image
        val md = MessageDigest.getInstance("MD5")
        for (rg in p.DriverRanges) md.update(file, rg[0], rg[1] - rg[0])
        p.DriverFingerprint = md.digest().joinToString("") { String.format("%02x", it.toInt() and 0xFF) }
    }

    fun putW(o: Int, v: Int) { file[o] = v.toByte(); file[o + 1] = (v shr 8).toByte() }
}

private fun testVars(): FastDiagVars = FastDiagVars(
    listOf(0x60, 0x61),
    listOf(
        FastDiagVar(0x60, 0xF94A, true), FastDiagVar(0x60, 0xC5E6, false), FastDiagVar(0x60, 0xC4BE, true), FastDiagVar(0x60, 0xF93E, false),
        FastDiagVar(0x61, 0xC19E, false), FastDiagVar(0x61, 0xC5A4, true)
    )
)

private fun jmpsBytes(fileOffset: Int): ByteArray {
    val a = fileOffset + 0x80000
    return byteArrayOf(0xFA.toByte(), (a shr 16).toByte(), a.toByte(), (a shr 8).toByte())
}

private fun testPlatform(name: String, p: Edc15pFamily.Platform) {
    println("== FastDiagPatch on synthetic $name image")
    val sw = p.Versions[0][0]
    val img = SynthImage(p, sw)
    val orig = img.file.copyOf()

    // ---- compatibility: fingerprint mismatch first, then OK
    val saved = p.DriverFingerprint
    p.DriverFingerprint = "00000000000000000000000000000000"
    val bad = FastDiagPatch.checkCompatibility(orig)
    check(!bad.compatible && bad.reason.contains("the KW1281 driver code differs from the ${p.Name} one"), "fingerprint mismatch reason: ${bad.reason}")
    check(bad.message.startsWith("The open firmware is NOT compatible with the fast diag patch.\n\n"), "NOT compatible popup")
    p.DriverFingerprint = saved
    val good = FastDiagPatch.checkCompatibility(orig)
    check(good.compatible && good.platform === p, "compatible $name")
    eq(good.label, p.Versions[0][1] + " SW " + sw, "label")
    eq(good.message, "Firmware: " + good.label + " — compatible.", "compat message")
    eq(Edc15pFamily.label(orig), good.label, "Edc15pFamily.label")
    check(Edc15pFamily.tryOf(orig) === p, "tryOf")
    eq(Edc15pFamily.codeBlocks(orig).map { it.Window }, listOf(0x50000, 0x60000), "used codeblocks")
    // other software / wrong size
    val other = orig.copyOf(); "1037999999".forEachIndexed { i, c -> other[Edc15pFamily.SwOffset + i] = c.code.toByte() }
    val oc = FastDiagPatch.checkCompatibility(other)
    check(!oc.compatible && oc.reason.startsWith("software 1037999999 is not supported:"), "unsupported SW reason")
    check(Edc15pFamily.tryOf(ByteArray(1000)) == null, "short file")
    expectIAE("size", "not a 512 KB EDC15 file") { Edc15pFamily.of(ByteArray(1000)) }

    // ---- assembler bytes against the independent reference
    val vars = testVars()
    eq(hexOf(FastDiagPatch.assemble(vars, p)), PatchSelfTestData.asm[name]!!, "$name assemble")
    eq(hexOf(FastDiagPatch.assembleStream(vars, false, p)), PatchSelfTestData.stream[name]!!, "$name assembleStream")
    eq(hexOf(FastDiagPatch.assembleStream(vars, true, p)), PatchSelfTestData.streamContinuous[name]!!, "$name assembleStream continuous")

    // ---- plan with vars: the exact change list
    val plan = FastDiagPatch.plan(orig, vars, false)
    eq(plan.size, 8, "change count")
    val asm = FastDiagPatch.assemble(vars, p)
    val stream = FastDiagPatch.assembleStream(vars, false, p)
    val hook = p.c(0x296A2)
    val sHook = p.c(0x3141E)
    val sCode = p.c(0x4BF00)
    eq(plan[0].Offset, hook, "hook offset"); eq(plan[0].Name, "fast diag hook (groups 96, 97)", "hook name")
    check(plan[0].After.contentEquals(jmpsBytes(p.GroupCode)), "hook JMPS bytes")
    check(plan[0].Before.contentEquals(byteArrayOf(0x47, 0xFC.toByte(), 0x7D, 0x00)), "hook Before")
    eq(plan[1].Offset, p.GroupCode, "routine offset"); eq(plan[1].Name, "fast diag routine (6 variables)", "routine name")
    check(plan[1].After.contentEquals(asm), "routine bytes")
    eq(plan[2].Offset, sHook, "stream hook offset"); check(plan[2].After.contentEquals(jmpsBytes(sCode)), "stream hook bytes")
    eq(plan[2].Name, "fast group streaming hook (KW1281 TX state 5)", "stream hook name")
    eq(plan[3].Offset, sCode, "stream code offset"); check(plan[3].After.contentEquals(stream), "stream bytes")
    eq(plan[3].Name, "fast group streaming routine (no complement wait for groups 96, 97)", "stream name")
    for (c in plan) check(c.Before.contentEquals(orig.copyOfRange(c.Offset, c.Offset + c.After.size)), "Before of ${c.Name}")
    for (k in 0 until 2) {
        val t = img.tables[k]
        val a = plan[4 + 2 * k]; val b = plan[5 + 2 * k]
        eq(a.Offset, t + 6, "byte wait offset cb${k + 1}"); check(a.After.contentEquals(byteArrayOf(0, 0)), "byte wait after")
        eq(a.Name, "KW1281 wait before each byte, codeblock ${k + 1} 8 -> 0 ms", "byte wait name")
        eq(b.Offset, t + 10, "block wait offset cb${k + 1}"); check(b.After.contentEquals(byteArrayOf(2, 0)), "block wait after")
        eq(b.Name, "KW1281 wait before the answer block, codeblock ${k + 1} 24 -> 2 ms", "block wait name")
    }
    // continuous naming
    val planC = FastDiagPatch.plan(orig, vars, true)
    eq(planC[3].Name, "fast group streaming routine (no complement wait for groups 96, 97), continuous", "continuous name")
    check(planC[3].After.contentEquals(FastDiagPatch.assembleStream(vars, true, p)), "continuous bytes")
    check(planC[3].After.size > stream.size, "continuous is longer")

    // ---- apply in place: only the planned ranges change
    val work = orig.copyOf()
    val res = FastDiagPatch.applyPatch(work, vars, false, "test.bin", "fastdiag_vars.txt")
    check(res.success && res.checksumRequired, "applyPatch success: ${res.message}")
    check(res.message.startsWith("Fast diag patch written (8 changes)."), "apply message: ${res.message}")
    check(res.message.contains("Live logger: put 96, 97 in Groups."), "live logger hint")
    val covered = BooleanArray(work.size)
    for (c in plan) { for (i in c.After.indices) covered[c.Offset + i] = true; check(work.copyOfRange(c.Offset, c.Offset + c.After.size).contentEquals(c.After), "applied ${c.Name}") }
    for (i in work.indices) if (!covered[i]) check(work[i] == orig[i], "byte 0x${Integer.toHexString(i)} changed outside the plan")
    // the patched file is still recognised (hooks are outside the fingerprint ranges)
    check(Edc15pFamily.tryOf(work) === p, "patched file still recognised")

    // ---- re-applying / double patch / unexpected bytes
    expectIAE("already hooked", "the fast diag hook is already in this file") { FastDiagPatch.plan(work, vars) }
    val res2 = FastDiagPatch.applyPatch(work.copyOf(), vars, false, "test.bin")
    check(!res2.success && res2.message.startsWith("Cannot patch test.bin:\nthe fast diag hook is already in this file"), "popup text for double patch")
    expectIAE("timing already patched", "nothing to change: the KW1281 timing is already patched") { FastDiagPatch.plan(work, null) }
    val bad1 = orig.copyOf(); bad1[hook] = 0x11
    expectIAE("hook modified", "unexpected bytes at the hook 0x") { FastDiagPatch.plan(bad1, vars) }
    val bad2 = orig.copyOf(); bad2[p.GroupCode + 3] = 0x00
    expectIAE("filler used", "is not free (0xC3) filler") { FastDiagPatch.plan(bad2, vars) }
    val bad3 = orig.copyOf(); bad3[sHook + 2] = 0x00
    expectIAE("stream hook modified", "unexpected bytes at the KW1281 TX state 5 0x") { FastDiagPatch.plan(bad3, vars) }
    val bad4 = orig.copyOf(); bad4[img.tables[0] + 6] = 9
    expectIAE("timing stock changed", "KW1281 wait before each byte, codeblock 1: 9 at 0x") { FastDiagPatch.plan(bad4, null) }
    val bad5 = orig.copyOf(); bad5[img.tables[1]] = 0
    expectIAE("timing table missing", "KW1281 timing table not found at 0x") { FastDiagPatch.plan(bad5, null) }
    expectIAE("no variable", "no variable to stream") { FastDiagPatch.plan(orig, FastDiagVars(listOf(0x60), emptyList())) }
    // C# order: P.R(address) is evaluated before the odd-word check, so on a translated platform an unmapped odd address fails there first
    expectIAE("odd word", if (p.Identity) "is odd (C166 trap)" else "has no known equivalent in the ${p.Name} program") {
        FastDiagPatch.assemble(FastDiagVars(listOf(0x60), listOf(FastDiagVar(0x60, 0xF94B, true))), p)
    }
    expectIAE("outside RAM", "is outside RAM 0xC000-0xFDFF") { FastDiagPatch.assemble(FastDiagVars(listOf(0x60), listOf(FastDiagVar(0x60, 0x1000, false))), p) }
    expectIAE("too many bytes", "data bytes, at most 40") {
        FastDiagPatch.assemble(FastDiagVars(listOf(0x60), List(21) { FastDiagVar(0x60, 0xF94A, true) }), p)
    }
    check(!orig.contentEquals(work) && img.file.contentEquals(orig), "original untouched by planning")

    // ---- removal restores the original, byte for byte
    val rp = FastDiagPatch.removalPlan(work)
    eq(rp.size, 2 + 1 + 4, "removal change count (2 hooks + routines + 4 timing words)")
    eq(rp[0].Name, "fast diag hook removed (original instruction back)", "removal name 0")
    eq(rp[1].Name, "fast group streaming hook (KW1281 TX state 5) removed (original instruction back)", "removal name 1")
    eq(rp[2].Name, "fast diag routines removed (0xC3 filler back)", "removal name 2")
    eq(rp[2].Offset, p.GroupCode, "routine removal starts at the routine"); eq(rp[2].After.size, sCode + stream.size - 1 - p.GroupCode + 1, "routine removal covers up to the end of the stream code")
    val rem = FastDiagPatch.removePatch(work, "test.bin")
    check(rem.success && rem.checksumRequired, "removePatch success: ${rem.message}")
    check(rem.message.startsWith("Fast diag patch removed (7 changes)."), "remove message: ${rem.message}")
    check(work.contentEquals(orig), "removal restores the original image exactly")
    expectIAE("nothing to remove", "no fast diag patch in this file: it is already original at every patch point") { FastDiagPatch.removalPlan(work) }
    val rem2 = FastDiagPatch.removePatch(work, "test.bin")
    check(!rem2.success && rem2.message.startsWith("Cannot remove the patch from test.bin:\nno fast diag patch"), "remove popup when original")

    // ---- continuous patch also removes cleanly
    val w2 = orig.copyOf()
    FastDiagPatch.applyTo(w2, FastDiagPatch.plan(w2, vars, true))
    check(!w2.contentEquals(orig), "continuous applied")
    FastDiagPatch.applyTo(w2, FastDiagPatch.removalPlan(w2))
    check(w2.contentEquals(orig), "continuous removal restores the original")

    // ---- timing only
    val w3 = orig.copyOf()
    val tp = FastDiagPatch.plan(w3, null)
    eq(tp.size, 4, "timing-only change count")
    FastDiagPatch.applyTo(w3, tp)
    var diffs = 0
    for (i in w3.indices) if (w3[i] != orig[i]) diffs++
    eq(diffs, 4, "timing-only byte diffs (per codeblock 08 00 -> 00 00 and 18 00 -> 02 00: one byte each)")
    eq(w3.u16le(img.tables[0] + 6), 0, "wait 0"); eq(w3.u16le(img.tables[0] + 10), 2, "wait 2")
    eq(w3.u16le(img.tables[1] + 6), 0, "wait 0 cb2"); eq(w3.u16le(img.tables[1] + 10), 2, "wait 2 cb2")
    FastDiagPatch.applyTo(w3, FastDiagPatch.removalPlan(w3))
    check(w3.contentEquals(orig), "timing-only removal restores the original")
    // a timing table value above stock refuses removal
    val w4 = w3.copyOf(); w4[img.tables[0] + 6] = 30
    expectIAE("removal above stock", "expected at most 8") { FastDiagPatch.removalPlan(w4) }

    // ---- dropped 38400 test patch (S0BG 0x0C) is put back to 0x33
    val w5 = orig.copyOf(); val o0 = p.c(0x3009E); val o1 = p.c(0x314E4); w5[o0] = 0x0C; w5[o1] = 0x0C
    val bp = FastDiagPatch.removalPlan(w5)
    eq(bp.size, 2, "baud change count"); eq(bp[0].Name, "KW1281 baud 38400 -> 9600 (S0BG 0x0C -> 0x33)", "baud name")
    eq(bp[0].Offset, o0, "baud offset"); check(bp[0].After.contentEquals(byteArrayOf(0x33)), "baud after")
    FastDiagPatch.applyTo(w5, bp); check(w5.contentEquals(orig), "baud restored")
    val w6 = orig.copyOf(); w6[o0] = 0x44
    expectIAE("unknown baud", "unexpected KW1281 baud setting 0x44 at 0x") { FastDiagPatch.removalPlan(w6) }
    val w7 = orig.copyOf(); w7[o0 - 2] = 0
    expectIAE("baud opcode", "unexpected bytes at the KW1281 baud setting 0x") { FastDiagPatch.removalPlan(w7) }
    // removal of a hook that is not ours
    val w8 = orig.copyOf(); w8[hook] = 0x11
    expectIAE("foreign hook", "not the fast diag patch") { FastDiagPatch.removalPlan(w8) }

    // ---- suiteBytes swaps words
    check(FastDiagPatch.suiteBytes(byteArrayOf(1, 2, 3, 4, 5)).contentEquals(byteArrayOf(2, 1, 4, 3, 0)), "suiteBytes")
    eq(FastDiagPatch.groupList(vars), "96, 97", "groupList")
    println("   OK: $name (${plan.size} changes, routine ${asm.size} B, stream ${stream.size} B)")
}

private fun testFamilyTables() {
    println("== Edc15pFamily tables")
    eq(Edc15pFamily.Platforms.size, 4, "platforms")
    eq(Edc15pFamily.EP.Versions.size, 45, "EP versions"); eq(Edc15pFamily.LA.Versions.size, 36, "LA versions")
    eq(Edc15pFamily.KE.Versions.size, 7, "KE versions"); eq(Edc15pFamily.HQ.Versions.size, 7, "HQ versions")
    eq(Edc15pFamily.EP.r(0x1234), 0x1234, "EP identity R"); eq(Edc15pFamily.LA.r(0xF94A), 0xF94A, "LA R")
    eq(Edc15pFamily.LA.r(0xCF5E), 0xCF9A, "LA TX buffer"); eq(Edc15pFamily.LA.c(0x296A2), 0x2A812, "LA hook")
    eq(Edc15pFamily.KE.c(0x296A2), 0x2A13E, "KE hook"); eq(Edc15pFamily.HQ.c(0x296A2), 0x296E0, "HQ hook")
    check(Edc15pFamily.LA.hasRam(0xD650) && !Edc15pFamily.LA.hasRam(0x1) && Edc15pFamily.EP.hasRam(0x1), "hasRam")
    expectIAE("unmapped ram", "has no known equivalent in the 038906019LA program") { Edc15pFamily.LA.r(0x0001) }
    expectIAE("unmapped code", "code 0x00001 (038906019EP) has no known equivalent") { Edc15pFamily.LA.c(0x1) }
    // BitOp: EP BCLR FD50.3 = (3<<4|0xE, (0xFD50-0xFD00)/2) = 3E 28 ; KE maps the bit to FD52.11 -> (11<<4|0xE)=BE, (0xFD52-0xFD00)/2 = 29
    check(Edc15pFamily.EP.bitOp(0x0E, 0xFD50, 3).contentEquals(byteArrayOf(0x3E, 0x28)), "EP BCLR FD50.3")
    check(Edc15pFamily.EP.bitOp(0x0F, 0xFD50, 3).contentEquals(byteArrayOf(0x3F, 0x28)), "EP BSET FD50.3")
    check(Edc15pFamily.KE.bitOp(0x0E, 0xFD50, 3).contentEquals(byteArrayOf(0xBE.toByte(), 0x29)), "KE BCLR FD50.3 -> FD52.11")
    check(Edc15pFamily.LA.bitOp(0x0E, 0xFD50, 3).contentEquals(byteArrayOf(0x3E, 0x2A)), "LA BCLR FD54.3")
    println("   OK")
}

private fun symbol(name: String, cb: Int, addr: Long, len: Int, xAddr: Int, xLen: Int, yAddr: Int, yLen: Int): SymbolHelper {
    val s = SymbolHelper()
    s.Varname = name; s.CodeBlock = cb; s.Flash_start_address = addr; s.Length = len
    s.X_axis_address = xAddr; s.X_axis_length = xLen; s.Y_axis_address = yAddr; s.Y_axis_length = yLen
    return s
}

private fun testHotStart() {
    println("== HotStartFix")
    val file = ByteArray(0x1000)
    val rnd = Random(7); rnd.nextBytes(file)
    val syms = SymbolCollection()
    // codeblock 2: (1) at 0x100 (len 24 bytes = 12 words, x axis 3 words at 0x200, y axis 4 words at 0x210); (2) at 0x300 / 0x400 / 0x410
    syms.add(symbol("Start IQ (1) [codeblock 2]", 2, 0x100, 24, 0x200, 3, 0x210, 4))
    syms.add(symbol("Start IQ (2) [codeblock 2]", 2, 0x300, 24, 0x400, 3, 0x410, 4))
    // codeblock 1: only (1): no pair
    syms.add(symbol("Start IQ (1) [codeblock 1]", 1, 0x500, 24, 0x520, 3, 0x530, 4))
    // codeblock 3: pair already identical
    syms.add(symbol("Start IQ (1) [codeblock 3]", 3, 0x600, 24, 0x620, 3, 0x630, 4))
    syms.add(symbol("Start IQ (2) [codeblock 3]", 3, 0x700, 24, 0x720, 3, 0x730, 4))
    System.arraycopy(file, 0x600, file, 0x700, 24); System.arraycopy(file, 0x620, file, 0x720, 6); System.arraycopy(file, 0x630, file, 0x730, 8)
    syms.add(symbol("Something else", 2, 0x800, 4, 0x810, 1, 0x820, 1))

    val pairs = HotStartFix.pairs(file, syms)
    eq(pairs.map { it.CodeBlock }, listOf(2, 3), "pair codeblocks")
    check(!pairs[0].AlreadySame && pairs[1].AlreadySame, "AlreadySame flags")
    val writes = HotStartFix.plan(file, pairs)
    eq(writes.size, 3, "write count")
    eq(writes[0].Name, "Start IQ (1) [codeblock 2]", "write 0 name"); eq(writes[0].Address, 0x100, "write 0 address"); eq(writes[0].Raw.size, 12, "write 0 words")
    eq(writes[1].Name, "Start IQ (1) [codeblock 2] X axis", "write 1"); eq(writes[1].Address, 0x200, "x addr"); eq(writes[1].Raw.size, 3, "x words")
    eq(writes[2].Name, "Start IQ (1) [codeblock 2] Y axis", "write 2"); eq(writes[2].Address, 0x210, "y addr"); eq(writes[2].Raw.size, 4, "y words")
    eq(writes[0].Raw[0].toInt() and 0xFFFF, file.u16le(0x300), "little-endian word 0")
    val work = file.copyOf()
    val res = HotStartFix.apply(work, syms)
    check(res.success && res.checksumRequired && !res.nothingToChange, "apply: ${res.message}")
    check(res.message.contains("  Start IQ (1) [codeblock 3]  (already the same, skipped)"), "skipped line")
    check(res.message.contains("Start IQ (1) now equals Start IQ (2)."), "done text")
    for (i in 0 until 24) check(work[0x100 + i] == file[0x300 + i], "values copied $i")
    for (i in 0 until 6) check(work[0x200 + i] == file[0x400 + i], "x axis copied")
    for (i in 0 until 8) check(work[0x210 + i] == file[0x410 + i], "y axis copied")
    var changed = 0; for (i in work.indices) if (work[i] != file[i]) changed++
    check(changed <= 24 + 6 + 8, "nothing else changed ($changed)")
    // second run: everything identical
    val res2 = HotStartFix.apply(work, syms)
    check(res2.success && res2.nothingToChange && !res2.checksumRequired && res2.message.endsWith("\nNothing to change."), "second run: ${res2.message}")
    // size mismatch
    val syms2 = SymbolCollection()
    syms2.add(symbol("Start IQ (1) [codeblock 2]", 2, 0x100, 24, 0x200, 3, 0x210, 4))
    syms2.add(symbol("Start IQ (2) [codeblock 2]", 2, 0x300, 22, 0x400, 3, 0x410, 4))
    expectIAE("size", "codeblock 2: Start IQ (1) and (2) do not have the same size") { HotStartFix.pairs(file, syms2) }
    check(HotStartFix.apply(file.copyOf(), syms2).message.startsWith("Cannot fix the hot start: codeblock 2:"), "popup text")
    expectIAE("none", "no Start IQ (1) / (2) maps found") { HotStartFix.pairs(file, SymbolCollection()) }
    // outside the file
    val syms3 = SymbolCollection()
    syms3.add(symbol("Start IQ (1) [codeblock 2]", 2, 0x100, 24, 0x200, 3, 0x210, 4))
    syms3.add(symbol("Start IQ (2) [codeblock 2]", 2, 0xFF8, 24, 0x400, 3, 0x410, 4))
    // pairs() compares bytes until the first difference (random data: immediately), so the bounds check is plan()'s
    expectIAE("outside", "Start IQ (1) [codeblock 2] is outside the file") { HotStartFix.plan(file, HotStartFix.pairs(file, syms3)) }
    println("   OK")
}

private fun testHiddenMaps() {
    println("== HiddenMaps")
    eq(HiddenMaps.baseName("Injector duration 03 [codeblock 2, manual]"), "Injector duration 03", "baseName")
    eq(HiddenMaps.baseName("Start IQ (1)  [codeblock 1]  "), "Start IQ (1)", "baseName spaces")
    eq(HiddenMaps.baseName("No suffix"), "No suffix", "baseName none")
    eq(HiddenMaps.baseName(null), "", "baseName null")
    val defaults = HiddenMaps.loadDefaults()
    check(defaults.size > 200, "defaults loaded from the classpath resource: ${defaults.size}")
    eq(defaults[0], "(fakemap)", "first default"); check(defaults.contains("Acceleration limitation map (mrwBdn_KF)"), "default content")
    check(defaults.toSet().size == defaults.size, "defaults are unique")
    eq(HiddenMaps.load(null), defaults, "no saved value -> defaults")
    eq(HiddenMaps.load(emptyList()), emptyList<String>(), "empty saved list wins over defaults")
    eq(HiddenMaps.load(listOf(" a ", "", "a", "b")), listOf("a", "b"), "load cleans")
    // OrdinalIgnoreCase: '_' (0x5F) sorts AFTER letters (upper-cased comparison), unlike String.CASE_INSENSITIVE_ORDER
    eq(HiddenMaps.save(listOf("b", "a_x", "aB", "A")), listOf("A", "aB", "a_x", "b"), "save sort order")
    val s1 = symbol("Injector duration 03 [codeblock 2, manual]", 2, 0, 2, 0, 1, 0, 1)
    val s2 = symbol("Injector duration 03 [codeblock 1]", 1, 0, 2, 0, 1, 0, 1)
    val s3 = symbol("Boost target", 2, 0, 2, 0, 1, 0, 1)
    val hidden = HiddenMaps.hide(listOf("zzz"), listOf(s1, s2, s3))
    eq(hidden, listOf("Boost target", "Injector duration 03", "zzz"), "hide")
    check(HiddenMaps.isHidden(s1, hidden) && HiddenMaps.isHidden(s2, hidden) && HiddenMaps.isHidden(s3, hidden), "isHidden")
    check(!HiddenMaps.isHidden(symbol("Other", 1, 0, 2, 0, 1, 0, 1), hidden) && !HiddenMaps.isHidden(null, hidden) && !HiddenMaps.isHidden(s1, emptyList()), "not hidden")
    val cand = HiddenMaps.editCandidates(listOf("zzz", "Boost target"), listOf(s1, s2, s3))
    eq(cand, listOf("Boost target", "Injector duration 03", "zzz"), "edit candidates")
    eq(HiddenMaps.filterCandidates(cand, " INJECTOR "), listOf("Injector duration 03"), "filter")
    eq(HiddenMaps.filterCandidates(cand, ""), cand, "empty filter")
    check(HiddenMaps.applyEdit(listOf("zzz", "Boost target"), listOf("Boost target", "zzz")) == null, "unchanged edit returns null")
    eq(HiddenMaps.applyEdit(listOf("zzz"), listOf("zzz", "Boost target")), listOf("Boost target", "zzz"), "changed edit")
    println("   OK (${defaults.size} default names)")
}

private fun testVin() {
    println("== VINDecoder")
    val d = VINDecoder()
    // WVW ZZZ 1K Z 4 B 002803 : pos5 'Z' (no engine text), pos6-7 "1K" = Golf V/Jetta V platform A5, pos9 '4' = 2004, pos10 'B' = Bruxelles
    val a = d.decodeVINNumber("WVWZZZ1KZ4B002803")
    check(a.Valid, "valid"); eq(a.Concern, "VAG", "concern"); eq(a.Make, "Volkswagen", "make"); eq(a.Model, "Golf V/Jetta V", "model")
    eq(a.Platform, "A5", "platform"); eq(a.Makeyear, 2004, "year"); eq(a.PlantInfo, "Bruxelles", "plant"); eq(a.EngineType, "", "engine")
    val lower = d.decodeVINNumber("wvwzzz1kz4b002803")
    eq(lower.Model, a.Model, "lower-case input"); check(lower.Valid, "lower valid")
    // Audi A4 B6, plant Ingolstadt, 2004, not WVW
    val b = d.decodeVINNumber("WAUZZZ8E24A123456")
    eq(b.Make, "Audi", "audi make"); eq(b.Model, "A4/S4/RS4", "audi model"); eq(b.Platform, "B6", "audi platform")
    eq(b.Makeyear, 2004, "audi year"); eq(b.PlantInfo, "Ingolstadt", "audi plant"); eq(b.Concern, "", "audi concern")
    // Skoda Octavia (1Z), plant 'T' = Skoda, year '7' = 2007
    val c = d.decodeVINNumber("TMBZZZ1Z47T123456")
    eq(c.Make, "Skoda", "skoda make"); eq(c.Model, "Octavia", "skoda model"); eq(c.Platform, "", "skoda platform"); eq(c.Makeyear, 2007, "skoda year"); eq(c.PlantInfo, "Skoda", "skoda plant")
    // engine letter F, Golf IV (1J) A4, year 'Y' = 2000, plant 'W' = Wolfsburg
    val e = d.decodeVINNumber("WVWZZF1JZYW123456")
    eq(e.EngineType, "2nd lowest output diesel engine (1.6/1.9L TD/TDI)", "engine"); eq(e.Model, "Golf IV/Bora/Jetta IV", "golf iv"); eq(e.Platform, "A4", "golf iv platform")
    eq(e.Makeyear, 2000, "year Y"); eq(e.PlantInfo, "Wolfsburg", "Wolfsburg")
    // special characters of the tables
    eq(d.decodeVINNumber("WAUZZZ8BZ4K123456").Model, "Coupé", "Coupe"); eq(d.decodeVINNumber("WAUZZZ8BZ4K123456").PlantInfo, "Osnabrück", "Osnabrueck")
    // wrong length: Valid = false and everything empty
    val x = d.decodeVINNumber("WVWZZZ1K")
    check(!x.Valid && x.Model == "" && x.Makeyear == 0 && x.PlantInfo == "", "short VIN")
    // unknown model code / year / plant letters give empty / 0
    val u = d.decodeVINNumber("WVWZZZQQZ0IAAAAAA")
    check(u.Valid && u.Model == "" && u.Make == "" && u.Makeyear == 0 && u.PlantInfo == "", "unknown codes")
    println("   OK")
}

fun main() {
    testFamilyTables()
    testPlatform("EP", Edc15pFamily.EP)
    testPlatform("LA", Edc15pFamily.LA)
    testPlatform("KE", Edc15pFamily.KE)
    testPlatform("HQ", Edc15pFamily.HQ)
    testHotStart()
    testHiddenMaps()
    testVin()
    println("ALL PATCH SELFTESTS PASSED")
}
