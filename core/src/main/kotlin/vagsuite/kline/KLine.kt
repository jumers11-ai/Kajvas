// K-line access to a VAG ECU through a KKL (FTDI "409.1") cable: 5-baud / fast init,
// KW1281 and KWP2000 dialogs, measuring blocks. Read only: no service here writes to the ECU.
// Port of KLine.cs. C# identifiers are kept EXACTLY (PascalCase). A C# `byte` that is a plain number
// (group, formula, address, title, timeout...) is an `Int` 0..255 here; `byte[]` is `ByteArray`.
package vagsuite.kline

import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport
import vagsuite.util.hex2
import vagsuite.util.hex4
import vagsuite.util.u8
import java.io.Closeable
import java.math.BigDecimal
import java.nio.charset.Charset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** C# System.FormatException (thrown by the vars file loader). */
class FormatException(message: String) : RuntimeException(message)

class KLineException(message: String, noAnswer: Boolean = false) : Exception(message) {
    /** True when the ECU stopped answering (link lost), false for a refusal or a bad frame. */
    val NoAnswer: Boolean = noAnswer

    /** True when the 5-baud wake-up got no sync byte 55 (no answer, or another baud rate). */
    var WakeUp: Boolean = false

    /** True when the session is still in step with the ECU (a refused group, a block of another size than
     *  the vars file): the next request can follow. Any other error (cable echo, complement, block end, unexpected
     *  block) leaves the ECU and the PC out of step: the live reader then reconnects. */
    var InSync: Boolean = false

    override val message: String get() = super.message ?: ""

    companion object {
        fun Refusal(message: String): KLineException {
            val e = KLineException(message)
            e.InSync = true
            return e
        }
    }
}

/** Number formatting helpers shared by MeasuredValue and LiveLogWriter (C# Math.Round(x, 3).ToString(Invariant)). */
internal object KLineNum {
    /** C# Math.Round(value, 3): scale, round half to even, scale back. */
    fun Round3(v: Double): Double = Math.rint(v * 1000.0) / 1000.0

    /** C# double.ToString(CultureInfo.InvariantCulture): shortest round-trip digits, no exponent for normal ranges. */
    fun Inv(d: Double): String {
        if (d.isNaN()) return "NaN"
        if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
        if (d == 0.0) return "0"
        return BigDecimal(java.lang.Double.toString(d)).stripTrailingZeros().toPlainString()
    }

    /** C# `(Math.Round(v, 3)).ToString(Invariant)`. */
    fun Round3Str(v: Double): String = Inv(Round3(v))

    val Cp1252: Charset get() = Charset.forName("windows-1252")
}

/** Serial port + cable echo + wake-up. One byte at a time, every byte traced.
 *  Takes an already OPEN [SerialTransport]; [Dispose] closes it, as the C# class closed its SerialPort. */
class KLineLink(private val port: SerialTransport, baud: Int, dtr: Boolean, rts: Boolean) : Closeable {
    private val clockStart = System.nanoTime()
    private var pending = -1

    /** The KKL cable reads back every byte it sends. Detected during the init. */
    var Echo: Boolean = true
    var Trace: ((String) -> Unit)? = null
    var Baud: Int
        get() = port.baudRate
        set(value) { port.baudRate = value }

    init {
        port.baudRate = baud
        port.setParity(Parity.None)
        port.readTimeout = 1000
        port.writeTimeout = 1000
        port.setDtr(dtr)
        port.setRts(rts)
        port.setBreak(false)
        // PORT: timeBeginPeriod(1) (winmm, Windows timer resolution) dropped.
    }

    fun Dispose() {
        // PORT: timeEndPeriod(1) (winmm) dropped.
        try { port.setBreak(false) } catch (e: Exception) { }
        try { port.close() } catch (e: Exception) { }
    }

    override fun close() { Dispose() }

    /** Milliseconds since the link was created (C# Stopwatch). */
    val Now: Double get() = (System.nanoTime() - clockStart) / 1e6

    private fun Log(s: String) {
        val t = Trace
        if (t != null) t(String.format(Locale.ROOT, "%.1f", Now).padStart(9) + "  " + s)
    }

    fun Discard() {
        pending = -1
        port.clearReceiveBuffer()
    }

    /** Like ReadByte, but a timeout returns -1 instead of throwing; otherwise the byte (0..255). */
    fun TryReadByte(timeoutMs: Int): Int {
        if (pending >= 0) { val p = pending; pending = -1; return p }
        port.readTimeout = timeoutMs
        try {
            val b = port.readByte() and 0xFF
            Log("RX " + hex2(b))
            return b
        } catch (e: SerialTimeoutException) {
            Log("RX nothing within $timeoutMs ms")
            return -1
        }
    }

    /** C# `TryReadByte(timeoutMs, out byte b)`: [b] is a one-element holder, set to 0 on a timeout. */
    fun TryReadByte(timeoutMs: Int, b: IntArray): Boolean {
        val r = TryReadByte(timeoutMs)
        if (r < 0) { b[0] = 0; return false }
        b[0] = r
        return true
    }

    /**
     * Czyta [n] bajtów jedną operacją na porcie, zamiast [n] osobnych.
     *
     * To jest jedyne miejsce, w którym da się realnie przyspieszyć KW1281. Sam protokół kosztuje przy 9600
     * bodach około 63 ms na grupę (60 bajtów w obie strony, licząc echo kabla), ale KAŻDY odczyt z przejściówki
     * USB płaci jej opóźnienie: 1 ms przy ustawionym liczniku FTDI, a 16 ms przy domyślnym. Przy sześćdziesięciu
     * odczytach na grupę to różnica między 0,2 a 1,1 sekundy — i to ona, a nie protokół, decyduje o tym, czy
     * wartości zmieniają się płynnie.
     *
     * Kolejność bajtów na magistrali nie zmienia się ani o jotę; zmienia się tylko to, ile razy po nie sięgamy.
     */
    fun ReadBytes(n: Int, timeoutMs: Int): IntArray {
        val out = IntArray(n)
        var i = 0
        if (pending >= 0) { out[0] = pending; pending = -1; i = 1 }
        if (i < n) {
            port.readTimeout = timeoutMs
            val buf = ByteArray(n - i)
            try {
                port.readBytes(buf, n - i)
            } catch (e: SerialTimeoutException) {
                Log("RX timeout ($timeoutMs ms)")
                throw KLineException("no answer from the ECU within $timeoutMs ms", true)
            }
            for (k in buf.indices) out[i + k] = buf[k].toInt() and 0xFF
        }
        if (Trace != null) Log("RX " + out.joinToString("") { hex2(it) })
        return out
    }

