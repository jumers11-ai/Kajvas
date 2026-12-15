package vagsuite.checksum

import vagsuite.model.ChecksumResult
import vagsuite.model.ChecksumResultDetails
import vagsuite.model.ChecksumType
import vagsuite.util.Tools
import vagsuite.util.asciiString
import vagsuite.util.u8
import java.security.MessageDigest

//---------------------------------------------------------------------------
//
// Bosch VAG TDI v4.1 - 2002 Checksum Algorithm Version 1.0
// Bosch VAG TDI v4.1 Checksum Algorithm Version 1.1
//
// Original C# (EDC15P_checksum.cs + the EDC15P branch of Tools.UpdateChecksum):
// Copyright 2007-2012 MTX Electronics, www.mtx-electronics.com
//
//---------------------------------------------------------------------------

/**
 * Public entry point for the EDC15P (512 KB, Bosch V4.1) checksums.
 * Port of `Tools.UpdateChecksum` / `Tools.CalculateEDC15PChecksum` (EDC15P branch only; EDC15VM / MSA are not ported).
 *
 * The C# worked on a file name: it read the file, patched the checksums in memory and wrote the file back
 * when the checksums were wrong and `verifyOnly` was false. Here the image is passed in as a byte array:
 * [verify] never modifies it, [correct] patches the checksums IN PLACE (the equivalent of the C# file write).
 */
object Edc15pChecksum {

    /** Checks the checksums of [image] without modifying it. */
    fun verify(image: ByteArray): ChecksumResultDetails = updateChecksum(image, true)

    /** Verifies and, when needed, fixes the checksums in [image] in place. */
    fun correct(image: ByteArray): ChecksumResultDetails = updateChecksum(image, false)

    // C#: Tools.UpdateChecksum(filename, verifyOnly) for the EDC15P / EDC15P6 file types
    private fun updateChecksum(image: ByteArray, verifyOnly: Boolean): ChecksumResultDetails {
        val result = calculateEdc15pChecksum(image, verifyOnly)
        if (result.CalculationOk) result.CalculationResult = ChecksumResult.ChecksumOK
        return result
    }

