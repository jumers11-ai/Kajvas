package vagsuite.util

/**
 * Port of Tools.ExtractBoschPartnumber and the string helpers it uses (Tools.cs lines 46-237):
 * StripNonAscii, FindDigits, FindAscii (+ the private StripNonAsciiCapital / StripNonDigit).
 */
object BoschNumbers {

    /**
     * PORT: C# set the global Tools.Instance.m_carMake as a side effect for EDC17 images
     * ("Audi", "BMW" or "Unknown"). The Android core has no such global, so it is kept here.
     */
    @Volatile
    var lastCarMake: String = "Unknown"

    /**
     * C#: Encoding.ASCII.GetString(bytes, index, count) -- throws like .NET when the range is invalid
     * (the callers rely on the surrounding try/catch), bytes above 127 become '?'.
     */
    internal fun asciiStrict(b: ByteArray, index: Int, count: Int): String {
        if (index < 0 || count < 0 || index.toLong() + count > b.size) {
            throw IndexOutOfBoundsException("GetString index=$index count=$count size=${b.size}")
        }
        return asciiString(b, index, count)
    }

    /** C# string.Trim(): strips whitespace as char.IsWhiteSpace does (for the ASCII range: 0x09-0x0D and 0x20). */
    internal fun csTrim(s: String): String {
        fun ws(c: Char): Boolean = (c.code in 0x09..0x0D) || c.code == 0x20 || c.code == 0x85 || c.code == 0xA0 ||
            (c.code > 0xFF && Character.isSpaceChar(c))
        var st = 0
        var en = s.length
        while (st < en && ws(s[st])) st++
        while (en > st && ws(s[en - 1])) en--
        return s.substring(st, en)
    }