    fun ReadByte(timeoutMs: Int): Int {
        if (pending >= 0) { val p = pending; pending = -1; return p }
        port.readTimeout = timeoutMs
        try {
            val b = port.readByte() and 0xFF
            Log("RX " + hex2(b))
            return b
        } catch (e: SerialTimeoutException) {
            Log("RX timeout ($timeoutMs ms)")
            throw KLineException("no answer from the ECU within $timeoutMs ms", true)
        }
    }

    fun WriteByte(b: Int) {
        WriteRaw(b)
        if (!Echo) return
        val e = ReadByte(300)
        if (e != (b and 0xFF)) throw KLineException("cable echo " + hex2(e) + " instead of " + hex2(b))
    }

    /**
     * Wysyła bajt i NIE czyta echa — echo zostaje do odebrania razem z następnym bajtem.
     *
     * Dla wywołującego, który i tak zaraz czeka na odpowiedź, to jeden odczyt zamiast dwóch, a na przejściówce
     * USB każdy odczyt kosztuje osobne opóźnienie. Kto tak wysyła, musi echo odebrać i sprawdzić sam.
     */
    fun WriteRaw(b: Int) {
        Log("TX " + hex2(b))
        port.write(byteArrayOf(b.toByte()), 0, 1)
    }

    /** Writes a whole frame at once, then drains its echo (no round trip per byte). */
    fun WriteFrame(frame: ByteArray) {
        Log("TX " + Hex(frame))
        port.write(frame, 0, frame.size)
        if (!Echo) return
        for (i in frame.indices) {
            val e = ReadByte(300)
            if (e != frame.u8(i)) throw KLineException("cable echo " + hex2(e) + " instead of " + hex2(frame.u8(i)))
        }
    }

    private fun WaitUntil(t: Double) {
        while (true) {
            val left = t - Now
            if (left <= 0) return
            // PORT: Thread.SpinWait(100) -> plain busy loop on the nanoTime clock (Now) for the last 2 ms.
            if (left > 2) Thread.sleep(1)
        }
    }

    fun SpinFor(ms: Double) { WaitUntil(Now + ms) }

    /**
     * ISO 9141 5-baud init: the address goes out at 5 bit/s (7 bits + odd parity) by holding
     * the line low with the break signal. Returns the keyword (1281 = KW1281, 2000..2031 = KWP2000).
     */
    fun SlowInit(address: Int, evenParity: Boolean): Int {
        Log("5-baud init, address " + hex2(address) + (if (evenParity) " even" else " odd") + " parity" + ", port " + port.portName + " at " + port.baudRate)
        port.setBreak(false)
        Sleep(300)                           // W5: line idle before the address

        val bits = ArrayList<Boolean>()      // false = low
        bits.add(false)                      // start bit
        var ones = 0
        for (i in 0 until 7) { val one = ((address shr i) and 1) != 0; bits.add(one); if (one) ones++ }
        bits.add(if (evenParity) ones % 2 == 1 else ones % 2 == 0)   // parity bit: odd -> KW1281, even -> KWP2000 (EDC15)
        var t = Now
        for (one in bits) {
            port.setBreak(!one)
            t += 200
            WaitUntil(t)
        }
        port.setBreak(false)                 // stop bit (200 ms high), the ECU answers 20-300 ms after it
        Sleep(20)
        Discard()                            // bytes read while the line was held low

        var sync: Int
        val deadline = Now + 1200
        while (true) {
            val left = (deadline - Now).toInt()
            if (left <= 0) {
                val e = KLineException("no sync byte at " + port.baudRate + " baud: the ECU did not wake up (ignition on? right COM port? cable DTR/RTS?)")
                e.WakeUp = true
                throw e
            }
            sync = ReadByte(left)
            if (sync != 0x00) break          // late break garbage
        }
        if (sync != 0x55) {
            val e = KLineException("sync byte " + hex2(sync) + " instead of 55: the ECU answers at another speed than "
                + port.baudRate + " (try 9600 / 10400)")
            e.WakeUp = true
            throw e
        }

        val kb1 = ReadByte(500)
        val kb2 = ReadByte(500)
        val keyword = ((kb2 and 0x7F) shl 7) or (kb1 and 0x7F)
        Log("keyword bytes " + hex2(kb1) + " " + hex2(kb2) + " = KW" + keyword)

        Sleep(30)                            // W4: 25-50 ms before the inverted KB2
        val inv = kb2.inv() and 0xFF
        Log("TX " + hex2(inv) + " (inverted KB2)")
        port.write(byteArrayOf(inv.toByte()), 0, 1)
        // The first byte back tells whether the cable echoes.
        val first = ReadByte(1000)
        if (first == inv) { Echo = true; Log("cable echo: yes") }
        else { Echo = false; pending = first; Log("cable echo: no") }

        if (keyword != 1281) {
            // KWP2000 after a 5-baud init: the ECU confirms with the inverted address.
            val a = ReadByte(1000)
            val sent = (address or (if (bits[8]) 0x80 else 0)) and 0xFF   // the address as sent, parity bit included
            if (a != (sent.inv() and 0xFF) && a != (address.inv() and 0xFF))
                throw KLineException("inverted address " + hex2(a) + " instead of " + hex2(sent.inv()))
        }
        return keyword
    }

    /** ISO 14230 fast init: 25 ms low, 25 ms high, then StartCommunication. 10400 baud only. */
    fun FastInitLowHigh() {
        Log("fast init (25 ms low / 25 ms high)")
        port.setBreak(false)
        Sleep(300)
        val t = Now
        port.setBreak(true)
        WaitUntil(t + 25)
        port.setBreak(false)
        Discard()
        WaitUntil(t + 50)
    }

    companion object {
        /** "01 8A 3F" (C# KLineLink.Hex). */
        fun Hex(bytes: ByteArray): String {
            val sb = StringBuilder()
            for (b in bytes) { if (sb.isNotEmpty()) sb.append(' '); sb.append(hex2(b.toInt())) }
            return sb.toString()
        }

        fun Hex(bytes: Iterable<Byte>): String {
            val sb = StringBuilder()
            for (b in bytes) { if (sb.isNotEmpty()) sb.append(' '); sb.append(hex2(b.toInt())) }
            return sb.toString()
        }

        fun Sleep(ms: Int) { Thread.sleep(ms.toLong()) }
    }
}

/** One measuring-block value: formula id and its two bytes, decoded like VCDS.
 *  (C# struct: copy with [copy] where the C# code copies it.) */
