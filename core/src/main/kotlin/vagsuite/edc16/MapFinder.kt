package vagsuite.edc16

import vagsuite.map.CellFormat
import vagsuite.map.MapDefinition

/**
 * Propozycja tablicy znalezionej w pliku.
 *
 * To jest propozycja, nie rozpoznanie. Wyszukiwarka nie wie, czym jest znaleziona tablica, i nigdy nie
 * przypisuje nazw — nazwanie mapy wymaga pliku DAMOS/A2L albo wiedzy o konkretnej wersji oprogramowania.
 * Wyszukiwarka odpowiada wyłącznie na pytanie „gdzie w tym pliku leży coś, co ma kształt mapy".
 */
class MapCandidate(
    val address: Int,
    val columns: Int,
    val rows: Int,
    val cell: CellFormat,
    val xAxisAddress: Int,
    val yAxisAddress: Int,
    val why: String,
) {
    val cellCount: Int get() = columns * rows

    /** Definicja z roboczą nazwą od adresu — do otwarcia w edytorze albo zapisania do pliku definicji. */
    fun toDefinition(): MapDefinition = MapDefinition(
        name = (if (rows > 1) "Tablica " else "Krzywa ") + "%X".format(address),
        address = address,
        columns = columns,
        rows = rows,
        cell = cell,
        xAxisAddress = xAxisAddress,
        yAxisAddress = yAxisAddress,
        category = "Znalezione w pliku",
    )
}

/**
 * Szukanie tablic w pliku EDC16 bez pliku definicji.
 *
 * Jak to działa: mapy w sterownikach Boscha leżą obok swoich osi, a oś to ciąg wartości rosnących monotonicznie
 * (obroty, obciążenie, temperatura). Wyszukiwarka znajduje takie ciągi, a potem sprawdza, co leży zaraz za nimi:
 * dwie osie obok siebie, a po nich blok o długości będącej ich iloczynem, to kształt tablicy dwuwymiarowej;
 * jedna oś, a po niej tyle samo wartości, to kształt krzywej.
 *
 * Czego ta metoda NIE daje: nazw, jednostek ani przeliczników — ich w pliku nie ma, siedzą w pliku DAMOS/A2L.
 * Daje też fałszywe trafienia, bo każdy rosnący ciąg bajtów wygląda jak oś. Dlatego wynik jest listą propozycji
 * do obejrzenia w edytorze, a nie gotowym zestawem map.
 */
object Edc16MapFinder {
    /**
     * @param minAxis najkrótsza oś, którą bierzemy pod uwagę.
     * @param maxAxis najdłuższa oś; dłuższe rosnące ciągi to zwykle nie osie, tylko tablice przeliczeniowe.
     * @param limit maksymalna liczba zwracanych propozycji.
     */
    fun find(
        image: ByteArray,
        cell: CellFormat = CellFormat.Edc16Word,
        from: Int = 0,
        to: Int = image.size,
        minAxis: Int = 6,
        maxAxis: Int = 32,
        limit: Int = 400,
    ): List<MapCandidate> {
        val w = cell.bytes
        val start = maxOf(0, from)
        val end = minOf(image.size, to)
        if (end - start < minAxis * w * 2) return emptyList()

        // 1. rosnące ciągi = kandydaci na osie
        val axes = ArrayList<IntArray>()           // [adres, długość]
        var i = start
        while (i + w <= end) {
            var n = 1
            val first = cell.readRaw(image, i)
            var prev = first
            var p = i + w
            while (p + w <= end && n < maxAxis) {
                val v = cell.readRaw(image, p)
                if (v <= prev) break
                // Reguła ciągłości: oś ma gładki przebieg, więc kolejny krok nie bywa wielokrotnie większy ani
                // wielokrotnie mniejszy od dotychczasowych. Bez tego rosnący ciąg osi wchłania początek danych,
                // gdy dane też przez chwilę rosną, i wymiary tablicy wychodzą błędne. Próg jest luźny
                // (ośmiokrotność), bo osie bywają nierównomierne — gęstsze przy niskich obrotach niż przy wysokich.
                if (n >= 3) {
                    val avg = (prev - first) / (n - 1)
                    val step = v - prev
                    if (avg > 0 && (step > 8 * avg || 8 * step < avg)) break
                }
                prev = v
                n++
                p += w
            }
            if (n >= minAxis) {
                // Wypełnienie przed osią: gdy ciąg zaczyna się wartością równą tej, która leży tuż przed nim,
                // to jego pierwszy element należy jeszcze do płaskiego obszaru (zwykle zer), a nie do osi.
                // Bez tego oś robi się o jeden punkt za długa, a wtedy cała tablica ma o kolumnę za dużo.
                // Odwrotna pomyłka też jest możliwa — oś naprawdę zaczynająca się od zera tuż za wypełnieniem
                // straci pierwszy punkt — ale wypełnienie zdarza się znacznie częściej, a jedno i drugie widać
                // w edytorze po wartościach osi.
                var axisAt = i
                var axisLen = n
                if (axisLen > minAxis && axisAt - w >= start && cell.readRaw(image, axisAt - w) == first) {
                    axisAt += w
                    axisLen--
                }
                axes.add(intArrayOf(axisAt, axisLen))
                i = p                                // ciągi się nie nakładają
            } else {
                i += w
            }
        }

        // 2. co leży zaraz za osią
        val out = ArrayList<MapCandidate>()
        for (a in axes.indices) {
            if (out.size >= limit) break
            val (xAddr, xLen) = a.let { axes[it][0] to axes[it][1] }
            val afterX = xAddr + xLen * w
            val next = axes.getOrNull(a + 1)
            if (next != null && next[0] == afterX) {
                // dwie osie obok siebie, a za nimi blok xLen * yLen
                val yAddr = next[0]
                val yLen = next[1]
                val dataAt = yAddr + yLen * w
                val bytes = xLen.toLong() * yLen * w
                if (dataAt.toLong() + bytes <= end) {
                    out.add(
                        MapCandidate(
                            dataAt, xLen, yLen, cell, xAddr, yAddr,
                            "dwie rosn\u0105ce osie (" + xLen + " \u00D7 " + yLen + ") i zaraz za nimi blok tej wielko\u015Bci",
                        ),
                    )
                    continue
                }
            }
            // jedna oś, a za nią tyle samo wartości
            val bytes = xLen.toLong() * w
            if (afterX.toLong() + bytes <= end) {
                out.add(
                    MapCandidate(
                        afterX, xLen, 1, cell, xAddr, 0,
                        "rosn\u0105ca o\u015B d\u0142ugo\u015Bci " + xLen + " i zaraz za ni\u0105 tyle samo warto\u015Bci",
                    ),
                )
            }
        }
        return out
    }
}
