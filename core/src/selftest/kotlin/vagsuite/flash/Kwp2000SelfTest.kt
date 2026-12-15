package vagsuite.flash

import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport

/*
 * Self-test for the kw1281 protocol foundation (KwpCommon, KW1281Dialog, KW2000Dialog, Kwp2000Message, ...) against a
 * simulated half-duplex K-line: every byte the tester writes is echoed back into the receive queue (as the real
 * cable does) and the "ECU" appends its answer after the echo.
 *
 * Run: java -cp out.jar:kotlin-stdlib.jar vagsuite.flash.Kwp2000SelfTestKt
 */

private var checks = 0

private fun expect(cond: Boolean, msg: String) {
    checks++
    if (!cond) throw IllegalStateException("SELFTEST FAILED: $msg")
}

private fun <T> expectEq(actual: T, expected: T, msg: String) {
    checks++
    if (actual != expected) throw IllegalStateException("SELFTEST FAILED: $msg: expected <$expected> but was <$actual>")
}

private inline fun <reified E : Throwable> expectThrows(msg: String, block: () -> Unit): E {
    checks++
    try {
        block()
    } catch (e: Throwable) {
        if (e is E) return e
        throw IllegalStateException("SELFTEST FAILED: $msg: expected ${E::class.simpleName} but got $e", e)
    }
    throw IllegalStateException("SELFTEST FAILED: $msg: expected ${E::class.simpleName} but nothing was thrown")
}

private fun hexOf(bytes: List<Int>) = bytes.joinToString(" ") { String.format("%02X", it) }

// ---------------------------------------------------------------------------------------------------------------------
// Simulated transport
// ---------------------------------------------------------------------------------------------------------------------

private class SimTransport : SerialTransport {
    override val portName = "sim"
    override var readTimeout = 300
    override var writeTimeout = 300
    override var baudRate = 9600

    /** Bytes waiting to be read by the tester (echoes + ECU answers). */
    val rx = ArrayDeque<Int>()

    /** Every byte the tester wrote, in order. */
    val written = ArrayList<Int>()

    /** (nanoTime, on) for every setBreak call. */
    val breakLog = ArrayList<Pair<Long, Boolean>>()

    /** Called after the echo of a written byte was queued. */
    var onWrite: ((Int) -> Unit)? = null

    /** Called after clearReceiveBuffer() emptied the queue. */
    var onClear: (() -> Unit)? = null

    override fun readByte(): Int {
        if (rx.isEmpty()) {
            Thread.sleep(readTimeout.toLong())
            throw SerialTimeoutException()
        }
        return rx.removeFirst()
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        for (i in offset until offset + length) {
            val b = bytes[i].toInt() and 0xFF
            written.add(b)
            rx.addLast(b) // K-line echo
            onWrite?.invoke(b)
        }
    }

    override fun setBreak(on: Boolean) {
        breakLog.add(Pair(System.nanoTime(), on))
    }

    override fun clearReceiveBuffer() {
        rx.clear()
        onClear?.invoke()
    }

    override fun setParity(parity: Parity) {}
    override fun setDtr(on: Boolean) {}
    override fun setRts(on: Boolean) {}
    override fun close() {}
}

/** KWP2000-framed ECU: when a complete request frame has been written it calls [respond] and queues the answer. */
private class Kwp2000Ecu(private val t: SimTransport, private val respond: (List<Int>) -> List<Int>) {
    val requests = ArrayList<List<Int>>()
    private val frame = ArrayList<Int>()

    init {
        t.onWrite = { b ->
            frame.add(b)
            if (frame.size >= needed(frame)) {
                val req = ArrayList(frame)
                frame.clear()
                requests.add(req)
                for (r in respond(req)) t.rx.addLast(r)
            }
        }
    }

    private fun needed(f: List<Int>): Int {
        val fmt = f[0]
        var hdr = 1 + (if ((fmt and 0x80) != 0) 2 else 0)
        val n = fmt and 63
        if (n == 0) {
            if (f.size < hdr + 1) return Int.MAX_VALUE
            val len = f[hdr]
            hdr += 1
            return hdr + len + 1
        }
        return hdr + n + 1
    }
}

