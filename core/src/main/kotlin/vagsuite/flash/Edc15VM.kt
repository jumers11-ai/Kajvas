package vagsuite.flash

import vagsuite.io.SerialTimeoutException
import vagsuite.util.bytesOf
import vagsuite.util.hex2
import vagsuite.util.hex4
import vagsuite.util.u8
import java.math.BigDecimal
import java.util.Locale

/**
 * EDC15 serial-EEPROM access plus the RAM sector-loader machinery used by the per-sector flash
 * write. Port of C# `BitFab.KW1281Test.EDC15.Edc15VM` (Edc15BootModeVM is intentionally not ported).
 *
 * PORT notes (deviations from the C#):
 *  * Loader binaries are classpath resources `/edc15/<original file name>` instead of .NET embedded
 *    resources.
 *  * `File.WriteAllBytes` in [ReadWriteEeprom] is replaced by the optional [onEepromSaved] callback.
 *  * C# `TimeoutException` = [SerialTimeoutException]; `InvalidOperationException` =
 *    [IllegalStateException]; `ArgumentException` = [IllegalArgumentException].
 *  * C# `uint` addresses are Kotlin `Long` (always 0..0xFFFFFFFF), `ushort` are `Int` (0..0xFFFF).
 *  * `KeyValuePair<ushort, byte>` is `Pair<Int, Int>` (first = address, second = value).
 */
