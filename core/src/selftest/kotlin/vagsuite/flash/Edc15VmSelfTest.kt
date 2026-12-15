package vagsuite.flash

import vagsuite.checksum.EDC15P_checksum
import vagsuite.checksum.Edc15pChecksum
import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport
import java.util.Random

/**
 * Self-test for Edc15Checksum and the hardware-independent parts of Edc15VM.
 *
 *  * Edc15Checksum is cross-checked against the suite's independent port of the same VAGEDCSuite algorithm
 *    (vagsuite.checksum.EDC15P_checksum / Edc15pChecksum): that one builds valid checksums into synthetic images,
 *    this one must then call them valid (and correct a tampered image to exactly the same bytes).
 *  * ComputeSectorChecksum / Ror / Rol / CalcPadding / Checksum / loader patching are checked against values
 *    derived by hand from the C# (and, for the loader, against the "checksum of the patched loader must be
 *    EFCD8631" property the C# documents).
 *  * The sector-loader machinery (SendLoaderCommandRaw, ReadFlashRangeInSession, WritePerSectorToRunningLoader,
 *    CheckTurboLinkBeforeErase, TryCloseLoader ...) runs against a simulated loader on a simulated K-line
 *    (echoing SerialTransport + the real KwpCommon). The simulator implements the loader protocol as documented in
 *    the C# comments (CmdB0 erase = two 0x76 ACKs, Cmd36 program = one 0x76 ACK, Cmd23 read with the +0x08 address
 *    convention, CmdB2 range checksum, CmdA2 reboot + raw 0x55). It proves the Kotlin port is self-consistent with
 *    the C# description; it does NOT prove the real ECU loader behaves that way (needs hardware).
 *
 * NOT covered (needs a real ECU or a KW2000Dialog simulation): ReadWriteEeprom, WriteEepromBatched,
 * DumpEepromInSession, EraseAndRestoreSector, QueryAllSectorChecksums, UploadAndStartSectorLoader (all talk through
 * KW2000Dialog framing and the ECU's seed/key handshake).
 */

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw IllegalStateException("FAIL: $msg")
}

private fun <T> expectThrows(msg: String, type: Class<out Throwable>, body: () -> T): Throwable {
    try {
        body()
    } catch (e: Throwable) {
        check(type.isInstance(e), "$msg: expected ${type.simpleName}, got ${e::class.java.simpleName}: ${e.message}")
        return e
    }
    throw IllegalStateException("FAIL: $msg: expected ${type.simpleName}, nothing thrown")
}

// ===================================================================================================================
// Edc15Checksum
// ===================================================================================================================

private fun randomImage(seed: Long): ByteArray {
    val img = ByteArray(0x80000)
    Random(seed).nextBytes(img)
    return img
}

private fun mark(img: ByteArray, at: Int) {
    img[at] = 'V'.code.toByte(); img[at + 1] = '4'.code.toByte(); img[at + 2] = '.'.code.toByte(); img[at + 3] = '1'.code.toByte()
}

private val rev1Ends = intArrayOf(0x14000, 0x4C000, 0x50000, 0x50B80, 0x5C000, 0x60000, 0x60B80, 0x6C000, 0x70000, 0x70B80, 0x7C000)
private val rev2Ends = intArrayOf(0x14000, 0x58000, 0x58B80, 0x64000, 0x70000, 0x70B80, 0x7C000)

private fun testChecksumUnsupported() {
    check(!Edc15Checksum.Verify(null).Supported, "null image")
    check(!Edc15Checksum.Verify(ByteArray(0x40000)).Supported, "wrong size")
    check(!Edc15Checksum.VerifyAndCorrect(ByteArray(0x80001)).Supported, "wrong size +1")
    // random data without any recognisable layout: not supported, and never touched
    val img = randomImage(99)
    val copy = img.copyOf()
    val r = Edc15Checksum.VerifyAndCorrect(img)
    check(!r.Supported && !r.Valid, "random image must be unsupported, got $r")
    check(img.contentEquals(copy), "unsupported image must never be modified")
}