/** Independent (test-side) frame builder for ECU -> tester frames with addresses. */
private fun ecuFrame(service: Int, body: List<Int>, dest: Int = 0xF1, src: Int = 0x01): List<Int> {
    val n = body.size + 1
    val out = ArrayList<Int>()
    if (n <= 63) {
        out.add(0x80 or n); out.add(dest); out.add(src)
    } else {
        out.add(0x80); out.add(dest); out.add(src); out.add(n)
    }
    out.add(service)
    out.addAll(body)
    out.add(out.sum() and 0xFF)
    return out
}

private enum class Kw1281Kind { EcuSends, TesterSends }

private class Kw1281Step(val kind: Kw1281Kind, val bytes: List<Int>, val count: Int = 0)

/**
 * KWP1281 ECU: the ECU sends a block byte by byte, the tester answers each byte (except the block end 0x03) with the
 * complement; for blocks the tester sends, the ECU answers each byte (except the block end) with the complement.
 */
private class Kw1281Ecu(private val t: SimTransport, private val steps: List<Kw1281Step>) {
    private var idx = -1
    private var pos = 0
    private var remaining = 0
    var wrongComplementAt = -1
    private var complementsSent = 0

    init {
        t.onWrite = { b -> onTesterByte(b) }
        advance()
    }

    val finished: Boolean get() = idx >= steps.size

    private fun advance() {
        idx++
        pos = 0
        if (idx >= steps.size) return
        val s = steps[idx]
        if (s.kind == Kw1281Kind.EcuSends) {
            t.rx.addLast(s.bytes[0])
            pos = 1
            if (pos >= s.bytes.size) advance()
        } else {
            remaining = s.count
        }
    }

    private fun onTesterByte(b: Int) {
        if (idx >= steps.size) return
        val s = steps[idx]
        if (s.kind == Kw1281Kind.EcuSends) {
            // b is the tester's complement of the byte we just sent
            expectEq(b, s.bytes[pos - 1].inv() and 0xFF, "tester complement of ECU byte #${pos - 1}")
            t.rx.addLast(s.bytes[pos])
            pos++
            if (pos >= s.bytes.size) advance()
        } else {
            remaining--
            if (remaining > 0) {
                var c = b.inv() and 0xFF
                if (complementsSent == wrongComplementAt) c = c xor 0xFF
                complementsSent++
                t.rx.addLast(c)
            } else {
                advance()
            }
        }
    }
}

private fun complementsOf(block: List<Int>) = block.dropLast(1).map { it.inv() and 0xFF }

// ---------------------------------------------------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------------------------------------------------

private fun testMessageFraming() {
    // `84 10 F1 18 02 FF 00` is the documented readDTCByStatus request (KW2000Dialog.ReadFaultCodes)
    val m = Kwp2000Message(0x10, 0xF1, DiagnosticService.readDiagnosticTroubleCodesByStatus, byteArrayOf(0x02, 0xFF.toByte(), 0x00))
    expectEq(m.FormatByte, 0x84, "format byte")
    expectEq(m.DestAddress, 0x10, "dest")
    expectEq(m.SrcAddress, 0xF1, "src")
    expectEq(m.LengthByte, null, "no length byte for short messages")
    expectEq(m.HeaderBytes.map { it.toInt() and 0xFF }, listOf(0x84, 0x10, 0xF1), "header bytes")
    expectEq(m.CalcChecksum(), 0x9E, "checksum")
    expectEq(m.toString(), "84 10 F1 18 02 FF 00 9E (readDiagnosticTroubleCodesByStatus)", "toString")

    // without addresses: format byte is just the length
    val n = Kwp2000Message(DiagnosticService.testerPresent, byteArrayOf(0x01))
    expectEq(n.FormatByte, 0x02, "no-address format byte")
    expectEq(n.DestAddress, null, "no-address dest")
    expectEq(n.HeaderBytes.size, 1, "no-address header size")
    expectEq(n.CalcChecksum(), 0x02 + 0x3E + 0x01, "no-address checksum")

    // long body: format byte 0x80 + separate length byte
    val body = ByteArray(70) { 0x11 }
    val l = Kwp2000Message(0x01, 0xF1, DiagnosticService.transferData, body)
    expectEq(l.FormatByte, 0x80, "long format byte")
    expectEq(l.LengthByte, 71, "long length byte")
    expectEq(l.HeaderBytes.size, 4, "long header size")
    expectEq(l.CalcChecksum(), (0x80 + 0x01 + 0xF1 + 71 + 0x36 + 70 * 0x11) and 0xFF, "long checksum")

    // service naming / classification
    val pos = Kwp2000Message(0xF1, 0x01, DiagnosticService(0x58), byteArrayOf(0x00))
    expect(pos.IsPositiveResponse(DiagnosticService.readDiagnosticTroubleCodesByStatus), "0x58 is the positive response of 0x18")
    expectEq(pos.DescribeService(), "readDiagnosticTroubleCodesByStatus ACK", "positive describe")
    val neg = Kwp2000Message(0xF1, 0x01, DiagnosticService(0x7F), byteArrayOf(0x21, 0x11))
    expectEq(neg.DescribeService(), "readDataByLocalIdentifier NAK serviceNotSupported", "negative describe")
    expectEq(DiagnosticService(0x7F).toString(), "127", "undefined enum value prints as a number")
    expectEq(DiagnosticService.securityAccess.value, 0x27, "service value")
    expectEq(ResponseCode.reqCorrectlyRcvdRspPending.value, 0x78, "pending value")
}

