package vagsuite.flash

import vagsuite.io.SerialTimeoutException
import vagsuite.util.bytesOf
import vagsuite.util.u8
import java.io.OutputStream
import java.util.Locale

/**
 * EDC15 external-flash read/write, ported from ecu-tool - ECU_Flasher_UNO_EDC15.ino
 * (Bi0H4z4rD's EDC15 Toolbox V0.4) -- a different capability than [Edc15VM]
 * (which only reads/writes the small serial EEPROM). This talks to
 * a DIFFERENT RAM loader (`Loader-flash.bin`, classpath resource `/edc15/Loader-flash.bin`,
 * used for all three supported sub-variants (P/V/VM+); only the security-access
 * key and the post-loader handshake bytes differ per variant.
 *
 * **Note (loader-upload/per-variant handshake only):** this part is a
 * byte-for-byte port, not a reinterpretation. It's a long fixed sequence of expected bytes with
 * no obvious semantic structure in several places (see [VariantInfos]) -- those are
 * transcribed verbatim from the reference source rather than reconstructed from first
 * principles, and cross-checked here by confirming every expected-bytes array is consumed
 * exactly to its end by the sequence of Send/Verify calls (see the comments at each call site).
 *
 * **Flash write risk:** unlike the EEPROM writes elsewhere in this app (which touch a
 * handful of well-understood bytes), this erases and rewrites the ECU's entire program flash.
 * An interrupted or incorrect write can brick the ECU.
 *
 * PORT notes (whole class):
 *  - C# `Program.Log` (global static, `global using static`) is the optional [Log] constructor parameter,
 *    defaulting to the ambient top-level `vagsuite.flash.Log`; `Program.DebugLog` is the ambient top-level
 *    `vagsuite.flash.DebugLog`.
 *  - File paths became streams / byte arrays: [ReadFlash] writes to an [OutputStream] (the C# wrote to
 *    `<file>.part` and renamed on success; here the caller owns the stream and must discard it when this
 *    throws), [WriteFlash] takes the image as a [ByteArray].
 *  - C# `byte` scalars are Kotlin `Int` (0..255); `uint` is `Long`.
 *  - C# `TimeoutException` == [SerialTimeoutException] (or `java.util.concurrent.TimeoutException`);
 *    `InvalidOperationException` == [IllegalStateException]; `ArgumentException` == [IllegalArgumentException].
 */
class Edc15FlashVM(private val _kwpCommon: IKwpCommon, private val Log: ILog = vagsuite.flash.Log) {

    enum class Variant {
        /** EDC15P/P+. */
        P,

        /** EDC15V (same family/key as Edc15VM's existing EEPROM support). */
        V,

        /**
         * EDC15VM+ (512KB flash only -- the reference tool explicitly does not
         * support the 1MB EDC15VM variant).
         */
        VM,

        /**
         * Not a real ECU variant -- tells [Connect] to try P/V/VM in turn (see its
         * own doc comment for the order and why) instead of requiring the caller to already
         * know which one their ECU actually is. Never a key into [VariantInfos].
         */
        Auto,
    }

    /**
     * Link-speed profile for an EDC15 flash read/write session, chosen by the caller and
     * negotiated (if not [Low]) right after security access via
     * [TrySetSpeed]. Baud/speed-byte values are from
     * `Reference/ecu-tool/KLINE/kline.cpp`'s `startDiagSession` ladder
     */
    enum class FlashSpeed {
        /**
         * No speed-up: stay at the 10400 baud the KWP2000 wakeup establishes. The
         * default for recovery-mode (soft-bricked) sessions, and the safest/slowest option.
         */
        Low,

        /**
         * 38400 baud, negotiated with speed byte `0x50` -- the rate MPPS uses for
         * its "medium" speed setting. The default for ordinary flashing.
         */
        Medium,

        /**
         * 124800 baud, negotiated with speed byte `0x87` -- MPPS's "fast" rate and
         * the one the rest of this class's timing ([WriteByteDelayed] etc.) was
         * originally tuned against.
         */
        High,

        /**
         * 250000 baud, speed byte `0xA7` (rea-edc15p 08:E62C: u = 39 << 5,
         * S0BG 1 with the /32 prescaler = 250000 at 16 MHz). Opt-in: falls back to High when the
         * ECU declines or the link is dead, and the per-sector write adds two gates before the
         * first erase (never sector 0, and a flash read-back at 250000 must match the file
         * exactly) -- see [Edc15VM.WritePerSectorToRunningLoader].
         */
        Turbo,
    }

    /** C# `readonly record struct VariantInfo(uint Key, byte[] ArduBytes, byte[] EcuBytes)`. */
    private class VariantInfo(val Key: Long, val ArduBytes: ByteArray, val EcuBytes: ByteArray)

    /** C# `(long Start, long End)` tuple of [FlashSectors]. */
    data class FlashSector(val Start: Long, val End: Long)

    /**
     * Extra delay (milliseconds) inserted after every chunk while writing the boot block
     * ([WriteBootStart]-[WriteBootEnd]), but ONLY when
     * [_fastBaudActive] is true -- see [WriteFlash]'s call into
     * [WriteFlashBlock] for exactly where this gets applied.
     *
     * Requested directly: the boot block is the single highest-stakes ~16KB of a write --
     * if it's corrupted or left incomplete, the ECU won't boot at all and needs a full
     * hardware boot-mode recovery to un-brick. The old, pre-batching version
     * of this code paid a large ACCIDENTAL per-byte delay for every single write (roughly 1ms+ of
     * USB-transaction/syscall overhead per byte) which, whatever else it cost in raw throughput,
     * also gave the loader/ECU more breathing room between bytes. Batching removed that overhead
     * entirely (a deliberate, correct fix), so fast-mode writes now have essentially none of it
     * left anywhere in the write. This restores a modest, INTENTIONAL amount of it, but only
     * where the stakes are highest (the boot block, not the much larger and lower-risk main
     * block) and only roughly, not to the same degree as the old accidental overhead or a full
     * baud downshift.
     *
     * 20ms is a rough half-speed target for the boot block specifically, not a measured
     * value: at 124800 baud a ~256-byte chunk takes on the order of ~20ms of wire time alone,
     * before any ACK round-trip or retry overhead on top. Adding one more ~20ms gap per chunk
     * roughly doubles each chunk's total elapsed time. Because the boot block is only 0x4000
     * (16,384) bytes -- about 65 chunks at 250 bytes each -- this adds at most a couple of extra
     * seconds to a full write even in the worst case.
     */

    /**
     * True once [Connect] has actually started sending the loader for the current
     * attempt (set right before [SendLoader] is called, reset at the start of every
     * [Connect] call) -- see that call site's own comment for why this specific
     * point, rather than "wakeup succeeded" or "SendLoader returned", is the right threshold
     * for deciding whether [TryCloseEcu] is worth attempting on failure.
     */
    private var _loaderMayBeRunning: Boolean = false

    /**
     * Variant whose key constant answers a real security seed, instead of the connect
     * variant's. A normal session gets seed 00 00 and ignores the key; an ECU in recovery
     * (bootblock) mode sends a real 4-byte seed, and a wrong key (e.g. the V key on an EDC15P)
     * gets invalidKey, then a requiredTimeDelayNotExpired lockout. Null keeps the connect
     * variant's key.
     */
    var KeyVariant: Variant? = null

    /**
     * True once [TrySetSpeed] has confirmed the ECU accepted the speed-up
     * (reset at the start of every [ConnectOnce] attempt, alongside
     * [_loaderMayBeRunning]) -- checked by [WriteByteDelayed] to decide
     * whether the fixed inter-byte delay tuned for the slow negotiating speed is even needed.
     * (Real-hardware evidence: a flat 5ms delay regardless of actual link speed made a full flash
     * write take 30-60+ minutes.)
     */
    private var _fastBaudActive: Boolean = false

    /**
     * Wakes up the ECU (5-baud slow-init dance -- see class doc comment for why this differs
     * from the reference tool's fast-init), authenticates with the variant-specific key,
     * uploads the flash-capable RAM loader, and leaves the ECU ready for
     * [ReadFlash]/[WriteFlash].
     *
     * `variant == Variant.Auto` tries V, then P, then VM (see
     * [ConnectAuto]) instead of requiring the caller to already know which one
     * their ECU is -- every other variant value connects directly, exactly as before.
     *
     * Retries the whole wakeup-through-security-access sequence once (a fresh 5-baud
     * slow init and all) if it fails before the loader upload starts -- see the doc comment
     * on the retry loop itself, below, for the real-hardware evidence this is based on.
     *
     * Self-heals against a soft-bricked ECU (stuck answering every wakeup in KWP2000
     * mode instead of the normal KW1281 identity, e.g. left that way by an earlier write
     * that didn't complete cleanly): if [ConnectOnce] confirms that state, this transparently
     * switches to the same relaxed, no-KW1281-required connect [WriteFlashRecovery]/
     * [ReadFlashRecovery] use, rather than surfacing the failure to the caller.
     *
     * @param isStopRequested Polled between this method's own retry attempts, [ConnectAuto]'s
     * per-variant loop, AND (via [ConnectOnce] passing it through to [IKwpCommon.WakeUp]) between
     * each individual wakeup's own internal up-to-3 retries too -- if it returns true, this throws
     * [OperationCanceledException] immediately instead of starting another attempt at whichever
     * level. This param is for the CONNECT phase specifically; [ReadFlash] and [WriteFlash] take
     * their own separate isStopRequested (checked once per packet, not shared with this one).
     */
    fun Connect(variant: Variant, speed: FlashSpeed, isStopRequested: (() -> Boolean)? = null) =
        ConnectCore(variant, speed, isStopRequested, uploadLoaderOverride = null)

