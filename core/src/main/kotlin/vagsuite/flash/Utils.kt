package vagsuite.flash

import vagsuite.util.hex2
import vagsuite.util.u8
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale

/** C# `(byte result, bool carry)` tuple returned by [Utils.RightRotate]/[Utils.LeftRotate]/[Utils.SubtractWithCarry]. */
data class ByteCarry(val result: Int, val carry: Boolean) {
    /** Tuple-style aliases (`Item1`/`Item2`). */
    val first: Int get() = result
    val second: Boolean get() = carry
}

/** Port of kw1281/Utils.cs. `byte` values are Ints 0..255, `ushort` Int, `uint` Long. */
object Utils {
    fun Dump(bytes: Iterable<Byte>): String {
        val sb = StringBuilder()
        for (b in bytes) {
            sb.append(' ').append(hex2(b.toInt()))
        }
        return sb.toString()
    }

    fun Dump(bytes: ByteArray): String = Dump(bytes.asIterable())

    // TODO: Merge with Dump()
    fun DumpBytes(bytes: Iterable<Byte>): String {
        val sb = StringBuilder()
        for (b in bytes) {
            sb.append('$').append(hex2(b.toInt())).append(' ')
        }
        return sb.toString()
    }

    fun DumpBytes(bytes: ByteArray): String = DumpBytes(bytes.asIterable())

