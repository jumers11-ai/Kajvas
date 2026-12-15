package vagsuite.patch

import vagsuite.util.asciiString
import vagsuite.util.hex4
import vagsuite.util.u8
import java.security.MessageDigest
import java.util.Locale

/**
 * The EDC15P program families the patches support (rea-edc15p deliverables/inventaire_familles_edc15p.md).
 * The patches are written for the 038906019EP program (SW 1037362631): their RAM addresses and code offsets are EP ones.
 * A Platform translates them for another program: [Platform.r] for a RAM / DPP0 address, [Platform.c] for a file offset of code.
 *
 *  - EP family (F1, 45 versions): program code equal to the EP apart from the ident strings, the checksums and the block
 *    0x16B50-0x17FF9 (shifted by 0x10, no patch point): identity.
 *  - LA family (F2, 36 versions: 038906019LA KG KJ LC LJ LM MS NA..NT PA PB, 045906019B*, CA): program code equal in
 *    the 36 versions apart from the ident strings and the checksums. Every address below was found by aligning the EP and
 *    the LA 1037368941 programs (rea-edc15p tools/xmap2.py: 87.6 % of the instructions aligned) and checked by disassembling
 *    both sides at each patch point (notes Phase 6).
 *  - KE family (F8, 7 versions: 038906019KE KH KB KP BH, LA SW 1037366587) and HQ family (F6, 7 versions 1.9 TDI:
 *    038906019HQ HR HT AG FS JM): one program code per family, ported the same way (notes Phase 7).
 *
 * A platform is recognised by its SW number and the MD5 of its KW1281 driver (hooks excluded).
 * The number of codeblocks varies (1, 2 or 3; an unused codeblock is 0xC3 filler).
 *
 * All images are 512 KB byte arrays in FILE order (the bytes as read from the .bin / the ECU flash).
 * "ArgumentException" of the C# is [IllegalArgumentException] here.
 */
object Edc15pFamily {
    const val SwOffset = 0x10046

    class Platform {
        var Name: String = ""
        /** SW number, part number: each entry is `[sw, part]` (C# `string[,] Versions`). */
        var Versions: Array<Array<String>> = emptyArray()
        var DriverRanges: Array<IntArray> = emptyArray()
        var DriverFingerprint: String = ""
        /** Raw boost (g11.3 variable) to mbar, from the KW1281 scaling of the measuring group. */
        var BoostMbarPerBit: Double = 0.0
        /** Codeblock window offset of the SVBL boost limiter word. */
        var SvblOffset: Int = 0
        /** File offset of the fast diag group routine (in a 0xC3 filler run). */
        var GroupCode: Int = 0
        /** Checksum type V4.1 2002: on every original of the family it verifies, while V4.1 does not (Tools.UpdateChecksum). */
        var Checksum2002: Boolean = false
        private val ramMap = HashMap<Int, Int>()
        private val codeMap = HashMap<Int, Int>()
        var Identity: Boolean = false

        fun ram(vararg pairs: Int) { var i = 0; while (i < pairs.size) { ramMap[pairs[i]] = pairs[i + 1]; i += 2 } }
        fun code(vararg pairs: Int) { var i = 0; while (i < pairs.size) { codeMap[pairs[i]] = pairs[i + 1]; i += 2 } }

        /** This program's RAM (or DPP0 codeblock) address for the EP one; IllegalArgumentException when not mapped. */
        fun r(ep: Int): Int {
            if (Identity) return ep
            val v = ramMap[ep]
            if (v != null) return v
            throw IllegalArgumentException("0x" + hex4(ep) + " (038906019EP address) has no known equivalent in the " + Name + " program")
        }

        /** Whether [r] (ep) is known. */
        fun hasRam(ep: Int): Boolean = Identity || ramMap.containsKey(ep)

        /** This program's file offset for the EP code offset; IllegalArgumentException when not mapped. */
        fun c(ep: Int): Int {
            if (Identity) return ep
            val v = codeMap[ep]
            if (v != null) return v
            throw IllegalArgumentException("code 0x" + String.format(Locale.ROOT, "%05X", ep) + " (038906019EP) has no known equivalent in the " + Name + " program")
        }

        private val bits = HashMap<Int, Int>()

        /** EP bit (word, bit number) -> this program's bit, when the bit number changes too. */
        fun bit(epWord: Int, epBit: Int, word: Int, bit: Int) { bits[(epWord shl 4) or epBit] = (word shl 4) or bit }

