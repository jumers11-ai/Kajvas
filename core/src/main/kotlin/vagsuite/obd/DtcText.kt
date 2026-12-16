package vagsuite.obd

import java.util.Locale

/**
 * Opisy kodów usterek.
 *
 * Są tu DWA różne źródła i trzeba je rozróżniać, bo różnią się wiarygodnością:
 *
 * 1. **Kody OBD-II z zakresu znormalizowanego** (P0…, część P2… i P3…) — ich znaczenie definiuje norma
 *    SAE J2012 / ISO 15031-6 i jest jednakowe u każdego producenta. Te opisy są wpisane w aplikację.
 *
 * 2. **Kody spoza zakresu znormalizowanego** (P1…, część P3…, kody C/B/U producenta) oraz **pięciocyfrowe kody
 *    VAG-a** z protokołów KW1281 i KWP2000 — ich znaczenia norma nie definiuje. Aplikacja nie zawiera ich bazy i
 *    nie zgaduje: pokazuje sam kod, a opisy można **wczytać z własnego pliku** ([DtcLabels]).
 *
 * To rozróżnienie jest w aplikacji widoczne, bo zgadnięty opis usterki jest gorszy niż jego brak — na podstawie
 * opisu ktoś kupuje część.
 */
object DtcText {

    /**
     * Opis znormalizowanego kodu OBD-II, albo null.
     *
     * @param code kod w zapisie „P0101".
     */
    fun generic(code: String): String? = Generic[code.uppercase(Locale.ROOT)]

    /** Czy kod należy do zakresu, który norma w ogóle definiuje. */
    fun isGenericRange(code: String): Boolean {
        if (code.length < 5) return false
        val d1 = code[1]
        // Pierwsza cyfra 0 to zakres znormalizowany; 2 i 3 są znormalizowane tylko częściowo, 1 to zawsze
        // zakres producenta.
        return d1 == '0' || d1 == '2' || d1 == '3'
    }

    /**
     * Zdanie wyjaśniające, dlaczego opisu nie ma — zamiast pustego miejsca, które niczego nie tłumaczy.
     */
    fun missingReason(code: String): String =
        if (isGenericRange(code))
            "Kod z zakresu znormalizowanego, ale aplikacja nie zawiera jego opisu."
        else
            "Kod spoza normy — jego znaczenie ustala producent. Opis można wczytać z własnego pliku."