/** Builds the images with the suite's independent port, then checks Verify/VerifyAndCorrect against them. */
private fun testChecksumLayout(
    name: String, algorithm: Edc15Checksum.Algorithm, expectedRegions: Int, ends: IntArray,
    build: (ByteArray) -> Unit, prepare: (ByteArray) -> Unit,
) {
    val valid = randomImage(1234L + name.hashCode())
    prepare(valid)
    build(valid)

    val before = valid.copyOf()
    val v = Edc15Checksum.Verify(valid)
    check(valid.contentEquals(before), "$name: Verify modified the image")
    check(v.Supported && v.Valid && v.Algorithm == algorithm, "$name: valid image, got $v")
    check(v.RegionsChecked == expectedRegions && v.RegionsMismatched == 0, "$name: counts $v")
    val c = Edc15Checksum.VerifyAndCorrect(valid)
    check(c.Valid && valid.contentEquals(before), "$name: VerifyAndCorrect on a valid image must not change it, got $c")

    // tamper with one data byte in several regions in turn: invalid -> corrected -> valid again, and the corrected
    // image must equal what the independent implementation produces from the same tampered image
    for (end in ends.take(3) + ends.last()) {
        val at = end - 0x300 // inside the region that ends at `end`, away from its checksum word
        val img = valid.copyOf()
        img[at] = (img[at].toInt() xor 0x5A).toByte()
        val tampered = img.copyOf()

        val vv = Edc15Checksum.Verify(img)
        check(img.contentEquals(tampered), "$name: Verify modified a tampered image")
        check(vv.Supported && !vv.Valid && vv.RegionsMismatched == 1 && vv.Algorithm == algorithm,
            "$name: tamper at 0x${Integer.toHexString(at)}: Verify got $vv")

        val cc = Edc15Checksum.VerifyAndCorrect(img)
        check(cc.Supported && cc.RegionsMismatched == 1, "$name: VerifyAndCorrect result $cc")
        check(!img.contentEquals(tampered), "$name: VerifyAndCorrect did not touch the image")
        check(img[at] == tampered[at], "$name: only checksum words may change")
        val after = Edc15Checksum.Verify(img)
        check(after.Valid && after.RegionsMismatched == 0, "$name: Verify after correction: $after")
        val ref = tampered.copyOf()
        Edc15pChecksum.correct(ref)   // independent implementation
        check(img.contentEquals(ref), "$name: corrected image differs from the independent implementation's")
    }
}

private fun testChecksumRev1() = testChecksumLayout(
    "rev1", Edc15Checksum.Algorithm.V41Rev1, 11, rev1Ends,
    prepare = { mark(it, 0x50008) },
    build = { EDC15P_checksum().tdi41ChecksumSearch(it, it.size, false) },
)

private fun testChecksumRev2() = testChecksumLayout(
    "rev2", Edc15Checksum.Algorithm.V41Rev2, 7, rev2Ends,
    prepare = { mark(it, 0x58008) },
    build = { EDC15P_checksum().tdi41v2ChecksumSearch(it, it.size, false) },
)

/** rev.2 with an all-0xC3 (empty) region in the middle: counted as checked, but skipped (neither fixed nor matched). */
private fun testChecksumRev2EmptyRegion() {
    val img = randomImage(77)
    mark(img, 0x58008)
    java.util.Arrays.fill(img, 0x58B80, 0x64000, 0xC3.toByte()) // region 3 (0x58B80-0x64000) completely empty
    EDC15P_checksum().tdi41v2ChecksumSearch(img, img.size, false)
    val v = Edc15Checksum.Verify(img)
    check(v.Supported && v.Valid && v.Algorithm == Edc15Checksum.Algorithm.V41Rev2 && v.RegionsChecked == 7, "rev2 empty region: $v")
    // the empty region keeps its filler "checksum"
    check((0 until 4).all { img[0x64000 - 4 + it] == 0xC3.toByte() }, "empty region must keep 0xC3 filler")
}

private fun testChecksum2002() {
    val valid = randomImage(2002)
    // the 2002 layout: "V4.1" 13 bytes after storeAddr (0x4FFFB, 0x5FFFB, 0x6FFFB) => 0x50008, 0x60008, 0x70008
    mark(valid, 0x50008); mark(valid, 0x60008); mark(valid, 0x70008)
    EDC15P_checksum().tdi412002ChecksumSearch(valid, valid.size, false)

    val before = valid.copyOf()
    val v = Edc15Checksum.Verify(valid)
    check(valid.contentEquals(before), "2002: Verify modified the image")
    check(v.Supported && v.Valid && v.Algorithm == Edc15Checksum.Algorithm.V412002, "2002: $v")
    check(v.RegionsChecked == 2 + 3 * 3 && v.RegionsMismatched == 0, "2002: counts $v")

    // tamper 1: one byte inside the region protected by the first marker (only that region's checksum breaks)
    // tamper 2: one byte feeding "seed 1" (0x14000-0x4BFFE): every marker-gated checksum breaks
    for ((at, minMismatch) in listOf(0x4C100 to 1, 0x2A000 to 9)) {
        val img = valid.copyOf()
        img[at] = (img[at].toInt() xor 0x77).toByte()
        val tampered = img.copyOf()
        val vv = Edc15Checksum.Verify(img)
        check(vv.Supported && !vv.Valid && vv.RegionsMismatched >= minMismatch && vv.Algorithm == Edc15Checksum.Algorithm.V412002,
            "2002 tampered at 0x${Integer.toHexString(at)}: $vv")
        check(img.contentEquals(tampered), "2002: Verify modified a tampered image")
        val cc = Edc15Checksum.VerifyAndCorrect(img)
        check(cc.Supported && cc.RegionsMismatched == vv.RegionsMismatched, "2002 correct result $cc vs $vv")
        check(Edc15Checksum.Verify(img).Valid, "2002: valid after correction")
        val ref = tampered.copyOf()
        EDC15P_checksum().tdi412002ChecksumSearch(ref, ref.size, false)
        check(img.contentEquals(ref), "2002: corrected image differs from the independent implementation's (tamper 0x${Integer.toHexString(at)})")
    }
}

