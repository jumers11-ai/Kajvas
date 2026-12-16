package vagsuite.kline

import vagsuite.io.SerialTransport
import vagsuite.util.u8
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A session for adaptation channels: log in, read a channel, try a value, store a value.
 *
 * Unlike the fault-code session, this one is KEPT OPEN. A tried value (block 22) lives only as long as the
 * session does — the controller forgets it the moment communication ends — so testing a value and then deciding
 * whether to store it is only possible inside one session. That is also why this runs on its own thread with a
 * keep-alive: the controller drops the session after about a second of silence, and the user needs minutes.
 *
 * Everything here is reported through [Listener]; nothing is retried by itself. In particular a failed store is
 * never repeated automatically, because a store that failed on the way back may well have been carried out.
 *
 * @param address the controller to address, as [EcuModules] numbers them. Adaptation channels exist in most
 *   controllers, not only the engine.
 */
class AdaptationSession(
    private val openPort: () -> SerialTransport,
    private val address: Int = EcuModules.EngineAddress,
    /**
     * Wybudzenie szybkie (ISO 14230) zamiast 5-bodowego.
     *
     * Potrzebne przy nowszych sterownikach EDC16, które po zimnym starcie ignorują wybudzenie 5-bodowe.
     * Dla EDC15 musi zostać wyłączone: on też odpowiada pod adresem 01, ale wybudzenia szybkiego nie znosi.
     */
    private val fastInit: Boolean = false,
) {

    /** What the session reports back. Every callback runs on the session's own thread. */
    interface Listener {
        /** The session is open; [text] is the controller's identification. */
        fun Connected(text: String)

        /** A channel was read (block 21). */
        fun Read(channel: Int, value: Int)

        /** A value is being tried in the controller (block 22) but is NOT stored. */
        fun Tested(channel: Int, value: Int)

        /** A value was stored (block 2A) and read back; [value] is what the controller reports now. */
        fun Saved(channel: Int, value: Int, readBack: Int?)

        /**
         * A store was sent but the session broke before the controller's answer arrived: it is NOT known
         * whether the value was written. The channel must be read again, with a new session.
         */
        fun SaveUnknown(channel: Int, value: Int, why: String)

        /**
         * The controller refused the operation with a NAK: for a read, that means the channel does not exist.
         * [operation] is "read", "test" or "save" — the UI translates it, the core stays language-neutral.
         */
        fun Refused(channel: Int, operation: String)

        /** A login was accepted (true) or refused (false). */
        fun LoggedIn(accepted: Boolean, text: String)

        /** The session ended: [why] is null when it was stopped on request. */
        fun Closed(why: String?)

        /** Progress and protocol lines, for the log. */
        fun Log(line: String)
    }

    private sealed class Cmd {
        class Read(val channel: Int) : Cmd()
        class Test(val channel: Int, val value: Int) : Cmd()
        class Save(val channel: Int, val value: Int, val workshopCode: Int) : Cmd()
        class Login(val code: Int, val workshopCode: Int) : Cmd()
    }

    private val queue = LinkedBlockingQueue<Cmd>()
    private val stopping = AtomicBoolean(false)
    private val alive = AtomicBoolean(false)
    private var worker: Thread? = null

    /** The session's thread is running. */
    val Running: Boolean get() = alive.get()

    /** Receives the K-line trace when the session fails. */
    var TraceSink: ((String) -> Unit)? = null

    /** Protokół, którym odpowiedział sterownik: „KW1281" albo „KWP2000". Pusty przed połączeniem. */
    @Volatile var Protocol: String = ""
        private set

    private val trace = java.util.ArrayDeque<String>()

    fun Start(listener: Listener) {
        synchronized(this) {
            if (alive.get()) return
            queue.clear()
            stopping.set(false)
            alive.set(true)
            val t = Thread({ run(listener) }, "adaptation")
            t.isDaemon = true
            worker = t
            t.start()
        }
    }

    /**
     * Asks the session to end. Returns at once: the thread notices within the keep-alive interval, closes the
     * session properly (block 06) and reports [Listener.Closed]. Pending commands are dropped — a command that
     * has not been sent must not be sent on the way out.
     */
    fun Stop() {
        stopping.set(true)
        queue.clear()
    }

    fun Read(channel: Int) { if (alive.get()) queue.add(Cmd.Read(channel)) }
    fun Test(channel: Int, value: Int) { if (alive.get()) queue.add(Cmd.Test(channel, value)) }
    fun Save(channel: Int, value: Int, workshopCode: Int) {
        if (alive.get()) queue.add(Cmd.Save(channel, value, workshopCode))
    }
    fun Login(code: Int, workshopCode: Int) { if (alive.get()) queue.add(Cmd.Login(code, workshopCode)) }

    private fun run(l: Listener) {
        var why: String? = null
        var link: KLineLink? = null
        var session: IKLineSession? = null
        try {
            val lk = KLineLink(openPort(), 9600, true, false)
            link = lk
            if (TraceSink != null) lk.Trace = { line -> addTrace(line) }

            // An ECU still sending would garble the 5-baud wake-up — wait for 300 ms of silence, at most 6 s.
            val quiet = System.nanoTime()
            var busy = 0
            while (lk.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) busy++
            if (busy > 0) addTrace("$busy byte(s) on the line before the wake-up")

            val s = KLineConnect.Open(lk, address, fastInit, false)
            if (s !is Kw1281Session && s !is Kwp2000Session) {
                try { s.Dispose() } catch (_: Exception) { }
                throw KLineException("this controller answers " + s.Protocol + "; adaptation is not implemented for it")
            }
            session = s
            Protocol = s.Protocol
            // KWP2000 odmawia wszystkiego, dopóki sesja diagnostyczna nie jest otwarta.
            if (s is Kwp2000Session) s.StartDiagnosticSession()

            val text = ArrayList<String>()
            for (line in s.Identify()) if (line.isNotEmpty() && printable(line) == line.trim()) text.add(line.trim())
            val ident = text.joinToString("  ")
            l.Log(EcuModules.describe(address) + " [" + s.Protocol + "]: " + ident)
            l.Connected(ident)

            while (!stopping.get()) {
                val cmd = queue.poll(400, TimeUnit.MILLISECONDS)
                if (cmd == null) {
                    s.KeepAlive()
                    continue
                }
                if (s is Kw1281Session) Kw1281Command(s, cmd, l) else KwpCommand(s as Kwp2000Session, cmd, l)
            }
        } catch (e: Throwable) {
            why = e.message ?: e.toString()
            dumpTrace(why)
        } finally {
            try { session?.Dispose() } catch (_: Exception) { }
            try { link?.close() } catch (_: Exception) { }
            alive.set(false)
            worker = null
            try { l.Closed(why) } catch (_: Exception) { }
        }
    }

    /** KW1281: bloki 21 (odczyt), 22 (test), 2A (zapis) i 2B (logowanie). */
    private fun Kw1281Command(s: Kw1281Session, cmd: Cmd, l: Listener) {
        when (cmd) {
            is Cmd.Read -> {
                val a = s.AdaptationRead(cmd.channel)
                if (a == null) l.Refused(cmd.channel, "read") else l.Read(a.channel, a.value)
            }
            is Cmd.Test -> {
                val a = s.AdaptationTest(cmd.channel, cmd.value)
                if (a == null) l.Refused(cmd.channel, "test") else l.Tested(a.channel, a.value)
            }
            is Cmd.Login -> {
                val lines = s.Login(cmd.code, cmd.workshopCode)
                l.LoggedIn(lines != null, lines?.joinToString("  ") ?: "")
            }
            is Cmd.Save -> {
                // Jedyna operacja zmieniająca auto. Gdy cokolwiek poleci między wysłaniem a odpowiedzią,
                // wynik jest naprawdę nieznany i tylko tak wolno go podać.
                val a = try {
                    s.AdaptationSave(cmd.channel, cmd.value, cmd.workshopCode)
                } catch (e: Throwable) {
                    l.SaveUnknown(cmd.channel, cmd.value, e.message ?: e.toString())
                    throw e
                }
                if (a == null) l.Refused(cmd.channel, "save")
                else {
                    val back = try { s.AdaptationRead(cmd.channel)?.value } catch (_: Throwable) { null }
                    l.Saved(a.channel, a.value, back)
                }
            }
        }
    }

    /**
     * KWP2000 (EDC16 i pokrewne): adaptacja to rodzina procedur startRoutineByLocalIdentifier (31) z numerami
     * B8/B9/BA/BB i stałym podselektorem „01 03", zakończona stopRoutine (32) B8.
     *
     * Podselektor „01 03" musi być w każdej z nich — bez niego sterownik odpowiada odmową „zły format".
     */
    private fun KwpCommand(s: Kwp2000Session, cmd: Cmd, l: Listener) {
        when (cmd) {
            is Cmd.Login -> {
                // W KWP2000 odpowiednikiem nie jest logowanie, tylko dostęp zabezpieczający (usługa 27) — inny
                // mechanizm i inny kod. Rozróżnienie jest tu celowe i przenoszone do interfejsu.
                val ok = s.SecurityAccess(0x03, cmd.code.toLong())
                unlocked = ok
                l.LoggedIn(ok, if (ok) "dostęp zabezpieczający przyznany" else "")
            }
            is Cmd.Read -> KwpChannelOp(
                s, cmd.channel, l, "read",
                measure = { KwpReadValue(s) },
                report = { v -> l.Read(cmd.channel, v) },
            )
            is Cmd.Test -> KwpChannelOp(
                s, cmd.channel, l, "test",
                measure = {
                    s.StartRoutine(0xB9, 0x01, 0x03, (cmd.value shr 8) and 0xFF, cmd.value and 0xFF)
                    KwpReadValue(s)
                },
                report = { v -> l.Tested(cmd.channel, v) },
            )
            is Cmd.Save -> {
                var sent = false
                try {
                    KwpEnter(s)
                    KwpSelect(s, cmd.channel)
                    s.StartRoutine(0xB9, 0x01, 0x03, (cmd.value shr 8) and 0xFF, cmd.value and 0xFF)
                    // Kod warsztatu odsyłany jest ten, który sterownik ma u siebie — czytamy go z rekordu
                    // identyfikacyjnego, zamiast kazać go wpisywać i ryzykować nadpisanie cudzym.
                    val wsc = KwpWorkshopCode(s)
                    sent = true
                    s.StartRoutine(
                        0xBB, 0x01, 0x03, (cmd.value shr 8) and 0xFF, cmd.value and 0xFF,
                        wsc[0], wsc[1], wsc[2], wsc[3], wsc[4], wsc[5],
                    )
                    val back = try { KwpReadValue(s) } catch (_: Throwable) { -1 }
                    // Zdarzenie dopiero po zamknięciu procedury: operacja jest skończona wtedy, gdy sterownik
                    // wyszedł z trybu adaptacji, a nie wtedy, gdy oddał wartość.
                    KwpExit(s)
                    l.Saved(cmd.channel, cmd.value, if (back >= 0) back else null)
                } catch (e: Throwable) {
                    // Sterownik, który odmówił, na pewno nie zapisał — to nie jest „nieznany wynik". Nieznany
                    // jest tylko wtedy, gdy odpowiedź w ogóle nie dotarła: wtedy zapis mógł się wykonać.
                    val refused = e is KLineException && e.InSync
                    if (sent && !refused) {
                        l.SaveUnknown(cmd.channel, cmd.value, e.message ?: e.toString())
                    } else {
                        l.Refused(cmd.channel, "save")
                        l.Log("kanał ${cmd.channel}: " + (e.message ?: "odmowa zapisu"))
                    }
                    try { KwpExit(s) } catch (_: Throwable) { }
                    if (sent && !refused) throw e
                }
            }
        }
    }

    /** Czy dostęp zabezpieczający został przyznany w tej sesji (KWP2000). */
    @Volatile private var unlocked = false

    /**
     * Jedna operacja na kanale: wejście, wybór, pomiar, wyjście — i dopiero wtedy zgłoszenie wyniku.
     *
     * Kolejność ma znaczenie: dopóki procedura nie jest zamknięta, sterownik jest w trybie adaptacji, więc
     * zgłoszenie wyniku wcześniej oznaczałoby, że kolejne polecenie trafia w sterownik, który jeszcze nie wyszedł.
     */
    private inline fun KwpChannelOp(
        s: Kwp2000Session,
        channel: Int,
        l: Listener,
        operation: String,
        measure: () -> Int,
        report: (Int) -> Unit,
    ) {
        try {
            KwpEnter(s)
            KwpSelect(s, channel)
            val value = measure()
            KwpExit(s)
            report(value)
        } catch (e: KLineException) {
            // Odmowa sterownika to jego sposób na „nie ma takiego kanału" albo „najpierw dostęp zabezpieczający".
            l.Refused(channel, operation)
            l.Log(
                "kanał $channel: " + (e.message ?: "odmowa") +
                    if (!unlocked) " (możliwe, że ten kanał wymaga dostępu zabezpieczającego)" else "",
            )
            try { KwpExit(s) } catch (_: Throwable) { }
        }
    }

    private fun KwpEnter(s: Kwp2000Session) {
        s.StartRoutine(0xB8, 0x00, 0x00)        // wyliczenie kanałów
        s.StartRoutine(0xB8, 0x01, 0x03)        // start adaptacji
    }

    private fun KwpSelect(s: Kwp2000Session, channel: Int) {
        s.StartRoutine(0xB9, 0x01, 0x03, channel and 0xFF)
    }

    private fun KwpExit(s: Kwp2000Session) {
        s.StopRoutine(0xB8, 0x01, 0x03)
    }

    /**
     * Bieżąca wartość kanału (31 BA 01 03).
     *
     * Odpowiedź: 71 BA 01 03 stan 03 starszy młodszy [04 a b c …]. Liczymy od bajtu usługi, więc wartość jest
     * pod indeksami 6 i 7 — przesunięcie o bajt dałoby liczbę wyglądającą sensownie i nieprawdziwą.
     */
    private fun KwpReadValue(s: Kwp2000Session): Int {
        val r = s.StartRoutine(0xBA, 0x01, 0x03)
        if (r.size < 8) throw KLineException("krótka odpowiedź adaptacji [" + KLineLink.Hex(r) + "]")
        return ((r.u8(6) shl 8) or r.u8(7))
    }

    /** Sześciobajtowy kod warsztatu z rekordu identyfikacyjnego 1A 9B (offset 21 w rekordzie). */
    private fun KwpWorkshopCode(s: Kwp2000Session): IntArray {
        val r = s.Request(0x1A, 0x9B)
        // r: 5A 9B <rekord…>; kod warsztatu to sześć bajtów od 21. pozycji rekordu.
        if (r.size < 28) throw KLineException("rekord 1A 9B za krótki [" + KLineLink.Hex(r) + "]")
        return IntArray(6) { r.u8(22 + it) }
    }

    private fun printable(s: String): String {
        val sb = StringBuilder()
        for (ch in s) if (ch.code >= 0x20 && ch.code < 0x7F) sb.append(ch)
        return sb.toString().trim()
    }

    private fun addTrace(line: String) {
        trace.addLast(line)
        while (trace.size > 4000) trace.removeFirst()
    }

    private fun dumpTrace(why: String) {
        val sink = TraceSink ?: return
        if (trace.isEmpty()) return
        val sb = StringBuilder()
        for (line in trace) sb.append(line).append('\n')
        sb.append("--- ").append(why).append('\n')
        try { sink(sb.toString()) } catch (_: Exception) { }
        trace.clear()
    }
}
