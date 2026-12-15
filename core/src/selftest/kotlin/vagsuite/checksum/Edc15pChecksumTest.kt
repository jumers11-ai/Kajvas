package vagsuite.checksum

import vagsuite.model.ChecksumResult
import vagsuite.model.ChecksumType
import java.util.Random

private fun check(cond: Boolean, msg: String) { if (!cond) throw IllegalStateException("FAIL: $msg") }

private fun randomImage(seed: Long): ByteArray {
    val img = ByteArray(0x80000)
    Random(seed).nextBytes(img)
    return img
}

private fun mark(img: ByteArray, at: Int) {
    img[at] = 'V'.code.toByte(); img[at + 1] = '4'.code.toByte(); img[at + 2] = '.'.code.toByte(); img[at + 3] = '1'.code.toByte()
}

private fun flip(img: ByteArray, at: Int) { img[at] = (img[at].toInt() xor 0x5A).toByte() }

/** Flip one data byte, expect verify to fail (without touching the image), correct to fix it, and the result to equal the valid image. */
private fun tamperAndFix(valid: ByteArray, at: Int, expectFail: Int, type: ChecksumType, what: String, dataByte: Boolean = true) {
    val img = valid.copyOf()
    flip(img, at)
    val tampered = img.copyOf()
    val v = Edc15pChecksum.verify(img)
    check(img.contentEquals(tampered), "$what: verify modified the image")
    check(!v.CalculationOk && v.CalculationResult == ChecksumResult.ChecksumFail, "$what: verify must report failure, got ${v.CalculationResult}/${v.CalculationOk}")
    check(v.TypeResult == type, "$what: type ${v.TypeResult}")
    check(v.NumberChecksumsFail == expectFail, "$what: NumberChecksumsFail=${v.NumberChecksumsFail}, expected $expectFail")
    val c = Edc15pChecksum.correct(img)
    check(c.CalculationOk && c.CalculationResult == ChecksumResult.ChecksumOK, "$what: correct must succeed")
    check(c.NumberChecksumsFail == expectFail, "$what: correct reports the number of fixed checksums ($expectFail), got ${c.NumberChecksumsFail}")
    check(!img.contentEquals(tampered), "$what: correct did not modify the image")
    val v2 = Edc15pChecksum.verify(img)
    check(v2.CalculationOk && v2.NumberChecksumsFail == 0 && v2.CalculationResult == ChecksumResult.ChecksumOK, "$what: verify after correct")
    // correct() only rewrites checksum words: the tampered data byte itself stays as it was
    if (dataByte) check(img[at] == tampered[at], "$what: correct must not touch the data byte")
    else check(img[at] == valid[at], "$what: correct must restore the stored checksum byte")
}

