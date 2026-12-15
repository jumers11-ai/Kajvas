package vagsuite.flash

import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport
import vagsuite.util.hex2

/**
 * PORT: C# `IInterface.DefaultTimeoutMilliseconds` (a default interface member, 8 s for every interface
 * implementation). [SerialTransport] has no such member, so the constant lives here.
 */
const val DefaultTimeoutMilliseconds: Int = 8000

/**
 * Port of kw1281/KwpCommon.cs. PORT: scalar `byte` values are Ints 0..255 (like [SerialTransport.readByte]);
 * `uint`/`long` stay Long.
 */
interface IKwpCommon {
    /** PORT: the C# `IInterface` is a [SerialTransport]. */
    val Interface: SerialTransport

    /**
     * Bytes read from the ECU so far (echoes excluded): lets a caller tell "the
     * ECU never answered" from "the answer broke off".
     */
    val BytesRead: Long

    /**
     * @param isStopRequested
     * Optional; polled between this method's own internal retry attempts (see the
     * implementation's doc comment) so a global Stop doesn't have to wait out this wakeup's
     * entire up-to-3-tries/1-second-sleep-each retry ceiling before it's noticed -- only the
     * single attempt already in flight when Stop was pressed. Defaults to null (never
     * checked) so existing callers that don't care about interactive stopping are unaffected.
     * @param stopRetryingOnSyncByte
     * Optional; given the [LastSyncByte] just read on a failed attempt, returns true
     * to STOP the internal retry loop immediately instead of burning the remaining tries and
     * their 1-second sleeps. For a DETERMINISTIC condition that won't change on retry -- e.g. an
     * EDC15 soft-brick answering 9600 with a consistent $95/$B5, which the caller then handles by
     * switching to recovery mode -- retrying is pure wasted time. Null (the default) preserves the
     * full 3-try behavior for every existing caller and every other kind of failure.
     */
    fun WakeUp(
        controllerAddress: Int, evenParity: Boolean = false, failQuietly: Boolean = false,
        isStopRequested: (() -> Boolean)? = null, stopRetryingOnSyncByte: ((Int) -> Boolean)? = null
    ): Int

    /**
     * One ISO 14230 fast-init attempt to [targetAddress]: a 25 ms break-low
     * pulse, then StartCommunication at Twup, at 10400 baud. Returns the KWP2000 protocol
     * version, or 0 if no StartCommunication response was seen. Bit-banged over USB-serial it
     * is probabilistic, so callers retry; the break pulse works on FTDI and CH340 KKL cables.
     */
    fun TryFastInit(targetAddress: Int): Int

    /**
     * The raw sync byte read on the most recent [WakeUp] attempt (the value seen
     * where $55 was expected), or -1 if no byte was read. Lets a caller distinguish a specific
     * ECU-state signature -- e.g. an EDC15 soft-brick answering 9600 with a consistent $95/$B5 --
     * from ordinary noise, which [WakeUp] itself flattens into a generic failure.
     */
    val LastSyncByte: Int

    fun ReadByte(): Int

    /** Write a byte to the interface and receive its echo. */
    fun WriteByte(b: Int)