private fun newDialog(t: SimTransport): Pair<KwpCommon, KW2000Dialog> {
    val kwp = KwpCommon(t)
    val d = KW2000Dialog(kwp, 0x01)
    d.P3 = 10
    d.P4 = 1
    return Pair(kwp, d)
}

private fun testKw2000RoundTrip(logged: MutableList<String>) {
    val t = SimTransport()
    val ecu = Kwp2000Ecu(t) { req ->
        // answer readEcuIdentification 9B with "AB"
        if (req[3] == 0x1A) ecuFrame(0x5A, listOf(0x9B, 0x41, 0x42)) else emptyList()
    }
    val (kwp, d) = newDialog(t)

    val resp = d.ReadEcuIdentification()
    expectEq(ecu.requests.size, 1, "one request frame")
    expectEq(t.written, listOf(0x82, 0x01, 0xF1, 0x1A, 0x9B, 0x29), "request bytes on the wire")
    expectEq(resp.map { it.toInt() and 0xFF }, listOf(0x9B, 0x41, 0x42), "response body")
    expect(t.rx.isEmpty(), "all echoes and the whole answer were consumed")
    expectEq(kwp.BytesRead, 8L, "BytesRead counts the 8 answer bytes but not the 6 echoes")
    expect(logged.any { it.startsWith("Sent: 82 01 F1 1A 9B 29") }, "Sent: line logged (VerboseLog)")
    expect(logged.any { it.startsWith("Received: 84 F1 01 5A 9B 41 42 EE") }, "Received: line logged")

    // a long (length-byte) answer to readMemoryByAddress
    val data = List(70) { (it * 3 + 1) and 0xFF }
    val t2 = SimTransport()
    Kwp2000Ecu(t2) { req ->
        expectEq(req.take(8), listOf(0x85, 0x01, 0xF1, 0x23, 0x1F, 0x00, 0x00, 0x46), "readMemoryByAddress request")
        ecuFrame(0x63, data)
    }
    val (_, d2) = newDialog(t2)
    val mem = d2.ReadMemoryByAddress(0x1F0000L, 70)
    expectEq(mem.map { it.toInt() and 0xFF }, data, "70 bytes read through the length-byte frame format")

    // VerboseLog = false routes the trace to the file destination only: nothing on the console callback
    val before = logged.size
    d.VerboseLog = false
    t.rx.clear(); t.written.clear()
    d.ReadEcuIdentification()
    expectEq(logged.size, before, "no console lines when VerboseLog=false")
    d.VerboseLog = true

    // FastTiming: one batched write, same bytes
    d.FastTiming = true
    t.written.clear()
    d.ReadEcuIdentification()
    expectEq(t.written, listOf(0x82, 0x01, 0xF1, 0x1A, 0x9B, 0x29), "FastTiming request bytes")
    d.FastTiming = false
}

