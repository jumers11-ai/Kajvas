package vagsuite.flash

import vagsuite.io.SerialTimeoutException
import vagsuite.util.hex2
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Manages a dialog with a VW controller using the KWP2000 protocol (port of kw1281/Kwp2000/KW2000Dialog.cs).
 * Mirrors IKW1281Dialog's role for KW1281 -- pulled out as an interface so callers can be tested/extended without
 * depending on the concrete class.
 *
 * PORT: scalar `byte` values are Ints 0..255, `uint` is Long, `ushort` is Int; C# `Service` (alias of
 * DiagnosticService) is [DiagnosticService]; a read timeout (C# TimeoutException) is [SerialTimeoutException];
 * C# InvalidOperationException is [IllegalStateException].
 */
interface IKW2000Dialog {
    /** Inter-command delay (milliseconds) */
    var P3: Int

    /** Inter-byte delay (milliseconds) */
    var P4: Int

    /**
     * True (default) logs [SendMessage]/[ReceiveMessage]'s routine per-field trace lines ("Sent: ...", "RX: format=...",
     * etc.) at the normal, on-screen-visible destination. Set false for callers that call this dialog in a tight loop --
     * e.g. Edc15VM.ReadWriteEeprom's per-byte EEPROM write loop, which can run this up to ~512 times for a full rewrite,
     * each call logging ~5 lines -- to route those SAME lines to LogDest.File instead (still fully captured for later
     * inspection, just not flooding the on-screen log -- see Edc15FlashVM.WriteRaw's doc comment for that history).
     * Mirrors Edc16FlashVM's own `_verboseLog` field, which solves the identical problem for that class's
     * higher-volume TX/RX tracing -- this is the shared-dialog-class equivalent, since KW2000Dialog (unlike
     * Edc16FlashVM's private helpers) is used by many call sites, most of which are low-volume and should keep
     * seeing this by default.
     */
    var VerboseLog: Boolean

    /**
     * When true, [SendMessage] transmits the whole frame in one batched write with no per-byte P4 delay, for a faster
     * request cadence -- used by Live Data Logging's optional "fast timing" mode. Default false (per-byte,
     * spec-conservative).
     */
    var FastTiming: Boolean

    /**
     * When true, the per-frame Sent/Received/RX trace lines are NOT logged at all (neither the output pane nor the
     * log file). Live Data Logging sets this because it streams reads continuously -- the frame trace would flood the
     * UI thread and hang the app. The decoded measuring-block VALUES are unaffected (they go to the data log via the
     * read callbacks).
     */
    var QuietFrames: Boolean

    /** PORT: [dumpFileName] is a path written with java.io.FileOutputStream (C#: File.Create). */
    fun DumpMem(address: Long, length: Long, dumpFileName: String)

    fun StartDiagnosticSession(v1: Int, v2: Int)

    fun EcuReset(value: Int)

    fun ReadMemoryByAddress(address: Long, count: Int): ByteArray

    fun WriteMemoryByAddress(address: Long, count: Int, data: ByteArray): ByteArray

    /**
     * Reads current/stored fault codes via readDiagnosticTroubleCodesByStatus (service 0x18). Reuses the same
     * [FaultCode] type (and 3-byte DTC/status record shape) that KW1281's FaultCodesBlock uses.
     */
    fun ReadFaultCodes(statusMask: Int = 0x02, groupOfDtc: Int = 0xFF00): MutableList<FaultCode>

    /** Clears fault codes via clearDiagnosticInformation (service 0x14). */
    fun ClearFaultCodes(groupOfDtc: ByteArray? = null)

    /**
     * Sends one raw request and reports what came back without throwing -- see [KW2000Dialog.Probe]. Used by
     * Tester.Kwp2000Probe to let the ECU enumerate its own supported services / identification options / local
     * identifiers.
     */
    fun Probe(service: Int, body: ByteArray, timeoutMs: Int = 1000): ProbeResult

    /** Output/actuator test via inputOutputControlByLocalIdentifier (service 0x30). */
    fun IoControlByLocalIdentifier(localIdentifier: Int, controlState: ByteArray): ByteArray

    /** Reads a coding/parameter value via readDataByLocalIdentifier (service 0x21). */
    fun ReadDataByLocalIdentifier(localIdentifier: Int): ByteArray

    /**
     * Reads ECU identification data via readEcuIdentification (service 0x1A). See KW2000Dialog.ReadEcuIdentification's
     * doc comment for the identificationOption values and why this is useful as a bare-minimum KWP2000 connectivity
     * probe.
     */
    fun ReadEcuIdentification(identificationOption: Int = 0x9B): ByteArray

    /** Writes a coding/parameter value via writeDataByLocalIdentifier (service 0x3B). */
    fun WriteDataByLocalIdentifier(localIdentifier: Int, data: ByteArray): ByteArray

    /** Generic seed/key security-access handshake (service 0x27) -- see the implementation's doc comment for details. */
    fun SecurityAccess(accessMode: Int, computeKey: (ByteArray) -> ByteArray): Boolean

    fun SendReceive(service: DiagnosticService, body: ByteArray, excludeAddresses: Boolean = false): Kwp2000Message

    fun SendMessage(service: DiagnosticService, body: ByteArray, excludeAddresses: Boolean = false)

    fun ReceiveMessage(): Kwp2000Message
}

enum class ProbeOutcome {
    /** A positive response (service | 0x40) came back. */
    Positive,

    /** A 0x7F negative response came back; [ProbeResult.Nrc] has the code. */
    Negative,

    /** Nothing came back within the probe timeout. */
    NoResponse,

    /** Something framed came back but wasn't a response to this request. */
    Unexpected,
}

/** One [KW2000Dialog.Probe] result. Response is null unless Positive/Unexpected. */
data class ProbeResult(
    val Outcome: ProbeOutcome,
    val Service: Int,
    val Request: ByteArray,
    val Response: Kwp2000Message?,
    val Nrc: Int?
) {
    val IsSupported: Boolean
        get() = Outcome == ProbeOutcome.Positive ||
            (Outcome == ProbeOutcome.Negative && Nrc != ResponseCode.serviceNotSupported.value)
}

class KW2000Dialog(
    private val _kwpCommon: IKwpCommon,
    private val _controllerAddress: Int
) : IKW2000Dialog {
    /** Inter-command delay (milliseconds) */
    override var P3: Int = 55

    /** Inter-byte delay (milliseconds) */
    override var P4: Int = 5

    override var VerboseLog: Boolean = true

    override var FastTiming: Boolean = false

    override var QuietFrames: Boolean = false

    override fun DumpMem(address: Long, length: Long, dumpFileName: String) {
        FileOutputStream(dumpFileName).use { fs ->
            DumpMem(address, length, fs, dumpFileName)
        }
    }

    /** PORT: stream variant (no file access needed); [name] is only used in the log lines. */
    fun DumpMem(address: Long, length: Long, fs: OutputStream, name: String = "stream") {
        StartDiagnosticSession(0x84, 0x14)

        Thread.sleep(350)

        Log.WriteLine("Saving memory dump to $name")
        DumpMemory(address, length, 32, fs)
        Log.WriteLine("Saved memory dump to $name")

        EcuReset(0x01)
    }

    private fun DumpMemory(startAddr: Long, length: Long, maxReadLength: Int, fs: OutputStream) {
        var addr = startAddr
        while (addr < (startAddr + length)) {
            val readLength = minOf(startAddr + length - addr, maxReadLength.toLong()).toInt()
            try {
                val blockBytes = ReadMemoryByAddress(addr, readLength)
                fs.write(blockBytes, 0, blockBytes.size)

                if (blockBytes.size != readLength) {
                    throw IllegalStateException(
                        "Expected $readLength bytes from ReadMemoryByAddress() but received ${blockBytes.size} bytes"
                    )
                }
            } catch (e: NegativeResponseException) {
                // Access not allowed?
                Log.WriteLine("Failed to read memory.")
            } finally {
                fs.flush()
            }
            addr += maxReadLength
        }
    }

    override fun StartDiagnosticSession(v1: Int, v2: Int) {
        val responseMessage = SendReceive(
            DiagnosticService.startDiagnosticSession,
            byteArrayOf(v1.toByte(), v2.toByte())
        )
        if ((responseMessage.Body[0].toInt() and 0xFF) != v1) {
            throw IllegalStateException("Unexpected diagnosticMode: ${hex2(responseMessage.Body[0].toInt())}")
        }
    }

    override fun EcuReset(value: Int) {
        @Suppress("UNUSED_VARIABLE")
        val responseMessage = SendReceive(DiagnosticService.ecuReset, byteArrayOf(value.toByte()))
    }

    override fun ReadMemoryByAddress(address: Long, count: Int): ByteArray {
        val addressBytes = Utils.GetBytes(address)

        val responseMessage = SendReceive(
            DiagnosticService.readMemoryByAddress,
            byteArrayOf(
                addressBytes[2], addressBytes[1], addressBytes[0],
                count.toByte()
            )
        )

        return responseMessage.Body.toByteArray()
    }

    override fun WriteMemoryByAddress(address: Long, count: Int, data: ByteArray): ByteArray {
        val addressBytes = Utils.GetBytes(address)

        val messageBytes = ArrayList<Byte>()
        messageBytes.add(addressBytes[2])
        messageBytes.add(addressBytes[1])
        messageBytes.add(addressBytes[0])
        messageBytes.add(count.toByte())
        for (b in data) messageBytes.add(b)

        val responseMessage = SendReceive(
            DiagnosticService.writeMemoryByAddress,
            messageBytes.toByteArray()
        )

        return responseMessage.Body.toByteArray()
    }

    /**
     * readDiagnosticTroubleCodesByStatus (0x18). Defaults: status mask 0x02, group 0xFF00 (request
     * `84 10 F1 18 02 FF 00`). The reply body is `count, then count x [DTC hi, DTC lo, status]` (e.g.
     * `58 08 4C 66 40 40 E2 40 ...`) -- the count byte is a real field, so it's read as one; if the count doesn't
     * match the body length the whole body is treated as 3-byte records instead (older ISO14230-3 layouts have no
     * count).
     */
    override fun ReadFaultCodes(statusMask: Int, groupOfDtc: Int): MutableList<FaultCode> {
        val responseMessage = SendReceive(
            DiagnosticService.readDiagnosticTroubleCodesByStatus,
            byteArrayOf(statusMask.toByte(), ((groupOfDtc shr 8) and 0xFF).toByte(), (groupOfDtc and 0xFF).toByte())
        )

        val body = responseMessage.Body
        val faultCodes = ArrayList<FaultCode>()
        if (body.size == 0) {
            return faultCodes
        }

        val first = body[0].toInt() and 0xFF
        val offset = if (body.size == 1 + first * 3) 1 else 0
        if (offset == 0 && body.size % 3 != 0) {
            Log.WriteLine(
                "Warning: readDTCByStatus body length ${body.size} matches neither " +
                    "'count + 3-byte records' (count byte \$${hex2(first)}) nor plain 3-byte records."
            )
        }

        var i = offset
        while (i + 2 < body.size) {
            val dtc = ((body[i].toInt() and 0xFF) shl 8) or (body[i + 1].toInt() and 0xFF)
            val status = body[i + 2].toInt() and 0xFF

            val faultCode = FaultCode(dtc, status)
            if (faultCode != FaultCode.None) {
                faultCodes.add(faultCode)
            }
            i += 3
        }

        return faultCodes
    }

    /**
     * Clears fault codes via clearDiagnosticInformation (0x14). groupOfDtc defaults to the 2-byte 0xFF00 group
     * (request `83 10 F1 14 FF 00`, ACKed `54 FF 00`). Pass a different value if another ECU wants e.g. the 3-byte
     * 0xFFFFFF form.
     */
    override fun ClearFaultCodes(groupOfDtc: ByteArray?) {
        val group = groupOfDtc ?: byteArrayOf(0xFF.toByte(), 0x00)
        SendReceive(DiagnosticService.clearDiagnosticInformation, group)
    }

    /**
     * Output/actuator test via inputOutputControlByLocalIdentifier (0x30): body is [localIdentifier, ...controlState].
     * What controlState means (and what localIdentifier values are valid) is entirely ECU/software-version specific --
     * unlike KW1281's ActuatorTest, there's no single well-known value space here.
     */
    override fun IoControlByLocalIdentifier(localIdentifier: Int, controlState: ByteArray): ByteArray {
        val body = ArrayList<Byte>()
        body.add(localIdentifier.toByte())
        for (b in controlState) body.add(b)
        val responseMessage = SendReceive(DiagnosticService.inputOutputControlByLocalIdentifier, body.toByteArray())
        return responseMessage.Body.toByteArray()
    }

    /** Reads a coding/parameter value via readDataByLocalIdentifier (0x21). */
    override fun ReadDataByLocalIdentifier(localIdentifier: Int): ByteArray {
        val responseMessage = SendReceive(DiagnosticService.readDataByLocalIdentifier, byteArrayOf(localIdentifier.toByte()))
        return responseMessage.Body.toByteArray()
    }

    /**
     * Reads ECU identification data via readEcuIdentification (0x1A): body is [identificationOption]. ISO14230-3
     * defines a range of standard option values (0x80 = ECUIdentificationDataTable, 0x90 = VIN, etc.), but VAG
     * overloads 0x9B specifically: VAG ECUs respond to 0x9B with the spare-part number and software-ID string (e.g.
     * "022906032GK 6243...MOTRONIC ME7.1.*G...") rather than the generic-spec calibration date, so that's the default
     * here.
     *
     * Unlike every other KWP2000 request this app sends, readEcuIdentification does NOT need a prior
     * startDiagnosticSession -- ISO14230-3 6.1.1 lists it as one of the services already active in the default
     * standardSession right after startCommunication/wakeup. That makes this useful as a bare-minimum KWP2000
     * connectivity probe: if this gets a real response but startDiagnosticSession still doesn't, the wakeup/addressing
     * is fine and the problem is specifically in the diagnostic-session step (wrong subfunction, wrong timing, etc.)
     * rather than in KWP2000 communication as a whole.
     */
    override fun ReadEcuIdentification(identificationOption: Int): ByteArray {
        val responseMessage = SendReceive(DiagnosticService.readEcuIdentification, byteArrayOf(identificationOption.toByte()))
        return responseMessage.Body.toByteArray()
    }

    /**
     * Writes a coding/parameter value via writeDataByLocalIdentifier (0x3B): body is [localIdentifier, ...data]. This
     * is very likely gated behind a prior successful SecurityAccess on a real ECU.
     */
    override fun WriteDataByLocalIdentifier(localIdentifier: Int, data: ByteArray): ByteArray {
        val body = ArrayList<Byte>()
        body.add(localIdentifier.toByte())
        for (b in data) body.add(b)
        val responseMessage = SendReceive(DiagnosticService.writeDataByLocalIdentifier, body.toByteArray())
        return responseMessage.Body.toByteArray()
    }

    /**
     * Generic seed/key security-access handshake (0x27): requests a seed at [accessMode], and if the ECU returns a
     * non-zero seed, calls [computeKey] to turn it into a key and sends that back at [accessMode] + 1. Mirrors the
     * handshake Edc15VM.ReadWriteEeprom does inline (see its LVL41Auth) but with the seed-to-key algorithm pulled out
     * as a parameter, since EDC16's algorithm and access-level byte aren't known yet -- this is meant to be reused
     * once those are confirmed, not to replace Edc15VM's own EDC15-specific call site. Returns true if the ECU
     * accepted the key (or no key was needed because it was already unlocked).
     */
    override fun SecurityAccess(accessMode: Int, computeKey: (ByteArray) -> ByteArray): Boolean {
        val seedResponse = SendReceive(DiagnosticService.securityAccess, byteArrayOf(accessMode.toByte()))
        val seedBytes = seedResponse.Body.drop(1).toByteArray()

        if (seedBytes.isEmpty() || seedBytes.all { it.toInt() == 0 }) {
            // Already unlocked / no seed challenge required.
            return true
        }

        val keyBytes = computeKey(seedBytes)
        val keyMessage = ArrayList<Byte>()
        keyMessage.add(((accessMode + 1) and 0xFF).toByte())
        for (b in keyBytes) keyMessage.add(b)

        try {
            SendReceive(DiagnosticService.securityAccess, keyMessage.toByteArray())
            return true
        } catch (e: NegativeResponseException) {
            return false
        }
    }

    /**
     * Sends [service] with [body] once and classifies the reply instead of throwing. The point is to let the ECU
     * document itself: ISO 14230-3 requires a negative response for anything it doesn't do, and the code it picks says
     * why -- 0x11 serviceNotSupported means the SID isn't implemented at all, while 0x12 (subfunction/format), 0x13
     * (length), 0x22 (conditions), 0x31 (out of range), 0x33 (security) or 0x80 (not in this session) all mean the SID
     * exists and only the argument was wrong. reqCorrectlyRcvdRspPending (0x78) is followed up like every other call.
     *
     * Runs with the interface read timeout lowered to [timeoutMs] (the default 8 s makes a 256-entry sweep take
     * forever when a few entries stay silent) and per-field trace logging off; both are restored before returning.
     */
    override fun Probe(service: Int, body: ByteArray, timeoutMs: Int): ProbeResult {
        val savedTimeout = _kwpCommon.Interface.readTimeout
        val savedVerbose = VerboseLog
        _kwpCommon.Interface.readTimeout = timeoutMs
        VerboseLog = false
        val request = ByteArray(body.size + 1)
        request[0] = service.toByte()
        System.arraycopy(body, 0, request, 1, body.size)
        try {
            val response = SendReceive(DiagnosticService(service), body)
            return ProbeResult(ProbeOutcome.Positive, service, request, response, null)
        } catch (ex: NegativeResponseException) {
            val m = ex.Kwp2000Message
            val nrc = if (m.Body.size > 1) (m.Body[1].toInt() and 0xFF) else null
            return ProbeResult(ProbeOutcome.Negative, service, request, m, nrc)
        } catch (ex: SerialTimeoutException) {
            _kwpCommon.Interface.clearReceiveBuffer()
            return ProbeResult(ProbeOutcome.NoResponse, service, request, null, null)
        } catch (ex: IllegalStateException) {
            // ReceiveFollowUp's "Unexpected response"/address checks -- something framed came
            // back that isn't ours. Drain and move on rather than abort the whole sweep.
            _kwpCommon.Interface.clearReceiveBuffer()
            return ProbeResult(ProbeOutcome.Unexpected, service, request, null, null)
        } finally {
            _kwpCommon.Interface.readTimeout = savedTimeout
            VerboseLog = savedVerbose
        }
    }

    override fun SendReceive(service: DiagnosticService, body: ByteArray, excludeAddresses: Boolean): Kwp2000Message {
        for (attempt in 1..MaxSendAttempts) {
            SendMessage(service, body, excludeAddresses)

            val message: Kwp2000Message
            try {
                message = ReceiveMessage()
            } catch (ex: SerialTimeoutException) {
                if (attempt < MaxSendAttempts) {
                    Log.WriteLine(
                        "No response to $service; resending (attempt ${attempt + 1}/$MaxSendAttempts)..."
                    )
                    // Discard any stray/partial bytes before resending so a late-arriving fragment
                    // of this timed-out attempt can't be misread as the start of the next response.
                    _kwpCommon.Interface.clearReceiveBuffer()
                    continue
                }
                throw ex
            }

            return ReceiveFollowUp(service, message)
        }

        // Unreachable: the final iteration's timeout (if any) isn't caught above, so
        // it propagates instead of falling through to here.
        throw SerialTimeoutException("No response to $service after $MaxSendAttempts attempts.")
    }

    /**
     * Validates a just-received response to [service], following any "response pending" (0x78) NAKs by waiting for
     * the real response -- split out from [SendReceive] so only the very first receive of a fresh attempt is eligible
     * for the resend-on-timeout behavior above; a timeout while waiting out a response-pending chain means the ECU
     * already acknowledged the request and is just slow, so resending the request from scratch here would be wrong.
     */
    private fun ReceiveFollowUp(service: DiagnosticService, firstMessage: Kwp2000Message): Kwp2000Message {
        var message = firstMessage
        while (true) {
            if (message.SrcAddress != null) {
                if (message.SrcAddress != _controllerAddress) {
                    throw IllegalStateException("Unexpected SrcAddress: ${hex2(message.SrcAddress!!)}")
                }

                if (message.DestAddress != TesterAddress) {
                    throw IllegalStateException("Unexpected DestAddress: ${message.DestAddress?.let { hex2(it) } ?: ""}")
                }
            }

            if (message.Service.value == 0x7F) {
                if ((message.Body[0].toInt() and 0xFF) == service.value &&
                    (message.Body[1].toInt() and 0xFF) == ResponseCode.reqCorrectlyRcvdRspPending.value
                ) {
                    message = ReceiveMessage()
                    continue
                }
                throw NegativeResponseException(message)
            }

            if (!message.IsPositiveResponse(service)) {
                throw IllegalStateException("Unexpected response: ${message.Service}")
            }

            return message
        }
    }

    /**
     * Waits P3 while listening. Bytes left over from the previous reply (a second response frame, a late answer) are
     * dropped and logged; otherwise they would be read as the start of the next reply and that read fails. Seen on an
     * MK60 ABS (1C0 907 379): after readEcuIdentification 1A 9B the next testerPresent "timed out" on leftover bytes.
     * P3 restarts after each dropped byte, because it counts from the unit's last byte.
     */
    private fun DrainForP3() {
        val link = _kwpCommon.Interface
        val previous = link.readTimeout
        val stale = ArrayList<Int>()
        try {
            var deadline = System.nanoTime() + 1_000_000L * P3
            while (true) {
                val left = (deadline - System.nanoTime()) / 1_000_000L
                if (left <= 0) {
                    break
                }
                link.readTimeout = left.toInt()
                try {
                    stale.add(link.readByte())
                } catch (e: SerialTimeoutException) {
                    continue
                }
                deadline = System.nanoTime() + 1_000_000L * P3
                if (stale.size >= 512) {
                    break // a babbling line: stop listening and send anyway
                }
            }
        } finally {
            link.readTimeout = previous
        }
        if (stale.size > 0) {
            Log.WriteLine("Dropped before request: ${stale.joinToString(" ") { hex2(it) }}")
        }
    }

    override fun SendMessage(service: DiagnosticService, body: ByteArray, excludeAddresses: Boolean) {
        fun Sleep(ms: Int) {
            val maxTick = System.nanoTime() + 1_000_000L * ms
            while (maxTick - System.nanoTime() > 0) {
                Thread.onSpinWait()
            }
        }

        val message: Kwp2000Message = if (excludeAddresses) {
            Kwp2000Message(service, body)
        } else {
            Kwp2000Message(_controllerAddress, TesterAddress, service, body)
        }
        val checksum = message.CalcChecksum()
        DrainForP3()

        if (FastTiming) {
            // One batched write (LinuxInterface/FTDI send it back-to-back and drain the K-line
            // echo in one go) -- drops the per-byte P4 delay that otherwise dominates a short
            // request. Same primitive the EDC16 flash transfer uses.
            val frame = ArrayList<Byte>(message.HeaderBytes)
            frame.add(message.Service.value.toByte())
            frame.addAll(message.Body)
            frame.add(checksum.toByte())
            _kwpCommon.WriteBytes(frame.toByteArray())
        } else {
            for (b in message.HeaderBytes) {
                _kwpCommon.WriteByte(b.toInt() and 0xFF)
                Sleep(P4)
            }

            _kwpCommon.WriteByte(message.Service.value)
            Sleep(P4)

            for (b in message.Body) {
                _kwpCommon.WriteByte(b.toInt() and 0xFF)
                Sleep(P4)
            }

            _kwpCommon.WriteByte(checksum)
        }

        // See VerboseLog's own doc comment -- File-only for high-volume callers (a full EEPROM
        // rewrite can call this ~512 times) instead of the default/visible destination.
        if (!QuietFrames) {
            Log.WriteLine("Sent: $message", if (VerboseLog) LogDest.All else LogDest.File)
        }
    }

    /**
     * Reads and parses one KWP2000 response message. Logs each header field as soon as it's read
     * (format/address/length/service bytes -- never the body, which for a bulk transfer caller like ME7.5's
     * memory-read loop could be hundreds of calls long and would flood the log) specifically so that if a ReadByte
     * call times out or fails partway through, the log still shows exactly how far the response got before failing --
     * e.g. "did the format byte arrive at all?" -- rather than only the caller's own generic "Failed to read byte from
     * UART" with no indication of what, if anything, came back first. The final "Received: ..." line still covers the
     * full parsed message on success, including its body.
     */
    override fun ReceiveMessage(): Kwp2000Message {
        // See VerboseLog's own doc comment -- File-only for high-volume callers instead of the
        // default/visible destination. Computed once per call rather than inline at each site
        // below purely for brevity; VerboseLog itself can still change between calls (nothing
        // here caches it beyond one ReceiveMessage invocation).
        val dest = if (VerboseLog) LogDest.All else LogDest.File
        // QuietFrames (Live Data) suppresses the whole per-frame trace; otherwise route it to
        // the output pane (verbose) or the file only.
        fun Rx(line: String) {
            if (!QuietFrames) Log.WriteLine(line, dest)
        }

        val formatByte = _kwpCommon.ReadByte()
        Rx("  RX: format=0x${hex2(formatByte)}")

        var destAddress: Int? = null
        var srcAddress: Int? = null
        if ((formatByte and 0x80) == 0x80) {
            destAddress = _kwpCommon.ReadByte()
            srcAddress = _kwpCommon.ReadByte()
            Rx("  RX: dest=0x${hex2(destAddress)} src=0x${hex2(srcAddress)}")
        }
        var lengthByte: Int? = null
        if ((formatByte and 63) == 0) {
            lengthByte = _kwpCommon.ReadByte()
            Rx("  RX: length=0x${hex2(lengthByte)}")
        }
        val bodyLength = (lengthByte ?: (formatByte and 63)) - 1
        val service = DiagnosticService(_kwpCommon.ReadByte())
        Rx("  RX: service=0x${hex2(service.value)} (bodyLength=$bodyLength)")
        val body = ArrayList<Byte>()
        for (i in 0 until bodyLength) {
            body.add(_kwpCommon.ReadByte().toByte())
        }
        val checksum = _kwpCommon.ReadByte()

        val message = Kwp2000Message(
            formatByte, destAddress, srcAddress, lengthByte, service, body, checksum
        )
        Rx("Received: $message")
        val calculated = message.CalcChecksum()
        if (checksum != calculated) {
            // Debug.Assert only in the message itself: a corrupted response (a seed, say) was
            // accepted in Release. Throwing lets the caller's retry handle it.
            throw IllegalStateException(
                "KWP2000 response checksum mismatch (got 0x${hex2(checksum)}, expected 0x${hex2(calculated)})."
            )
        }
        return message
    }

    private companion object {
        const val TesterAddress: Int = 0xF1

        /**
         * How many times to (re)send a request if the ECU never answers at all. Set to 1 (no
         * resend): a non-responding ECU never recovers on a later attempt -- a
         * startDiagnosticSession timeout fails identically on every attempt, with zero response
         * each time, so resending never once recovers a response; it just burns an extra receive
         * timeout (each attempt waits out the full timeout before giving up) on every genuine
         * failure. So a non-responding ECU fails fast instead of wasting that time.
         */
        const val MaxSendAttempts: Int = 1
    }
}