    /**
     * Write every byte in [bytes] and discard all of their echoes, in groups
     * of [subBatchSize] bytes at a time (one [SerialTransport.write] call + one [SerialTransport.readBytes] call per
     * group) rather than `bytes.size` individual [WriteByte] round trips. See Edc15FlashVM.SendFlashWriteChunk for
     * the full history.
     *
     * This used to write+drain the ENTIRE array as a single group (no sub-batching at
     * all). A real-hardware capture (KWHack21.log) taken against that version showed a write
     * getting considerably further than before (past 50%, up from 32%) but with a markedly
     * higher rate of the loader NAK'ing individual chunks with a checksum error (0x7F where
     * 0x76 was expected) -- a real rejection by the loader's own message-checksum check
     * (see Loader.a66's E128/E082), not a framing/misalignment bug in this method. See
     * Edc15FlashVM.WriteRaw's doc comment for the corrected understanding of
     * WHY grouping helps at all (pipelining transmit/echo across a group instead of forcing a
     * full round trip per byte) -- the same logic applies here to explain why an unbounded group
     * size made NAKs worse: at some group size, whatever's actually marginal about this
     * particular K-line connection (cable/grounding/noise -- unconfirmed) apparently can't keep
     * up with an uninterrupted burst that long, without needing to invoke UART pacing at all.
     *
     * Tuning history: 16 (KWHack21.log's follow-up) got a full write to succeed
     * (KWHack24.log) at maxAttempts=5, with only ~2.2% of chunks needing even one retry and just
     * one chunk needing a second. That safety margin was spent on speed -- raised to 64, which
     * (KWHack25.log) not only held up but improved: write time dropped from 9m47s to 3m28s, with
     * 27/~2098 chunks needing one retry and, notably, ZERO needing a second (down from 1 at 16) --
     * no sign this connection's NAK rate is sensitive to group size in the 16-64 range, at least
     * on the hardware tested so far. Raised again to 128, which also held up -- at that point the
     * user confirmed it was time to drop sub-batching entirely (and separately noted the earlier
     * first-read-attempt failures, from around when this ladder started, had also stopped
     * recurring -- consistent with those being unrelated transient connection hiccups rather than
     * anything caused by this method's tuning). Defaulted to Int.MaxValue rather
     * than literally removing the sub-batching mechanism: with every real chunk this app ever
     * builds far smaller than that (the largest, flash-write chunks, top out around 256 bytes --
     * see Edc15FlashVM.WriteFlashBlock's 0xF9 cap), this always sends the
     * whole buffer as one group in practice, while leaving the knob in place (and its full tuning
     * history documented here) in case a future real-hardware regression ever needs it dialed
     * back down again rather than reinventing this from scratch.
     */
    fun WriteBytes(bytes: ByteArray, subBatchSize: Int = Int.MAX_VALUE)

    /**
     * Reads exactly [count] bytes into [buffer] (from index
     * 0) as one operation via [SerialTransport.readBytes], rather than
     * [count] individual [ReadByte] calls. Unlike
     * [WriteBytes], this has no sub-batching/backpressure concern to worry about:
     * the caller is purely draining data the ECU already decided to send (e.g.
     * Edc15FlashVM.ReadFlashDataPacket's data loop) -- nothing this app does
     * on the read side can outrun or get ahead of the ECU's own transmission, so there's no
     * backpressure for a smaller read to preserve. Safe to read in one full-size call.
     */
    fun ReadBytes(buffer: ByteArray, count: Int)

    fun ReadComplement(b: Int)
}

class KwpCommon(override val Interface: SerialTransport) : IKwpCommon {

    /** @inheritDoc */
    @Volatile
    override var LastSyncByte: Int = -1
        private set

    override fun WakeUp(
        controllerAddress: Int, evenParity: Boolean, failQuietly: Boolean,
        isStopRequested: (() -> Boolean)?, stopRetryingOnSyncByte: ((Int) -> Boolean)?
    ): Int {
        LastSyncByte = -1
        // PORT: the C# disables garbage collection around this time-critical method
        // (GC.TryStartNoGCRegion(1 MB) ... GC.EndNoGCRegion()). The JVM has no such API; like the C# on Mono/Android
        // (where the call is "not implemented") this is simply skipped, silently (no warning line).

        var protocolVersion = 0
        Interface.readTimeout = 2 * 1000
        try {
            val maxTries = 3
            for (i in 1..maxTries) {
                try {
                    protocolVersion = WakeUpNoRetry(controllerAddress, evenParity)
                    break
                } catch (ex: Exception) {
                    Log.WriteLine(ex.message ?: "")

                    // A caller can mark the sync byte just read as a DETERMINISTIC condition that
                    // won't change on retry (e.g. an EDC15 soft-brick answers 9600 with a
                    // consistent $95/$B5 -- confirmed reliable on the first probe). When it does,
                    // stop immediately and rethrow so the caller can act on it (switch to recovery
                    // mode) instead of burning the remaining tries and their 1-second sleeps. Any
                    // other failure (including ordinary transient noise) still gets the full retry.
                    if (stopRetryingOnSyncByte?.invoke(LastSyncByte) == true) {
                        throw ex
                    }

                    // Checked here, before committing to another attempt (and its 1-second
                    // sleep), rather than only where the caller's own outer retry loop checks
                    // between whole Connect attempts -- this wakeup already burns up to 3
                    // tries on its own, and without this a Stop press mid-wakeup wouldn't be
                    // noticed until all of them (plus whatever else the current Connect
                    // attempt goes on to try) had run their course.
                    if (i < maxTries && isStopRequested?.invoke() == true) {
                        throw OperationCanceledException("Stopped during wakeup retry.")
                    }

                    if (i < maxTries) {
                        Log.WriteLine("Retrying wakeup message...")
                        Thread.sleep(1000L)
                    } else {
                        if (!failQuietly) {
                            Log.WriteLine()
                            Log.WriteLine("Controller did not wake up.")
                            Log.WriteLine("    - Are you using a supported cable?")
                            Log.WriteLine("    - Is the cable plugged in and any necessary drivers installed?")
                            Log.WriteLine("    - Is the ignition on?")
                            Log.WriteLine("    - Is the controller address correct?")
                            Log.WriteLine("    - Is the baud rate correct (unexpected sync byte errors)? Try 10400, 9600, 4800.")
                            Log.WriteLine("You can try other software (e.g. VCDS-Lite) to verify that the cable/drivers/address are ok.")
                        }
                        throw UnableToProceedException()
                    }
                }
            }
        } finally {
            Interface.readTimeout = DefaultTimeoutMilliseconds
        }

        return protocolVersion
    }

