package vagsuite.kline

/**
 * Presety adaptacji: nazwana lista „sterownik, kanał, wartość", np. ustawienia komfortu albo tempomatu.
 *
 * Numery kanałów i wartości zależą od modelu, rocznika i oprogramowania sterownika, więc aplikacja ich NIE ZGADUJE
 * i nie wozi własnych: preset pochodzi z pliku, który przygotował ktoś, kto sprawdził go na takim samochodzie
 * (instrukcja serwisowa, własne notatki). Preset tylko wypełnia pola ekranu adaptacji — wartość nadal przechodzi
 * zwykły test i zapis z potwierdzeniem.
 *
 * Format (jeden preset w wierszu, `#` zaczyna komentarz):
 *   preset=Nazwa; adres sterownika (szesnastkowo); kanał (0-255); wartość (0-65535); opis (opcjonalnie)
 */
object AdaptationPresets {

    class Preset(val name: String, val address: Int, val channel: Int, val value: Int, val note: String)

    class Parsed(val presets: List<Preset>, val problems: List<String>)

    fun parse(text: String): Parsed {
        val ok = ArrayList<Preset>()
        val bad = ArrayList<String>()
        text.lineSequence().forEachIndexed { i, raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            if (!line.startsWith("preset=", ignoreCase = true)) { bad += "wiersz ${i + 1}: oczekiwano preset=…"; return@forEachIndexed }
            val p = line.substringAfter('=').split(';').map { it.trim() }
            val addr = p.getOrNull(1)?.toIntOrNull(16)
            val ch = p.getOrNull(2)?.toIntOrNull()
            val v = p.getOrNull(3)?.toIntOrNull()
            when {
                p.size < 4 || p[0].isEmpty() -> bad += "wiersz ${i + 1}: oczekiwano nazwa; adres; kanał; wartość"
                addr == null || addr !in 0..255 -> bad += "wiersz ${i + 1}: zły adres sterownika"
                ch == null || ch !in 0..255 -> bad += "wiersz ${i + 1}: kanał poza 0–255"
                v == null || v !in 0..65535 -> bad += "wiersz ${i + 1}: wartość poza 0–65535"
                else -> ok += Preset(p[0], addr, ch, v, p.drop(4).joinToString(";"))
            }
        }
        return Parsed(ok, bad)
    }
}