    // C#: Tools.CalculateEDC15PChecksum (the `out result` is the return value here; the ChecksumResult return is internal only)
    private fun calculateEdc15pChecksum(image: ByteArray, verifyOnly: Boolean): ChecksumResultDetails {
        // checksum for EDC15P is implemented
        val result = ChecksumResultDetails()

        result.CalculationResult = ChecksumResult.ChecksumFail // default = failed
        result.TypeResult = ChecksumType.VAG_EDC15P_V41

        if (image.size != 0x80000) return result

        // `allBytes` is the in-memory copy the checksum search patches; `image` plays the role of the file on disk
        var allBytes = image.copyOf()

        if (allBytes.u8(0x50008) == 'V'.code && allBytes.u8(0x50009) == '4'.code && allBytes.u8(0x5000A) == '.'.code && allBytes.u8(0x5000B) == '1'.code) {
            // checksum V4.1 rev.1
            result.TypeResult = ChecksumType.VAG_EDC15P_V41
        } else if (allBytes.u8(0x58008) == 'V'.code && allBytes.u8(0x58009) == '4'.code && allBytes.u8(0x5800A) == '.'.code && allBytes.u8(0x5800B) == '1'.code) {
            // checksum V4.1 rev.2
            result.TypeResult = ChecksumType.VAG_EDC15P_V41V2
        }

        val chks = EDC15P_checksum()
        val family = Edc15pChecksumFamilies.tryOf(allBytes)
        val res: ChecksumResult
        if (family != null && family.checksum2002) {
            // 038906019LA / KE / HQ families: V4.1 2002 type. V4.1 can report a mere "fail" on them (1 codeblock files,
            // e.g. KP SW 1037366912, PB SW 1037378317) and would then write wrong checksums.
            res = ChecksumResult.ChecksumTypeError
        } else if (result.TypeResult == ChecksumType.VAG_EDC15P_V41) {
            res = chks.tdi41ChecksumSearch(allBytes, allBytes.size, false)
        } else {
            res = chks.tdi41v2ChecksumSearch(allBytes, allBytes.size, false)
        }
        result.NumberChecksumsTotal = chks.ChecksumsFound
        result.NumberChecksumsFail = chks.ChecksumsIncorrect
        result.NumberChecksumsOk = chks.ChecksumsFound - chks.ChecksumsIncorrect
        if (res == ChecksumResult.ChecksumOK) {
            // Checksum V4.1 matched
            result.CalculationOk = true
        } else if (res == ChecksumResult.ChecksumFail) {
            // UpdateChecksum: Checksum failed
            if (!verifyOnly) {
                System.arraycopy(allBytes, 0, image, 0, allBytes.size) // C#: File.WriteAllBytes(filename, allBytes)
                result.CalculationOk = true
                // UpdateChecksum: Checksum fixed
            }
        } else if (res == ChecksumResult.ChecksumTypeError) {
            result.TypeResult = ChecksumType.VAG_EDC15P_V41_2002
            val chks2002 = EDC15P_checksum()
            allBytes = image.copyOf() // C#: File.ReadAllBytes(filename) - discards what the V4.1 search patched in memory

            val res2002 = chks2002.tdi412002ChecksumSearch(allBytes, allBytes.size, false)
            result.NumberChecksumsTotal = chks2002.ChecksumsFound
            result.NumberChecksumsFail = chks2002.ChecksumsIncorrect
            result.NumberChecksumsOk = chks2002.ChecksumsFound - chks2002.ChecksumsIncorrect

            if (res2002 == ChecksumResult.ChecksumOK) {
                // Checksum 2002 matched
                result.CalculationOk = true
            } else if (res2002 == ChecksumResult.ChecksumFail) {
                // UpdateChecksum: Checksum 2002 failed
                if (!verifyOnly) {
                    System.arraycopy(allBytes, 0, image, 0, allBytes.size) // C#: File.WriteAllBytes(filename, allBytes)
                    result.CalculationOk = true
                    // UpdateChecksum: Checksum fixed
                }
            } else if (res2002 == ChecksumResult.ChecksumTypeError) {
                // unknown checksum type
                result.CalculationOk = false
                result.CalculationResult = ChecksumResult.ChecksumTypeError
                result.TypeResult = ChecksumType.Unknown
            }
        }
        return result
    }
}

/**
 * Port of C# class `EDC15P_checksum`. The `*Search` functions PATCH the buffer they are given (like the C#); the public
 * entry point [Edc15pChecksum] decides whether the patched buffer is kept.
 */
class EDC15P_checksum {

    /** C#: DumpChecksumLocations (debug only in the C#; the console output is dropped, the found locations are returned). */
    fun dumpChecksumLocations(@Suppress("UNUSED_PARAMETER") info: String, allBytes: ByteArray): List<Int> {
        //0x7BFFA & 0x7BFFB
        val b1 = allBytes[0x7BFFA]
        val b2 = allBytes[0x7BFFB]
        val found = ArrayList<Int>()
        var checksumAddress = 0
        var more = true
        while (more) {
            more = false
            checksumAddress = Tools.findSequence(allBytes, checksumAddress, byteArrayOf(b1, b2), byteArrayOf(1, 1))
            if (checksumAddress > 0) {
                if ((checksumAddress and 0x000F) == 0x000A) {
                    found.add(checksumAddress + 2)
                }
                checksumAddress += 2
                more = true
            }
        }
        return found
    }

    private var chk_match = 0
    var ChecksumsMatch: Int
        get() = chk_match
        set(value) { chk_match = value and 0xFFFF }

    private var chk_found = 0
    var ChecksumsFound: Int
        get() = chk_found
        set(value) { chk_found = value and 0xFFFF }