private fun testNegativeAndPending() {
    // 7F 21 11 => NegativeResponseException
    val t = SimTransport()
    Kwp2000Ecu(t) { _ -> ecuFrame(0x7F, listOf(0x21, 0x11)) }
    val (_, d) = newDialog(t)
    val ex = expectThrows<NegativeResponseException>("negative response") { d.ReadDataByLocalIdentifier(0x01) }
    expectEq(ex.Kwp2000Message.Body.map { it.toInt() and 0xFF }, listOf(0x21, 0x11), "NRC body")
    expectEq(ex.Kwp2000Message.DescribeService(), "readDataByLocalIdentifier NAK serviceNotSupported", "NRC describe")

    // SecurityAccess returns false on a negative response to the key
    val t2 = SimTransport()
    var calls = 0
    Kwp2000Ecu(t2) { req ->
        calls++
        if (calls == 1) ecuFrame(0x67, listOf(0x01, 0x12, 0x34)) // seed
        else ecuFrame(0x7F, listOf(0x27, 0x35)) // invalidKey
    }
    val (_, d2) = newDialog(t2)
    var seedSeen = listOf<Int>()
    val ok = d2.SecurityAccess(0x01) { seed -> seedSeen = seed.map { it.toInt() and 0xFF }; byteArrayOf(0x56, 0x78) }
    expectEq(seedSeen, listOf(0x12, 0x34), "seed handed to computeKey")
    expect(!ok, "SecurityAccess false on invalidKey")
    expectEq(t2.written.takeLast(8), listOf(0x84, 0x01, 0xF1, 0x27, 0x02, 0x56, 0x78, 0x6D), "key frame (accessMode+1 then key)")

    // 7F 21 78 (response pending) followed by the real answer
    val t3 = SimTransport()
    Kwp2000Ecu(t3) { _ -> ecuFrame(0x7F, listOf(0x21, 0x78)) + ecuFrame(0x61, listOf(0x01, 0xAA)) }
    val (_, d3) = newDialog(t3)
    val r = d3.ReadDataByLocalIdentifier(0x01)
    expectEq(r.map { it.toInt() and 0xFF }, listOf(0x01, 0xAA), "answer after response-pending")

    // corrupted checksum
    val t4 = SimTransport()
    Kwp2000Ecu(t4) { _ ->
        val f = ecuFrame(0x61, listOf(0x01, 0xAA)).toMutableList()
        f[f.size - 1] = f[f.size - 1] xor 0x01
        f
    }
    val (_, d4) = newDialog(t4)
    val ce = expectThrows<IllegalStateException>("checksum mismatch") { d4.ReadDataByLocalIdentifier(0x01) }
    expect(ce.message!!.contains("checksum mismatch"), "checksum message")

    // wrong source address
    val t5 = SimTransport()
    Kwp2000Ecu(t5) { _ -> ecuFrame(0x61, listOf(0x01), src = 0x10) }
    val (_, d5) = newDialog(t5)
    expectThrows<IllegalStateException>("unexpected source address") { d5.ReadDataByLocalIdentifier(0x01) }

    // no answer at all: SerialTimeoutException (C# TimeoutException)
    val t6 = SimTransport()
    t6.readTimeout = 50
    Kwp2000Ecu(t6) { _ -> emptyList() }
    val (_, d6) = newDialog(t6)
    expectThrows<SerialTimeoutException>("no answer") { d6.ReadDataByLocalIdentifier(0x01) }
    // ... which Probe reports as NoResponse
    val pr = d6.Probe(0x21, byteArrayOf(0x01), 40)
    expectEq(pr.Outcome, ProbeOutcome.NoResponse, "probe outcome without answer")
    expectEq(t6.readTimeout, 50, "Probe restores the read timeout")

    // Probe classifies a negative response
    val t7 = SimTransport()
    Kwp2000Ecu(t7) { _ -> ecuFrame(0x7F, listOf(0x30, 0x11)) }
    val (_, d7) = newDialog(t7)
    val p7 = d7.Probe(0x30, byteArrayOf(0x01))
    expectEq(p7.Outcome, ProbeOutcome.Negative, "probe negative")
    expectEq(p7.Nrc, 0x11, "probe NRC")
    expect(!p7.IsSupported, "serviceNotSupported => not supported")

    // stale bytes before the request are dropped by DrainForP3
    val t8 = SimTransport()
    Kwp2000Ecu(t8) { _ -> ecuFrame(0x61, listOf(0x01)) }
    t8.rx.addLast(0xAA); t8.rx.addLast(0xBB)
    val (_, d8) = newDialog(t8)
    d8.ReadDataByLocalIdentifier(0x01)
}

