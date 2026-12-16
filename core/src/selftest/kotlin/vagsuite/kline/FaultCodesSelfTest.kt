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

    // ---- katalog sterowników: numer sterownika jest liczbą szesnastkową, nie dziesiętną
    same(EcuModules.parse("17"), 0x17, "17 to adres 0x17")
    same(EcuModules.parse("1"), 0x01, "jedna cyfra to też adres")
    same(EcuModules.parse("0x46"), 0x46, "zapis z 0x")
    same(EcuModules.parse(" 56 "), 0x56, "spacje wokół nie przeszkadzają")
    same(EcuModules.parse("00"), null, "00 nie jest adresem sterownika")
    same(EcuModules.parse("zz"), null, "śmieci odrzucone")
    same(EcuModules.parse("123"), null, "trzy cyfry odrzucone")
    same(EcuModules.describe(0x01), "01 - Engine", "opis silnika")
    same(EcuModules.describe(0x17), "17 - Instruments", "opis zestawu wskaźników")
    same(EcuModules.describe(0x2A), "2A", "adres spoza katalogu pokazuje sam numer")
    ck(EcuModules.of(0x01).isEngine, "01 to silnik")
    ck(!EcuModules.of(0x17).isEngine, "17 to nie silnik")
    ck(EcuModules.All.map { it.address }.distinct().size == EcuModules.All.size, "brak powtórzonych adresów")
    ck(EcuModules.All.all { EcuModules.parse(it.code) == it.address }, "każdy numer z katalogu da się z powrotem sparsować")

    // ---- inny sterownik niż silnik: ta sama sesja, inny adres w wybudzeniu
    val dash = SimulatedKw1281Ecu().apply { Address = 0x17 }
    val dashResult = FaultCodeSession({ dash }, 0x17).Read()
    same(dashResult.address, 0x17, "wynik niesie adres, który czytano")
    same(dashResult.codes.size, 2, "ten sam kształt odpowiedzi co dla silnika")
    ck(dash.WakeLog.any { it.startsWith("address 17") }, "adres 17 poszedł w wybudzeniu: ${dash.WakeLog}")
    ck(dash.ProtocolErrors.isEmpty(), "sesja na adresie 17 bez błędów protokołu: ${dash.ProtocolErrors}")

    // ---- adres, pod którym nic nie siedzi: musi być wyjątek, a nie cisza albo puste „brak błędów"
    val absent = SimulatedKw1281Ecu().apply { Address = 0x17 }
    var missing: String? = null
    try { FaultCodeSession({ absent }, 0x03).Read() } catch (e: Exception) { missing = e.message }
    ck(missing != null && missing!!.isNotBlank(), "brak sterownika pod adresem kończy się komunikatem, nie pustą listą")

    // ---- sterownik mówiący KWP2000: te same dwie operacje, usługi 18 i 14
    val kwpSim = SimulatedKw1281Ecu().apply {
        Address = 0x46
        ExpectedKwpBaud = 9600
        WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
    }
    val kwpRead = FaultCodeSession({ kwpSim }, 0x46).Read()
    same(kwpRead.protocol, "KWP2000", "wynik podaje protokół, którym odpowiedział sterownik")
    same(kwpRead.codes.size, 2, "dwa kody z usługi 18, jest ${kwpRead.codes.map { it.toString() }}")
    same(kwpRead.codes[0].toString(), "00513 - status 2F", "kod KWP2000 z surowym bajtem statusu")
    ck(kwpSim.KwpRequests.any { it[0] == 0x18 }, "poszła usługa 18 (odczyt błędów)")
    ck(kwpSim.KwpRequests.none { it[0] == 0x14 }, "sam odczyt niczego nie kasuje")
    ck(kwpSim.KwpRequests.any { it[0] == 0x10 }, "przed odczytem otwarta jest sesja diagnostyczna")
    ck(kwpSim.ProtocolErrors.isEmpty(), "sesja KWP2000 bez błędów protokołu: ${kwpSim.ProtocolErrors}")

    // Kasowanie po KWP2000: usługa 14, a potem ponowny odczyt — tu symulator gasi błędy, więc lista jest pusta.
    val kwpClear = SimulatedKw1281Ecu().apply {
        Address = 0x46
        ExpectedKwpBaud = 9600
        WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
    }
    val afterClear = FaultCodeSession({ kwpClear }, 0x46).Clear()
    ck(kwpClear.KwpRequests.any { it[0] == 0x14 }, "poszła usługa 14 (kasowanie)")
    same(afterClear.codes.size, 0, "po skasowaniu symulator nie zgłasza już błędów")
    same(kwpClear.KwpFaultsRead, 1, "kasowanie czyta raz, po skasowaniu")
    ck(kwpClear.ProtocolErrors.isEmpty(), "sesja kasowania KWP2000 bez błędów protokołu: ${kwpClear.ProtocolErrors}")

    // Część sterowników odpowiada bez bajtu liczby kodów. Rozstrzyga zgodność długości, a nie założenie:
    // pominięcie bajtu, który nie jest liczbą, przesunęłoby każdy rekord o jeden i dało kody, których w aucie nie ma.
    val noCount = SimulatedKw1281Ecu().apply {
        Address = 0x46
        ExpectedKwpBaud = 9600
        KwpDtcsWithoutCount = true
        WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
    }
    val plain = FaultCodeSession({ noCount }, 0x46).Read()
    same(plain.codes.size, 2, "bez bajtu liczby kodów też wychodzą dwa kody: ${plain.codes.map { it.toString() }}")
    same(plain.codes[0].toString(), "00513 - status 2F", "i te same kody co z bajtem liczby")

    // ---- formatowanie kodu KWP2000: bajt statusu zostaje surowy, bo jego bity nie znaczą tego co w KW1281
    same(FaultCode(561, 0x2F, false).toString(), "00561 - status 2F", "kod KWP2000")
    same(FaultCode(561, 0x82, true).toString(), "00561 - 02-10", "ten sam zapis dla KW1281 bez zmian")

    println("FaultCodesSelfTest OK ($checks sprawdzeń)")
}