    private var chk_fixed = 0
    var ChecksumsIncorrect: Int
        get() = chk_fixed
        set(value) { chk_fixed = value and 0xFFFF }

    /** Little-endian 32 bit value stored in the 4 bytes BEFORE [endAddr] (C#: file_buffer[end-1]<<24 + ... + file_buffer[end-4]). */
    private fun readU32le(b: ByteArray, at: Int): Long =
        (b.u8(at + 3).toLong() shl 24) + (b.u8(at + 2).toLong() shl 16) + (b.u8(at + 1).toLong() shl 8) + b.u8(at).toLong()

    private fun writeU32le(b: ByteArray, at: Int, v: Long) {
        b[at] = (v and 0xFF).toByte()
        b[at + 1] = ((v shr 8) and 0xFF).toByte()
        b[at + 2] = ((v shr 16) and 0xFF).toByte()
        b[at + 3] = ((v shr 24) and 0xFF).toByte()
    }

    // should consider empty banks as "were ok"
    // should check for 54000 and 68000 as well?
    // VW ARL file with different struct.
    fun tdi41ChecksumSearch(fileBuffer: ByteArray, fileSize: Int, debug: Boolean): ChecksumResult {
        var firstPass = true
        // 58000 was not there
        val chkArray = intArrayOf(0x10000, 0x14000, 0x4C000, 0x50000, 0x50B80, 0x5C000, 0x60000, 0x60B80, 0x6C000, 0x70000, 0x70B80, 0x7C000)
        var seedA = 0
        var seedB = 0

        chk_found = 0
        chk_fixed = 0
        chk_match = 0

        while (chk_found < chkArray.size - 1) {
            val chkStartAddr = chkArray[chk_found]
            val chkEndAddr = chkArray[chk_found + 1]
            if (!firstPass) {
                seedA = seedA or 0x8631
                seedB = seedB or 0xEFCD
            }

            val chkOldValue = readU32le(fileBuffer, chkEndAddr - 4)

            val chkValue = tdi41ChecksumCalculate(fileBuffer, chkStartAddr, chkEndAddr - 4, seedA, seedB)

            if (chkOldValue != chkValue && chkOldValue != 0xC3C3C3C3L) {
                writeU32le(fileBuffer, chkEndAddr - 4, chkValue)
                chk_fixed++
            }
            if (chkOldValue == chkValue) {
                chk_match++
            }
            firstPass = false
            chk_found++
        }

        if (chk_fixed == 0) return ChecksumResult.ChecksumOK
        else if (chk_match > 3) return ChecksumResult.ChecksumFail
        else if (chk_fixed >= 6) return ChecksumResult.ChecksumTypeError
        return ChecksumResult.ChecksumFail
    }

    fun tdi41v2ChecksumSearch(fileBuffer: ByteArray, fileSize: Int, debug: Boolean): ChecksumResult {
        var firstPass = true
        val chkArray = intArrayOf(0x10000, 0x14000, 0x58000, 0x58B80, 0x64000, 0x70000, 0x70B80, 0x7C000)
        var seedA = 0
        var seedB = 0

        chk_found = 0
        chk_fixed = 0
        chk_match = 0

        while (chk_found < chkArray.size - 1) {
            val chkStartAddr = chkArray[chk_found]
            val chkEndAddr = chkArray[chk_found + 1]
            // if array is empty, don't check

            if (!firstPass) {
                seedA = seedA or 0x8631
                seedB = seedB or 0xEFCD
            }

            if (checkEmpty(fileBuffer, chkStartAddr, chkEndAddr)) {
                chk_found++ // C#: `continue` inside a for loop still runs the for-iterator
                continue
            }

            val chkOldValue = readU32le(fileBuffer, chkEndAddr - 4)

            val chkValue = tdi41ChecksumCalculate(fileBuffer, chkStartAddr, chkEndAddr - 4, seedA, seedB)

            if (chkOldValue != chkValue && chkOldValue != 0xC3C3C3C3L) {
                writeU32le(fileBuffer, chkEndAddr - 4, chkValue)
                chk_fixed++
            } else if (chkValue == chkOldValue) {
                chk_match++
            }
            firstPass = false
            chk_found++
        }

        if (chk_fixed == 0) return ChecksumResult.ChecksumOK
        else if (chk_match > 3) return ChecksumResult.ChecksumFail
        else if (chk_fixed >= 4) return ChecksumResult.ChecksumTypeError
        return ChecksumResult.ChecksumFail
    }

