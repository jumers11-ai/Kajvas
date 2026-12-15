package vagsuite.flash

/**
 * EDC15P/EDC15V/EDC15VM+ external-flash checksum verification and correction -- a Kotlin port of
 * the C# `Edc15Checksum`, itself a port of the "Bosch VAG TDI v4.1 / v4.1-2002" checksum algorithm
 * from the open-source VAGEDCSuite project (`EDC15P_checksum.cs` and `Tools.cs`, Copyright 2007-2012
 * MTX Electronics / www.mtx-electronics.com).
 *
 * **Scope:** only the 512KB (0x80000-byte) EDC15P/V/VM+ layout is supported -- the only size
 * `Edc15FlashVM` ever reads or writes. VAGEDCSuite's separate 1MB EDC15VM table and its
 * EDC16/EDC17/MSA/etc. checksum algorithms are intentionally not ported here.
 *
 * **The three algorithms, in the order they're tried (matching `Tools.CalculateEDC15PChecksum`
 * exactly):** "V4.1 rev.1" (11-region table, signature at 0x50008) is tried first if that signature
 * is present; otherwise "V4.1 rev.2" (7-region table, signature at 0x58008) is tried if THAT
 * signature is present; otherwise rev.1 is still tried first (the reference's own fallback default).
 * If whichever V4.1 attempt was tried comes back "wrong table" (many regions needed "fixing" at once
 * -- see [SearchV41]'s threshold check), the older, signature-less "2002-era" layout is tried as a
 * last resort (see [SearchV412002]) -- this last one has NOT been validated against real hardware
 * by the original app (the user's own file matched V4.1 rev.2), so treat a result reporting
 * [Algorithm.V412002] with extra caution.
 *
 * **Safety:** [Verify] never modifies its input. [VerifyAndCorrect] only writes corrected checksum
 * bytes into the caller's own in-memory buffer -- it never touches a file itself, and the caller
 * decides whether/when to persist that buffer. If the file's size or checksum layout isn't
 * recognized at all -- wrong size, or neither the V4.1 nor the 2002-era algorithm's expected
 * structure matches -- both methods report [Result.Supported] = false and change nothing: silence,
 * not a guess, when this code doesn't actually know how to check the file.
 */
object Edc15Checksum {
    private const val ExpectedLength = 0x80000

    /** Which checksum algorithm/region layout a file matched. */
    enum class Algorithm {
        /** "V4.1 rev.1" -- signature at 0x50008, 11-region table. */
        V41Rev1,

        /** "V4.1 rev.2" -- signature at 0x58008, 7-region table. The only variant validated against
         * real hardware in the original app so far -- see the type doc comment. */
        V41Rev2,

        /** Older "2002-era" layout -- no fixed signature; found by scanning every 0x10000 bytes for a
         * repeating "V4.1" marker. NOT validated against real hardware. */
        V412002,
    }

    /** Result of a [Verify] or [VerifyAndCorrect] call. */
    data class Result(
        /** False if this file's size or checksum layout wasn't recognized at all --
         * [Algorithm], [RegionsChecked] and [RegionsMismatched] are meaningless when this is false,
         * and the buffer passed in was never touched. */
        val Supported: Boolean = false,
        val Algorithm: Edc15Checksum.Algorithm = Edc15Checksum.Algorithm.V41Rev1,
        val RegionsChecked: Int = 0,
        /** How many regions' stored checksum did not match a freshly-computed one (before any
         * correction). 0 means every region already matched. */
        val RegionsMismatched: Int = 0,
    ) {
        /** True only when the layout was recognized AND every region's stored checksum matched the
         * freshly-computed one. */
        val Valid: Boolean get() = Supported && RegionsMismatched == 0
    }

    // "58000 was not there" in the upstream comment refers to the rev.1 table's own gap --
    // transcribed verbatim from EDC15P_checksum.tdi41_checksum_search.
    private val Rev1Regions = intArrayOf(
        0x10000, 0x14000, 0x4C000, 0x50000, 0x50B80, 0x5C000,
        0x60000, 0x60B80, 0x6C000, 0x70000, 0x70B80, 0x7C000,
    )

    // From EDC15P_checksum.tdi41v2_checksum_search.
    private val Rev2Regions = intArrayOf(
        0x10000, 0x14000, 0x58000, 0x58B80, 0x64000, 0x70000, 0x70B80, 0x7C000,
    )

