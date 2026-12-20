package vagsuite.map

/**
 * Jak komórka mapy leży w pliku: ile zajmuje bajtów, w jakiej kolejności i jak jest znakowana.
 *
 * Po co to w ogóle: EDC15 stoi na C167, który jest little-endian, a EDC16 na MPC5xx (PowerPC), który jest
 * big-endian. Ta sama tablica odczytana z odwrotną kolejnością bajtów daje wartości bez sensu, a ZAPISANA
 * odwrotnie psuje plik. Dlatego kolejność bajtów jest cechą mapy, a nie założeniem edytora.
 */
enum class SignRule {
    /** Bez znaku: 0x00..0xFF albo 0x0000..0xFFFF. */
    Unsigned,

    /** Uzupełnienie do dwóch: górna połowa zakresu jest ujemna. */
    TwosComplement,

    /**
     * Reguła odziedziczona po oryginalnym edytorze EDC15: ujemne dopiero powyżej 0xF000, więc 0x8000..0xF000
     * zostaje dodatnie. To nie jest poprawne uzupełnienie do dwóch, ale tak pokazuje wartości narzędzie, z
     * którego ten edytor pochodzi, i mapy EDC15 są czytane tak od początku.
     */
    Edc15Legacy,
}

/**
 * @param bytes szerokość komórki w bajtach: 1 albo 2.
 * @param bigEndian czy starszy bajt leży pierwszy (MPC5xx: tak, C167: nie). Dla komórek jednobajtowych bez znaczenia.
 * @param sign jak interpretować górną połowę zakresu.
 */
data class CellFormat(
    val bytes: Int,
    val bigEndian: Boolean,
    val sign: SignRule,
) {
    init {
        require(bytes == 1 || bytes == 2) { "szerokość komórki to 1 albo 2 bajty, nie $bytes" }
    }

    /** Największa wartość, jaka mieści się w komórce (do walidacji wpisu szesnastkowego). */
    val rawMax: Int get() = if (bytes == 1) 0xFF else 0xFFFF

    /** Surowa wartość spod [at], bez stosowania znaku. Poza plikiem: 0. */
    fun readRaw(image: ByteArray, at: Int): Int {
        if (at < 0 || at + bytes > image.size) return 0
        val a = image[at].toInt() and 0xFF
        if (bytes == 1) return a
        val b = image[at + 1].toInt() and 0xFF
        return if (bigEndian) (a shl 8) or b else (b shl 8) or a
    }

    /** Wartość spod [at] ze znakiem wedle [sign]. */
    fun read(image: ByteArray, at: Int): Int = applySign(readRaw(image, at))

    /** Znak nałożony na surową wartość. */
    fun applySign(raw: Int): Int = when (sign) {
        SignRule.Unsigned -> raw
        SignRule.TwosComplement ->
            if (bytes == 1) (if (raw > 0x7F) raw - 0x100 else raw)
            else (if (raw > 0x7FFF) raw - 0x10000 else raw)
        SignRule.Edc15Legacy ->
            if (bytes == 1) (if (raw > 0xF0) raw - 0x100 else raw)
            else (if (raw > 0xF000) raw - 0x10000 else raw)
    }

    /** Zapisuje [value] do [out] od pozycji [at], obcinając do szerokości komórki. */
    fun write(out: ByteArray, at: Int, value: Int) {
        if (bytes == 1) {
            out[at] = (value and 0xFF).toByte()
            return
        }
        val v = value and 0xFFFF
        if (bigEndian) {
            out[at] = ((v shr 8) and 0xFF).toByte()
            out[at + 1] = (v and 0xFF).toByte()
        } else {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
        }
    }

    companion object {
        /** EDC15 (C167): słowo 16-bitowe little-endian ze starą regułą znaku. Domyślny format edytora. */
        val Edc15 = CellFormat(2, false, SignRule.Edc15Legacy)

        /** EDC16 (MPC5xx): słowo 16-bitowe big-endian bez znaku — najczęstszy format map w tych sterownikach. */
        val Edc16Word = CellFormat(2, true, SignRule.Unsigned)

        /** EDC16: słowo 16-bitowe big-endian ze znakiem (np. korekty, które mogą być ujemne). */
        val Edc16WordSigned = CellFormat(2, true, SignRule.TwosComplement)

        /** EDC16: komórka jednobajtowa bez znaku. */
        val Edc16Byte = CellFormat(1, false, SignRule.Unsigned)

        /** EDC16: komórka jednobajtowa ze znakiem. */
        val Edc16ByteSigned = CellFormat(1, false, SignRule.TwosComplement)

        /** Nazwa formatu w pliku definicji map; null, gdy nazwa jest nieznana. */
        fun parse(text: String): CellFormat? = when (text.trim().lowercase()) {
            "u8", "byte", "uint8" -> Edc16Byte
            "s8", "int8" -> Edc16ByteSigned
            "u16be", "word", "uint16be" -> Edc16Word
            "s16be", "int16be" -> Edc16WordSigned
            "u16le", "uint16le" -> CellFormat(2, false, SignRule.Unsigned)
            "s16le", "int16le" -> CellFormat(2, false, SignRule.TwosComplement)
            "edc15" -> Edc15
            else -> null
        }
    }

    /** Nazwa formatu taka, jaką przyjmuje [parse]. */
    val label: String
        get() = when {
            this == Edc15 -> "edc15"
            bytes == 1 && sign == SignRule.Unsigned -> "u8"
            bytes == 1 -> "s8"
            bigEndian && sign == SignRule.Unsigned -> "u16be"
            bigEndian -> "s16be"
            sign == SignRule.Unsigned -> "u16le"
            else -> "s16le"
        }
}
