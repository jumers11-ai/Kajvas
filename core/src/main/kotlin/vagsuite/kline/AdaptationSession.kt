package vagsuite.kline

import vagsuite.io.SerialTransport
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
        var session: Kw1281Session? = null
        try {
            val lk = KLineLink(openPort(), 9600, true, false)
            link = lk
            if (TraceSink != null) lk.Trace = { line -> addTrace(line) }

            // An ECU still sending would garble the 5-baud wake-up — wait for 300 ms of silence, at most 6 s.
            val quiet = System.nanoTime()
            var busy = 0
            while (lk.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) busy++
            if (busy > 0) addTrace("$busy byte(s) on the line before the wake-up")

            val s = KLineConnect.Open(lk, address, false, false)
            if (s !is Kw1281Session) {
                // Adaptation channels are a KW1281 idea. A KWP2000 controller has its own, different mechanism
                // (long coding and service 0x3B), which this app does not implement — saying so is better than
                // sending blocks a controller never asked for.
                try { s.Dispose() } catch (_: Exception) { }
                throw KLineException(
                    "this controller answers " + s.Protocol + "; adaptation channels here are a KW1281 function",
                )
            }
            session = s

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
                when (cmd) {
                    is Cmd.Read -> {
                        val a = s.AdaptationRead(cmd.channel)
                        if (a == null) l.Refused(cmd.channel, "read")
                        else l.Read(a.channel, a.value)
                    }
                    is Cmd.Test -> {
                        val a = s.AdaptationTest(cmd.channel, cmd.value)
                        if (a == null) l.Refused(cmd.channel, "test")
                        else l.Tested(a.channel, a.value)
                    }
                    is Cmd.Login -> {
                        val lines = s.Login(cmd.code, cmd.workshopCode)
                        l.LoggedIn(lines != null, lines?.joinToString("  ") ?: "")
                    }
                    is Cmd.Save -> {
                        // The one operation that changes the car. If anything throws between here and the
                        // controller's answer, the outcome is genuinely unknown and is reported as such.
                        val a = try {
                            s.AdaptationSave(cmd.channel, cmd.value, cmd.workshopCode)
                        } catch (e: Throwable) {
                            l.SaveUnknown(cmd.channel, cmd.value, e.message ?: e.toString())
                            throw e
                        }
                        if (a == null) {
                            l.Refused(cmd.channel, "save")
                        } else {
                            // A write is worth verifying: read the channel back and report what is there now.
                            val back = try { s.AdaptationRead(cmd.channel)?.value } catch (_: Throwable) { null }
                            l.Saved(a.channel, a.value, back)
                        }
                    }
                }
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
