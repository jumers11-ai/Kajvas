package vagsuite.flash

import java.io.ByteArrayOutputStream
import java.time.Duration

/**
 * The EDC15 external-flash entry points of C# `Tester` (`Tester.cs`): [DumpEdc15Flash], [LoadEdc15Flash],
 * [RunForcedRecovery] and [FormatElapsed], i.e. everything between the caller and [Edc15FlashVM] (pre-write
 * validation, checksum gating, recovery / whole-chip / per-sector path selection, elapsed-time log line).
 *
 * NOT ported (by design): `DumpEdc15FlashBoot` / `LoadEdc15FlashBoot` / `Edc15BootModeVM` (microcontroller boot-mode path).
 *
 * PORT notes:
 *  - File names became byte arrays: [DumpEdc15Flash] returns the image read from the ECU, [LoadEdc15Flash] takes
 *    the image to write. The C# `filename` parameter survives as a DISPLAY-ONLY label used in log/warning messages.
 *  - C# `LoadEdc15Flash` corrected the checksums in its in-memory copy of the file and persisted the result with
 *    `File.WriteAllBytes(filename, image)`. Here the caller's array is never modified: the correction is applied
 *    to a private copy (which is what gets flashed) and that corrected copy is handed to [LoadEdc15Flash]'s
 *    `onImageCorrected` callback so the app can store it, at the exact point where C# wrote the file.
 *  - C# `Stopwatch`/`TimeSpan` -> `System.nanoTime()`/[Duration].
 *  - C# `Program.Log` is the optional constructor parameter [Log] (default: the ambient top-level `vagsuite.flash.Log`).
 */