    private fun checkEmpty(fileBuffer: ByteArray, chkStartAddr: Int, chkEndAddr: Int): Boolean {
        var i = chkStartAddr
        while (i < chkEndAddr - 4) {
            if (fileBuffer.u8(i) != 0xC3) return false
            i++
        }
        return true
    }

    /** Little-endian 16 bit word at [p]: C# `((UInt16)b[p + 1] << 8) + (UInt16)b[p]`. */
    private fun word(b: ByteArray, p: Int): Int = (b.u8(p + 1) shl 8) + b.u8(p)

    /** C#: tdi41_checksum_calculate. All seed/var variables are UInt16 in the C#: masked to 16 bits after every operation. */
    internal fun tdi41ChecksumCalculate(fileBuffer: ByteArray, chkStartAddrIn: Int, chkEndAddr: Int, seedAIn: Int, seedBIn: Int): Long {
        var chkStartAddr = chkStartAddrIn
        var seedA = seedAIn and 0xFFFF
        var seedB = seedBIn and 0xFFFF
        var var1: Int
        var var2: Int

        do {
            var2 = 0
            seedA = seedA xor word(fileBuffer, chkStartAddr)
            chkStartAddr += 2

            if ((seedB and 0xF) > 0) {
                var1 = seedA ushr (16 - (seedB and 0xF))
                seedA = (seedA shl (seedB and 0xF)) and 0xFFFF
                seedA = seedA or var1

                var2 = seedA and 1
            }

            seedB = (seedB - word(fileBuffer, chkStartAddr)) and 0xFFFF
            seedB = (seedB - var2) and 0xFFFF
            chkStartAddr += 2
            seedB = seedB xor seedA

            if (chkStartAddr == chkEndAddr)
                break

            seedA = (seedA - word(fileBuffer, chkStartAddr)) and 0xFFFF
            chkStartAddr += 2
            seedA = (seedA + 0xDAAC) and 0xFFFF
            seedB = seedB xor word(fileBuffer, chkStartAddr)
            chkStartAddr += 2

            if ((seedA and 0xF) > 0) {
                var1 = (seedB shl (16 - (seedA and 0xF))) and 0xFFFF
                seedB = seedB ushr (seedA and 0xF)
                seedB = seedB or var1
            }
        } while (chkStartAddr != chkEndAddr)

        seedA = (seedA - 0x8631) and 0xFFFF
        seedA = (seedA + 0xDAAC) and 0xFFFF
        seedB = seedB xor 0xDF9B

        return ((seedB.toLong() shl 16) + seedA) and 0xFFFFFFFFL
    }