    /**
     * Opisy kodów znormalizowanych, po polsku.
     *
     * Dobór jest nastawiony na silniki wysokoprężne grupy VAG, ale kody są wspólne dla wszystkich marek.
     * Oznaczenia „A"/„B" i numery banków pochodzą z normy i opisują czujnik albo obwód, a nie konkretną część
     * w danym aucie — dlatego zostały zachowane zamiast tłumaczenia na nazwy podzespołów.
     */
    private val Generic: Map<String, String> = mapOf(
        // --- układ paliwowy i wtrysk
        "P0087" to "Ciśnienie w szynie paliwowej / układzie — za niskie",
        "P0088" to "Ciśnienie w szynie paliwowej / układzie — za wysokie",
        "P0089" to "Regulator ciśnienia paliwa — nieprawidłowe działanie",
        "P0090" to "Zawór dawkowania paliwa — obwód",
        "P0091" to "Zawór dawkowania paliwa — niski poziom sygnału",
        "P0092" to "Zawór dawkowania paliwa — wysoki poziom sygnału",
        "P0093" to "Układ paliwowy — wykryto duży wyciek",
        "P0094" to "Układ paliwowy — wykryto mały wyciek",
        "P0180" to "Czujnik temperatury paliwa A — obwód",
        "P0181" to "Czujnik temperatury paliwa A — zakres lub działanie",
        "P0182" to "Czujnik temperatury paliwa A — niski poziom sygnału",
        "P0183" to "Czujnik temperatury paliwa A — wysoki poziom sygnału",
        "P0190" to "Czujnik ciśnienia w szynie paliwowej — obwód",
        "P0191" to "Czujnik ciśnienia w szynie paliwowej — zakres lub działanie",
        "P0192" to "Czujnik ciśnienia w szynie paliwowej — niski poziom sygnału",
        "P0193" to "Czujnik ciśnienia w szynie paliwowej — wysoki poziom sygnału",
        "P0200" to "Wtryskiwacze — obwód sterowania",
        "P0201" to "Wtryskiwacz cylindra 1 — obwód",
        "P0202" to "Wtryskiwacz cylindra 2 — obwód",
        "P0203" to "Wtryskiwacz cylindra 3 — obwód",
        "P0204" to "Wtryskiwacz cylindra 4 — obwód",
        "P0205" to "Wtryskiwacz cylindra 5 — obwód",
        "P0206" to "Wtryskiwacz cylindra 6 — obwód",
        "P0215" to "Zawór odcinający paliwo — obwód",
        "P0216" to "Sterowanie kątem wtrysku — nieprawidłowe działanie",
        "P0217" to "Przegrzanie silnika",
        "P0219" to "Przekroczenie dopuszczalnych obrotów silnika",
        "P0251" to "Dawkowanie pompy wtryskowej A — nieprawidłowe działanie",
        "P0252" to "Dawkowanie pompy wtryskowej A — zakres lub działanie",
        "P0253" to "Dawkowanie pompy wtryskowej A — niski poziom sygnału",
        "P0254" to "Dawkowanie pompy wtryskowej A — wysoki poziom sygnału",
        "P0261" to "Wtryskiwacz cylindra 1 — niski poziom sygnału",
        "P0262" to "Wtryskiwacz cylindra 1 — wysoki poziom sygnału",
        "P0263" to "Cylinder 1 — bilans dawki / nieprawidłowy wkład",
        "P0264" to "Wtryskiwacz cylindra 2 — niski poziom sygnału",
        "P0265" to "Wtryskiwacz cylindra 2 — wysoki poziom sygnału",
        "P0266" to "Cylinder 2 — bilans dawki / nieprawidłowy wkład",
        "P0267" to "Wtryskiwacz cylindra 3 — niski poziom sygnału",
        "P0268" to "Wtryskiwacz cylindra 3 — wysoki poziom sygnału",
        "P0269" to "Cylinder 3 — bilans dawki / nieprawidłowy wkład",
        "P0270" to "Wtryskiwacz cylindra 4 — niski poziom sygnału",
        "P0271" to "Wtryskiwacz cylindra 4 — wysoki poziom sygnału",
        "P0272" to "Cylinder 4 — bilans dawki / nieprawidłowy wkład",
        "P0273" to "Wtryskiwacz cylindra 5 — niski poziom sygnału",
        "P0274" to "Wtryskiwacz cylindra 5 — wysoki poziom sygnału",
        "P0276" to "Wtryskiwacz cylindra 6 — niski poziom sygnału",
        "P0277" to "Wtryskiwacz cylindra 6 — wysoki poziom sygnału",

        // --- powietrze dolotowe, doładowanie
        "P0100" to "Przepływomierz powietrza — obwód",
        "P0101" to "Przepływomierz powietrza — zakres lub działanie",
        "P0102" to "Przepływomierz powietrza — niski poziom sygnału",
        "P0103" to "Przepływomierz powietrza — wysoki poziom sygnału",
        "P0104" to "Przepływomierz powietrza — sygnał nieustabilizowany",
        "P0105" to "Czujnik ciśnienia w kolektorze / atmosferycznego — obwód",
        "P0106" to "Czujnik ciśnienia w kolektorze / atmosferycznego — zakres lub działanie",
        "P0107" to "Czujnik ciśnienia w kolektorze / atmosferycznego — niski poziom sygnału",
        "P0108" to "Czujnik ciśnienia w kolektorze / atmosferycznego — wysoki poziom sygnału",
        "P0110" to "Czujnik temperatury powietrza dolotowego — obwód",
        "P0111" to "Czujnik temperatury powietrza dolotowego — zakres lub działanie",
        "P0112" to "Czujnik temperatury powietrza dolotowego — niski poziom sygnału",
        "P0113" to "Czujnik temperatury powietrza dolotowego — wysoki poziom sygnału",
        "P0234" to "Doładowanie — ciśnienie za wysokie",
        "P0235" to "Czujnik ciśnienia doładowania A — obwód",
        "P0236" to "Czujnik ciśnienia doładowania A — zakres lub działanie",
        "P0237" to "Czujnik ciśnienia doładowania A — niski poziom sygnału",
        "P0238" to "Czujnik ciśnienia doładowania A — wysoki poziom sygnału",
        "P0243" to "Zawór sterujący turbosprężarki A — obwód",
        "P0244" to "Zawór sterujący turbosprężarki A — zakres lub działanie",
        "P0245" to "Zawór sterujący turbosprężarki A — niski poziom sygnału",
        "P0246" to "Zawór sterujący turbosprężarki A — wysoki poziom sygnału",
        "P0299" to "Doładowanie — ciśnienie za niskie",
        "P2015" to "Czujnik położenia klap kolektora dolotowego — zakres lub działanie",
        "P2563" to "Czujnik położenia sterowania turbosprężarki — zakres lub działanie",
        "P2564" to "Czujnik ciśnienia doładowania B — niski poziom sygnału",

        // --- recyrkulacja spalin i oczyszczanie
        "P0400" to "Recyrkulacja spalin — przepływ",
        "P0401" to "Recyrkulacja spalin — przepływ za mały",
        "P0402" to "Recyrkulacja spalin — przepływ za duży",
        "P0403" to "Zawór recyrkulacji spalin — obwód",
        "P0404" to "Zawór recyrkulacji spalin — zakres lub działanie",
        "P0405" to "Czujnik położenia zaworu EGR A — niski poziom sygnału",
        "P0406" to "Czujnik położenia zaworu EGR A — wysoki poziom sygnału",
        "P0409" to "Czujnik recyrkulacji spalin A — obwód",
        "P0470" to "Czujnik ciśnienia spalin — obwód",
        "P0471" to "Czujnik ciśnienia spalin — zakres lub działanie",
        "P0472" to "Czujnik ciśnienia spalin — niski poziom sygnału",
        "P0473" to "Czujnik ciśnienia spalin — wysoki poziom sygnału",
        "P2002" to "Filtr cząstek stałych — skuteczność poniżej progu",
        "P2003" to "Filtr cząstek stałych — skuteczność poniżej progu (bank 2)",
        "P242F" to "Filtr cząstek stałych — zatkanie popiołem",
        "P2452" to "Czujnik różnicy ciśnień filtra cząstek — obwód",
        "P2453" to "Czujnik różnicy ciśnień filtra cząstek — zakres lub działanie",
        "P2454" to "Czujnik różnicy ciśnień filtra cząstek — niski poziom sygnału",
        "P2455" to "Czujnik różnicy ciśnień filtra cząstek — wysoki poziom sygnału",
        "P2463" to "Filtr cząstek stałych — nadmierne nagromadzenie sadzy",
        "P2080" to "Czujnik temperatury spalin 1 — zakres lub działanie",
        "P2084" to "Czujnik temperatury spalin 2 — zakres lub działanie",

        // --- chłodzenie, rozruch, świece żarowe
        "P0115" to "Czujnik temperatury płynu chłodzącego — obwód",
        "P0116" to "Czujnik temperatury płynu chłodzącego — zakres lub działanie",
        "P0117" to "Czujnik temperatury płynu chłodzącego — niski poziom sygnału",
        "P0118" to "Czujnik temperatury płynu chłodzącego — wysoki poziom sygnału",
        "P0128" to "Termostat — silnik nie osiąga temperatury roboczej",
        "P0380" to "Świece żarowe / nagrzewnica — obwód A",
        "P0381" to "Wskaźnik świec żarowych — obwód",
        "P0540" to "Nagrzewnica powietrza dolotowego A — obwód",
        "P0670" to "Moduł sterowania świec żarowych — obwód",
        "P0671" to "Świeca żarowa cylindra 1 — obwód",
        "P0672" to "Świeca żarowa cylindra 2 — obwód",
        "P0673" to "Świeca żarowa cylindra 3 — obwód",
        "P0674" to "Świeca żarowa cylindra 4 — obwód",

        // --- położenia wałów, wypadanie zapłonów
        "P0016" to "Położenie wału korbowego i rozrządu — niezgodność (bank 1, czujnik A)",
        "P0017" to "Położenie wału korbowego i rozrządu — niezgodność (bank 1, czujnik B)",
        "P0300" to "Wypadanie zapłonów — przypadkowe, wiele cylindrów",
        "P0301" to "Wypadanie zapłonów — cylinder 1",
        "P0302" to "Wypadanie zapłonów — cylinder 2",
        "P0303" to "Wypadanie zapłonów — cylinder 3",
        "P0304" to "Wypadanie zapłonów — cylinder 4",
        "P0305" to "Wypadanie zapłonów — cylinder 5",
        "P0306" to "Wypadanie zapłonów — cylinder 6",
        "P0335" to "Czujnik położenia wału korbowego A — obwód",
        "P0336" to "Czujnik położenia wału korbowego A — zakres lub działanie",
        "P0340" to "Czujnik położenia wałka rozrządu A — obwód",
        "P0341" to "Czujnik położenia wałka rozrządu A — zakres lub działanie",
        "P0321" to "Czujnik obrotów / położenia wału — zakres lub działanie",

        // --- pedał, przepustnica, prędkość
        "P0120" to "Czujnik położenia przepustnicy / pedału A — obwód",
        "P0121" to "Czujnik położenia przepustnicy / pedału A — zakres lub działanie",
        "P0122" to "Czujnik położenia przepustnicy / pedału A — niski poziom sygnału",
        "P0123" to "Czujnik położenia przepustnicy / pedału A — wysoki poziom sygnału",
        "P0500" to "Czujnik prędkości pojazdu A",
        "P0501" to "Czujnik prędkości pojazdu A — zakres lub działanie",
        "P0571" to "Wyłącznik świateł stopu A — obwód",
        "P2100" to "Napęd przepustnicy A — obwód",
        "P2101" to "Napęd przepustnicy A — zakres lub działanie",
        "P2122" to "Czujnik położenia pedału D — niski poziom sygnału",
        "P2123" to "Czujnik położenia pedału D — wysoki poziom sygnału",
        "P2127" to "Czujnik położenia pedału E — niski poziom sygnału",
        "P2128" to "Czujnik położenia pedału E — wysoki poziom sygnału",
        "P2138" to "Czujniki położenia pedału D i E — niezgodność sygnałów",

        // --- zasilanie, sterownik, komunikacja
        "P0560" to "Napięcie zasilania układu",
        "P0562" to "Napięcie zasilania układu — za niskie",
        "P0563" to "Napięcie zasilania układu — za wysokie",
        "P0600" to "Magistrala wewnętrzna sterownika",
        "P0601" to "Sterownik — błąd pamięci programu",
        "P0602" to "Sterownik — brak zaprogramowania",
        "P0603" to "Sterownik — błąd pamięci trwałej",
        "P0604" to "Sterownik — błąd pamięci roboczej",
        "P0605" to "Sterownik — błąd pamięci stałej",
        "P0606" to "Sterownik — błąd procesora",
        "P0607" to "Sterownik — nieprawidłowe działanie",
        "P0627" to "Przekaźnik pompy paliwa — obwód",
        "P0645" to "Przekaźnik sprzęgła klimatyzacji — obwód",
        "P0650" to "Obwód sterowania kontrolką usterek",
        "P0686" to "Przekaźnik główny sterownika — niski poziom sygnału",
        "P0700" to "Układ sterowania skrzynią — zgłoszona usterka",
        "P0704" to "Wyłącznik sprzęgła — obwód",

        // --- sondy i skład mieszanki (dotyczy też diesli z sondą szerokopasmową)
        "P0130" to "Sonda lambda 1, bank 1 — obwód",
        "P0131" to "Sonda lambda 1, bank 1 — niski poziom sygnału",
        "P0132" to "Sonda lambda 1, bank 1 — wysoki poziom sygnału",
        "P0133" to "Sonda lambda 1, bank 1 — powolna reakcja",
        "P0134" to "Sonda lambda 1, bank 1 — brak aktywności",
        "P0135" to "Podgrzewanie sondy lambda 1, bank 1 — obwód",
        "P0170" to "Korekta składu mieszanki, bank 1",
        "P0171" to "Mieszanka zbyt uboga, bank 1",
        "P0172" to "Mieszanka zbyt bogata, bank 1",
    )

