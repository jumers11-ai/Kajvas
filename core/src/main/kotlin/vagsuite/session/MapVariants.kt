package vagsuite.session

import java.security.MessageDigest
import java.util.TreeMap

/**
 * Warianty zestawu map w jednym pliku: zapamiętany stan wszystkich map pliku pod nazwą („seryjny", „eco", „sport"),
 * do przełączania, porównywania i zapisu między uruchomieniami.
 *
 * Wariant to kopia bajtów w obszarach wszystkich map, które edytor zna w chwili zapisu. Zastosowanie wariantu
 * wpisuje te bajty z powrotem jednym krokiem cofania — więc cofnięcie wraca do stanu sprzed przełączenia.
 *
 * Czym to NIE jest: łatką do sterownika. Przełączanie między zestawami w samym sterowniku (sprzęgło i tempomat,
 * hamulec i gaz) wymaga kodu w oprogramowaniu; to jest przełączanie WARIANTÓW PLIKU, żeby miesiąc później wiedzieć,
 * co było czym i móc do tego wrócić.
 *
 * Wariant należy do konkretnego pliku wyjściowego: [origin] to skrót SHA-256 bajtów, w jakich plik został otwarty.
 * Zapis wariantów z innego pliku (albo zmienionego innym narzędziem) jest odrzucany, bo ich bajty trafiłyby pod
 * adresy, które w tamtym pliku znaczą co innego.
 */
class MapVariants(private val session: FileSession) {

    /** Obszar bajtów wariantu: adres początku i zawartość. Obszary jednego wariantu nie nachodzą na siebie. */
    class Variant(val name: String, val regions: TreeMap<Int, ByteArray>) {
        val bytes: Int get() = regions.values.sumOf { it.size }

        /** Bajty z zakresu [start, start+length), albo null, gdy wariant nie ma całego zakresu. */
        fun slice(start: Int, length: Int): ByteArray? {
            val e = regions.floorEntry(start) ?: return null
            val off = start - e.key
            if (off < 0 || off + length > e.value.size) return null
            return e.value.copyOfRange(off, off + length)
        }
    }

    /** Wynik porównania dla jednej mapy. */
    class MapDiff(val name: String, val address: Int, val length: Int, val changedBytes: Int)

    private val map = LinkedHashMap<String, Variant>()

    val names: List<String> get() = map.keys.toList()
    operator fun get(name: String): Variant? = map[name]
    fun has(name: String): Boolean = map.containsKey(name)

    /** Skrót pliku wyjściowego; patrz opis klasy. */
    val origin: String = sha256(session.original)

    /**
     * Obszary map, które edytor zna teraz, scalone tak, by się nie nakładały (osie leżą często wewnątrz innych
     * map) i przycięte do pliku. Wariant bez tego miałby ten sam bajt w dwóch miejscach i zastosowanie wpisywałoby
     * go dwa razy.
     */
    fun currentRegions(): List<IntRange> {
        val size = session.image.size
        val raw = session.parse.symbols
            .filter { it.Length > 0 }
            .map { it.Flash_start_address.toInt() to it.Length }
            .filter { (a, l) -> a >= 0 && a.toLong() + l <= size }
            .sortedBy { it.first }
        val out = ArrayList<IntRange>()
        for ((a, l) in raw) {
            val end = a + l - 1
            val last = out.lastOrNull()
            if (last != null && a <= last.last + 1) {
                if (end > last.last) out[out.size - 1] = last.first..end
            } else out.add(a..end)
        }
        return out
    }

    /**
     * Zapamiętuje bieżący stan map pod [name]; istniejący wariant o tej nazwie jest zastępowany.
     *
     * @return liczba zapamiętanych bajtów, albo 0, gdy edytor nie zna żadnej mapy (niczego nie zapisano).
     */
    fun capture(name: String): Int {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Nazwa wariantu nie może być pusta." }
        val regions = TreeMap<Int, ByteArray>()
        for (r in currentRegions()) regions[r.first] = session.image.copyOfRange(r.first, r.last + 1)
        if (regions.isEmpty()) return 0
        val v = Variant(clean, regions)
        map[clean] = v
        return v.bytes
    }

    fun remove(name: String): Boolean = map.remove(name) != null

    /**
     * Wpisuje wariant do pliku jako jeden krok cofania.
     *
     * @return liczba bajtów, które się zmieniły; 0, gdy plik już był w tym stanie albo wariantu nie ma.
     */
    fun apply(name: String): Int {
        val v = map[name] ?: return 0
        val before = session.image.copyOf()
        session.mutate("Wariant map: $name") { img ->
            for ((a, bytes) in v.regions) {
                if (a >= 0 && a.toLong() + bytes.size <= img.size) System.arraycopy(bytes, 0, img, a, bytes.size)
            }
        }
        var changed = 0
        for (i in before.indices) if (before[i] != session.image[i]) changed++
        return changed
    }