data class MeasuredValue(
    var Formula: Int = 0,
    var A: Int = 0,
    var B: Int = 0,
    var Value: Double = 0.0,
    var Unit: String = "",
    var Known: Boolean = false,
    /** Channel name when the value has its own (fast group); null = "ggg.n". */
    var Name: String? = null
) {
    override fun toString(): String {
        if (Known) return KLineNum.Round3Str(Value) + " " + Unit
        return "f" + hex2(Formula) + " " + hex2(A) + " " + hex2(B)
    }

    companion object {
        fun FromTriplets(d: ByteArray, offset: Int): MutableList<MeasuredValue> {
            val list = ArrayList<MeasuredValue>()
            var i = offset
            while (i + 2 < d.size) { list.add(Decode(d.u8(i), d.u8(i + 1), d.u8(i + 2))); i += 3 }
            return list
        }

        fun Decode(f: Int, a: Int, b: Int): MeasuredValue {
            val v = MeasuredValue()
            v.Formula = f; v.A = a; v.B = b; v.Known = true; v.Unit = ""
            when (f) {
                0x01 -> { v.Value = 0.2 * a * b; v.Unit = "/min" }
                0x02 -> { v.Value = a * 0.002 * b; v.Unit = "%" }
                0x03 -> { v.Value = 0.002 * a * b; v.Unit = "deg" }
                0x04 -> { v.Value = abs(b - 127) * 0.01 * a; v.Unit = if (b > 127) "ATDC" else "BTDC" }
                0x05 -> { v.Value = a * (b - 100) * 0.1; v.Unit = "degC" }
                0x06 -> { v.Value = 0.001 * a * b; v.Unit = "V" }
                0x07 -> { v.Value = 0.01 * a * b; v.Unit = "km/h" }
                0x08 -> { v.Value = 0.1 * a * b }
                0x0C -> { v.Value = 0.001 * a * b; v.Unit = "Ohm" }
                0x0F -> { v.Value = 0.01 * a * b; v.Unit = "ms" }
                0x12 -> { v.Value = 0.04 * a * b; v.Unit = "mbar" }
                0x17 -> { v.Value = b * a / 256.0; v.Unit = "%" }
                0x27 -> { v.Value = b / 256.0 * a; v.Unit = "mg/str" }
                0x33 -> { v.Value = (b - 128) / 255.0 * a; v.Unit = "mg/str" }
                0x21 -> { v.Value = if (a != 0) b * 100.0 / a else 100.0 * b; v.Unit = "%" }
                0x14 -> { v.Value = a * (b - 128) / 128.0; v.Unit = "%" }
                0x22 -> { v.Value = (b - 128) * 0.01 * a; v.Unit = "degKW" }
                0x31 -> { v.Value = b / 4.0 * a * 0.1; v.Unit = "mg/str" }
                else -> { v.Known = false }
            }
            return v
        }
    }
}

interface IKLineSession : Closeable {
    val Protocol: String
    fun Identify(): MutableList<String>
    fun ReadGroup(group: Int): MutableList<MeasuredValue>
    fun KeepAlive()
    fun Dispose()
    override fun close() { Dispose() }
}

/** KW1281: blocks of bytes, each byte acknowledged by its complement. */
class Kw1281Session(private val link: KLineLink) : IKLineSession {
    private var counter = 0
    private var wakeIdent: MutableList<String>? = null

    override val Protocol: String get() = "KW1281"

    /** C# `out byte title` + returned data of ReceiveBlock. */
    private class Blk(val Title: Int, val Data: ByteArray)

    /**
     * Wysyła dopełnienie i jedną operacją odbiera echo kabla oraz następny bajt od sterownika.
     *
     * Dwa osobne odczyty płaciłyby opóźnienie przejściówki dwa razy na każdy bajt bloku — a w odebranym bloku
     * bajtów jest kilkanaście. Echo jest sprawdzane tak jak wcześniej, tylko odebrane razem z tym, na co i tak
     * trzeba było czekać.
     */
    private fun AnswerAndRead(complement: Int, timeoutMs: Int): Int {
        link.WriteRaw(complement)
        val got = link.ReadBytes(if (link.Echo) 2 else 1, timeoutMs)
        if (link.Echo && got[0] != (complement and 0xFF))
            throw KLineException("cable echo " + hex2(got[0]) + " instead of " + hex2(complement))
        return got[if (link.Echo) 1 else 0]
    }

    private fun ReceiveBlock(): Blk {
        val len = link.ReadByte(2000)
        val body = ByteArray(len)
        // Dopełnienie długości i pierwszy bajt treści wracają razem, więc idą jednym odczytem.
        var next = AnswerAndRead(len.inv() and 0xFF, 500)
        for (i in 0 until len) {
            body[i] = next.toByte()
            // Po ostatnim bajcie bloku dopełnienia się nie wysyła, więc nie ma na co czekać.
            if (i < len - 1) next = AnswerAndRead(body.u8(i).inv() and 0xFF, 500)
        }
        if (len < 3 || body.u8(len - 1) != 0x03) throw KLineException("bad KW1281 block end")
        counter = body.u8(0)
        val title = body.u8(1)
        val data = ByteArray(len - 3)
        System.arraycopy(body, 2, data, 0, data.size)
        return Blk(title, data)
    }

    private fun SendBlock(title: Int, vararg data: Int) {
        FinishContinuous()
        counter = (counter + 1) and 0xFF
        val blk = ArrayList<Int>()
        blk.add((data.size + 3) and 0xFF)
        blk.add(counter)
        blk.add(title and 0xFF)
        for (x in data) blk.add(x and 0xFF)
        blk.add(0x03)
        for (i in 0 until blk.size) {
            // Echo kabla i dopełnienie od sterownika idą po sobie, więc sięgamy po nie JEDNĄ operacją: dwie
            // osobne płaciłyby opóźnienie przejściówki dwa razy. Sprawdzane jest jedno i drugie, tak jak dotąd.
            val last = i == blk.size - 1
            link.WriteRaw(blk[i])
            val got = link.ReadBytes(if (link.Echo) (if (last) 1 else 2) else (if (last) 0 else 1), 500)
            var at = 0
            if (link.Echo) {
                if (got[at] != (blk[i] and 0xFF))
                    throw KLineException("cable echo " + hex2(got[at]) + " instead of " + hex2(blk[i]))
                at++
            }
            if (!last) {
                val c = got[at]
                if (c != (blk[i].inv() and 0xFF)) throw KLineException("KW1281 complement " + hex2(c) + " instead of " + hex2(blk[i].inv()))
            }
        }
    }

    private fun ReadIdentBlocks(): MutableList<String> {
        val lines = ArrayList<String>()
        val enc = KLineNum.Cp1252
        while (true) {
            val blk = ReceiveBlock()
            if (blk.Title == 0x09) return lines            // ACK: our turn
            if (blk.Title == 0xF6) lines.add(String(blk.Data, enc).trim())
            SendBlock(0x09)
        }
    }

    /**
     * Stored fault codes: block 07 (read all), answers FC of 3-byte records (VAG code high, low, status),
     * each acknowledged, until the ECU's ACK 09. FFFF / 88 = no fault. Same as kw1281test ReadFaultCodes.
     * Status: bits 0-6 = fault type, bit 7 = intermittent (VCDS "tt-10").
     */
    fun ReadFaultCodes(): MutableList<IntArray> {
        SendBlock(0x07)
        return ReceiveFaultCodes()
    }

