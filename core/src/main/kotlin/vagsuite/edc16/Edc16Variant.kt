package vagsuite.edc16

/**
 * Warianty Bosch EDC16 z grupy VAG, które ten edytor obsługuje.
 *
 * Rozmiar flasha jest tu najważniejszą liczbą, bo pomylenie wariantu kończy się zabitym sterownikiem: U1 ma
 * 1 MB, a U31 i U34 po 2 MB. Dlatego plik wczytany do edytora jest sprawdzany pod kątem rozmiaru, zanim
 * cokolwiek się w nim pokaże.
 *
 * Dane sprzętowe pochodzą z tablic producentów narzędzi (KT200, Diag-Prof) i zgadzają się między źródłami;
 * procesor podany jest zakresem, bo w obrębie jednego wariantu spotyka się kilka odmian MPC5xx.
 */
enum class Edc16Variant(
    val label: String,
    val flashBytes: Int,
    val mcu: String,
    val eeprom: String,
) {
    U1("EDC16U1", 1 shl 20, "MPC555 / MPC556", "95320"),
    U31("EDC16U31", 2 shl 20, "MPC563 / MPC564", "95320"),
    U34("EDC16U34", 2 shl 20, "MPC561 / MPC562", "95320"),
    ;

    /** Czy plik o takim rozmiarze pasuje do tego wariantu. */
    fun fits(size: Int): Boolean = size == flashBytes

    val flashLabel: String get() = (flashBytes / (1 shl 20)).toString() + " MB"
}

/**
 * Co udało się ustalić o pliku.
 *
 * @param variant wariant, gdy da się go wskazać jednoznacznie.
 * @param candidates warianty pasujące do rozmiaru pliku, gdy pewności nie ma (2 MB to U31 albo U34).
 * @param certain czy wariant wynika z napisu w pliku, a nie tylko z jego rozmiaru.
 * @param sizeProblem opis niezgodności rozmiaru; null, gdy rozmiar pasuje do czegokolwiek.
 */
class Edc16Detection(
    val variant: Edc16Variant?,
    val candidates: List<Edc16Variant>,
    val certain: Boolean,
    val identText: String,
    val sizeProblem: String?,
) {
    val label: String
        get() = when {
            sizeProblem != null -> sizeProblem
            variant != null && certain -> variant.label + " (" + variant.flashLabel + ")"
            variant != null -> variant.label + " (" + variant.flashLabel + ") \u2014 z rozmiaru pliku, nie z napisu"
            candidates.isNotEmpty() ->
                "EDC16, rozmiar pasuje do: " + candidates.joinToString(" albo ") { it.label } +
                    " \u2014 wariantu nie da si\u0119 rozstrzygn\u0105\u0107 samym rozmiarem"
            else -> "nie rozpoznano"
        }
}

object Edc16Detect {
    /** Napisy wariantów, których szukamy w pliku. Dłuższe najpierw, żeby „EDC16U31" nie dopasowało się jako „EDC16U1". */
    private val Names = listOf(
        "EDC16U34" to Edc16Variant.U34,
        "EDC16U31" to Edc16Variant.U31,
        "EDC16U1" to Edc16Variant.U1,
    )

    /**
     * Rozpoznaje wariant: najpierw po napisie w pliku, a gdy go nie ma — po rozmiarze.
     *
     * Rozmiar sam w sobie nie rozróżnia U31 od U34, bo oba mają 2 MB. W takim wypadku zwracane są oba i to
     * użytkownik musi wskazać właściwy, bo tylko on widzi sterownik.
     */
    fun detect(image: ByteArray): Edc16Detection {
        val text = asciiOf(image)
        var found: Edc16Variant? = null
        var ident = ""
        for ((needle, v) in Names) {
            val at = text.indexOf(needle)
            if (at >= 0) {
                found = v
                ident = needle
                break
            }
        }
        val bySize = Edc16Variant.entries.filter { it.fits(image.size) }
        val sizeProblem = if (bySize.isEmpty()) {
            "Plik ma " + image.size + " B. \u017Baden obs\u0142ugiwany wariant EDC16 nie ma takiego rozmiaru " +
                "(EDC16U1 = 1 MB, EDC16U31 i EDC16U34 = 2 MB), wi\u0119c to nie jest pe\u0142ny odczyt flasha " +
                "jednego z nich."
        } else null

        if (found != null && sizeProblem == null && !found.fits(image.size)) {
            return Edc16Detection(
                null, bySize, false, ident,
                "W pliku jest napis " + ident + ", ale plik ma " + image.size + " B, a " + found.label +
                    " ma " + found.flashLabel + ". Rozmiar nie zgadza si\u0119 z napisem \u2014 nie ruszaj tego " +
                    "pliku, dop\u00F3ki nie b\u0119dzie wiadomo, sk\u0105d pochodzi.",
            )
        }
        return when {
            found != null -> Edc16Detection(found, bySize, true, ident, sizeProblem)
            bySize.size == 1 -> Edc16Detection(bySize[0], bySize, false, "", sizeProblem)
            else -> Edc16Detection(null, bySize, false, "", sizeProblem)
        }
    }

    /** Czy plik w ogóle wygląda na odczyt EDC16 (rozmiar albo napis). */
    fun looksLikeEdc16(image: ByteArray): Boolean {
        val d = detect(image)
        return d.certain || d.candidates.isNotEmpty()
    }

    /** Drukowalne znaki pliku jako tekst, do szukania napisów identyfikacyjnych. */
    private fun asciiOf(image: ByteArray): String {
        val sb = StringBuilder(image.size)
        for (b in image) {
            val c = b.toInt() and 0xFF
            sb.append(if (c in 0x20..0x7E) c.toChar() else '\u0000')
        }
        return sb.toString()
    }
}