    /**
     * Które mapy różnią się między dwoma stanami: nazwa wariantu albo null = bieżący stan pliku. Mapy, których
     * któryś ze stanów w ogóle nie obejmuje, są pomijane — nie ma z czym porównać.
     */
    fun diff(a: String?, b: String?): List<MapDiff> {
        fun bytesOf(who: String?, start: Int, len: Int): ByteArray? =
            if (who == null) session.image.copyOfRange(start, start + len) else map[who]?.slice(start, len)
        val out = ArrayList<MapDiff>()
        val seen = HashSet<String>()
        for (s in session.parse.symbols) {
            val start = s.Flash_start_address.toInt()
            val len = s.Length
            if (len <= 0 || start < 0 || start.toLong() + len > session.image.size) continue
            if (!seen.add(s.Varname + "@" + start)) continue
            val x = bytesOf(a, start, len) ?: continue
            val y = bytesOf(b, start, len) ?: continue
            var changed = 0
            for (i in x.indices) if (x[i] != y[i]) changed++
            if (changed > 0) out.add(MapDiff(s.Varname, start, len, changed))
        }
        return out
    }

    // ------------------------------------------------------------------------------ zapis do tekstu

    /** Tekst do zapisu na dysk. Szesnastkowo, bo plik ma być czytelny dla człowieka i bezpieczny do wklejania. */
    fun toText(): String {
        val sb = StringBuilder()
        sb.append("# VAG Anything Tool: warianty map\n")
        sb.append("origin=").append(origin).append('\n')
        sb.append("size=").append(session.original.size).append('\n')
        for (v in map.values) {
            sb.append("variant=").append(v.name.replace('\n', ' ')).append('\n')
            for ((a, bytes) in v.regions) {
                sb.append("region=").append(String.format("%X", a)).append(';')
                for (b in bytes) sb.append(String.format("%02X", b.toInt() and 0xFF))
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    /**
     * Wczytuje warianty z tekstu ([toText]). Zwraca liczbę wczytanych wariantów.
     *
     * @throws IllegalArgumentException gdy tekst pochodzi z innego pliku albo jest uszkodzony — nic nie jest
     *   wtedy wczytane (częściowy wczytany zestaw byłby gorszy niż żaden).
     */
    fun loadText(text: String): Int {
        var origin: String? = null
        var size = -1
        val loaded = LinkedHashMap<String, Variant>()
        var current: Variant? = null
        for ((i, raw) in text.lineSequence().withIndex()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            require(eq > 0) { "Linia ${i + 1}: oczekiwano pola klucz=wartość." }
            val key = line.substring(0, eq)
            val value = line.substring(eq + 1)
            when (key) {
                "origin" -> origin = value
                "size" -> size = value.toIntOrNull() ?: throw IllegalArgumentException("Linia ${i + 1}: rozmiar nie jest liczbą.")
                "variant" -> {
                    require(value.isNotBlank()) { "Linia ${i + 1}: wariant bez nazwy." }
                    val v = Variant(value.trim(), TreeMap())
                    loaded[v.name] = v
                    current = v
                }
                "region" -> {
                    val v = current ?: throw IllegalArgumentException("Linia ${i + 1}: obszar przed nazwą wariantu.")
                    val semi = value.indexOf(';')
                    require(semi > 0) { "Linia ${i + 1}: obszar bez adresu." }
                    val a = value.substring(0, semi).toIntOrNull(16)
                        ?: throw IllegalArgumentException("Linia ${i + 1}: adres nie jest szesnastkowy.")
                    val hex = value.substring(semi + 1)
                    require(hex.length % 2 == 0 && hex.isNotEmpty()) { "Linia ${i + 1}: dane obszaru mają zły rozmiar." }
                    val bytes = ByteArray(hex.length / 2)
                    for (k in bytes.indices) {
                        bytes[k] = (hex.substring(2 * k, 2 * k + 2).toIntOrNull(16)
                            ?: throw IllegalArgumentException("Linia ${i + 1}: dane obszaru nie są szesnastkowe.")).toByte()
                    }
                    require(a >= 0 && a.toLong() + bytes.size <= session.original.size) {
                        "Linia ${i + 1}: obszar wychodzi poza plik."
                    }
                    v.regions[a] = bytes
                }
                else -> throw IllegalArgumentException("Linia ${i + 1}: nieznane pole „$key”.")
            }
        }
        require(origin == this.origin && size == session.original.size) {
            "Te warianty pochodzą z innego pliku (albo ten plik został zmieniony poza aplikacją) — nie wczytuję ich."
        }
        for (v in loaded.values) map[v.name] = v
        return loaded.size
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { String.format("%02x", it.toInt() and 0xFF) }
}
