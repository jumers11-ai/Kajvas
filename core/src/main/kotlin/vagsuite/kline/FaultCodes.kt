package vagsuite.kline

import vagsuite.io.SerialTransport
import java.util.Locale

/**
 * One stored fault code.
 *
 * @param dtc the five-digit VAG code (e.g. 561 shows as "00561").
 * @param status the status byte as the controller sent it. Under KW1281 bits 0..6 are the fault type and bit 7
 *   marks an intermittent fault; under KWP2000 the byte is a different bit-field, which is why [kw1281] decides
 *   whether it may be read that way at all.
 * @param kw1281 true when the code came from a KW1281 controller (block 07), false for KWP2000 (service 18).
 */
data class FaultCode(val dtc: Int, val status: Int, val kw1281: Boolean = true) {

    /** Bits 0..6 of the status byte: the fault type, as VCDS shows it before the dash. KW1281 only. */
    val faultType: Int get() = status and 0x7F

    /** Bit 7: the fault is intermittent (VCDS appends "-10" to such a code). KW1281 only. */
    val intermittent: Boolean get() = (status and 0x80) != 0

    /**
     * "00561 - 02-10" for KW1281, exactly the notation kw1281test and VCDS use: the code, the fault type, and 10
     * for an intermittent fault (00 for a permanent one). For KWP2000, "00561 - status 2F": the raw status byte,
     * because its bits do not carry the KW1281 meaning and inventing one would be a guess about a car fault.
     *
     * No text description either: what a code and a fault type mean comes from VCDS's label files, which this
     * port does not ship.
     */
    override fun toString(): String =
        if (kw1281) String.format(
            Locale.ROOT, "%05d - %02d-%02d", dtc, faultType, if (intermittent) 10 else 0,
        )
        else String.format(Locale.ROOT, "%05d - status %02X", dtc, status and 0xFF)

    companion object {
        /** The "no fault stored" record a KW1281 controller pads its answer with. */
        val None = FaultCode(0xFFFF, 0x88)
    }
}

/** What came back from the controller, and whether the operation itself succeeded. */
class FaultCodeResult(
    /** The codes still stored after the operation; empty means the controller reports no faults. */
    val codes: List<FaultCode>,
    /** The controller's identification lines, as on connecting. */
    val ecu: String,
    /** Which protocol answered: "KW1281" or "KWP2000". */
    val protocol: String = "KW1281",
    /** The address that was read, as [EcuModules] numbers them. */
    val address: Int = EcuModules.EngineAddress,
)

/**
 * Reads and clears the stored fault codes of one controller over a KKL cable.
 *
 * One short session per call: wake up, identify, read or clear, close. The live reader holds the cable for as
 * long as it runs, so a caller must stop it first — there is one K-line and one session on it.
 *
 * @param address the controller to address, as [EcuModules] numbers them; the engine by default. Every
 *   controller answers the same two operations, under whichever of the two protocols it speaks.
 */
class FaultCodeSession(
    private val openPort: () -> SerialTransport,
    private val address: Int = EcuModules.EngineAddress,
    /** Rodzina sterownika — decyduje o sposobie wybudzenia i oczekiwanym protokole; patrz [EcuFamily]. */
    private val family: EcuFamily = EcuFamily.Edc15,
) {

    /** Receives the progress lines (the same text the live reader logs). */
    var Log: ((String) -> Unit)? = null

    /** Receives the K-line trace when a session fails, as [LiveReader.TraceSink] does. */
    var TraceSink: ((String) -> Unit)? = null

    private val trace = java.util.ArrayDeque<String>()

    /** Reads the stored fault codes (KW1281 block 07, KWP2000 service 18). */
    fun Read(): FaultCodeResult = withSession(clear = false)

    /**
     * Clears the stored fault codes (KW1281 block 05, KWP2000 service 14) and returns what is still stored
     * afterwards — a fault that is still present comes straight back, which is the useful answer rather than a
     * failure.
     */
    fun Clear(): FaultCodeResult = withSession(clear = true)

    private fun withSession(clear: Boolean): FaultCodeResult {
        val link = KLineLink(openPort(), 9600, true, false)
        try {
            if (TraceSink != null) link.Trace = { line -> addTrace(line) }
            // An ECU still sending (a fast-group stream, or a session left open) would garble the 5-baud
            // wake-up, exactly as in the live reader: wait for 300 ms of silence, at most 6 s.
            val quiet = System.nanoTime()
            var busy = 0
            while (link.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) busy++
            if (busy > 0) addTrace("$busy byte(s) on the line before the wake-up")

            val s = EcuConnect.Open(link, address, family)
            try {
                // KWP2000 refuses both measuring blocks and fault codes before the diagnostic session is open.
                if (s is Kwp2000Session) s.StartDiagnosticSession()

                val text = ArrayList<String>()
                for (l in s.Identify()) if (l.isNotEmpty() && printable(l) == l.trim()) text.add(l.trim())
                val ecu = text.joinToString("  ")
                Log?.invoke(EcuModules.describe(address) + " [" + s.Protocol + "]: " + ecu)

                val kw = s is Kw1281Session
                val raw = when {
                    s is Kw1281Session -> if (clear) s.ClearFaultCodes() else s.ReadFaultCodes()
                    s is Kwp2000Session -> if (clear) s.ClearFaultCodes() else s.ReadFaultCodes()
                    else -> throw KLineException("fault codes are not implemented for " + s.Protocol)
                }
                // Both protocols pad their answer: KW1281 with the "no fault" record, KWP2000 with zero codes.
                val codes = raw.map { FaultCode(it[0], it[1], kw) }
                    .filter { it.dtc != 0 && it != FaultCode.None }
                Log?.invoke(
                    if (codes.isEmpty()) "no fault codes stored"
                    else "${codes.size} fault code(s): " + codes.joinToString("; ") { it.toString() },
                )
                return FaultCodeResult(codes, ecu, s.Protocol, address)
            } finally {
                try { s.Dispose() } catch (_: Exception) { }
            }
        } catch (e: Throwable) {
            dumpTrace(e.message ?: e.toString())
            throw e
        } finally {
            try { link.close() } catch (_: Exception) { }
        }
    }

    /** Only the printable part of an ident line: the last block is binary coding, not text. */
    private fun printable(s: String): String {
        val sb = StringBuilder()
        for (ch in s) if (ch.code >= 0x20 && ch.code < 0x7F) sb.append(ch)
        return sb.toString().trim()
    }

    private fun addTrace(line: String) {
        trace.addLast(line)
        while (trace.size > 4000) trace.removeFirst()
    }

    private fun dumpTrace(why: String) {
        val sink = TraceSink ?: return
        if (trace.isEmpty()) return
        val sb = StringBuilder()
        for (l in trace) sb.append(l).append('\n')
        sb.append("--- ").append(why).append('\n')
        try { sink(sb.toString()) } catch (_: Exception) { }
        trace.clear()
    }
}
