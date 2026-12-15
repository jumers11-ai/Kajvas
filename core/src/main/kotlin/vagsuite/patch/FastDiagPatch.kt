package vagsuite.patch

import vagsuite.util.hex2
import vagsuite.util.u16le
import vagsuite.util.u8
import java.util.Locale

/**
 * One variable of a fast group (C#: `FastGroup.Var`, VAGSuite.KLine). Only the three fields the patch needs.
 * The caller builds it from its own K-line `FastGroup` (the vars file, fastdiag_vars.txt).
 */
class FastDiagVar(
    /** Group number 0x56..0x7C (not 0x64). */
    val Group: Int,
    /** RAM address (038906019EP address, 0xC000..0xFDFF). */
    val Address: Int,
    /** true = 16-bit word (even address), false = byte. */
    val Word: Boolean
)

/**
 * The part of the C# `FastGroup` (VAGSuite.KLine) that FastDiagPatch reads: the custom group numbers (file order)
 * and all variables (file order). C# `vars.Numbers` is a `List<byte>`; here plain 0..255 ints.
 */
class FastDiagVars(val Numbers: List<Int>, val Vars: List<FastDiagVar>) {
    fun varsOf(group: Int): List<FastDiagVar> = Vars.filter { it.Group == group }
}

/**
 * "Fast diag" patch for the EDC15P 038906019EP, SW 1037362631 (A4 1.9 TDI, SG 1442), from rea-edc15p
 * (tools/make_fastdiag_patch.py + make_kwtiming_patch.py, tested on the bench 2026-12-03):
 *   1. KW1281 group 96 (the vars file) answers one E7 block of up to 40 raw RAM bytes:
 *      hook at file 0x296A2 (CMPB RL6,#0x7D -> JMPS 0x0C,0x9D40), code at file 0x49D40 in the 0xC3 filler.
 *   1b. Option C: their answer blocks are streamed without waiting for the tester's complements
 *      (hook at file 0x3141E, code at 0x4BF00). The live logger detects it. Option 2: up to 2 bytes
 *      per 2 ms tick through the ASC0 transmit buffer (1 byte per tick if S0TBIR never sets).
 *      Option 3 (continuous, optional): after a fast-group answer the ECU takes the same request again
 *      by itself, 31 answers out of 32; needs this suite's live logger (Kw1281Session).
 *   2. KW1281 byte pacing (calibration, 3 codeblocks): wait before each byte 8 -> 0 (file 0x530B6...),
 *      wait before the ECU's answer block 24 -> 2 (file 0x530BA...). 3.4 -> 8.2 groups/s on the bench.
 * Every patch point is checked against the original bytes first; any other software is refused.
 * Offsets and RAM here are the EP ones; on the 038906019LA family Edc15pFamily.LA translates them: same KW1281 driver
 * with its RAM shifted by 0x0A (hooks 0x2A812 / 0x31C22, TX buffer CF9A, timing table [CB+0x140A] = 0x31EE), group
 * routine at 0x4AA00, and the vars file (EP addresses) mapped variable by variable (Edc15pFamily.LA.r).
 *
 * IMPORTANT: checksums are not touched here: the CALLER MUST RE-RUN THE EDC15P CHECKSUM CORRECTION
 * (Edc15pChecksum) on the image after [applyTo] / [applyPatch] / [removePatch] and before flashing.
 *
 * The image is the 512 KB file in FILE order. [Change] offsets are file offsets. C# `ArgumentException` is
 * [IllegalArgumentException]; the `tryXxx` / `applyPatch` / `removePatch` wrappers turn it into a result with the
 * text of the C# message box.
 */
object FastDiagPatch {
    const val Base = 0x080000
    // EP offsets; Edc15pFamily.Platform translates them (P.c / P.r) for the LA, KE and HQ families.
    const val HookOffset = 0x296A2
    const val CodeOffset = 0x49D40            // EP; Platform.GroupCode per program
    private const val FreeEnd = 0x4BFFA                       // end of the 0xC3 filler run (exclusive)
    private val HookOriginal: ByteArray = byteArrayOf(0x47, 0xFC.toByte(), 0x7D, 0x00)   // CMPB RL6,#0x7D
    // KW1281 timing table of each codeblock: [CB+0x13EA] (EP; P.r(0x13EA) = 0x140A in the LA), 0x30B0 in the EP.
    private const val ByteWait = 6
    private const val BlockWait = 10            // table offsets: +6 = 8 ms, +0x0A = 24 ms
    const val NewByteWait = 0
    const val NewBlockWait = 2
    // Option C (rea-edc15p make_optionc_patch.py, bench 2026-12-03: group 96 7.5 -> 12.5 reads/s): the
    // answer block of a fast group goes out one byte per 2 ms tick without waiting for the tester's
    // complements. Hook on the TX state 5 entry (MOV R2,0x13EA) of the KW1281 driver.
    const val StreamHookOffset = 0x3141E     // phys 0x0B141E
    const val StreamCodeOffset = 0x4BF00     // phys 0x0CBF00, C3 filler
    private fun streamHookOriginal(p: Edc15pFamily.Platform): ByteArray = op(0xF2, 0xF2, p.r(0x13EA))   // MOV R2,0x13EA
    private const val StreamWait = 32                      // option 2: S0TBIR polls before giving up the 2nd byte