    fun tdi412002ChecksumSearch(fileBuffer: ByteArray, fileSize: Int, debug: Boolean): ChecksumResult {
        chk_found = 2
        chk_fixed = 0
        chk_match = 0

        // Find seed 1
        val seed1 = tdi412002ChecksumCalculate(fileBuffer, 0x14000, 0x4bffe, 0x8631, 0xefcd, 0, 0, true)
        val seed1Msb = ((seed1 shr 16) and 0xFFFF).toInt()
        val seed1Lsb = (seed1 and 0xFFFF).toInt()

        // Find seed 2
        val seed2 = tdi412002ChecksumCalculate(fileBuffer, 0, 0x7ffe, 0, 0, 0, 0, true)
        val seed2Msb = ((seed2 shr 16) and 0xFFFF).toInt()
        val seed2Lsb = (seed2 and 0xFFFF).toInt()

        // checksum 1
        var chkOldValue = readU32le(fileBuffer, 0xfffc)

        var chkValue = tdi412002ChecksumCalculate(fileBuffer, 0x8000, 0xfffb, seed2Lsb, seed2Msb, 0x4531, 0x3550, false)

        if (chkOldValue != chkValue) {
            writeU32le(fileBuffer, 0xfffc, chkValue)
            chk_fixed++
        } else chk_match++

        // Checksum 2
        chkOldValue = readU32le(fileBuffer, 0x13ffc)

        chkValue = tdi412002ChecksumCalculate(fileBuffer, 0x10000, 0x13ffb, 0, 0, 0x8631, 0xefcd, false)

        if (chkOldValue != chkValue) {
            writeU32le(fileBuffer, 0x13ffc, chkValue)
            chk_fixed++
        } else chk_match++

        // Checksum blocks loop
        var chkStoreAddr = 0x4fffb
        do {
            if (fileBuffer.u8(chkStoreAddr + 13) == 0x56 &&
                fileBuffer.u8(chkStoreAddr + 14) == 0x34 &&
                fileBuffer.u8(chkStoreAddr + 15) == 0x2e &&
                fileBuffer.u8(chkStoreAddr + 16) == 0x31) {
                // Checksum
                var chkStartAddr = chkStoreAddr - 0x3ffb
                var chkEndAddr = chkStoreAddr

                chkOldValue = readU32le(fileBuffer, chkStoreAddr + 1)

                chkValue = tdi412002ChecksumCalculate(fileBuffer, chkStartAddr, chkEndAddr, seed1Lsb, seed1Msb, seed1Lsb, seed1Msb, false)

                if (chkOldValue != chkValue) {
                    writeU32le(fileBuffer, chkStoreAddr + 1, chkValue)
                    chk_fixed++
                } else chk_match++

                // Checksum
                chkStartAddr = chkStoreAddr + 5
                chkEndAddr = chkStoreAddr + 0xb80

                chkOldValue = readU32le(fileBuffer, chkStoreAddr + 2945)

                chkValue = tdi412002ChecksumCalculate(fileBuffer, chkStartAddr, chkEndAddr, seed1Lsb, seed1Msb, seed1Lsb, seed1Msb, false)

                if (chkOldValue != chkValue) {
                    writeU32le(fileBuffer, chkStoreAddr + 2945, chkValue)
                    chk_fixed++
                } else chk_match++

                // Checksum
                chkStartAddr = chkStoreAddr + 0xb85
                chkEndAddr = chkStoreAddr + 0xc000

                chkOldValue = readU32le(fileBuffer, chkStoreAddr + 49153)

                chkValue = tdi412002ChecksumCalculate(fileBuffer, chkStartAddr, chkEndAddr, seed1Lsb, seed1Msb, seed1Lsb, seed1Msb, false)

                if (chkOldValue != chkValue) {
                    writeU32le(fileBuffer, chkStoreAddr + 49153, chkValue)
                    chk_fixed++
                } else chk_match++

                chk_found += 3
            }

            chkStoreAddr += 0x10000
        } while (chkStoreAddr + 5 < fileSize)

        if (chk_fixed == 0) return ChecksumResult.ChecksumOK
        else if (chk_match > 3) return ChecksumResult.ChecksumFail
        else if (chk_fixed >= chk_found - 1) return ChecksumResult.ChecksumTypeError
        return ChecksumResult.ChecksumFail
    }