private fun testKwpCommonBytes() {
    val t = SimTransport()
    val kwp = KwpCommon(t)

    kwp.WriteByte(0x12)
    expect(t.rx.isEmpty(), "WriteByte consumes its echo")
    expectEq(t.written, listOf(0x12), "WriteByte writes the byte")

    t.written.clear()
    kwp.WriteBytes(byteArrayOf(1, 2, 3, 4, 5), 2)
    expectEq(t.written, listOf(1, 2, 3, 4, 5), "WriteBytes sub-batched")
    expect(t.rx.isEmpty(), "WriteBytes drains all echoes")
    kwp.WriteBytes(ByteArray(0))
    kwp.WriteBytes(byteArrayOf(9, 8, 7))
    expect(t.rx.isEmpty(), "WriteBytes single group drains echoes")

    // complement handshake
    t.onWrite = { b -> t.rx.addLast(b.inv() and 0xFF) } // ECU answers every byte with its complement (after the echo)
    t.written.clear()
    kwp.WriteByte(0x55)
    kwp.ReadComplement(0x55)
    t.onWrite = { b -> t.rx.addLast(b) } // wrong "complement"
    kwp.WriteByte(0x55)
    val e = expectThrows<IllegalStateException>("wrong complement") { kwp.ReadComplement(0x55) }
    expectEq(e.message, "Received complement \$55 but expected \$AA", "complement error text")

    // ReadByte counts, ReadBytes does not touch the counter
    t.onWrite = null
    t.rx.clear()
    for (b in listOf(1, 2, 3)) t.rx.addLast(b)
    expectEq(kwp.ReadByte(), 1, "ReadByte")
    val buf = ByteArray(2)
    kwp.ReadBytes(buf, 2)
    expectEq(buf.toList(), listOf<Byte>(2, 3), "ReadBytes")
    expectEq(kwp.BytesRead, 1L, "BytesRead counts ReadByte only")
}

private fun decode5Baud(t: SimTransport): List<Int> {
    val ev = t.breakLog
    // ev[0] = setBreak(false) (idle); then 10 bit edges at 200 ms spacing starting 200 ms later
    val bitEvents = ev.subList(1, 11)
    for (i in 1 until bitEvents.size) {
        val dtMs = (bitEvents[i].first - bitEvents[i - 1].first) / 1_000_000.0
        expect(dtMs in 170.0..240.0, "5 baud bit time ~200 ms but was $dtMs ms (bit $i)")
    }
    val lineLow = bitEvents.map { it.second } // setBreak(true) == line low == bit value 0
    return lineLow.map { if (it) 0 else 1 }
}

private fun testWakeUp() {
    // KWP2000 wakeup at address 0x01 (even parity => 0x81): sync 55, keyword 6B 8F (KW 2027)
    val t = SimTransport()
    val kwp = KwpCommon(t)
    t.onClear = {
        t.rx.addLast(0x55); t.rx.addLast(0x6B); t.rx.addLast(0x8F)
        t.onClear = null
    }
    t.onWrite = { b ->
        // tester wrote the complement of the keyword's msb; ECU answers with the complement of the address byte
        expectEq(b, 0x70, "tester complement of keyword msb 8F")
        t.rx.addLast(0x81.inv() and 0xFF)
        t.onWrite = null
    }
    val t0 = System.nanoTime()
    val version = kwp.WakeUp(0x01, evenParity = true)
    val seconds = (System.nanoTime() - t0) / 1e9
    expectEq(version, 2027, "KW version")
    expectEq(kwp.LastSyncByte, 0x55, "LastSyncByte")
    expectEq(t.readTimeout, DefaultTimeoutMilliseconds, "read timeout restored after wakeup")
    expectEq(t.written, listOf(0x70), "only the keyword complement was written")
    expect(seconds in 2.3..3.2, "wakeup takes 300ms + 11 x 200ms (+25ms) but took $seconds s")
    // start bit 0, data bits LSB first of 0x81 (1,0,0,0,0,0,0,1), stop bit 1
    expectEq(decode5Baud(t), listOf(0, 1, 0, 0, 0, 0, 0, 0, 1, 1), "5 baud bit pattern")
    expectEq(Kwp2000Addressing.HeaderAddress(0x01, version), 0x01, "EDC15 header address")

    // deterministic failure signature (soft-brick style $95): stopRetryingOnSyncByte ends the retry loop at once
    val t2 = SimTransport()
    val kwp2 = KwpCommon(t2)
    t2.onClear = { t2.rx.addLast(0x95); t2.onClear = null }
    val ex = expectThrows<IllegalStateException>("unexpected sync byte") {
        kwp2.WakeUp(0x01, evenParity = true, stopRetryingOnSyncByte = { it == 0x95 })
    }
    expectEq(ex.message, "Unexpected sync byte: Expected \$55, Actual \$95", "sync byte message")
    expectEq(kwp2.LastSyncByte, 0x95, "LastSyncByte after failure")
    expectEq(t2.readTimeout, DefaultTimeoutMilliseconds, "read timeout restored after failed wakeup")
}

