package vagsuite.kline

import vagsuite.io.SerialTransport
import java.util.Locale

/**
 * One stored fault code, as KW1281 block 07 returns it.
 *
 * @param dtc the five-digit VAG code (e.g. 561 shows as "00561").
 * @param status the status byte: bits 0..6 are the fault type, bit 7 marks an intermittent fault.
 */
data class FaultCode(val dtc: Int, val status: Int) {

    /** Bits 0..6 of the status byte: the fault type, as VCDS shows it before the dash. */
    val faultType: Int get() = status and 0x7F

    /** Bit 7: the fault is intermittent (VCDS appends "-10" to such a code). */
    val intermittent: Boolean get() = (status and 0x80) != 0

    /**
     * "00561 - 02-10", exactly the notation kw1281test and VCDS use: the code, the fault type, and 10 for an
     * intermittent fault (00 for a permanent one).
     *
     * No text description: what a code and a fault type mean comes from VCDS's label files, which this port does
     * not ship. Printing a guessed description for a car fault would be worse than printing none.
     */
    override fun toString(): String = String.format(
        Locale.ROOT, "%05d - %02d-%02d", dtc, faultType, if (intermittent) 10 else 0,
    )

    companion object {
        /** The "no fault stored" record the ECU pads its answer with. */
        val None = FaultCode(0xFFFF, 0x88)
    }
}

/** What came back from the controller, and whether the operation itself succeeded. */
class FaultCodeResult(
    /** The codes still stored after the operation; empty means the controller reports no faults. */
    val codes: List<FaultCode>,
    /** The controller's identification lines, as on connecting. */
    val ecu: String,
)

/**
 * Reads and clears the stored fault codes of controller 01 (engine) over a KKL cable.
 *
 * One short session per call: wake up, identify, run block 07 (read) or 05 (clear), close. The live reader holds
 * the cable for as long as it runs, so a caller must stop it first — there is one K-line and one session on it.
 */
class FaultCodeSession(private val openPort: () -> SerialTransport) {

    /** Receives the progress lines (the same text the live reader logs). */
    var Log: ((String) -> Unit)? = null

    /** Receives the K-line trace when a session fails, as [LiveReader.TraceSink] does. */
    var TraceSink: ((String) -> Unit)? = null

    private val trace = java.util.ArrayDeque<String>()

    /** Reads the stored fault codes (KW1281 block 07). */
    fun Read(): FaultCodeResult = withSession { it.ReadFaultCodes() }

    /**
     * Clears the stored fault codes (KW1281 block 05) and returns what is still stored afterwards — a fault that
     * is still present comes straight back, which is the useful answer rather than a failure.
     */
    fun Clear(): FaultCodeResult = withSession { it.ClearFaultCodes() }

    private fun withSession(action: (Kw1281Session) -> List<IntArray>): FaultCodeResult {
        val link = KLineLink(openPort(), 9600, true, false)
        try {
            if (TraceSink != null) link.Trace = { line -> addTrace(line) }
            // An ECU still sending (a fast-group stream, or a session left open) would garble the 5-baud
            // wake-up, exactly as in the live reader: wait for 300 ms of silence, at most 6 s.
            val quiet = System.nanoTime()
            var busy = 0
            while (link.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) busy++
            if (busy > 0) addTrace("$busy byte(s) on the line before the wake-up")

            val s = KLineConnect.Open(link, 0x01, false, false)
            if (s !is Kw1281Session) {
                s.Dispose()
                throw KLineException("the controller answered ${s.Protocol}; fault codes need KW1281")
            }
            try {
                val text = ArrayList<String>()
                for (l in s.Identify()) if (l.isNotEmpty() && printable(l) == l.trim()) text.add(l.trim())
                val ecu = text.joinToString("  ")
                Log?.invoke("01 — Engine: $ecu")

                val raw = action(s)
                val codes = raw.map { FaultCode(it[0], it[1]) }.filter { it != FaultCode.None }
                Log?.invoke(
                    if (codes.isEmpty()) "no fault codes stored"
                    else "${codes.size} fault code(s): " + codes.joinToString("; ") { it.toString() },
                )
                return FaultCodeResult(codes, ecu)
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