    private fun WakeUpNoRetry(controllerAddress: Int, evenParity: Boolean): Int {
        Thread.sleep(300L)

        BitBang5Baud(controllerAddress, evenParity)

        // Throw away anything that might be in the receive buffer
        Interface.clearReceiveBuffer()

        Log.WriteLine("Reading sync byte")

        // Buffer logging in memory until we're done with the wakeup, which is sensitive to timing
        val logLines = ArrayList<String>()

        val syncByte = Interface.readByte()
        LastSyncByte = syncByte

        if (syncByte != 0x55) {
            throw IllegalStateException(
                "Unexpected sync byte: Expected \$55, Actual \$${hex2(syncByte)}"
            )
        }

        val protocolVersion: Int
        try {
            val keywordLsb = Interface.readByte()
            logLines.add("Keyword Lsb \$${hex2(keywordLsb)}")

            val keywordMsb = ReadByte()
            logLines.add("Keyword Msb \$${hex2(keywordMsb)}")

            protocolVersion = ((keywordMsb and 0x7F) shl 7) + (keywordLsb and 0x7F)
            logLines.add("Protocol is KW $protocolVersion (8N1)")

            BusyWait.Delay(25)

            val complement = keywordMsb.inv() and 0xFF
            WriteByte(complement)
        } finally {
            for (line in logLines) {
                Log.WriteLine(line)
            }
        }

        if (protocolVersion >= 2000) {
            ReadComplement(
                Utils.AdjustParity(controllerAddress, evenParity)
            )
        }

        return protocolVersion
    }

    @Volatile
    override var BytesRead: Long = 0
        private set

    override fun ReadByte(): Int {
        val b = Interface.readByte()
        BytesRead++
        return b
    }

    override fun WriteByte(b: Int) {
        WriteByteAndDiscardEcho(b)
    }

    override fun WriteBytes(bytes: ByteArray, subBatchSize: Int) {
        if (bytes.isEmpty()) {
            return
        }

        val batch = maxOf(1, subBatchSize)
        var offset = 0
        while (offset < bytes.size) {
            val count = minOf(batch, bytes.size - offset)
            val group = ByteArray(count)
            System.arraycopy(bytes, offset, group, 0, count)

            Interface.write(group)
            val echoes = ByteArray(count)
            Interface.readBytes(echoes, count)

            offset += count
        }
    }

    override fun ReadBytes(buffer: ByteArray, count: Int) {
        Interface.readBytes(buffer, count)
    }

    override fun ReadComplement(b: Int) {
        val expectedComplement = b.inv() and 0xFF
        val actualComplement = Interface.readByte()
        if (actualComplement != expectedComplement) {
            throw IllegalStateException(
                "Received complement \$${hex2(actualComplement)} but expected \$${hex2(expectedComplement)}"
            )
        }
    }

    /**
     * Send a byte at 5 baud manually to the interface. The byte will be sent as
     * 1 start bit, 7 data bits, 1 parity bit (even or odd), 1 stop bit.
     * https://www.blafusel.de/obd/obd2_kw1281.html
     *
     * @param evenParity False for odd parity (KWP1281), true for even parity (KWP2000).
     */
    private fun BitBang5Baud(value: Int, evenParity: Boolean) {
        var b = Utils.AdjustParity(value, evenParity)

        val bitsPerSec = 5
        val msPerBit = (1000 / bitsPerSec).toLong()

        val waiter = BusyWait(msPerBit)

        // Delay the appropriate amount and then set/clear the TxD line
        fun BitBang(bit: Boolean) {
            waiter.DelayUntilNextCycle()
            Interface.setBreak(!bit)
        }

        // The first call to SetBreak takes extra time (at least with an FTDI cable on Linux)
        // so do that here outside of the timing loop. Since the break state should already be
        // false, this should have no effect other than to delay a couple milliseconds and it
        // makes the timing of the rest of the bits be more accurate.
        Interface.setBreak(false)

        BitBang(false) // Start bit

        for (i in 0 until 8) {
            val bit = (b and 1) == 1
            BitBang(bit)
            b = b shr 1
        }

        BitBang(true) // Stop bit

        BusyWait.Delay(msPerBit)
    }