private fun testKw1281Blocks() {
    val t = SimTransport()
    val kwp = KwpCommon(t)
    val d = KW1281Dialog(kwp)

    val asciiBlock = listOf(0x07, 0x10, 0xF6, 0x56, 0x41, 0x47, 0x31, 0x03) // "VAG1"
    val ack1 = listOf(0x03, 0x12, 0x09, 0x03)
    val eepromReq = listOf(0x06, 0x13, 0x19, 0x04, 0x12, 0x34, 0x03)
    val eepromResp = listOf(0x07, 0x14, 0xEF, 0xDE, 0xAD, 0xBE, 0xEF, 0x03)
    val ack2 = listOf(0x03, 0x16, 0x09, 0x03)
    val sim = Kw1281Ecu(
        t, listOf(
            Kw1281Step(Kw1281Kind.EcuSends, asciiBlock),
            Kw1281Step(Kw1281Kind.TesterSends, emptyList(), 4), // our ACK block
            Kw1281Step(Kw1281Kind.EcuSends, ack1),
            Kw1281Step(Kw1281Kind.TesterSends, emptyList(), 7), // ReadEeprom request
            Kw1281Step(Kw1281Kind.EcuSends, eepromResp),
            Kw1281Step(Kw1281Kind.TesterSends, emptyList(), 4), // our ACK block
            Kw1281Step(Kw1281Kind.EcuSends, ack2),
        )
    )

    val blocks = d.ReceiveBlocks()
    expectEq(blocks.size, 2, "ascii block + ack")
    expect(blocks[0] is AsciiDataBlock, "first block is an AsciiDataBlock")
    expectEq(blocks[0].toString(), "VAG1", "ascii text")
    expect(!(blocks[0] as AsciiDataBlock).MoreDataAvailable, "no more data")
    expect(blocks[1] is AckBlock, "second block is the ACK")

    val eeprom = d.ReadEeprom(0x1234, 4)
    expectEq(eeprom!!.map { it.toInt() and 0xFF }, listOf(0xDE, 0xAD, 0xBE, 0xEF), "ReadEeprom body")
    expect(sim.finished, "script fully consumed")

    val expectedWrites = ArrayList<Int>()
    expectedWrites.addAll(complementsOf(asciiBlock))
    expectedWrites.addAll(listOf(0x03, 0x11, 0x09, 0x03)) // our ACK block (counter 0x11)
    expectedWrites.addAll(complementsOf(ack1))
    expectedWrites.addAll(eepromReq) // title 0x19, count 4, address 12 34, counter 0x13
    expectedWrites.addAll(complementsOf(eepromResp))
    expectedWrites.addAll(listOf(0x03, 0x15, 0x09, 0x03)) // our ACK block (counter 0x15)
    expectedWrites.addAll(complementsOf(ack2))
    expectEq(hexOf(t.written), hexOf(expectedWrites), "bytes the tester wrote (complements + blocks)")
    expect(t.rx.isEmpty(), "receive queue drained")

    // a wrong complement from the ECU while we send a block is a protocol error
    val t2 = SimTransport()
    val d2 = KW1281Dialog(KwpCommon(t2))
    val sim2 = Kw1281Ecu(
        t2, listOf(
            Kw1281Step(Kw1281Kind.EcuSends, listOf(0x03, 0x20, 0x09, 0x03)),
            Kw1281Step(Kw1281Kind.TesterSends, emptyList(), 4),
        )
    )
    val first = d2.ReceiveBlock()
    expect(first is AckBlock, "ACK block received")
    sim2.wrongComplementAt = 1
    val ex = expectThrows<IllegalStateException>("wrong complement while sending a block") {
        d2.SendBlock(mutableListOf(BlockTitle.ACK.value.toByte()))
    }
    expect(ex.message!!.startsWith("Received complement"), "complement error: ${ex.message}")

    // block-end check
    val t3 = SimTransport()
    val d3 = KW1281Dialog(KwpCommon(t3))
    Kw1281Ecu(t3, listOf(Kw1281Step(Kw1281Kind.EcuSends, listOf(0x03, 0x20, 0x09, 0x04))))
    val ex3 = expectThrows<IllegalStateException>("bad block end") { d3.ReceiveBlock() }
    expect(ex3.message!!.startsWith("Received block end \$04 but expected \$03"), "block end message: ${ex3.message}")
}