    /** Block 05 (clear all fault codes); returns the codes still stored (same answer as 07). */
    fun ClearFaultCodes(): MutableList<IntArray> {
        SendBlock(0x05)
        return ReceiveFaultCodes()
    }

    private fun ReceiveFaultCodes(): MutableList<IntArray> {
        val list = ArrayList<IntArray>()
        while (true) {
            val blk = ReceiveBlock()
            val d = blk.Data
            if (blk.Title == 0x09) return list
            if (blk.Title == 0x0A) throw KLineException("fault codes refused (NAK)")
            if (blk.Title != 0xFC) throw KLineException("unexpected block " + hex2(blk.Title) + " for the fault codes")
            var i = 0
            while (i + 2 < d.size) {
                val code = (d.u8(i) shl 8) or d.u8(i + 1)
                if (code == 0xFFFF && d.u8(i + 2) == 0x88) { i += 3; continue }
                list.add(intArrayOf(code, d.u8(i + 2)))
                i += 3
            }
            SendBlock(0x09)
        }
    }

    override fun Identify(): MutableList<String> {
        val wi = wakeIdent
        if (wi != null) { wakeIdent = null; return wi }
        SendBlock(0x00)                                    // ReadIdent
        return ReadIdentBlocks()
    }

    /**
     * Custom fast groups of a patched ECU (null = none). When set, reading one of its group numbers
     * decodes the raw RAM bytes of the answer with it instead of formula triplets.
     */
    var Fast: FastGroup? = null

    /**
     * Fast groups of an ECU with the rea-edc15p "option C" patch stream their answer block without
     * waiting for the tester's complements. null = not known yet: the first fast-group answer tells
     * (after the length byte, the next byte comes within a few ms without a complement, or not).
     */
    var StreamedFastGroups: Boolean? = null

    /**
     * Fast groups of an ECU with the rea-edc15p "option 3" patch answer again by themselves after each
     * answer, except when (answer counter &amp; 0x3E) == 0: then the ECU waits for the tester as usual.
     * null = not known yet: after the first streamed answer that is not such a "stop" answer, the next
     * length byte arrives without a request (true) or nothing comes within 150 ms (false).
     */
    var ContinuousFastGroups: Boolean? = null

    /** The ECU is going to send the next answer of this group without a request (option 3). */
    private var continuing = false
    private var continuingGroup = 0

    /** A continuous read failed: the ECU may still be streaming; wait for silence before sending. */
    private var resync = false

    /** Next answer of a continuing group: the block, or null if the ECU sent nothing
     *  (not an option 3 ECU: it waits for a request). */
    private fun NextContinuousBlock(): Blk? {
        continuing = false
        val len = link.TryReadByte(if (ContinuousFastGroups == true) 2000 else 150)
        if (len < 0) {
            if (ContinuousFastGroups == true) throw KLineException("continuous fast group: no next answer", true)
            ContinuousFastGroups = false
            return null
        }
        ContinuousFastGroups = true
        resync = true                                      // cleared once the block is read completely
        val blk = ReceiveFastBlock(len)
        resync = false
        return blk
    }

    private fun AfterFastBlock(group: Int) {
        continuing = StreamedFastGroups == true && ContinuousFastGroups != false && (counter and 0x3E) != 0
        continuingGroup = group
    }

    /** Before any request: read the remaining continuous answers (at most 31, ~2 s), or after a
     *  failed one wait until the line is silent (an option 3 ECU pauses ~16 ms between answers, and
     *  waits 1.14 s for the tester after a stop answer). */
    private fun FinishContinuous() {
        if (resync) {
            resync = false
            continuing = false
            val sw = System.nanoTime()
            while (link.TryReadByte(100) >= 0 && (System.nanoTime() - sw) / 1_000_000L < 4000L) { }
            return
        }
        while (continuing) {
            if (NextContinuousBlock() == null) break
            AfterFastBlock(continuingGroup)
        }
    }

    /** Answer block of a fast group: streamed (option C) or standard, detected once.
     *  [lengthByte] >= 0: the length byte was already read. */
    private fun ReceiveFastBlock(lengthByte: Int = -1): Blk {
        val len = if (lengthByte >= 0) lengthByte else link.ReadByte(2000)
        val body = ByteArray(len)
        var start = 0
        if (StreamedFastGroups != false) {
            // The ECU waits ~55 ms for a complement: 25 ms of silence still allows the standard answer.
            val b = link.TryReadByte(if (StreamedFastGroups == true) 200 else 25)
            if (b >= 0) { StreamedFastGroups = true; body[0] = b.toByte(); start = 1 }
            else if (StreamedFastGroups == true) throw KLineException("streamed fast group: block stopped after its length byte", true)
            else StreamedFastGroups = false
        }
        if (StreamedFastGroups == true) {
            for (i in start until len) body[i] = link.ReadByte(200).toByte()
            link.SpinFor(5.0)                              // >= 2 ECU ticks: the ETX echo window
        } else {
            link.WriteByte(len.inv() and 0xFF)
            for (i in 0 until len) {
                body[i] = link.ReadByte(500).toByte()
                if (i < len - 1) link.WriteByte(body.u8(i).inv() and 0xFF)
            }
        }
        if (len < 3 || body.u8(len - 1) != 0x03) throw KLineException("bad KW1281 block end")
        counter = body.u8(0)
        val title = body.u8(1)
        val data = ByteArray(len - 3)
        System.arraycopy(body, 2, data, 0, data.size)
        return Blk(title, data)
    }

    override fun ReadGroup(group: Int): MutableList<MeasuredValue> {
        val fg = Fast
        val fast = fg != null && fg.Has(group)
        var blk: Blk? = null
        if (fast && continuing && continuingGroup == group && !resync) {
            try { blk = NextContinuousBlock() }
            catch (e: Throwable) { resync = true; throw e }
        }
        if (blk == null) {
            SendBlock(0x29, group)
            try { blk = if (fast) ReceiveFastBlock() else ReceiveBlock() }
            catch (e: Throwable) { if (fast && ContinuousFastGroups == true) resync = true; throw e }
        }
        val title = blk.Title
        val d = blk.Data
        if (fast) AfterFastBlock(group)
        if (title == 0xE7 && fast) return fg!!.Decode(group, d)
        if (title == 0xE7) return MeasuredValue.FromTriplets(d, 0)
        if (title == 0x0A) throw KLineException.Refusal("group $group refused (NAK)")
        throw KLineException("unexpected block " + hex2(title) + " for group " + group)
    }