    /** Ile opisów znormalizowanych zawiera aplikacja — do pokazania w interfejsie. */
    val genericCount: Int get() = Generic.size
}

/**
 * Opisy wczytane z pliku użytkownika — dla kodów, których norma nie definiuje: pięciocyfrowych kodów VAG-a i
 * kodów producenta (P1…).
 *
 * Aplikacja nie zawiera tych opisów, bo ich źródłem jest baza oprogramowania diagnostycznego, której nie wolno
 * jej powielać, a wymyślenie opisu usterki w aucie byłoby gorsze niż jego brak. Plik dostarcza użytkownik.
 *
 * Format jest rozmyślnie najprostszy z możliwych — jedna linia na kod, kod i opis rozdzielone średnikiem,
 * przecinkiem, tabulatorem albo myślnikiem:
 * ```
 * 00561;Adaptacja - granica regulacji
 * 18010 = Zasilanie napięciem, zacisk 30 - zbyt niskie
 * P1555  Ciśnienie doładowania - granica regulacji przekroczona
 * ```
 * Linie puste i zaczynające się od „#" są pomijane, więc plikiem może być także wyeksportowana lista z komentarzami.
 */
class DtcLabels private constructor(private val map: Map<String, String>) {

    val size: Int get() = map.size

    /** Opis kodu podanego jako pięć cyfr („00561") albo w zapisie OBD-II („P1555"). */
    fun describe(code: String): String? = map[normalize(code)]

