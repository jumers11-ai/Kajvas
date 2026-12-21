package vagsuite.session

import java.security.MessageDigest

/**
 * Łatka pliku opisana przez użytkownika: lista miejsc „adres; bajty oryginału; bajty po zmianie".
 *
 * Tak działa np. dodatek wielu zestawów map (przełączanie sprzęgłem i tempomatem albo hamulcem i gazem): kod
 * i adresy sygnałów zależą od wersji oprogramowania, więc narzędzie NIE wozi własnych bajtów. Opis łatki daje
 * ten, kto ją przygotował i sprawdził na ławie; narzędzie pilnuje, żeby trafiła tylko do właściwego pliku:
 *  - każdy fragment musi w pliku mieć DOKŁADNIE bajty oryginału (inaczej to nie ta wersja oprogramowania — odmowa),
 *  - plik już załatany jest rozpoznawany i nie jest łatany drugi raz,
 *  - całość to jeden krok cofania, a po niej poprawiane są sumy kontrolne (o ile ten typ pliku to wspiera),
 *  - raport zawiera skróty SHA-256 przed i po.
 *
 * Format opisu (tekst, jedna dyrektywa w wierszu, `#` zaczyna komentarz):
 *   name=Multimapa EDC15
 *   size=524288                    (opcjonalnie: wymagany rozmiar pliku)
 *   patch=1A2B3C;AABBCC;112233     (adres szesnastkowo; oryginał; nowe bajty — tej samej długości)
 */
class ImagePatch(val name: String, val requiredSize: Int?, val spots: List<Spot>) {

    class Spot(val address: Int, val original: ByteArray, val patched: ByteArray)

    enum class State { Original, Patched, Mismatch }

    class Report(
        val state: State,
        /** Co nie pasuje (puste, gdy [state] != Mismatch). */
        val problems: List<String>,
    )

    class Result(val changedBytes: Int, val sha256Before: String, val sha256After: String, val checksumsFixed: Boolean)

    /** Sprawdza plik bez zmieniania go. */
    fun check(image: ByteArray): Report {
        val problems = ArrayList<String>()
        requiredSize?.let { if (image.size != it) problems += "rozmiar pliku ${image.size} B, łatka jest dla $it B" }
        var orig = 0
        var patched = 0
        for (s in spots) {
            if (s.address < 0 || s.address + s.original.size > image.size) {
                problems += "adres %X poza plikiem".format(s.address); continue
            }
            val cur = image.copyOfRange(s.address, s.address + s.original.size)
            when {
                cur.contentEquals(s.original) -> orig++
                cur.contentEquals(s.patched) -> patched++
                else -> problems += "pod adresem %X są inne bajty niż w opisie łatki".format(s.address)
            }
        }
        if (problems.isNotEmpty()) return Report(State.Mismatch, problems)
        return when {
            orig == spots.size -> Report(State.Original, emptyList())
            patched == spots.size -> Report(State.Patched, emptyList())
            else -> Report(State.Mismatch, listOf("łatka jest zastosowana tylko częściowo ($patched z ${spots.size} miejsc)"))
        }
    }

    /**
     * Stosuje łatkę (jeden krok cofania) i poprawia sumy kontrolne, gdy ten typ pliku to wspiera.
     * Rzuca [IllegalStateException], gdy plik nie jest czystym oryginałem — wtedy nic nie jest zmieniane.
     */
    fun apply(session: FileSession): Result {
        val r = check(session.image)
        check(r.state == State.Original) {
            if (r.state == State.Patched) "Ta łatka jest już zastosowana." else r.problems.joinToString("; ")
        }
        val before = sha(session.image)
        session.mutate("Łatka: $name") { img -> for (s in spots) System.arraycopy(s.patched, 0, img, s.address, s.patched.size) }
        val fixed = session.supportsChecksumFix
        if (fixed) session.fixChecksums("Łatka: sumy kontrolne")
        return Result(spots.sumOf { it.patched.size }, before, sha(session.image), fixed)
    }

    /** Zdejmuje łatkę (z powrotem bajty oryginału). Działa tylko na pliku w pełni załatanym. */
    fun revert(session: FileSession): Result {
        val r = check(session.image)
        check(r.state == State.Patched) { if (r.state == State.Original) "Łatka nie jest zastosowana." else r.problems.joinToString("; ") }
        val before = sha(session.image)
        session.mutate("Zdjęcie łatki: $name") { img -> for (s in spots) System.arraycopy(s.original, 0, img, s.address, s.original.size) }
        val fixed = session.supportsChecksumFix
        if (fixed) session.fixChecksums("Zdjęcie łatki: sumy kontrolne")
        return Result(spots.sumOf { it.original.size }, before, sha(session.image), fixed)
    }

    companion object {
        fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        private fun hex(s: String, what: String): ByteArray {
            val t = s.trim().replace(" ", "")
            require(t.isNotEmpty() && t.length % 2 == 0 && t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "$what: to nie są bajty szesnastkowe" }
            return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        /** Czyta opis łatki; błąd w opisie to [IllegalArgumentException] z numerem wiersza. */
        fun parse(text: String): ImagePatch {
            var name = ""
            var size: Int? = null
            val spots = ArrayList<Spot>()
            text.lineSequence().forEachIndexed { i, raw ->
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) return@forEachIndexed
                val key = line.substringBefore('=', "").trim().lowercase()
                val v = line.substringAfter('=', "").trim()
                val at = "wiersz ${i + 1}"
                try {
                    when (key) {
                        "name" -> name = v
                        "size" -> size = v.toInt()
                        "patch" -> {
                            val p = v.split(';')
                            require(p.size == 3) { "oczekiwano adres;oryginał;nowe" }
                            val a = p[0].trim().toInt(16)
                            val o = hex(p[1], "oryginał"); val n = hex(p[2], "nowe bajty")
                            require(o.size == n.size) { "oryginał i nowe bajty mają różną długość" }
                            require(!o.contentEquals(n)) { "oryginał i nowe bajty są takie same" }
                            spots += Spot(a, o, n)
                        }
                        else -> throw IllegalArgumentException("nieznana dyrektywa „$key”")
                    }
                } catch (e: NumberFormatException) {
                    throw IllegalArgumentException("$at: zła liczba")
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("$at: ${e.message}")
                }
            }
            require(name.isNotBlank()) { "brak name=" }
            require(spots.isNotEmpty()) { "brak ani jednego patch=" }
            val sorted = spots.sortedBy { it.address }
            for (k in 1 until sorted.size) require(sorted[k].address >= sorted[k - 1].address + sorted[k - 1].original.size) { "miejsca łatki nachodzą na siebie" }
            return ImagePatch(name, size, spots)
        }
    }
}