    /**
     * Basic settings (block 28, answer E7): the same group number and the same formula triplets as an ordinary
     * measuring block, but read in basic-setting mode.
     *
     * This is NOT a passive read. In basic-setting mode the controller runs whatever routine that group drives:
     * on an EDC15 that can mean the injection-quantity test, moving the EGR valve or the boost actuator, running
     * the fan. The caller is responsible for telling the user that before starting, and for stopping when asked:
     * the mode lasts only as long as the group keeps being read, so it ends by itself when reading stops.
     */
    fun ReadBasicSetting(group: Int): MutableList<MeasuredValue> {
        SendBlock(0x28, group)
        val blk = ReceiveBlock()
        if (blk.Title == 0xE7) return MeasuredValue.FromTriplets(blk.Data, 0)
        if (blk.Title == 0x0A) throw KLineException.Refusal("basic setting group $group refused (NAK)")
        throw KLineException("unexpected block " + hex2(blk.Title) + " for basic setting group " + group)
    }

    /**
     * Login (block 2B: code high, low, then the three bytes of the workshop code).
     *
     * A controller needs this before it will accept some adaptation channels, and some controllers need it
     * before they answer anything at all. The answer is the controller's identification again (or an ACK);
     * a NAK means the code was refused.
     *
     * @return the identification lines the controller sent back, or null when it refused the login.
     */
    fun Login(code: Int, workshopCode: Int): MutableList<String>? {
        SendBlock(
            0x2B,
            (code shr 8) and 0xFF, code and 0xFF,
            (workshopCode shr 16) and 0xFF, (workshopCode shr 8) and 0xFF, workshopCode and 0xFF,
        )
        val lines = ArrayList<String>()
        val enc = KLineNum.Cp1252
        while (true) {
            val blk = ReceiveBlock()
            when (blk.Title) {
                0x09 -> return lines                        // ACK: the controller took it, our turn again
                0x0A -> return null                         // NAK: refused
                0xF6 -> lines.add(String(blk.Data, enc).trim())
                0xFD -> lines.add(KLineLink.Hex(blk.Data))
                else -> lines.add(hex2(blk.Title) + " " + KLineLink.Hex(blk.Data))
            }
            SendBlock(0x09)
        }
    }

    /**
     * One adaptation channel: the number as VCDS shows it, and the controller's raw 16-bit value.
     *
     * The value is raw on purpose. What it means, and in what units, is in VCDS's label file for that controller
     * — which this port does not ship — so the app shows the number the controller sent and nothing invented
     * around it.
     */
    class Adaptation(val channel: Int, val value: Int)

    /**
     * Reads an adaptation channel (block 21, answer E6). Returns null when the controller refuses it (NAK),
     * which is its way of saying the channel does not exist — probing a channel is therefore harmless.
     */
    fun AdaptationRead(channel: Int): Adaptation? = Adapt(0x21, intArrayOf(channel and 0xFF), channel)

    /**
     * Tries a value in a channel WITHOUT storing it (block 22, answer E6).
     *
     * The controller runs with the value for as long as this session lasts and forgets it when the session ends,
     * which is exactly why this session is kept open rather than reopened per action.
     */
    fun AdaptationTest(channel: Int, value: Int): Adaptation? = Adapt(
        0x22, intArrayOf(channel and 0xFF, (value shr 8) and 0xFF, value and 0xFF), channel,
    )

    /**
     * Stores a value in a channel (block 2A, answer E6). This is the one operation here that changes the car
     * permanently; the workshop code goes with it, as the controller records who changed it.
     */
    fun AdaptationSave(channel: Int, value: Int, workshopCode: Int): Adaptation? = Adapt(
        0x2A,
        intArrayOf(
            channel and 0xFF, (value shr 8) and 0xFF, value and 0xFF,
            (workshopCode shr 16) and 0xFF, (workshopCode shr 8) and 0xFF, workshopCode and 0xFF,
        ),
        channel,
    )

    /**
     * Test elementów wykonawczych (blok 04, odpowiedź F5). Każde wywołanie włącza KOLEJNE wyjście sterownika i
     * zwraca jego kod (numer VAG zapisany szesnastkowo); po ostatnim wraca kod końca listy
     * ([OutputTestNames.EndCode]). Zwraca null, gdy sterownik odmówił — nie ma testu albo trzeba się zalogować.
     */
    fun ActuatorTest(): Int? {
        SendBlock(0x04, 0x00)
        val blk = ReceiveBlock()
        if (blk.Title == 0x0A) return null
        if (blk.Title != 0xF5)
            throw KLineException("nieoczekiwany blok " + hex2(blk.Title) + " w teście wyjść [" + KLineLink.Hex(blk.Data) + "]")
        val d = blk.Data
        if (d.size < 2) throw KLineException("za krótka odpowiedź testu wyjść [" + KLineLink.Hex(d) + "]")
        return (d.u8(0) shl 8) or d.u8(1)
    }

    private fun Adapt(title: Int, data: IntArray, channel: Int): Adaptation? {
        SendBlock(title, *data)
        val blk = ReceiveBlock()
        if (blk.Title == 0x0A) return null
        if (blk.Title != 0xE6)
            throw KLineException(
                "unexpected block " + hex2(blk.Title) + " for adaptation channel " + channel +
                    " [" + KLineLink.Hex(blk.Data) + "]",
            )
        val d = blk.Data
        if (d.size < 3) throw KLineException("short adaptation answer [" + KLineLink.Hex(d) + "]")
        return Adaptation(d.u8(0), (d.u8(1) shl 8) or d.u8(2))
    }