    /** Checks [image]'s stored checksums against freshly-computed ones. Never modifies [image]. */
    fun Verify(image: ByteArray?): Result = Run(image, correctInPlace = false)

    /** Same check as [Verify], but if the layout is recognized and any region's stored checksum is
     * wrong, overwrites those 4 bytes in [image] with the freshly-computed correct value. Does
     * nothing to a file whose layout isn't recognized ([Result.Supported] = false) -- never a
     * partial or guessed correction. */
    fun VerifyAndCorrect(image: ByteArray?): Result = Run(image, correctInPlace = true)

    private fun Run(image: ByteArray?, correctInPlace: Boolean): Result {
        if (image == null || image.size != ExpectedLength) {
            return Result(Supported = false)
        }

        // Signature check order matches VAGEDCSuite's Tools.CalculateEDC15PChecksum exactly:
        // 0x50008 (rev.1) is checked first; only if that signature is ABSENT is 0x58008
        // (rev.2) checked; if NEITHER is present, the reference still defaults to trying the
        // rev.1 table first, same as here.
        val startAlgorithm =
            if (!HasV41Signature(image, 0x50008) && HasV41Signature(image, 0x58008)) Algorithm.V41Rev2
            else Algorithm.V41Rev1

        val regions = if (startAlgorithm == Algorithm.V41Rev2) Rev2Regions else Rev1Regions
        val skipEmptyRegions = startAlgorithm == Algorithm.V41Rev2
        val typeErrorThreshold = if (startAlgorithm == Algorithm.V41Rev2) 4 else 6

        // SearchV41 "corrects" mismatches into whatever buffer it's given as it goes, even
        // while just detecting whether this is even the right table (matching the reference's
        // own behavior -- see its doc comment) -- so detection always happens on a scratch
        // copy first, and the caller's real buffer is only touched once, at the very end, with
        // the buffer from whichever algorithm actually recognized the file.
        val attempt = CloneOf(image)
        val (outcome, checkedCount, mismatchCount) =
            SearchV41(attempt, regions, skipEmptyRegions, typeErrorThreshold)

        if (outcome != SearchOutcome.TypeError) {
            if (correctInPlace) {
                System.arraycopy(attempt, 0, image, 0, image.size)
            }

            return Result(
                Supported = true,
                Algorithm = startAlgorithm,
                RegionsChecked = checkedCount,
                RegionsMismatched = mismatchCount,
            )
        }

        // Wrong table -- discard that speculative attempt and try the older 2002-era layout
        // fresh from the original bytes (mirrors Tools.cs re-reading the file from disk before
        // this fallback: the V4.1 attempt's buffer is not a trustworthy starting point once
        // it's known to be the wrong algorithm).
        val attempt2002 = CloneOf(image)
        val (outcome2002, checkedCount2002, mismatchCount2002) = SearchV412002(attempt2002)

        if (outcome2002 != SearchOutcome.TypeError) {
            if (correctInPlace) {
                System.arraycopy(attempt2002, 0, image, 0, image.size)
            }

            return Result(
                Supported = true,
                Algorithm = Algorithm.V412002,
                RegionsChecked = checkedCount2002,
                RegionsMismatched = mismatchCount2002,
            )
        }

        // Neither algorithm recognized this file's checksum layout -- don't claim to know
        // whether it's valid, and never touch the caller's buffer.
        return Result(Supported = false)
    }

    private fun CloneOf(source: ByteArray): ByteArray = source.copyOf()

    private fun HasV41Signature(image: ByteArray, offset: Int): Boolean =
        u8(image, offset) == 'V'.code && u8(image, offset + 1) == '4'.code &&
            u8(image, offset + 2) == '.'.code && u8(image, offset + 3) == '1'.code

    private enum class SearchOutcome { Ok, Fail, TypeError }

    private data class SearchResult(val outcome: SearchOutcome, val regionsChecked: Int, val regionsMismatched: Int)

    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF

    /** Little-endian 16-bit word at [i]: C# `((ushort)buf[i+1] << 8) + buf[i]`. */
    private fun w16(b: ByteArray, i: Int): Int = (u8(b, i + 1) shl 8) + u8(b, i)

