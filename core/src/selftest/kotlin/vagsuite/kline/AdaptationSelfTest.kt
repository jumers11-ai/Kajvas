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

    // ---- sterownik mówiący KWP2000: żadnych bloków adaptacji, tylko czytelny komunikat
    val kwp = SimulatedKw1281Ecu().apply {
        ExpectedKwpBaud = 9600
        WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
    }
    val rec2 = Recorder()
    val s2 = AdaptationSession({ kwp }, 0x01)
    s2.Start(rec2)
    ck(rec2.await("closed"), "sesja na sterowniku KWP2000 kończy się, zamiast wisieć")
    ck(rec2.closedWhy?.contains("KW1281") == true, "komunikat mówi, czego brakuje: ${rec2.closedWhy}")
    ck(!rec2.connected, "nie zgłasza połączenia, którego nie ma")
    ck(kwp.TitlesSeen.none { it == 0x21 || it == 0x22 || it == 0x2A || it == 0x2B },
        "do sterownika KWP2000 nie poszedł żaden blok adaptacji: ${kwp.TitlesSeen}")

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

    println("AdaptationSelfTest OK ($checks sprawdzeń)")
}