    /**
     * KW1281 ReadRam (block 01: count, address high, low). Returns the bytes (answer FE),
     * or null when the ECU refuses (NAK 0A, typically: needs a login).
     */
    /**
     * Zapis do pamięci (blok 0C, w kw1281test „WriteRomEeprom"): licznik, adres 16-bitowy i bajty.
     *
     * Przestrzeń adresowa jest ta sama co w [ReadRam], a w EDC15P obejmuje RAM (0xC000..0xFDFF). Czy sterownik
     * POZWOLI pisać pod konkretnym adresem, jest pytaniem o jego oprogramowanie, nie o protokół — odpowiada na
     * nie sam, odmową (NAK) albo jej brakiem. Dlatego ta funkcja niczego nie obiecuje: zwraca to, co odpowiedział.
     *
     * Nazwa jest celowo ogólna. Nazwanie tego „WriteRam" sugerowałoby, że wiadomo, dokąd ten blok sięga w danym
     * sterowniku — a to jest dokładnie ta rzecz, której się nie wie przed sprawdzeniem.
     *
     * @return true, gdy sterownik potwierdził zapis; false, gdy odmówił.
     */
    fun WriteMemory(address: Int, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > 255) throw IllegalArgumentException("1..255 bajtów")
        val data = IntArray(bytes.size + 3)
        data[0] = bytes.size
        data[1] = (address shr 8) and 0xFF
        data[2] = address and 0xFF
        for (i in bytes.indices) data[i + 3] = bytes.u8(i)
        SendBlock(0x0C, *data)
        while (true) {
            val blk = ReceiveBlock()
            if (blk.Title == 0x09) return true          // ACK: przyjęte
            if (blk.Title == 0x0A) return false         // NAK: sterownik nie pozwala pisać pod tym adresem
            SendBlock(0x09)
        }
    }

    fun ReadRam(address: Int, count: Int): ByteArray? {
        SendBlock(0x01, count, (address shr 8) and 0xFF, address and 0xFF)
        val blk = ReceiveBlock()
        if (blk.Title == 0xFE) return blk.Data
        if (blk.Title == 0x0A) return null
        throw KLineException("ReadRam " + hex4(address) + ": unexpected block " + hex2(blk.Title) + " [" + KLineLink.Hex(blk.Data) + "]")
    }

    /**
     * Fast read-memory command (custom block title 0x30 added by edc15-eoi/patch_fastlog.py,
     * see docs/fastlog-command.md). Returns the [count] RAM bytes starting at
     * [address] in one block, or null when the ECU refuses (NAK 0A: a stock
     * ECU without the patch, or a count past the buffer). Request data is [addr_lo, addr_hi,
     * count] (addr little-endian); the reply payload is [pad 0x00][count bytes].
     */
    fun ReadMemoryFast(address: Int, count: Int): ByteArray? {
        SendBlock(0x30, address and 0xFF, (address shr 8) and 0xFF, count)
        val blk = ReceiveBlock()
        val d = blk.Data
        if (blk.Title == 0x0A) return null
        if (blk.Title != 0x30)
            throw KLineException("ReadMemoryFast " + hex4(address) + ": unexpected block "
                + hex2(blk.Title) + " [" + KLineLink.Hex(d) + "]")
        val n = minOf(count, maxOf(0, d.size - 1))         // d[0] is the pad byte, skip it
        val mem = ByteArray(n)
        if (n > 0) System.arraycopy(d, 1, mem, 0, n)
        return mem
    }

    override fun KeepAlive() {
        SendBlock(0x09)
        ReceiveBlock()
    }

    override fun Dispose() {
        try { SendBlock(0x06) } catch (e: Exception) { }   // EndOutput
    }

    init {
        // After the wake-up the ECU sends its identification on its own.
        wakeIdent = ReadIdentBlocks()
    }
}

/**
 * Fast group of the rea-edc15p "fastdiag" patch (EDC15P 038906019EP, SW 1037362631): the custom
 * group 96 answers one E7 block of raw RAM, word variables little-endian then byte variables,
 * in the order of the vars file used to build the patch (fastdiag_vars.txt).
 * File lines: "F94A w name [| unit [| factor offset]]", '#' starts a comment. Variables before any
 * "[n]" header are group 96 (a "[n]" header can still add another group if ever needed).
 * Value = raw * factor + offset; words are signed (the ECU reads them with ASHR, 0B:D1FA).
 * No scaling: the raw value, unit "raw".
 */
class FastGroup {
    class Var {
        var Group: Int = 0
        var Address: Int = 0
        var Word: Boolean = false
        var Name: String = ""
        var Unit: String = ""
        var Factor: Double = 1.0
        var Offset: Double = 0.0
    }

    /** The custom groups, in file order. */
    val Numbers: MutableList<Int> = ArrayList()

    /** All variables, in file order. */
    val Vars: MutableList<Var> = ArrayList()
    var Path: String = ""

    fun Has(group: Int): Boolean = Numbers.contains(group)

    fun VarsOf(group: Int): List<Var> = Vars.filter { it.Group == group }

    fun DataLength(group: Int): Int {
        var n = 0
        for (v in VarsOf(group)) n += if (v.Word) 2 else 1
        return n
    }

    fun Decode(group: Int, d: ByteArray): MutableList<MeasuredValue> {
        if (d.size != DataLength(group))
            throw KLineException.Refusal("fast group " + group + ": " + d.size + " data bytes instead of " + DataLength(group)
                + " (the vars file does not match the flashed patch, or the ECU is not patched)")
        val list = ArrayList<MeasuredValue>()
        var i = 0
        for (v in VarsOf(group)) {
            val m = MeasuredValue()
            m.Known = true
            m.Formula = 0xFF
            m.Unit = v.Unit
            m.Name = v.Name
            val w = if (v.Word) d.u8(i) or (d.u8(i + 1) shl 8) else d.u8(i)
            val raw: Double = if (v.Word) w.toShort().toDouble() else w.toDouble()
            m.Value = raw * v.Factor + v.Offset
            i += if (v.Word) 2 else 1
            list.add(m)
        }
        return list
    }

    companion object {
        const val DefaultNumber: Int = 0x60

        /** Classpath resource holding the default vars file. */
        const val DefaultResource: String = "/kline/fastdiag_vars.txt"

        private val FloatRe = Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$")

        /** The default vars file (resources/kline/fastdiag_vars.txt, read from the classpath). */
        fun Load(): FastGroup = LoadResource(DefaultResource)

        /** A vars file read from the classpath. */
        fun LoadResource(resource: String): FastGroup {
            val st = FastGroup::class.java.getResourceAsStream(resource)
                ?: throw FormatException("$resource: resource not found")
            val text = st.use { String(it.readBytes(), Charsets.UTF_8) }
            return Load(text, resource)
        }

        /** Parses the text of a vars file; [path] is only used in error messages and kept in [Path]. */
        fun Load(text: String, path: String): FastGroup {
            val g = FastGroup()
            g.Path = path
            var lineNo = 0
            var current = -1
            val rawLines = (if (text.startsWith("﻿")) text.substring(1) else text).lines()
            for (raw in rawLines) {
                lineNo++
                var line = raw
                val hash = line.indexOf('#')
                if (hash >= 0) line = line.substring(0, hash)
                var unit = "raw"
                var factor = 1.0
                var offset = 0.0
                val bars = line.split('|')
                line = bars[0].trim()
                if (line.isEmpty()) continue
                if (line.startsWith("[")) {
                    val n: Int? = if (line.endsWith("]")) line.substring(1, line.length - 1).trim().toIntOrNull() else null
                    if (n == null || n < 0x56 || n > 0x7C || n == 0x64)
                        throw FormatException("$path line $lineNo: expected a group \"[86..124]\" (not 100)")
                    if (g.Numbers.contains(n)) throw FormatException("$path line $lineNo: group $n twice")
                    current = n
                    g.Numbers.add(n)
                    continue
                }
                if (bars.size > 1) unit = bars[1].trim()
                if (bars.size > 2) {
                    val fo = bars[2].split(' ', '\t').filter { it.isNotEmpty() }
                    if (fo.size != 2 || !FloatRe.matches(fo[0]) || !FloatRe.matches(fo[1]))
                        throw FormatException("$path line $lineNo: expected \"| unit | factor offset\"")
                    factor = fo[0].toDouble()
                    offset = fo[1].toDouble()
                }
                val p = line.split(' ', '\t').filter { it.isNotEmpty() }
                val kind = if (p.size > 1) p[1].lowercase(Locale.ROOT) else ""
                val addr: Int? = if (p.isNotEmpty() && Regex("^[0-9A-Fa-f]+$").matches(p[0])) p[0].toLongOrNull(16)?.takeIf { it <= 0xFFFF }?.toInt() else null
                if (p.size < 2 || addr == null || (kind != "w" && kind != "b"))
                    throw FormatException("$path line $lineNo: expected \"ADDR w|b name\"")
                if (current < 0) { current = DefaultNumber; g.Numbers.add(DefaultNumber) }
                val v = Var()
                v.Group = current
                v.Address = addr
                v.Word = kind == "w"
                v.Name = String.format(Locale.ROOT, "%03d", current) + "." + (g.VarsOf(v.Group).size + 1) + " " +
                    (if (p.size > 2) p.subList(2, p.size).joinToString(" ") else hex4(addr))
                v.Unit = unit
                v.Factor = factor
                v.Offset = offset
                g.Vars.add(v)
            }
            if (g.Vars.size == 0) throw FormatException("$path: no variable")
            for (n in g.Numbers) {
                if (g.DataLength(n) == 0) throw FormatException("$path: group $n has no variable")
                if (g.DataLength(n) > 40) throw FormatException("$path: group $n has " + g.DataLength(n) + " bytes, the patch carries at most 40")
            }
            return g
        }
    }
}