        /** BSET (opLow 0x0F) / BCLR (opLow 0x0E) of the EP bit epWord.epBit: { bit << 4 | opLow, bitoff }. */
        fun bitOp(opLow: Int, epWord: Int, epBit: Int): ByteArray {
            val wb = bits[(epWord shl 4) or epBit] ?: ((r(epWord) shl 4) or epBit)
            return byteArrayOf((((wb and 0xF) shl 4) or opLow).toByte(), (((wb shr 4) - 0xFD00) / 2).toByte())
        }
    }

    val EP: Platform
    val LA: Platform
    val KE: Platform
    val HQ: Platform
    val Platforms: Array<Platform>

    init {
        EP = Platform()
        EP.Name = "038906019EP"
        EP.Identity = true
        EP.Versions = arrayOf(
                arrayOf("1037351908", "038906019GG"), arrayOf("1037362173", "038906019ER"), arrayOf("1037362174", "038906019FN"), arrayOf("1037362175", "038906019CF"),
                arrayOf("1037362470", "038906019FE"), arrayOf("1037362471", "038906019FG"), arrayOf("1037362484", "038906019FK"), arrayOf("1037362614", "038906019FP"),
                arrayOf("1037362631", "038906019EP"), arrayOf("1037362632", "038906019EQ"), arrayOf("1037362633", "038906019EN"), arrayOf("1037362684", "038906019FE"),
                arrayOf("1037362701", "038906019EN"), arrayOf("1037362702", "038906019GQ"), arrayOf("1037362704", "038906019ER"), arrayOf("1037362705", "038906019FP"),
                arrayOf("1037362706", "038906019FE"), arrayOf("1037362707", "038906019FK"), arrayOf("1037362796", "038906019FG"), arrayOf("1037362845", "038906019CK"),
                arrayOf("1037362894", "038906019GL"), arrayOf("1037363142", "038906019HJ"), arrayOf("1037363166", "038906019AT"), arrayOf("1037363170", "038906019HK"),
                arrayOf("1037363171", "038906019HH"), arrayOf("1037363212", "038906019GS"), arrayOf("1037363213", "038906019GQ"), arrayOf("1037363228", "038906019FT"),
                arrayOf("1037363230", "038906019JL"), arrayOf("1037363556", "038906019DQ"), arrayOf("1037363696", "038906019DL"), arrayOf("1037363698", "038906019DE"),
                arrayOf("1037363709", "038906019DD"), arrayOf("1037363740", "038906019FP"), arrayOf("1037363955", "038906019MQ"), arrayOf("1037366047", "038906019JQ"),
                arrayOf("1037366049", "038906019JP"), arrayOf("1037366202", "038906019FH"), arrayOf("1037366203", "038906019AT"), arrayOf("1037366272", "038906019HJ"),
                arrayOf("1037366273", "038906019FT"), arrayOf("1037366661", "038906019HH"), arrayOf("1037366929", "038906019GQ"), arrayOf("1037366946", "038906019GS"),
                arrayOf("1037367003", "038906019LP") )
        EP.DriverRanges = arrayOf(intArrayOf( 0x29680, 0x296A2 ), intArrayOf( 0x296A6, 0x29700 ), intArrayOf( 0x312C0, 0x3141E ), intArrayOf( 0x31422, 0x314A0 ))
        EP.DriverFingerprint = "d63cc2778622fffc108cddd457084f84"
        EP.BoostMbarPerBit = 1.00269            // g11.3: type 0x08, a = 117, k = 857
        EP.SvblOffset = 0x1C84
        EP.GroupCode = 0x49D40

        LA = Platform()
        LA.Name = "038906019LA"
        LA.Versions = arrayOf(
                arrayOf("1037367361", "045906019BA"), arrayOf("1037368175", "045906019BF"), arrayOf("1037368177", "045906019BG"), arrayOf("1037368178", "045906019BM"),
                arrayOf("1037368183", "038906019LC"), arrayOf("1037368194", "045906019BH"), arrayOf("1037368406", "038906019LA"), arrayOf("1037368577", "038906019KJ"),
                arrayOf("1037368578", "038906019KG"), arrayOf("1037368726", "038906019KJ"), arrayOf("1037368941", "038906019LA"), arrayOf("1037369570", "038906019LM"),
                arrayOf("1037369953", "038906019LJ"), arrayOf("1037369971", "038906019NF"), arrayOf("1037370445", "038906019LJ"), arrayOf("1037370651", "038906019MS"),
                arrayOf("1037371258", "038906019NE"), arrayOf("1037371260", "038906019ND"), arrayOf("1037371263", "038906019NA"), arrayOf("1037371274", "038906019NC"),
                arrayOf("1037371530", "038906019NJ"), arrayOf("1037372304", "038906019NF"), arrayOf("1037375021", "045906019BN"), arrayOf("1037375541", "045906019CA"),
                arrayOf("1037375965", "038906019NL"), arrayOf("1037375968", "045906019BT"), arrayOf("1037376317", "045906019BP"), arrayOf("1037377186", "038906019NL"),
                arrayOf("1037377261", "045906019BR"), arrayOf("1037377262", "045906019BQ"), arrayOf("1037378317", "038906019PB"), arrayOf("1037378813", "038906019NT"),
                arrayOf("1037378832", "045906019BP"), arrayOf("1037378836", "045906019CA"), arrayOf("1037378959", "038906019PA"), arrayOf("1037386363", "038906019NS") )
        LA.DriverRanges = arrayOf(intArrayOf( 0x2A7F0, 0x2A812 ), intArrayOf( 0x2A816, 0x2A870 ), intArrayOf( 0x31AC4, 0x31C22 ), intArrayOf( 0x31C26, 0x31CA4 ))
        LA.DriverFingerprint = "b53a57a828750e6baae4dbe11a5db01f"
        LA.BoostMbarPerBit = 0.9996             // g11.3: type 0x08, a = 120, k = 833
        LA.SvblOffset = 0x1D48                  // suite SVBL sequence one (D2 00 FC 03 ...) + 16
        LA.GroupCode = 0x4AA00                  // 0xC3 run 0x4A904-0x4BFFA (0x49D40 is code in LA)
        LA.Checksum2002 = true
        LA.ram(

            // measuring values (group table of codeblock 1: same slot, type and id)
            0xF94A, 0xF94A, 0xF944, 0xF944, 0xC5E6, 0xC602, 0xC19E, 0xC1AE, 0xC1B8, 0xC1C8, 0xC5BE, 0xC5DA, 0xD92C, 0xD92A,
            0xC270, 0xC27E, 0xC1AE, 0xC1BE, 0xC19C, 0xC1AC, 0xC034, 0xC038, 0xC032, 0xC036, 0xC57E, 0xC59A,
            // injection: quantity (C4BE, its copy C5A4), start of injection before / after the clamp
            0xC4BE, 0xC4DA, 0xC5A4, 0xC5C0, 0xC4B8, 0xC4D4, 0xF93E, 0xF93E,
            // N75 override, clutch, brake, CAN rpm byte
            0xC536, 0xC552, 0xC361, 0xC375, 0xC364, 0xC378, 0xCB1A, 0xCAFC,
            // patch RAM: no direct reference in either program (gaps D52C-D6CE EP, D53C-D6DE LA, D538-D6DA KE, D52C-D6CE HQ)
            0xD650, 0xD650, 0xD651, 0xD651, 0xD654, 0xD654, 0xD656, 0xD656, 0xD658, 0xD658, 0xD65A, 0xD65A,
            0xD65C, 0xD65C, 0xD660, 0xD660, 0xD662, 0xD662, 0xD664, 0xD664, 0xD666, 0xD666, 0xD668, 0xD668, 0xD66A, 0xD66A, 0xD66C, 0xD66C, 0xD66E, 0xD66E, 0xD670, 0xD670, 0xD672, 0xD672,
            // KW1281 driver and application (driver RAM +0x0A)
            0xCF5E, 0xCF9A, 0xCF62, 0xCF9E, 0xE3FA, 0xE404, 0xE3FE, 0xE408, 0xE3FF, 0xE409, 0xE402, 0xE40C, 0xE4AC, 0xE4B6,
            0xE558, 0xE562, 0xE562, 0xE56C, 0xE564, 0xE56E, 0xE568, 0xE572, 0xE569, 0xE573, 0xE56B, 0xE575, 0xE57E, 0xE588,
            0xE57F, 0xE589, 0xF956, 0xF956, 0xF978, 0xF978, 0xF97D, 0xF97D, 0xC296, 0xC2A6, 0xC4F0, 0xC50C, 0xFD50, 0xFD54,
            // codeblock (DPP0): KW1281 timing table pointer, codeblock id byte
            0x13EA, 0x140A, 0x1C4C, 0x1CE6)
        LA.code(

            0x14764, 0x14784, 0x47030, 0x4715C, 0x46ECA, 0x46FF6,                     // multimap, start of injection, NLS hooks
            0x296A2, 0x2A812, 0x296A6, 0x2A816, 0x296F4, 0x2A864,                     // KW1281 group handler: hook, back, epilogue
            0x3141E, 0x31C22, 0x31422, 0x31C26, 0x3140A, 0x31C0E, 0x3149C, 0x31CA0,   // TX state 5, end of block, common exit
            0x3009E, 0x308A2, 0x301B6, 0x309BA, 0x30ED2, 0x316D6, 0x314E4, 0x31CE8,   // MOV S0BG,#0x33
            0x1A000, 0x1A000, 0x1A200, 0x1A200, 0x1A280, 0x1A280, 0x4BF00, 0x4BF00)  // routine areas (0xC3 in both)

        // F8 (7 versions, 23 files): program close to the LA one (same LA boost scaling and RAM layout up to 0xC600),
        // KW1281 driver at the EP offsets with its RAM shifted by +6 and the TX busy bit FD50.3 -> FD52.11.
        KE = Platform()
        KE.Name = "038906019KE"
        KE.Versions = arrayOf(
                arrayOf("1037366292", "038906019KH"), arrayOf("1037366297", "038906019KE"), arrayOf("1037366299", "038906019KB"), arrayOf("1037366587", "038906019LA"),
                arrayOf("1037366689", "038906019BH"), arrayOf("1037366912", "038906019KP"), arrayOf("1037369546", "038906019BH") )
        KE.DriverRanges = arrayOf(intArrayOf( 0x2A11C, 0x2A13E ), intArrayOf( 0x2A142, 0x2A19C ), intArrayOf( 0x312C0, 0x3141E ), intArrayOf( 0x31422, 0x314A0 ))
        KE.DriverFingerprint = "e34f88b065112758d06fa4e931fb4287"
        KE.BoostMbarPerBit = 0.9996             // g11.3: type 0x08, a = 120, k = 833
        KE.SvblOffset = 0x1D1A
        KE.GroupCode = 0x4AA00                  // 0xC3 run 0x49E24-0x4BFFA
        KE.Checksum2002 = true
        KE.ram(

            0xF94A, 0xF94A, 0xF944, 0xF944, 0xC5E6, 0xC5FA, 0xC19E, 0xC1A8, 0xC1B8, 0xC1C2, 0xC5BE, 0xC5D2, 0xD92C, 0xD92A,
            0xC270, 0xC278, 0xC1AE, 0xC1B8, 0xC19C, 0xC1A6, 0xC034, 0xC038, 0xC032, 0xC036, 0xC57E, 0xC592,
            0xC4BE, 0xC4D2, 0xC5A4, 0xC5B8, 0xC4B8, 0xC4CC, 0xF93E, 0xF93E,
            0xC536, 0xC54A, 0xC361, 0xC36E, 0xC364, 0xC371, 0xCB1A, 0xCAFA,
            0xD650, 0xD650, 0xD651, 0xD651, 0xD654, 0xD654, 0xD656, 0xD656, 0xD658, 0xD658, 0xD65A, 0xD65A,
            0xD65C, 0xD65C, 0xD660, 0xD660, 0xD662, 0xD662, 0xD664, 0xD664, 0xD666, 0xD666, 0xD668, 0xD668, 0xD66A, 0xD66A, 0xD66C, 0xD66C, 0xD66E, 0xD66E, 0xD670, 0xD670, 0xD672, 0xD672,
            0xCF5E, 0xCF84, 0xCF62, 0xCF88, 0xE3FA, 0xE400, 0xE3FE, 0xE404, 0xE3FF, 0xE405, 0xE402, 0xE408, 0xE4AC, 0xE4B2,
            0xE558, 0xE55E, 0xE562, 0xE568, 0xE564, 0xE56A, 0xE568, 0xE56E, 0xE569, 0xE56F, 0xE56B, 0xE571, 0xE57E, 0xE584,
            0xE57F, 0xE585, 0xF956, 0xF956, 0xF978, 0xF978, 0xF97D, 0xF97D, 0xC296, 0xC2A0, 0xC4F0, 0xC504,
            0x13EA, 0x13FC, 0x1C4C, 0x1CB8)
        KE.bit(0xFD50, 3, 0xFD52, 11)
        KE.code(

            0x14764, 0x14784, 0x47030, 0x46A4C, 0x46ECA, 0x468E6,
            0x296A2, 0x2A13E, 0x296A6, 0x2A142, 0x296F4, 0x2A190,
            0x3141E, 0x3141E, 0x31422, 0x31422, 0x3140A, 0x3140A, 0x3149C, 0x3149C,
            0x3009E, 0x3009E, 0x301B6, 0x301B6, 0x30ED2, 0x30ED2, 0x314E4, 0x314E4,
            0x1A000, 0x1A000, 0x1A200, 0x1A200, 0x1A280, 0x1A280, 0x4BF00, 0x4BF00)

        // F6 (7 versions 1.9 TDI, 22 files; the 045906019 AL / AP / AQ 1.4 TDI share the program but are not listed): program
        // close to the EP one (97.2 % aligned), KW1281 driver RAM +2, boost shown with formula 0x12 (0.04 x 255 x 980 / 10000).
        HQ = Platform()
        HQ.Name = "038906019HQ"
        HQ.Versions = arrayOf(
                arrayOf("1037351915", "038906019HQ"), arrayOf("1037351990", "038906019AG"), arrayOf("1037362602", "038906019FS"), arrayOf("1037363220", "038906019JM"),
                arrayOf("1037363252", "038906019HQ"), arrayOf("1037363697", "038906019HT"), arrayOf("1037366017", "038906019HR") )
        HQ.DriverRanges = arrayOf(intArrayOf( 0x296BE, 0x296E0 ), intArrayOf( 0x296E4, 0x2973E ), intArrayOf( 0x312C0, 0x3141E ), intArrayOf( 0x31422, 0x314A0 ))
        HQ.DriverFingerprint = "181c163df47d80424f7fe9ee5c0b549f"
        HQ.BoostMbarPerBit = 0.9996             // g11.3: type 0x12, a = 255, k = 980
        HQ.SvblOffset = 0x1CB2
        HQ.GroupCode = 0x4AA00                  // 0xC3 run 0x4A904-0x4BFFA
        HQ.Checksum2002 = true
        HQ.ram(

            0xF94A, 0xF94A, 0xF944, 0xF944, 0xC5E6, 0xC5EE, 0xC19E, 0xC1A0, 0xC1B8, 0xC1BA, 0xC5BE, 0xC5C6, 0xD92C, 0xD92C,
            0xC270, 0xC270, 0xC1AE, 0xC1B0, 0xC19C, 0xC19E, 0xC034, 0xC034, 0xC032, 0xC032, 0xC57E, 0xC586,
            0xC4BE, 0xC4C6, 0xC5A4, 0xC5AC, 0xC4B8, 0xC4C0, 0xF93E, 0xF93E,
            0xC536, 0xC53E, 0xC361, 0xC364, 0xC364, 0xC367, 0xCB1A, 0xCAFA,
            0xD650, 0xD650, 0xD651, 0xD651, 0xD654, 0xD654, 0xD656, 0xD656, 0xD658, 0xD658, 0xD65A, 0xD65A,
            0xD65C, 0xD65C, 0xD660, 0xD660, 0xD662, 0xD662, 0xD664, 0xD664, 0xD666, 0xD666, 0xD668, 0xD668, 0xD66A, 0xD66A, 0xD66C, 0xD66C, 0xD66E, 0xD66E, 0xD670, 0xD670, 0xD672, 0xD672,
            0xCF5E, 0xCF4A, 0xCF62, 0xCF4E, 0xE3FA, 0xE3FC, 0xE3FE, 0xE400, 0xE3FF, 0xE401, 0xE402, 0xE404, 0xE4AC, 0xE4AE,
            0xE558, 0xE55A, 0xE562, 0xE564, 0xE564, 0xE566, 0xE568, 0xE56A, 0xE569, 0xE56B, 0xE56B, 0xE56D, 0xE57E, 0xE580,
            0xE57F, 0xE581, 0xF956, 0xF956, 0xF978, 0xF978, 0xF97D, 0xF97D, 0xC296, 0xC298, 0xC4F0, 0xC4F8, 0xFD50, 0xFD50,
            0x13EA, 0x13EC, 0x1C4C, 0x1C54)
        HQ.code(

            0x14764, 0x14776, 0x47030, 0x4708C, 0x46ECA, 0x46F26,
            0x296A2, 0x296E0, 0x296A6, 0x296E4, 0x296F4, 0x29732,
            0x3141E, 0x3141E, 0x31422, 0x31422, 0x3140A, 0x3140A, 0x3149C, 0x3149C,
            0x3009E, 0x3009E, 0x301B6, 0x301B6, 0x30ED2, 0x30ED2, 0x314E4, 0x314E4,
            0x1A000, 0x1A000, 0x1A200, 0x1A200, 0x1A280, 0x1A280, 0x4BF00, 0x4BF00)

        Platforms = arrayOf(EP, LA, KE, HQ)
    }