    /**
     * C#: tdi41_2002_checksum_calculate. UInt16 variables (var_1..var_5, seeds) are kept in Int masked to 16 bits;
     * UInt32 variables (count, buffer_addr, var_6, var_7) stay in Int (their values never exceed 2^31 here).
     */
    internal fun tdi412002ChecksumCalculate(fileBuffer: ByteArray, chkStartAddr: Int, chkEndAddr: Int,
                                            seedA: Int, seedB: Int, seedC: Int, seedD: Int, firstPass: Boolean): Long {
        var count = chkStartAddr / 2
        val endCount = chkEndAddr / 2
        var bufferAddr = chkStartAddr
        val checksum: Long
        var var6: Int
        var var7 = 0

        var var1 = 0
        var var2 = 0
        var var3: Int
        var var4: Int
        var var5: Int

        if (count != endCount) {
            var1 = seedA and 0xFFFF
            var2 = seedB and 0xFFFF

            if (chkStartAddr == 0x8000) {
                var1 = var1 xor 0xD565
                var2 = (var2 + 0x308a) and 0xFFFF
            }

            do {
                var1 = var1 xor word(fileBuffer, bufferAddr)
                var3 = var2 and 0xf
                ++count
                bufferAddr += 2
                var4 = 0

                if ((var2 and 0xf) > 0) {
                    do {
                        var4 = var1 ushr 15
                        var1 = ((var1 * 2) + var4) and 0xFFFF

                        --var3
                    } while (var3 > 0)
                }

                var2 = (var2 - ((var4 + word(fileBuffer, bufferAddr)) and 0xFFFF)) and 0xFFFF
                var2 = (var1 xor var2) and 0xFFFF

                bufferAddr += 2
                ++count

                if (count > endCount)
                    break

                var5 = word(fileBuffer, bufferAddr) and 0xFFFF
                bufferAddr += 4
                var1 = (var1 + ((0xffff - var5 + 0xdaad) and 0xFFFF)) and 0xFFFF
                var6 = fileBuffer.u8(bufferAddr - 1) shl 8
                var2 = var2 xor (((var6 and 0xFFFF) + fileBuffer.u8(bufferAddr - 2)) and 0xFFFF)
                var4 = var1 and 0xf
                count += 2

                if ((var1 and 0xf) > 0) {
                    do {
                        var6 = (var6 or 0xffff) and var2
                        var6 = var6 shl 15
                        var2 = ((var2 ushr 1) + var6) and 0xFFFF

                        --var4
                    } while (var4 > 0)
                }
            } while (count <= endCount)
        }

        if (chkStartAddr == 0) {
            var1 = (var1 - 0x79cf) and 0xFFFF
            var2 = (var2 - 0x1033) and 0xFFFF
        }

        if (!firstPass) {
            var5 = seedD and 0xFFFF
            var1 = (var1 - (seedC and 0xFFFF)) and 0xFFFF
            var6 = ((seedC and 0xFFFF) or 0xffff) and 0xdaad
            var1 = (var1 + ((var6 - 1) and 0xFFFF)) and 0xFFFF
            var7 = var7 and 0xffff

            count = seedC and 0xf
            while (count > 0) {
                --count
                var7 = (var7 or 0xffff) and var5
                var7 *= 2
                var5 = ((var5 ushr 15) + var7) and 0xFFFF
            }

            checksum = (var1.toLong() + (((var5 xor var2).toLong()) shl 16)) and 0xFFFFFFFFL
        } else {
            checksum = (var1.toLong() + (var2.toLong() shl 16)) and 0xFFFFFFFFL
        }

        return checksum
    }
}

/**
 * Minimal port of the part of C# `Edc15pFamily` that the checksum code needs: `Edc15pFamily.TryOf(file)` and the
 * `Checksum2002` flag. A platform is recognised by the SW number at 0x10046 AND the MD5 of its KW1281 driver code.
 * (Only the SW numbers are kept, the part numbers of the C# table are not needed here.)
 */
internal object Edc15pChecksumFamilies {
    private const val SW_OFFSET = 0x10046

    internal class Platform(val name: String, val sw: Set<String>, val driverRanges: Array<IntArray>,
                            val driverFingerprint: String, val checksum2002: Boolean)

