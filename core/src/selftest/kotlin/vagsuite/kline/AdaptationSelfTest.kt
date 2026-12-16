package vagsuite.kline

import java.util.Collections

private var checks = 0

private fun ck(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> same(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — oczekiwano <$expected>, jest <$actual>")
}

/** Zbiera wszystko, co sesja zgłasza, żeby test mógł czekać na konkretne zdarzenie. */
private class Recorder : AdaptationSession.Listener {
    val events: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile var connected = false
    @Volatile var closed = false
    @Volatile var closedWhy: String? = null

    override fun Connected(text: String) { connected = true; events.add("connected") }
    override fun Read(channel: Int, value: Int) { events.add("read $channel=$value") }
    override fun Tested(channel: Int, value: Int) { events.add("tested $channel=$value") }
    override fun Saved(channel: Int, value: Int, readBack: Int?) { events.add("saved $channel=$value back=$readBack") }
    override fun SaveUnknown(channel: Int, value: Int, why: String) { events.add("unknown $channel=$value") }
    override fun Refused(channel: Int, operation: String) { events.add("refused $operation $channel") }
    override fun LoggedIn(accepted: Boolean, text: String) { events.add("login ${if (accepted) "ok" else "nak"}") }
    override fun Closed(why: String?) { closedWhy = why; closed = true; events.add("closed") }
    override fun Log(line: String) { }

    /** Czeka, aż pojawi się zdarzenie [what]; zwraca false po upływie [ms]. */
    fun await(what: String, ms: Long = 4000): Boolean {
        val deadline = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < deadline) {
            synchronized(events) { if (events.contains(what)) return true }
            Thread.sleep(10)
        }
        return false
    }

    fun awaitPrefix(prefix: String, ms: Long = 4000): String? {
        val deadline = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < deadline) {
            synchronized(events) { events.firstOrNull { it.startsWith(prefix) }?.let { return it } }
            Thread.sleep(10)
        }
        return null
    }
}