    /**
     * Port of EDC15P_checksum.tdi41_checksum_search / tdi41v2_checksum_search (VAGEDCSuite) -- the
     * two differ only in region table, whether empty (all-0xC3) regions are skipped, and the
     * mismatch-count threshold used to decide "this is the wrong table" -- unified here into one
     * method parameterized on those three things. Always mutates [buffer] in place for any mismatch
     * found (matching the reference, which "corrects" speculatively even while still determining
     * whether the table is even right -- see [Run]'s comment on why callers always pass a scratch
     * copy in).
     */
    private fun SearchV41(
        buffer: ByteArray, regions: IntArray, skipEmptyRegions: Boolean, typeErrorThreshold: Int,
    ): SearchResult {
        var seedA = 0
        var seedB = 0
        var firstPass = true
        var checkedCount = 0
        var matchCount = 0
        var fixedCount = 0

        for (i in 0 until regions.size - 1) {
            val startAddr = regions[i]
            val endAddr = regions[i + 1]
            checkedCount++

            if (!firstPass) {
                seedA = seedA or 0x8631
                seedB = seedB or 0xEFCD
            }

            if (skipEmptyRegions && IsAllFiller(buffer, startAddr, endAddr)) {
                firstPass = false
                continue
            }

            val storedValue: Long =
                (u8(buffer, endAddr - 1).toLong() shl 24) or (u8(buffer, endAddr - 2).toLong() shl 16) or
                    (u8(buffer, endAddr - 3).toLong() shl 8) or u8(buffer, endAddr - 4).toLong()

            val computed = Tdi41Calculate(buffer, startAddr, endAddr - 4, seedA, seedB)

            if (storedValue != computed && storedValue != 0xC3C3C3C3L) {
                buffer[endAddr - 4] = (computed and 0xFF).toByte()
                buffer[endAddr - 3] = ((computed shr 8) and 0xFF).toByte()
                buffer[endAddr - 2] = ((computed shr 16) and 0xFF).toByte()
                buffer[endAddr - 1] = ((computed shr 24) and 0xFF).toByte()
                fixedCount++
            } else if (storedValue == computed) {
                matchCount++
            }

            firstPass = false
        }

        val outcome = when {
            fixedCount == 0 -> SearchOutcome.Ok
            matchCount > 3 -> SearchOutcome.Fail
            fixedCount >= typeErrorThreshold -> SearchOutcome.TypeError
            else -> SearchOutcome.Fail
        }

        return SearchResult(outcome, checkedCount, fixedCount)
    }

    private fun IsAllFiller(buffer: ByteArray, start: Int, end: Int): Boolean {
        var i = start
        while (i < end - 4) {
            if (u8(buffer, i) != 0xC3) return false
            i++
        }
        return true
    }

    /**
     * Port of EDC15P_checksum.tdi41_checksum_calculate (VAGEDCSuite) -- the core rolling-seed
     * checksum used by both the rev.1 and rev.2 region tables. [seedA]/[seedB] are 16-bit values
     * (C# ushort) held in Ints and masked after every operation; returns the C# uint as a Long.
     */
    private fun Tdi41Calculate(buffer: ByteArray, startAddrIn: Int, endAddr: Int, seedAIn: Int, seedBIn: Int): Long {
        var startAddr = startAddrIn
        var seedA = seedAIn and 0xFFFF
        var seedB = seedBIn and 0xFFFF
        do {
            var carry = 0
            seedA = seedA xor w16(buffer, startAddr)
            startAddr += 2

            if ((seedB and 0xF) > 0) {
                val shifted = (seedA ushr (16 - (seedB and 0xF))) and 0xFFFF
                seedA = (seedA shl (seedB and 0xF)) and 0xFFFF
                seedA = seedA or shifted
                carry = seedA and 1
            }

            seedB = (seedB - w16(buffer, startAddr)) and 0xFFFF
            seedB = (seedB - carry) and 0xFFFF
            startAddr += 2
            seedB = seedB xor seedA

            if (startAddr == endAddr) break

            seedA = (seedA - w16(buffer, startAddr)) and 0xFFFF
            startAddr += 2
            seedA = (seedA + 0xDAAC) and 0xFFFF
            seedB = seedB xor w16(buffer, startAddr)
            startAddr += 2

            if ((seedA and 0xF) > 0) {
                val shifted = (seedB shl (16 - (seedA and 0xF))) and 0xFFFF
                seedB = seedB ushr (seedA and 0xF)
                seedB = seedB or shifted
            }
        } while (startAddr != endAddr)

        seedA = (seedA - 0x8631) and 0xFFFF
        seedA = (seedA + 0xDAAC) and 0xFFFF
        seedB = seedB xor 0xDF9B

        return ((seedB.toLong() shl 16) + seedA.toLong()) and 0xFFFFFFFFL
    }