/** KWP2000 (ISO 14230) after a 5-baud or fast init. */
class Kwp2000Session(private val link: KLineLink, ecuAddress: Int) : IKLineSession {
    private val ecu: Int = ecuAddress and 0xFF
    private var lastRx: Double = 0.0

    override val Protocol: String get() = "KWP2000"

    /** Inter-request gap in ms (KWP2000 P3 min). 55 by default. */
    var P3: Int = 55

    /** Gap in ms between request bytes (after each echo). -1 = whole frame at once. */
    var P4: Int = 5

    init {
        // kw1281test waits 300 ms after the 5-baud handshake before the first request.
        lastRx = link.Now + 300
    }

    private fun Send(data: ByteArray) {
        val f = ArrayList<Int>()
        f.add(0x80 or data.size)
        f.add(ecu)
        f.add(Tester)
        for (b in data) f.add(b.toInt() and 0xFF)
        var sum = 0
        for (b in f) sum = (sum + b) and 0xFF
        f.add(sum)
        if (P4 < 0) {
            link.WriteFrame(ByteArray(f.size) { f[it].toByte() })
            return
        }
        // The EDC15 drops bytes sent back to back: one byte at a time, P4 ms apart (after the echo).
        for (i in 0 until f.size) {
            link.WriteByte(f[i])
            if (P4 > 0 && i < f.size - 1) link.SpinFor(P4.toDouble())
        }
    }

    private fun Receive(): ByteArray {
        val h = ArrayList<Int>()
        val fmt = link.ReadByte(1000)
        h.add(fmt)
        var n = fmt and 0x3F
        if ((fmt and 0xC0) != 0) { h.add(link.ReadByte(100)); h.add(link.ReadByte(100)) }
        if (n == 0) { n = link.ReadByte(100); h.add(n) }
        val body = ByteArray(n)
        for (i in 0 until n) body[i] = link.ReadByte(100).toByte()
        val ck = link.ReadByte(100)
        var sum = 0
        for (b in h) sum = (sum + b) and 0xFF
        for (b in body) sum = (sum + (b.toInt() and 0xFF)) and 0xFF
        if (sum != ck) throw KLineException("KWP2000 checksum " + hex2(ck) + " instead of " + hex2(sum))
        lastRx = link.Now
        return body
    }

    fun Request(vararg dataInts: Int): ByteArray {
        val data = ByteArray(dataInts.size) { dataInts[it].toByte() }
        if (data.size >= 2 && data.u8(0) == 0x10 && data.u8(1) == 0x85)
            throw KLineException("programming session (10 85) blocked: this code only reads")
        // P3: at least 55 ms between the end of an answer and the next request.
        val wait = lastRx + P3 + 1 - link.Now
        if (wait > 0) KLineLink.Sleep(ceil(wait).toInt())
        Send(data)
        while (true) {
            val r = Receive()
            if (r.size >= 3 && r.u8(0) == 0x7F && r.u8(2) == 0x78) continue   // response pending
            // Odpowiedź odmowna jest odpowiedzią: sesja jest w synchronizacji, a sterownik na pewno nie wykonał
            // tego, o co prosiliśmy. Rozróżnienie od zerwania łączności jest istotne przy zapisie — tam decyduje
            // o tym, czy wynik jest „odmówiony", czy „nieznany".
            if (r.size >= 3 && r.u8(0) == 0x7F)
                throw KLineException.Refusal("ECU refused service " + hex2(r.u8(1)) + ", code " + hex2(r.u8(2)))
            if (r.isEmpty() || r.u8(0) != ((data.u8(0) or 0x40) and 0xFF))
                throw KLineException("unexpected answer " + KLineLink.Hex(r))
            return r
        }
    }

    /**
     * Opens the VAG diagnostic session (10 89), falling back on the standard default
     * session (10 81). Measuring blocks are refused (7F 21 11) before it. Never 10 85:
     * that is the programming session used for flashing.
     */
    fun StartDiagnosticSession(): Int {
        var last: KLineException? = null
        for (sub in intArrayOf(0x89, 0x81)) {
            try { Request(0x10, sub); return sub }
            catch (e: KLineException) { last = e }
        }
        throw last!!
    }

    override fun Identify(): MutableList<String> {
        val lines = ArrayList<String>()
        for (id in intArrayOf(0x9B, 0x9A, 0x91)) {
            try {
                val r = Request(0x1A, id)
                val txt = StringBuilder()
                for (i in 2 until r.size) txt.append(if (r.u8(i) >= 0x20 && r.u8(i) < 0x7F) r.u8(i).toChar() else '.')
                lines.add("1A " + hex2(id) + ": " + txt.toString().trim { it == '.' || it == ' ' } + "   [" + KLineLink.Hex(r) + "]")
            } catch (e: KLineException) { lines.add("1A " + hex2(id) + ": " + e.message) }
        }
        return lines
    }

    override fun ReadGroup(group: Int): MutableList<MeasuredValue> {
        val r = Request(0x21, group)                 // readDataByLocalIdentifier = measuring block
        // 61 <group> then 3-byte cells, padded to 8 cells with formula 25 (unused).
        val v = MeasuredValue.FromTriplets(r, 2)
        while (v.size > 0 && v[v.size - 1].Formula == 0x25) v.removeAt(v.size - 1)
        return v
    }