    /** Codeblock DPP0 windows (file) of pages 34 / 38 / 3C; the leading page is window - 0x4000. */
    val Windows: IntArray = intArrayOf(0x50000, 0x60000, 0x70000)
    val Pages: IntArray = intArrayOf(0x34, 0x38, 0x3C)
    private const val IdPointer = 0x1002                      // DPP0 word: address of the codeblock number byte (VAGEDCSuite "codeblock n")

    class CodeBlock { var Window: Int = 0; var Page: Int = 0; var Id: Int = 0 }

    fun swOf(file: ByteArray): String = asciiString(file, SwOffset, 10)

    private fun partOf(p: Platform, sw: String): String? {
        for (i in p.Versions.indices) if (p.Versions[i][0] == sw) return p.Versions[i][1]
        return null
    }

    /** "038906019EP SW 1037362631" style label, or null for another software. */
    fun label(file: ByteArray): String? {
        if (file.size != 0x80000) return null
        val sw = swOf(file)
        for (p in Platforms) {
            val pn = partOf(p, sw)
            if (pn != null) return "$pn SW $sw"
        }
        return null
    }

    private fun fingerprint(file: ByteArray, ranges: Array<IntArray>): String {
        val md = MessageDigest.getInstance("MD5")
        for (r in ranges) md.update(file, r[0], r[1] - r[0])
        val h = md.digest()
        val hex = StringBuilder()
        for (b in h) hex.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
        return hex.toString()
    }