    /** C#: Tools.ExtractBoschPartnumber. */
    fun extractBoschPartnumber(allBytes: ByteArray): String {
        var retval = ""
        try {
            var partnumberAddress = Tools.findSequence(
                allBytes, 0, bytesOf(0x45, 0x44, 0x43, 0x20, 0x20), bytesOf(1, 1, 1, 1, 1)
            )
            if (partnumberAddress > 0) {
                // for EDC
                retval = csTrim(asciiStrict(allBytes, partnumberAddress + 23, 10))
                if (stripNonAscii(retval).length < 10) {
                    // try again, read from "EDC" id - 0x100 to EDC id + 100 and find 10 digit sequence
                    retval = findDigits(allBytes, partnumberAddress - 0x100, partnumberAddress + 0x100, 10)
                }
                if (retval == "") {
                    // try EDC16, other partnumber struct
                    retval = findAscii(allBytes, partnumberAddress - 0x100, partnumberAddress + 0x100, 11)
                    if (retval.startsWith("ECM")) {
                        retval = findAscii(allBytes, partnumberAddress - 0x100, partnumberAddress + 0x100, 19)
                    }
                }
            } else {
                partnumberAddress = Tools.findSequence(allBytes, 0, bytesOf(0x30, 0x32, 0x38, 0x31), bytesOf(1, 1, 1, 1))
                if (partnumberAddress > 0) {
                    retval = csTrim(asciiStrict(allBytes, partnumberAddress, 10))
                }
            }
            if (retval == "") {
                partnumberAddress = Tools.findSequence(allBytes, 0, bytesOf(0x30, 0x32, 0x38, 0x31), bytesOf(1, 1, 1, 1))
                if (partnumberAddress > 0) {
                    retval = csTrim(asciiStrict(allBytes, partnumberAddress, 10))
                }
            }
            if (retval == "") {
                // check 512 kB EDC17 file, audi Q7 3.0TDI
                partnumberAddress = Tools.findSequence(
                    allBytes, 0, bytesOf(0x45, 0x44, 0x43, 0x31, 0x37, 0x20, 0x20), bytesOf(1, 1, 1, 1, 1, 1, 1)
                )
                if (partnumberAddress > 0) {
                    retval = "EDC17" + csTrim(asciiStrict(allBytes, partnumberAddress - 68, 10))
                }
                if (retval == "") {
                    // EDC17_CPx4 = Audi
                    // EDC17_CPx2 = BMW?
                    partnumberAddress = Tools.findSequence(allBytes, 0, asciiBytes("EDC17_"), bytesOf(1, 1, 1, 1, 1, 1))
                    if (partnumberAddress > 0) {
                        retval = "EDC17"
                    }
                }
            }
            if (retval == "") {
                // 1. General lookup for EDC17-string in file
                val pos = Tools.findSequence(
                    allBytes, 0, asciiBytes("ME(D)/EDC17"), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1)
                )
                if (pos > 0) {
                    retval = "EDC17"
                }
                // 2. BMW has 0281xxxxxx (boschnumber) written at FD00 and FE33
                // 3. BMW has 10373xxxxx (softwarenumber)written at 0x4001A, use this as a backup if boschnumber can't be found
                val sb1 = StringBuilder()
                val sb2 = StringBuilder()
                var identified = true
                // Check1
                for (offset in 0xFD00 until 0xFD00 + 10) {
                    val b = (allBytes[offset].toInt() - 0x30) and 0xFF  // C# byte arithmetic wraps (unchecked)
                    if (b > 9) identified = false
                    sb1.append(b.toString())
                }
                for (offset in 0xFE33 until 0xFE33 + 10) {
                    val b = (allBytes[offset].toInt() - 0x30) and 0xFF
                    if (b > 9) identified = false
                    sb2.append(b.toString())
                }
                if (identified && sb1.toString() == sb2.toString()) {
                    partnumberAddress = 0xFD00
                    retval = sb1.toString()
                }

                val sb3 = StringBuilder()
                identified = true
                // Check2
                for (offset in 0x4001A until 0x4001A + 10) {
                    val b = (allBytes[offset].toInt() - 0x30) and 0xFF
                    if (b > 9) identified = false
                    sb3.append(b.toString())
                }
                if (identified) {
                    partnumberAddress = 0x4001A
                    retval = sb3.toString()
                }
            }
            if (retval.startsWith("EDC17")) {
                if (Tools.findSequence(allBytes, 0, asciiBytes("EDC17_CPx4"), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 0, 1)) > 0) {
                    lastCarMake = "Audi"
                } else if (Tools.findSequence(allBytes, 0, asciiBytes("EDC17_CPx2"), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 0, 1)) > 0) {
                    lastCarMake = "BMW"
                } else if (Tools.findSequence(allBytes, 0, asciiBytes("EDC17_C06"), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1)) > 0) {
                    lastCarMake = "BMW"
                }
            }
        } catch (e: Exception) {
            // C#: catch (Exception) {} -- keep whatever was found so far
        }
        retval = stripNonAscii(retval)
        return retval
    }

    private fun asciiBytes(s: String): ByteArray = ByteArray(s.length) { s[it].code.toByte() }

    /** C#: Tools.FindAscii (private there; internal here). */
    internal fun findAscii(allBytes: ByteArray, start: Int, end: Int, length: Int): String {
        for (i in start until end) {
            var testStr = asciiStrict(allBytes, i, length)
            testStr = stripNonAsciiCapital(testStr)
            if (testStr.length == length) return testStr
        }
        return ""
    }

    /** C#: Tools.FindDigits. */
    internal fun findDigits(allBytes: ByteArray, start: Int, end: Int, length: Int): String {
        for (i in start until end) {
            var testStr = asciiStrict(allBytes, i, length)
            testStr = stripNonDigit(testStr)
            if (testStr.length == length) return testStr
        }
        return ""
    }

    private fun stripNonAsciiCapital(input: String): String {
        val sb = StringBuilder()
        for (c in input) {
            if (c.code in 0x30..0x39) sb.append(c)
            if (c.code in 0x41..0x5A) sb.append(c)
        }
        return sb.toString()
    }

    private fun stripNonDigit(input: String): String {
        val sb = StringBuilder()
        for (c in input) {
            if (c.code in 0x30..0x39) sb.append(c)
        }
        return sb.toString()
    }

    /** C#: Tools.StripNonAscii -- keeps only 0-9, A-Z, a-z. */
    fun stripNonAscii(input: String): String {
        val sb = StringBuilder()
        for (c in input) {
            if (c.code in 0x30..0x39) sb.append(c)
            else if (c.code in 0x41..0x5A) sb.append(c)
            else if (c.code in 0x61..0x7A) sb.append(c)
        }
        return sb.toString()
    }
}
