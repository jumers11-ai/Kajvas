package vagsuite.obd

private var checks = 0

private fun ck(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> same(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — oczekiwano <$expected>, jest <$actual>")
}

private fun near(actual: Double?, expected: Double, what: String) {
    checks++
    if (actual == null || Math.abs(actual - expected) > 0.01)
        throw IllegalStateException("FAILED: $what — oczekiwano <$expected>, jest <$actual>")
}

fun main() {
    // ---- rozkładanie odpowiedzi adaptera na ramki
    run {
        val f = Elm327.ParseFrames(listOf("7E8410C1AF8"), 0x41)
        same(f.size, 1, "ramka z nagłówkiem 11-bitowym")
        same(f[0].header, "7E8", "nagłówek odcięty od danych")
        same(f[0].size, 4, "zostają cztery bajty danych")
        same(f[0].u8(0), 0x41, "pierwszy bajt to odpowiedź trybu 01")
        same(f[0].u8(2), 0x1A, "starszy bajt obrotów")
    }
    run {
        // Bez nagłówków (ATH0) — parzysta liczba znaków, więc nie wolno uznać trzech pierwszych za nagłówek.
        val f = Elm327.ParseFrames(listOf("410C1AF8"), 0x41)
        same(f.size, 1, "ramka bez nagłówka")
        same(f[0].size, 4, "wszystkie cztery bajty to dane")
        same(f[0].u8(0), 0x41, "tryb nie został zjedzony przez nagłówek")
    }
    run {
        // Nagłówek 6-znakowy (ISO 14230 / CAN 29-bitowy) też musi być odcięty w całości.
        val f = Elm327.ParseFrames(listOf("486B11410C1AF8"), 0x41)
        same(f.size, 1, "ramka z nagłówkiem 6-znakowym")
        same(f[0].header, "486B11", "cały nagłówek odcięty")
        same(f[0].u8(0), 0x41, "dane zaczynają się bajtem trybu")
        same(f[0].size, 4, "cztery bajty danych")
    }
    run {
        val f = Elm327.ParseFrames(listOf("014", "0:490201575658", "1:5A5A5A314A5A58"), 0x49)
        same(f.size, 2, "długość i sklejone fragmenty")
        same(f[1].size, 13, "fragmenty sklejone w jedną ramkę")
        same(f[1].u8(0), 0x49, "początek odpowiedzi trybu 09")
    }

    // ---- wzory parametrów, wprost z normy
    near(ObdPids.byPid(0x0C)!!.value(intArrayOf(0x1A, 0xF8)), 1726.0, "obroty (256A+B)/4")
    near(ObdPids.byPid(0x05)!!.value(intArrayOf(0x5A)), 50.0, "temperatura A-40")
    near(ObdPids.byPid(0x05)!!.value(intArrayOf(0x00)), -40.0, "temperatura przy zerze to -40, nie 0")
    near(ObdPids.byPid(0x0D)!!.value(intArrayOf(0x37)), 55.0, "prędkość")
    near(ObdPids.byPid(0x10)!!.value(intArrayOf(0x01, 0xF4)), 5.0, "przepływ powietrza (256A+B)/100")
    near(ObdPids.byPid(0x42)!!.value(intArrayOf(0x37, 0x1A)), 14.106, "napięcie w woltach, nie miliwoltach")
    near(ObdPids.byPid(0x62)!!.value(intArrayOf(0x7D)), 0.0, "moment: 125 to zero, bo wartość jest ze znakiem")
    near(ObdPids.byPid(0x0E)!!.value(intArrayOf(0x80)), 0.0, "kąt: 128 to zero")

    // ---- mapa obsługiwanych parametrów: bit 31 dotyczy parametru base+1
    run {
        val s = ObdPids.supported(mapOf(0x00 to 0x80000000L))
        same(s.size, 0, "bit najstarszy wskazuje parametr 01, którego nie ma w katalogu")
        val s2 = ObdPids.supported(mapOf(0x00 to 0x00100000L))   // bit dla 0x0C
        same(s2.map { it.pid }, listOf(0x0C), "bit 0x00100000 to obroty")
        val s3 = ObdPids.supported(mapOf(0x00 to 0x08000000L))   // bit dla 0x05
        same(s3.map { it.pid }, listOf(0x05), "bit 0x08000000 to temperatura płynu")
    }

    // ---- kody usterek: litera i cyfry
    same(ObdDtc(0x0101, ObdDtc.Kind.Stored).code, "P0101", "kod P")
    same(ObdDtc(0x4101, ObdDtc.Kind.Stored).code, "C0101", "kod C")
    same(ObdDtc(0x8101, ObdDtc.Kind.Stored).code, "B0101", "kod B")
    same(ObdDtc(0xC101, ObdDtc.Kind.Stored).code, "U0101", "kod U")
    same(ObdDtc(0x1234, ObdDtc.Kind.Stored).code, "P1234", "kod z pierwszą cyfrą 1")
    same(ObdDtc(0x30AB, ObdDtc.Kind.Stored).code, "P30AB", "cyfry szesnastkowe zostają szesnastkowe")

    // ---- parzystość rozstrzyga, czy po trybie idzie liczba kodów
    run {
        val can = Elm327.ParseFrames(listOf("7E8430201010202"))     // 43 02 + dwa kody
        val codes = ObdDtc.parse(can, 0x03, ObdDtc.Kind.Stored)
        same(codes.map { it.code }, listOf("P0101", "P0202"), "po CAN liczba kodów jest pomijana")
    }
    run {
        val iso = Elm327.ParseFrames(listOf("486B1043" + "01010202"))
        val codes = ObdDtc.parse(iso, 0x03, ObdDtc.Kind.Stored)
        ck(codes.map { it.code }.containsAll(listOf("P0101", "P0202")), "po ISO 14230 kody idą bez liczby: $codes")
    }

    // ---- pełna ścieżka na symulowanym adapterze
    val sim = SimulatedElm327()
    val s = ObdSession(sim)
    val protocol = s.Connect()
    same(protocol, "ISO 15765-4 (CAN 11/500)", "protokół odczytany z adaptera")
    ck(sim.Commands.contains("ATE0"), "echo zostało wyłączone")
    ck(sim.Commands.contains("ATH1"), "nagłówki zostały włączone")
    ck(sim.Commands.contains("ATS0"), "spacje zostały wyłączone")
    ck(sim.Commands.indexOf("ATE0") < sim.Commands.indexOf("ATH1"), "echo wyłączone przed resztą ustawień")

    val supported = s.Probe()
    ck(supported.any { it.pid == 0x0C }, "obroty wśród obsługiwanych: ${supported.map { it.code }}")
    ck(supported.any { it.pid == 0x05 }, "temperatura wśród obsługiwanych")

    near(s.Read(ObdPids.byPid(0x0C)!!).value, 1726.0, "obroty przez pełną ścieżkę")
    near(s.Read(ObdPids.byPid(0x05)!!).value, 50.0, "temperatura przez pełną ścieżkę")

    // Parametr, którego sterownik nie zna: błąd zamiast wartości, nigdy zera.
    run {
        val r = s.Read(ObdPids.byPid(0x5E)!!)
        same(r.value, null, "brak wartości zostaje brakiem, a nie zerem")
        ck(r.error != null, "podany jest powód")
    }

    // Kody: zapisane i oczekujące
    sim.Stored.add(0x0101)
    sim.Stored.add(0x0234)
    sim.Pending.add(0x1111)
    run {
        val codes = s.ReadDtcs()
        ck(codes.any { it.code == "P0101" && it.kind == ObdDtc.Kind.Stored }, "kod zapisany: $codes")
        ck(codes.any { it.code == "P1111" && it.kind == ObdDtc.Kind.Pending }, "kod oczekujący: $codes")
        same(codes.size, 3, "trzy kody razem")
    }

    // Kasowanie idzie trybem 04 i tylko wtedy, gdy się o nie poprosi
    val clearsBefore = sim.Clears
    s.ReadDtcs()
    same(sim.Clears, clearsBefore, "sam odczyt niczego nie kasuje")
    s.ClearDtcs()
    same(sim.Clears, clearsBefore + 1, "kasowanie poszło dokładnie raz")
    same(s.ReadDtcs().size, 0, "po skasowaniu symulator nie zgłasza kodów")

    // VIN z odpowiedzi wieloliniowej
    same(s.ReadVin(), "WVWZZZ1JZXW000001", "VIN sklejony z fragmentów")

    // ---- auto nie odpowiada: błąd adaptera nie może zostać wzięty za dane
    run {
        val dead = SimulatedElm327().apply { CarPresent = false }
        val ds = ObdSession(dead)
        ds.elm.Initialize()
        var message: String? = null
        try { ds.elm.Request("010C") } catch (e: Exception) { message = e.message }
        ck(message != null && message!!.contains("UNABLE TO CONNECT"), "komunikat adaptera trafia do użytkownika: $message")
    }

    // ---- brak adaptera: czytelny wyjątek zamiast wiszenia
    run {
        val none = SimulatedElm327().apply { Answers = false }
        var message: String? = null
        try { Elm327(none).Command("ATZ", 300) } catch (e: ElmException) { message = e.message }
        ck(message != null, "brak znaku zachęty kończy się wyjątkiem")
        ck(message!!.contains("nie odpowiada"), "komunikat mówi, co się stało: $message")
    }

    // ---- stary adapter ze spacjami i bez nagłówków też musi być zrozumiany
    run {
        val old = SimulatedElm327().apply { ProtocolName = "ISO 14230-4 KWP FAST"; IsoNotCan = true }
        val os = ObdSession(old)
        os.Connect()
        near(os.Read(ObdPids.byPid(0x0C)!!).value, 1726.0, "obroty ze starego adaptera")
        old.Stored.add(0x0133)
        ck(os.ReadDtcs().any { it.code == "P0133" }, "kody ze starego adaptera")
    }

    // ---- opisy kodów: znormalizowane wpisane, reszta uczciwie oznaczona
    same(DtcText.generic("P0299"), "Doładowanie — ciśnienie za niskie", "opis kodu znormalizowanego")
    same(DtcText.generic("p0299"), "Doładowanie — ciśnienie za niskie", "wielkość liter bez znaczenia")
    same(DtcText.generic("P1555"), null, "kod producenta nie dostaje zmyślonego opisu")
    ck(!DtcText.isGenericRange("P1555"), "P1 to zakres producenta")
    ck(DtcText.isGenericRange("P0299"), "P0 to zakres znormalizowany")
    ck(DtcText.missingReason("P1555").contains("producent"), "powód braku opisu mówi, że to kod producenta")
    ck(DtcText.missingReason("P0999").contains("znormalizowan"), "a dla P0 — że opisu po prostu nie ma")
    ck(DtcText.genericCount > 100, "opisów znormalizowanych jest sensowna liczba: ${DtcText.genericCount}")

    // ---- wczytywanie opisów z pliku użytkownika: różne separatory, komentarze, śmieci
    run {
        val lines = listOf(
            "# moja lista",
            "00561;Adaptacja - granica regulacji",
            "18010 = Zasilanie napięciem, zacisk 30 - zbyt niskie",
            "P1555  Ciśnienie doładowania - granica regulacji przekroczona",
            "16486,Czujnik masowego przepływu powietrza - sygnał za mały",
            "",
            "to nie jest linia z kodem",
        )
        val labels = DtcLabels.parse(lines.joinToString("\n"))
        same(labels.size, 4, "wczytane zostały cztery opisy")
        same(labels.describe("00561"), "Adaptacja - granica regulacji", "kod z wiodącymi zerami")
        same(labels.describe("561"), "Adaptacja - granica regulacji", "ten sam kod bez wiodących zer")
        same(labels.describe("18010"), "Zasilanie napięciem, zacisk 30 - zbyt niskie", "separator równa się")
        same(labels.describe("P1555"), "Ciśnienie doładowania - granica regulacji przekroczona", "kod OBD-II z pliku")
        same(labels.describe("p1555"), "Ciśnienie doładowania - granica regulacji przekroczona", "bez względu na wielkość liter")
        same(labels.describe("16486"), "Czujnik masowego przepływu powietrza - sygnał za mały", "separator przecinkowy")
        same(labels.describe("99999"), null, "kodu spoza pliku nie ma")
        same(DtcLabels.Empty.size, 0, "pusty zestaw opisów")
    }

    println("ObdSelfTest OK ($checks sprawdzeń)")
}
