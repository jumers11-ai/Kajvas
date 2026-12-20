package vagsuite.map

/**
 * Wczytywanie definicji map z pliku tekstowego użytkownika.
 *
 * Format jest celowo prosty, żeby dało się go napisać ręcznie i wkleić z arkusza: jedna mapa w linii, pola
 * oddzielone średnikiem, puste pola i linie zaczynające się od `#` są pomijane.
 *
 *     # nazwa; adres hex; kolumny; wiersze; format; mnożnik; offset; jednostka; oś X hex; oś Y hex
 *     Dawka wtrysku; 1A2B40; 16; 16; u16be; 0.01; 0; mg/wtrysk; 1A2B00; 1A2B20
 *
 * Wymagane są cztery pierwsze pola. Formaty: u8, s8, u16be, s16be, u16le, s16le, edc15.
 *
 * Błędna linia nie przerywa wczytywania — trafia na listę [MapDefResult.problems] z numerem, żeby dało się ją
 * poprawić, zamiast zgadywać, co aplikacja z niej zrozumiała.
 */
class MapDefResult(
    val maps: List<MapDefinition>,
    val problems: List<String>,
) {
    val summary: String
        get() = when {
            maps.isEmpty() && problems.isEmpty() -> "Plik nie zawiera\u0142 \u017Cadnej definicji."
            maps.isEmpty() -> "Nie wczyta\u0142em \u017Cadnej mapy; b\u0142\u0119dnych linii: " + problems.size + "."
            problems.isEmpty() -> "Wczyta\u0142em " + maps.size + " definicji."
            else -> "Wczyta\u0142em " + maps.size + " definicji; b\u0142\u0119dnych linii: " + problems.size + "."
        }
}

object MapDefFile {
    /** Pola rozdzielamy średnikiem albo tabulatorem — tak, jak wychodzi z arkusza. */
    private val Split = Regex("[;\t]")

    fun parse(text: String, imageSize: Int = Int.MAX_VALUE): MapDefResult {
        val maps = ArrayList<MapDefinition>()
        val problems = ArrayList<String>()
        text.lineSequence().forEachIndexed { index, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val f = Split.split(line).map { it.trim() }
            val no = index + 1
            if (f.size < 4) {
                problems.add("Linia " + no + ": potrzebne s\u0105 co najmniej cztery pola (nazwa; adres; kolumny; wiersze).")
                return@forEachIndexed
            }
            val name = f[0]
            if (name.isEmpty()) {
                problems.add("Linia " + no + ": brak nazwy.")
                return@forEachIndexed
            }
            val address = hex(f[1])
            if (address == null) {
                problems.add("Linia " + no + ": \u201E" + f[1] + "\u201D to nie jest adres szesnastkowy.")
                return@forEachIndexed
            }
            val columns = f[2].toIntOrNull()
            val rows = f[3].toIntOrNull()
            if (columns == null || rows == null || columns <= 0 || rows <= 0) {
                problems.add("Linia " + no + ": liczba kolumn i wierszy musi by\u0107 dodatnia.")
                return@forEachIndexed
            }
            val fmtText = f.getOrNull(4).orEmpty()
            val cell = if (fmtText.isBlank()) CellFormat.Edc16Word else CellFormat.parse(fmtText)
            if (cell == null) {
                problems.add(
                    "Linia " + no + ": nieznany format \u201E" + fmtText +
                        "\u201D. Dost\u0119pne: u8, s8, u16be, s16be, u16le, s16le, edc15.",
                )
                return@forEachIndexed
            }
            val factor = num(f.getOrNull(5), 1.0)
            val offset = num(f.getOrNull(6), 0.0)
            if (factor == null || offset == null) {
                problems.add("Linia " + no + ": mno\u017Cnik i offset musz\u0105 by\u0107 liczbami.")
                return@forEachIndexed
            }
            val def = MapDefinition(
                name = name,
                address = address,
                columns = columns,
                rows = rows,
                cell = cell,
                factor = factor,
                offset = offset,
                unit = f.getOrNull(7).orEmpty(),
                xAxisAddress = hex(f.getOrNull(8).orEmpty()) ?: 0,
                yAxisAddress = hex(f.getOrNull(9).orEmpty()) ?: 0,
            )
            if (!def.fitsIn(imageSize)) {
                problems.add(
                    "Linia " + no + " (" + name + "): mapa spod " + f[1] + " o " + def.lengthBytes +
                        " B nie mie\u015Bci si\u0119 w pliku o rozmiarze " + imageSize + " B.",
                )
                return@forEachIndexed
            }
            maps.add(def)
        }
        return MapDefResult(maps, problems)
    }

    /** Zapis definicji z powrotem do tekstu — tym samym formatem, który czyta [parse]. */
    fun write(maps: List<MapDefinition>): String {
        val sb = StringBuilder()
        sb.append("# nazwa; adres hex; kolumny; wiersze; format; mno\u017Cnik; offset; jednostka; o\u015B X hex; o\u015B Y hex\n")
        for (m in maps) sb.append(m.toLine()).append('\n')
        return sb.toString()
    }

    private fun hex(text: String): Int? {
        val t = text.trim().removePrefix("0x").removePrefix("0X")
        if (t.isEmpty() || t.length > 8) return null
        val v = t.toLongOrNull(16) ?: return null
        if (v < 0 || v > Int.MAX_VALUE) return null
        return v.toInt()
    }

    private fun num(text: String?, fallback: Double): Double? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return fallback
        return t.replace(',', '.').toDoubleOrNull()
    }
}