    /**
     * Port of EDC15P_checksum.tdi41_2002_checksum_search (VAGEDCSuite) -- the older, signature-less
     * layout. Two fixed checksums (at 0xFFFC and 0x13FFC) plus a scan every 0x10000 bytes for a
     * repeating "V4.1" marker (the literal bytes 0x56 0x34 0x2E 0x31), each occurrence gating 3 more
     * region checksums. NOT validated against real hardware -- see the type doc comment.
     */
    private fun SearchV412002(buffer: ByteArray): SearchResult {
        val fileSize = buffer.size
        var checkedCount = 2
        val counts = FixCounters()

        val seed1 = Tdi41_2002Calculate(buffer, 0x14000, 0x4BFFE, 0x8631, 0xEFCD, 0, 0, firstPass = true)
        val seed1Msb = ((seed1 shr 16) and 0xFFFF).toInt()
        val seed1Lsb = (seed1 and 0xFFFF).toInt()

        val seed2 = Tdi41_2002Calculate(buffer, 0, 0x7FFE, 0, 0, 0, 0, firstPass = true)
        val seed2Msb = ((seed2 shr 16) and 0xFFFF).toInt()
        val seed2Lsb = (seed2 and 0xFFFF).toInt()

        CheckAndFix(
            buffer, 0xFFFC,
            Tdi41_2002Calculate(buffer, 0x8000, 0xFFFB, seed2Lsb, seed2Msb, 0x4531, 0x3550, false),
            counts)

        CheckAndFix(
            buffer, 0x13FFC,
            Tdi41_2002Calculate(buffer, 0x10000, 0x13FFB, 0, 0, 0x8631, 0xEFCD, false),
            counts)

        var storeAddr = 0x4FFFB
        while (storeAddr + 5 < fileSize) {
            if (u8(buffer, storeAddr + 13) == 0x56 && u8(buffer, storeAddr + 14) == 0x34 &&
                u8(buffer, storeAddr + 15) == 0x2E && u8(buffer, storeAddr + 16) == 0x31
            ) {
                var chkStart = storeAddr - 0x3FFB
                var chkEnd = storeAddr
                CheckAndFix(
                    buffer, storeAddr + 1,
                    Tdi41_2002Calculate(buffer, chkStart, chkEnd, seed1Lsb, seed1Msb, seed1Lsb, seed1Msb, false),
                    counts)

                chkStart = storeAddr + 5
                chkEnd = storeAddr + 0xB80
                CheckAndFix(
                    buffer, storeAddr + 2945,
                    Tdi41_2002Calculate(buffer, chkStart, chkEnd, seed1Lsb, seed1Msb, seed1Lsb, seed1Msb, false),
                    counts)

                chkStart = storeAddr + 0xB85
                chkEnd = storeAddr + 0xC000
                CheckAndFix(
                    buffer, storeAddr + 49153,
                    Tdi41_2002Calculate(buffer, chkStart, chkEnd, seed1Lsb, seed1Msb, seed1Lsb, seed1Msb, false),
                    counts)

                checkedCount += 3
            }

            storeAddr += 0x10000
        }

        val outcome = when {
            counts.fixedCount == 0 -> SearchOutcome.Ok
            counts.matchCount > 3 -> SearchOutcome.Fail
            counts.fixedCount >= checkedCount - 1 -> SearchOutcome.TypeError
            else -> SearchOutcome.Fail
        }

        return SearchResult(outcome, checkedCount, counts.fixedCount)
    }

    /** Replaces the C# `ref int matchCount, ref int fixedCount` pair. */
    private class FixCounters { var matchCount = 0; var fixedCount = 0 }