private fun testBlocksAndInfo() {
    // coding/workshop block + ascii block -> ControllerInfo
    val coding = CodingWscBlock(mutableListOf(0x0A, 0x01, 0xF6.toByte(), 0x00, 0x00, 0xF7.toByte(), 0x30, 0x39, 0x03))
    // data = bytes.Skip(4) = 00 F7 30 39 03 => coding = 0x00F7/2 = 123, workshop = 0x3039 = 12345 (+65536: low bit of F7 set)
    expectEq(coding.SoftwareCoding, 123, "software coding")
    expectEq(coding.WorkshopCode, 12345 + 65536, "workshop code overflow bit")
    expectEq(coding.toString(), "Software Coding 00123, Workshop Code: 77881", "coding text")
    val ascii = AsciiDataBlock(mutableListOf(0x07, 0x02, 0xF6.toByte(), 0x41, 0x42, 0x43, 0x44, 0x03))
    val info = ControllerInfo(listOf(ascii, coding))
    expectEq(info.AsciiText, "ABCD", "ascii text")
    expectEq(info.SoftwareCoding, 123, "info coding")
    expect(info.Text.startsWith("ABCD"), "info text")
    expectEq(Utils.FirstIdentLine(info), "ABCD", "first ident line")
    val ident = ControllerIdent(listOf(ascii, coding))
    expect(ident.Text.contains("Software Coding 00123"), "ident text")

    val fc = FaultCodesBlock(mutableListOf(0x0A, 0x03, 0xFC.toByte(), 0x01, 0x23, 0x45, 0xFF.toByte(), 0xFF.toByte(), 0x88.toByte(), 0x03))
    expectEq(fc.FaultCodes.size, 1, "FaultCode.None is skipped")
    expectEq(fc.FaultCodes[0].toString(), "00291 - 69-00", "fault code text")

    val grp = GroupReadResponseBlock(mutableListOf(0x06, 0x01, 0xE7.toByte(), 0x01, 0x64, 0x32, 0x03))
    expectEq(grp.toString(), "1000 rpm", "group reading text")

    // sensor value formatting (values chosen so no exact-tie rounding is involved)
    expectEq(SensorValue(2, 100, 50).toString(), "10.0 %", "sensor 2")
    expectEq(SensorValue(16, 0x05, 0xA0).toString(), "00000101 10100000", "sensor 16")
    expectEq(SensorValue(44, 12, 34).toString(), "12:34", "sensor 44")
    expectEq(SensorValue(99, 0xFF, 0xFE).toString(), "-2", "sensor 99 signed 16 bit")
    expectEq(SensorValue(9, 1, 126).toString(), "-0.0 Deg", "negative value rounding to zero keeps its sign (.NET Core)")
    expectEq(SensorValue(127, 0x1B, 0x85).toString(), "2005.07.03", "sensor 127 date")
    expectEq(SensorValue(250, 1, 2).toString(), "(250 1 2)", "unknown sensor")

    // Utils
    expectEq(Utils.AdjustParity(0x01, true), 0x81, "even parity")
    expectEq(Utils.AdjustParity(0x01, false), 0x01, "odd parity")
    expectEq(Utils.AdjustParity(0x03, false), 0x83, "odd parity needs the parity bit")
    expectEq(Utils.GetBytes(0x123456L).toList(), listOf<Byte>(0x56, 0x34, 0x12, 0x00), "GetBytes little endian")
    expectEq(Utils.GetShort(byteArrayOf(0x34, 0x12), 0), 0x1234, "GetShort")
    expectEq(Utils.GetBcd(byteArrayOf(0x34, 0x12), 0), 1234, "GetBcd")
    expectEq(Utils.Dump(byteArrayOf(1, 0xAB.toByte())), " 01 AB", "Dump")
    expectEq(Utils.DumpBytes(byteArrayOf(1, 0xAB.toByte())), "\$01 \$AB ", "DumpBytes")
    expectEq(Utils.ParseUint("\$FF"), 255L, "ParseUint hex $")
    expectEq(Utils.ParseUint("0x1000"), 4096L, "ParseUint hex 0x")
    expectEq(Utils.ParseUint("77"), 77L, "ParseUint decimal")
    expectEq(Utils.TryParseUint("file.bin"), null, "TryParseUint rejects a filename")
    expectEq(Utils.TryParseUint("4294967296"), null, "TryParseUint rejects overflow")
    val rot = Utils.RightRotate(0x01, true)
    expectEq(Pair(rot.result, rot.carry), Pair(0x80, true), "RightRotate")
    val sub = Utils.SubtractWithCarry(0x10, 0x20, true)
    expectEq(Pair(sub.result, sub.carry), Pair(0xF0, false), "SubtractWithCarry")
    expectEq(Utils.FindLastIndexOf(listOf<Byte>(1, 2, 3, 2, 3), byteArrayOf(2, 3)), 3, "FindLastIndexOf")

    // addressing
    expectEq(Kwp2000Addressing.HeaderAddress(0x01, 2031), 0x10, "EDC16 header address")
    expectEq(Kwp2000Addressing.HeaderAddress(0x03, 2027), 0x03, "unlisted keeps wakeup address")
    expectEq(Kwp2000Addressing.Candidates(0x03, 2027), listOf(0x03, 0x28), "J2178 fallback")
    expectEq(Kwp2000Addressing.Candidates(0x01, 2027), listOf(0x01), "confirmed => single candidate")
}