class Edc15FlashTester(
    private val _kwpCommon: IKwpCommon,
    private val Log: ILog = vagsuite.flash.Log
) {
    /**
     * Reads the full EDC15 external program flash (~512KB) and returns it. Unlike
     * `ReadWriteEdc15Eeprom` (which reuses the app's normal KW2000 wakeup), this uses
     * its own ISO14230 slow-init handshake internally -- see [Edc15FlashVM.Connect].
     *
     * @param filename PORT: display-only name used in the log lines / checksum warning (C#: the output file);
     * default "EDC15_Flash.bin".
     * @param onChecksumWarning Invoked once, after a successful read, only if [Edc15Checksum] recognizes the
     * dumped image's layout AND finds at least one region whose stored checksum doesn't match the
     * image's actual contents -- e.g. a read that completed but was subtly corrupted. Purely
     * informational (this never blocks or retries the read); an image whose layout isn't recognized
     * at all is silently skipped rather than reported as a warning, since "unrecognized" isn't
     * evidence of anything wrong.
     * @return the 0x80000-byte flash image (only returned on success; on any failure this throws and the
     * partial data is discarded).
     */
    fun DumpEdc15Flash(
        variant: Edc15FlashVM.Variant, filename: String? = null, onChecksumWarning: ((String) -> Unit)? = null,
        isStopRequested: (() -> Boolean)? = null,
        flashSpeed: Edc15FlashVM.FlashSpeed = Edc15FlashVM.FlashSpeed.Medium,
        keyVariant: Edc15FlashVM.Variant? = null, forceRecovery: Boolean = false
    ): ByteArray {
        // Covers the WHOLE command, connect included, not just the bulk transfer -- matches what
        // the "=== Read EDC15 Flash ... ===" header already logged by the caller means by "the
        // command". Logged in a finally so a failed or Stopped read still reports how long it ran
        // before giving up, not just a successful one.
        val startNanos = System.nanoTime()
        try {
            val edc15Flash = Edc15FlashVM(_kwpCommon, Log)
            edc15Flash.KeyVariant = keyVariant
            val dumpFileName = filename ?: "EDC15_Flash.bin"
            val destination = ByteArrayOutputStream(0x80000)
            if (forceRecovery) {
                // 'recovery': straight to the KWP2000 boot stub (no KW1281, 0x85 only, 10400 baud)
                Log.WriteLine("Recovery mode (forced): KWP2000 wakeup, 10400 baud.")
                RunForcedRecovery {
                    edc15Flash.ReadFlashRecovery(
                        variant, destination,
                        onPercent = { percent -> Log.WriteLine("$percent%") },
                        isStopRequested = isStopRequested
                    )
                }
            } else {
                edc15Flash.Connect(variant, flashSpeed, isStopRequested)
                Log.WriteLine("Reading EDC15 flash to $dumpFileName...")
                edc15Flash.ReadFlash(
                    destination,
                    onPercent = { percent -> Log.WriteLine("$percent%") },
                    isStopRequested = isStopRequested
                )
            }
            Log.WriteLine("Done!")

            val readBytes = destination.toByteArray()
            try {
                val checksumResult = Edc15Checksum.Verify(readBytes)
                if (checksumResult.Supported && !checksumResult.Valid) {
                    val message =
                        "The checksums stored in $dumpFileName don't match its contents " +
                            "(${checksumResult.RegionsMismatched} of ${checksumResult.RegionsChecked} " +
                            "region(s), ${checksumResult.Algorithm} algorithm). This can mean the read " +
                            "was corrupted or interrupted partway through -- consider reading again."
                    Log.WriteLine("\nWARNING: $message\n")
                    onChecksumWarning?.invoke(message)
                }
            } catch (ex: Exception) {
                // Checksum verification is a safety net on top of an already-successful read, not a
                // requirement for one -- a problem here (e.g. this app's checksum algorithm doesn't
                // recognize the file at all) must never make an otherwise-successful read look like a
                // failure to the caller.
                Log.WriteLine("(Checksum verification skipped: ${ex.message})\n")
            }
            return readBytes
        } finally {
            Log.WriteLine("Read time: ${FormatElapsed(Duration.ofNanos(System.nanoTime() - startNanos))}")
        }
    }

    /**
     * Erases and writes the full EDC15 external program flash from [image].
     * DESTRUCTIVE: an interrupted or incorrect write can brick the ECU -- see the safety notes on
     * [Edc15FlashVM] and [Edc15FlashVM.WriteFlash].
     *
     * @param image the 0x80000-byte flash image. Never modified (see the class doc: corrections go to a copy).
     * @param filename PORT: display-only label used in the log lines / prompts (C#: the input file name).
     * @param confirmChecksumCorrection Invoked BEFORE any connection to the ECU is opened, only if [Edc15Checksum]
     * recognizes the image's layout AND finds at least one region whose stored
     * checksum doesn't match its contents. Returning true corrects the checksums in memory (and
     * hands the corrected image to [onImageCorrected], where C# persisted it back to the file) before flashing;
     * returning false (or a null callback) flashes the image exactly as given. An image whose layout isn't
     * recognized at all is never touched and never prompted about.
     * @param forceFullWrite The user-facing "Force Full Write" toggle -- when true, disables
     * [Edc15FlashVM.WriteFlash]'s default skip-blank-chunk optimization (see that
     * method's own doc comment) so every single chunk is written regardless of content. Defaults
     * to false (skip enabled).
     * @param onImageCorrected PORT: replaces `File.WriteAllBytes(filename, image)` after a checksum correction;
     * receives the corrected 0x80000-byte image (a fresh array, owned by the callee).
     */
    fun LoadEdc15Flash(
        variant: Edc15FlashVM.Variant, image: ByteArray,
        confirmChecksumCorrection: ((String) -> Boolean)? = null,
        isStopRequested: (() -> Boolean)? = null, forceFullWrite: Boolean = false,
        flashSpeed: Edc15FlashVM.FlashSpeed = Edc15FlashVM.FlashSpeed.Medium,
        verify: Boolean = true,
        allowUnverifiedChecksum: Boolean = false,
        confirmWriteUnverified: (() -> Boolean)? = null,
        keyVariant: Edc15FlashVM.Variant? = null, forceRecovery: Boolean = false,
        filename: String = "EDC15 image",
        onImageCorrected: ((ByteArray) -> Unit)? = null
    ) {
        // See DumpEdc15Flash's identical stopwatch for why this covers the whole command (checksum
        // pre-check included -- it's local, negligible next to the ECU write itself) and
        // is logged in a finally, so a failed or Stopped write still reports how long it ran.
        val startNanos = System.nanoTime()
        try {
            // PORT: C# read the file into its own array; work on a private copy so the caller's array is untouched.
            val img = image.copyOf()

            // Validate the image BEFORE any ECU communication. Connect (below) uploads the RAM loader
            // and leaves it running, so every reason to reject a file has to be caught here, up front --
            // otherwise a bad file is only discovered after the loader is already on the ECU, leaving it
            // hanging (exactly the failure this guards against). (Boot-mode write guards the same way;
            // see LoadEdc15FlashBoot.)
            //
            // 1) Size: a real EDC15 external flash is EXACTLY 0x80000 (512 KB). Anything else isn't a
            //    full flash image -- and, just as importantly, can't be checksum-checked at all
            //    (Edc15Checksum requires this exact length and reports Supported=false otherwise), so a
            //    wrong-size file would sail straight past the checksum gate below. Reject it outright.
            val Edc15FlashSize = 0x80000
            if (img.size != Edc15FlashSize) {
                Log.WriteLine(
                    "ERROR: $filename is ${img.size} bytes; an EDC15 flash image must be exactly " +
                        "0x${Integer.toHexString(Edc15FlashSize).uppercase()} ($Edc15FlashSize) bytes -- this doesn't look like a full flash " +
                        "file. Nothing was sent to the ECU. Aborting."
                )
                throw UnableToProceedException()
            }

            // The deliberate opt-in for writing a file this app can't verify (an unrecognized checksum
            // layout) or can't correct without a prompt: either a pre-authorized flag (the CLI /
            // command-tab 'unverified' argument) or an in-the-moment confirmation (the GUI's "unverified
            // file -- continue?" dialog). Absent both, such a file is refused below.
            fun ProceedUnverified(): Boolean =
                allowUnverifiedChecksum || (confirmWriteUnverified?.invoke() ?: false)

            // 2) Checksums: writing a file whose stored checksums are wrong must be an explicit,
            //    acknowledged decision -- never something that scrolls past. Verify/VerifyAndCorrect
            //    operate on (and correct) the very same in-memory image that gets flashed below.
            val checksumResult: Edc15Checksum.Result
            try {
                checksumResult = Edc15Checksum.Verify(img)
            } catch (ex: Exception) {
                // A throw here is a bug in our own checksum code, not evidence the file is fine. Don't
                // write blind on the back of it -- refuse and say why (nothing has touched the ECU yet).
                Log.WriteLine(
                    "ERROR: EDC15 checksum verification threw (${ex.message}); refusing to write without a " +
                        "verified file. Nothing was sent to the ECU. Aborting."
                )
                throw UnableToProceedException()
            }

            if (checksumResult.Supported && !checksumResult.Valid) {
                val message =
                    "The checksums stored in $filename don't match its contents " +
                        "(${checksumResult.RegionsMismatched} of ${checksumResult.RegionsChecked} " +
                        "region(s), ${checksumResult.Algorithm} algorithm). Flashing this file as-is will " +
                        "write those same incorrect checksums to the ECU. Correct them first?"
                Log.WriteLine("\nWARNING: $message\n")

                if (confirmChecksumCorrection == null) {
                    // No interactive correct/continue prompt available (e.g. a headless/automation run).
                    // Only proceed if the caller explicitly opted in to writing an unverified file
                    // (the 'unverified' arg); otherwise we do NOT silently write a known-bad file.
                    if (ProceedUnverified()) {
                        Log.WriteLine(
                            "Writing the file with its original (invalid) checksums -- explicitly requested.\n"
                        )
                    } else {
                        Log.WriteLine(
                            "ERROR: this file's stored checksums are invalid and there's no confirmation " +
                                "prompt available to approve writing it as-is. Correct the checksums first, run " +
                                "it from the GUI where you can choose to correct or continue, or pass 'unverified' " +
                                "to write it anyway. Nothing was sent to the ECU. Aborting."
                        )
                        throw UnableToProceedException()
                    }
                } else if (confirmChecksumCorrection.invoke(message)) {
                    val corrected = Edc15Checksum.VerifyAndCorrect(img)
                    // PORT: C# `File.WriteAllBytes(filename, image)` -> hand the corrected image to the caller.
                    onImageCorrected?.invoke(img.copyOf())
                    Log.WriteLine("Corrected ${corrected.RegionsMismatched} checksum region(s) in $filename.\n")
                } else {
                    // The user saw the prompt and explicitly chose to write the file unchanged.
                    Log.WriteLine("Continuing with the file's original (uncorrected) checksums (confirmed).\n")
                }
            } else if (!checksumResult.Supported) {
                // Correct size, but the checksum layout isn't one this app recognizes -- so it can
                // neither verify nor correct it. We can't confirm the file is even a sane EDC15 image,
                // so by default we refuse rather than push an unverifiable file to the ECU. The only way
                // past this is the deliberate opt-in (ProceedUnverified) -- never silent.
                if (ProceedUnverified()) {
                    Log.WriteLine(
                        "NOTE: $filename's checksum layout isn't recognized, so it can't be verified -- " +
                            "writing it as-is at explicit request.\n"
                    )
                } else {
                    Log.WriteLine(
                        "ERROR: couldn't verify $filename -- its checksum layout isn't one this app " +
                            "recognizes, so it can't be checked or corrected and might not be a valid EDC15 " +
                            "flash image at all. Refusing to write an unverifiable file. Pass 'unverified' " +
                            "to write it anyway. Nothing was sent to the ECU. " +
                            "Aborting."
                    )
                    throw UnableToProceedException()
                }
            }

            val edc15Flash = Edc15FlashVM(_kwpCommon, Log)
            edc15Flash.KeyVariant = keyVariant
            val effectiveSpeed = flashSpeed

            if (forceRecovery) {
                // 'recovery': straight to the KWP2000 boot stub (no KW1281, 0x85 only, 10400 baud),
                // then the same per-sector write (only changed sectors), or whole-chip with 'full'.
                Log.WriteLine("Recovery mode (forced): KWP2000 wakeup, 10400 baud.")
                RunForcedRecovery {
                    if (forceFullWrite) {
                        edc15Flash.WriteFlashRecovery(
                            variant, img,
                            onStage = { stage -> Log.WriteLine(stage) },
                            onPercent = { percent -> Log.WriteLine("$percent%") },
                            isStopRequested = isStopRequested
                        )
                    } else {
                        edc15Flash.WriteFlashPerSectorRecovery(
                            img, verify,
                            onStage = { stage -> Log.WriteLine(stage) },
                            onPercent = { percent -> Log.WriteLine("$percent%") },
                            isStopRequested = isStopRequested
                        )
                    }
                }
            } else if (forceFullWrite) {
                // Force Full Write -> the proven whole-chip path: erase the entire chip, then write
                // every chunk (no skip). Uses the standard whole-chip loader, not the sector loader.
                edc15Flash.Connect(variant, effectiveSpeed, isStopRequested)
                Log.WriteLine("Writing full EDC15 flash from $filename (whole-chip erase + write)...")
                edc15Flash.WriteFlash(
                    img,
                    onStage = { stage -> Log.WriteLine(stage) },
                    onPercent = { percent -> Log.WriteLine("$percent%") },
                    isStopRequested = isStopRequested,
                    skipBlankChunks = false
                )
            } else {
                // Default -> per-sector: query each sector's CmdB2 checksum, erase+write only the
                // sectors that differ from the image, optionally re-verifying by checksum. Uploads the
                // sector-erase loader (with the checksum command) through the same recovery/speed-aware
                // Connect. Requires the assembled CmdB2 loader (docs/Loader-sector-erase.a66).
                Log.WriteLine("Writing EDC15 flash from $filename (per-sector: only changed sectors)...")
                edc15Flash.WriteFlashPerSectorChecksum(
                    img, effectiveSpeed, verify, false,
                    onStage = { stage -> Log.WriteLine(stage) },
                    onPercent = { percent -> Log.WriteLine("$percent%") },
                    isStopRequested = isStopRequested
                )
            }
            Log.WriteLine("Done!")
        } finally {
            Log.WriteLine("Write time: ${FormatElapsed(Duration.ofNanos(System.nanoTime() - startNanos))}")
        }
    }

    /**
     * Runs a forced-recovery read / write. A healthy ECU answers the 5-baud wakeup in KW1281
     * at 9600, which reads as sync byte $B5 at the 10400 baud a recovery session uses (bench
     * 2026-12-07): say so plainly instead of the generic "did not wake up" advice.
     */
    internal fun RunForcedRecovery(job: () -> Unit) {
        try {
            job()
        } catch (ex: Exception) {
            // PORT: C# `catch (Exception) when (_kwpCommon.LastSyncByte == 0xB5)` exception filter.
            if (_kwpCommon.LastSyncByte != 0xB5) {
                throw ex
            }
            Log.WriteLine(
                "ERROR: the ECU is not in recovery mode (it answers the normal KW1281 wakeup). " +
                    "Use a normal speed: recovery is detected automatically anyway."
            )
            throw UnableToProceedException()
        }
    }

    companion object {
        /**
         * Formats a duration for the elapsed-time line every flash read/write logs on exit (success,
         * failure, or Stop -- see each call site's try/finally). "Xm Ys" below an hour (the common
         * case for a read); adds "Xh " once a write is slow enough to cross that threshold, rather
         * than switching to a fixed h:mm:ss format that would print a misleading "0h" on every read.
         */
        internal fun FormatElapsed(elapsed: Duration): String {
            val totalSeconds = elapsed.seconds.toInt() // C# `(int)elapsed.TotalSeconds` truncates
            val hours = totalSeconds / 3600
            val minutes = totalSeconds % 3600 / 60
            val seconds = totalSeconds % 60
            return if (hours > 0) "${hours}h ${minutes}m ${seconds}s" else "${minutes}m ${seconds}s"
        }
    }
}