    /** Reads the 4-byte little-endian checksum stored at [storeAddr], compares it against
     * [computed], and (matching every call site in tdi41_2002_checksum_search) overwrites it in
     * place if different. */
    private fun CheckAndFix(buffer: ByteArray, storeAddr: Int, computed: Long, counts: FixCounters) {
        val stored: Long =
            (u8(buffer, storeAddr + 3).toLong() shl 24) or (u8(buffer, storeAddr + 2).toLong() shl 16) or
                (u8(buffer, storeAddr + 1).toLong() shl 8) or u8(buffer, storeAddr).toLong()

        if (stored != computed) {
            buffer[storeAddr] = (computed and 0xFF).toByte()
            buffer[storeAddr + 1] = ((computed shr 8) and 0xFF).toByte()
            buffer[storeAddr + 2] = ((computed shr 16) and 0xFF).toByte()
            buffer[storeAddr + 3] = ((computed shr 24) and 0xFF).toByte()
            counts.fixedCount++
        } else {
            counts.matchCount++
        }
    }

    /** Port of EDC15P_checksum.tdi41_2002_checksum_calculate (VAGEDCSuite). Seeds are 16-bit (C#
     * ushort) values in Ints; returns the C# uint as a Long. */
    private fun Tdi41_2002Calculate(
        buffer: ByteArray, startAddr: Int, endAddr: Int,
        seedA: Int, seedB: Int, seedC: Int, seedD: Int, firstPass: Boolean,
    ): Long {
        var count = startAddr / 2
        val endCount = endAddr / 2
        var bufferAddr = startAddr
        val checksum: Long
        var var1 = 0
        var var2 = 0

        if (count != endCount) {
            var1 = seedA and 0xFFFF
            var2 = seedB and 0xFFFF

            if (startAddr == 0x8000) {
                var1 = var1 xor 0xD565
                var2 = (var2 + 0x308A) and 0xFFFF
            }

            do {
                var1 = var1 xor w16(buffer, bufferAddr)
                var shiftCount = var2 and 0xF
                count++
                bufferAddr += 2
                var carry = 0

                if ((var2 and 0xF) > 0) {
                    while (shiftCount > 0) {
                        carry = var1 ushr 15
                        var1 = ((var1 * 2) + carry) and 0xFFFF
                        shiftCount--
                    }
                }

                // C#: var2 -= (ushort)(carry + ((ushort)buffer[bufferAddr + 1] << 8) + buffer[bufferAddr]);
                var2 = (var2 - ((carry + w16(buffer, bufferAddr)) and 0xFFFF)) and 0xFFFF
                var2 = (var1 xor var2) and 0xFFFF

                bufferAddr += 2
                count++

                if (count > endCount) break

                val word = w16(buffer, bufferAddr)
                bufferAddr += 4
                var1 = (var1 + ((0xFFFF - word + 0xDAAD) and 0xFFFF)) and 0xFFFF
                var hi: Long = (u8(buffer, bufferAddr - 1).toLong() shl 8)
                var2 = var2 xor (((hi + u8(buffer, bufferAddr - 2)) and 0xFFFF).toInt())
                var rotateCount = var1 and 0xF
                count += 2

                if ((var1 and 0xF) > 0) {
                    while (rotateCount > 0) {
                        hi = (hi or 0xFFFF) and var2.toLong()
                        hi = (hi shl 15) and 0xFFFFFFFFL
                        var2 = (((var2 ushr 1).toLong() + hi) and 0xFFFF).toInt()
                        rotateCount--
                    }
                }
            } while (count <= endCount)
        }

        if (startAddr == 0) {
            var1 = (var1 - 0x79CF) and 0xFFFF
            var2 = (var2 - 0x1033) and 0xFFFF
        }

        if (!firstPass) {
            var var5 = seedD and 0xFFFF
            var1 = (var1 - (seedC and 0xFFFF)) and 0xFFFF
            val var6 = ((seedC or 0xFFFF) and 0xDAAD) and 0xFFFF
            var1 = (var1 + ((var6 - 1) and 0xFFFF)) and 0xFFFF
            var var7 = 0L

            var loopCount = (seedC and 0xF).toLong()
            while (loopCount > 0) {
                loopCount--
                var7 = (var7 or 0xFFFF) and var5.toLong()
                var7 = (var7 * 2) and 0xFFFFFFFFL
                // for-loop increment clause
                var5 = (((var5 ushr 15).toLong() + var7) and 0xFFFF).toInt()
            }

            checksum = (var1.toLong() + (((var5 xor var2).toLong() shl 16) and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        } else {
            checksum = (var1.toLong() + ((var2.toLong() shl 16) and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        }

        return checksum
    }
}