fun main() {
    // ---- pełna ścieżka na symulowanym sterowniku: odczyt, test, zapis bez logowania, logowanie, zapis
    val sim = SimulatedKw1281Ecu()
    sim.Channels[1] = 100
    sim.Channels[5] = 32768
    sim.LoginNeededToSave = true

    val rec = Recorder()
    val session = AdaptationSession({ sim }, 0x01)
    session.Start(rec)
    ck(rec.await("connected"), "sesja się otwiera i zgłasza identyfikację")
    ck(session.Running, "sesja jest otwarta")

    // Odczyt istniejącego kanału
    session.Read(1)
    ck(rec.await("read 1=100"), "kanał 1 czyta wartość ze sterownika: ${rec.events}")

    // Kanał, którego sterownik nie ma, odpowiada NAK — to jest jego sposób na „nie mam takiego kanału",
    // więc samo sprawdzanie kanałów jest nieszkodliwe.
    session.Read(42)
    ck(rec.await("refused read 42"), "nieznany kanał odrzucony, nie wymyślony: ${rec.events}")

    // NAJWAŻNIEJSZE: test wartości NIE może jej zapisać.
    session.Test(1, 120)
    ck(rec.await("tested 1=120"), "test wartości przyjęty: ${rec.events}")
    same(sim.Channels[1], 100, "po teście w sterowniku nadal jest stara wartość — test nie zapisuje")
    same(sim.Tested[1], 120, "sterownik dostał wartość testową")
    same(sim.Saves, 0, "żaden zapis jeszcze nie poszedł")

    // Zapis bez logowania: sterownik odmawia, wartość zostaje stara.
    session.Save(1, 120, 0x010203)
    ck(rec.await("refused save 1"), "zapis bez logowania odrzucony: ${rec.events}")
    same(sim.Channels[1], 100, "odmowa zapisu nie zmienia wartości")
    same(sim.Saves, 0, "odmowa nie liczy się jako zapis")

    // Złe hasło logowania
    session.Login(1111, 0x010203)
    ck(rec.await("login nak"), "błędny kod logowania odrzucony: ${rec.events}")
    ck(!sim.LoggedIn, "sterownik nie uznaje błędnego logowania")

    // Poprawne hasło, a potem zapis
    session.Login(sim.LoginCode, 0x010203)
    ck(rec.await("login ok"), "poprawny kod logowania przyjęty: ${rec.events}")
    same(sim.LastLogin?.get(0), sim.LoginCode, "kod poszedł w ramce bez zmian")
    same(sim.LastLogin?.get(1), 0x010203, "kod warsztatu poszedł w ramce bez zmian")

    session.Save(1, 120, 0x040506)
    val saved = rec.awaitPrefix("saved 1=")
    same(saved, "saved 1=120 back=120", "zapis potwierdzony ponownym odczytem: ${rec.events}")
    same(sim.Channels[1], 120, "w sterowniku jest nowa wartość")
    same(sim.Saves, 1, "dokładnie jeden zapis")
    same(sim.SavedWorkshopCode, 0x040506, "kod warsztatu z zapisu, a nie z logowania")

    // Wartość 16-bitowa przechodzi w całości (bajt starszy i młodszy w dobrej kolejności)
    session.Read(5)
    ck(rec.await("read 5=32768"), "wartość 16-bitowa czytana bez obcięcia: ${rec.events}")

    // Keep-alive: po chwili bezczynności sesja nadal żyje i przyjmuje polecenia.
    Thread.sleep(1200)
    ck(session.Running, "sesja przeżywa bezczynność dzięki keep-alive")
    session.Read(1)
    ck(rec.await("read 1=120"), "po bezczynności sesja nadal odpowiada: ${rec.events}")

    // Zamknięcie na żądanie: bez komunikatu o błędzie i z blokiem 06 do sterownika.
    session.Stop()
    ck(rec.await("closed"), "sesja zgłasza zamknięcie")
    same(rec.closedWhy, null, "zamknięcie na żądanie nie jest błędem")
    ck(sim.SessionEnded, "sterownik dostał blok końca komunikacji")
    ck(!session.Running, "wątek sesji się skończył")
    ck(sim.ProtocolErrors.isEmpty(), "cała sesja bez błędów protokołu: ${sim.ProtocolErrors}")

    // ---- polecenia wysłane po zatrzymaniu sesji nie trafiają nigdzie
    val before = sim.Saves
    session.Save(1, 999, 0x010203)
    Thread.sleep(200)
    same(sim.Saves, before, "polecenie po zamknięciu sesji nie zapisuje niczego")
    same(sim.Channels[1], 120, "wartość w sterowniku bez zmian")

    // ---- tryb podstawowy: blok 28, te same trójki co zwykła grupa
    val sim3 = SimulatedKw1281Ecu()
    val link3 = KLineLink(sim3, 9600, true, false)
    val kw3 = KLineConnect.Open(link3, 0x01, false, false) as Kw1281Session
    val basic = kw3.ReadBasicSetting(1)
    val normal = kw3.ReadGroup(1)
    same(sim3.BasicSettingReads, 1, "poszedł dokładnie jeden odczyt w trybie podstawowym")
    same(basic.size, normal.size, "tryb podstawowy daje tyle samo kanałów co zwykły odczyt grupy")
    same(basic[0].Value, normal[0].Value, "i te same wartości — to ta sama grupa, inny tryb")
    var refused = false
    try { kw3.ReadBasicSetting(200) } catch (e: KLineException) { refused = true }
    ck(refused, "grupa, której sterownik nie zna, jest odrzucona także w trybie podstawowym")
    kw3.Dispose()
    link3.close()
    ck(sim3.ProtocolErrors.isEmpty(), "tryb podstawowy bez błędów protokołu: ${sim3.ProtocolErrors}")

    // ---- EDC16 po KWP2000: ta sama sesja, inna rodzina ramek (procedury 31 B8/B9/BA/BB)
    run {
        val edc16 = SimulatedKw1281Ecu().apply {
            ExpectedKwpBaud = 9600
            WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
            Channels[1] = 8192
            Channels[5] = 100
            SecurityNeededToSave = true
            LongIdent9B = true
        }
        val rec16 = Recorder()
        val s16 = AdaptationSession({ edc16 }, 0x01, EcuFamily.Edc16)
        s16.Start(rec16)
        ck(rec16.await("connected"), "sesja na EDC16 się otwiera: ${rec16.events}")
        same(s16.Protocol, "KWP2000", "sesja wie, jakim protokołem rozmawia")

        s16.Read(1)
        ck(rec16.await("read 1=8192"), "odczyt kanału przez procedury KWP2000: ${rec16.events}")
        ck(edc16.KwpRequests.any { it[0] == 0x31 && it[1] == 0xB8 }, "poszło wejście w adaptację (B8)")
        ck(edc16.KwpRequests.any { it[0] == 0x31 && it[1] == 0xB9 }, "poszedł wybór kanału (B9)")
        ck(edc16.KwpRequests.any { it[0] == 0x31 && it[1] == 0xBA }, "poszedł odczyt wartości (BA)")
        ck(edc16.KwpRequests.any { it[0] == 0x32 && it[1] == 0xB8 }, "i wyjście z adaptacji (32 B8)")
        ck(
            edc16.KwpRequests.filter { it[0] == 0x31 && it[1] == 0xB9 }.all { it.size >= 4 && it[2] == 0x01 && it[3] == 0x03 },
            "podselektor 01 03 jest w każdej procedurze B9 — bez niego sterownik odmawia",
        )

        // Kanał, którego sterownik nie ma
        s16.Read(99)
        ck(rec16.await("refused read 99"), "nieznany kanał odrzucony także na EDC16: ${rec16.events}")

        // Test wartości nie zapisuje
        s16.Test(1, 9000)
        ck(rec16.await("tested 1=9000"), "test wartości na EDC16: ${rec16.events}")
        same(edc16.Channels[1], 8192, "po teście w sterowniku nadal stara wartość")
        same(edc16.Saves, 0, "test niczego nie zapisał")

        // Zapis bez dostępu zabezpieczającego: odmowa, wartość zostaje
        s16.Save(1, 9000, 0)
        ck(rec16.await("refused save 1"), "zapis bez dostępu zabezpieczającego odrzucony: ${rec16.events}")
        same(edc16.Channels[1], 8192, "odmowa nie zmienia wartości")
        same(edc16.Saves, 0, "odmowa nie liczy się jako zapis")

        // Dostęp zabezpieczający: klucz = ziarno + kod. To NIE jest logowanie KW1281.
        s16.Login(0, 0)                                   // zły kod
        ck(rec16.await("login nak"), "zły kod dostępu odrzucony: ${rec16.events}")
        rec16.events.clear()
        s16.Login(edc16.SecurityCode.toInt(), 0)
        ck(rec16.await("login ok"), "poprawny kod dostępu przyjęty: ${rec16.events}")
        ck(edc16.Unlocked, "sterownik uznał klucz")

        s16.Save(1, 9000, 0)
        val saved16 = rec16.awaitPrefix("saved 1=")
        same(saved16, "saved 1=9000 back=9000", "zapis na EDC16 potwierdzony odczytem: ${rec16.events}")
        same(edc16.Channels[1], 9000, "nowa wartość w sterowniku")
        same(edc16.Saves, 1, "dokładnie jeden zapis")
        ck(
            edc16.SavedWorkshopCode6?.toList() == edc16.WorkshopCode6.toList(),
            "kod warsztatu odesłany jest ten ze sterownika, nie wpisany ręcznie: ${edc16.SavedWorkshopCode6?.toList()}",
        )

        s16.Stop()
        ck(rec16.await("closed"), "sesja EDC16 zamyka się na żądanie")
        ck(edc16.ProtocolErrors.isEmpty(), "cała sesja EDC16 bez błędów protokołu: ${edc16.ProtocolErrors}")
    }

    // ---- ME7 pod adresem 11: KWP2000 wprost, bez przechodzenia przez KW1281
    run {
        val me7 = SimulatedKw1281Ecu().apply {
            Address = 0x11
            ExpectedKwpBaud = 9600
            WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
            Channels[1] = 4096
            LongIdent9B = true
            SecurityNeededToSave = false
        }
        val rec7 = Recorder()
        val s7 = AdaptationSession({ me7 }, 0x11, EcuFamily.Me7)
        s7.Start(rec7)
        ck(rec7.await("connected"), "ME7 pod adresem 11 łączy się: ${rec7.events}")
        same(s7.Protocol, "KWP2000", "i odpowiada KWP2000 od razu")
        ck(me7.WakeLog.any { it.startsWith("address 11") }, "adres 11 poszedł w wybudzeniu: ${me7.WakeLog}")
        ck(!me7.FastInitSeen, "ME7 nie jest budzony szybkim wybudzeniem — to droga EDC16")
        s7.Read(1)
        ck(rec7.await("read 1=4096"), "odczyt kanału na ME7: ${rec7.events}")
        s7.Stop()
        ck(rec7.await("closed"), "sesja ME7 zamyka się")
        ck(me7.ProtocolErrors.isEmpty(), "sesja ME7 bez błędów protokołu: ${me7.ProtocolErrors}")
    }

    // ---- rodziny: co z czego wynika
    ck(!EcuFamily.Edc15.fastInit, "EDC15 budzi się 5-bodowo")
    ck(EcuFamily.Edc16.fastInit, "EDC16 budzi się szybko")
    ck(!EcuFamily.Me7.fastInit, "ME7 też 5-bodowo, tylko pod innym adresem albo z przejściem przez KW1281")
    ck(!EcuFamily.Edc15.expectsKwp2000, "po EDC15 spodziewamy się KW1281")
    ck(EcuFamily.Me7.expectsKwp2000, "po ME7 w tym trybie spodziewamy się KWP2000")
    same(EcuConnect.DefaultEngineAddress(EcuFamily.Me7), 0x11, "domyślny adres ME7 to 11")
    same(EcuConnect.DefaultEngineAddress(EcuFamily.Edc15), 0x01, "a dla EDC15 to 01")

    // ---- rozpoznawanie sterownika: z treści identyfikacji, a nie z samego protokołu
    run {
        fun cls(vararg lines: String, protocol: String = "KW1281") =
            EcuIdentify.Classify(lines.toList(), protocol)

        same(cls("038906019EP EDC15 R4 2.0l").family, EcuFamily.Edc15, "EDC15 po nazwie rodziny")
        ck(cls("038906019EP EDC15 R4 2.0l").certain, "i rozpoznanie jest pewne")
        same(cls("022906032GK 6243 MOTRONIC ME7.1").family, EcuFamily.Me7, "ME7 po nazwie")
        ck(cls("022906032GK 6243 MOTRONIC ME7.1").certain, "też pewne")
        same(cls("03G906016 EDC16U1", protocol = "KWP2000").family, EcuFamily.Edc16, "EDC16 po nazwie")

        // ME7 odpowiada KW1281 tak samo jak EDC15, więc sam protokół nie wystarcza — i tak to jest opisane.
        val plain = cls("4B0906018CM 1.8L R4/5VT")
        same(plain.family, EcuFamily.Edc15, "bez nazwy rodziny zostaje domysł z protokołu")
        ck(!plain.certain, "ale jest oznaczony jako NIEPEWNY")
        ck(plain.label.contains("nierozpoznany"), "i tak nazwany w interfejsie: ${plain.label}")

        val kwp = cls("jakis sterownik", protocol = "KWP2000")
        ck(!kwp.certain, "po KWP2000 bez nazwy rodziny też niepewnie")
        same(kwp.protocol, "KWP2000", "protokół zapamiętany")

        // Identyfikacja EDC16 nigdy nie jest ME7, nawet gdy oba słowa padną obok siebie.
        same(cls("EDC16 MOTRONIC", protocol = "KWP2000").family, EcuFamily.Edc16, "EDC16 wygrywa z MOTRONIC")
    }

    // ---- zapis do pamięci (blok 0C): podstawa, bez której nie ma mowy o strojeniu na żywo
    run {
        val sim = SimulatedKw1281Ecu().apply { RamAnswers = true }
        val link = KLineLink(sim, 9600, true, false)
        val s = KLineConnect.Open(link, 0x01, false, false) as Kw1281Session

        // Odczyt przed zapisem: bez niego nie wiadomo, co się nadpisuje i nie ma czym tego cofnąć.
        val before = s.ReadRam(0xC100, 4)
        ck(before != null && before.size == 4, "odczyt RAM-u działa")

        val ok = s.WriteMemory(0xC100, byteArrayOf(0x11, 0x22, 0x33, 0x44))
        ck(ok, "sterownik przyjął zapis w dozwolonym zakresie")
        same(sim.MemoryWrites, 1, "dokładnie jeden zapis")

        // Odczyt kontrolny — jedyny dowód, że zapis doszedł tam, gdzie miał.
        val after = s.ReadRam(0xC100, 4)
        same(after?.toList()?.map { it.toInt() and 0xFF }, listOf(0x11, 0x22, 0x33, 0x44),
            "odczyt kontrolny pokazuje zapisane bajty")

        // Przywrócenie poprzedniej zawartości: na tym polega „po rozłączeniu wraca do swojego".
        ck(s.WriteMemory(0xC100, before!!), "da się przywrócić poprzednie bajty")
        same(s.ReadRam(0xC100, 4)?.toList(), before.toList(), "i sterownik ma z powrotem to, co miał")

        // Poza dozwolonym zakresem sterownik odmawia — i to jest jedyna wiarygodna odpowiedź na pytanie,
        // czy pod danym adresem wolno pisać.
        same(s.WriteMemory(0x4000, byteArrayOf(0x55)), false, "zapis poza zakresem odrzucony")
        same(sim.MemoryWrites, 2, "odmowa nie liczy się jako zapis")

        // Sterownik, który bloku 0C w ogóle nie obsługuje, też odmawia zamiast milczeć.
        sim.AllowMemoryWrite = false
        same(s.WriteMemory(0xC100, byteArrayOf(0x66)), false, "brak obsługi bloku 0C to odmowa, nie awaria")

        s.Dispose()
        link.close()
        ck(sim.ProtocolErrors.isEmpty(), "zapis do pamięci bez błędów protokołu: ${sim.ProtocolErrors}")
    }

    // ---- sonda zapisu do pamięci: odpowiada na pytanie, od którego zaczyna się strojenie na żywo
    run {
        // Tryb bezpieczny: zapisuje tę samą wartość, więc nic nie zmienia.
        val sim = SimulatedKw1281Ecu().apply { RamAnswers = true; EngineStopped = true }
        val safe = RamProbeSession({ sim }).Probe(0xC200, RamProbeSession.Mode.SameValue)
        ck(safe.accepted, "sterownik przyjmuje blok zapisu w dozwolonym zakresie")
        same(safe.landed, null, "tryb bezpieczny nie rozstrzyga, czy bajt doszedł — i tak to podaje")
        ck(safe.restored, "nic nie było do przywracania")
        same(sim.RamWrites[0xC200], safe.before, "pod adresem jest ta sama wartość co przed próbą")
        ck(safe.verdict.contains("PRZYJĄŁ"), "wniosek mówi wprost: ${safe.verdict}")

        // Tryb pełny: odwrócony bit, odczyt kontrolny, przywrócenie.
        val sim2 = SimulatedKw1281Ecu().apply { RamAnswers = true; EngineStopped = true }
        val before2 = sim2.RamByte(0xC200)
        val full = RamProbeSession({ sim2 }).Probe(0xC200, RamProbeSession.Mode.FlipOneBit)
        ck(full.accepted, "zapis przyjęty")
        same(full.landed, true, "odczyt kontrolny potwierdza, że bajt się zmienił")
        same(full.after, before2 xor 0x01, "i to dokładnie o jeden bit")
        ck(full.restored, "poprzednia wartość przywrócona")
        same(sim2.RamByte(0xC200), before2, "pod adresem jest z powrotem to, co było")
        same(sim2.MemoryWrites, 2, "dwa zapisy: próbny i przywracający")

        // Adres poza zakresem, w którym sterownik pozwala pisać: odmowa, nie awaria.
        val sim3 = SimulatedKw1281Ecu().apply { RamAnswers = true; EngineStopped = true }
        val denied = RamProbeSession({ sim3 }).Probe(0xC200, RamProbeSession.Mode.FlipOneBit)
        ck(denied.accepted, "kontrola: w zakresie przyjmuje")
        val sim4 = SimulatedKw1281Ecu().apply { RamAnswers = true; AllowMemoryWrite = false; EngineStopped = true }
        val nak = RamProbeSession({ sim4 }).Probe(0xC200, RamProbeSession.Mode.FlipOneBit)
        ck(!nak.accepted, "sterownik bez obsługi zapisu daje odmowę")
        same(nak.landed, null, "przy odmowie nie ma czego sprawdzać odczytem")
        same(sim4.MemoryWrites, 0, "i nic nie zostało zapisane")
        ck(nak.verdict.contains("ODMÓWIŁ"), "wniosek nazywa rzecz po imieniu: ${nak.verdict}")

        // Pracujący silnik: próba nie dochodzi do skutku.
        val running = SimulatedKw1281Ecu().apply { RamAnswers = true }
        var rpmRefusal: EngineRunningException? = null
        try {
            RamProbeSession({ running }).Probe(0xC200, RamProbeSession.Mode.FlipOneBit)
        } catch (e: EngineRunningException) {
            rpmRefusal = e
        }
        // Symulator domyślnie zgłasza w grupie 001 pracujący silnik, więc sonda MUSI odmówić zamiast pisać
        // do pamięci pracującego sterownika. To jest odczyt, a nie ostrzeżenie w interfejsie.
        ck(rpmRefusal != null, "przy pracującym silniku sonda odmawia")
        ck(rpmRefusal!!.rpm > 100.0, "odmowa podaje odczytane obroty: ${rpmRefusal!!.rpm}")
        same(running.MemoryWrites, 0, "i nie poszedł żaden zapis")
    }

    // ---- skan pamięci: rozróżnia „ten adres chroniony" od „tego bloku w ogóle nie ma"
    run {
        // Sterownik, który bloku odczytu pamięci nie obsługuje — tak zachował się sterownik użytkownika.
        val none = SimulatedKw1281Ecu().apply { RamAnswers = false; EngineStopped = true }
        val r1 = RamProbeSession({ none }).Scan(0xC000, 0xFDFF, samples = 8)
        same(r1.readable.size, 0, "żaden adres nie odpowiedział")
        same(r1.tried, 8, "sprawdzono zadaną liczbę adresów")
        ck(r1.verdict.contains("nie obsługuje bloku 01"), "wniosek nazywa przyczynę: ${r1.verdict}")

        // Sterownik, który odczyt obsługuje.
        val ok = SimulatedKw1281Ecu().apply { RamAnswers = true; EngineStopped = true }
        val r2 = RamProbeSession({ ok }).Scan(0xC000, 0xFDFF, samples = 8)
        same(r2.readable.size, 8, "wszystkie adresy odpowiedziały")
        ck(r2.verdict.contains("otwarta"), "wniosek: ${r2.verdict}")
        ck(r2.readable.first() >= 0xC000 && r2.readable.last() <= 0xFDFF, "adresy mieszczą się w zakresie")

        // Pojedyncza próba z logowaniem: logowanie idzie przed odczytem.
        val withLogin = SimulatedKw1281Ecu().apply { RamAnswers = true; EngineStopped = true }
        val probe = RamProbeSession({ withLogin }).Probe(
            0xC200, RamProbeSession.Mode.SameValue, login = withLogin.LoginCode to 0x010203,
        )
        ck(probe.accepted, "po zalogowaniu próba przechodzi")
        ck(withLogin.LoginAttempts >= 1, "logowanie faktycznie poszło przed odczytem")
    }

    println("AdaptationSelfTest OK ($checks sprawdzeń)")
}
