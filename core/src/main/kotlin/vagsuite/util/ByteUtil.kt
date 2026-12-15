package vagsuite.util

import java.util.Locale

/** Unsigned byte read: replaces C# `allBytes[i]` (a byte compared/combined as 0..255). */
fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF

/** Little-endian unsigned 16-bit read at byte offset [i] (EDC15 data words are little endian). */
fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)

/** Big-endian unsigned 16-bit read. */
fun ByteArray.u16be(i: Int): Int = (u8(i) shl 8) or u8(i + 1)

fun ByteArray.putU16le(i: Int, v: Int) { this[i] = (v and 0xFF).toByte(); this[i + 1] = ((v shr 8) and 0xFF).toByte() }

/** Builds a ByteArray from ints (0..255 allowed): replaces C# `new byte[] { 0x45, 0xFF, ... }`. */
fun bytesOf(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

/** C# `x.ToString("X2")` etc. */
fun hex2(v: Int): String = String.format(Locale.ROOT, "%02X", v and 0xFF)
fun hex4(v: Int): String = String.format(Locale.ROOT, "%04X", v and 0xFFFF)
fun hex8(v: Long): String = String.format(Locale.ROOT, "%08X", v)
fun hex8(v: Int): String = String.format(Locale.ROOT, "%08X", v)

fun ByteArray.toHex(sep: String = " "): String = joinToString(sep) { hex2(it.toInt()) }

/** ASCII decode of [len] bytes at [offset] (C#: Encoding.ASCII.GetString(bytes, offset, len)); >127 becomes '?'. */
fun asciiString(b: ByteArray, offset: Int, len: Int): String {
    val sb = StringBuilder(len)
    for (i in offset until minOf(b.size, offset + len)) {
        val c = b.u8(i)
        sb.append(if (c < 128) c.toChar() else '?')
    }
    return sb.toString()
}
