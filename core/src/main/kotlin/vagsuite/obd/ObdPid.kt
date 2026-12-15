package vagsuite.obd

import java.util.Locale

/**
 * Jeden parametr generycznego OBD-II (tryb 01) wraz ze wzorem przeliczającym bajty odpowiedzi na wartość.
 *
 * Wzory pochodzą z normy SAE J1979 / ISO 15031-5 — są publiczne i identyczne u każdego producenta, bo na tym
 * polega generyczne OBD-II. To zarazem jego ograniczenie: są tu wyłącznie wielkości związane z emisją, a nie
 * firmowe bloki pomiarowe VAG-a (te chodzą po KW1281 i wymagają kabla KKL).
 *
 * @param pid numer parametru w trybie 01.
 * @param bytes ile bajtów danych niesie odpowiedź.
 * @param name nazwa po polsku — tu, a nie w interfejsie, bo nazwy parametrów OBD-II są znormalizowane i
 *   niezmienne, inaczej niż etykiety bloków VAG-a.
 */
class ObdPid(
    val pid: Int,
    val bytes: Int,
    val name: String,
    val unit: String,
    private val formula: (IntArray) -> Double,
) {
    /** Wartość z bajtów danych odpowiedzi (bez bajtów trybu i numeru parametru). */
    fun value(data: IntArray): Double = formula(data)

    /** „01 0C” — żądanie tego parametru. */
    val request: String get() = String.format(Locale.ROOT, "01%02X", pid)

    val code: String get() = String.format(Locale.ROOT, "%02X", pid)
}

/**
 * Katalog parametrów trybu 01, ograniczony do tych, które mają sens na silniku wysokoprężnym grupy VAG i są
 * faktycznie zestandaryzowane.
 *
 * Czego tu celowo nie ma: wielkości, które w aucie są, ale w generycznym OBD-II nie — ciśnienia w szynie,
 * dawki, kąta wtrysku, korekt wtryskiwaczy. Te są w firmowych blokach pomiarowych i dostępne tylko przez KKL.
 */
object ObdPids {

    private fun a(d: IntArray) = d[0]
    private fun ab(d: IntArray) = (d[0] shl 8) or d[1]

    val All: List<ObdPid> = listOf(
        ObdPid(0x04, 1, "Obliczone obciążenie silnika", "%") { a(it) * 100.0 / 255.0 },
        ObdPid(0x05, 1, "Temperatura płynu chłodzącego", "°C") { a(it) - 40.0 },
        ObdPid(0x0A, 1, "Ciśnienie paliwa", "kPa") { a(it) * 3.0 },
        ObdPid(0x0B, 1, "Ciśnienie w kolektorze", "kPa") { a(it).toDouble() },
        ObdPid(0x0C, 2, "Obroty silnika", "1/min") { ab(it) / 4.0 },
        ObdPid(0x0D, 1, "Prędkość pojazdu", "km/h") { a(it).toDouble() },
        ObdPid(0x0E, 1, "Kąt wyprzedzenia zapłonu", "°") { a(it) / 2.0 - 64.0 },
        ObdPid(0x0F, 1, "Temperatura powietrza dolotowego", "°C") { a(it) - 40.0 },
        ObdPid(0x10, 2, "Masowy przepływ powietrza", "g/s") { ab(it) / 100.0 },
        ObdPid(0x11, 1, "Położenie przepustnicy", "%") { a(it) * 100.0 / 255.0 },
        ObdPid(0x1F, 2, "Czas pracy od rozruchu", "s") { ab(it).toDouble() },
        ObdPid(0x21, 2, "Przebieg z zapaloną kontrolką", "km") { ab(it).toDouble() },
        ObdPid(0x2F, 1, "Poziom paliwa", "%") { a(it) * 100.0 / 255.0 },
        ObdPid(0x31, 2, "Przebieg od skasowania błędów", "km") { ab(it).toDouble() },
        ObdPid(0x33, 1, "Ciśnienie atmosferyczne", "kPa") { a(it).toDouble() },
        ObdPid(0x42, 2, "Napięcie zasilania sterownika", "V") { ab(it) / 1000.0 },
        ObdPid(0x43, 2, "Obciążenie bezwzględne", "%") { ab(it) * 100.0 / 255.0 },
        ObdPid(0x46, 1, "Temperatura otoczenia", "°C") { a(it) - 40.0 },
        ObdPid(0x5C, 1, "Temperatura oleju", "°C") { a(it) - 40.0 },
        ObdPid(0x5E, 2, "Zużycie paliwa", "l/h") { ab(it) / 20.0 },
        ObdPid(0x62, 1, "Moment obrotowy, wartość rzeczywista", "%") { a(it) - 125.0 },
    )

    fun byPid(pid: Int): ObdPid? = All.firstOrNull { it.pid == pid }

    /**
     * Parametry, które sterownik zgłosił jako obsługiwane.
     *
     * Mapa obsługiwanych parametrów przychodzi w odpowiedziach na 0100, 0120, 0140… — każda to 32 bity, po
     * jednym na kolejny numer, i najstarszy bit odpowiada numerowi o jeden większemu od pytanego. Ostatni bit
     * każdej mapy mówi, czy warto pytać o kolejną. Dzięki temu nie trzeba odpytywać wszystkiego po kolei i
     * pokazywać parametrów, których w aucie nie ma.
     */
    fun supported(bitmaps: Map<Int, Long>): List<ObdPid> {
        val out = ArrayList<ObdPid>()
        for ((base, bits) in bitmaps) {
            for (i in 0 until 32) {
                // Bit 31 (najstarszy) dotyczy parametru base+1, bit 0 — parametru base+32.
                if ((bits shr (31 - i)) and 1L == 1L) byPid(base + i + 1)?.let { out.add(it) }
            }
        }
        return out.distinctBy { it.pid }.sortedBy { it.pid }
    }

    /** Numery map obsługiwanych parametrów, o które w ogóle warto pytać. */
    val SupportBases = listOf(0x00, 0x20, 0x40, 0x60)
}
