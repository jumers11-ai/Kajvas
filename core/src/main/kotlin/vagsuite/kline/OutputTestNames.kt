package vagsuite.kline

/**
 * Nazwy wyjść, które sterownik podaje w teście elementów wykonawczych.
 *
 * Tabele pochodzą z projektu kw1281test (MIT, Greg Menounos), tłumaczone na polski; patrz NOTICE.md. Kod wyjścia
 * to numer podzespołu w układzie VAG zapisany szesnastkowo (0x04F1 = 01265), więc nieznany kod pokazujemy jako
 * ten numer, a nie zgadujemy nazwy.
 */
object OutputTestNames {
    /** Kod, którym sterownik oznacza koniec listy testów — to nie jest element wykonawczy. */
    const val EndCode = 0x04AB

    /** KW1281: test zegarów (wskaźniki, kontrolki, gong). */
    private val cluster: Map<Int, String> = mapOf(
        0x0296 to "Obrotomierz",
        0x0295 to "Wskaźnik temperatury cieczy",
        0x0298 to "Wskaźnik paliwa",
        0x0297 to "Prędkościomierz",
        0x031E to "Test segmentów wyświetlacza",
        0x0272 to "Kontrolka świec żarowych",
        0x02F2 to "Ostrzeżenie: temperatura cieczy",
        0x02F3 to "Ostrzeżenie: ciśnienie oleju",
        0x01F5 to "Ostrzeżenie: poziom oleju",
        0x0416 to "Ostrzeżenie: klocki hamulcowe",
        0x043B to "Ostrzeżenie: płyn do spryskiwaczy",
        0x043A to "Ostrzeżenie: rezerwa paliwa",
        0x01F6 to "Ostrzeżenie: immobilizer",
        0x0417 to "Ostrzeżenie: hamulce",
        0x0299 to "Ostrzeżenie: pasy bezpieczeństwa",
        0x029A to "Gong",
        0x03FF to "Dzwonek",
    )

    /** EDC15 i EDC16: wyjścia silnika (zawory, przekaźniki, kontrolki). */
    private val engine: Map<Int, String> = mapOf(
        0x0243 to "Zawór N75 (regulacja doładowania)",
        0x0270 to "Odłączenie sprężarki klimatyzacji",
        0x0272 to "Kontrolka świec żarowych / diagnostyczna",
        0x02EE to "Kontrolka usterki silnika (K83)",
        0x0403 to "Zawór EGR",
        0x0404 to "Stopień końcowy EGR",
        0x0480 to "Sterowanie wentylatorem 1",
        0x04A9 to "Przekaźnik grzałki cieczy, niska moc",
        0x04AA to "Przekaźnik grzałki cieczy, wysoka moc",
        0x04D5 to "Zawór odcinający paliwo (N109 / ELAB)",
        0x04EE to "Zawór N75 (regulacja doładowania)",
        0x04F1 to "Zawór EGR",
        0x04F2 to "Przekaźnik świec żarowych (J52)",
        0x04F5 to "Elektrozawór przyspieszenia wtrysku (N108)",
        0x0684 to "Sterownik świec żarowych",
        0x09E6 to "Sterowanie wentylatorem 1",
        0x09E8 to "Zawór obejścia chłodnicy EGR",
        0x1495 to "Zawór obejścia chłodnicy EGR",
        0x1586 to "Moment silnika (wyjście CAN)",
        0x1616 to "Kontrolka świec żarowych",
        0x162D to "Kontrolka filtra cząstek stałych",
        0x1690 to "Kontrolka silnika (check engine)",
        0x1937 to "Przekaźnik wzbudzenia alternatora",
        0x3003 to "Przekaźnik grzałki cieczy, niska moc",
        0x3005 to "Przekaźnik grzałki cieczy, wysoka moc",
        0x3100 to "Przepustnica dolotu",
        0x3372 to "Siłownik zmiennych wirów",
        0x42AC to "Sterownik świec żarowych",
        0x46B4 to "Kontrolka silnika (check engine)",
        0x4808 to "Siłownik zmiennych wirów",
        0x4C64 to "Przepustnica dolotu",
    )

    /** Nazwa wyjścia, albo null, gdy kod jest nieznany. Kody obu tabel się nie powtarzają, więc kod sam wybiera. */
    fun name(code: Int): String? = cluster[code] ?: engine[code]

    /** Numer VAG: kod szesnastkowy odczytany jako liczba dziesiętna pięciocyfrowa, jak w dokumentacji. */
    fun vagNumber(code: Int): String = String.format(java.util.Locale.ROOT, "%05d", code)

    /** Opis do wyświetlenia: nazwa z numerem VAG, albo sam numer, gdy nazwy nie znamy. */
    fun label(code: Int): String {
        val n = name(code)
        return if (n != null) "$n (VAG ${vagNumber(code)})" else "Wyjście o numerze VAG ${vagNumber(code)}"
    }
}