/** Builds a valid rev.1 image from nothing but Edc15Checksum itself (garbage checksum words fixed 5 at a time). */
private fun testChecksumBuildFromScratch() {
    val img = randomImage(555)
    mark(img, 0x50008)
    val garbageEnds = rev1Ends
    for (e in garbageEnds) for (k in 1..4) img[e - k] = 0xC3.toByte() // empty "never fixed" markers
    for (batch in listOf(0..4, 5..9, 10..10)) {
        for (i in batch) {
            val e = garbageEnds[i]
            for (k in 1..4) img[e - k] = (0x11 * k).toByte()
        }
        val r = Edc15Checksum.VerifyAndCorrect(img)
        check(r.Supported && r.RegionsMismatched == batch.count(), "scratch batch $batch: $r")
    }
    val v = Edc15Checksum.Verify(img)
    check(v.Valid && v.RegionsChecked == 11, "scratch build: $v")
    val ref = img.copyOf()
    // same tampering through both implementations
    ref[0x5D000] = (ref[0x5D000].toInt() xor 1).toByte(); img[0x5D000] = ref[0x5D000]
    Edc15Checksum.VerifyAndCorrect(img)
    Edc15pChecksum.correct(ref)
    check(img.contentEquals(ref), "scratch: both implementations must agree")
}

// ===================================================================================================================
// Edc15VM pure helpers
// ===================================================================================================================

private fun testHelpers() {
    // ComputeSectorChecksum: acc = rol16(acc, 1) + byte (16-bit wrap).   Hand derivation:
    check(Edc15VM.ComputeSectorChecksum(ByteArray(0)) == 0, "empty")
    check(Edc15VM.ComputeSectorChecksum(byteArrayOf(1)) == 1, "[1]")                     // 0 -> 0+1
    check(Edc15VM.ComputeSectorChecksum(byteArrayOf(1, 2)) == 4, "[1,2]")                // 1 -> 2+2
    check(Edc15VM.ComputeSectorChecksum(byteArrayOf(1, 2, 3)) == 11, "[1,2,3]")          // 4 -> 8+3
    check(Edc15VM.ComputeSectorChecksum(byteArrayOf(-1, -1, -1)) == 0x06F9, "[FF,FF,FF]") // FF; 1FE+FF=2FD; 5FA+FF=6F9
    // rotate-out of bit 15: 0xFF,0xFF,0xFF -> 0x06F9; keep going to wrap past 0x8000:
    //   06F9 -> 0DF2+FF = 0EF1 -> 1DE2+FF = 1EE1 -> 3DC2+FF = 3EC1 -> 7D82+FF = 7E81 -> FD02+FF = FE01 -> FC03+FF(bit15 rotates in)= FD02
    check(Edc15VM.ComputeSectorChecksum(ByteArray(9) { 0xFF.toByte() }) == 0xFD02, "9 x FF (bit-15 wrap)")
    // offset/length variant (C#: AsSpan(start, len))
    val data = byteArrayOf(9, 1, 2, 3, 9)
    check(Edc15VM.ComputeSectorChecksum(data, 1, 3) == 11, "slice [1,2,3]")
    check(Edc15VM.ComputeSectorChecksum(data, 4, 0) == 0, "empty slice")

    // Ror / Rol
    check(Edc15VM.Ror(0xDF9B, 0x8631) == 0xEFCD, "Ror(DF9B, 8631) = EFCD (count 1)")
    check(Edc15VM.Ror(0x0001, 1) == 0x8000, "Ror 1")
    check(Edc15VM.Ror(0x1234, 0) == 0x1234, "Ror 0")
    check(Edc15VM.Ror(0x1234, 4) == 0x4123, "Ror 4")
    check(Edc15VM.Ror(0x1234, 0x14) == 0x4123, "Ror count masked to low 4 bits")
    check(Edc15VM.Rol(0x1234, 4) == Pair(0x2341, 1), "Rol 4: ${Edc15VM.Rol(0x1234, 4)}")   // result 2341, low bit 1 -> carry 1
    check(Edc15VM.Rol(0x1234, 3) == Pair(0x91A0, 0), "Rol 3")                               // 1234<<3 = 91A0, low bit 0
    check(Edc15VM.Rol(0x8001, 1) == Pair(0x0003, 1), "Rol 1 with wrap-in")
    check(Edc15VM.Rol(0x4000, 1) == Pair(0x8000, 0), "Rol 1 no carry")
    check(Edc15VM.Rol(0x8000, 1) == Pair(0x0001, 1), "Rol 1 bit 15 -> bit 0")
    check(Edc15VM.Rol(0x1235, 0x10) == Pair(0x1235, 0), "Rol count&0xF == 0 -> unchanged, carry 0")

    // CalcPadding(r6, r1): H = DF9B ^ r6, L = r1 - AB85 (LE words, L first)
    check(Edc15VM.CalcPadding(0xDF9B, 0xAB85).contentEquals(ByteArray(4)), "CalcPadding zero case")
    check(Edc15VM.CalcPadding(0, 0).contentEquals(byteArrayOf(0x7B, 0x54, 0x9B.toByte(), 0xDF.toByte())), "CalcPadding(0,0)")
    check(Edc15VM.CalcPadding(0x1234, 0xFFFF).contentEquals(byteArrayOf(0x7A, 0x54, 0xAF.toByte(), 0xCD.toByte())), "CalcPadding(1234,FFFF)")
}

