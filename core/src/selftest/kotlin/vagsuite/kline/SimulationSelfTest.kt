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

private class SimRec : AdaptationSession.Listener {
    val events: MutableList<String> = Collections.synchronizedList(ArrayList())
    override fun Connected(text: String) { events.add("connected") }
    override fun Read(channel: Int, value: Int) { events.add("read $channel=$value") }
    override fun Tested(channel: Int, value: Int) { events.add("tested $channel=$value") }
    override fun Saved(channel: Int, value: Int, readBack: Int?) { events.add("saved $channel=$value back=$readBack") }
    override fun SaveUnknown(channel: Int, value: Int, why: String) { events.add("unknown $channel=$value") }
    override fun Refused(channel: Int, operation: String) { events.add("refused $operation $channel") }
    override fun LoggedIn(accepted: Boolean, text: String) { events.add("login") }
    override fun Closed(why: String?) { events.add("closed") }
    override fun Log(line: String) { }
    fun await(what: String, ms: Long = 6000): Boolean {
        val deadline = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < deadline) {
            synchronized(events) { if (events.contains(what)) return true }
            Thread.sleep(10)
        }
        return false
    }
}

/** Jedno połączenie z adapterem „Simulation": sesja, odczyt jednej wartości, zamknięcie. */
private fun readChannel(address: Int, channel: Int, family: EcuFamily = EcuFamily.Edc15): Int? {
    val rec = SimRec()
    val s = AdaptationSession({ Simulation.openKLine() }, address, family)
    s.Start(rec)
    try {
        if (!rec.await("connected")) return null
        s.Read(channel)
        val deadline = System.nanoTime() + 6_000_000_000L
        while (System.nanoTime() < deadline) {
            synchronized(rec.events) {
                rec.events.firstOrNull { it.startsWith("read $channel=") }?.let { return it.substringAfter("=").toInt() }
            }
            Thread.sleep(10)
        }
        return null
    } finally {
        s.Stop()
    }
}

fun main() {
    Simulation.reset()

    // ---- profile: katalog, identyfikacja i wartości pomiarowe
    same(SimModules.of(0x03).partNumber, "SIM-03-0001", "numer części wynika z adresu")
    same(SimModules.of(0x03).partNumber.length, 11, "numer części ma 11 znaków, jak w identyfikacji VAG")
    for (m in EcuModules.All) {
        val p = SimModules.of(m.address)
        ck(p.name == m.name, "profil ${m.code} nosi nazwę z katalogu")
        ck(p.channels.isNotEmpty(), "profil ${m.code} ma kanały adaptacji")
    }
    same(SimModules.triplets(SimModules.of(0x03), 0, false), null, "grupa 0 nie istnieje")
    same(SimModules.triplets(SimModules.of(0x03), 17, false), null, "grupa 17 nie istnieje")
    for (g in 1..16) {
        val t = SimModules.triplets(SimModules.of(0x17), g, false)
        ck(t != null && t.size == 12, "grupa $g ma cztery trójki")
        ck(t!!.all { it in 0..255 }, "grupa $g: wszystkie bajty mieszczą się w bajcie")
    }
    val running = SimModules.triplets(SimModules.of(0x01), 1, false)!!
    val stopped = SimModules.triplets(SimModules.of(0x01), 1, true)!!
    same(running[0], 0x01, "silnik: pierwsza trójka to obroty")
    ck(running[1] * running[2] / 5 in 400..800, "obroty pracującego silnika: ${running[1] * running[2] / 5}")
    same(stopped[1] * stopped[2], 0, "stojący silnik ma zero obrotów")

    // ---- połączenie z KAŻDYM modułem z katalogu: te same klasy sesji, które używa aplikacja
    for (m in EcuModules.All) {
        val r = FaultCodeSession({ Simulation.openKLine() }, m.address).Read()
        val expected = SimModules.of(m.address).faults.size
        ck(r.ecu.contains("SIM-%02X-0001".format(m.address)), "moduł ${m.code}: identyfikacja w wyniku: ${r.ecu}")
        same(r.codes.size, expected, "moduł ${m.code}: liczba błędów z profilu")
    }

    // ---- kasowanie: znikają ustąpione błędy, trwała usterka wraca; stan przeżywa zamknięcie połączenia
    val before = FaultCodeSession({ Simulation.openKLine() }, 0x01).Read()
    same(before.codes.size, 3, "silnik na starcie ma trzy błędy")
    val after = FaultCodeSession({ Simulation.openKLine() }, 0x01).Clear()
    same(after.codes.size, 1, "po skasowaniu zostaje trwała usterka: ${after.codes.map { it.toString() }}")
    same(after.codes[0].dtc, 17621, "i to jest ta oznaczona jako trwała")
    val again = FaultCodeSession({ Simulation.openKLine() }, 0x01).Read()
    same(again.codes.size, 1, "nowe połączenie widzi stan po skasowaniu")
    same(FaultCodeSession({ Simulation.openKLine() }, 0x25).Clear().codes.size, 0, "moduł bez błędów: pusta lista po skasowaniu")

    // ---- adaptacja: odczyt, zapis i trwałość między połączeniami
    same(readChannel(0x03, 1), 103, "kanał 1 modułu 03 ma wartość początkową z profilu")
    run {
        val rec = SimRec()
        val s = AdaptationSession({ Simulation.openKLine() }, 0x03)
        s.Start(rec)
        ck(rec.await("connected"), "sesja adaptacji na module 03 się otwiera")
        s.Save(1, 555, 0x010203)
        ck(rec.await("saved 1=555 back=555"), "zapis przyjęty i potwierdzony odczytem kontrolnym: ${rec.events}")
        s.Stop()
    }
    same(readChannel(0x03, 1), 555, "kolejne połączenie widzi zapisaną wartość")
    same(readChannel(0x08, 1), 108, "inny moduł ma własne wartości")
    Simulation.reset()
    same(readChannel(0x03, 1), 103, "reset przywraca wartość początkową")

    // ---- sterownik KWP2000 (rodzina EDC16): te same dane przez usługi 18/14 i procedury adaptacji
    val k = FaultCodeSession({ Simulation.openKLine() }, 0x01, EcuFamily.Edc16).Read()
    same(k.codes.size, 3, "EDC16: trzy błędy przez usługę 18")
    ck(k.ecu.contains("SIM-01-0001"), "EDC16: identyfikacja z rekordu 1A 9B: ${k.ecu}")
    same(FaultCodeSession({ Simulation.openKLine() }, 0x01, EcuFamily.Edc16).Clear().codes.size, 1, "EDC16: po skasowaniu zostaje trwała")
    same(readChannel(0x01, 2, EcuFamily.Edc16), 201, "EDC16: kanał 2 przez procedury KWP2000")

    // ---- sonda zapisu do pamięci: pracujący silnik odmawia, stojący przyjmuje
    Simulation.engineRunning = true
    var refused = false
    try { RamProbeSession({ Simulation.openKLine() }, 0x01).Probe(0xC200) } catch (e: EngineRunningException) { refused = true }
    ck(refused, "symulowany silnik pracuje, więc sonda odmawia")
    Simulation.engineRunning = false
    val probe = RamProbeSession({ Simulation.openKLine() }, 0x01).Probe(0xC200)
    ck(probe.accepted, "przy stojącym silniku sonda przechodzi: ${probe.verdict}")
    Simulation.engineRunning = true

    println("SimulationSelfTest OK ($checks sprawdzeń)")
}
