package vagsuite.patch

import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.util.u16le

/**
 * Hot start fix: Start IQ (1) asks for 0 mg once the engine is warm, so it is replaced by
 * Start IQ (2), values and both axes, in every codeblock that has the pair.
 *
 * The image is the 512 KB file in FILE order (the bytes as read from the .bin).
 * C# `ArgumentException` is [IllegalArgumentException]. After [applyTo] / [apply] the CALLER must re-run the
 * EDC15P checksum correction (Edc15pChecksum): this class never touches checksums.
 */
object HotStartFix {
    const val MapName = "Start IQ ("

    class Pair {
        var CodeBlock: Int = 0
        /** Start IQ (2). */
        var Source: SymbolHelper? = null
        /** Start IQ (1). */
        var Target: SymbolHelper? = null
        var AlreadySame: Boolean = false
    }

    /**
     * One block of bytes to write: little-endian int16 values at an address.
     * PORT: field-for-field equal to the C# `DurationExtrapolator.Write` (name, address, raw), declared here so this
     * file only depends on the shared base; the caller may map it to the calc area's own `Write` type.
     */
    class Write {
        var Name: String = ""
        var Address: Int = 0
        var Raw: ShortArray = ShortArray(0)
    }

    /** Result of [apply]: the C# confirmation list, then the final popup text. */
    data class FixResult(
        val success: Boolean,
        /** True when every pair was already identical (C#: "Nothing to change."). */
        val nothingToChange: Boolean,
        val pairs: List<Pair>,
        val writes: List<Write>,
        /** The C# ask / failure / done text. */
        val message: String,
        /** True when the image was changed: the caller must re-run the checksum correction. */
        val checksumRequired: Boolean
    )

    private fun find(symbols: SymbolCollection, cb: Int, number: Int): SymbolHelper? {
        for (sh in symbols)
            if (sh.CodeBlock == cb && sh.Varname.startsWith(MapName + number + ")")) return sh
        return null
    }

    /** The Start IQ (2) -> (1) pairs per codeblock, checked to have the same size. */
    fun pairs(file: ByteArray, symbols: SymbolCollection): MutableList<Pair> {
        val blocks = ArrayList<Int>()
        for (sh in symbols)
            if (sh.Varname.startsWith(MapName) && !blocks.contains(sh.CodeBlock)) blocks.add(sh.CodeBlock)
        blocks.sort()
        val pairs = ArrayList<Pair>()
        for (cb in blocks) {
            val one = find(symbols, cb, 1)
            val two = find(symbols, cb, 2)
            if (one == null || two == null) continue
            if (one.Length != two.Length || one.X_axis_length != two.X_axis_length || one.Y_axis_length != two.Y_axis_length)
                throw IllegalArgumentException("codeblock " + cb + ": Start IQ (1) and (2) do not have the same size")
            val p = Pair()
            p.CodeBlock = cb
            p.Source = two
            p.Target = one
            p.AlreadySame = same(file, two.Flash_start_address.toInt(), one.Flash_start_address.toInt(), two.Length)
                && same(file, two.X_axis_address, one.X_axis_address, 2 * two.X_axis_length)
                && same(file, two.Y_axis_address, one.Y_axis_address, 2 * two.Y_axis_length)
            pairs.add(p)
        }
        if (pairs.size == 0) throw IllegalArgumentException("no Start IQ (1) / (2) maps found")
        return pairs
    }

    /** What to write: Start IQ (2)'s values and axes at Start IQ (1)'s addresses. */
    fun plan(file: ByteArray, pairs: List<Pair>): MutableList<Write> {
        val writes = ArrayList<Write>()
        for (p in pairs) {
            if (p.AlreadySame) continue
            val src = p.Source!!
            val tgt = p.Target!!
            writes.add(copy(file, tgt.Varname, src.Flash_start_address.toInt(), tgt.Flash_start_address.toInt(), src.Length / 2))
            writes.add(copy(file, tgt.Varname + " X axis", src.X_axis_address, tgt.X_axis_address, src.X_axis_length))
            writes.add(copy(file, tgt.Varname + " Y axis", src.Y_axis_address, tgt.Y_axis_address, src.Y_axis_length))
        }
        return writes
    }

    /** Writes the planned blocks into the image (in place, little-endian): C# `DurationExtrapolator.ApplyTo`. */
    fun applyTo(file: ByteArray, writes: Iterable<Write>) {
        for (w in writes)
            for (i in w.Raw.indices) {
                val v = w.Raw[i].toInt() and 0xFFFF
                file[w.Address + 2 * i] = (v and 0xFF).toByte()
                file[w.Address + 2 * i + 1] = (v shr 8).toByte()
            }
    }

    /**
     * The whole "Fix hotstart" action on an in-memory image: [pairs] + [plan] + [applyTo], with the texts of the C#
     * popups. The image is modified in place only when the result is a success with writes. The caller must then
     * re-run the checksum correction (`checksumRequired`).
     */
    fun apply(file: ByteArray, symbols: SymbolCollection): FixResult {
        val found: List<Pair>
        try {
            found = pairs(file, symbols)
        } catch (ex: IllegalArgumentException) {
            return FixResult(false, false, emptyList(), emptyList(), "Cannot fix the hot start: " + (ex.message ?: ""), false)
        }
        val ask = StringBuilder("Copy Start IQ (2) onto Start IQ (1), values and axes:\n\n")
        var any = false
        for (p in found) {
            ask.append("  " + p.Target!!.Varname + (if (p.AlreadySame) "  (already the same, skipped)" else "") + "\n")
            if (!p.AlreadySame) any = true
        }
        if (!any)
            return FixResult(true, true, found, emptyList(), ask.toString() + "\nNothing to change.", false)
        ask.append("\nThe open file is changed; each change is in the transaction log.")

        val writes = plan(file, found)
        applyTo(file, writes)
        // The C# re-reads the written file and compares it with the expected bytes; in memory: check every block landed.
        var same = true
        for (w in writes)
            for (i in w.Raw.indices)
                if (file.u16le(w.Address + 2 * i) != (w.Raw[i].toInt() and 0xFFFF)) same = false
        val done = (if (same) "Start IQ (1) now equals Start IQ (2)." else "WARNING: the file does not read back as planned, check it before use.") +
            "\n\n" + "Checksum not updated here: correct the checksum before flashing." +
            "\nReopen Start IQ (1) to see the new values."
        return FixResult(same, false, found, writes, ask.toString() + "\n\n" + done, true)
    }

    private fun copy(file: ByteArray, name: String, from: Int, to: Int, count: Int): Write {
        if (from < 0 || to < 0 || from + 2 * count > file.size || to + 2 * count > file.size)
            throw IllegalArgumentException(name + " is outside the file")
        val w = Write()
        w.Name = name
        w.Address = to
        w.Raw = ShortArray(count)
        for (i in 0 until count)
            w.Raw[i] = ((file[from + 2 * i].toInt() and 0xFF) or ((file[from + 2 * i + 1].toInt() and 0xFF) shl 8)).toShort()
        return w
    }

    private fun same(file: ByteArray, a: Int, b: Int, length: Int): Boolean {
        for (i in 0 until length) if (file[a + i] != file[b + i]) return false
        return true
    }
}