private val expectedLoaderSha256 = mapOf(
    "Loader-EEPROM.bin" to "1dbb0cec177d44698911df105a7cb198fc6095786e187ab51ab38c05360348f8",
    "Loader-sector-erase.bin" to "f5ec9dd6730b9a02568d300aad8fe8c029c089b1dd714900cf73110bfdac5f61",
)

/** The patched loaders must hash (sub_1584) to EFCD8631 over all of their bytes -- the property the C# documents. */
private fun testLoaderPatching() {
    for (name in listOf("Loader-EEPROM.bin", "Loader-sector-erase.bin")) {
        val raw = Edc15VM::class.java.getResourceAsStream("/edc15/$name")?.use { it.readBytes() }
            ?: throw IllegalStateException("FAIL: resource /edc15/$name missing from the classpath")
        val loader = Edc15VM.GetLoaderFromResource("/edc15/$name")
        check(loader.size % 8 == 0 && loader.size >= raw.size + 4 && loader.size < raw.size + 4 + 8, "$name: length ${loader.size} for raw ${raw.size}")
        val end = (0xE000 + loader.size) and 0xFFFF
        check((loader[0x0E].toInt() and 0xFF) == (end and 0xFF) && (loader[0x0F].toInt() and 0xFF) == (end shr 8), "$name: end address patch")
        // untouched except for the end patch, the zero fill and the 4 padding bytes
        for (i in raw.indices) {
            if (i == 0x0E || i == 0x0F) continue
            if (i >= loader.size - 4) break
            check(loader[i] == raw[i], "$name: byte $i changed")
        }
        // byte-for-byte equal to an independent Python re-implementation of the C# patching (GetLoaderFromResource /
        // Checksum / CalcPadding) run over the same resource file
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(loader).joinToString("") { "%02x".format(it) }
        check(sha == expectedLoaderSha256.getValue(name), "$name: patched loader sha256 $sha")
        val (r6, r1) = Edc15VM.Checksum(0xEFCD, 0x8631, loader)
        check(r6 == 0xEFCD && r1 == 0x8631, "$name: patched loader checksum is %04X%04X, expected EFCD8631".format(r6, r1))
    }
}

private fun testEepromInfo() {
    val e = ByteArray(512)
    e[0x12E] = 0xD2.toByte(); e[0x12F] = 0x04 // SKC 1234
    // odometer raw = 123456 -> 1234.56 km; the top two bits of byte 0x1C2 are masked off
    e[0x1BF] = 0x40; e[0x1C0] = 0xE2.toByte(); e[0x1C1] = 0x01; e[0x1C2] = 0xC0.toByte()
    "WVWZZZ1JZ3W386752".forEachIndexed { i, c -> e[0x140 + i] = c.code.toByte() }
    "ABCDEFGHIJKLMN".forEachIndexed { i, c -> e[0x131 + i] = c.code.toByte() }
    for (i in 0 until 7) e[0x126 + i] = (i + 1).toByte()
    e[0x1B0] = 0x60; e[0x1DE] = 0x60

    val info = Edc15VM.GetEepromInfo(e)
    check(info.Skc == 1234, "skc ${info.Skc}")
    check(Math.abs(info.OdometerKm - 1234.56) < 1e-9, "odometer ${info.OdometerKm}")
    check(info.Vin == "WVWZZZ1JZ3W386752", "vin ${info.Vin}")
    check(info.ImmoNumber == "ABCDEFGHIJKLMN", "immo number ${info.ImmoNumber}")
    check(info.ImmoId == "\$01 \$02 \$03 \$04 \$05 \$06 \$07 ", "immo id '${info.ImmoId}'")
    check(!info.ImmoIsOn, "immo should be off when both bytes are 0x60")
    e[0x1DE] = 0x61
    check(Edc15VM.GetEepromInfo(e).ImmoIsOn, "immo on when either byte differs")

    val lines = ArrayList<String>()
    val savedLog = Log
    Log = CallbackLog({ lines.add(it) })
    try {
        e[0x1DE] = 0x60
        Edc15VM.DisplayEepromInfo(e)
        check(lines == listOf(
            "SKC: 01234", "Odometer: 1234.56 km", "VIN: WVWZZZ1JZ3W386752", "Immo Number: ABCDEFGHIJKLMN",
            "Immo Id: \$01 \$02 \$03 \$04 \$05 \$06 \$07 ", "Immo is Off (\$1B0=\$60, \$1DE=\$60)"), "DisplayEepromInfo lines: $lines")

        // whole kilometres print without ".0" and large values without exponent (C# double.ToString())
        lines.clear()
        e[0x1BF] = 0x10; e[0x1C0] = 0x27; e[0x1C1] = 0; e[0x1C2] = 0 // 10000 -> 100 km
        Edc15VM.DisplayEepromInfo(e)
        check(lines[1] == "Odometer: 100 km", "whole km: ${lines[1]}")
        lines.clear()
        e[0x1BF] = 0xFF.toByte(); e[0x1C0] = 0xFF.toByte(); e[0x1C1] = 0xFF.toByte(); e[0x1C2] = 0xFF.toByte() // max
        Edc15VM.DisplayEepromInfo(e)
        check(lines[1] == "Odometer: 10737418.23 km", "max odometer: ${lines[1]}")
    } finally {
        Log = savedLog
    }
}