    /** The platform of a supported 512 KB software, or IllegalArgumentException with the reason. */
    fun of(file: ByteArray): Platform {
        if (file.size != 0x80000) throw IllegalArgumentException("not a 512 KB EDC15 file")
        val sw = swOf(file)
        for (p in Platforms) {
            if (partOf(p, sw) == null) continue
            if (fingerprint(file, p.DriverRanges) != p.DriverFingerprint)
                throw IllegalArgumentException("software " + sw + ": the KW1281 driver code differs from the " + p.Name + " one")
            return p
        }
        throw IllegalArgumentException("software " + sw + " is not supported: the patches know the 038906019EP family (EP, HJ, HK, HH, AT, "
            + "FE, FG, FP, GQ...), the 038906019LA family (LA, KG, KJ, LC, LJ, LM, MS, NA..NT, PA, PB, 045906019B*, CA), the 038906019KE family "
            + "(KE, KH, KB, KP, BH, LA SW 1037366587) and the 038906019HQ family (HQ, HR, HT, AG, FS, JM), see the docs")
    }

    /** [of] (file), or null instead of the exception. */
    fun tryOf(file: ByteArray): Platform? {
        return try { of(file) } catch (e: IllegalArgumentException) { null }
    }

    /** Throws IllegalArgumentException unless the file is a supported software (see [of]). */
    fun check(file: ByteArray) { of(file) }

    /** A codeblock whose leading page starts with 0xC3 filler is unused. */
    fun empty(file: ByteArray, window: Int): Boolean {
        val start = window - 0x4000
        for (i in 0 until 0x100) if (file.u8(start + i) != 0xC3) return false
        return true
    }

    /** The used codeblocks, in page order. Id = the byte at [window + 0x1002] (0x1C4C in the EP, 0x1CE6 in the LA). */
    fun codeBlocks(file: ByteArray): MutableList<CodeBlock> {
        val l = ArrayList<CodeBlock>()
        for (i in Windows.indices) {
            if (empty(file, Windows[i])) continue
            val c = CodeBlock()
            val id = file.u8(Windows[i] + IdPointer) or (file.u8(Windows[i] + IdPointer + 1) shl 8)
            c.Window = Windows[i]; c.Page = Pages[i]; c.Id = if (id < 0x4000) file.u8(Windows[i] + id) else 0
            l.add(c)
        }
        return l
    }
}
