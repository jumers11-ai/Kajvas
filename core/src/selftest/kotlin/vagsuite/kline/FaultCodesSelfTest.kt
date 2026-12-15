package vagsuite.kline

private var checks = 0

private fun ck(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> same(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — oczekiwano <$expected>, jest <$actual>")
}

fun main() {
    // ---- formatowanie pojedynczego kodu, w notacji kw1281test/VCDS
    same(FaultCode(561, 0x02).toString(), "00561 - 02-00", "kod trwały")
    same(FaultCode(561, 0x82).toString(), "00561 - 02-10", "ten sam kod jako sporadyczny")
    ck(!FaultCode(561, 0x02).intermittent, "bit 7 zgaszony = trwały")
    ck(FaultCode(561, 0x82).intermittent, "bit 7 zapalony = sporadyczny")
    same(FaultCode(561, 0x82).faultType, 0x02, "typ błędu to bity 0..6")
    same(FaultCode(0x1234, 0x91).faultType, 0x11, "typ błędu z ustawionym bitem 7")
    same(FaultCode(0x1234, 0x91).toString(), "04660 - 17-10", "kod z symulatora")

    // ---- odczyt przez pełną sesję na symulowanym sterowniku
    val sim = SimulatedKw1281Ecu()
    val lines = ArrayList<String>()
    val session = FaultCodeSession({ sim })
    session.Log = { lines.add(it) }

    val read = session.Read()
    same(read.codes.size, 2, "symulator ma dwa zapisane błędy, jest ${read.codes.map { it.toString() }}")
    same(read.codes[0].toString(), "00513 - 35-00", "pierwszy kod")
    same(read.codes[1].toString(), "04660 - 17-10", "drugi kod, sporadyczny")
    ck(read.ecu.contains("038906019EP"), "identyfikacja sterownika trafia do wyniku: ${read.ecu}")
    ck(lines.any { it.contains("038906019EP") }, "identyfikacja trafia też do dziennika")
    ck(lines.any { it.contains("2 fault code") }, "dziennik podaje liczbę błędów: $lines")
    ck(sim.ProtocolErrors.isEmpty(), "sesja odczytu bez błędów protokołu: ${sim.ProtocolErrors}")

    // ---- kasowanie: ten sam kształt odpowiedzi, osobna sesja (kabel jest zwalniany po każdej)
    val sim2 = SimulatedKw1281Ecu()
    val cleared = FaultCodeSession({ sim2 }).Clear()
    same(cleared.codes.size, 2, "symulator oddaje te same kody po kasowaniu (błąd nadal obecny)")
    ck(sim2.ProtocolErrors.isEmpty(), "sesja kasowania bez błędów protokołu: ${sim2.ProtocolErrors}")

    // ---- wypełniacz „brak błędu" nie może trafić na listę
    same(FaultCode.None.dtc, 0xFFFF, "wypełniacz ma kod FFFF")
    same(FaultCode.None.status, 0x88, "wypełniacz ma status 88")
    ck(read.codes.none { it == FaultCode.None }, "wypełniacz odfiltrowany")

    // ---- sterownik, który nie odpowiada po KW1281, musi dać czytelny błąd, a nie ciszę.
    // Ten symulator odpowiada wtedy na innej prędkości, więc trafiamy w komunikat o synchronizacji, a nie
    // w gałąź „to nie jest KW1281" — obie są poprawne, obie mówią użytkownikowi, co sprawdzić.
    val kwpSim = SimulatedKw1281Ecu().apply { WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031) }
    var message: String? = null
    try {
        FaultCodeSession({ kwpSim }).Read()
    } catch (e: Exception) {
        message = e.message
    }
    ck(message != null && message!!.isNotBlank(), "sterownik bez KW1281 kończy się wyjątkiem z komunikatem")
    ck(
        message!!.contains("KW1281") || message!!.contains("9600") || message!!.contains("speed"),
        "komunikat podpowiada, czego szukać ($message)",
    )

    println("FaultCodesSelfTest OK ($checks sprawdzeń)")
}
