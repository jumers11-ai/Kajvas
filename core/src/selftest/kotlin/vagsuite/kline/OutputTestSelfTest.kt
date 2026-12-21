package vagsuite.kline

import java.util.Collections

private var checks = 0
private fun ck(c: Boolean, what: String) { checks++; if (!c) throw IllegalStateException("FAILED: $what") }
private fun <T> same(a: T, e: T, what: String) { checks++; if (a != e) throw IllegalStateException("FAILED: $what — oczekiwano <$e>, jest <$a>") }

private class OutRec : OutputTestSession.Listener {
    val events: MutableList<String> = Collections.synchronizedList(ArrayList())
    val shown: MutableList<Int> = Collections.synchronizedList(ArrayList())
    @Volatile var kwp = false
    override fun Connected(text: String, kwp: Boolean) { this.kwp = kwp; events.add("connected") }
    override fun Shown(step: Int, code: Int, active: Boolean) { shown.add(code); events.add("shown $step ${"%04X".format(code)} $active") }
    override fun Activated(step: Int, code: Int) { events.add("activated $step ${"%04X".format(code)}") }
    override fun Finished(reason: String) { events.add("finished") }
    override fun Refused(why: String) { events.add("refused") }
    override fun Closed(why: String?) { events.add("closed") }
    override fun Log(line: String) { events.add("log: $line") }
    fun count(prefix: String) = synchronized(events) { events.count { it.startsWith(prefix) } }
    fun await(prefix: String, n: Int = 1, ms: Long = 8000): Boolean {
        val end = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < end) { if (count(prefix) >= n) return true; Thread.sleep(10) }
        return false
    }
}

private fun open(address: Int, family: EcuFamily): Triple<OutputTestSession, OutRec, SimulatedKw1281Ecu> {
    val sim = Simulation.openKLine() as SimulatedKw1281Ecu
    val rec = OutRec()
    val s = OutputTestSession({ sim }, address, family)
    s.Start(rec)
    ck(rec.await("connected"), "sesja testu wyjść na ${"%02X".format(address)} się otwiera")
    return Triple(s, rec, sim)
}

fun main() {
    Simulation.reset()

    // ---- nazwy
    ck(OutputTestNames.label(0x0243).contains("N75"), "znana nazwa: ${OutputTestNames.label(0x0243)}")
    same(OutputTestNames.vagNumber(0x04F1), "01265", "kod 0x04F1 to numer VAG 01265, jak w dokumentacji")
    ck(OutputTestNames.name(0x1234) == null && OutputTestNames.label(0x1234).contains("04660"), "nieznany kod pokazuje numer VAG, nie zgaduje nazwy")

    // ---- KW1281, silnik: nic się nie włącza samo; każde Next włącza jedno wyjście
    run {
        val (s, rec, sim) = open(0x01, EcuFamily.Edc15)
        ck(!rec.kwp, "EDC15 to KW1281, bez osobnego kroku włączenia")
        Thread.sleep(900)                                      // sesja żyje sama, ale nic nie włącza
        same(sim.OutputActivations.size, 0, "po połączeniu żadne wyjście nie jest włączone")
        for (i in 1..4) { s.Next(); ck(rec.await("shown", i), "wyjście $i pokazane") }
        same(sim.OutputActivations.toList(), listOf(0x0243, 0x04F1, 0x04F2, 0x0480), "włączone w kolejności z listy sterownika")
        same(rec.shown.toList(), listOf(0x0243, 0x04F1, 0x04F2, 0x0480), "pokazane to samo, co włączone")
        s.Next(); ck(rec.await("finished"), "po ostatnim wyjściu koniec listy")
        same(sim.OutputActivations.size, 4, "koniec listy niczego nie włącza")
        s.Stop(); ck(rec.await("closed"), "sesja się zamyka")
    }

    // ---- KW1281, zegary: sześć wskaźników, potem koniec
    run {
        val (s, rec, sim) = open(0x17, EcuFamily.Edc15)
        for (i in 1..6) { s.Next(); ck(rec.await("shown", i), "wskaźnik $i") }
        s.Next(); ck(rec.await("finished"), "koniec listy zegarów")
        ck(OutputTestNames.name(rec.shown[0]) == "Obrotomierz", "pierwszy to obrotomierz")
        s.Stop(); rec.await("closed")
    }

    // ---- moduł bez testów: od razu koniec, nic nie włączone
    run {
        val (s, rec, sim) = open(0x03, EcuFamily.Edc15)
        s.Next(); ck(rec.await("finished"), "moduł bez testów kończy od razu")
        same(sim.OutputActivations.size, 0, "i niczego nie włączył")
        s.Stop(); rec.await("closed")
    }

    // ---- KWP2000 (EDC16): pokazanie, włączenie i przejście to trzy osobne kroki
    run {
        val (s, rec, sim) = open(0x01, EcuFamily.Edc16)
        ck(rec.kwp, "EDC16 to KWP2000, z osobnym krokiem włączenia")
        s.Next(); ck(rec.await("shown", 1), "pierwsze wyjście pokazane")
        ck(rec.events.contains("shown 1 0243 false"), "pokazane, ale jeszcze nieaktywne: ${rec.events}")
        same(sim.OutputActivations.size, 0, "samo pokazanie niczego nie włącza")
        s.Next(); Thread.sleep(700)
        same(rec.count("shown"), 1, "przejście bez włączenia jest odrzucone")
        same(sim.OutputActivations.size, 0, "i niczego nie włącza po cichu")
        ck(rec.count("log: Najpierw") == 1, "użytkownik dostaje wyjaśnienie")
        s.Activate(); ck(rec.await("activated"), "włączenie")
        same(sim.OutputActivations.toList(), listOf(0x0243), "włączone dokładnie pokazane wyjście")
        s.Activate(); Thread.sleep(500)
        same(sim.OutputActivations.size, 1, "podwójne Activate nie włącza drugi raz")
        s.Next(); ck(rec.await("shown", 2), "po włączeniu można przejść dalej")
        ck(rec.events.contains("shown 2 04F1 false"), "drugie wyjście: ${rec.events}")
        for (code in listOf(0x04F1, 0x04F2, 0x0480)) {
            s.Activate(); s.Next()
        }
        ck(rec.await("finished"), "po ostatnim wyjściu koniec listy: ${rec.events}")
        same(sim.OutputActivations.toList(), listOf(0x0243, 0x04F1, 0x04F2, 0x0480), "wszystkie cztery, w kolejności")
        s.Stop(); ck(rec.await("closed"), "zamknięcie")
        ck(!sim.OutEntered, "zamknięcie wyszło z trybu testu (32 B8) przed końcem łączności")
    }

    println("OutputTestSelfTest OK ($checks sprawdzeń)")
}