class Edc15VM(
    private val _kwpCommon: IKwpCommon,
    private val _controllerAddress: Int,
) {
    /**
     * @param filename if non-null/non-empty on a WRITE, take a pre-write backup dump (reported through
     * [onEepromSaved]); on a pure read it is the "save as" name handed to [onEepromSaved]
     * (default "EDC15_EEPROM.bin").
     * @param onEepromSaved PORT: replaces `File.WriteAllBytes(saveTo, eeprom)` -- (name, eeprom image).
     */
    fun ReadWriteEeprom(
        filename: String?,
        addressValuePairs: List<Pair<Int, Int>>? = null,
        onPostWriteReadback: ((ByteArray) -> Unit)? = null,
        onEepromSaved: ((String, ByteArray) -> Unit)? = null,
    ): ByteArray {
        val pairs: List<Pair<Int, Int>> = addressValuePairs ?: emptyList()

        val kwp2000 = KW2000Dialog(_kwpCommon, _controllerAddress and 0xFF)

        kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x89))

        kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x85))

        val accMod = 0x41
        val resp = kwp2000.SendReceive(DiagnosticService.securityAccess, bytesOf(accMod))

        // ECU normally doesn't require seed/key authentication the first time it wakes up in
        // KWP2000 mode so sending an empty key is sufficient.
        var buf = bytesOf(accMod + 1)

        val respBody = BodyBytes(resp)
        if (!respBody.contentEquals(bytesOf(accMod, 0x00, 0x00))) {
            // Normally we'll only get here if we wake up the ECU and it's already in KWP2000 mode,
            // which can happen if a previous download attempt did not complete. In that case we
            // need to calculate and send back a real key.
            val seedBuf = SkipTake(respBody, 1, 4)
            val keyBuf = Edc15KeyAlgorithms.ComputeLvl41Key(0x508DA647L, 0x3800000L, seedBuf)

            buf += keyBuf
        }
        kwp2000.SendReceive(DiagnosticService.securityAccess, buf)

        val loader = GetEepromLoader()
        val len = loader.size

        // Ask the ECU to accept our loader and store it in RAM
        kwp2000.SendReceive(
            DiagnosticService.requestDownload,
            bytesOf(
                0x40, 0xE0, 0x00, // Load address 0x40E000
                0x00, // Not compressed, not encrypted
                (len shr 16) and 0xFF, (len shr 8) and 0xFF, len and 0xFF, // Length
            ),
            excludeAddresses = true,
        )

        // Break the loader into blocks and send each one.
        // (Quirk kept from the C#: `resp` is still the securityAccess response here.)
        val maxBlockLen = respBody[0].toInt() and 0xFF
        var streamPos = 0
        while (true) {
            Thread.sleep(5)

            val readCount = StreamRead(loader, streamPos, maxBlockLen - 1)
            if (readCount == 0) {
                break
            }
            val blockBytes = loader.copyOfRange(streamPos, streamPos + readCount)
            streamPos += readCount

            SendTransferDataWithRetry(kwp2000, blockBytes)
        }

        // Ask the ECU to execute our loader
        kwp2000.SendMessage(
            DiagnosticService.startRoutineByLocalIdentifier, bytesOf(0x02),
            excludeAddresses = true)
        kwp2000.ReceiveMessage()

        // Initial 0xA6 "Dump EEPROM": on a pure read this IS the operation; on a write it is NOT
        // needed anymore. Historically a write depended on the dump because the loader set up its
        // EEPROM-bus GPIO directions (DP2.8 data, DP2.9 clock) only inside the dump routine E1C6,
        // so a write with no dump in front of it never drove the clock line and hung. The loader
        // now initialises those directions itself at the start of every write command (the EInit
        // routine added to CmdA7/CmdA8/CmdA9/CmdAA in Loader-EEPROM.a66 /
        // Loader-EEPROM.bin, mirroring E1C6's exact preamble), so a write drives the bus on its
        // own. We therefore dump ONLY on a read, or on a write where the caller explicitly asked
        // for a pre-write backup (a non-null filename); a plain write (clone, Write Full, immo
        // change) does no dump at all.
        val isWrite = pairs.isNotEmpty()
        var eeprom = ByteArray(0)
        if (!isWrite || !filename.isNullOrEmpty()) {
            eeprom = DumpEepromInSession(kwp2000)
            val saveTo = filename ?: "EDC15_EEPROM.bin"
            // PORT: File.WriteAllBytes(saveTo, eeprom) -> callback (no file system in the core layer).
            if (onEepromSaved != null) {
                onEepromSaved(saveTo, eeprom)
                Log.WriteLine("Saved EEPROM to $saveTo")
            } else {
                Log.WriteLine("Read EEPROM (${eeprom.size} bytes)")
            }
        }

        // Now write any supplied values, via the batched 0xA9/0xAA "write N bytes" commands
        // (WriteEepromBatched, grouped by EEPROM page and chunked to <=255 pairs). This is the
        // only write path now -- the stock loader's one-byte-per-command 0xA7/0xA8 path (and the
        // stock Loader.bin itself) were removed once the batched loader became the single EEPROM
        // loader for both reads and writes. VerboseLog=false routes SendMessage/ReceiveMessage's
        // routine per-field trace lines to the log file instead of the screen (see VerboseLog's
        // own doc comment) so a large write doesn't cause the spinner/log choppiness the flash
        // path had before its own equivalent fix.
        kwp2000.VerboseLog = false
        if (pairs.isNotEmpty()) {
            WriteEepromBatched(kwp2000, pairs)
        }

        // In-session verification read-back: if the caller asked for it and we actually wrote
        // something, dump the EEPROM one more time -- while the loader is still resident and
        // BEFORE the 0xA2 reboot below. This is the whole point of doing it here: the main ECU
        // firmware hasn't run yet, so nothing has revalidated the immobilizer records and
        // rewritten their status/checksum bytes (the "self-correcting" offsets a post-reboot
        // read-back sees). What comes back is exactly what we just wrote, so the caller can do a
        // plain byte-for-byte compare with no special-offset allowance. We only capture the image
        // and hand it back -- the caller runs the actual comparison/notification later (it can
        // happen after the reboot; only the read itself has to be pre-reboot).
        if (onPostWriteReadback != null && pairs.isNotEmpty()) {
            Log.WriteLine("Reading EEPROM back for verification (in loader session, before reboot)...")
            eeprom = DumpEepromInSession(kwp2000)
            onPostWriteReadback(eeprom)
        }

        // Custom loader command to reboot the ECU to return it to normal operation.
        kwp2000.SendMessage(
            ServiceFromCode(0xA2), ByteArray(0),
            excludeAddresses = true)
        kwp2000.ReceiveMessage()

        val b = _kwpCommon.Interface.readByte()
        if (b == 0x55) {
            Log.WriteLine("Reboot successful!")
        }

        return eeprom
    }

    /**
     * Issues the loader's 0xA6 "Dump EEPROM" command once, on an already-running loader
     * session, and returns all 512 bytes it clocks back. Factored out of [ReadWriteEeprom] so the
     * same wire dance (first ACK, 512 raw bytes, trailing ACK -- see the loader's CmdA6 -> E1C6 ->
     * Cmd36x path) can be used both for the pre-write dump and for the optional post-write
     * verification read-back, without duplicating it. Assumes the loader is already uploaded and
     * started (as it is by the time [ReadWriteEeprom] calls this).
     */
    private fun DumpEepromInSession(kwp2000: KW2000Dialog): ByteArray {
        kwp2000.SendMessage(ServiceFromCode(0xA6), ByteArray(0), excludeAddresses = true)
        val resp = kwp2000.ReceiveMessage()
        if (!resp.IsPositiveResponse(DiagnosticService.transferData)) {
            throw IllegalStateException("Dump EEPROM failed.")
        }

        val eeprom = ByteArray(512)
        for (i in 0 until 512) {
            eeprom[i] = _kwpCommon.Interface.readByte().toByte()
        }

        kwp2000.ReceiveMessage() // trailing ACK the loader sends after the 512-byte dump
        return eeprom
    }

    /**
     * Builds and sends one message in this loader's OWN native wire format -- `[length]
     * [service][data...][checksum]`, written directly via `_kwpCommon.WriteBytes`, completely
     * bypassing `KW2000Dialog`/`Kwp2000Message`.
     *
     * Superseded `SendCustomCommandAndAwaitAck` (this method's previous approach, which went
     * through `KW2000Dialog.SendMessage`) for the same reason documented on [FlashProgramChunkSize]:
     * once this loader is running, its own receive routine (E128 in docs/Loader-sector-erase.a66)
     * only ever understands a single length byte, never the 2-byte long-form header
     * `Kwp2000Message.CalcFormatByte` silently switches to above 63 bytes. Building the wire bytes
     * directly here removes THAT specific ceiling, but not every ceiling. Callers own picking an
     * actually-safe size for their own use of this method -- this method itself only refuses what
     * genuinely cannot fit on the wire.
     * Matches `Edc15FlashVM`'s own precedent for talking to a loader this way
     * (`SendFlashWriteChunk`/`ReadFlashDataPacket`, which never go through KW2000Dialog either, for
     * the identical reason -- they just talk to a different loader binary with a different
     * address-offset convention, so their code isn't reused directly here).
     */
    private fun SendLoaderMessageRaw(service: Int, data: ByteArray) {
        if (data.size > 253) {
            throw IllegalArgumentException(
                "data.Length must be <= 253 (length byte would overflow) -- got ${data.size}. (data)")
        }

        val buf = ByteArray(2 + data.size + 1)
        buf[0] = (1 + data.size).toByte()
        buf[1] = service.toByte()
        System.arraycopy(data, 0, buf, 2, data.size)

        var checksum = 0
        for (i in 0 until buf.size - 1) {
            checksum = (checksum + (buf[i].toInt() and 0xFF)) and 0xFF
        }
        buf[buf.size - 1] = checksum.toByte()

        _kwpCommon.WriteBytes(buf)
    }

    /** C# `(byte Service, byte[] Data)` tuple returned by [ReceiveLoaderResponseRaw]. */
    private data class LoaderResponse(val Service: Int, val Data: ByteArray)

    /**
     * Reads one response in this loader's own native wire format directly off the wire,
     * bypassing `KW2000Dialog.ReceiveMessage` entirely -- not just for symmetry with
     * [SendLoaderMessageRaw], but to sidestep a real landmine that method would hit for
     * large/variable-length reads: `KW2000Dialog.ReceiveMessage`'s short-form parsing happens to
     * compute the same result as this loader's actual framing (length byte = 1 + dataLength) for
     * any length byte that ISN'T an exact multiple of 64 -- but if it ever IS (0/64/128/192),
     * ReceiveMessage misreads that as "long form, read one more length byte", something this loader
     * never does. Fixed-size ACKs (length byte always 1) never come close to that, which is why the
     * erase/program ACKs below are fine either way -- but [ReadFlashRangeInSession]'s
     * variable-length read responses realistically could hit it depending on chunk-size math, so
     * this avoids the whole category of bug by never assuming anything beyond "first byte is the
     * true length, always" -- exactly what this loader's own E15E send routine actually implements.
     * Verifies the checksum itself (E15E's own algorithm: length + service + all data bytes,
     * truncated to 8 bits) rather than trusting the wire -- this loader has no other integrity
     * check, and silently accepting a corrupted response is worse than throwing.
     */
    private fun ReceiveLoaderResponseRaw(): LoaderResponse {
        val length = _kwpCommon.ReadByte().toInt() and 0xFF
        val service = _kwpCommon.ReadByte().toInt() and 0xFF
        val dataLen = length - 1
        val data = ByteArray(maxOf(0, dataLen))
        if (dataLen > 0) {
            _kwpCommon.ReadBytes(data, dataLen)
        }
        val checksumByte = _kwpCommon.ReadByte().toInt() and 0xFF

        var expected = length
        expected = (expected + service) and 0xFF
        for (b in data) {
            expected = (expected + (b.toInt() and 0xFF)) and 0xFF
        }
        if (checksumByte != expected) {
            throw IllegalStateException(
                "Loader response checksum mismatch (got 0x${hex2(checksumByte)}, " +
                    "expected 0x${hex2(expected)}).")
        }

        return LoaderResponse(service, data)
    }

    /**
     * Sends one loader command via [SendLoaderMessageRaw] and waits for its response via
     * [ReceiveLoaderResponseRaw], resending the identical request on timeout/checksum failure
     * (clearing the receive buffer first, same as `KW2000Dialog.SendReceive`'s own
     * resend-on-timeout and `Edc15FlashVM.SendFlashWriteChunk`'s identical retry loop) -- safe to
     * resend for every current caller (CmdB0 erase, Cmd36 program, Cmd23 read all either genuinely
     * idempotent or read-only). Throws if [expectedResponseService] doesn't match after all attempts
     * are exhausted -- see call sites for why the expected byte varies (0x76 for anything acked via
     * the shared SendACK routine, 0x36 bare for Cmd23's own directly-built response).
     */
    private fun SendLoaderCommandRaw(
        service: Int, data: ByteArray, expectedResponseService: Int, description: String,
        maxAttempts: Int = 10,
    ): LoaderResponse {
        for (attempt in 1..maxAttempts) {
            SendLoaderMessageRaw(service, data)
            try {
                val response = ReceiveLoaderResponseRaw()
                if (response.Service != expectedResponseService) {
                    throw IllegalStateException(
                        "$description failed: unexpected response service " +
                            "0x${hex2(response.Service)} (expected 0x${hex2(expectedResponseService)}).")
                }
                return response
            } catch (ex: Exception) {
                // C#: catch (Exception ex) when (attempt < maxAttempts && ex is not OperationCanceledException)
                if (!(attempt < maxAttempts && ex !is OperationCanceledException)) {
                    throw ex
                }
                Log.WriteFileOnly(
                    "  $description attempt $attempt/$maxAttempts failed (${ex.message}); " +
                        "clearing the receive buffer and resending...\n")
                _kwpCommon.Interface.clearReceiveBuffer()
            }
        }

        throw SerialTimeoutException("No valid response to $description after $maxAttempts attempts.")
    }

    /**
     * Erases one flash sector (CmdB0) then programs [bytes] into it (Cmd36, [FlashProgramChunkSize]-byte
     * chunks by default, skipping all-0xFF chunks since the sector was just erased). If [verify] is
     * true, does the full in-session read-back verify afterward. Assumes the sector loader is ALREADY
     * running (see [ConnectAndStartSectorLoader]); the caller owns the connect and the
     * [TryCloseLoader] teardown. Extracted from [EraseAndRestoreSector] so the per-sector writer can
     * reuse the exact proven erase+program path. [bytes] must be non-empty and even-length.
     */
    private fun EraseAndProgramSector(
        cpuAddress: Long, bytes: ByteArray, verify: Boolean, onBytesDone: ((Int) -> Unit)? = null,
    ) {
        if (bytes.isEmpty() || bytes.size % 2 != 0) {
            throw IllegalArgumentException(
                "bytes must be a non-empty, even-length array -- Cmd36/E1C4 programs whole " +
                    "16-bit words -- got ${bytes.size} bytes. (bytes)")
        }

        // 0xB0: erase the sector at cpuAddress -- see docs/Loader-sector-erase.a66's CmdB0.
        // Validated against 0x76 (not 0xF0/0xB0+0x40) because CmdB0's handler is `CALL SendACK;
        // CALL SectorErase; JMPR CC_UC,Cmd36x` -- it calls the SAME shared SendACK routine
        // every custom command in this loader family uses (written once for Cmd36 "Program
        // flash", reused unmodified), which always tags its ACK 0x76 regardless of which
        // command triggered it.
        Log.WriteLine("Erasing sector at 0x${HexUpper(cpuAddress)}...")
        SendLoaderCommandRaw(
            0xB0,
            bytesOf(
                ((cpuAddress shr 16) and 0xFF).toInt(),
                ((cpuAddress shr 8) and 0xFF).toInt(),
                (cpuAddress and 0xFF).toInt(),
            ),
            expectedResponseService = 0x76,
            description = "Erase flash sector at 0x${HexUpper(cpuAddress)}")

        // That first ACK does NOT mean the erase is actually finished -- and, critically, it is
        // NOT the only ACK this command sends. CmdB0's handler above ends with
        // `JMPR CC_UC,Cmd36x`, and Cmd36x ITSELF starts with another `CALL SendAck` before it
        // jumps back to the main receive loop. So CmdB0 (like CmdA5/CmdA6/CmdA7/CmdA8, which all
        // share this exact SendACK-then-operation-then-Cmd36x shape) sends TWO 0x76 ACKs per
        // invocation: one immediately (before SectorErase even starts), and a second one only
        // after SectorErase's blocking JEDEC poll loop actually finishes.
        //
        // We do NOT sleep a fixed interval before reading that second ACK. SectorErase in
        // docs/Loader-sector-erase.a66 polls the flash ITSELF (its SE_Poll loop reads the erase
        // target back until it reads all-0xFF -- erase complete) before it falls through to
        // Cmd36x's SendAck, so the second ACK physically cannot arrive until the erase is done.
        // That makes the blocking read below the completion signal on its own: it returns as
        // soon as the erase finishes (typically well under a second for one Am29F400BT sector),
        // instead of always paying a flat wait. This is the main per-sector speedup -- the old
        // code did `Thread.Sleep(4000)` here (cargo-culted from Edc15FlashVM.WriteFlash's
        // whole-chip CmdA5 erase, which needs a single ~4s wait), which cost ~4s PER differing
        // sector and was almost entirely dead time. All we need is a read timeout wide enough to
        // cover a worst-case single-sector erase (Am29F400BT datasheet: ~15s absolute max, ~0.7s
        // typical); 20s matches the whole-chip recovery path's own erase-wait budget. Restored in
        // a finally so a slow/failed erase can't leave the interface stuck on the widened timeout.
        val originalReadTimeout = _kwpCommon.Interface.readTimeout
        val secondEraseAckService: Int
        try {
            _kwpCommon.Interface.readTimeout = 20_000
            secondEraseAckService = ReceiveLoaderResponseRaw().Service
        } finally {
            _kwpCommon.Interface.readTimeout = originalReadTimeout
        }
        if (secondEraseAckService != 0x76) {
            throw IllegalStateException(
                "Erase flash sector at 0x${HexUpper(cpuAddress)} (post-erase ACK) failed: " +
                    "unexpected response service 0x${hex2(secondEraseAckService)}.")
        }

        // 0x36 ("Program flash"/Cmd36/E1C4) -- happens to share transferData's own service
        // byte (0x36), since the loader's dispatch simply reinterprets an incoming
        // transferData-shaped message as its own command once it's running (same as every
        // other Cmd* here). Immediately restores bytes -- see this method's own doc
        // comment for why that's not optional.
        //
        // Chunked, NOT sent as one message covering the whole sector -- see
        // FlashProgramChunkSize's own doc comment for the full chunk-size history (240 and 249
        // were both tried and rejected by real hardware; 58 is the only value actually proven
        // safe, and independent evidence from MPPS's own captured traffic on this ECU family
        // shows it also chunks in roughly this same range).
        //
        // Skips chunks that are entirely 0xFF -- same reasoning as
        // Edc15FlashVM.WriteFlashBlock's own skipBlankChunks: NOR flash programming can only
        // clear bits (1->0), never set them, and this sector was JUST erased (all-0xFF)
        // immediately above, so writing 0xFF anywhere in it is always a verified no-op
        // regardless of chip-specific behavior -- not something specific to boot mode, per the
        // boot-mode flasher's own use of the identical optimization (Reference/Logs/Write.log).
        // A calibration sector's padding/unused regions are often long 0xFF runs, so this can
        // skip a meaningful fraction of the round trips below.
        Log.WriteLine(
            "Reprogramming original ${bytes.size} byte(s) at 0x${HexUpper(cpuAddress)} " +
                "($FlashProgramChunkSize-byte chunks)...")
        var offset = 0
        var skippedBlankBytes = 0
        while (offset < bytes.size) {
            val chunkLen = minOf(FlashProgramChunkSize, bytes.size - offset)
            val chunkAddress = (cpuAddress + offset) and 0xFFFFFFFFL

            var isBlank = true
            for (i in offset until offset + chunkLen) {
                if (bytes.u8(i) != 0xFF) {
                    isBlank = false
                    break
                }
            }

            if (isBlank) {
                skippedBlankBytes += chunkLen
                onBytesDone?.invoke(chunkLen)
            } else {
                val programData = ByteArray(3 + chunkLen)
                programData[0] = ((chunkAddress shr 16) and 0xFF).toByte()
                programData[1] = ((chunkAddress shr 8) and 0xFF).toByte()
                programData[2] = (chunkAddress and 0xFF).toByte()
                System.arraycopy(bytes, offset, programData, 3, chunkLen)

                SendLoaderCommandRaw(
                    0x36, programData, expectedResponseService = 0x76,
                    description = "Reprogram flash at 0x${HexUpper(chunkAddress)} ($chunkLen byte(s))")
                onBytesDone?.invoke(chunkLen)
            }

            offset += chunkLen
        }
        if (skippedBlankBytes > 0) {
            Log.WriteLine("Skipped $skippedBlankBytes all-0xFF byte(s) (already erased).")
        }

        // Full in-session verify, restored: Cmd23/E23E's actual bug (wrong address-high-byte
        // convention -- see ReadFlashRangeInSession's own doc comment for the full story of how
        // that was found and confirmed on real hardware) is now fixed, so this is trusted as
        // authoritative again, throwing on a real (retry-confirmed) mismatch. One retry per
        // mismatch is kept as cheap insurance against a genuine transient K-line glitch -- not
        // because the address bug is expected to still be lurking, but because that's normal
        // hygiene for any real-hardware read, same as everywhere else in this file.
        if (verify) {
            Log.WriteLine("Verifying (in-session, via the loader's own read command)...")
            val readBack = ReadFlashRangeInSession(cpuAddress, bytes.size)
            for (i in bytes.indices) {
                if (readBack[i] != bytes[i]) {
                    val mismatchAddress = (cpuAddress + i) and 0xFFFFFFFFL
                    val retryByte = ReadFlashRangeInSession(mismatchAddress, 1)[0]
                    if (retryByte == bytes[i]) {
                        Log.WriteLine(
                            "Transient verify mismatch at 0x${HexUpper(mismatchAddress)} (wrote " +
                                "0x${hex2(bytes.u8(i))}, first read back 0x${hex2(readBack.u8(i))}) did not " +
                                "reproduce on retry (0x${hex2(retryByte.toInt())}) -- continuing.")
                        continue
                    }

                    throw IllegalStateException(
                        "Verify failed at 0x${HexUpper(mismatchAddress)}: wrote 0x${hex2(bytes.u8(i))}, " +
                            "read back 0x${hex2(readBack.u8(i))} (confirmed on retry: 0x${hex2(retryByte.toInt())}).")
                }
            }
            Log.WriteLine("Verified: read-back matches the original content exactly.")
        }
    }

    /**
     * Connects (same connect/security-access/upload/kickoff sequence as
     * [ConnectAndStartSectorLoader]), erases the flash sector starting at [cpuAddress] (CPU-bus
     * addressed -- see `Edc15FlashVM.SectorFlashCpuBase` for the flash-relative-to-CPU-bus offset
     * this must already include), then IMMEDIATELY reprograms [originalBytes] back into that exact
     * address range using the loader's existing `0x36` ("Program flash") command.
     *
     * Deliberately does both in one call, not erase alone -- an erase-only test leaves the sector as
     * all-`0xFF` with no valid data until something reprograms it, and if that reprogram step then
     * fails or is never attempted, recovering means falling back to the ECU's lower-level boot-mode
     * flashing path instead of this KWP2000-based one. Restoring the sector's own original content
     * immediately keeps the net effect on the ECU a no-op if everything works, while still
     * genuinely exercising both the new `0xB0` erase command AND the existing, reused (not new)
     * `0x36` program command end to end -- this project has never exercised `0x36`/`E1C4` via
     * Edc15VM before either, so this validates that too, not just the erase command.
     *
     * Full in-session read-back verify, via [ReadFlashRangeInSession] (the same still-running
     * loader's own Cmd23).
     */
    fun EraseAndRestoreSector(cpuAddress: Long, originalBytes: ByteArray) {
        ConnectAndStartSectorLoader()
        try {
            EraseAndProgramSector(cpuAddress, originalBytes, verify = true)
        } finally {
            TryCloseLoader()
        }
    }

    /**
     * Per-sector flash write against an ALREADY-RUNNING sector loader (caller owns the connect --
     * e.g. via `Edc15FlashVM`'s Connect uploading the sector loader, or
     * [ConnectAndStartSectorLoader]). For each sector, compares the loader's CmdB2 checksum of the
     * ECU's current content against [ComputeSectorChecksum] of the same range of [image]; only
     * sectors that DIFFER (or all, if [forceFull]) are erased and reprogrammed via the proven
     * [EraseAndProgramSector]. When [verify] is set, re-queries each written sector's checksum
     * afterward and throws on any mismatch. Always tells the loader to shut down ([TryCloseLoader])
     * on the way out.
     *
     * Relies on the CmdB2 checksum command in the uploaded loader (docs/Loader-sector-erase.a66);
     * the ECU checksum and [ComputeSectorChecksum] agree by construction (identical 16-bit LE-word
     * sum).
     */
    fun WritePerSectorToRunningLoader(
        image: ByteArray, verify: Boolean, forceFull: Boolean,
        onStage: ((String) -> Unit)? = null, onPercent: ((Int) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null, turboGates: Boolean = false,
    ) {
        if (image.size < 0x80000) {
            throw IllegalArgumentException(
                "image is ${image.size} bytes; expected at least 0x80000 (a full EDC15 flash image). (image)")
        }

        val sectors = Edc15FlashVM.FlashSectors
        try {
            val toWrite = ArrayList<Int>()
            onStage?.invoke(
                if (forceFull) "Full write requested -- every sector will be erased and rewritten."
                else "Checking sector checksums to find changed sectors...")
            for (i in 0 until sectors.size) {
                val (startRaw, endRaw) = sectors[i]
                val start = startRaw.toLong()
                val end = endRaw.toLong()
                if (forceFull) {
                    toWrite.add(i)
                    continue
                }

                val ecu = QuerySectorChecksumViaLoader(start, end)
                val file = ComputeSectorChecksum(image, start.toInt(), (end - start).toInt())
                if (ecu == file) {
                    Log.WriteLine(
                        "Sector $i (0x${HexUpper(start)}-0x${HexUpper(end)}): unchanged (checksum 0x${hex4(ecu)}) -- skipping.")
                } else {
                    Log.WriteLine(
                        "Sector $i (0x${HexUpper(start)}-0x${HexUpper(end)}): differs (ECU 0x${hex4(ecu)}, file 0x${hex4(file)}) -- will write.")
                    toWrite.add(i)
                }
            }

            if (toWrite.size == 0) {
                onStage?.invoke("All sectors already match the image -- nothing to write.")
                onPercent?.invoke(100)
                return
            }

            if (turboGates) {
                CheckTurboLinkBeforeErase(image, toWrite)
            }

            onStage?.invoke(
                "Writing ${toWrite.size} of ${sectors.size} sector(s) (${toWrite.joinToString(", ")})...")

            // Progress by bytes programmed, not by sector: a 64 KB sector takes a few seconds.
            var totalBytes = 0L
            var doneBytes = 0L
            for (i in toWrite) {
                val (s, e) = sectors[i]
                totalBytes += e.toLong() - s.toLong()
            }
            var lastPercent = -1
            val bytesDone: (Int) -> Unit = { n ->
                doneBytes += n
                val percent = (doneBytes * 100 / totalBytes).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    onPercent?.invoke(percent)
                }
            }

            for (k in 0 until toWrite.size) {
                if (isStopRequested?.invoke() == true) {
                    throw OperationCanceledException("Stopped before writing the next sector.")
                }

                val i = toWrite[k]
                val (startRaw, endRaw) = sectors[i]
                val start = startRaw.toLong()
                val end = endRaw.toLong()
                val cpuStart = (start + Edc15FlashVM.SectorFlashCpuBase.toLong()) and 0xFFFFFFFFL
                val sectorBytes = ByteArray((end - start).toInt())
                System.arraycopy(image, start.toInt(), sectorBytes, 0, sectorBytes.size)
                EraseAndProgramSector(cpuStart, sectorBytes, verify = false, onBytesDone = bytesDone)
            }

            if (verify) {
                onStage?.invoke("Verifying written sectors (re-querying checksums)...")
                var bad = 0
                for (i in toWrite) {
                    val (startRaw, endRaw) = sectors[i]
                    val start = startRaw.toLong()
                    val end = endRaw.toLong()
                    val ecu = QuerySectorChecksumViaLoader(start, end)
                    val file = ComputeSectorChecksum(image, start.toInt(), (end - start).toInt())
                    if (ecu != file) {
                        bad++
                        Log.WriteLine(
                            "VERIFY FAILED sector $i (0x${HexUpper(start)}-0x${HexUpper(end)}): ECU 0x${hex4(ecu)} != file 0x${hex4(file)}.")
                    }
                }
                if (bad > 0) {
                    throw IllegalStateException(
                        "$bad sector(s) failed post-write checksum verification.")
                }
                onStage?.invoke("Verify passed: all written sectors match the image.")
            }
        } finally {
            TryCloseLoader()
        }
    }

    /**
     * The two gates of a write at 250000 baud, both run BEFORE the first erase, so failing
     * either one leaves the flash untouched (the caller's finally reboots the ECU normally):
     *  1. Sector 0 (0x0-0x10000, boot block: the KWP2000 boot code that every later write and the
     *     recovery mode rely on) is never written at 250000.
     *  2. The link is proven on real traffic at that speed: 8 KB of an UNCHANGED sector (its ECU
     *     checksum already equals the file's) are read back through the loader and must equal the
     *     file byte for byte. Every loader frame is also checksummed (8 bits), and the written
     *     sectors are re-verified afterward as at any speed.
     */
    private fun CheckTurboLinkBeforeErase(image: ByteArray, toWrite: List<Int>) {
        if (toWrite.contains(0)) {
            throw IllegalStateException(
                "Turbo (250000 baud) never writes sector 0 (boot block) -- nothing erased; " +
                    "write this file at High.")
        }

        val sectors = Edc15FlashVM.FlashSectors
        // C#: Enumerable.Range(0, sectors.Length).First(i => !toWrite.Contains(i))  (throws if none)
        var unchanged = -1
        for (i in 0 until sectors.size) {
            if (!toWrite.contains(i)) {
                unchanged = i
                break
            }
        }
        if (unchanged < 0) {
            throw IllegalStateException("Sequence contains no matching element")
        }
        val (unchangedStart, _) = sectors[unchanged]
        val start = unchangedStart.toLong()
        Log.WriteLine(
            "Turbo link check: reading back 0x${HexUpper(TurboReadBackLength.toLong())} bytes of unchanged sector " +
                "$unchanged (0x${HexUpper(start)})...")
        val back: ByteArray
        try {
            back = ReadFlashRangeInSession(
                (start + Edc15FlashVM.SectorFlashCpuBase.toLong()) and 0xFFFFFFFFL, TurboReadBackLength)
        } catch (ex: Exception) {
            throw IllegalStateException(
                "Turbo link check failed (${ex.message}) -- nothing erased; write at High.", ex)
        }
        for (i in back.indices) {
            if (back[i] != image[(start + i).toInt()]) {
                throw IllegalStateException(
                    "Turbo link check failed: byte 0x${HexUpper(start + i)} read 0x${hex2(back.u8(i))}, file " +
                        "0x${hex2(image.u8((start + i).toInt()))} -- nothing erased; write at High.")
            }
        }
        Log.WriteLine("Turbo link check passed.")
    }

    /**
     * Connects/uploads the sector loader (via [ConnectAndStartSectorLoader], so the caller must
     * have already done the KW1281 + KW2000 wakeup) and queries the loader's CmdB2 checksum for every
     * entry in `Edc15FlashVM.FlashSectors`, returning one ushort per sector (in sector order).
     * Read-only: touches no flash contents. Used by the temporary diagnostic command to validate the
     * loader's checksum command + [ComputeSectorChecksum] parity on real hardware before the
     * per-sector write ever relies on it.
     */
    fun QueryAllSectorChecksums(): IntArray {
        ConnectAndStartSectorLoader()
        try {
            val sectors = Edc15FlashVM.FlashSectors
            val result = IntArray(sectors.size)
            for (i in 0 until sectors.size) {
                val (startRaw, endRaw) = sectors[i]
                val start = startRaw.toLong()
                val end = endRaw.toLong()
                result[i] = QuerySectorChecksumViaLoader(start, end)
                Log.WriteLine("Sector $i (0x${HexUpper(start)}-0x${HexUpper(end)}): ECU checksum 0x${hex4(result[i])}")
            }
            return result
        } finally {
            TryCloseLoader()
        }
    }

    /**
     * Shared connect step for the proven sector-erase loader (extracted from
     * [EraseAndRestoreSector] so [QueryAllSectorChecksums] and any future per-sector writer can
     * reuse it): assumes the caller has ALREADY done stage 1 (the standard KW1281 wakeup) and stage 2
     * (EndCommunication + a 10400 KW2000-mode wakeup), then starts the programming session, requests
     * security access, uploads [GetSectorEraseLoader], and launches it. On return the loader is
     * running and all further traffic goes through [SendLoaderCommandRaw] (its own native wire
     * format), not KW2000Dialog.
     */
    private fun ConnectAndStartSectorLoader() {
        val kwp2000 = KW2000Dialog(_kwpCommon, _controllerAddress and 0xFF)
        kwp2000.VerboseLog = false

        kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x89))
        kwp2000.SendReceive(DiagnosticService.startDiagnosticSession, bytesOf(0x85))

        val accMod = 0x41
        val resp = kwp2000.SendReceive(DiagnosticService.securityAccess, bytesOf(accMod))

        var buf = bytesOf(accMod + 1)
        if (!BodyBytes(resp).contentEquals(bytesOf(accMod, 0x00, 0x00))) {
            val seedBuf = SkipTake(BodyBytes(resp), 1, 4)
            val keyBuf = Edc15KeyAlgorithms.ComputeLvl41Key(0x508DA647L, 0x3800000L, seedBuf)
            buf += keyBuf
        }
        kwp2000.SendReceive(DiagnosticService.securityAccess, buf)

        UploadAndStartSectorLoader(kwp2000)
    }

    /**
     * Asks the RUNNING sector loader for its CmdB2 checksum of the flash-relative range
     * [[flashStart], [flashEnd]) (0x00000-0x80000). Converts to the loader's read-convention CPU
     * addresses ([FlashReadCpuBase]) internally -- the same convention [ReadFlashRangeInSession]
     * uses -- so the loader checksums the correct flash content. Assumes
     * [ConnectAndStartSectorLoader] has run. Returns the 2-byte checksum, comparable directly
     * against [ComputeSectorChecksum] over the same flash-relative bytes.
     */
    private fun QuerySectorChecksumViaLoader(flashStart: Long, flashEnd: Long): Int {
        val cpuStart = (flashStart + FlashReadCpuBase) and 0xFFFFFFFFL
        val cpuEnd = (flashEnd + FlashReadCpuBase) and 0xFFFFFFFFL
        val body = bytesOf(
            ((cpuStart shr 16) and 0xFF).toInt(), ((cpuStart shr 8) and 0xFF).toInt(), (cpuStart and 0xFF).toInt(),
            ((cpuEnd shr 16) and 0xFF).toInt(), ((cpuEnd shr 8) and 0xFF).toInt(), (cpuEnd and 0xFF).toInt(),
        )
        val data = SendLoaderCommandRaw(
            0xB2, body, expectedResponseService = 0xB2,
            description = "Checksum flash range 0x${HexUpper(flashStart)}-0x${HexUpper(flashEnd)} " +
                "(cpu 0x${HexUpper(cpuStart)}-0x${HexUpper(cpuEnd)})").Data
        if (data.size < 2) {
            throw IllegalStateException(
                "Checksum query for 0x${HexUpper(flashStart)}-0x${HexUpper(flashEnd)} returned ${data.size} data " +
                    "byte(s), expected 2.")
        }
        return ((data.u8(0) shl 8) or data.u8(1)) and 0xFFFF
    }

    /**
     * Best-effort loader shutdown: sends CmdA2 ("Reboot") -- the same custom command
     * [ReadWriteEeprom] already uses to return the ECU to normal operation when it's done -- and
     * never throws itself, so it can't mask whatever real error is already propagating out of
     * [EraseAndRestoreSector]'s try block. Mirrors `Edc15FlashVM.TryCloseEcu`'s exact reasoning and
     * doc comment almost word for word: without this, a mid-operation failure (or even just success
     * followed by never telling the loader to stop) leaves it running with no idea the tester is
     * done, and the NEXT wakeup attempt has to fight past that instead of getting a clean slate.
     */
    private fun TryCloseLoader() {
        try {
            SendLoaderCommandRaw(0xA2, ByteArray(0), expectedResponseService = 0x76, description = "Close loader (reboot)")

            // CmdA2's ACK (above) is followed by a RAW 0x55 byte (via XmitRL7, not enveloped --
            // see CmdA2's own definition in docs/Loader-sector-erase.a66), the same shape
            // ReadWriteEeprom's own identical reboot step already expects.
            val b = _kwpCommon.Interface.readByte()
            if (b == 0x55) {
                Log.WriteLine("Loader closed (ECU rebooted to normal operation).")
            } else {
                Log.WriteLine("(Loader close: expected a final 0x55 after reboot, got 0x${hex2(b)}.)")
            }
        } catch (ex: Exception) {
            Log.WriteLine("(Best-effort loader close after failure also failed: ${ex.message})")
        }
    }

    /**
     * Reads [length] bytes starting at [cpuAddress] using the loader's own Cmd23/E23E ("Read flash")
     * command. Assumes the sector-erase loader ([GetSectorEraseLoader]) is ALREADY uploaded and
     * running -- this does not connect, upload, or kick anything off; call it only right after
     * [EraseAndRestoreSector] (or another method that leaves this exact loader running), on the same
     * physical connection.
     *
     * This is what lets [EraseAndRestoreSector] verify without disconnecting and re-uploading a
     * different loader (`Edc15FlashVM`'s own, separate flash loader) through a fresh wakeup.
     */
    fun ReadFlashRangeInSession(cpuAddress: Long, length: Int): ByteArray {
        if (length <= 0) {
            throw IllegalArgumentException("length must be positive -- got $length. (length)")
        }

        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val chunkLen = minOf(ReadFlashRangeChunkSize, length - offset)
            val chunkAddress = (cpuAddress + offset) and 0xFFFFFFFFL

            // Address-high byte uses Loader-flash.bin's convention
            // (flash-relative-offset-high-byte + 0x08), NOT this loader's usual
            // SectorFlashCpuBase(0x200000)-based one CmdB0/Cmd36 use -- see this method's own
            // doc comment for why.
            // Mid/low bytes are unaffected -- SectorFlashCpuBase's low 16 bits are zero, so
            // cpuAddress and the flash-relative offset share the same low 16 bits regardless of
            // which convention the high byte uses.
            val flashRelativeHighByte =
                ((((chunkAddress - (Edc15FlashVM.SectorFlashCpuBase.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL) shr 16) and 0xFF).toInt()
            val addrHigh = (flashRelativeHighByte + 0x08) and 0xFF

            val data = SendLoaderCommandRaw(
                0x23,
                bytesOf(
                    addrHigh,
                    ((chunkAddress shr 8) and 0xFF).toInt(),
                    (chunkAddress and 0xFF).toInt(),
                    chunkLen and 0xFF,
                ),
                expectedResponseService = 0x36,
                description = "Read flash at 0x${HexUpper(chunkAddress)} ($chunkLen byte(s))").Data

            if (data.size != chunkLen) {
                throw IllegalStateException(
                    "Read flash at 0x${HexUpper(chunkAddress)}: expected $chunkLen byte(s) back, " +
                        "got ${data.size}.")
            }

            System.arraycopy(data, 0, result, offset, chunkLen)
            offset += chunkLen
        }

        return result
    }

    /**
     * Writes addressValuePairs to EEPROM using the loader's 0xA9/0xAA batched "write N bytes"
     * commands (Loader-EEPROM.bin). Pairs are grouped into maximal runs of the same EEPROM page
     * (address <= 0xFF => page 0, else page 1), preserving the caller's original order across runs,
     * and each run is further chunked to at most 255 pairs -- the loader's count parameter
     * (E3W0/E3W1's R4, moved in from a single byte in the command buffer) can't represent more than
     * that in one command.
     */
    private fun WriteEepromBatched(kwp2000: KW2000Dialog, addressValuePairs: List<Pair<Int, Int>>) {
        val maxPairsPerChunk = 255

        var i = 0
        while (i < addressValuePairs.size) {
            val page1 = addressValuePairs[i].first > 0xFF

            var runEnd = i + 1
            while (runEnd < addressValuePairs.size &&
                (addressValuePairs[runEnd].first > 0xFF) == page1 &&
                runEnd - i < maxPairsPerChunk
            ) {
                runEnd++
            }

            val count = runEnd - i
            val service = ServiceFromCode(if (page1) 0xAA else 0xA9)

            kwp2000.SendMessage(service, bytesOf(count), excludeAddresses = true)
            var resp = kwp2000.ReceiveMessage()
            if (!resp.IsPositiveResponse(DiagnosticService.transferData)) {
                throw IllegalStateException("Write EEPROM (batched) failed.")
            }

            val raw = ByteArray(count * 2)
            for (j in 0 until count) {
                val pair = addressValuePairs[i + j]
                raw[j * 2] = (pair.first and 0xFF).toByte()
                raw[j * 2 + 1] = pair.second.toByte()
            }

            _kwpCommon.WriteBytes(raw)
            Log.WriteLine(
                "Sent $count pairs to page ${if (page1) 1 else 0}: ${Utils.DumpBytes(raw)}",
                LogDest.File)

            resp = kwp2000.ReceiveMessage()
            if (!resp.IsPositiveResponse(DiagnosticService.transferData)) {
                throw IllegalStateException("Write EEPROM (batched) failed.")
            }

            i = runEnd
        }
    }

    /** The values DisplayEepromInfo computes from an EDC15 EEPROM image and displays it. */
    data class Edc15EepromInfo(
        val Skc: Int,
        val OdometerKm: Double,
        val Vin: String,
        val ImmoNumber: String,
        val ImmoId: String,
        val ImmoIsOn: Boolean,
    )

    companion object {
        /** Bytes read back by [CheckTurboLinkBeforeErase]. */
        private const val TurboReadBackLength = 0x2000

        /**
         * CPU-bus base the loader's **read** path (Cmd23/E23E/E290) addresses this flash chip at:
         * 0x080000, i.e. address-high byte = (flash-relative offset >> 16) + 0x08. This is NOT the
         * same as the write/erase base `Edc15FlashVM.SectorFlashCpuBase` (0x200000) that CmdB0/Cmd36
         * use -- see [ReadFlashRangeInSession]'s doc comment for the real-hardware bug hunt that
         * established this. CmdB2/ChecksumRange reads flash via the same E290, so it MUST be given
         * read-convention addresses, not 0x200000-based ones.
         */
        private const val FlashReadCpuBase = 0x080000L

        /**
         * Max data bytes per [ReadFlashRangeInSession] request. (The C# doc comment says "kept equal to
         * FlashProgramChunkSize" but the C# constants really are 58 and 128 -- kept verbatim.)
         */
        private const val ReadFlashRangeChunkSize = 58

        /**
         * Max data bytes per [EraseAndRestoreSector] program-flash chunk.
         *
         * Settled on the bench (via a temporary chunk-size sweep diagnostic, since removed). Every
         * chunk size from 66 up to 250 was tried on real hardware and ALL succeeded. Crucially, bigger
         * was NOT faster: sizes 66..~200 timed the same, and 250 was actually SLOWER, confirming that
         * at 124800 baud the data bytes dominate and per-chunk overhead is tiny, while a near-max
         * frame just adds latency.
         *
         * So the size is chosen not for throughput but to avoid a short trailing chunk: **128**
         * divides every EDC15 flash sector exactly (all are powers of two -- seven 64KB, one 32KB, two
         * 8KB, one 16KB; 8192/128 = 64), so no sector ever ends on a runt chunk. Still even
         * (required: Loader.a66's E1C4 programs whole 16-bit words, and an odd chunk size silently
         * drops the last byte of every full chunk via E1C4's `SUB R4,#4 / SHR R4,#01H / SUB R4,#1`
         * word-count arithmetic). It's ~2x fewer round trips than 66 with no measured downside, and
         * comfortably clear of the size where 250 slowed down. Do not exceed the 254-byte frame
         * ceiling (1-byte length field). The real speed lever was removing the per-sector erase wait,
         * not this.
         *
         * Re-checked 2026-12-07 at 250000 with one port write per frame: 248-byte chunks took the
         * same ~4.6 s per 64 KB sector as 128 (the ECU's programming side sets the pace).
         */
        private const val FlashProgramChunkSize = 128

        /**
         * The K-line can drop a byte mid-transfer during the (slow, multi-chunk) loader upload.
         * Retry the individual chunk rather than aborting the whole read/write. Used for every loader
         * upload in this class (EEPROM loader and the sector-erase loader). Incorporates
         * gmenounos/kw1281test#185.
         */
        private fun SendTransferDataWithRetry(kwp2000: KW2000Dialog, data: ByteArray, maxAttempts: Int = 3) {
            var attempt = 1
            while (true) {
                try {
                    kwp2000.SendReceive(DiagnosticService.transferData, data, excludeAddresses = true)
                    return
                } catch (ex: Exception) {
                    // C#: catch (TimeoutException) when (attempt < maxAttempts)
                    if (!(IsTimeout(ex) && attempt < maxAttempts)) {
                        throw ex
                    }
                    Log.WriteLine(
                        "Timed out sending loader block (attempt $attempt/$maxAttempts)." +
                            " Retrying...")
                    Thread.sleep(200)
                }
                attempt++
            }
        }

        /**
         * Uploads GetSectorEraseLoader() to 0x40E000 and launches it, assuming the caller has
         * already opened the programming session + security access on [kwp2000]. Shared by
         * [ConnectAndStartSectorLoader] (which does its own session/security first) and
         * Edc15FlashVM.Connect's uploadLoaderOverride (session/security done in ConnectOnce), so the
         * per-sector write inherits Connect's recovery + speed + retry.
         */
        internal fun UploadAndStartSectorLoader(kwp2000: KW2000Dialog) {
            val loader = GetSectorEraseLoader()
            val len = loader.size
            val downloadResponse = kwp2000.SendReceive(
                DiagnosticService.requestDownload,
                bytesOf(0x40, 0xE0, 0x00, 0x00, (len shr 16) and 0xFF, (len shr 8) and 0xFF, len and 0xFF),
                excludeAddresses = true)
            val maxBlockLen = BodyBytes(downloadResponse)[0].toInt() and 0xFF
            var streamPos = 0
            while (true) {
                Thread.sleep(5)
                val readCount = StreamRead(loader, streamPos, maxBlockLen - 1)
                if (readCount == 0) {
                    break
                }
                val blockBytes = loader.copyOfRange(streamPos, streamPos + readCount)
                streamPos += readCount

                SendTransferDataWithRetry(kwp2000, blockBytes)
            }

            kwp2000.SendMessage(
                DiagnosticService.startRoutineByLocalIdentifier, bytesOf(0x02), excludeAddresses = true)
            kwp2000.ReceiveMessage()
        }

        /**
         * The client-side twin of the loader's CmdB2/ChecksumRange (docs/Loader-sector-erase.a66): a
         * 16-bit "rotate-left-1 then add" rolling checksum over [data] ([offset]..[offset]+[length]).
         * MUST stay byte-for-byte equivalent to the assembly, since the whole point is that the value
         * computed here over the binary equals the value the running loader computes over the ECU's
         * flash for the same range. This is a change-detection checksum only -- NOT the ECU
         * calibration checksum. Returns the C# ushort as an Int (0..0xFFFF).
         */
        fun ComputeSectorChecksum(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
            var acc = 0
            for (i in offset until offset + length) {
                acc = ((acc shl 1) or (acc ushr 15)) and 0xFFFF // ROL 1
                acc = (acc + (data[i].toInt() and 0xFF)) and 0xFFFF // += byte (16-bit wrap)
            }
            return acc
        }

        /**
         * Pure part of the C# `DisplayEepromInfo`: computes the values from an EDC15 EEPROM image.
         */
        fun GetEepromInfo(eeprom: ByteArray): Edc15EepromInfo {
            val skc = Utils.GetShort(eeprom, 0x12E)

            var odometerKm: Double =
                (eeprom.u8(0x1BF) +
                    (eeprom.u8(0x1C0) shl 8) +
                    (eeprom.u8(0x1C1) shl 16) +
                    ((eeprom.u8(0x1C2) and 0x3F) shl 24)).toDouble()
            odometerKm /= 100.0

            val vin = Utils.DumpAscii(eeprom.copyOfRange(0x140, 0x140 + 17))
            val immoNumber = Utils.DumpAscii(eeprom.copyOfRange(0x131, 0x131 + 14))
            val immoId = Utils.DumpBytes(eeprom.copyOfRange(0x126, 0x126 + 7))

            val immo1Addr = 0x1B0
            val immo1 = eeprom.u8(immo1Addr)
            val immo2Addr = 0x1DE
            val immo2 = eeprom.u8(immo2Addr)
            val immoIsOn = !(immo1 == 0x60 && immo2 == 0x60)

            return Edc15EepromInfo(skc, odometerKm, vin, immoNumber, immoId, immoIsOn)
        }

        /** Logs the info of [GetEepromInfo] through the area's [ILog] (C#: `Log.WriteLine`). */
        fun DisplayEepromInfo(eeprom: ByteArray) {
            val info = GetEepromInfo(eeprom)
            Log.WriteLine("SKC: ${String.format(Locale.ROOT, "%05d", info.Skc)}")
            Log.WriteLine("Odometer: ${CsDouble(info.OdometerKm)} km")
            Log.WriteLine("VIN: ${info.Vin}")
            Log.WriteLine("Immo Number: ${info.ImmoNumber}")
            Log.WriteLine("Immo Id: ${info.ImmoId}")
            val immo1Addr = 0x1B0
            val immo2Addr = 0x1DE
            val immoStatus = if (info.ImmoIsOn) "On" else "Off"
            Log.WriteLine(
                "Immo is $immoStatus ($${String.format(Locale.ROOT, "%03X", immo1Addr)}=$${hex2(eeprom.u8(immo1Addr))}, " +
                    "$${String.format(Locale.ROOT, "%03X", immo2Addr)}=$${hex2(eeprom.u8(immo2Addr))})")
        }

        /**
         * The single EEPROM loader used for both reads and writes: reads/writes the serial EEPROM,
         * exposes the 0xA9/0xAA "write N bytes" batched-write commands, and sets up its own
         * EEPROM-bus GPIO directions at the start of every write (the EInit routine) so a write
         * needs no dump in front of it. See Loader-EEPROM.a66 (assembled to Loader-EEPROM.bin with
         * Tools/c166/reasm.py, verified byte-identical to Keil, and validated on hardware). Replaced
         * the stock single-byte-write Loader.bin, which is gone -- this loader is a strict superset
         * of it.
         */
        private fun GetEepromLoader(): ByteArray = GetLoaderFromResource("/edc15/Loader-EEPROM.bin")

        /**
         * Same loader as GetEepromLoader() (but the sector-erase one): Loader-sector-erase.bin
         * (assembled from docs/Loader-sector-erase.a66), a classpath resource under `/edc15/`.
         */
        private fun GetSectorEraseLoader(): ByteArray = GetLoaderFromResource("/edc15/Loader-sector-erase.bin")

        /**
         * Shared by GetEepromLoader()/GetSectorEraseLoader(): loads the named resource and patches
         * it exactly the way the ECU's boot ROM requires -- see the "must be EFCD8631" comment
         * below. This patching is entirely a function of the resource's own bytes and length, so it
         * applies unchanged to any loader binary of any size/content, including a larger one with new
         * commands appended (no manual checksum work needed when swapping in a different compiled
         * loader).
         *
         * PORT: `Assembly.GetManifestResourceStream` -> `Class.getResourceAsStream`.
         */
        internal fun GetLoaderFromResource(resourceName: String): ByteArray {
            val raw: ByteArray =
                (Edc15VM::class.java.getResourceAsStream(resourceName)
                    ?: throw IllegalStateException("Unable to load $resourceName embedded resource."))
                    .use { it.readBytes() }
            var loaderLength = raw.size.toLong() + 4 // Add 4 bytes for checksum correction
            loaderLength = (loaderLength + 7) / 8 * 8 // Round up to a multiple of 8 bytes
            val buf = ByteArray(loaderLength.toInt())

            System.arraycopy(raw, 0, buf, 0, raw.size)

            // In order for this loader to be executed by the ECU, the checksum of all the bytes
            // must be EFCD8631.

            // Patch the loader with the location of the end (actually 1 byte past the end)
            val loaderEnd = (0xE000 + loaderLength.toInt()) and 0xFFFF
            buf[0x0E] = (loaderEnd and 0xFF).toByte()
            buf[0x0F] = (loaderEnd ushr 8).toByte()

            // Take the checksum of the loader up to but not including the checksum correction
            val (r6, r1) = Checksum(0xEFCD, 0x8631, buf.copyOfRange(0, buf.size - 4))

            // Calculate the checksum correction bytes and insert them at the end of the loader
            val padding = CalcPadding(r6, r1)
            System.arraycopy(padding, 0, buf, buf.size - 4, 4)

            return buf
        }

        /**
         * Calculate the checksum correction padding needed to result in a checksum of EFCD8631.
         * (PORT: `internal` instead of `private` so the self-test can reach it.)
         */
        internal fun CalcPadding(r6: Int, r1: Int): ByteArray {
            val paddingH = (0xDF9B xor (r6 and 0xFFFF)) and 0xFFFF
            val paddingL = ((r1 and 0xFFFF) - 0xAB85) and 0xFFFF

            return bytesOf(
                paddingL and 0xFF,
                paddingL ushr 8,
                paddingH and 0xFF,
                paddingH ushr 8,
            )
        }

        /**
         * EDC15 checksum algorithm (sub_1584).
         * Calculates a 32-bit checksum of an array of bytes based on an initial 32-bit seed.
         * Based on https://www.ecuconnections.com/forum/viewtopic.php?f=211&t=49704&sid=5cf324c44d2c74d372984f428ffea5ed
         *
         * @param r6In Input: High word of seed
         * @param r1In Input: Low word of seed
         * @param buf Buffer to calculate checksum for
         * @return (r6, r1) = (High word of checksum, Low word of checksum) -- the C# `ref` params.
         *         (PORT: `internal` instead of `private` so the self-test can reach it.)
         */
        internal fun Checksum(r6In: Int, r1In: Int, buf: ByteArray): Pair<Int, Int> {
            var r6 = r6In and 0xFFFF
            var r1 = r1In and 0xFFFF
            var r3 = 0 // Buffer index
            val r0 = buf.size
            while (true) {
                r1 = r1 xor GetBuf(buf, r3); r3 += 2
                val (rolled, c) = Rol(r1, r6)
                r1 = rolled
                r6 = (r6 - GetBuf(buf, r3) - c) and 0xFFFF; r3 += 2
                r6 = r6 xor r1
                if (r3 >= r0) {
                    break
                }

                r1 = (r1 - GetBuf(buf, r3) - 1) and 0xFFFF; r3 += 2
                r1 = (r1 + 0xDAAD) and 0xFFFF
                r6 = r6 xor GetBuf(buf, r3); r3 += 2
                r6 = Ror(r6, r1)
                if (r3 >= r0) {
                    break
                }
            }
            return Pair(r6, r1)
        }

        /** Rotates a 16-bit value right by [count] bits. (PORT: `internal` for the self-test.) */
        internal fun Ror(value: Int, count: Int): Int {
            val c = count and 0xF
            val v = value and 0xFFFF
            return ((v ushr c) or (v shl (16 - c))) and 0xFFFF
        }

        /**
         * Rotates a 16-bit value left by [count] bits. Carry will be equal to the last bit rotated or
         * 0 if the low 4 bits of count are 0. Returns (value, carry) -- the C# `out` param.
         * (PORT: `internal` for the self-test.)
         */
        internal fun Rol(value: Int, count: Int): Pair<Int, Int> {
            val c = count and 0xF
            val v = value and 0xFFFF
            val result = ((v shl c) or (v ushr (16 - c))) and 0xFFFF
            val carry = if ((result and 1) == 0 || c == 0) 0 else 1
            return Pair(result, carry)
        }

        private fun GetBuf(buf: ByteArray, ix: Int): Int = (buf.u8(ix) + (buf.u8(ix + 1) shl 8)) and 0xFFFF

        // ---- small private helpers ----

        /** C# `x.ToString("X")` for an unsigned value. */
        private fun HexUpper(v: Long): String = java.lang.Long.toHexString(v).uppercase(Locale.ROOT)

        /** C# `double.ToString()` for the value ranges used here (plain notation, no trailing ".0"). */
        private fun CsDouble(x: Double): String = BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

        /** C# `MemoryStream.Read(buffer, 0, count)` -- number of bytes available (0 at the end). */
        private fun StreamRead(source: ByteArray, pos: Int, count: Int): Int {
            if (count < 0) {
                throw IllegalArgumentException("count must be non-negative -- got $count.")
            }
            return minOf(count, source.size - pos)
        }

        /** C# `TimeoutException`: the interface-level [SerialTimeoutException] (or a JDK timeout). */
        private fun IsTimeout(ex: Throwable): Boolean =
            ex is SerialTimeoutException || ex is java.util.concurrent.TimeoutException

        /** C# `resp.Body` (a `List<byte>`) as a ByteArray. */
        private fun BodyBytes(m: Kwp2000Message): ByteArray =
            ByteArray(m.Body.size) { m.Body[it].toInt().toByte() }

        /** C# `bytes.Skip(skip).Take(take).ToArray()`. */
        private fun SkipTake(bytes: ByteArray, skip: Int, take: Int): ByteArray {
            val from = minOf(skip, bytes.size)
            val to = minOf(from + take, bytes.size)
            return bytes.copyOfRange(from, to)
        }

        /**
         * C# `(DiagnosticService)0xA2`: the loader's custom service codes (0xA2 reboot, 0xA6 dump
         * EEPROM, 0xA9/0xAA batched EEPROM write) are cast into the enum although they are not
         * standard KWP2000 services. PORT: [DiagnosticService] is a value class around the byte,
         * so any code is representable.
         */
        private fun ServiceFromCode(code: Int): DiagnosticService = DiagnosticService.fromByte(code)
    }
}