// ===================================================================================================================
// Simulated sector loader on an echoing K-line
// ===================================================================================================================

private val sectorTable = arrayOf(
    0x00000 to 0x10000, 0x10000 to 0x20000, 0x20000 to 0x30000, 0x30000 to 0x40000, 0x40000 to 0x50000,
    0x50000 to 0x60000, 0x60000 to 0x70000, 0x70000 to 0x78000, 0x78000 to 0x7A000, 0x7A000 to 0x7C000,
    0x7C000 to 0x80000,
)

/** Loader-sector-erase protocol as described in Edc15VM.cs, on a half-duplex line that echoes every transmitted byte. */
private class SimLoaderSerial(val flash: ByteArray) : SerialTransport {
    override val portName = "sim"
    override var readTimeout = 1000
    override var writeTimeout = 1000
    override var baudRate = 124800

    private val rx = ArrayDeque<Int>()
    private val tx = ArrayList<Int>()

    // observation
    val erased = ArrayList<Int>()            // flash-relative sector start of every CmdB0
    var programCommands = 0
    var programBytes = 0
    val reads = ArrayList<Pair<Int, Int>>()  // (flash-relative address, count) of every Cmd23
    var checksumQueries = 0
    var rebootSeen = false
    val commandCount = HashMap<Int, Int>()
    var maxReadTimeoutSeen = 0
    val timeoutAtEveryRead = ArrayList<Int>()

    // fault injection
    var corruptNextResponses = 0
    var dropNextResponses = 0
    var dropAll = false
    var cancelOnNextRead = false
    var stuckProgramAddr = -1                // flash address whose programmed byte gets bit 0 flipped
    var readCorruptAddr = -1                 // flash address whose byte is flipped in Cmd23 responses

    override fun readByte(): Int {
        if (cancelOnNextRead) {
            cancelOnNextRead = false
            throw OperationCanceledException("sim cancel")
        }
        maxReadTimeoutSeen = maxOf(maxReadTimeoutSeen, readTimeout)
        if (rx.isEmpty()) throw SerialTimeoutException("sim: no data")
        return rx.removeFirst()
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        for (i in offset until offset + length) {
            val b = bytes[i].toInt() and 0xFF
            rx.addLast(b)   // echo
            tx.add(b)
            if (tx.size >= 2 && tx.size == tx[0] + 2) {
                val frame = ArrayList(tx)
                tx.clear()
                process(frame)
            }
        }
    }

    private fun respond(service: Int, data: ByteArray) {
        if (dropAll) return
        if (dropNextResponses > 0) { dropNextResponses--; return }
        val frame = ArrayList<Int>()
        frame.add(1 + data.size); frame.add(service)
        for (b in data) frame.add(b.toInt() and 0xFF)
        var sum = 0
        for (b in frame) sum = (sum + b) and 0xFF
        if (corruptNextResponses > 0) { corruptNextResponses--; sum = sum xor 0xFF }
        frame.add(sum)
        for (b in frame) rx.addLast(b)
    }

    private fun u8(v: Int) = v and 0xFF

