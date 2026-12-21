package vagsuite.kline

import vagsuite.util.u8
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Test elementów wykonawczych: sterownik po kolei włącza swoje wyjścia (zawory, przekaźniki, wskaźniki), a tester
 * patrzy, czy coś się dzieje.
 *
 * Każdy krok TO PRAWDZIWE WŁĄCZENIE wyjścia, więc nic nie dzieje się samo: sesja czeka na polecenie z [Next]
 * i [Activate], a między nimi tylko podtrzymuje łączność. Tak działa też referencyjny kw1281test, który przed
 * każdym krokiem czeka na klawisz.
 *
 * Dwa protokoły, dwa rytmy:
 * - KW1281 (EDC15, zegary): [Next] włącza kolejne wyjście i od razu je pokazuje — jedno polecenie na krok.
 * - KWP2000 (EDC16): wyjście jest najpierw POKAZANE, potem [Activate] je włącza, a dopiero [Next] przechodzi do
 *   następnego. Przy wejściu do trybu żadne wyjście nie jest jeszcze włączone.
 *
 * Wszystko wraca przez [Listener]; sesja niczego nie ponawia sama.
 */
class OutputTestSession(
    private val openPort: () -> vagsuite.io.SerialTransport,
    private val address: Int = EcuModules.EngineAddress,
    private val family: EcuFamily = EcuFamily.Edc15,
) {
    interface Listener {
        /** Sesja otwarta; żadne wyjście nie jest jeszcze włączone. [kwp] = protokół z osobnym krokiem włączenia. */
        fun Connected(text: String, kwp: Boolean)

        /**
         * Pokazano wyjście numer [step] (od 1). W KW1281 jest już włączone; w KWP2000 czeka na [Activate].
         * [code] to kod wyjścia, nazwę daje [OutputTestNames].
         */
        fun Shown(step: Int, code: Int, active: Boolean)

        /** Wyjście z kroku [step] zostało włączone (KWP2000). */
        fun Activated(step: Int, code: Int)

        /** Lista wyjść się skończyła: [reason] opisuje, czym (koniec listy, zapętlenie, brak stanu). */
        fun Finished(reason: String)

        /** Sterownik odmówił testu — nie obsługuje go albo wymaga logowania. */
        fun Refused(why: String)

        fun Closed(why: String?)

        fun Log(line: String)
    }

    private sealed class Cmd {
        object Next : Cmd()
        object Activate : Cmd()
    }

    private val queue = LinkedBlockingQueue<Cmd>()
    private val stopping = AtomicBoolean(false)
    private val alive = AtomicBoolean(false)

    val Running: Boolean get() = alive.get()

    var TraceSink: ((String) -> Unit)? = null
    private val trace = java.util.ArrayDeque<String>()

    @Volatile var Protocol: String = ""
        private set

    fun Start(listener: Listener) {
        synchronized(this) {
            if (alive.get()) return
            queue.clear()
            stopping.set(false)
            alive.set(true)
            val t = Thread({ run(listener) }, "output-test")
            t.isDaemon = true
            t.start()
        }
    }

    /** Kończy sesję: porzuca nie wysłane polecenia i zamyka tryb testu, zanim zamknie łączność. */
    fun Stop() {
        stopping.set(true)
        queue.clear()
    }

    /** Pokaż (KWP2000) albo włącz i pokaż (KW1281) następne wyjście. */
    fun Next() { if (alive.get()) queue.add(Cmd.Next) }

    /** KWP2000: włącz wyjście, które jest teraz pokazane. */
    fun Activate() { if (alive.get()) queue.add(Cmd.Activate) }

    private fun run(l: Listener) {
        var why: String? = null
        var link: KLineLink? = null
        var session: IKLineSession? = null
        var kwpEntered = false
        try {
            val lk = KLineLink(openPort(), 9600, true, false)
            link = lk
            if (TraceSink != null) lk.Trace = { line -> addTrace(line) }
            val quiet = System.nanoTime()
            while (lk.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) { }

            val s = EcuConnect.Open(lk, address, family)
            if (s !is Kw1281Session && s !is Kwp2000Session) {
                try { s.Dispose() } catch (_: Exception) { }
                throw KLineException("ten sterownik odpowiada " + s.Protocol + "; test wyjść go nie obsługuje")
            }
            session = s
            Protocol = s.Protocol
            if (s is Kwp2000Session) s.StartDiagnosticSession()

            val text = ArrayList<String>()
            for (line in s.Identify()) if (line.isNotEmpty() && line.trim().all { it.code in 32..126 }) text.add(line.trim())
            l.Log(EcuModules.describe(address) + " [" + s.Protocol + "]: " + text.joinToString("  "))
            l.Connected(text.joinToString("  "), s is Kwp2000Session)

            var step = 0
            var first = -1
            var ended = false
            var shownCode = -1
            var activated = false

            while (!stopping.get()) {
                val cmd = queue.poll(400, TimeUnit.MILLISECONDS)
                if (cmd == null) {
                    s.KeepAlive()
                    continue
                }
                if (ended) continue
                if (s is Kw1281Session) {
                    if (cmd !is Cmd.Next) continue
                    val code = s.ActuatorTest()
                    if (code == null) { l.Refused("sterownik odmówił testu wyjść"); ended = true; continue }
                    if (code == OutputTestNames.EndCode) { l.Finished("koniec listy wyjść"); ended = true; continue }
                    step++
                    l.Shown(step, code, true)
                } else {
                    val d = s as Kwp2000Session
                    if (!kwpEntered) {
                        try {
                            d.StartRoutine(0xB8, 0x00, 0x00)        // wyliczenie
                            d.StartRoutine(0xB8, 0x01, 0x02)        // wejście w test wyjść
                            kwpEntered = true
                        } catch (e: KLineException) {
                            l.Refused(e.message ?: "odmowa wejścia w test wyjść"); ended = true; continue
                        }
                        val code = KwpState(d)
                        if (code == null) { l.Finished("sterownik nie podał żadnego wyjścia"); ended = true; continue }
                        first = code; shownCode = code; step = 1; activated = false
                        if (code == OutputTestNames.EndCode) { l.Finished("koniec listy wyjść"); ended = true; continue }
                        l.Shown(step, code, false)
                        continue
                    }
                    when (cmd) {
                        Cmd.Activate -> {
                            if (activated || shownCode < 0) continue
                            d.StartRoutine(0xB9, 0x01, 0x02)         // 31 B9: włącz pokazane wyjście
                            try { d.StartRoutine(0xBA, 0x01, 0x02) } catch (_: KLineException) { }   // odczyt reakcji
                            activated = true
                            l.Activated(step, shownCode)
                        }
                        Cmd.Next -> {
                            // Jeśli wyjście nie było włączone, ten sam 31 B9 by je teraz WŁĄCZYŁ, a nie przeszedł dalej:
                            // sterownik liczy naciśnięcia, nie wie, co tester widział. Dlatego przejście bez włączenia
                            // wymaga najpierw włączenia — w aplikacji to dwa osobne przyciski.
                            if (!activated) { l.Log("Najpierw włącz to wyjście — pominięcie wymaga dwóch kroków sterownika."); continue }
                            d.StartRoutine(0xB9, 0x01, 0x02)         // 31 B9: przejdź dalej
                            activated = false
                            val code = KwpState(d)
                            if (code == null) { l.Finished("sterownik nie podał kolejnego wyjścia"); ended = true; continue }
                            if (code == OutputTestNames.EndCode) { l.Finished("koniec listy wyjść"); ended = true; continue }
                            if (code == first) { l.Finished("lista się zapętliła — przeszedłeś wszystkie wyjścia"); ended = true; continue }
                            shownCode = code; step++
                            l.Shown(step, code, false)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            why = e.message ?: e.toString()
            dumpTrace(why)
        } finally {
            // Wyjście z trybu testu przed zamknięciem łączności: sterownik nie ma zostać z włączonym wyjściem.
            try { (session as? Kwp2000Session)?.let { if (kwpEntered) it.StopRoutine(0xB8, 0x01, 0x02) } } catch (_: Throwable) { }
            try { session?.Dispose() } catch (_: Exception) { }
            try { link?.close() } catch (_: Exception) { }
            alive.set(false)
            try { l.Closed(why) } catch (_: Exception) { }
        }
    }

    /**
     * Kod bieżącego wyjścia z rekordu stanu (31 BA 01 02): 71 BA 01 02 03 03 starszy młodszy. Między rekordami
     * stanu sterownik wstawia rekordy wartości na żywo, więc czytamy do kilku razy, aż trafi się rekord stanu.
     */
    private fun KwpState(d: Kwp2000Session): Int? {
        for (attempt in 0 until 8) {
            val r = d.StartRoutine(0xBA, 0x01, 0x02)
            if (r.size >= 8 && r.u8(4) == 0x03 && r.u8(5) == 0x03) return (r.u8(6) shl 8) or r.u8(7)
        }
        return null
    }

    private fun addTrace(line: String) {
        synchronized(trace) {
            if (trace.size >= 400) trace.removeFirst()
            trace.addLast(line)
        }
    }

    private fun dumpTrace(why: String) {
        val sink = TraceSink ?: return
        val text = synchronized(trace) { trace.joinToString("\n") }
        if (text.isNotEmpty()) sink("$why\n$text")
    }
}