    /**
     * The stored fault codes (readDiagnosticTroubleCodesByStatus, 18 02 FF 00: all codes, any status).
     *
     * The answer is 58 <count> followed by one three-byte record per code: code high, code low, status byte.
     * Returned in the same shape as [Kw1281Session.ReadFaultCodes] — {code, status} per entry — but the status
     * byte does NOT carry the KW1281 meaning, so the caller must not read a fault type out of it.
     */
    fun ReadFaultCodes(): MutableList<IntArray> = Dtcs(Request(0x18, 0x02, 0xFF, 0x00))

    /**
     * Clears the fault memory (clearDiagnosticInformation, 14 FF 00: all groups) and reads back what is still
     * stored — a fault that is still present comes straight back, which is the useful answer.
     */
    fun ClearFaultCodes(): MutableList<IntArray> {
        Request(0x14, 0xFF, 0x00)
        return ReadFaultCodes()
    }

    /**
     * The three-byte records of a 58 answer.
     *
     * Whether the count byte is there at all differs between controllers, so it is detected instead of assumed:
     * the byte counts as a count only when the body length matches 1 + count*3 exactly. Skipping a byte that is
     * not a count would shift every record by one and produce codes the car never reported.
     */
    private fun Dtcs(r: ByteArray): MutableList<IntArray> {
        val out = ArrayList<IntArray>()
        val body = r.size - 1                       // bez bajtu usługi (58)
        if (body <= 0) return out
        val hasCount = body == 1 + r.u8(1) * 3
        var i = if (hasCount) 2 else 1
        while (i + 3 <= r.size) {
            val dtc = (r.u8(i) shl 8) or r.u8(i + 1)
            out.add(intArrayOf(dtc, r.u8(i + 2)))
            i += 3
        }
        return out
    }

    /**
     * Dostęp zabezpieczający (usługa 27): sterownik podaje ziarno, tester odsyła klucz.
     *
     * To NIE jest to samo co logowanie KW1281 i nie jest tym samym kodem — stąd osobna nazwa. Klucz powstaje
     * przez dodanie kodu do pierwszych czterech bajtów ziarna (32 bity, bajt starszy pierwszy).
     *
     * @return true, gdy sterownik przyjął klucz.
     */
    fun SecurityAccess(level: Int, code: Long): Boolean {
        val seed = Request(0x27, level)
        var s = 0L
        for (i in 2 until minOf(seed.size, 6)) s = (s shl 8) or seed.u8(i).toLong()
        val k = (s + code) and 0xFFFFFFFFL
        return try {
            Request(
                0x27, level + 1,
                ((k shr 24) and 0xFF).toInt(), ((k shr 16) and 0xFF).toInt(),
                ((k shr 8) and 0xFF).toInt(), (k and 0xFF).toInt(),
            )
            true
        } catch (e: KLineException) {
            false
        }
    }

    /**
     * Jak [Request], ale odpowiedź odmowna jest zwracana, a nie rzucana.
     *
     * Potrzebne tam, gdzie odmowa NIEsIE TREŚĆ: procedura sumy kontrolnej odpowiada „jeszcze liczę" (7F .. 23) i
     * „nie zgadza się" (7F .. 77) i jedno od drugiego trzeba odróżnić, a nie potraktować jako awarię.
     */
    fun RequestAllowNegative(vararg dataInts: Int): ByteArray {
        val data = ByteArray(dataInts.size) { dataInts[it].toByte() }
        if (data.size >= 2 && data.u8(0) == 0x10 && data.u8(1) == 0x85)
            throw KLineException("programming session (10 85) blocked: this code only reads")
        val wait = lastRx + P3 + 1 - link.Now
        if (wait > 0) KLineLink.Sleep(ceil(wait).toInt())
        Send(data)
        while (true) {
            val r = Receive()
            // „Odpowiedź w toku" nadal pochłaniamy tutaj: to nie jest treść dla wywołującego, tylko prośba
            // sterownika o cierpliwość.
            if (r.size >= 3 && r.u8(0) == 0x7F && r.u8(2) == 0x78) continue
            return r
        }
    }

    /** startRoutineByLocalIdentifier (31): numer procedury i jej argumenty; zwraca treść odpowiedzi. */
    fun StartRoutine(routine: Int, vararg args: Int): ByteArray {
        val data = IntArray(args.size + 2)
        data[0] = 0x31
        data[1] = routine and 0xFF
        for (i in args.indices) data[i + 2] = args[i] and 0xFF
        return Request(*data)
    }

    /** stopRoutineByLocalIdentifier (32). */
    fun StopRoutine(routine: Int, vararg args: Int): ByteArray {
        val data = IntArray(args.size + 2)
        data[0] = 0x32
        data[1] = routine and 0xFF
        for (i in args.indices) data[i + 2] = args[i] and 0xFF
        return Request(*data)
    }

    override fun KeepAlive() { Request(0x3E, 0x01) }

    override fun Dispose() {
        try { Request(0x82) } catch (e: Exception) { }   // StopCommunication
    }

    companion object {
        private const val Tester = 0xF1

        /** Fast init then StartCommunication (0x81). */
        fun FastInit(link: KLineLink, ecuAddress: Int): Kwp2000Session {
            link.FastInitLowHigh()
            val s = Kwp2000Session(link, ecuAddress)
            s.Send(byteArrayOf(0x81.toByte()))
            val r = s.Receive()
            if (r.u8(0) != 0xC1) throw KLineException("StartCommunication answered " + KLineLink.Hex(r))
            return s
        }
    }
}

object KLineConnect {
    /**
     * Wakes the ECU and opens the session matching the keyword it sends back.
     * [kwp]: EDC15 switch to KWP2000, as kw1281test does it before a flash read: wake up in KW1281
     * at 9600, end that session, wait 1 s, wake up again at 10400: the ECU then answers KWP2000.
     */
    fun Open(link: KLineLink, ecuAddress: Int, fastInit: Boolean, kwp: Boolean): IKLineSession {
        if (fastInit) return Kwp2000Session.FastInit(link, ecuAddress)
        if (kwp) {
            link.Baud = 9600
            val first = link.SlowInit(ecuAddress, false)
            if (first == 1281) {
                Kw1281Session(link).Dispose()          // reads the ident, then EndOutput
                KLineLink.Sleep(1000)
            } else if (first >= 2000) return Kwp2000Session(link, ecuAddress)
            link.Baud = 10400
            val second = link.SlowInit(ecuAddress, false)
            if (second < 2000) throw KLineException("second wake-up answered KW$second, not KWP2000")
            val s = Kwp2000Session(link, ecuAddress)
            try { s.StartDiagnosticSession() }
            catch (e: Throwable) { s.Dispose(); throw e }   // StopCommunication, back to normal
            return s
        }
        val kw = link.SlowInit(ecuAddress, false)
        if (kw == 1281) return Kw1281Session(link)
        if (kw >= 2000 && kw <= 2031) return Kwp2000Session(link, ecuAddress)
        throw KLineException("unknown keyword KW$kw")
    }
}