    companion object {

        val Empty = DtcLabels(emptyMap())

        /** Klucz: same cyfry dla kodów VAG-a (bez wiodących zer), wielkie litery dla kodów OBD-II. */
        private fun normalize(code: String): String {
            val t = code.trim().uppercase(Locale.ROOT)
            return if (t.isNotEmpty() && t.all { it.isDigit() }) t.trimStart('0').ifEmpty { "0" } else t
        }

        /**
         * Wczytuje opisy z tekstu.
         *
         * Linie, których nie da się zrozumieć, są pomijane w ciszy — plik od użytkownika bywa wyeksportowany z
         * nagłówkiem, stopką i komentarzami, a odrzucenie całego pliku z powodu jednej linii byłoby bez sensu.
         */
        fun parse(text: String): DtcLabels {
            val out = LinkedHashMap<String, String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue
                val cut = line.indexOfFirst { it == ';' || it == ',' || it == '\t' || it == '=' }
                var code: String
                var desc: String
                if (cut > 0) {
                    code = line.substring(0, cut).trim()
                    desc = line.substring(cut + 1).trim()
                } else {
                    // Rozdzielenie spacjami albo myślnikiem: kodem jest pierwsze słowo.
                    val sp = line.indexOfFirst { it == ' ' }
                    if (sp <= 0) continue
                    code = line.substring(0, sp).trim()
                    desc = line.substring(sp + 1).trim().trimStart('-', '–', ' ')
                }
                if (code.isEmpty() || desc.isEmpty()) continue
                // Kod musi wyglądać jak kod: same cyfry albo litera układu i cztery znaki.
                val ok = code.all { it.isDigit() } ||
                    (code.length in 5..6 && code[0].uppercaseChar() in charArrayOf('P', 'C', 'B', 'U'))
                if (!ok) continue
                out[normalize(code)] = desc
            }
            return DtcLabels(out)
        }
    }
}