fun main() {
    // --- wrong length -> failure, like the C# ---
    run {
        val d = Edc15pChecksum.verify(ByteArray(0x40000))
        check(!d.CalculationOk && d.CalculationResult == ChecksumResult.ChecksumFail && d.TypeResult == ChecksumType.VAG_EDC15P_V41 && d.NumberChecksumsTotal == 0, "length 0x40000")
    }

    // --- V4.1 (rev 1), marker at 0x50008 ---
    run {
        val valid = randomImage(1)
        mark(valid, 0x50008)
        val r = EDC15P_checksum().tdi41ChecksumSearch(valid, valid.size, false)   // builds the checksums (patches the buffer)
        check(r == ChecksumResult.ChecksumTypeError, "random data must look like 'unknown type' to the first V4.1 pass, got $r")
        val v = Edc15pChecksum.verify(valid)
        check(v.CalculationOk && v.CalculationResult == ChecksumResult.ChecksumOK, "V4.1 verify OK")
        check(v.TypeResult == ChecksumType.VAG_EDC15P_V41 && v.NumberChecksumsTotal == 11 && v.NumberChecksumsFail == 0 && v.NumberChecksumsOk == 11, "V4.1 counts $v")
        val before = valid.copyOf()
        val c = Edc15pChecksum.correct(valid)
        check(c.CalculationOk && valid.contentEquals(before), "correct on a valid image must not change it")
        // one data byte in each of the 11 protected ranges (V4.1: 0x10000,0x14000,0x4C000,0x50000,0x50B80,0x5C000,...)
        val starts = intArrayOf(0x10000, 0x14000, 0x4C000, 0x50000, 0x50B80, 0x5C000, 0x60000, 0x60B80, 0x6C000, 0x70000, 0x70B80)
        for (s in starts) {
            // 0x50008 is the marker itself: flipping it would change the detected type, use another byte of that block
            val at = if (s == 0x50000) 0x50100 else s + 0x20
            tamperAndFix(valid, at, 1, ChecksumType.VAG_EDC15P_V41, "V4.1 byte at ${Integer.toHexString(at)}")
        }
        // a stored checksum word that is wrong
        tamperAndFix(valid, 0x7BFFC, 1, ChecksumType.VAG_EDC15P_V41, "V4.1 stored checksum", dataByte = false)
        // 0xC3C3C3C3 in a checksum slot means "not used": treated as neither fixed nor matching
        val c3 = valid.copyOf()
        for (i in 0 until 4) c3[0x14000 - 4 + i] = 0xC3.toByte()
        val v3 = Edc15pChecksum.verify(c3)
        check(v3.CalculationOk && v3.NumberChecksumsFail == 0, "C3C3C3C3 slot is tolerated")
    }

    // --- V4.1 rev 2, marker at 0x58008 (blocks 0x10000,0x14000,0x58000,0x58B80,0x64000,0x70000,0x70B80,0x7C000) ---
    run {
        val valid = randomImage(2)
        mark(valid, 0x58008)
        java.util.Arrays.fill(valid, 0x58B80, 0x64000, 0xC3.toByte())  // an empty (0xC3) bank: skipped, counted as found
        val r = EDC15P_checksum().tdi41v2ChecksumSearch(valid, valid.size, false)
        check(r == ChecksumResult.ChecksumTypeError || r == ChecksumResult.ChecksumFail, "v2 build pass $r")
        val v = Edc15pChecksum.verify(valid)
        check(v.CalculationOk && v.TypeResult == ChecksumType.VAG_EDC15P_V41V2 && v.NumberChecksumsTotal == 7 && v.NumberChecksumsFail == 0, "V4.1v2 verify: $v ${v.TypeResult} ${v.NumberChecksumsTotal}")
        for (at in intArrayOf(0x10100, 0x20000, 0x58100, 0x6A000, 0x70200, 0x70B80 + 0x100, 0x7B000)) {
            val s = ChecksumType.VAG_EDC15P_V41V2
            // 0x58B80..0x64000 is the empty bank (0xC3): tampering there makes it non-empty, that is ok too -> 1 fixed
            tamperAndFix(valid, at, 1, s, "V4.1v2 byte at ${Integer.toHexString(at)}")
        }
    }

    // --- V4.1 2002 (markers 'V4.1' at 0x50008 / 0x60008 / 0x70008 and the check words of the 2002 scheme) ---
    run {
        val valid = randomImage(3)
        for (a in intArrayOf(0x50008, 0x60008, 0x70008)) mark(valid, a)
        val r = EDC15P_checksum().tdi412002ChecksumSearch(valid, valid.size, false)
        check(r == ChecksumResult.ChecksumTypeError, "random data must look like 'unknown type' to the 2002 build pass, got $r")
        val v = Edc15pChecksum.verify(valid)
        check(v.CalculationOk && v.TypeResult == ChecksumType.VAG_EDC15P_V41_2002, "2002 verify: ${v.TypeResult} ok=${v.CalculationOk}")
        check(v.NumberChecksumsTotal == 11 && v.NumberChecksumsFail == 0 && v.NumberChecksumsOk == 11, "2002 counts ${v.NumberChecksumsTotal}/${v.NumberChecksumsFail}")
        val before = valid.copyOf()
        Edc15pChecksum.correct(valid)
        check(valid.contentEquals(before), "correct on valid 2002 image must not change it")
        val t = ChecksumType.VAG_EDC15P_V41_2002
        tamperAndFix(valid, 0x9000, 1, t, "2002 byte in 0x8000..0xFFFB (checksum 1)")
        tamperAndFix(valid, 0x12000, 1, t, "2002 byte in 0x10000..0x13FFB (checksum 2)")
        tamperAndFix(valid, 0x2000, 1, t, "2002 byte in 0x0000..0x7FFE (seed 2 -> checksum 1)")
        tamperAndFix(valid, 0x4DC00, 1, t, "2002 byte 0x4C000 block 1")
        tamperAndFix(valid, 0x4CC00, 1, t, "2002 byte in first sub-block")
        tamperAndFix(valid, 0x5A000, 1, t, "2002 byte in 0x5000D.. sub-block")
        tamperAndFix(valid, 0x7A000, 1, t, "2002 byte in third bank")
        // a byte in the seed-1 range 0x14000..0x4BFFE changes seed 1: every per-bank checksum (3 banks x 3) is wrong
        tamperAndFix(valid, 0x30000, 9, t, "2002 seed-1 byte (all 9 bank checksums)")
    }

    // --- random data without any marker: unknown type, nothing written ---
    run {
        val img = randomImage(4)
        val copy = img.copyOf()
        val v = Edc15pChecksum.correct(img)
        check(!v.CalculationOk && v.CalculationResult == ChecksumResult.ChecksumTypeError && v.TypeResult == ChecksumType.Unknown, "garbage -> Unknown/TypeError, got ${v.TypeResult}/${v.CalculationResult}")
        check(img.contentEquals(copy), "garbage image must not be modified")
    }
    println("Edc15pChecksumTest OK")
}