    class Change {
        var Name: String = ""
        var Offset: Int = 0
        var Before: ByteArray = ByteArray(0)
        var After: ByteArray = ByteArray(0)
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Result objects (what the C# message boxes of frmMain.Extras.cs showed)

    /** Result of [checkCompatibility]: `message` is the C# "compatible / NOT compatible" popup text. */
    data class CompatibilityResult(
        val compatible: Boolean,
        /** "038906019EP SW 1037362631" style label when compatible, else null. */
        val label: String?,
        /** The platform when compatible. */
        val platform: Edc15pFamily.Platform?,
        /** Reason (the C# ArgumentException text) when not compatible, else "". */
        val reason: String,
        val message: String
    )

    /** Result of [tryPlan] / [tryRemovalPlan]. On failure `message` is the C# "Cannot patch ..." text and `changes` is empty. */
    data class PlanResult(
        val success: Boolean,
        val changes: List<Change>,
        /** Failure text; on success the confirmation text the C# showed before writing ("Patch x (label):\n\n  0x... ..."). */
        val message: String
    )

    /** Result of [applyPatch] / [removePatch]. The image has been modified in place when `success` is true. */
    data class PatchResult(
        val success: Boolean,
        val changes: List<Change>,
        /** The text of the final C# popup, or the failure text. */
        val message: String,
        /** Always true on success: the caller must re-run the EDC15P checksum correction on the image. */
        val checksumRequired: Boolean
    )

    /** The up-front compatibility check of "Tools > Fast diag patch" (C#: `try { Edc15pFamily.Of(before); } catch ...`). */
    fun checkCompatibility(file: ByteArray): CompatibilityResult {
        try {
            val p = Edc15pFamily.of(file)
            val label = Edc15pFamily.label(file)
            return CompatibilityResult(true, label, p, "", "Firmware: " + label + " — compatible.")
        } catch (ex: IllegalArgumentException) {
            val reason = ex.message ?: ""
            return CompatibilityResult(false, null, null, reason,
                "The open firmware is NOT compatible with the fast diag patch.\n\n" + reason
                    + "\n\nOpen a supported EDC15 file (see the hint on the Fast diag patch button).")
        }
    }

    /**
     * [plan] wrapped like the C# caller: never throws for the "refused" cases. [fileName] is only used in the texts.
     * `message` on success is the confirmation text (list of changes), on failure "Cannot patch <file>:\n<reason>".
     */
    fun tryPlan(file: ByteArray, vars: FastDiagVars?, continuous: Boolean = false, fileName: String = "", varsFileName: String = "the vars file"): PlanResult {
        val plan: List<Change>
        try { plan = plan(file, vars, continuous) }
        catch (ex: IllegalArgumentException) {
            return PlanResult(false, emptyList(), "Cannot patch " + fileName + ":\n" + (ex.message ?: ""))
        }
        val ask = StringBuilder()
        ask.append("Patch " + fileName + " (" + Edc15pFamily.label(file) + "):\n")
        ask.append("\n")
        for (c in plan) ask.append("  0x" + fmt5(c.Offset) + "  " + c.After.size + " B  " + c.Name + "\n")
        ask.append("\n")
        if (vars != null)
            ask.append("Groups " + groupList(vars) + " stream the " + vars.Vars.size + " variables of " + varsFileName + " (keep this file: the live logger decodes with it).\n")
        ask.append("Keep the original bin to flash back. First test engine off, ignition on.\n")
        ask.append("\n")
        ask.append("The open file is changed; each change is in the transaction log.")
        return PlanResult(true, plan, ask.toString())
    }

    /**
     * Plans and applies the patch IN PLACE on [file] (C# `Plan` + the writes + `ApplyTo`). On success the caller must
     * re-run the checksum correction. On failure the image is untouched.
     */
    fun applyPatch(file: ByteArray, vars: FastDiagVars?, continuous: Boolean = false, fileName: String = "", varsFileName: String = "the vars file"): PatchResult {
        val pr = tryPlan(file, vars, continuous, fileName, varsFileName)
        if (!pr.success) return PatchResult(false, emptyList(), pr.message, false)
        applyTo(file, pr.changes)
        // The C# re-reads the file and compares it with the expected bytes; the in-memory equivalent is to check every change landed.
        var same = true
        for (c in pr.changes) if (!same(file, c.Offset, c.After)) same = false
        val done = (if (same) "Fast diag patch written (" + pr.changes.size + " changes)." else "WARNING: the file does not read back as planned, do not flash it.") +
            "\n\n" + "Checksum not updated here: correct the checksum before flashing (ECU write offers it)." +
            (if (vars != null) "\n\nLive logger: put " + groupList(vars) + " in Groups." else "")
        return PatchResult(same, pr.changes, done, true)
    }

    /** [removalPlan] wrapped like the C# caller; on success `message` is the confirmation text, on failure "Cannot remove the patch from <file>:\n<reason>". */
    fun tryRemovalPlan(file: ByteArray, fileName: String = ""): PlanResult {
        val plan: List<Change>
        try { plan = removalPlan(file) }
        catch (ex: IllegalArgumentException) {
            return PlanResult(false, emptyList(), "Cannot remove the patch from " + fileName + ":\n" + (ex.message ?: ""))
        }
        val ask = StringBuilder()
        ask.append("Put the original bytes back in " + fileName + ":\n")
        ask.append("\n")
        for (c in plan) ask.append("  0x" + fmt5(c.Offset) + "  " + c.After.size + " B  " + c.Name + "\n")
        ask.append("\n")
        ask.append("The open file is changed; each change is in the transaction log.")
        return PlanResult(true, plan, ask.toString())
    }

    /**
     * Plans and applies the removal IN PLACE on [file] ("Tools > Remove fast diag patch"). On success the caller must
     * re-run the checksum correction. On failure the image is untouched.
     */
    fun removePatch(file: ByteArray, fileName: String = ""): PatchResult {
        val pr = tryRemovalPlan(file, fileName)
        if (!pr.success) return PatchResult(false, emptyList(), pr.message, false)
        applyTo(file, pr.changes)
        var same = true
        for (c in pr.changes) if (!same(file, c.Offset, c.After)) same = false
        val done = (if (same) "Fast diag patch removed (" + pr.changes.size + " changes)." else "WARNING: the file does not read back as planned, do not flash it.") +
            "\n\n" + "Checksum not updated here: correct the checksum before flashing (ECU write offers it)."
        return PatchResult(same, pr.changes, done, true)
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Faithful port of the C# static methods

    /**
     * The changes for this file, or throws IllegalArgumentException with the reason (other software,
     * already patched, bad vars file). An already applied timing change is skipped, not an error.
     * vars = null: KW1281 timing only (6 calibration bytes, no code added).
     * continuous = option 3 (fast-group answers repeat without requests, see [assembleStream]).
     */
    fun plan(file: ByteArray, vars: FastDiagVars?, continuous: Boolean = false): MutableList<Change> {
        val p = Edc15pFamily.of(file)
        if (vars != null && vars.Vars.size == 0) throw IllegalArgumentException("no variable to stream")

        val changes = ArrayList<Change>()
        if (vars != null) {
            val hook = p.c(HookOffset)
            val codeOffset = p.GroupCode
            val streamHook = p.c(StreamHookOffset)
            val streamCode = p.c(StreamCodeOffset)
            val hookNew = jmpsTo(codeOffset)
            if (same(file, hook, hookNew))
                throw IllegalArgumentException("the fast diag hook is already in this file")
            if (!same(file, hook, HookOriginal))
                throw IllegalArgumentException("unexpected bytes at the hook 0x" + fmt5(hook) + ": not the original software")
            val code = assemble(vars, p)
            if (codeOffset + code.size > FreeEnd) throw IllegalArgumentException("routine too long")
            for (i in code.indices)
                if (file.u8(codeOffset + i) != 0xC3) throw IllegalArgumentException("the routine area 0x" + fmt5(codeOffset) + " is not free (0xC3) filler")
            changes.add(make(file, "fast diag hook (groups " + groupList(vars) + ")", hook, hookNew))
            changes.add(make(file, "fast diag routine (" + vars.Vars.size + " variables)", codeOffset, code))

            val stream = assembleStream(vars, continuous, p)
            if (!same(file, streamHook, streamHookOriginal(p)))
                throw IllegalArgumentException("unexpected bytes at the KW1281 TX state 5 0x" + fmt5(streamHook) + ": not the original software")
            if (codeOffset + code.size > streamCode) throw IllegalArgumentException("fast diag routine overlaps the stream hook")
            for (i in stream.indices)
                if (file.u8(streamCode + i) != 0xC3) throw IllegalArgumentException("the stream hook area 0x" + fmt5(streamCode) + " is not free (0xC3) filler")
            changes.add(make(file, "fast group streaming hook (KW1281 TX state 5)", streamHook, jmpsTo(streamCode)))
            changes.add(make(file, "fast group streaming routine (no complement wait for groups " + groupList(vars) + ")"
                + (if (continuous) ", continuous" else ""), streamCode, stream))
            if (streamCode + stream.size > FreeEnd) throw IllegalArgumentException("stream routine too long")
        }

        var cb = 1
        for (t in tableOffsets(file, p)) {
            if (t < 0) { cb++; continue }
            addWord(file, changes, "KW1281 wait before each byte, codeblock " + cb, t + ByteWait, 8, NewByteWait)
            addWord(file, changes, "KW1281 wait before the answer block, codeblock " + cb, t + BlockWait, 24, NewBlockWait)
            cb++
        }
        if (changes.size == 0) throw IllegalArgumentException("nothing to change: the KW1281 timing is already patched")
        return changes
    }

    /** The KW1281 timing table of each codeblock window ([CB + P.r(0x13EA)]: 0x30B0 in the EP, 0x31EE in the LA),
     *  -1 for an unused (0xC3) codeblock; IllegalArgumentException when a table does not start with 200, 18. */
    private fun tableOffsets(file: ByteArray, p: Edc15pFamily.Platform): IntArray {
        val r = IntArray(Edc15pFamily.Windows.size)
        for (i in r.indices) {
            val w = Edc15pFamily.Windows[i]
            val ptr = word(file, w + p.r(0x13EA))
            if (Edc15pFamily.empty(file, w) && ptr == 0xC3C3) { r[i] = -1; continue }
            val t = w + (ptr and 0x3FFF)
            if (ptr >= 0x4000 || word(file, t) != 200 || word(file, t + 2) != 18)
                throw IllegalArgumentException("KW1281 timing table not found at 0x" + fmt5(t))
            r[i] = t
        }
        return r
    }

    /** The 4 MOV S0BG,#imm of the KW1281 driver (EP file 0x3009E...): 0x33 = 9600 stock, 0x0C = the
     *  dropped "option B" 38400 test patch. */
    private val KwBaudOffsets = intArrayOf(0x3009E, 0x301B6, 0x30ED2, 0x314E4)

    /**
     * The changes that put back the original bytes of every fast diag patch point found in this file
     * (routines and hooks, option C, KW1281 timing, and the dropped 38400 test): on a patched copy of
     * the original software the result equals the original, checksums apart (the caller corrects them).
     * Throws IllegalArgumentException for other software, a hook that is not ours, or nothing to remove.
     */
    fun removalPlan(file: ByteArray): MutableList<Change> {
        val p = Edc15pFamily.of(file)
        val codeOffset = p.GroupCode

        val changes = ArrayList<Change>()
        restoreHook(file, changes, "fast diag hook", p.c(HookOffset), HookOriginal, codeOffset)
        restoreHook(file, changes, "fast group streaming hook (KW1281 TX state 5)", p.c(StreamHookOffset), streamHookOriginal(p), p.c(StreamCodeOffset))

        // Both routines live in the 0xC3 filler [GroupCode, FreeEnd) of the original (checked on the ORI).
        var first = -1
        var last = -1
        for (i in codeOffset until FreeEnd)
            if (file.u8(i) != 0xC3) { if (first < 0) first = i; last = i }
        if (first >= 0) {
            val fill = ByteArray(last - first + 1)
            for (i in fill.indices) fill[i] = 0xC3.toByte()
            changes.add(make(file, "fast diag routines removed (0xC3 filler back)", first, fill))
        }

        var cb = 1
        for (t in tableOffsets(file, p)) {
            if (t < 0) { cb++; continue }
            restoreWord(file, changes, "KW1281 wait before each byte, codeblock " + cb, t + ByteWait, 8)
            restoreWord(file, changes, "KW1281 wait before the answer block, codeblock " + cb, t + BlockWait, 24)
            cb++
        }

        for (ep in KwBaudOffsets) {
            val o = p.c(ep)
            if (file.u8(o - 2) != 0xE6 || file.u8(o - 1) != 0x5A || file.u8(o + 1) != 0x00)
                throw IllegalArgumentException("unexpected bytes at the KW1281 baud setting 0x" + fmt5(o))
            if (file.u8(o) == 0x0C) changes.add(make(file, "KW1281 baud 38400 -> 9600 (S0BG 0x0C -> 0x33)", o, byteArrayOf(0x33)))
            else if (file.u8(o) != 0x33) throw IllegalArgumentException("unexpected KW1281 baud setting 0x" + hex2(file.u8(o)) + " at 0x" + fmt5(o))
        }

        if (changes.size == 0) throw IllegalArgumentException("no fast diag patch in this file: it is already original at every patch point")
        return changes
    }

    private fun restoreHook(file: ByteArray, changes: MutableList<Change>, name: String, offset: Int, original: ByteArray, codeOffset: Int) {
        if (same(file, offset, original)) return
        if (!same(file, offset, jmpsTo(codeOffset)))
            throw IllegalArgumentException("unexpected bytes at the " + name + " 0x" + fmt5(offset) + ": not the fast diag patch")
        changes.add(make(file, name + " removed (original instruction back)", offset, original.copyOf()))
    }

    private fun restoreWord(file: ByteArray, changes: MutableList<Change>, name: String, offset: Int, stock: Int) {
        val now = word(file, offset)
        if (now == stock) return
        if (now > stock) throw IllegalArgumentException(name + ": " + now + " at 0x" + fmt5(offset) + ", expected at most " + stock)
        changes.add(make(file, name + " " + now + " -> " + stock + " ms", offset, byteArrayOf(stock.toByte(), (stock shr 8).toByte())))
    }

    private fun addWord(file: ByteArray, changes: MutableList<Change>, name: String, offset: Int, stock: Int, value: Int) {
        val now = word(file, offset)
        if (now == value) return                      // already done
        if (now != stock) throw IllegalArgumentException(name + ": " + now + " at 0x" + fmt5(offset) + ", expected " + stock)
        changes.add(make(file, name + " " + stock + " -> " + value + " ms", offset, byteArrayOf(value.toByte(), (value shr 8).toByte())))
    }

    /**
     * The C166 routine (same bytes as rea-edc15p make_fastdiag_patch.py): a dispatch that compares RL6 with
     * each custom group (CMPB + JMPR cc_Z), the displaced CMPB RL6,#0x7D and the jump back, then one
     * stream block per group (copy its RAM variables to the TX buffer, set length and title E7).
     * The routine for the program of platform [p]: the vars file holds 038906019EP addresses, p.r translates them.
     */
    fun assemble(vars: FastDiagVars, p: Edc15pFamily.Platform = Edc15pFamily.EP): ByteArray {
        val groups = vars.Numbers
        val starts = IntArray(groups.size)
        var c = FdBuf()
        for (pass in 0 until 2) {
            c = FdBuf()
            for (i in groups.indices) {
                c.add(byteArrayOf(0x47, 0xFC.toByte(), groups[i].toByte(), 0x00))         // CMPB RL6,#group
                val rel = (starts[i] - (c.count + 2)) / 2
                if (pass == 1 && (rel < -128 || rel > 127)) throw IllegalArgumentException("routine too long (JMPR range)")
                c.add(byteArrayOf(0x2D, rel.toByte()))                     // JMPR cc_Z,stream
            }
            c.add(HookOriginal)                                           // CMPB RL6,#0x7D (displaced)
            c.add(jmpsTo(p.c(0x296A6)))                                   // back to the original flow
            for (i in groups.indices) {
                starts[i] = c.count
                c.add(op(0xF2, 0xF5, p.r(0xCF5E)))              // stream: MOV R5,0xCF5E (TX buffer)
                var off = 3
                for (v in vars.varsOf(groups[i])) {
                    if (v.Address < 0xC000 || v.Address > 0xFDFF) throw IllegalArgumentException("0x" + String.format(Locale.ROOT, "%04X", v.Address) + " is outside RAM 0xC000-0xFDFF")
                    val va = p.r(v.Address)
                    if (v.Word) {
                        if ((v.Address and 1) != 0) throw IllegalArgumentException("word 0x" + String.format(Locale.ROOT, "%04X", v.Address) + " is odd (C166 trap)")
                        c.add(byteArrayOf(0xF2.toByte(), 0xF4.toByte(), va.toByte(), (va shr 8).toByte()))   // MOV R4,addr
                        c.add(byteArrayOf(0xE4.toByte(), 0x85.toByte(), off.toByte(), 0x00))                           // MOVB [R5+#off],RL4
                        c.add(byteArrayOf(0xE4.toByte(), 0x95.toByte(), (off + 1).toByte(), 0x00))                     // MOVB [R5+#off+1],RH4
                        off += 2
                    } else {
                        c.add(byteArrayOf(0xF3.toByte(), 0xF8.toByte(), va.toByte(), (va shr 8).toByte()))   // MOVB RL4,addr
                        c.add(byteArrayOf(0xE4.toByte(), 0x85.toByte(), off.toByte(), 0x00))
                        off += 1
                    }
                }
                if (off - 3 > 40) throw IllegalArgumentException("group " + groups[i] + ": " + (off - 3) + " data bytes, at most 40")
                c.add(byteArrayOf(0xE7.toByte(), 0xF8.toByte(), off.toByte(), 0x00))        // MOVB RL4,#len
                c.add(byteArrayOf(0xB9.toByte(), 0x85.toByte()))                          // MOVB [R5],RL4
                c.add(byteArrayOf(0xE7.toByte(), 0xF8.toByte(), 0xE7.toByte(), 0x00))              // MOVB RL4,#0xE7 (title)
                c.add(byteArrayOf(0xE4.toByte(), 0x85.toByte(), 0x02, 0x00))              // MOVB [R5+#2],RL4
                c.add(jmpsTo(p.c(0x296F4)))                               // original epilogue
            }
        }
        if (c.count % 2 != 0) throw IllegalStateException("odd routine length")
        return c.toByteArray()
    }

    /**
     * Option C routine with option 2 (same bytes as make_optionc_patch.py --stream2): when the request
     * being answered is a group read (title 0x29, [[0xCF62]-1]) of a fast group ([[0xCF62]]), run the TX
     * state 3 code (0x0B13D6-0x0B1408: next byte, no complement wait) inline, then send a 2nd byte in
     * the same tick if S0TBIR (S0TBIC.7, ESFR 0xF19C under EXTR) shows S0TBUF free within a bounded wait.
     * The last 2 bytes before the ETX and the ETX go out alone. Otherwise replay MOV R2,0x13EA and go
     * back to 0x0B1422. Emulated in rea-edc15p tools/test_optionc2.py.
     *
     * continuous (option 3, same bytes as make_optionc_patch.py --continuous): at the end of a fast-group
     * answer, unless (answer counter &amp; 0x3E) == 0, write the request "04 cnt+1 29 group 03" into the RX
     * buffer 0xE3FE and set the KW1281 driver as after a completed reception (0x0B12D0-0x0B130C):
     * the application answers again with no tester byte. Every 32nd answer ends normally.
     * Emulated in rea-edc15p tools/test_optionc3.py (same RAM as a real reception).
     */
    fun assembleStream(vars: FastDiagVars, continuous: Boolean = false, p: Edc15pFamily.Platform = Edc15pFamily.EP): ByteArray {
        val hookOriginal = streamHookOriginal(p)
        val c = FdBuf()
        c.add(op(0xF2, 0xF0, p.r(0xCF62)))                 // MOV R0,0xCF62
        c.add(bytesI(0xF4, 0x20, 0xFF, 0xFF))                 // MOVB RL1,[R0+#-1] (title)
        c.add(bytesI(0x47, 0xF2, 0x29, 0x00))                 // CMPB RL1,#0x29
        val jnz = c.count; c.add(bytesI(0x3D, 0x00))          // JMPR cc_NZ,normal
        c.add(bytesI(0xA9, 0x20))                             // MOVB RL1,[R0] (group)
        val jz = ArrayList<Int>()
        for (g in vars.Numbers) {
            c.add(byteArrayOf(0x47, 0xF2.toByte(), g.toByte(), 0x00))                // CMPB RL1,#group
            jz.add(c.count); c.add(bytesI(0x2D, 0x00))        // JMPR cc_Z,fast
        }
        val normal = c.count
        c.add(hookOriginal)                                          // MOV R2,0x13EA (displaced)
        c.add(jmpsTo(p.c(0x31422)))                                  // back to the state 5 code
        val fast = c.count
        c.add(hookOriginal)                                          // fast: MOV R2,0x13EA (= 0x0B13D6)
        c.add(bytesI(0xD4, 0x12, 0x06, 0x00))                 // MOV R1,[R2+#6] (byte wait)
        c.add(op(0x42, 0xF1, p.r(0xE3FA)))                 // CMP R1,0xE3FA
        val jExit = c.count; c.add(bytesI(0xED, 0x00))        // JMPR cc_UGT,exit
        c.add(bytesI(0xE0, 0x10))                             // MOV R0,#1
        c.add(op(0x04, 0xF0, p.r(0xE564)))                 // ADD 0xE564,R0 (next byte)
        c.add(op(0xF6, 0x8E, p.r(0xE3FA)))                 // MOV 0xE3FA,ZEROS
        c.add(bytesI(0xE1, 0x50))                             // MOVB RL0,#5
        c.add(op(0xF7, 0xF0, p.r(0xE569)))                 // MOVB 0xE569,RL0 (state 5)
        c.add(p.bitOp(0x0E, 0xFD50, 3))                                                // BCLR FD50.3
        c.add(op(0xF2, 0xF1, p.r(0xE564)))                 // MOV R1,0xE564
        c.add(bytesI(0xD1, 0x80, 0x7E, 0xCE))                 // EXTR #1; BCLR S0TBIC.7
        c.add(bytesI(0xB4, 0x01, 0xB0, 0xFE))                 // MOVB S0TBUF,[R1] (byte 1)
        c.add(op(0xF2, 0xF0, p.r(0xC296)))                 // MOV R0,0xC296 (ETX address)
        c.add(op(0xF6, 0xF0, p.r(0xC4F0)))                 // MOV 0xC4F0,R0
        c.add(bytesI(0x40, 0x10))                             // CMP R1,R0
        val jEnd = c.count; c.add(bytesI(0x9D, 0x00))         // JMPR cc_NC,end (ETX sent)
        c.add(bytesI(0x08, 0x12))                             // ADD R1,#2
        c.add(bytesI(0x40, 0x10))                             // CMP R1,R0
        val jLast = c.count; c.add(bytesI(0x9D, 0x00))        // JMPR cc_NC,restore (last 2 alone)
        c.add(bytesI(0xE6, 0xF2, StreamWait, 0x00))           // MOV R2,#StreamWait
        val w = c.count
        c.add(bytesI(0xD1, 0x80))                             // w: EXTR #1
        val jb = c.count; c.add(bytesI(0x8A, 0xCE, 0x00, 0x70)) // JB S0TBIC.7,send2
        c.add(bytesI(0xA0, 0x02))                             // CMPD1 R2,#0
        val jLoop = c.count; c.add(bytesI(0x3D, 0x00))        // JMPR cc_NZ,w
        val jTimeout = c.count; c.add(bytesI(0x0D, 0x00))     // JMPR cc_UC,restore (1 byte)
        val send2 = c.count
        c.add(bytesI(0xE0, 0x10))                             // send2: MOV R0,#1
        c.add(op(0x04, 0xF0, p.r(0xE564)))                 // ADD 0xE564,R0
        c.add(op(0xF2, 0xF1, p.r(0xE564)))                 // MOV R1,0xE564
        c.add(bytesI(0xD1, 0x80, 0x7E, 0xCE))                 // EXTR #1; BCLR S0TBIC.7
        c.add(bytesI(0xB4, 0x01, 0xB0, 0xFE))                 // MOVB S0TBUF,[R1] (byte 2)
        val restore = c.count
        c.add(op(0xF2, 0xF1, p.r(0xE564)))                 // restore: MOV R1,0xE564
        c.add(op(0xF2, 0xF0, p.r(0xC296)))                 // MOV R0,0xC296
        c.add(hookOriginal)                                          // MOV R2,0x13EA (as state 3 leaves them)
        val exit = c.count
        c.add(jmpsTo(p.c(0x3149C)))                                  // exit: common TX exit
        val end = c.count
        var endNormal = -1
        var jStop = -1
        var jSynth = -1
        if (continuous) {
            c.add(op(0xF3, 0xF0, p.r(0xE4AC)))             // end: MOVB RL0,0xE4AC (answer counter)
            c.add(bytesI(0x67, 0xF0, 0x3E, 0x00))             // ANDB RL0,#0x3E
            jStop = c.count; c.add(bytesI(0x2D, 0x00))        // JMPR cc_Z,endNormal (1 in 32)
            c.add(op(0xF3, 0xF0, p.r(0xE4AC)))             // MOVB RL0,0xE4AC
            c.add(bytesI(0x09, 0x01))                         // ADDB RL0,#1
            c.add(op(0xF7, 0xF0, p.r(0xE3FF)))             // MOVB 0xE3FF,RL0 (request counter)
            c.add(bytesI(0xE1, 0x40))                         // MOVB RL0,#4
            c.add(op(0xF7, 0xF0, p.r(0xE3FE)))             // MOVB 0xE3FE,RL0 (request length)
            c.add(bytesI(0xE1, 0x30))                         // MOVB RL0,#3
            c.add(op(0xF7, 0xF0, p.r(0xE402)))             // MOVB 0xE402,RL0 (request ETX)
            c.add(op(0xF7, 0xF0, p.r(0xE558)))             // MOVB 0xE558,RL0 (last byte received)
            c.add(op(0xF7, 0xF0, p.r(0xF97D)))             // MOVB 0xF97D,RL0 (3 = block received)
            c.add(op(0xE6, 0xF0, p.r(0xE402)))             // MOV R0,#0xE402
            c.add(op(0xF6, 0xF0, p.r(0xE562)))             // MOV 0xE562,R0
            c.add(op(0xF6, 0xF0, p.r(0xF978)))             // MOV 0xF978,R0
            c.add(op(0xF6, 0xF0, p.r(0xF956)))             // MOV 0xF956,R0
            c.add(op(0xF7, 0x8E, p.r(0xE57E)))             // MOVB 0xE57E,ZEROS
            c.add(op(0xF7, 0x8E, p.r(0xE57F)))             // MOVB 0xE57F,ZEROS
            c.add(op(0xF6, 0x8E, p.r(0xE3FA)))             // MOV 0xE3FA,ZEROS
            c.add(bytesI(0xE1, 0x20))                         // MOVB RL0,#2
            c.add(op(0xF7, 0xF0, p.r(0xE56B)))             // MOVB 0xE56B,RL0 (receive mode)
            c.add(bytesI(0xE1, 0x10))                         // MOVB RL0,#1
            c.add(op(0xF7, 0xF0, p.r(0xE568)))             // MOVB 0xE568,RL0 (block complete)
            c.add(p.bitOp(0x0F, 0xFD50, 3))                                            // BSET FD50.3
            jSynth = c.count; c.add(bytesI(0x0D, 0x00))       // JMPR cc_UC,restore
            endNormal = c.count
        }
        c.add(jmpsTo(p.c(0x3140A)))                                  // end of block (state 3)
        c[jnz + 1] = rel(jnz, normal)
        for (j in jz) c[j + 1] = rel(j, fast)
        c[jExit + 1] = rel(jExit, exit)
        c[jEnd + 1] = rel(jEnd, end)
        c[jLast + 1] = rel(jLast, restore)
        c[jb + 2] = rel(jb + 2, send2)                                    // JB: 4 bytes, rel from its end
        c[jLoop + 1] = rel(jLoop, w)
        c[jTimeout + 1] = rel(jTimeout, restore)
        if (continuous) {
            c[jStop + 1] = rel(jStop, endNormal)
            c[jSynth + 1] = rel(jSynth, restore)
        }
        return c.toByteArray()
    }

    private fun rel(at: Int, target: Int): Byte {
        val r = (target - (at + 2)) / 2
        if (r < -128 || r > 127) throw IllegalArgumentException("stream routine too long (JMPR range)")
        return r.toByte()
    }

    /** Writes every change's `After` bytes into the image (in place). The caller must correct the checksums afterwards. */
    fun applyTo(file: ByteArray, changes: Iterable<Change>) {
        for (ch in changes) System.arraycopy(ch.After, 0, file, ch.Offset, ch.After.size)
    }

    /** Bytes as Tools.savedatatobinary takes them for EDC15 files: each word high byte first. */
    fun suiteBytes(fileOrder: ByteArray): ByteArray {
        val b = ByteArray(fileOrder.size)
        var i = 0
        while (i + 1 < b.size) { b[i] = fileOrder[i + 1]; b[i + 1] = fileOrder[i]; i += 2 }
        return b
    }

    fun groupList(vars: FastDiagVars): String {
        val n = ArrayList<String>()
        for (g in vars.Numbers) n.add((g and 0xFF).toString())
        return n.joinToString(", ")
    }

    private fun make(file: ByteArray, name: String, offset: Int, after: ByteArray): Change {
        val ch = Change()
        ch.Name = name
        ch.Offset = offset
        ch.After = after
        ch.Before = ByteArray(after.size)
        System.arraycopy(file, offset, ch.Before, 0, after.size)
        return ch
    }

    private fun jmps(seg: Int, off: Int): ByteArray = byteArrayOf(0xFA.toByte(), seg.toByte(), off.toByte(), (off shr 8).toByte())

    /** JMPS to the code at this file offset. */
    private fun jmpsTo(fileOffset: Int): ByteArray { val a = fileOffset + Base; return jmps(a shr 16, a and 0xFFFF) }

    /** 4-byte instruction op reg word (word little-endian). */
    private fun op(op: Int, reg: Int, word: Int): ByteArray = byteArrayOf(op.toByte(), reg.toByte(), word.toByte(), (word shr 8).toByte())

    private fun bytesI(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun word(f: ByteArray, o: Int): Int = f.u16le(o)

    private fun same(f: ByteArray, o: Int, b: ByteArray): Boolean {
        for (i in b.indices) if (f[o + i] != b[i]) return false
        return true
    }

    /** C# `x.ToString("X5")`. */
    private fun fmt5(x: Int): String = String.format(Locale.ROOT, "%05X", x)
}

/** Growable byte list with the few operations the assembler needs (C# `List<byte>`: Count, AddRange, indexer set). */
private class FdBuf {
    private var data = ByteArray(256)
    var count = 0
        private set

    fun add(b: ByteArray) {
        if (count + b.size > data.size) data = data.copyOf(maxOf(data.size * 2, count + b.size))
        System.arraycopy(b, 0, data, count, b.size)
        count += b.size
    }

    operator fun set(i: Int, v: Byte) { require(i in 0 until count); data[i] = v }

    fun toByteArray(): ByteArray = data.copyOf(count)
}