    private fun ConnectCore(
        variant: Variant, speed: FlashSpeed, isStopRequested: (() -> Boolean)?,
        uploadLoaderOverride: ((KW2000Dialog, VariantInfo) -> Unit)?
    ) {
        if (variant == Variant.Auto) {
            ConnectAuto(speed, isStopRequested, uploadLoaderOverride)
            return
        }

        // A real-hardware capture showed the very first startDiagnosticSession
        // of a session -- sent right after a clean, correctly-keyworded 5-baud wakeup into
        // KWP2000 mode -- coming back as a well-formed, checksum-valid KWP2000 frame that's
        // simply addressed wrong (DestAddress 0x06 instead of this tester's own 0xF1, with an
        // NRC that doesn't correspond to anything we sent either), rather than a timeout or a
        // garbled/misaligned response. That specific shape doesn't look like ordinary K-line
        // noise or a byte-alignment glitch -- it reads more like a stray, fully-formed frame from
        // elsewhere on the bus landing at exactly the wrong moment, which is the kind of thing
        // more plausible right after a full, cold power-up of the whole vehicle electrical system
        // than on a warm reset. This is reasoned from one capture, not proven from a bus trace --
        // but critically, the exact fix doesn't depend on nailing the mechanism: the user's own
        // manual retry (tear this attempt down, do a whole fresh wakeup) reliably recovered
        // immediately every time, so automating exactly that is the most direct way to stop it
        // from needing a human to notice and retry by hand.
        //
        // Scoped to ONLY retry failures that happen before the loader upload starts (checked via
        // _loaderMayBeRunning, same gate ConnectAuto/TryCloseEcu already use for a related but
        // distinct reason) -- once real bytes have gone toward the loader, a failure means
        // something different (a wrong-variant handshake mismatch, a dropped transferData
        // chunk, ...) that ConnectAuto's own per-variant fallback and TryCloseEcu's best-effort
        // cleanup already own.
        //
        var speedNow = speed // PORT: C# mutates its `speed` parameter; Kotlin parameters are read-only.
        val maxConnectAttempts = 3
        for (attempt in 1..maxConnectAttempts) {
            if (isStopRequested?.invoke() == true) {
                throw OperationCanceledException("Stopped before the next connect attempt.")
            }

            try {
                ConnectOnce(variant, speedNow, isStopRequested, uploadLoaderOverride = uploadLoaderOverride)
                return
            } catch (ex: Exception) {
                // PORT: C# exception filters (`catch ... when (...)`) become an if-chain in the same order.
                if (ex is HighSpeedNoAnswerException && speedNow >= FlashSpeed.High && attempt < maxConnectAttempts) {
                    // From the baud actually negotiated: a Turbo request the ECU turned into 124800
                    // must not retry 124800.
                    val slower = if (_negotiatedBaud > BaudOf(FlashSpeed.High)) FlashSpeed.High else FlashSpeed.Medium
                    Log.WriteLine(
                        "No answer at ${BaudOf(speedNow)} baud (the cable can't keep up with $speedNow) -- waiting for " +
                            "the ECU to drop the session, then retrying at $slower (${BaudOf(slower)} baud)..."
                    )
                    _kwpCommon.Interface.baudRate = 10400
                    Thread.sleep(HighSpeedFallbackWaitMs.toLong())
                    speedNow = slower
                } else if (ex is Edc15SoftBrickDetectedException) {
                    // Confirmed soft-bricked (see ConnectOnce's own 9600-then-10400-probe
                    // detection) -- not an ordinary transient hiccup worth blind-retrying the same
                    // doomed normal-KW1281-first path against 2 more times, so stop this retry loop
                    // immediately and switch straight to recovery mode instead. This is what makes
                    // EVERY normal caller (dumpedc15flash/loadedc15flash) transparently
                    // self-heal against a soft-bricked ECU: the caller never even sees this
                    // exception, it just experiences a slightly slower, ordinary-looking successful
                    // connect.
                    Log.WriteLine(
                        "ECU is soft-bricked -- switching to recovery mode instead of the normal " +
                            "connect..."
                    )
                    ConnectForRecoveryWrite(variant, isStopRequested, uploadLoaderOverride)
                    return
                } else if (attempt < maxConnectAttempts && !_loaderMayBeRunning) {
                    Log.WriteLine(
                        "Connect attempt $attempt/$maxConnectAttempts failed before the loader " +
                            "started (${ex.message}); retrying with a fresh wakeup..."
                    )
                    Thread.sleep(500)
                } else {
                    throw ex
                }
            }
        }
    }

    /**
     * @param requireKw1281First
     * True (every normal caller) means the standard two-step dance: a genuine KW1281 wakeup
     * (must report protocol 1281 or this throws), a KW1281 Connect+EndCommunication, then a
     * SECOND 5-baud wakeup that this time reports KWP2000 -- see the class doc comment's
     * "Wakeup note". False skips straight to that second wakeup, forced to 10400, with no
     * preceding KW1281 handshake at all -- only [ConnectForRecoveryWrite] uses
     * this, for an ECU that's already answering EVERY 5-baud pulse with a KWP2000 keyword
     * directly (a soft-bricked EDC15). Requiring protocol 1281 first is what makes ordinary Connect
     * calls throw immediately on an ECU stuck exactly that way, rather than ever reaching the
     * KWP2000 side at all.
     * @param skipLoaderSpecificSession
     * False (every normal caller) sends BOTH startDiagnosticSession(0x89) -- this app's own
     * loader-specific subfunction -- and, right after, startDiagnosticSession(0x85) -- the
     * ISO14230-STANDARD "ecuProgrammingSession" subfunction -- exactly as a normally-booted
     * application expects (confirmed on real hardware: both succeed in sequence on a healthy
     * ECU). True sends ONLY 0x85, skipping 0x89 entirely -- only
     * [ConnectForRecoveryWrite] uses this. The reason: 0x89 throws immediately on a
     * NAK, so on an ECU that rejects it, 0x85 never gets sent at all under the normal two-call
     * sequence. A raw boot ROM whose entire purpose is flash programming is a
     * plausible candidate to implement the STANDARD programming-session subfunction while not
     * implementing this app's own extra application-layer pre-session gate
     */
    private fun ConnectOnce(
        variant: Variant, speed: FlashSpeed, isStopRequested: (() -> Boolean)? = null,
        requireKw1281First: Boolean = true, skipLoaderSpecificSession: Boolean = false,
        uploadLoaderOverride: ((KW2000Dialog, VariantInfo) -> Unit)? = null
    ) {
        _loaderMayBeRunning = false
        _fastBaudActive = false
        _negotiatedBaud = 0
        val info = VariantInfos.getValue(variant)

        var kwpVersion: Int
        if (requireKw1281First) {
            // Force 9600 baud before EVERY wakeup attempt. TrySetSpeed and the forced-10400 second
            // wakeup below both mutate this same interface's baud rate, and neither this method
            // nor Connect's retry loop ever set it back before trying again.
            _kwpCommon.Interface.baudRate = 9600

            Log.WriteLine("Connecting to EDC15 (slow init)...")
            val kw1281 = KW1281Dialog(_kwpCommon)

            var primaryWakeupFailure: Exception? = null
            try {
                // stopRetryingOnSyncByte: the moment the 9600 wakeup reads the soft-brick
                // signature ($95/$B5), stop -- it's deterministic, so retrying it 3x (with a
                // 1-second sleep each) just to fail the same way wastes ~3s before recovery is
                // recognized. This makes the common soft-brick case switch to recovery almost
                // immediately instead of after a full retry cycle.
                kwpVersion = _kwpCommon.WakeUp(
                    0x01, evenParity = false, isStopRequested = isStopRequested,
                    stopRetryingOnSyncByte = { sync -> IsSoftBrickSyncByte(sync) }
                )
                if (kwpVersion != 1281) {
                    // A real response, just not the expected one, so this specific case throws immediately rather than falling
                    // into the general catch below.
                    throw Edc15SoftBrickDetectedException(kwpVersion)
                }
            } catch (ex: Edc15SoftBrickDetectedException) {
                throw ex
            } catch (ex: OperationCanceledException) {
                throw ex
            } catch (ex: Exception) {
                // The 9600 KW1281 wakeup didn't get a clean response at all, so before giving up, try ONE more thing: a fresh wakeup
                // at 10400, KWP2000's own protocol-standard rate (the same rate
                // ConnectForRecoveryWrite/SendKwp2000Raw use to talk to a stuck boot stub). If
                // THAT gets a clean response reporting KWP2000 (version >= 2000), the ECU is
                // confirmed soft-bricked, and switching to
                // recovery mode is worth it. If the probe ALSO fails, this was a genuine
                // communication problem
                primaryWakeupFailure = ex
            }

            if (primaryWakeupFailure != null) {
                val syncByte = _kwpCommon.LastSyncByte
                if (!IsSoftBrickSyncByte(syncByte)) {
                    // An EDC15 in recovery mode answers the 9600 wakeup with a CONSISTENT $95/$B5
                    // sync byte. So don't switch
                    // to recovery on noise: rethrow and let Connect's retry loop simply try a
                    // fresh 9600 wakeup.
                    throw primaryWakeupFailure
                }

                Log.WriteLine(
                    "KW1281 wakeup at 9600 failed with the soft-brick sync byte \$${hex2s(syncByte)} " +
                        "(recovery-mode signature); confirming at 10400 and switching to recovery mode..."
                )

                val probeVersion: Int
                try {
                    _kwpCommon.Interface.baudRate = 10400
                    probeVersion = _kwpCommon.WakeUp(
                        0x01, evenParity = false, failQuietly = true, isStopRequested = isStopRequested
                    )
                } catch (ex: OperationCanceledException) {
                    throw ex
                } catch (ex: Exception) {
                    throw primaryWakeupFailure
                }

                if (probeVersion < 2000) {
                    throw primaryWakeupFailure
                }

                Log.WriteLine("The ECU answered the 10400 probe in KWP2000 mode")
                // Continue-in-place: the
                // 10400 probe just above already woke the ECU in KWP2000 mode, which is exactly
                // the state the normal second wakeup produces, so we proceed straight into the
                // recovery session (0x85-only, Low speed) from here.
                ContinueInKwp2000Session(info, FlashSpeed.Low, skipLoaderSpecificSession = true, uploadLoaderOverride)
                return
            }

            kw1281.Connect()
            kw1281.EndCommunication()

            // Was 1000 ms; WakeUp already idles the bus 300 ms (W5) first. 200 ms more held on the bench.
            Thread.sleep(200)
        } else {
            Log.WriteLine(
                "Skipping the KW1281 handshake (recovery mode) -- going straight for a KWP2000 wakeup."
            )
        }

        // Unlike the first wakeup, the SECOND one (after EndCommunication, to flip into KWP2000
        // mode) DOES need to be forced to 10400 regardless of what the first one used
        _kwpCommon.Interface.baudRate = 10400
        kwpVersion = _kwpCommon.WakeUp(0x01, evenParity = false, isStopRequested = isStopRequested)
        if (kwpVersion < 2000) {
            throw IllegalStateException(
                "Unable to wake up EDC15 in KW2000 mode. KW version: $kwpVersion"
            )
        }
        Log.WriteLine("Done!")

        ContinueInKwp2000Session(info, speed, skipLoaderSpecificSession, uploadLoaderOverride)
    }

