package vagsuite.kline

/**
 * Rodzina sterownika — decyduje o tym, JAK się z nim połączyć.
 *
 * Nie jest to kosmetyka ani etykieta marketingowa: te sterowniki odpowiadają na różne sposoby wybudzenia i
 * różnymi protokołami, a pomyłka kończy się ciszą na magistrali. Pomyłka w drugą stronę bywa gorsza niż cisza,
 * dlatego wybór jest świadomy, a nie zgadywany za użytkownika.
 */
enum class EcuFamily {

    /**
     * EDC15 i starsze: wybudzenie 5-bodowe, odpowiedź KW1281.
     *
     * Tak samo odpowiada większość pozostałych sterowników w aucie tej generacji i — co ważne — **również
     * benzynowe ME7 pod adresem 01**. Dlatego diagnostyka ME7 (bloki pomiarowe, pamięć błędów, adaptacje) działa
     * w tym właśnie trybie.
     */
    Edc15,

    /**
     * EDC16 i nowsze: wybudzenie szybkie (ISO 14230), odpowiedź KWP2000.
     *
     * EDC15 wybudzenia szybkiego nie znosi, a EDC16 po zimnym starcie bywa głuchy na 5-bodowe.
     */
    Edc16,

    /**
     * ME7 w trybie KWP2000 — ten, którym idzie praca na wsadzie.
     *
     * ME7 ma dwa wejścia i zależą one od konkretnego wsadu w sterowniku:
     *
     * * pod adresem **11** część wsadów odpowiada KWP2000 od razu;
     * * pod adresem **01** trzeba przejść przez KW1281 (sterownik oddaje bloki identyfikacyjne), zakończyć tę
     *   sesję i wybudzić go powtórnie — dopiero wtedy odpowiada KWP2000.
     *
     * Druga droga działa **wyłącznie przy zatrzymanym silniku**: z pracującym silnikiem powtórne wybudzenie
     * znowu odpowiada KW1281. Są wsady, które mają tylko jedno z tych wejść, więc gdy jedno milczy, drugie
     * bywa właściwe.
     */
    Me7,
    ;

    /** Czy łączenie idzie wybudzeniem szybkim. */
    val fastInit: Boolean get() = this == Edc16

    /** Czy po połączeniu spodziewamy się KWP2000, a nie KW1281. */
    val expectsKwp2000: Boolean get() = this != Edc15
}

/**
 * Nawiązanie sesji właściwe dla rodziny sterownika.
 *
 * Jedno miejsce na tę decyzję, żeby odczyt na żywo, pamięć błędów i adaptacje łączyły się dokładnie tak samo —
 * inaczej jedna z tych funkcji działałaby na aucie, na którym druga milczy, bez widocznego powodu.
 */
object EcuConnect {

    /**
     * @param address adres sterownika (dla ME7 w trybie KWP2000 zwykle 11, patrz [EcuFamily.Me7]).
     */
    fun Open(link: KLineLink, address: Int, family: EcuFamily): IKLineSession = when (family) {
        EcuFamily.Edc15 -> KLineConnect.Open(link, address, fastInit = false, kwp = false)
        EcuFamily.Edc16 -> KLineConnect.Open(link, address, fastInit = true, kwp = false)
        EcuFamily.Me7 ->
            // Pod adresem 11 wsady ME7, które go mają, odpowiadają KWP2000 wprost — wtedy wystarczy zwykłe
            // wybudzenie 5-bodowe i to, co przyjdzie w słowie kluczowym. Pod każdym innym adresem trzeba przejść
            // przez KW1281 i wybudzić sterownik powtórnie; tym zajmuje się tryb „kwp".
            if ((address and 0xFF) == 0x11) KLineConnect.Open(link, address, fastInit = false, kwp = false)
            else KLineConnect.Open(link, address, fastInit = false, kwp = true)
    }

    /** Adres, który dla danej rodziny jest domyślny dla sterownika silnika. */
    fun DefaultEngineAddress(family: EcuFamily): Int =
        if (family == EcuFamily.Me7) 0x11 else EcuModules.EngineAddress
}