    /** Write a byte to the interface and read/discard its echo. */
    private fun WriteByteAndDiscardEcho(b: Int) {
        Interface.writeByte(b)
        @Suppress("UNUSED_VARIABLE")
        val echo = Interface.readByte()
        // (C#: the echo == b check is compiled out with #if false)
    }

    override fun TryFastInit(targetAddress: Int): Int {
        Interface.baudRate = 10400
        val savedTimeout = Interface.readTimeout
        Interface.readTimeout = 2 * 1000
        try {
            Interface.setBreak(false)
            Thread.sleep(300L) // W5: bus idle high >= 300 ms

            // 25 ms low pulse; the stopwatch starts at the falling edge so StartCommunication
            // lands at Twup after the pulse start. Busy-wait keeps the edges tight.
            val sw = System.nanoTime()
            Interface.setBreak(true)
            FastInitBusyWaitUntil(sw, 0.025)
            Interface.setBreak(false)
            Interface.clearReceiveBuffer()

            FastInitBusyWaitUntil(sw, FastInitTwupSeconds)

            Interface.clearReceiveBuffer()
            val req = intArrayOf(0x81, targetAddress, 0xF1, 0x81)
            var checksum = 0
            for (b in req) checksum = (checksum + b) and 0xFF
            val frame = ByteArray(req.size + 1)
            for (i in req.indices) frame[i] = req[i].toByte()
            frame[req.size] = checksum.toByte()
            Interface.write(frame)

            // Scan the echo + reply for the StartCommunication positive response (SID 0xC1 then
            // two keyword bytes); scanning for 0xC1 skips our echo and any pulse garbage.
            val buf = FastInitReadBurst(48, 400, 30)
            val idx = buf.indexOf(0xC1.toByte())
            if (idx < 0 || idx + 2 >= buf.size) {
                return 0
            }
            val kwLsb = buf[idx + 1].toInt() and 0xFF
            val kwMsb = buf[idx + 2].toInt() and 0xFF
            val version = ((kwMsb and 0x7F) shl 7) + (kwLsb and 0x7F)
            return if (version >= 2000) version else 0x2000
        } finally {
            Interface.readTimeout = savedTimeout
        }
    }

    /** Busy-waits until [seconds] have elapsed since [startNanos] (Stopwatch.StartNew() -> System.nanoTime()). */
    private fun FastInitBusyWaitUntil(startNanos: Long, seconds: Double) {
        val targetTicks = (seconds * 1_000_000_000.0).toLong()
        while (System.nanoTime() - startNanos < targetTicks) {
            Thread.onSpinWait()
        }
    }

    // Read the half-duplex echo + reply into one buffer until gapTimeoutMs of silence or
    // maxBytes, so the caller can scan for the reply without aligning to the echo boundary.
    private fun FastInitReadBurst(maxBytes: Int, firstTimeoutMs: Int, gapTimeoutMs: Int): ByteArray {
        val outBuf = ArrayList<Byte>(maxBytes)
        val savedTimeout = Interface.readTimeout
        try {
            Interface.readTimeout = firstTimeoutMs
            try {
                outBuf.add(Interface.readByte().toByte())
            } catch (e: SerialTimeoutException) {
                return outBuf.toByteArray()
            }
            Interface.readTimeout = gapTimeoutMs
            while (outBuf.size < maxBytes) {
                try {
                    outBuf.add(Interface.readByte().toByte())
                } catch (e: SerialTimeoutException) {
                    break
                }
            }
        } finally {
            Interface.readTimeout = savedTimeout
        }
        return outBuf.toByteArray()
    }

    private companion object {
        // ISO 14230 Twup: StartCommunication first bit falls 50 ms after the low pulse starts.
        const val FastInitTwupSeconds: Double = 0.050
    }
}