    private fun process(frame: List<Int>) {
        var sum = 0
        for (i in 0 until frame.size - 1) sum = (sum + frame[i]) and 0xFF
        if (sum != frame.last()) return // the real loader silently ignores/NAKs bad frames; none are expected here
        val service = frame[1]
        val data = frame.subList(2, frame.size - 1)
        commandCount[service] = (commandCount[service] ?: 0) + 1
        when (service) {
            0xB0 -> {
                val cpu = (data[0] shl 16) or (data[1] shl 8) or data[2]
                val rel = cpu - 0x200000
                val sector = sectorTable.firstOrNull { rel >= it.first && rel < it.second } ?: throw IllegalStateException("sim: erase outside flash 0x${cpu.toString(16)}")
                check(rel == sector.first, "sim: erase address 0x${rel.toString(16)} is not a sector start")
                erased.add(sector.first)
                java.util.Arrays.fill(flash, sector.first, sector.second, 0xFF.toByte())
                respond(0x76, ByteArray(0)) // first ACK (SendACK before SectorErase)
                respond(0x76, ByteArray(0)) // second ACK (Cmd36x) -- after the erase finished
            }
            0x36 -> {
                val cpu = (data[0] shl 16) or (data[1] shl 8) or data[2]
                val rel = cpu - 0x200000
                val n = data.size - 3
                check(n % 2 == 0 && n > 0, "sim: odd/empty program length $n")
                for (i in 0 until n) {
                    var v = u8(flash[rel + i].toInt()) and data[3 + i]   // NOR flash: programming only clears bits
                    if (rel + i == stuckProgramAddr) v = v xor 1
                    flash[rel + i] = v.toByte()
                }
                programCommands++
                programBytes += n
                respond(0x76, ByteArray(0))
            }
            0x23 -> {
                val rel = ((data[0] - 0x08) shl 16) or (data[1] shl 8) or data[2]
                val count = data[3]
                reads.add(rel to count)
                val out = ByteArray(count) { flash[rel + it] }
                if (readCorruptAddr in rel until rel + count) out[readCorruptAddr - rel] = (out[readCorruptAddr - rel].toInt() xor 0x40).toByte()
                respond(0x36, out)
            }
            0xB2 -> {
                val s = ((data[0] shl 16) or (data[1] shl 8) or data[2]) - 0x080000
                val e = ((data[3] shl 16) or (data[4] shl 8) or data[5]) - 0x080000
                var acc = 0
                for (i in s until e) {
                    acc = ((acc shl 1) or (acc ushr 15)) and 0xFFFF
                    acc = (acc + u8(flash[i].toInt())) and 0xFFFF
                }
                checksumQueries++
                respond(0xB2, byteArrayOf((acc shr 8).toByte(), acc.toByte()))
            }
            0xA2 -> {
                rebootSeen = true
                respond(0x76, ByteArray(0))
                rx.addLast(0x55) // raw byte, not enveloped
            }
            else -> throw IllegalStateException("sim: unknown loader command 0x${service.toString(16)}")
        }
    }

    override fun setBreak(on: Boolean) {}
    override fun clearReceiveBuffer() { rx.clear() }
    override fun setParity(parity: Parity) {}
    override fun setDtr(on: Boolean) {}
    override fun setRts(on: Boolean) {}
    override fun close() {}
}

private fun newVm(sim: SimLoaderSerial) = Edc15VM(KwpCommon(sim), 0x01)

private fun checksumOf(img: ByteArray, s: Int, e: Int) = Edc15VM.ComputeSectorChecksum(img, s, e - s)

private fun testReadFlashRange() {
    val flash = randomImage(1)
    val sim = SimLoaderSerial(flash)
    val vm = newVm(sim)
    // reads use the write-convention CPU address as input (0x200000 + flash offset) and the loader's +0x08 high byte
    val data = vm.ReadFlashRangeInSession(0x200000L + 0x1FF00, 300)
    check(data.contentEquals(flash.copyOfRange(0x1FF00, 0x1FF00 + 300)), "ReadFlashRangeInSession data")
    check(sim.reads.map { it.second } == listOf(58, 58, 58, 58, 58, 10), "chunking ${sim.reads}")
    check(sim.reads[0].first == 0x1FF00 && sim.reads[1].first == 0x1FF00 + 58, "read addresses ${sim.reads}")
    // address crossing a 64 KB boundary: high byte has to follow
    check(sim.reads[5].first == 0x20022, "last chunk starts past the 64 KB boundary (high byte 0x0A): ${sim.reads}")
    expectThrows("length 0", IllegalArgumentException::class.java) { vm.ReadFlashRangeInSession(0x200000L, 0) }
    expectThrows("negative length", IllegalArgumentException::class.java) { vm.ReadFlashRangeInSession(0x200000L, -5) }

    // one corrupted response -> the identical request is resent (receive buffer cleared first)
    sim.corruptNextResponses = 1
    val before = sim.commandCount[0x23] ?: 0
    val d2 = vm.ReadFlashRangeInSession(0x200000L + 0x40, 20)
    check(d2.contentEquals(flash.copyOfRange(0x40, 0x54)), "data after one corrupted response")
    check((sim.commandCount[0x23] ?: 0) - before == 2, "one resend expected")

    // one dropped response (timeout) -> resend
    sim.dropNextResponses = 1
    val before2 = sim.commandCount[0x23] ?: 0
    val d3 = vm.ReadFlashRangeInSession(0x200000L + 0x80, 10)
    check(d3.contentEquals(flash.copyOfRange(0x80, 0x8A)), "data after one dropped response")
    check((sim.commandCount[0x23] ?: 0) - before2 == 2, "one resend expected (timeout)")

    // no answer at all: gives up after 10 attempts, the last failure propagates
    sim.dropAll = true
    val before3 = sim.commandCount[0x23] ?: 0
    expectThrows("dead line", SerialTimeoutException::class.java) { vm.ReadFlashRangeInSession(0x200000L, 4) }
    check((sim.commandCount[0x23] ?: 0) - before3 == 10, "10 attempts expected, got ${(sim.commandCount[0x23] ?: 0) - before3}")
    sim.dropAll = false

    // cancellation is never retried
    sim.cancelOnNextRead = true
    val before4 = sim.commandCount[0x23] ?: 0
    expectThrows("cancel", OperationCanceledException::class.java) { vm.ReadFlashRangeInSession(0x200000L, 4) }
    check((sim.commandCount[0x23] ?: 0) - before4 == 1, "cancel must not be retried")
}