private fun testLogging() {
    val lines = ArrayList<String>()
    val files = ArrayList<String>()
    val log = CallbackLog({ lines.add(it) }, { files.add(it) })
    log.Write("a"); log.Write("b"); log.WriteLine("c")
    log.WriteLine("console only", LogDest.Console)
    log.WriteLine("file only", LogDest.File)
    log.WriteLine()
    expectEq(lines, listOf("abc", "console only", ""), "console lines (File dest dropped, Write fragments joined)")
    expectEq(files.size, 3, "file lines")
    expect(files[0].matches(Regex("""\[ *\d+\.\d{3}\] abc""")), "stamped file line: ${files[0]}")
    expect(files[1].endsWith("file only"), "file only line")

    val quiet = ArrayList<String>()
    val q = QuietLog { quiet.add(it) }
    q.WriteLine("Sent: 82 01 F1")
    q.WriteLine("Sending ReadIdent block")
    q.WriteLine("Sector 3 (0x30000-0x40000): unchanged")
    q.WriteLine("Writing 2 of 11 sector(s)")
    q.WriteLine("hidden", LogDest.File)
    expectEq(quiet, listOf("Writing 2 of 11 sector(s)"), "QuietLog keeps status lines, drops traces")

    val old = Program.Log
    val oldDebug = DebugLog
    try {
        val got = ArrayList<String>()
        val fileGot = ArrayList<String>()
        Log = CallbackLog({ got.add(it) }, { fileGot.add(it) })
        DebugLog = false
        Log.WriteFileOnly("trace\n")
        expectEq(fileGot.size, 0, "WriteFileOnly is silent without DebugLog")
        DebugLog = true
        Log.WriteFileOnly("trace")
        Log.WriteLine()
        expectEq(fileGot.size, 1, "WriteFileOnly reaches the file destination with DebugLog")
        // The explicit WriteLine() above is a LogDest.All call, so -- exactly like C# ConsoleLog.WriteLine() --
        // it also puts one EMPTY line on the console. What WriteFileOnly("trace") itself wrote never appears
        // there: the console line is blank.
        expectEq(got, listOf(""), "WriteFileOnly never reaches the console")
    } finally {
        Program.Log = old
        DebugLog = oldDebug
    }
}

fun main() {
    val logged = ArrayList<String>()
    Program.Log = CallbackLog({ synchronized(logged) { logged.add(it) } })

    testMessageFraming()
    testKw2000RoundTrip(logged)
    testNegativeAndPending()
    testKwpCommonBytes()
    testKw1281Blocks()
    testBlocksAndInfo()
    testLogging()
    testWakeUp()

    println("Kwp2000SelfTest OK ($checks checks)")
}