    fun DumpDecimal(bytes: Iterable<Byte>): String {
        val sb = StringBuilder()
        for (b in bytes) {
            sb.append(' ').append(String.format(Locale.ROOT, "%03d", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun DumpDecimal(bytes: ByteArray): String = DumpDecimal(bytes.asIterable())

    fun DumpAscii(bytes: Iterable<Byte>): String {
        val sb = StringBuilder()
        for (b in bytes) {
            sb.append((b.toInt() and 0xFF).toChar())
        }
        return sb.toString()
    }

    fun DumpAscii(bytes: ByteArray): String = DumpAscii(bytes.asIterable())

    fun DumpMixedContent(content: Iterable<Byte>): String {
        var mode = '?'
        val sb = StringBuilder()
        for (bb in content) {
            val b = bb.toInt() and 0xFF
            if (b in 32..126) {
                if (mode == 'X') {
                    sb.append(' ')
                }
                mode = 'A'

                sb.append(b.toChar())
            } else {
                if (mode != '?') {
                    sb.append(' ')
                }
                mode = 'X'

                sb.append('$').append(hex2(b))
            }
        }
        return sb.toString()
    }

    fun DumpMixedContent(content: ByteArray): String = DumpMixedContent(content.asIterable())

    /** C# `uint.Parse` with `$`/`0x` hex prefixes. Throws NumberFormatException (C# FormatException/OverflowException). */
    fun ParseUint(numberString: String): Long {
        val number: Long = if (numberString.startsWith("$")) {
            parseUintDigits(numberString.substring(1), 16)
        } else if (numberString.lowercase().startsWith("0x")) {
            parseUintDigits(numberString.substring(2), 16)
        } else {
            parseUintDigits(numberString, 10)
        }

        return number
    }

    private fun parseUintDigits(text: String, radix: Int): Long {
        val s = text.trim()
        val digits = if (radix == 10 && s.startsWith("+")) s.substring(1) else s
        if (digits.isEmpty() || !digits.all { Character.digit(it, radix) >= 0 }) {
            throw NumberFormatException("Input string was not in a correct format.")
        }
        val v = java.math.BigInteger(digits, radix)
        if (v.bitLength() > 32) {
            throw NumberFormatException("Value was either too large or too small for a UInt32.")
        }
        return v.toLong()
    }

    /**
     * Utils.ParseUint that returns null instead of throwing on a non-numeric token -- used to tell
     * a numeric argument (e.g. an EEPROM START address) from a filename when scanning args.
     * PORT: C# `bool TryParseUint(string, out uint)` -> nullable result.
     */
    fun TryParseUint(s: String): Long? {
        return try {
            ParseUint(s)
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** Little-Endian */
    fun GetShort(buf: ByteArray, offset: Int): Int {
        return (buf.u8(offset) + buf.u8(offset + 1) * 256) and 0xFFFF
    }

    /** Big-Endian version of GetShort */
    fun GetShortBE(buf: ByteArray, offset: Int): Int {
        return (buf.u8(offset) * 256 + buf.u8(offset + 1)) and 0xFFFF
    }

    /** Little-Endian Binary Coded Decimal */
    fun GetBcd(buf: ByteArray, offset: Int): Int {
        val binary = GetShort(buf, offset)

        val bcd =
            (
                (binary shr 12) * 1000 +
                ((binary shr 8) and 0x0F) * 100 +
                ((binary shr 4) and 0x0F) * 10 +
                (binary and 0x0F)
            ) and 0xFFFF

        return bcd
    }

    /** Little-Endian */
    fun GetBytes(value: Long): ByteArray {
        var v = value and 0xFFFFFFFFL
        val bytes = ByteArray(4)

        bytes[0] = (v and 0xFF).toByte()
        v = v ushr 8
        bytes[1] = (v and 0xFF).toByte()
        v = v ushr 8
        bytes[2] = (v and 0xFF).toByte()
        v = v ushr 8
        bytes[3] = (v and 0xFF).toByte()

        return bytes
    }

    /** Rotate a byte right. */
    fun RightRotate(value: Int, carry: Boolean): ByteCarry {
        val newCarry = (value and 0x01) != 0
        return if (carry) {
            ByteCarry(((value and 0xFF) shr 1) or 0x80, newCarry)
        } else {
            ByteCarry((value and 0xFF) shr 1, newCarry)
        }
    }

    /** Left-Rotate a value. */
    fun LeftRotate(value: Int, carry: Boolean): ByteCarry {
        val newCarry = (value and 0x80) != 0
        return if (carry) {
            ByteCarry(((value shl 1) or 0x01) and 0xFF, newCarry)
        } else {
            ByteCarry((value shl 1) and 0xFF, newCarry)
        }
    }

    fun SubtractWithCarry(minuend: Int, subtrahend: Int, carry: Boolean): ByteCarry {
        val result = minuend - subtrahend - (if (carry) 0 else 1)
        val newCarry = !(result < 0)

        return ByteCarry(result and 0xFF, newCarry)
    }

    fun AdjustParity(b: Int, evenParity: Boolean): Int {
        var parity = !evenParity // XORed with each bit to calculate parity bit

        for (i in 0 until 7) {
            val bit = ((b shr i) and 1) == 1
            parity = parity xor bit
        }

        return if (parity) {
            (b or 0x80) and 0xFF
        } else {
            b and 0x7F
        }
    }

    /**
     * PORT: C# creates the file itself (`File.Create(fileName, ...)`); this overload does the same with a
     * FileOutputStream. See the [OutputStream] overload for the actual loop.
     */
    fun WriteDump(
        readBlock: (Long, Int) -> MutableList<Byte>?,
        startAddr: Long,
        length: Long,
        maxReadLength: Int,
        fileName: String
    ) {
        FileOutputStream(fileName).use { fs ->
            WriteDump(readBlock, startAddr, length, maxReadLength, fs)
        }
    }

    /** PORT: stream-based variant of WriteDump so callers without file access (Android) can pass any sink. */
    fun WriteDump(
        readBlock: (Long, Int) -> MutableList<Byte>?,
        startAddr: Long,
        length: Long,
        maxReadLength: Int,
        fs: OutputStream
    ) {
        var succeeded = true

        var addr = startAddr
        while (addr < (startAddr + length)) {
            val readLength = minOf(startAddr + length - addr, maxReadLength.toLong()).toInt() and 0xFF
            var blockBytes: MutableList<Byte> = readBlock(addr, readLength) ?: ArrayList()
            if (blockBytes.size < readLength) {
                Log.WriteLine(
                    "Failed to read block at address \$${String.format(Locale.ROOT, "%04X", addr)} " +
                    "(got ${blockBytes.size}/$readLength bytes). Replacing with 0."
                )
                for (i in 0 until (readLength - blockBytes.size)) blockBytes.add(0)
                succeeded = false
            } else if (blockBytes.size > readLength) {
                Log.WriteLine(
                    "Warning: Address 0x${String.format(Locale.ROOT, "%06X", addr)}: " +
                    "Read ${blockBytes.size} bytes but expected $readLength."
                )
                blockBytes = ArrayList(blockBytes.subList(0, readLength))
            }

            fs.write(blockBytes.toByteArray(), 0, blockBytes.size)
            fs.flush()
            addr += maxReadLength
        }

        if (!succeeded) {
            Log.WriteLine()
            Log.WriteLine("**********************************************************************")
            Log.WriteLine("*** Warning: Some bytes could not be read and were replaced with 0 ***")
            Log.WriteLine("**********************************************************************")
            Log.WriteLine()
        }
    }

    fun LoadDump(
        writeBlock: (Int, MutableList<Byte>) -> Boolean,
        startAddr: Long, bytes: ByteArray, maxWriteLength: Long
    ) {
        var succeeded = true
        val length = bytes.size
        var addr = startAddr
        while (addr < (startAddr + length)) {
            val writeLength = (minOf(startAddr + length - addr, maxWriteLength).toInt()) and 0xFF
            val from = (addr - startAddr).toInt()
            val chunk = ArrayList<Byte>()
            for (i in from until minOf(bytes.size, from + writeLength)) chunk.add(bytes[i])
            if (!writeBlock((addr and 0xFFFF).toInt(), chunk)) {
                succeeded = false
            }
            addr += maxWriteLength
        }

        if (!succeeded) {
            Log.WriteLine("Write failed. You should probably try again.")
        }
    }

    /** Returns the first line of the controller identification info. */
    fun FirstIdentLine(ecuInfo: ControllerInfo): String {
        return ecuInfo.Text.split(System.lineSeparator()).first()
    }

    /** C# `FindLastIndexOf(List<byte>, ReadOnlySpan<byte>)`: index of the last occurrence of [value], or null. */
    fun FindLastIndexOf(source: List<Byte>, value: ByteArray): Int? {
        if (value.isEmpty()) {
            return null
        }

        var ix = source.size - value.size
        while (ix >= 0) {
            var match = true
            for (j in value.indices) {
                if (source[ix + j] != value[j]) {
                    match = false
                    break
                }
            }
            if (match) return ix
            ix--
        }
        return null
    }
}