    /**
     * The shared "already awake in KWP2000 mode at the current baud" continuation reached by
     * every [ConnectOnce] path: clears any stale loader bytes, opens the KW2000
     * dialog, starts the diagnostic/programming session (0x89+0x85 normally, or 0x85 alone in
     * recovery mode via `skipLoaderSpecificSession`), requests security
     * access, optionally negotiates a faster link speed ([TrySetSpeed]), and
     * uploads the loader. Split out so the soft-brick probe in [ConnectOnce] can
     * continue straight into it right after its own 10400 wakeup -- rather than throwing and
     * forcing a whole fresh wakeup -- the "recognize recovery sooner without restarting init
     * every time" optimization.
     */
    private fun ContinueInKwp2000Session(
        info: VariantInfo, speed: FlashSpeed, skipLoaderSpecificSession: Boolean,
        uploadLoaderOverride: ((KW2000Dialog, VariantInfo) -> Unit)?
    ) {
        // Cheap extra insurance against a previous, abandoned session's loader still having
        // something in flight: WakeUp() already clears the receive buffer once, right before
        // its own sync-byte read, but that's a couple of protocol steps before this, the first
        // real KWP2000 request of THIS session -- if a stale loader was still producing bytes
        // for a moment after that clear (see TryCloseEcu's doc comment for the real-hardware
        // case this fixes at the source), they'd otherwise still be sitting here waiting to be
        // misread as the response to this request.
        _kwpCommon.Interface.clearReceiveBuffer()

        val kwp2000 = KW2000Dialog(_kwpCommon, 0x01).apply {
            // VerboseLog=false, matching Edc15VM.ReadWriteEeprom's own identical fix -- this class
            // never set it, leaving KW2000Dialog's default (true) active for
            // every startDiagnosticSession/security-access/loader-upload call below, an
            // inconsistency with every other user of this class. Routes SendMessage/ReceiveMessage's
            // routine per-field trace lines to LogDest.File instead of the screen; still fully
            // captured in the log file. Lower volume here than Edc15VM's EEPROM case.
            VerboseLog = false
        }

        if (skipLoaderSpecificSession) {
            Log.WriteLine(
                "Skipping startDiagnosticSession(0x89) (recovery-write mode) -- trying the " +
                    "standard programming-session subfunction (0x85) alone..."
            )
            kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x85))
        } else {
            kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x89))
            kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x85))
        }

        Log.WriteLine("Requesting security access...")
        val kv = KeyVariant
        val keyVariant: Variant? = if (kv != null && VariantInfos.containsKey(kv)) kv else null
        SeedAuth(
            kwp2000, if (keyVariant != null) VariantInfos.getValue(keyVariant).Key else info.Key,
            keyVariant?.toString() ?: "connect variant"
        )
        Log.WriteLine("Done!")

        // Negotiate a faster link speed BEFORE uploading the loader, not after
        TrySetSpeed(kwp2000, speed)

        Log.WriteLine("Sending flash loader...")
        // Set BEFORE calling SendLoader, not after -- once real bytes start going toward the
        // loader (even if the upload itself never finishes, e.g. a dropped transferData chunk),
        // CloseEcu's "tell the loader to stop" command becomes a reasonable recovery attempt on
        // a failure; before this point (still just session/security-access negotiation), the
        // ECU was never anywhere near running loader code, and sending CloseEcu's raw bytes at
        // it is just noise
        _loaderMayBeRunning = true
        val bytesBeforeLoader = _kwpCommon.BytesRead
        try {
            UploadLoader(kwp2000, info, uploadLoaderOverride)
        } catch (ex: Exception) {
            // PORT: `catch (TimeoutException) when (...)` filter.
            if (IsTimeout(ex) &&
                speed >= FlashSpeed.High && _fastBaudActive && _kwpCommon.BytesRead == bytesBeforeLoader
            ) {
                // Not one byte back since the switch to 124800/250000: the link itself is dead at
                // that rate (seen with a CH340 KKL cable, which works at 38400). Nothing reached the
                // ECU's RAM, so ConnectCore can safely start over one speed lower.
                throw HighSpeedNoAnswerException(_negotiatedBaud)
            }
            throw ex
        }
        Log.WriteLine("Loader running.")
    }

    /** The ECU agreed to 124800 baud, then never answered the first loader request. */
    private class HighSpeedNoAnswerException(baud: Int) : Exception("No answer from the ECU at $baud baud.")

    /** Baud the last TrySetSpeed switched to (0: none). */
    private var _negotiatedBaud: Int = 0

    private fun UploadLoader(
        kwp2000: KW2000Dialog, info: VariantInfo,
        uploadLoaderOverride: ((KW2000Dialog, VariantInfo) -> Unit)?
    ) {
        // uploadLoaderOverride lets a caller substitute a different RAM loader for this
        // session instead of the standard whole-chip-erase Loader-flash.bin -- currently
        // WriteFlashPerSectorChecksum does this (uploading the proven per-sector-erase loader
        // via Edc15VM.UploadAndStartSectorLoader) to drive per-sector checksum/erase/program.
        // Every whole-chip caller leaves this null and gets exactly the previous behavior.
        if (uploadLoaderOverride != null) {
            uploadLoaderOverride(kwp2000, info)
        } else {
            SendLoader(kwp2000, info)
        }
    }

    /**
     * Asks the ECU to switch to a faster baud rate, and only switches this side's own UART rate to
     * match if the ECU actually agrees -- called right after security access, before the
     * loader upload, so (if it succeeds) the loader itself gets uploaded at the new speed
     * instead of being uploaded slow and then having the link switched out from under it
     * afterward.
     *
     * This version is modeled directly on `TrySetSpeed` for EDC16 in the same codebase (send
     * startDiagnosticSession with the existing subfunction plus an extra speed-selector
     * parameter byte, switch local baud only on a positive response), and
     * Reference/ecu-tool/KLINE/kline.cpp's `KLINE::startDiagSession`, which does the exact same
     * thing: after the plain startDiagnosticSession(sub) succeeds, it sends
     * startDiagnosticSession(sub, speedByte) and only calls Serial.begin(newSpeed) if the ECU
     * responds positively (0x50).
     *
     * Only tries one speed (matching the speed byte's meaning in both reference sources, and the
     * speed the rest of this class was written and tuned against) rather than kline.cpp's full
     * descending ladder; if the ECU refuses it, this just logs that and returns, leaving the
     * caller at whatever baud it already had.
     */
    private fun TrySetSpeed(kwp2000: KW2000Dialog, speed: FlashSpeed) {
        var speedNow = speed
        if (speedNow == FlashSpeed.Low) {
            // No negotiation at all -- stay at the 10400 baud the KWP2000 wakeup established.
            // This is the recovery-mode default and the safest choice.
            return
        }

        // Speed byte + local baud per Reference/ecu-tool/KLINE/kline.cpp's startDiagSession
        // ladder, confirmed against tools/SnifferLogs/ (MPPS medium = 0x50, fast = 0x87). We
        // keep 124800 for High (the exact rate this class was always tuned to) rather than the
        // reference's nominal 125000, matching the previous behavior.
        // Turbo: 0xA7 -> the ECU's 08:E62C picks S0BG 1 /32 = 250000 at 16 MHz (rea-edc15p
        // notes 1.1; the ECU's nominal value is 249600). If it declines, High is tried next.
        if (speedNow == FlashSpeed.Turbo && TrySetSpeedOnce(kwp2000, 0xA7, 250000)) {
            return
        }
        if (speedNow == FlashSpeed.Turbo) {
            speedNow = FlashSpeed.High
        }

        val speedByte: Int
        val baud: Int
        if (speedNow == FlashSpeed.Medium) {
            speedByte = 0x50
            baud = 38400
        } else {
            speedByte = 0x87
            baud = 124800
        }
        TrySetSpeedOnce(kwp2000, speedByte, baud)
    }

    private fun TrySetSpeedOnce(kwp2000: KW2000Dialog, speedByte: Int, baud: Int): Boolean {
        try {
            Thread.sleep(75)
            kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x85, speedByte))
            Thread.sleep(75)
            _kwpCommon.Interface.baudRate = baud
            _negotiatedBaud = baud
            if (baud >= 124800) {
                // KW2000Dialog busy-waits P4 = 5 ms after every byte: the 1.3 KB loader upload
                // took 9 s at 250000 (log 2026-12-03). Each byte still waits for its own K-line
                // echo (~1 ms over USB, 25x a byte time), which is the inter-byte gap that remains;
                // the transferData frames keep their checksum, ACK and retry.
                kwp2000.P4 = 0
                // ...and that per-byte echo wait (~1 ms x 1.3 KB) goes too: one write per frame,
                // echoes drained in one read (bench 2026-12-07, FTDI cable at 250000).
                kwp2000.FastTiming = true
            }
            // See WriteByteDelayed's own doc comment: the reference implementation
            // (Reference/ecu-tool/KLINE/kline.cpp's KLINE::write, around its `setspeed<2`
            // check) uses a per-byte delay of 13ms at the slow/negotiating speed but
            // effectively none (send_delay(0), ~3 microseconds) once a higher-speed session is
            // active -- this flag is this app's equivalent of that setspeed>=2 condition, and
            // is now set for BOTH Medium and High (any negotiated speed-up), not just 124800.
            _fastBaudActive = true
            Log.WriteLine("ECU agreed to $baud baud.")
            return true
        } catch (ex: Exception) {
            // Not fatal -- the ECU just doesn't want to go faster (or doesn't understand the
            // request), so stay at whatever baud Connect already has. Loader upload and the
            // bulk read/write loop both work fine slow; they're just slower.
            Log.WriteLine("ECU declined $baud baud (${ex.message}); continuing at the current speed.")
            return false
        }
    }

    /**
     * Tries each real variant's [Connect] in turn until one gets all the way
     * through without throwing. Order is V, then P, then VM.
     *
     * Between attempts, TryCloseEcu tells whatever got uploaded (even a wrong-variant loader
     * that never finished its handshake) to stop, for the same reason ReadFlash/WriteFlash
     * now do this on failure -- see TryCloseEcu's doc comment. Without it, a failed attempt
     * could leave a half-confused loader running that the next attempt's fresh wakeup then has
     * to fight past instead of getting a clean slate. Only attempted if
     * [_loaderMayBeRunning] -- i.e. the failed attempt actually got as far as
     * sending the loader -- since CloseEcu's own bytes are meaningless (and, worse, just extra
     * noise on an already-uncooperative line) against an ECU that never got anywhere near
     * running loader code.
     */
    private fun ConnectAuto(
        speed: FlashSpeed, isStopRequested: (() -> Boolean)? = null,
        uploadLoaderOverride: ((KW2000Dialog, VariantInfo) -> Unit)? = null
    ) {
        val tryOrder = arrayOf(Variant.V, Variant.P, Variant.VM)
        for (i in tryOrder.indices) {
            if (isStopRequested?.invoke() == true) {
                throw OperationCanceledException("Stopped before trying the next variant.")
            }

            val isLastAttempt = i == tryOrder.size - 1
            try {
                ConnectCore(tryOrder[i], speed, isStopRequested, uploadLoaderOverride)
                Log.WriteLine("Auto-detected EDC15 variant: ${tryOrder[i]}")
                return
            } catch (ex: Exception) {
                // PORT: `catch (Exception ex) when (!isLastAttempt)` filter.
                if (isLastAttempt) {
                    throw ex
                }
                Log.WriteLine("Variant ${tryOrder[i]} didn't work (${ex.message}); trying next...")
                if (_loaderMayBeRunning) {
                    TryCloseEcu()
                }
            }
        }
    }

    /**
     * Connects for an actual read/write attempt starting from the same stuck-in-KWP2000-
     * boot-stub state a soft-bricked EDC15 gets left in (e.g. after an interrupted/failed
     * flash session) -- readident and
     * loadedc15eeprom both fail immediately with "Expected KWP1281 protocol." on an ECU stuck
     * this way, and this class's own ordinary [Connect] fails identically, since it
     * also requires a genuine KW1281 wakeup reporting protocol 1281 before it will ever attempt
     * the KWP2000 side at all): relaxed wakeup (no KW1281 prerequisite, see
     * [ConnectOnce]'s `requireKw1281First` parameter) PLUS
     * [ConnectOnce]'s `skipLoaderSpecificSession` (only the standard 0x85
     * subfunction, not this app's own 0x89 gate -- see that parameter's own doc comment for the
     * real-hardware reasoning: an ECU stuck this way NAK'd 0x89 outright, so the normal
     * 0x89-then-0x85 sequence never even reaches 0x85). Used by
     * [WriteFlashRecovery]/[ReadFlashRecovery], this class's only
     * callers of this combination.
     */
    private fun ConnectForRecoveryWrite(
        variant: Variant, isStopRequested: (() -> Boolean)? = null,
        uploadLoaderOverride: ((KW2000Dialog, VariantInfo) -> Unit)? = null
    ) =
        ConnectOnce(
            variant, FlashSpeed.Low, isStopRequested,
            requireKw1281First = false, skipLoaderSpecificSession = true,
            uploadLoaderOverride = uploadLoaderOverride
        )

    /**
     * Last-resort recovery for a soft-bricked EDC15: actually redoes the write -- erase,
     * program, the works -- starting from the stuck KWP2000 boot stub.
     */
    fun WriteFlashRecovery(
        variant: Variant, image: ByteArray, onStage: ((String) -> Unit)? = null, onPercent: ((Int) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null
    ) {
        ConnectForRecoveryWrite(variant, isStopRequested)
        Log.WriteLine("Loader started from the KWP2000 boot stub -- writing flash...")
        WriteFlash(image, onStage, onPercent, isStopRequested)
    }

    /**
     * Per-sector counterpart to [WriteFlashRecovery]: the same relaxed, 0x85-only,
     * 10400-baud connect, but with the sector loader, so only the sectors that differ from the
     * image are erased and written (sector 0 too if it differs: that is what a recovery is for).
     */
    fun WriteFlashPerSectorRecovery(
        image: ByteArray, verify: Boolean, onStage: ((String) -> Unit)? = null, onPercent: ((Int) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null
    ) {
        ConnectForRecoveryWrite(
            Variant.V, isStopRequested,
            uploadLoaderOverride = { kwp2000, _ -> Edc15VM.UploadAndStartSectorLoader(kwp2000) }
        )
        onStage?.invoke("Sector-erase loader running -- starting per-sector write...")
        val edc15 = Edc15VM(_kwpCommon, 0x01)
        edc15.WritePerSectorToRunningLoader(
            image, verify, false, onStage, onPercent, isStopRequested, false
        )
    }

    /**
     * Read counterpart to [WriteFlashRecovery] -- same relaxed/0x85-only connect,
     * then an ordinary [ReadFlash].
     *
     * PORT: `filePath` became the [destination] stream (see [ReadFlash]).
     */
    fun ReadFlashRecovery(
        variant: Variant, destination: OutputStream, onPercent: ((Int) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null
    ) {
        ConnectForRecoveryWrite(variant, isStopRequested)
        Log.WriteLine("Loader started from the KWP2000 boot stub -- reading flash...")
        ReadFlash(destination, onPercent, isStopRequested)
    }

    /**
     * Sends exactly ONE arbitrary KWP2000 request (any service, any body bytes) after the same
     * relaxed, KWP2000-only wakeup [ConnectForRecoveryWrite] uses (no KW1281
     * prerequisite, no variant/key, no loader) -- but stops right after the wakeup, sending
     * only the one request given rather than going on to a real read/write
     */
    fun SendKwp2000Raw(service: Int, body: ByteArray, isStopRequested: (() -> Boolean)? = null) {
        _kwpCommon.Interface.baudRate = 10400
        Log.WriteLine("Waking up in KWP2000 mode (no KW1281 handshake, no loader)...")
        val kwpVersion = _kwpCommon.WakeUp(0x01, evenParity = false, isStopRequested = isStopRequested)
        if (kwpVersion < 2000) {
            throw IllegalStateException(
                "Unable to wake up EDC15 in KW2000 mode. KW version: $kwpVersion"
            )
        }
        Log.WriteLine("Done!")
        _kwpCommon.Interface.clearReceiveBuffer()

        val kwp2000 = KW2000Dialog(_kwpCommon, 0x01)

        Log.WriteLine(
            "Sending service 0x${hex2s(service)} with body [${body.joinToString(" ") { "0x${hex2s(it.u8Int())}" }}]..."
        )
        val response = kwp2000.SendReceive(DiagnosticService(service and 0xFF), body) // C# `(DiagnosticService)service` cast
        Log.WriteLine(
            "Accepted. Response body: [${response.Body.joinToString(" ") { "0x${hex2s(it.toInt())}" }}]"
        )
    }

    /**
     * Reads the full external flash (0x00000-0x7FEE2 plus the final 0x20-byte packet, 512KB) into
     * [destination], verifying a checksum on every packet. Call [Connect] first.
     *
     * PORT: C# `ReadFlash(string filePath, ...)` wrote to `<file>.part` and renamed it to `filePath`
     * only once complete. Here the data goes straight to [destination] (not closed by this method, only
     * flushed); if this method throws, the stream holds a partial image and the caller must discard it
     * (e.g. use a `ByteArrayOutputStream` and ignore it on failure). The final length check (exactly
     * 0x80000 bytes) is kept.
     *
     * @param isStopRequested Checked once per packet (a read is ~2000 packets total), between
     * [SendAndReadFlashPacket] calls.
     */
    fun ReadFlash(
        destination: OutputStream, onPercent: ((Int) -> Unit)? = null, isStopRequested: (() -> Boolean)? = null
    ) {
        val fs = CountingOutputStream(destination)

        var readStart: Long = 0
        var readDone = false
        var finished = false
        var before = -1

        val req = ByteArray(7)
        req[0] = 0x05
        req[1] = 0x23
        req[5] = 0xFE.toByte()

        // The whole loop runs inside try/finally so a failed/aborted read still gets a
        // best-effort CloseEcu()
        try {
            while (!finished) {
                if (isStopRequested?.invoke() == true) {
                    throw OperationCanceledException("Stopped during flash read.")
                }

                req[2] = (((readStart shr 16) and 0xFF) + 0x08).toByte()
                req[3] = ((readStart and 0xFFFF) shr 8).toByte()
                req[4] = (readStart and 0xFF).toByte()
                req[6] = Checksum(req, 6).toByte()
                SendAndReadFlashPacket(req, fs)

                if (readDone) {
                    req[3] = 0xFF.toByte()
                    req[4] = 0xE0.toByte()
                    req[5] = 0x20
                    req[6] = Checksum(req, 6).toByte()
                    SendAndReadFlashPacket(req, fs)
                    finished = true
                }

                readStart += 0xFE
                if (readStart == FlashEnd) {
                    readDone = true
                }

                val percent = (readStart * 100 / FlashEnd).toInt()
                if (percent != before) {
                    onPercent?.invoke(Math.min(percent, 100))
                    before = percent
                }
            }
        } finally {
            TryCloseEcu()
        }

        if (fs.Length != 0x80000L) {
            throw IllegalStateException(
                "EDC15 flash read: ${fs.Length} bytes received instead of 524288."
            )
        }
        destination.flush()
    }

    /**
     * Erases and writes the full external flash from [image] (must be at
     * least 0x80000 bytes -- boot block 0x7C000-0x7FFFF is written first, then the main block
     * 0x00000-0x7BFFF, matching the reference tool exactly). Call [Connect] first.
     *
     * **Erase is whole-chip:** the single `0x02 0xA5 0x0F 0xB6`
     * command below is everything the RAM loader this class uploads (Loader-flash.bin,
     * ported from the public Reference/ecu-tool/ECU_Flasher_UNO_EDC15.ino) exposes for erasing --
     * that reference's own WriteEDC15Flash() does the exact same single whole-chip erase, with no
     * sector-selective variant anywhere in it. So unlike Edc15BootModeVM's boot-mode write path
     * (a genuinely different program talking almost directly to the flash chip, which supports real
     * per-sector erase against all 11 of the Am29F400BT's sectors), this loader has no erase
     * primitive finer than "everything" to build a true skip-already-matching-sector feature
     * on -- there's no sector to selectively skip erasing.
     *
     * **What IS safe here, and what [skipBlankChunks] does:** NOR flash
     * programming can only clear bits (1->0), never set them, so writing an all-0xFF chunk is
     * always a no-op regardless of what's already there. Applying that same skip here, after
     * this loader's own whole-chip erase, is exactly as safe and needs no new erase primitive --
     * it just skips chunks that would be pure busywork either way.
     *
     * @param isStopRequested Passed through to [WriteFlashBlock], which checks it once per chunk (~250
     * bytes each). NOT checked around the erase command/its 4-second wait just above -- that's
     * a single request-and-wait, not a loop, so there's no coherent mid-erase checkpoint to
     * add.
     * @param skipBlankChunks See [WriteFlashBlock]'s own doc comment on the same-named parameter. Defaults
     * to true (skip); pass false for a "Force Full Write" override that writes every single
     * chunk regardless of content, for anyone who'd rather not rely on this optimization for a
     * specific write.
     */
    fun WriteFlash(
        image: ByteArray, onStage: ((String) -> Unit)? = null, onPercent: ((Int) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null, skipBlankChunks: Boolean = true
    ) {
        if (image.size < 0x80000) {
            throw IllegalArgumentException(
                "EDC15 flash image must be at least 0x80000 (524288) bytes; got ${image.size}. (image)"
            )
        }

        // See ReadFlash's identical try/finally for why this matters -- a failed write, just
        // like a failed read, should still tell the loader to stop rather than abandoning it
        // mid-protocol for the next attempt to run into.
        try {
            onStage?.invoke("Erasing...")
            val eraseCmd = bytesOf(0x02, 0xA5, 0x0F, 0xB6)
            WriteRaw(eraseCmd)
            CheckAck()
            Thread.sleep(4000) // Wait for the flash erase to complete.
            CheckAck()
            onStage?.invoke("Erase done.")

            onStage?.invoke("Writing boot block...")
            // Extra pacing between chunks, boot-block-only, fast-baud-only -- see
            // BootBlockFastModeInterChunkDelayMs's own doc comment for why. Slow mode already
            // gets natural per-byte pacing from WriteByteDelayed, so there's nothing to add
            // there -- this is specifically restoring some of the margin fast mode gave up.
            WriteFlashBlock(
                image, WriteBootStart, WriteBootEnd, onPercent, isStopRequested,
                interChunkDelayMs = if (_fastBaudActive) BootBlockFastModeInterChunkDelayMs else 0,
                skipBlankChunks = skipBlankChunks
            )

            onStage?.invoke("Writing main block...")
            WriteFlashBlock(
                image, WriteMainStart, WriteMainEnd, onPercent, isStopRequested,
                skipBlankChunks = skipBlankChunks
            )
        } finally {
            TryCloseEcu()
        }
        onStage?.invoke("Done.")
    }

    /**
     * Per-sector checksum-driven write and the default path for a real recalibration: connects
     * via [Connect] (inheriting its recovery detection, cold-power-up retry, and
     * speed negotiation) but uploads the proven sector-erase loader instead of the whole-chip
     * one (through [Connect]'s uploadLoaderOverride), then drives
     * [Edc15VM.WritePerSectorToRunningLoader]: for each sector, compares the loader's
     * CmdB2 checksum of the ECU against [Edc15VM.ComputeSectorChecksum] of the image
     * and erases+writes only the differing sectors (or all, if [forceFull]),
     * optionally re-verifying by checksum afterward. Relies on the CmdB2 loader command -- see
     * docs/Loader-sector-erase.a66.
     */
    fun WriteFlashPerSectorChecksum(
        image: ByteArray, speed: FlashSpeed, verify: Boolean, forceFull: Boolean,
        onStage: ((String) -> Unit)? = null, onPercent: ((Int) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null
    ) {
        ConnectCore(
            Variant.V, speed, isStopRequested,
            uploadLoaderOverride = { kwp2000, _ -> Edc15VM.UploadAndStartSectorLoader(kwp2000) }
        )
        onStage?.invoke("Sector-erase loader running -- starting per-sector write...")
        val edc15 = Edc15VM(_kwpCommon, 0x01)
        edc15.WritePerSectorToRunningLoader(
            image, verify, forceFull, onStage, onPercent, isStopRequested,
            _negotiatedBaud > 124800
        )
    }

    // ---- Session setup ----

    /**
     * SecurityAccess (mode 0x41), mirroring [Edc15VM.ReadWriteEeprom]'s own
     * handshake exactly. A 2-zero-byte seed
     * means "already unlocked" (send an empty key back); a real 4-byte seed gets run through
     * the variant's own key.
     */
    private fun SeedAuth(kwp2000: KW2000Dialog, key: Long, keyName: String) {
        val accessMode = 0x41
        val seedResponse = kwp2000.SendReceive(DiagnosticService.securityAccess, bytesOf(accessMode))
        val seedBody = BodyBytes(seedResponse)

        val keyMessage = ArrayList<Int>()
        keyMessage.add(accessMode + 1)
        if (!seedBody.contentEquals(bytesOf(accessMode, 0x00, 0x00))) {
            val seedBytes = seedBody.drop(1).take(4).toByteArray()
            val keyBytes = Edc15KeyAlgorithms.ComputeLvl41Key(key, 0x3800000L, seedBytes)
            Log.WriteLine(
                "Real seed ${HexString(seedBytes)} (recovery/bootblock) -- answering with the " +
                    "$keyName key: ${HexString(keyBytes)}"
            )
            for (b in keyBytes) keyMessage.add(b.u8Int())
        }
        kwp2000.SendReceive(DiagnosticService.securityAccess, bytesOf(*keyMessage.toIntArray()))
    }

    /**
     * Uploads the RAM loader via requestDownload/transferData (both "excludeAddresses" short
     * form -- same convention [Edc15VM.ReadWriteEeprom] already uses successfully
     * for its own loader), then the per-variant post-loader handshake. The requestDownload
     * params, post-loader config bytes, and per-variant handshake tables are unchanged from
     * the original byte-for-byte port (see class doc comment) -- only HOW they're sent/verified
     * changed (via KW2000Dialog now, which also gets the automatic resend-on-no-response retry
     * -- see KW2000Dialog.SendReceive).
     */
    private fun SendLoader(kwp2000: KW2000Dialog, info: VariantInfo) {
        Thread.sleep(25)
        val downloadResponse = kwp2000.SendReceive(
            DiagnosticService.requestDownload,
            bytesOf(0x40, 0xE0, 0x00, 0x00, 0x00, 0x04, 0x20), // load addr 0x40E000, len 0x000420
            excludeAddresses = true
        )
        DelayLoaderStep()

        // PORT: C# `Assembly.GetManifestResourceStream("BitFab.KW1281Test.EDC15.Loader-flash.bin")` -> classpath resource.
        val loader: ByteArray = Edc15FlashVM::class.java.getResourceAsStream(LoaderFlashResource)?.use { it.readBytes() }
            ?: throw IllegalStateException("Unable to load $LoaderFlashResource resource.")
        if (loader.size != 1016) {
            throw IllegalStateException(
                "Loader-flash.bin is ${loader.size} bytes, expected 1016."
            )
        }

        // Chunk size comes from the ECU's own requestDownload response, not a hardcoded
        // constant -- matching Edc15VM.ReadWriteEeprom's "var maxBlockLen = resp.Body[0];"
        // (the proven EEPROM loader-upload path), rather than always sending 254-byte chunks
        // regardless of what this specific ECU/variant actually said it can accept. The
        // response's single body byte is the maximum total transferData message length
        // (service byte + data together, per ISO14230's maxNumberOfBlockLength convention) --
        // one less than that is the actual data payload capacity per chunk. On the hardware
        // this was captured against, that value is 0xFF (255), giving the same 254-byte chunks
        // this used to hardcode -- so no observed behavior change for that ECU -- but a
        // different variant or ECU revision reporting a SMALLER value here would previously
        // have silently had 254-byte chunks pushed at it regardless, exceeding what it asked
        // for. That's a real candidate explanation for failures that show up later, at the
        // post-loader handshake, looking unrelated to the upload itself (a byte-for-byte
        // mismatch, not an upload error) -- if the ECU truncates or otherwise mishandles an
        // over-limit chunk without the transferData ACK itself reflecting that, the loader
        // that ends up running in RAM would be subtly corrupt despite every individual chunk
        // having been ACK'd. Falls back to 0xFF (matching the previous hardcoded behavior) if
        // the response is somehow empty, rather than risking a divide-by-zero-shaped chunk size.
        val downloadBody = BodyBytes(downloadResponse)
        val maxBlockLen = if (downloadBody.isNotEmpty()) downloadBody.u8(0) else 0xFF
        val dataChunkSize = Math.max(1, maxBlockLen - 1)
        var offset = 0
        while (offset < loader.size) {
            val chunk = loader.copyOfRange(offset, Math.min(offset + dataChunkSize, loader.size))
            kwp2000.SendReceive(DiagnosticService.transferData, chunk, excludeAddresses = true)
            DelayLoaderStep()
            offset += dataChunkSize
        }

        // Post-loader config bytes (undocumented) -- an 8-byte transferData payload the loader
        // apparently expects once it's fully uploaded, before the per-variant handshake below.
        kwp2000.SendReceive(
            DiagnosticService.transferData,
            bytesOf(0xC3, 0xC3, 0x89, 0xC5, 0x45, 0xDA, 0x63, 0x0B),
            excludeAddresses = true
        )
        DelayLoaderStep()

        // Per-variant handshake: raw send/verify against the variant's own byte tables, NOT
        // KW2000Dialog.SendReceive -- these responses include an EXPECTED negative response
        // (startRoutineByLocalIdentifier NAK'd with conditionsNotCorrect, body 0x31/0x22) that
        // Edc15VM.ReadWriteEeprom's own loader-execute step also gets and just ignores
        // (SendMessage+ReceiveMessage raw, not SendReceive, since SendReceive would throw on a
        // NAK). Uses a fresh 0-based position into the variant's own arrays.
        val vm = IntArray(1) // C# `ref int` positions
        val vw = IntArray(1)
        if (info.ArduBytes.size == 9) {
            // V: a single 9/4 exchange.
            SendFromArray(info.ArduBytes, vm, 9)
            VerifyFromArray(info.EcuBytes, vw, 4)
        } else {
            // P and VM+: 9/4, then two 6/18 exchanges, then a final 9/2.
            SendFromArray(info.ArduBytes, vm, 9)
            VerifyFromArray(info.EcuBytes, vw, 4)
            SendFromArray(info.ArduBytes, vm, 6)
            VerifyFromArray(info.EcuBytes, vw, 18)
            SendFromArray(info.ArduBytes, vm, 6)
            VerifyFromArray(info.EcuBytes, vw, 18)
            SendFromArray(info.ArduBytes, vm, 9)
            VerifyFromArray(info.EcuBytes, vw, 2)
        }
        // vm/vw now equal info.ArduBytes.Length/info.EcuBytes.Length exactly for every variant.
    }

    // ---- Flash read/write helpers ----

    /**
     * Sends one flash-read request packet and reads back its response, retrying the whole
     * request/response round trip (not just the read) up to [maxAttempts]
     * times on a protocol-level failure before giving up for real.
     */
    private fun SendAndReadFlashPacket(req: ByteArray, destination: OutputStream, maxAttempts: Int = 10) {
        for (attempt in 1..maxAttempts) {
            WriteRaw(req)
            try {
                // File-only on every attempt except the last -- see ReadFlashDataPacket's
                // unexpectedNakLogDest doc comment (matches CheckRec's identical fix on the
                // write side, for the same real-hardware-reported bug).
                ReadFlashDataPacket(destination, req.u8(5), if (attempt < maxAttempts) LogDest.File else LogDest.All)
                return
            } catch (ex: Exception) {
                // PORT: `when (attempt < maxAttempts && ex is InvalidOperationException or TimeoutException)`.
                if (!(attempt < maxAttempts && (ex is IllegalStateException || IsTimeout(ex)))) {
                    throw ex
                }
                // File-only (--debug) -- see WriteRaw's/CheckRec's doc comments for why even
                // LogDest.File alone wasn't safe enough here (real-hardware evidence: a noisy
                // connection can hit this on a large fraction of ~2000+ packets).
                Log.WriteFileOnly(
                    "  Flash read packet attempt $attempt/$maxAttempts failed (${ex.message}); " +
                        "clearing the receive buffer and resending the same request...\n"
                )

                // A failed ReadFlashDataPacket call throws as soon as it sees something it
                // doesn't recognize, which can leave the rest of that malformed response
                // (whatever it turns out to be) still sitting unread. Without clearing it out
                // first, the retry's own response would get prepended by those stale bytes and
                // almost certainly fail too -- turning one genuine glitch into a guaranteed
                // cascade of failures instead of a clean second attempt.
                _kwpCommon.Interface.clearReceiveBuffer()
            }
        }
    }

    /**
     * Reads one transferData-echoed flash-data response (matches the request WriteRaw just
     * sent in ReadFlash's loop). Tolerates a "response pending" NAK the same way
     * Edc16FlashVM.VerifyExpected does for its own handshake reads.
     *
     * @param destination Where the packet's data bytes get written.
     * @param unexpectedNakLogDest Where the "RX: ... <- unexpected NAK" line goes when the NAK isn't the tolerated
     * "response pending" shape -- right before this method throws. Same reasoning as
     * CheckRec's mismatchLogDest: SendAndReadFlashPacket's caller should pass LogDest.File on
     * every attempt except the last, or this line defeats that loop's own retry-suppression.
     * The "response pending" line (not a failure -- the loop just keeps waiting) always stays
     * visible regardless of this parameter.
     * @param expectedLen Data bytes requested (req[5]): any other length is a corrupted
     * length byte, refused (and retried) before it can shift the rest of the file.
     */
    private fun ReadFlashDataPacket(
        destination: OutputStream, expectedLen: Int, unexpectedNakLogDest: LogDest = LogDest.All
    ) {
        while (true) {
            val lenByte = ReadByteU()
            var serviceByte = ReadByteU()

            // Matches the reference tool's CheckRec quirk (see Edc15FlashVM.CheckRec's own doc
            // comment for the full story): a stray leading 0x00 exactly where the service byte
            // is expected is spurious noise, not a real response, and gets silently skipped in
            // favor of the next byte.
            if (serviceByte == 0x00) {
                // File-only (--debug) -- see WriteRaw's/CheckRec's doc comments. This is a known,
                // already-tolerated quirk, not a failure.
                Log.WriteFileOnly(
                    "  RX: 00 (spurious leading byte, expected the service byte -- skipping it)\n"
                )
                serviceByte = ReadByteU()
            }

            if (serviceByte == 0x7F) {
                val nakBodyLen = Math.max(0, lenByte - 1)
                val nakBody = ByteArray(nakBodyLen)
                for (i in 0 until nakBodyLen) {
                    nakBody[i] = ReadByteU().toByte()
                }
                val nakChecksum = ReadByteU()
                val isPending = nakBodyLen >= 2 && nakBody.u8(1) == 0x78
                if (isPending) {
                    Log.WriteLine(
                        "  RX: ${hex2s(lenByte)} 7F ${Utils.DumpBytes(nakBody)} + checksum " +
                            "0x${hex2s(nakChecksum)} (response pending -- waiting for the real flash data)"
                    )
                    continue
                }
                Log.WriteLine(
                    "  RX: ${hex2s(lenByte)} 7F ${Utils.DumpBytes(nakBody)} + checksum 0x${hex2s(nakChecksum)} " +
                        "<- unexpected NAK",
                    unexpectedNakLogDest
                )
                throw IllegalStateException(
                    "EDC15 flash read: unexpected NAK (${Utils.DumpBytes(nakBody)})."
                )
            }

            if (serviceByte != 0x36) {
                throw IllegalStateException(
                    "Expected transferData (0x36) echo but got 0x${hex2s(serviceByte)}."
                )
            }

            // Batched via KwpCommon.ReadBytes (one native call instead of dataLen individual
            // ReadByte calls -- up to ~250 per packet, ~2000 packets per read) rather than
            // KwpCommon.WriteBytes's sub-batched pacing -- there's no backpressure concern to
            // preserve here: this is a pure passive drain of data the ECU already decided to send
            // (Loader.a66's E23E collects the whole packet internally before transmitting any of
            // it), so nothing this app does on the read side can get ahead of or outrun the ECU's
            // own transmission pace.
            val dataLen = lenByte - 1
            if (dataLen != expectedLen) {
                throw IllegalStateException(
                    "EDC15 flash read: $dataLen data bytes announced, $expectedLen requested."
                )
            }
            val data = ByteArray(dataLen)
            _kwpCommon.ReadBytes(data, dataLen)

            val checksumByte = ReadByteU()
            val expected = (Checksum(byteArrayOf(lenByte.toByte(), serviceByte.toByte()), 2) + Checksum(data, dataLen)) and 0xFF
            if (checksumByte != expected) {
                throw IllegalStateException(
                    "EDC15 flash read: checksum mismatch (got 0x${hex2s(checksumByte)}, expected 0x${hex2s(expected)})."
                )
            }

            destination.write(data, 0, dataLen)
            return
        }
    }

    /**
     * @param interChunkDelayMs Extra `Thread.sleep` after every chunk's ACK is confirmed, before moving
     * on to the next one -- 0 (the default) for the normal, unthrottled path. See
     * [BootBlockFastModeInterChunkDelayMs]'s own doc comment for why
     * [WriteFlash] passes a non-zero value here specifically for the boot block in
     * fast mode. Not checked against [isStopRequested] mid-sleep -- at up to
     * 20ms this adds negligible latency to Stop's responsiveness (the loop's own
     * isStopRequested check, right above, still runs once per chunk as always).
     * @param skipBlankChunks If true (the default), a chunk whose SOURCE bytes (i.e. what's about to be written, not
     * what's currently in the flash) are entirely 0xFF is not sent at all -- see
     * [WriteFlash]'s own doc comment for the real-hardware precedent this is based
     * on. Writing 0xFF to NOR flash is always a no-op regardless of the byte already there
     * (programming can only clear bits, 1->0; a freshly-erased chip already reads all-0xFF
     * everywhere), so skipping is safe purely from how NOR flash works, independent of whether
     * this specific loader's erase happens to be whole-chip (it is -- see [WriteFlash]).
     */
    private fun WriteFlashBlock(
        image: ByteArray, blockStart: Long, blockEnd: Long, onPercent: ((Int) -> Unit)?,
        isStopRequested: (() -> Boolean)? = null, interChunkDelayMs: Int = 0, skipBlankChunks: Boolean = true
    ) {
        var pos = blockStart
        var before = -1
        while (blockEnd >= pos) {
            if (isStopRequested?.invoke() == true) {
                throw OperationCanceledException("Stopped during flash write.")
            }

            var stringCount = 0
            val chunkStart = pos
            while (blockEnd >= pos && stringCount <= 0xF9) {
                pos++
                stringCount++
            }

            val data = ByteArray(stringCount)
            System.arraycopy(image, chunkStart.toInt(), data, 0, stringCount)

            if (skipBlankChunks && data.all { (it.toInt() and 0xFF) == 0xFF }) {
                Log.WriteFileOnly(
                    "  Chunk at 0x${java.lang.Long.toHexString(chunkStart).uppercase(Locale.ROOT)} is entirely 0xFF -- skipping (nothing to write).\n"
                )
            } else {
                val header = ByteArray(5)
                header[0] = (stringCount + 4).toByte()
                header[1] = 0x36
                header[2] = (((chunkStart shr 16) and 0xFF) + 0x20).toByte()
                header[3] = ((chunkStart and 0xFFFF) shr 8).toByte()
                header[4] = (chunkStart and 0xFF).toByte()
                val checksum = (Checksum(header, 5) + Checksum(data, stringCount)) and 0xFF

                SendFlashWriteChunk(header, data, checksum)

                if (interChunkDelayMs > 0) {
                    Thread.sleep(interChunkDelayMs.toLong())
                }
            }

            if (blockEnd == WriteMainEnd) {
                val percent = (pos * 100 / blockEnd).toInt()
                if (percent != before) {
                    onPercent?.invoke(percent)
                    before = percent
                }
            }
        }
    }

    /**
     * Sends one flash-write chunk (header + data + checksum) and verifies the loader's ACK,
     * retrying the whole chunk (not just the ACK read) up to [maxAttempts]
     * times on failure before giving up for real -- the write-side counterpart to
     * [SendAndReadFlashPacket]'s identical retry.
     *
     * Resending the identical header+data+checksum is safe either way a single glitch
     * could have happened: if the loader actually received and wrote this chunk correctly and
     * only the ACK response back to this app got corrupted in transit, resending writes the
     * same bytes to the same address again -- a no-op, not a double-write, since flash writes
     * to an address aren't cumulative. If the loader's checksum check rejected the chunk (or
     * never got it cleanly), it's still expecting this exact chunk, so resending is exactly
     * what it needs. Either way, nothing about the loader's own internal state (its target
     * address is embedded in the chunk header, not an incrementing counter this app has to
     * stay in sync with) depends on this being the chunk's first attempt.
     *
     * Unlike the read side, this can't safely retry EVERY exception -- a deliberate Stop
     * ([OperationCanceledException]) must propagate immediately, not get treated
     * as "try again," so the retry guard explicitly excludes it.
     */
    private fun SendFlashWriteChunk(header: ByteArray, data: ByteArray, checksum: Int, maxAttempts: Int = 10) {
        val chunk = ByteArray(header.size + data.size + 1)
        System.arraycopy(header, 0, chunk, 0, header.size)
        System.arraycopy(data, 0, chunk, header.size, data.size)
        chunk[chunk.size - 1] = checksum.toByte()

        for (attempt in 1..maxAttempts) {
            try {
                _kwpCommon.WriteBytes(chunk)

                // File-only on every attempt except the last -- matches this loop's own
                // "attempt N/M failed" line below. Without this, CheckAck's mismatch line would
                // still show up visibly on a benign, about-to-be-retried first failure even
                // though the summary line right below it is correctly hidden -- see CheckRec's
                // mismatchLogDest doc comment for the real-hardware report that caught this.
                CheckAck(if (attempt < maxAttempts) LogDest.File else LogDest.All)
                return
            } catch (ex: Exception) {
                // PORT: `when (attempt < maxAttempts && ex is not OperationCanceledException)`.
                if (!(attempt < maxAttempts && ex !is OperationCanceledException)) {
                    throw ex
                }
                // File-only (--debug) -- see SendAndReadFlashPacket's identical change (read side).
                Log.WriteFileOnly(
                    "  Flash write chunk attempt $attempt/$maxAttempts failed (${ex.message}); " +
                        "clearing the receive buffer and resending the same chunk...\n"
                )

                // Same reasoning as SendAndReadFlashPacket's identical clear: a failed CheckAck
                // can leave the rest of a malformed response still sitting unread, and without
                // clearing it out first, the retry's own ACK read would get prepended by those
                // stale bytes and almost certainly fail too.
                _kwpCommon.Interface.clearReceiveBuffer()
            }
        }
    }

    // ---- Low-level protocol primitives (mirror the reference's iso_* helpers) ----

    /**
     * Writes len sequential bytes from source[pos..), then a freshly computed
     * checksum of just those bytes, and advances pos by len. Matches iso_sendstring(leng).
     *
     * PORT: C# `ref int pos` is an `IntArray(1)` holder ([pos]`[0]`).
     */
    private fun SendFromArray(source: ByteArray, pos: IntArray, len: Int) {
        val slice = ByteArray(len)
        System.arraycopy(source, pos[0], slice, 0, len)
        for (b in slice) {
            WriteByteDelayed(b.u8Int())
        }
        WriteByteDelayed(Checksum(slice, len))
        pos[0] += len
    }

    /**
     * Writes one byte and pauses briefly afterward.
     *
     * The reference implementation (Reference/ecu-tool/KLINE/kline.cpp's KLINE::write)
     * does NOT use one fixed delay for this -- it explicitly branches on link speed: 13ms
     * between bytes at the slow/negotiating speed (`setspeed<2`), but effectively
     * none (`send_delay(0)`, ~3 microseconds via delayMicroseconds) once a high-speed
     * session is active. This app previously used a single flat 5ms delay unconditionally,
     * which happened to be safe (5ms is within the 5-20ms the reference itself uses at the
     * slow speed) but never got faster even once [TrySetSpeed] had already
     * negotiated 124800 baud -- and WriteFlash writes roughly 512,000 bytes through this exact
     * method, so 5ms/byte alone is ~43 minutes of pure artificial delay, matching a real
     * write taking 30-60+ minutes to reach 32%. [_fastBaudActive] mirrors the
     * reference's own setspeed>=2 condition: once set, this skips the Thread.sleep entirely
     * (matching the reference's ~3-microsecond gap, far below what Thread.sleep can even
     * resolve -- there's nothing meaningful to sleep for) and relies on
     * KwpCommon.WriteByte's own write-then-read-echo round
     * trip, which is itself bounded by the actual UART timing at whatever baud is active, to
     * provide real inter-byte spacing instead of an arbitrary extra wait.
     */
    private fun WriteByteDelayed(b: Int) {
        _kwpCommon.WriteByte(b)
        if (!_fastBaudActive) {
            Thread.sleep(5)
        }
    }

    /**
     * Reads and verifies len sequential bytes against expected[pos..), then a
     * trailing checksum byte, and advances pos by len. Matches iso_readstring(leng). Only
     * ever called during the handshake/setup phase (Connect, SecurityAccess, loader upload)
     * -- never from the bulk flash-read/write loops (see ReadFlashDataPacket/WriteFlashBlock,
     * which use _kwpCommon.ReadByte/WriteByteDelayed directly) -- so logging every byte here
     * is safe and won't flood the log during an actual 512KB transfer.
     *
     * On a mismatch this still throws (this gate gets crossed right before ReadFlash and
     * WriteFlash trust the just-uploaded loader to do real flash I/O -- weakening it isn't a
     * call to make unilaterally), but it now reads and logs
     * the ENTIRE [len]-byte block plus checksum before throwing, rather than
     * stopping at the very first differing byte. A real-hardware capture (VM variant) showed
     * this stopping after exactly one byte of a 16-byte block ($DB expected vs $C3 received,
     * nothing else observed) -- not enough to tell whether the rest of the block also differs
     * (pointing at genuinely different ECU/loader-readback content than the reference tool's
     * hardcoded expectation) or matches (pointing at something narrower, like a single
     * don't-care status byte). This makes that distinguishable on the next capture without
     * changing what ultimately happens on a mismatch.
     *
     * PORT: C# `ref int pos` is an `IntArray(1)` holder ([pos]`[0]`).
     */
    private fun VerifyFromArray(expected: ByteArray, pos: IntArray, len: Int) {
        val slice = ByteArray(len)
        val mismatches = ArrayList<Int>()
        for (i in 0 until len) {
            val b = ReadByteU()
            slice[i] = b.toByte()
            if (b != expected.u8(pos[0] + i)) {
                mismatches.add(i)
            }
        }
        val checksumByte = ReadByteU()
        // Checksum of the bytes actually received, not `expected` -- still a meaningful framing
        // check (does this look like a real, intact 17-byte KWP2000-shaped frame the ECU
        // actually sent?) even when its content doesn't match what we expected.
        val receivedChecksum = Checksum(slice, len)

        if (mismatches.size == 0) {
            Log.WriteLine("  RX: ${Utils.DumpBytes(slice)} + checksum 0x${hex2s(checksumByte)}")
        } else {
            val basePos = pos[0]
            val detail = mismatches.joinToString(", ") { i ->
                "pos ${basePos + i}: expected 0x${hex2s(expected.u8(basePos + i))}, got 0x${hex2s(slice.u8(i))}"
            }
            Log.WriteLine(
                "  RX: ${Utils.DumpBytes(slice)} + checksum 0x${hex2s(checksumByte)} " +
                    "<- ${mismatches.size} mismatch(es): $detail"
            )
            throw IllegalStateException(
                "EDC15 handshake mismatch (${mismatches.size} byte(s) differ): $detail"
            )
        }

        if (checksumByte != receivedChecksum) {
            throw IllegalStateException(
                "EDC15 handshake checksum mismatch: expected 0x${hex2s(receivedChecksum)}, got 0x${hex2s(checksumByte)}."
            )
        }
        pos[0] += len
    }

    /**
     * Reads and verifies a single expected byte. Matches CheckRec(byte) -- INCLUDING
     * a quirk in the reference's version that this port originally missed: `if (b==0 &&
     * p!=0) iso_read_byte();` -- if a non-zero byte is expected but a stray 0x00 shows up
     * instead, it's treated as spurious/leading noise and silently skipped in favor of the
     * next byte, rather than an immediate hard failure.
     *
     * @param mismatchLogDest Where the "RX: ... (expected ...)" line goes if [expected] doesn't
     * match -- right before this method throws. Defaults to the visible destination, correct
     * for standalone callers (CloseEcu, the one-shot erase-confirm CheckAck() calls in
     * WriteFlash) where a mismatch is a real, rare, worth-seeing-immediately event. Callers
     * inside a silent-retry loop (SendFlashWriteChunk's CheckAck() call) should instead pass
     * LogDest.File on every attempt except the last -- otherwise this line defeats the whole
     * point of that retry-suppression feature.
     */
    private fun CheckRec(expected: Int, mismatchLogDest: LogDest = LogDest.All) {
        var b = ReadByteU()
        if (b == 0x00 && expected != 0x00) {
            // File-only (--debug). CheckAck alone calls CheckRec 3 times per successful
            // flash-write chunk (~2000+ chunks per write, so ~6000+ RX "lines" from this method
            // alone), and this particular branch is a KNOWN, already-tolerated quirk (see this
            // method's own doc comment), not a failure.
            Log.WriteFileOnly(
                "  RX: 0x00 (spurious leading byte, expected non-zero -- skipping it)\n"
            )
            b = ReadByteU()
        }
        if (b != expected) {
            Log.WriteLine("  RX: 0x${hex2s(b)} (expected 0x${hex2s(expected)})", mismatchLogDest)
            throw IllegalStateException(
                "EDC15 handshake mismatch: expected 0x${hex2s(expected)}, got 0x${hex2s(b)}."
            )
        }
        if (DebugLog) {
            Log.WriteFileOnly("  RX: 0x${hex2s(b)}\n")
        }
    }

    /**
     * Writes every byte in [data] as-is (no automatic checksum --
     * the caller must already have included one). Matches iso_write_byte(len, data). Every
     * caller of this passes a short, fixed, already-known array (5-10 bytes: the
     * startCommunication burst, erase command, close-ECU sequence) -- bulk flash write goes
     * through WriteFlashBlock's own direct WriteByteDelayed loop instead, so logging the full
     * array here on every call is safe and bounded. Read-flash requests (7 bytes, ~2000+ calls
     * per full read) are the highest-volume caller: the TX trace is only built with --debug.
     */
    private fun WriteRaw(data: ByteArray) {
        if (DebugLog) {
            Log.WriteFileOnly("  TX: ${Utils.DumpBytes(data)}\n")
        }
        _kwpCommon.WriteBytes(data)
    }

    /**
     * Reads and verifies the 3-byte 0x01,0x76,0x77 transferData acknowledgement.
     * mismatchLogDest is forwarded to each CheckRec call -- see its own doc comment.
     */
    private fun CheckAck(mismatchLogDest: LogDest = LogDest.All) {
        CheckRec(0x01, mismatchLogDest)
        CheckRec(0x76, mismatchLogDest)
        CheckRec(0x77, mismatchLogDest)
    }

    private fun CloseEcu() {
        WriteRaw(bytesOf(0x01, 0xA2, 0xA3))
        CheckRec(0x55)
    }

    /**
     * Best-effort [CloseEcu] for use in a `finally` block around ReadFlash/
     * WriteFlash: tells the loader to stop, but never throws itself, so it can't mask whatever
     * real error is already propagating and can't hang the failure path if the K-line is
     * already in a bad state (CloseEcu's own CheckRec still has a bounded read timeout either
     * way, so this can't hang forever, but there's no reason to let a *second*, less useful
     * exception replace the first one).
     */
    private fun TryCloseEcu() {
        try {
            CloseEcu()
        } catch (ex: Exception) {
            Log.WriteLine("(Best-effort CloseEcu after failure also failed: ${ex.message})")
        }
    }

    // ---- private helpers (PORT: replace C# conveniences with no Kotlin counterpart) ----

    /** C# `_kwpCommon.ReadByte()` as an unsigned 0..255 `Int` (works whether `ReadByte` returns `Int` or `Byte`). */
    private fun ReadByteU(): Int = _kwpCommon.ReadByte().toInt() and 0xFF

    /** C# `Kwp2000Message.Body` (List<byte>) as a [ByteArray]. */
    private fun BodyBytes(message: Kwp2000Message): ByteArray =
        ByteArray(message.Body.size) { (message.Body[it].toInt() and 0xFF).toByte() }

    /** Mirrors C# `Convert.ToHexString`: upper-case hex, no separators. */
    private fun HexString(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(hex2s(b.u8Int()))
        return sb.toString()
    }

    private fun hex2s(v: Int): String = String.format(Locale.ROOT, "%02X", v and 0xFF)

    private fun Byte.u8Int(): Int = this.toInt() and 0xFF

    /** C# `TimeoutException` (ReadByte timeouts surface as [SerialTimeoutException] in this port). */
    private fun IsTimeout(ex: Throwable): Boolean =
        ex is SerialTimeoutException || ex is java.util.concurrent.TimeoutException

    /** PORT: counts the bytes written so [ReadFlash] can keep the C# `fs.Length != 0x80000` check. */
    private class CountingOutputStream(private val inner: OutputStream) : OutputStream() {
        var Length: Long = 0
            private set

        override fun write(b: Int) {
            inner.write(b)
            Length++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            inner.write(b, off, len)
            Length += len
        }

        override fun flush() = inner.flush()
    }

    companion object {
        // Combined 32-bit key = (Key1 << 16) | Key2 from ProcessKey()'s per-EcuType branch.
        // V's key (0x508DA647) is the same constant Edc15VM already uses for EEPROM access --
        // confirms this is the same seed/key algorithm shape (Edc15KeyAlgorithms.ComputeLvl41Key)
        // just reused here for flash access, with Key3 fixed at 0x3800000 for all three variants.
        private val VariantInfos: Map<Variant, VariantInfo> = mapOf(
            Variant.P to VariantInfo(
                0xDA1CF781L,
                bytesOf(
                    0x08, 0x31, 0x02, 0x10, 0x00, 0x00, 0x0F, 0xBF, 0xFF,
                    0x05, 0x23, 0x08, 0x00, 0x00, 0x10,
                    0x05, 0x23, 0x10, 0x00, 0x00, 0x10,
                    0x08, 0x31, 0x02, 0x08, 0x00, 0x00, 0x0F, 0xBF, 0xFF
                ),
                bytesOf(
                    0x03, 0x7F, 0x31, 0x22,
                    0x11, 0x36, 0x0A, 0x01, 0x04, 0x00, 0x05, 0x00, 0x0B, 0x00, 0x0C, 0x00, 0x0D, 0x00, 0x0F, 0x00, 0x10, 0x00,
                    0x11, 0x36, 0x0A, 0x01, 0x04, 0x00, 0x05, 0x00, 0x0B, 0x00, 0x0C, 0x00, 0x0D, 0x00, 0x0F, 0x00, 0x10, 0x00,
                    0x01, 0x7F
                )
            ),
            Variant.V to VariantInfo(
                0x508DA647L,
                bytesOf(0x08, 0x31, 0x02, 0x08, 0x00, 0x00, 0x0F, 0xBF, 0xFF),
                bytesOf(0x03, 0x7F, 0x31, 0x22)
            ),
            Variant.VM to VariantInfo(
                0xF25E6533L,
                bytesOf(
                    0x08, 0x31, 0x02, 0x10, 0x00, 0x00, 0x0F, 0xBF, 0xFF,
                    0x05, 0x23, 0x08, 0x00, 0x00, 0x10,
                    0x05, 0x23, 0x10, 0x00, 0x00, 0x10,
                    0x08, 0x31, 0x02, 0x08, 0x00, 0x00, 0x0F, 0xBF, 0xFF
                ),
                bytesOf(
                    0x03, 0x7F, 0x31, 0x22,
                    0x11, 0x36, 0xDB, 0x00, 0xF2, 0xF0, 0x40, 0x00, 0x26, 0xF0, 0x08, 0x00, 0x84, 0x00, 0x72, 0xFB, 0xF6, 0xF0,
                    0x11, 0x36, 0xDB, 0x00, 0xF2, 0xF0, 0x40, 0x00, 0x26, 0xF0, 0x08, 0x00, 0x84, 0x00, 0x72, 0xFB, 0xF6, 0xF0,
                    0x01, 0x7F
                )
            ),
        )

        private const val BootBlockFastModeInterChunkDelayMs = 20

        private const val FlashEnd = 0x7FEE2L // Full readable range for ReadFlash.
        private const val WriteBootStart = 0x7C000L
        private const val WriteBootEnd = 0x7FFFFL
        private const val WriteMainStart = 0x00000L
        private const val WriteMainEnd = 0x7BFFFL

        /** Classpath location of the whole-chip flash loader (C# embedded resource `...EDC15.Loader-flash.bin`). */
        private const val LoaderFlashResource = "/edc15/Loader-flash.bin"

        /**
         * Wait for the ECU to drop a session left at 124800 baud (KWP2000 P3max is 5 s)
         * before a fresh wakeup.
         */
        private const val HighSpeedFallbackWaitMs = 8000

        private fun BaudOf(speed: FlashSpeed): Int = when (speed) {
            FlashSpeed.Low -> 10400
            FlashSpeed.Medium -> 38400
            FlashSpeed.High -> 124800
            else -> 250000
        }

        private fun DelayLoaderStep() = Thread.sleep(5) // ~4510us in the reference; rounded up.

        /**
         * True if [sync] is the CONSISTENT KW1281-wakeup sync byte a soft-bricked
         * (recovery-mode) EDC15 answers with at 9600 baud. Confirmed on real hardware: two
         * back-to-back Read-Identity cycles with the ECU deliberately left in recovery mode both
         * produced "Unexpected sync byte: Expected $55, Actual $95" / "$B5" (Reference/Logs/KWHack.log).
         * A healthy ECU answers $55; any OTHER value (or a read timeout, which leaves LastSyncByte at
         * -1) is treated as ordinary connect/disconnect/power noise, NOT a soft-brick.
         */
        private fun IsSoftBrickSyncByte(sync: Int): Boolean = sync == 0x95 || sync == 0xB5

        // ---- Per-sector flash geometry (used by the per-sector checksum write path) ----

        /**
         * AMD Am29F400BT sector boundaries (flash-relative, 0x00000-based -- same origin as
         * [WriteMainStart]/[WriteBootStart]), top-boot layout: seven
         * 64KB sectors, then 32KB, 8KB, 8KB, and a final 16KB sector (matching
         * [WriteBootStart]/[WriteBootEnd] exactly).
         */
        internal val FlashSectors: Array<FlashSector> = arrayOf(
            FlashSector(0x00000, 0x10000), FlashSector(0x10000, 0x20000), FlashSector(0x20000, 0x30000), FlashSector(0x30000, 0x40000),
            FlashSector(0x40000, 0x50000), FlashSector(0x50000, 0x60000), FlashSector(0x60000, 0x70000),
            FlashSector(0x70000, 0x78000), FlashSector(0x78000, 0x7A000), FlashSector(0x7A000, 0x7C000), FlashSector(0x7C000, 0x80000),
        )

        /**
         * Fixed offset added to a flash-relative address (0x00000-0x7FFFF, same range
         * [FlashSectors] uses) to get the CPU-bus address the per-sector loader's
         * erase/checksum/write commands expect -- e.g. flash-relative sector 0x10000-0x20000 is
         * addressed as 0x210000-0x220000. Almost certainly where this ECU's external bus/chip-select maps
         * the flash chip for byte-addressed access -- a different, larger address space than the
         * 0x40E000 external RAM [SendLoader] uploads loader CODE to (that's a CPU RAM
         * window for executable code; this is the memory-mapped view of the flash chip itself).
         */
        internal const val SectorFlashCpuBase = 0x200000L

        private fun Checksum(data: ByteArray, len: Int): Int {
            var sum = 0
            for (i in 0 until len) {
                sum += data[i].toInt() and 0xFF
            }
            return sum and 0xFF
        }
    }
}