    private val EP_SW = setOf(
        "1037351908", "1037362173", "1037362174", "1037362175", "1037362470", "1037362471",
        "1037362484", "1037362614", "1037362631", "1037362632", "1037362633", "1037362684",
        "1037362701", "1037362702", "1037362704", "1037362705", "1037362706", "1037362707",
        "1037362796", "1037362845", "1037362894", "1037363142", "1037363166", "1037363170",
        "1037363171", "1037363212", "1037363213", "1037363228", "1037363230", "1037363556",
        "1037363696", "1037363698", "1037363709", "1037363740", "1037363955", "1037366047",
        "1037366049", "1037366202", "1037366203", "1037366272", "1037366273", "1037366661",
        "1037366929", "1037366946", "1037367003")
    private val LA_SW = setOf(
        "1037367361", "1037368175", "1037368177", "1037368178", "1037368183", "1037368194",
        "1037368406", "1037368577", "1037368578", "1037368726", "1037368941", "1037369570",
        "1037369953", "1037369971", "1037370445", "1037370651", "1037371258", "1037371260",
        "1037371263", "1037371274", "1037371530", "1037372304", "1037375021", "1037375541",
        "1037375965", "1037375968", "1037376317", "1037377186", "1037377261", "1037377262",
        "1037378317", "1037378813", "1037378832", "1037378836", "1037378959", "1037386363")
    private val KE_SW = setOf(
        "1037366292", "1037366297", "1037366299", "1037366587", "1037366689", "1037366912",
        "1037369546")
    private val HQ_SW = setOf(
        "1037351915", "1037351990", "1037362602", "1037363220", "1037363252", "1037363697",
        "1037366017")

    private val platforms = listOf(
        Platform("038906019EP", EP_SW,
            arrayOf(intArrayOf(0x29680, 0x296A2), intArrayOf(0x296A6, 0x29700), intArrayOf(0x312C0, 0x3141E), intArrayOf(0x31422, 0x314A0)),
            "d63cc2778622fffc108cddd457084f84", false),
        Platform("038906019LA", LA_SW,
            arrayOf(intArrayOf(0x2A7F0, 0x2A812), intArrayOf(0x2A816, 0x2A870), intArrayOf(0x31AC4, 0x31C22), intArrayOf(0x31C26, 0x31CA4)),
            "b53a57a828750e6baae4dbe11a5db01f", true),
        Platform("038906019KE", KE_SW,
            arrayOf(intArrayOf(0x2A11C, 0x2A13E), intArrayOf(0x2A142, 0x2A19C), intArrayOf(0x312C0, 0x3141E), intArrayOf(0x31422, 0x314A0)),
            "e34f88b065112758d06fa4e931fb4287", true),
        Platform("038906019HQ", HQ_SW,
            arrayOf(intArrayOf(0x296BE, 0x296E0), intArrayOf(0x296E4, 0x2973E), intArrayOf(0x312C0, 0x3141E), intArrayOf(0x31422, 0x314A0)),
            "181c163df47d80424f7fe9ee5c0b549f", true))

    private fun fingerprint(file: ByteArray, ranges: Array<IntArray>): String {
        val md = MessageDigest.getInstance("MD5")
        for (r in ranges) md.update(file, r[0], r[1] - r[0])
        val sb = StringBuilder()
        for (b in md.digest()) sb.append(String.format(java.util.Locale.ROOT, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    /** C#: Edc15pFamily.TryOf (Of() with the ArgumentException turned into null). */
    fun tryOf(file: ByteArray): Platform? {
        if (file.size != 0x80000) return null
        val sw = asciiString(file, SW_OFFSET, 10)
        for (p in platforms) {
            if (!p.sw.contains(sw)) continue
            if (fingerprint(file, p.driverRanges) != p.driverFingerprint) return null // C#: ArgumentException -> TryOf null
            return p
        }
        return null
    }
}