private fun runWrite(
    sim: SimLoaderSerial, image: ByteArray, verify: Boolean, forceFull: Boolean, turbo: Boolean = false,
    stop: (() -> Boolean)? = null, stages: MutableList<String> = ArrayList(), percents: MutableList<Int> = ArrayList(),
) {
    newVm(sim).WritePerSectorToRunningLoader(
        image, verify, forceFull, { stages.add(it) }, { percents.add(it) }, stop, turbo)
}

private fun expectedProgramCommands(image: ByteArray, sectors: List<Int>): Int {
    var n = 0
    for (i in sectors) {
        val (s, e) = sectorTable[i]
        var off = s
        while (off < e) {
            val len = minOf(128, e - off)
            if ((off until off + len).any { image[it] != 0xFF.toByte() }) n++
            off += len
        }
    }
    return n
}

private fun testWritePerSector() {
    val savedLog = Log
    val logLines = ArrayList<String>()
    Log = CallbackLog({ logLines.add(it) })
    try {
        val flash = randomImage(10)
        val image = flash.copyOf()
        // sector 1: change two bytes; sector 8 (8 KB): rewrite with a half-blank sector; sector 10: one byte
        image[0x10005] = (image[0x10005].toInt() xor 0x20).toByte()
        image[0x1FFF0] = (image[0x1FFF0].toInt() xor 0x01).toByte()
        java.util.Arrays.fill(image, 0x78000, 0x79000, 0xFF.toByte())
        image[0x7FFFF] = (image[0x7FFFF].toInt() xor 0x80).toByte()
        val changed = sectorTable.indices.filter { checksumOf(image, sectorTable[it].first, sectorTable[it].second) != checksumOf(flash, sectorTable[it].first, sectorTable[it].second) }
        check(changed == listOf(1, 8, 10), "test setup: differing sectors $changed")

        val sim = SimLoaderSerial(flash.copyOf())
        val stages = ArrayList<String>()
        val percents = ArrayList<Int>()
        runWrite(sim, image, verify = true, forceFull = false, stages = stages, percents = percents)

        check(sim.erased == listOf(0x10000, 0x78000, 0x7C000), "erased sectors ${sim.erased.map { Integer.toHexString(it) }}")
        check(sim.flash.contentEquals(image), "flash content after per-sector write")
        check(sim.programCommands == expectedProgramCommands(image, changed), "program commands ${sim.programCommands} vs expected ${expectedProgramCommands(image, changed)} (blank chunks must be skipped)")
        check(sim.programCommands < 512 + 64 + 128, "blank chunks of the half-blank 8 KB sector must be skipped")
        check(sim.checksumQueries == 11 + 3, "checksum queries: 11 to find the differing sectors + 3 to verify, got ${sim.checksumQueries}")
        check(sim.rebootSeen, "loader must be told to reboot (TryCloseLoader) at the end")
        check(sim.maxReadTimeoutSeen == 20_000 && sim.readTimeout == 1000, "erase wait must widen the read timeout to 20 s and restore it (max ${sim.maxReadTimeoutSeen}, now ${sim.readTimeout})")
        check(percents.isNotEmpty() && percents.last() == 100 && percents.zipWithNext().all { (a, b) -> a < b }, "percent progress strictly increasing to 100: $percents")
        check(stages.first() == "Checking sector checksums to find changed sectors..." &&
            stages.any { it == "Writing 3 of 11 sector(s) (1, 8, 10)..." } &&
            stages.last() == "Verify passed: all written sectors match the image.", "stages $stages")
        check(logLines.any { it.startsWith("Sector 0 (0x0-0x10000): unchanged (checksum 0x") && it.endsWith(") -- skipping.") }, "unchanged-sector log line")
        check(logLines.any { it.startsWith("Sector 1 (0x10000-0x20000): differs (ECU 0x") }, "differs log line")
        check(logLines.any { it.startsWith("Skipped ") && it.contains("all-0xFF byte(s)") }, "skipped-blank log line")

        // nothing differs -> nothing erased, 100 % reported, still reboots the loader
        val sim2 = SimLoaderSerial(image.copyOf())
        val stages2 = ArrayList<String>(); val percents2 = ArrayList<Int>()
        runWrite(sim2, image, verify = true, forceFull = false, stages = stages2, percents = percents2)
        check(sim2.erased.isEmpty() && sim2.programCommands == 0 && sim2.rebootSeen, "no-op write")
        check(stages2.last() == "All sectors already match the image -- nothing to write." && percents2 == listOf(100), "no-op stages $stages2 / $percents2")

        // forceFull -> every sector erased and rewritten, no checksum comparison queries beforehand
        val sim3 = SimLoaderSerial(image.copyOf())
        runWrite(sim3, image, verify = false, forceFull = true)
        check(sim3.erased == sectorTable.map { it.first }, "forceFull erased ${sim3.erased}")
        check(sim3.flash.contentEquals(image) && sim3.checksumQueries == 0, "forceFull content / no queries (verify=false)")

        // stop requested before the next sector: OperationCanceledException, but the loader is still closed
        val sim4 = SimLoaderSerial(flash.copyOf())
        var polls = 0
        expectThrows("stop", OperationCanceledException::class.java) {
            runWrite(sim4, image, verify = true, forceFull = false, stop = { ++polls > 1 })
        }
        check(sim4.erased == listOf(0x10000) && sim4.rebootSeen, "stop after the first sector: ${sim4.erased}, reboot ${sim4.rebootSeen}")

        // verify failure: one bit sticks after programming -> checksum mismatch is detected and reported
        val flash5 = flash.copyOf()
        val sim5 = SimLoaderSerial(flash5)
        sim5.stuckProgramAddr = 0x10005
        logLines.clear()
        val e = expectThrows("verify failure", IllegalStateException::class.java) { runWrite(sim5, image, verify = true, forceFull = false) }
        check(e.message == "1 sector(s) failed post-write checksum verification.", "verify failure message: ${e.message}")
        check(logLines.any { it.startsWith("VERIFY FAILED sector 1 (0x10000-0x20000): ECU 0x") }, "VERIFY FAILED log: $logLines")
        check(sim5.rebootSeen, "loader closed after a failed verify")

        // too-small image
        expectThrows("small image", IllegalArgumentException::class.java) { runWrite(SimLoaderSerial(flash.copyOf()), ByteArray(0x7FFFF), verify = false, forceFull = true) }

        // ---- turbo gates ----
        // sector 0 differs: refused before the first erase
        val imgS0 = flash.copyOf(); imgS0[0x100] = (imgS0[0x100].toInt() xor 1).toByte()
        val sim6 = SimLoaderSerial(flash.copyOf())
        val e6 = expectThrows("turbo sector 0", IllegalStateException::class.java) { runWrite(sim6, imgS0, verify = true, forceFull = false, turbo = true) }
        check(e6.message!!.startsWith("Turbo (250000 baud) never writes sector 0"), "turbo msg ${e6.message}")
        check(sim6.erased.isEmpty() && sim6.rebootSeen, "turbo gate must fire before any erase")

        // sector 0 unchanged: link check reads 0x2000 bytes back from the first unchanged sector (0), then writes
        val sim7 = SimLoaderSerial(flash.copyOf())
        runWrite(sim7, image, verify = true, forceFull = false, turbo = true)
        check(sim7.reads.sumOf { it.second } == 0x2000 + 0 && sim7.reads.first().first == 0, "turbo link check reads ${sim7.reads.take(2)} total ${sim7.reads.sumOf { it.second }}")
        check(sim7.flash.contentEquals(image), "turbo write result")

        // link check failure (a corrupted read that the 8-bit frame checksum cannot catch): nothing erased
        val sim8 = SimLoaderSerial(flash.copyOf())
        sim8.readCorruptAddr = 0x1234
        val e8 = expectThrows("turbo link check", IllegalStateException::class.java) { runWrite(sim8, image, verify = true, forceFull = false, turbo = true) }
        check(e8.message!!.startsWith("Turbo link check failed: byte 0x1234 read 0x"), "turbo link msg ${e8.message}")
        check(e8.message!!.endsWith("-- nothing erased; write at High."), "turbo link msg tail ${e8.message}")
        check(sim8.erased.isEmpty(), "link check failure must not erase anything")
    } finally {
        Log = savedLog
    }
}

fun main() {
    testChecksumUnsupported()
    testChecksumRev1()
    testChecksumRev2()
    testChecksumRev2EmptyRegion()
    testChecksum2002()
    testChecksumBuildFromScratch()
    println("Edc15Checksum: ok")

    testHelpers()
    testLoaderPatching()
    testEepromInfo()
    println("Edc15VM helpers / loader patching / EEPROM info: ok")

    testReadFlashRange()
    testWritePerSector()
    println("Edc15VM sector-loader protocol (simulated loader): ok")
    println("Edc15VmSelfTest: ALL OK")
}
