// A simulated VAG ECU behind a KKL cable, as a SerialTransport: the K-line self-test and the app's simulation mode.
//
//  * 5-baud wake-up: the address is decoded from the TIMING of setBreak() transitions (200 ms per bit, sampled in the
//    middle of each bit; start bit, 7 data bits LSB first, parity bit), then the ECU answers like a real one:
//    sync 55 (250 ms after the stop bit starts), keyword bytes, waits for the inverted KB2.
//  * KW1281 block protocol (ECU sends a byte, tester answers its complement, last byte 03 unacknowledged; the
//    tester's blocks are acknowledged byte by byte the same way), block counter checked on every tester block.
//    Blocks: ident (00 -> F6 ... then ACK), ACK/KeepAlive (09), measuring group (29 -> E7 with 4 triplets, 0A = NAK),
//    fault codes (07 / 05 -> FC ... ACK), ReadRam (01), custom fast read memory (30), EndOutput (06).
//    Fast group 96 of the "fastdiag" patch: standard, streamed (option C) and continuous (option 3) answers.
//  * KWP2000 (ISO 14230): fast init pulse (25 ms low / 25 ms high) or 5-baud + keyword 2031, then framed requests
//    (format byte, target, source, data, checksum): 81 / 82 / 10 / 1A / 21 / 3E, with a pending answer (7F 21 78).
//    The P3 (55 ms between requests) and P4 (5 ms between request bytes) timings of the tester are checked.
//  * Cable echo of every byte written (switchable), a silent mode, a wrong-baud mode.
package vagsuite.kline

import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport

class SimulatedKw1281Ecu : SerialTransport {
    enum class Wake { KW1281, KWP2031 }

    private enum class St { IDLE, WAIT_INV, KW_TX, KW_RX, KWP }

    // ------------------------------------------------------------------ configuration (set by the test)
    @Volatile var Echo = true
    @Volatile var Silent = false              // the ECU says nothing (the cable still echoes)
    @Volatile var Streamed = false            // fast group 96 answers without waiting for complements (option C)
    @Volatile var Continuous = false          // ... and answers again by itself until (counter & 0x3E) == 0 (option 3)
    @Volatile var Patched = true              // group 96 and block 30 exist
    @Volatile var RamAnswers = false          // block 01 answers FE (else NAK 0A)
    @Volatile var FastDataLength = 26         // payload bytes of group 96 (13 words in fastdiag_vars.txt)
    @Volatile var RejectSession89 = false     // KWP: 10 89 refused (7F 10 12), 10 81 accepted
    @Volatile var PendingOnGroup2 = false     // KWP: 21 02 first answers 7F 21 78 (response pending)
    @Volatile var GapCheck = true             // KWP: count P3 / P4 violations
    @Volatile var CorruptComplement = false   // KW1281: the next complement the ECU sends is wrong
    @Volatile var Address = 0x01              // the address this ECU answers on (01 = engine)
    @Volatile var AnyAddress = false          // tryb symulacji w aplikacji: odpowiada na KAŻDY adres, bierze go z wybudzenia
    @Volatile var Animate = false             // wartości pomiarowe się zmieniają, jak na pracującym sterowniku
    /** Kody wyjść, które sterownik przechodzi w teście elementów wykonawczych (po nich kod końca listy). */
    @Volatile var OutputIds: IntArray = intArrayOf(0x0296, 0x0295, 0x0298)
    @Volatile var OutIndex = 0
    @Volatile var OutEntered = false
    @Volatile var OutActivated = false
    /** Wyjścia faktycznie włączone przez tester, w kolejności — do sprawdzenia w testach. */
    val OutputActivations: MutableList<Int> = java.util.Collections.synchronizedList(ArrayList())
    @Volatile var Module: SimModule? = null   // profil modułu wybranego adresem (tylko przy AnyAddress)
    private var simFaults: MutableList<IntArray>? = null   // [kod, status, trwały?]; null = stałe błędy z testów
    @Volatile var ExpectedKw1281Baud = 9600
    @Volatile var ExpectedKwpBaud = 10400
    val WakeScript = java.util.ArrayDeque<Wake>()   // answers of the successive wake-ups (default: KW1281)

    // ------------------------------------------------------------------ observations
    val ProtocolErrors = ArrayList<String>()
    val WakeLog = ArrayList<String>()
    val TitlesSeen = ArrayList<Int>()         // titles of the KW1281 blocks received from the tester
    val KwpRequests = ArrayList<IntArray>()   // service data of the KWP frames received
    @Volatile var Channels = java.util.concurrent.ConcurrentHashMap<Int, Int>()   // kanały adaptacyjne: numer -> wartość
    val Tested = java.util.concurrent.ConcurrentHashMap<Int, Int>()     // wartości wysłane blokiem 22 (nie zapisane)
    @Volatile var LoginCode = 0x3039                                    // kod przyjmowany przez logowanie (12345)
    @Volatile var LoginNeededToSave = false   // czy zapis bez logowania ma być odrzucony
    @Volatile var LoggedIn = false
    @Volatile var LoginAttempts = 0
    @Volatile var LastLogin: IntArray? = null
    @Volatile var Saves = 0                   // ile razy blok 2A faktycznie zapisał wartość
    @Volatile var SavedWorkshopCode = -1      // kod warsztatu z ostatniego zapisu
    @Volatile var BasicSettingReads = 0       // ile razy czytano w trybie podstawowym (blok 28)
    // --- KWP2000 / EDC16
    @Volatile var Seed = 0x11223344           // ziarno dostępu zabezpieczającego
    @Volatile var SecurityCode = 12233L       // kod, który musi dać poprawny klucz
    @Volatile var Unlocked = false
    @Volatile var SecurityNeededToSave = true
    @Volatile var SecurityNeededToSelect = false
    @Volatile var AdaptEntered = false
    @Volatile var AdaptChannel = -1
    @Volatile var AdaptPending: Int? = null   // wartość testowa z bloku B9 (niezapisana)
    @Volatile var SavedWorkshopCode6: IntArray? = null
    val WorkshopCode6 = intArrayOf(0x78, 0x90, 0x32, 0xB2, 0xB2, 0x6E)
    @Volatile var LongIdent9B = false         // dłuższy rekord 1A 9B, taki jak w EDC16
    // --- ME7: wsad, dostęp zabezpieczający i flaga, którą ustawia logowanie
    @Volatile var Me7Flash: ByteArray? = null      // zawartość pamięci do wydania uploadem
    @Volatile var Me7Base = 0x800000L
    @Volatile var Me7Seed = 0x11223344L            // ziarno podawane przez usługę 27
    @Volatile var Me7Unlocked = false
    @Volatile var Me7Flag = false                  // bit ustawiany przez poprawne logowanie (przyszły P0602)
    @Volatile var Me7UploadOpen = false            // zatrzask uploadu — blokuje liczenie sum
    @Volatile var Me7Matches = 0                   // seria zgodnych sum pod rząd
    @Volatile var Me7TransferExits = 0
    @Volatile var Me7UploadRequests = 0
    private var me7UploadAddr = 0L
    private var me7UploadLeft = 0
    private var me7PendingRange: LongArray? = null  // start, koniec, oczekiwana suma
    @Volatile var KwpFaultsCleared = false    // KWP: service 14 was accepted, so 18 now answers "none stored"
    @Volatile var KwpFaultsRead = 0           // KWP: how many times service 18 was asked
    @Volatile var KwpDtcsWithoutCount = false // KWP: odpowiedź 18 bez bajtu liczby kodów (tak robi część sterowników)
    val BaudHistory = ArrayList<Int>()
    @Volatile var DtrOn = false
    @Volatile var RtsOn = false
    @Volatile var CloseCount = 0
    @Volatile var TesterBytes = 0
    @Volatile var P3Violations = 0
    @Volatile var GapViolations = 0
    @Volatile var MinKwpGapMs = Double.MAX_VALUE
    @Volatile var AnswerCount = 0             // fast group answers produced
    @Volatile var SessionEnded = false        // 06 EndOutput or 82 StopCommunication received
    @Volatile var FastInitSeen = false

    // ------------------------------------------------------------------ SerialTransport
    override val portName: String = "SIM"
    @Volatile override var readTimeout: Int = 1000
    @Volatile override var writeTimeout: Int = 1000
    override var baudRate: Int = 0
        set(value) { field = value; BaudHistory.add(value) }

    override fun setParity(parity: Parity) {}
    override fun setDtr(on: Boolean) { DtrOn = on }
    override fun setRts(on: Boolean) { RtsOn = on }
    override fun close() { CloseCount++ }

    // ------------------------------------------------------------------ receive queue (what the PC reads)
    private class Rx(val readyAt: Long, val value: Int)
    private val rx = java.util.ArrayDeque<Rx>()
    private var lastReady = 0L

    private fun enqueue(b: Int, delayMs: Double = 0.0) {
        val t = maxOf(System.nanoTime() + (delayMs * 1e6).toLong(), lastReady)
        lastReady = t
        rx.addLast(Rx(t, b and 0xFF))
    }

    private fun sleepUntil(t: Long) {
        while (true) {
            val rem = t - System.nanoTime()
            if (rem <= 0) return
            if (rem > 2_000_000L) Thread.sleep(1) else Thread.yield()
        }
    }

    override fun readByte(): Int {
        val deadline = System.nanoTime() + readTimeout * 1_000_000L
        while (true) {
            val head = rx.peekFirst()
            val now = System.nanoTime()
            if (head != null && head.readyAt <= now) { rx.removeFirst(); return head.value }
            if (head == null || head.readyAt > deadline) {
                sleepUntil(deadline)
                throw SerialTimeoutException()
            }
            sleepUntil(head.readyAt)
        }
    }

    override fun clearReceiveBuffer() {
        val now = System.nanoTime()
        while (true) {
            val head = rx.peekFirst() ?: return
            if (head.readyAt > now) return
            rx.removeFirst()
        }
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        for (i in offset until offset + length) {
            val c = bytes[i].toInt() and 0xFF
            TesterBytes++
            if (Echo) enqueue(c)
            if (!Silent) feed(c)
        }
    }

    // ------------------------------------------------------------------ the break line: 5-baud and fast init
    private var initActive = false
    private var initStart = 0L
    private val edges = ArrayList<LongArray>()          // [time, on]

    override fun setBreak(on: Boolean) {
        val now = System.nanoTime()
        if (on && !initActive) {
            initActive = true
            initStart = now
            edges.clear()
        }
        if (!initActive) return
        edges.add(longArrayOf(now, if (on) 1L else 0L))
        if (!on) {
            val el = (now - initStart) / 1e6
            if (el in 15.0..45.0) {                    // 25 ms low pulse: ISO 14230 fast init
                initActive = false
                FastInitSeen = true
                if (!Silent) startKwp()
            } else if (el >= 1700.0) {                 // end of the 9th bit (parity): the stop bit starts
                initActive = false
                decodeAddress(now)
            }
        }
    }

    private fun lowAt(t: Long): Boolean {
        var state = false
        for (e in edges) if (e[0] <= t) state = e[1] == 1L
        return state
    }

    /** Tryb symulacji: sterownik staje się tym modułem, o który zapytano. Stan modułu przeżywa kolejne połączenia. */
    private fun bindModule(addr: Int) {
        if (!AnyAddress) return
        Address = addr
        val state = Simulation.state(addr)
        Module = state.module
        Channels = state.channels
        simFaults = state.faults
        OutputIds = state.module.outputTests
        LongIdent9B = true
        LoginNeededToSave = false
        SecurityNeededToSave = false
    }

    private fun decodeAddress(stopStart: Long) {
        // sample the middle of the 9 bits: start, 7 data bits LSB first, parity
        val bit = BooleanArray(9)
        for (k in 0 until 9) bit[k] = !lowAt(initStart + (k * 200L + 100L) * 1_000_000L)    // true = line high = 1
        if (bit[0]) ProtocolErrors.add("5-baud: start bit is not low")
        var addr = 0
        var ones = 0
        for (k in 0 until 7) if (bit[1 + k]) { addr = addr or (1 shl k); ones++ }
        if (bit[8]) ones++
        val oddParity = ones % 2 == 1
        bindModule(addr)
        val kind = if (WakeScript.isEmpty()) Wake.KW1281 else WakeScript.removeFirst()
        WakeLog.add("address ${"%02X".format(addr)} parity ${if (oddParity) "odd" else "even"} baud $baudRate answer $kind")
        if (addr != Address) { ProtocolErrors.add("5-baud: address ${"%02X".format(addr)} instead of ${"%02X".format(Address)}"); return }
        if (!oddParity) ProtocolErrors.add("5-baud: parity is not odd (SlowInit(.., evenParity=false))")
        if (Silent) return
        val expected = if (kind == Wake.KW1281) ExpectedKw1281Baud else ExpectedKwpBaud
        lastCounter = 0
        SessionEnded = false
        queue.clear()
        if (baudRate != expected) {
            // another speed: the tester sees garbage instead of 55
            enqueue(0x80, 250.0)
            st = St.IDLE
            return
        }
        enqueue(0x55, 250.0)
        if (kind == Wake.KW1281) { enqueue(0x01, 5.0); enqueue(0x8A, 5.0) }       // KW1281
        else { enqueue(0xEF, 5.0); enqueue(0x8F, 5.0) }                           // KW2031
        kb2 = if (kind == Wake.KW1281) 0x8A else 0x8F
        wakeKind = kind
        st = St.WAIT_INV
    }

    private fun startKwp() {
        st = St.KWP
        kwpBuf.clear()
        lastResponseNs = 0L
        SessionEnded = false
    }

    // ------------------------------------------------------------------ ECU state machine
    private var st = St.IDLE
    private var wakeKind = Wake.KW1281
    private var kb2 = 0
    private var lastCounter = 0
    private var txBlock = ByteArray(0)
    private var txIdx = 0
    private val rxBuf = ArrayList<Int>()
    private val queue = java.util.ArrayDeque<Pair<Int, ByteArray>>()   // blocks to send after each tester ACK

    private fun feed(c: Int) {
        when (st) {
            St.IDLE -> {}
            St.WAIT_INV -> {
                if (c != (kb2.inv() and 0xFF)) ProtocolErrors.add("inverted KB2 ${"%02X".format(c)}")
                if (wakeKind == Wake.KW1281) {
                    queue.clear()
                    queue.addAll(identBlocks())
                    sendQueued(30.0)
                } else {
                    enqueue(Address.inv() and 0xFF, 30.0)   // KWP2000: the inverted address
                    startKwp()
                }
            }
            St.KW_TX -> {
                val expect = txBlock[txIdx - 1].toInt().inv() and 0xFF
                if (c != expect) ProtocolErrors.add("complement ${"%02X".format(c)} instead of ${"%02X".format(expect)} at byte $txIdx")
                enqueue(txBlock[txIdx].toInt() and 0xFF)
                if (txIdx == txBlock.size - 1) { st = St.KW_RX; rxBuf.clear() } else txIdx++
            }
            St.KW_RX -> {
                rxBuf.add(c)
                val idx = rxBuf.size - 1
                val len = rxBuf[0]
                if (idx < len) {
                    var comp = c.inv() and 0xFF
                    if (CorruptComplement && idx == 2) { comp = comp xor 0x01; CorruptComplement = false }
                    enqueue(comp)
                } else {
                    val body = rxBuf.subList(1, rxBuf.size).toList()
                    rxBuf.clear()
                    processBlock(body)
                }
            }
            St.KWP -> feedKwp(c)
        }
    }

    private fun sendBlock(title: Int, data: ByteArray, streamed: Boolean = false, firstDelayMs: Double = 0.0): Int {
        lastCounter = (lastCounter + 1) and 0xFF
        val blk = ByteArray(data.size + 4)
        blk[0] = (data.size + 3).toByte()
        blk[1] = lastCounter.toByte()
        blk[2] = title.toByte()
        System.arraycopy(data, 0, blk, 3, data.size)
        blk[blk.size - 1] = 0x03
        if (streamed) {
            for ((i, b) in blk.withIndex()) enqueue(b.toInt() and 0xFF, if (i == 0) firstDelayMs else 0.0)
            st = St.KW_RX
            rxBuf.clear()
        } else {
            txBlock = blk
            txIdx = 1
            enqueue(blk[0].toInt() and 0xFF, firstDelayMs)
            st = St.KW_TX
        }
        return lastCounter
    }

    private fun sendQueued(firstDelayMs: Double = 0.0) {
        val (t, d) = queue.removeFirst()
        sendBlock(t, d, false, firstDelayMs)
    }

    private fun identBlocks(): List<Pair<Int, ByteArray>> = Module?.identBlocks() ?: listOf(
        0xF6 to "038906019EP".toByteArray(Charsets.ISO_8859_1),
        0xF6 to "R4 2.0l EDC  G000SG".toByteArray(Charsets.ISO_8859_1),
        0xF6 to " 0026 ".toByteArray(Charsets.ISO_8859_1),
        0xF6 to byteArrayOf(0x01, 0x02, 0x41)                       // the binary coding block
    )

    /**
     * Silnik zatrzymany: grupa 001 zgłasza zerowe obroty.
     *
     * Potrzebne do testów sondy zapisu pamięci, która przy pracujących obrotach MUSI odmówić — a symulator
     * domyślnie zgłasza 620 obr/min.
     */
    @Volatile var EngineStopped = false

    fun GroupTriplets(g: Int): IntArray? = if (Animate && Module != null) SimModules.triplets(Module!!, g, EngineStopped) else when (g) {
        1 -> intArrayOf(0x01, if (EngineStopped) 0 else 100, 31, 0x21, 200, 50, 0x22, 100, 148, 0x05, 10, 120)
        2 -> intArrayOf(0x01, 100, 35, 0x06, 100, 140, 0x07, 100, 50, 0x12, 100, 25)
        3 -> intArrayOf(0x04, 10, 137, 0x17, 128, 64, 0x27, 100, 128, 0x31, 10, 40)
        else -> null
    }

    /** Raw RAM words of group 96, in the order of fastdiag_vars.txt (little endian on the line). */
    val FastRaw = intArrayOf(3200, 300, 800, 4000, 5000, 1020, 1016, 2000, 1000, 2200, 400, 2100, 2000)

    private fun fastData(): ByteArray {
        val d = ByteArray(FastDataLength)
        val raw = FastRaw.copyOf()
        raw[0] = 3000 + (AnswerCount % 1000)               // the engine speed word moves with every answer
        AnswerCount++
        for (i in 0 until FastDataLength) {
            val w = raw.getOrElse(i / 2) { 0 }
            d[i] = (if (i % 2 == 0) w and 0xFF else (w shr 8) and 0xFF).toByte()
        }
        return d
    }

    /** Zawartość RAM-u: domyślnie wyliczana, a po zapisie wzięta z nadpisanych bajtów. */
    fun RamByte(addr: Int): Int = RamWrites[addr] ?: ((addr * 7 + 13) and 0xFF)

    /** Bajty nadpisane blokiem 0C — żeby test mógł sprawdzić odczyt kontrolny. */
    val RamWrites = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /** Zakres, w którym ten sterownik pozwala pisać; poza nim odpowiada odmową, tak jak prawdziwy. */
    @Volatile var WritableFrom = 0xC000
    @Volatile var WritableTo = 0xFDFF
    @Volatile var AllowMemoryWrite = true     // czy blok 0C jest w ogóle obsługiwany
    @Volatile var MemoryWrites = 0

    private fun sendAdaptation(channel: Int, value: Int) =
        sendBlock(0xE6, byteArrayOf(channel.toByte(), ((value shr 8) and 0xFF).toByte(), (value and 0xFF).toByte()))

    private fun processBlock(body: List<Int>) {
        val counter = body[0]
        val title = body[1]
        val data = ByteArray(body.size - 3) { body[2 + it].toByte() }
        if (body[body.size - 1] != 0x03) ProtocolErrors.add("block does not end with 03")
        if (counter != ((lastCounter + 1) and 0xFF)) ProtocolErrors.add("tester counter ${"%02X".format(counter)} after ${"%02X".format(lastCounter)}")
        lastCounter = counter
        TitlesSeen.add(title)
        when (title) {
            0x00 -> { queue.clear(); queue.addAll(identBlocks()); sendQueued() }
            0x09 -> if (queue.isNotEmpty()) sendQueued() else sendBlock(0x09, ByteArray(0))
            // Test elementów wykonawczych: każde 04 00 włącza następne wyjście i odsyła jego kod; po ostatnim
            // przychodzi kod końca listy. Kolejne wywołanie po końcu nadal zwraca koniec.
            0x04 -> {
                val code = if (OutIndex < OutputIds.size) OutputIds[OutIndex] else OutputTestNames.EndCode
                if (OutIndex < OutputIds.size) { OutputActivations.add(code); OutIndex++ }
                sendBlock(0xF5, byteArrayOf((code shr 8).toByte(), code.toByte()))
            }
            0x29 -> {
                val g = data[0].toInt() and 0xFF
                val t = GroupTriplets(g)
                if (t != null) sendBlock(0xE7, ByteArray(t.size) { t[it].toByte() })
                else if (g == 96 && Patched) sendFast()
                else sendBlock(0x0A, ByteArray(0))
            }
            0x07, 0x05 -> {
                queue.clear()
                val f = simFaults
                if (f == null) {
                    queue.add(0xFC to byteArrayOf(0x02, 0x01, 0x23, 0x12, 0x34, 0x91.toByte()))
                    queue.add(0xFC to byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x88.toByte()))
                } else {
                    // Skasowanie (05) usuwa błędy, które ustąpiły; trwała usterka wraca od razu przy odczycie kontrolnym.
                    if (title == 0x05) synchronized(f) { f.removeAll { it[2] == 0 } }
                    val now = synchronized(f) { f.map { it.copyOf() } }
                    for (chunk in now.chunked(4)) {
                        val b = ByteArray(chunk.size * 3)
                        for ((i, e) in chunk.withIndex()) {
                            b[i * 3] = (e[0] shr 8).toByte(); b[i * 3 + 1] = e[0].toByte(); b[i * 3 + 2] = e[1].toByte()
                        }
                        queue.add(0xFC to b)
                    }
                    queue.add(0xFC to byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x88.toByte()))
                }
                sendQueued()
            }
            0x01 -> {
                if (RamAnswers) {
                    val n = data[0].toInt() and 0xFF
                    val a = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                    sendBlock(0xFE, ByteArray(n) { RamByte(a + it).toByte() })
                } else sendBlock(0x0A, ByteArray(0))
            }
            // Zapis do pamięci (blok 0C): licznik, adres, bajty. Odmowa poza dozwolonym zakresem — i to ona jest
            // jedyną odpowiedzią, jaką daje prawdziwy sterownik na pytanie „czy wolno tu pisać".
            0x0C -> {
                if (!AllowMemoryWrite) sendBlock(0x0A, ByteArray(0))
                else {
                    val n = data[0].toInt() and 0xFF
                    val a = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                    if (a < WritableFrom || a + n - 1 > WritableTo) sendBlock(0x0A, ByteArray(0))
                    else {
                        for (i in 0 until n) RamWrites[a + i] = data[3 + i].toInt() and 0xFF
                        MemoryWrites++
                        sendBlock(0x09, ByteArray(0))
                    }
                }
            }
            0x30 -> {
                if (Patched) {
                    val a = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
                    val n = data[2].toInt() and 0xFF
                    sendBlock(0x30, ByteArray(n + 1) { if (it == 0) 0 else RamByte(a + it - 1).toByte() })
                } else sendBlock(0x0A, ByteArray(0))
            }
            // Kanały adaptacyjne. Symulator trzyma kilka znanych kanałów; nieznany dostaje NAK, bo tak
            // sterownik mówi „takiego kanału nie mam". Zapis wymaga logowania, jeśli LoginNeededToSave.
            0x21 -> {                                           // odczyt kanału
                val ch = data[0].toInt() and 0xFF
                val v = Channels[ch]
                if (v == null) sendBlock(0x0A, ByteArray(0)) else sendAdaptation(ch, v)
            }
            0x22 -> {                                           // test wartości — nie zapisuje
                val ch = data[0].toInt() and 0xFF
                val v = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                if (!Channels.containsKey(ch)) sendBlock(0x0A, ByteArray(0))
                else { Tested[ch] = v; sendAdaptation(ch, v) }
            }
            0x2A -> {                                           // zapis wartości
                val ch = data[0].toInt() and 0xFF
                val v = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                val wsc = ((data[3].toInt() and 0xFF) shl 16) or ((data[4].toInt() and 0xFF) shl 8) or
                    (data[5].toInt() and 0xFF)
                SavedWorkshopCode = wsc
                when {
                    !Channels.containsKey(ch) -> sendBlock(0x0A, ByteArray(0))
                    LoginNeededToSave && !LoggedIn -> sendBlock(0x0A, ByteArray(0))
                    else -> { Channels[ch] = v; Saves++; sendAdaptation(ch, v) }
                }
            }
            0x2B -> {                                           // logowanie
                LoginAttempts++
                val code = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                val wsc = ((data[2].toInt() and 0xFF) shl 16) or ((data[3].toInt() and 0xFF) shl 8) or
                    (data[4].toInt() and 0xFF)
                LastLogin = intArrayOf(code, wsc)
                if (code == LoginCode) { LoggedIn = true; queue.clear(); queue.addAll(identBlocks()); sendQueued() }
                else sendBlock(0x0A, ByteArray(0))
            }
            0x28 -> {                                           // tryb podstawowy: te same trójki co grupa
                val g = data[0].toInt() and 0xFF
                val t = GroupTriplets(g)
                BasicSettingReads++
                if (t != null) sendBlock(0xE7, ByteArray(t.size) { t[it].toByte() })
                else sendBlock(0x0A, ByteArray(0))
            }
            0x06 -> { SessionEnded = true; st = St.IDLE }
            else -> sendBlock(0x0A, ByteArray(0))
        }
    }

    private fun sendFast() {
        var k = sendBlock(0xE7, fastData(), streamed = Streamed)
        if (Streamed && Continuous) {
            var delay = 2.0
            while ((k and 0x3E) != 0) {                    // the ECU answers again by itself
                lastCounter = (lastCounter + 1) and 0xFF
                k = lastCounter
                val d = fastData()
                val blk = ByteArray(d.size + 4)
                blk[0] = (d.size + 3).toByte(); blk[1] = k.toByte(); blk[2] = 0xE7.toByte()
                System.arraycopy(d, 0, blk, 3, d.size)
                blk[blk.size - 1] = 0x03
                for ((i, b) in blk.withIndex()) enqueue(b.toInt() and 0xFF, if (i == 0) delay else 0.0)
                delay += 2.0
            }
        }
    }

    // ------------------------------------------------------------------ KWP2000
    private val kwpBuf = ArrayList<Int>()
    private var lastKwpByteNs = 0L
    private var lastResponseNs = 0L

    private fun feedKwp(c: Int) {
        val now = System.nanoTime()
        if (kwpBuf.isNotEmpty()) {
            val gap = (now - lastKwpByteNs) / 1e6
            if (gap < MinKwpGapMs) MinKwpGapMs = gap
            if (GapCheck && gap < 3.0) GapViolations++
        } else if (GapCheck && lastResponseNs != 0L && (now - lastResponseNs) / 1e6 < 54.0) {
            P3Violations++
        }
        lastKwpByteNs = now
        kwpBuf.add(c)
        val fmt = kwpBuf[0]
        var hdr = 3
        var n = fmt and 0x3F
        if ((fmt and 0xC0) == 0) { ProtocolErrors.add("KWP frame without address"); kwpBuf.clear(); return }
        if (n == 0) {
            if (kwpBuf.size < 4) return
            hdr = 4; n = kwpBuf[3]
        }
        if (kwpBuf.size < hdr + n + 1) return
        val frame = kwpBuf.toList()
        kwpBuf.clear()
        var sum = 0
        for (i in 0 until frame.size - 1) sum = (sum + frame[i]) and 0xFF
        if (sum != frame[frame.size - 1]) { ProtocolErrors.add("KWP checksum"); return }
        if (AnyAddress && Module == null) bindModule(frame[1])
        if (frame[1] != Address || frame[2] != 0xF1) ProtocolErrors.add("KWP addresses ${"%02X".format(frame[1])} ${"%02X".format(frame[2])}")
        val data = IntArray(n) { frame[hdr + it] }
        KwpRequests.add(data)
        kwpService(data)
    }

    private fun kwpSend(vararg data: Int) {
        val f = ArrayList<Int>()
        if (data.size <= 63) {
            f.add(0x80 or data.size); f.add(0xF1); f.add(Address)
        } else {
            // Dłuższa odpowiedź (np. ramka przesyłania uploadu) nie mieści się w sześciu bitach długości
            // w bajcie formatu — wtedy długość idzie osobnym bajtem za adresami, tak jak w protokole.
            f.add(0x80); f.add(0xF1); f.add(Address); f.add(data.size)
        }
        for (x in data) f.add(x and 0xFF)
        var sum = 0
        for (x in f) sum = (sum + x) and 0xFF
        f.add(sum)
        for (x in f) enqueue(x)
        lastResponseNs = System.nanoTime()
    }

    private fun kwpService(d: IntArray) {
        when (d[0]) {
            0x81 -> kwpSend(0xC1, 0xEF, 0x8F)
            0x82 -> { kwpSend(0xC2); SessionEnded = true; st = St.IDLE }
            0x10 -> if (d[1] == 0x89 && RejectSession89) kwpSend(0x7F, 0x10, 0x12) else kwpSend(0x50, d[1])
            0x1A -> when (d[1]) {
                0x9B ->
                    if (Module != null) kwpSend(*(intArrayOf(0x5A) + Module!!.kwpIdent9B(WorkshopCode6)))
                    else if (!LongIdent9B) kwpSend(*(intArrayOf(0x5A, 0x9B) + "038906019EP EDC15 R4 2.0l".map { it.code }))
                    else {
                        // Rekord EDC16: kod warsztatu to sześć bajtów od 21. pozycji rekordu, dlatego musi być
                        // odpowiednio długi — na krótszym zapis adaptacji nie miałby skąd wziąć kodu.
                        val rec = IntArray(27)
                        rec[0] = 0x9B
                        val text = "03L906019AB"
                        for (i in text.indices) rec[1 + i] = text[i].code
                        for (i in 0 until 6) rec[21 + i] = WorkshopCode6[i]
                        kwpSend(*(intArrayOf(0x5A) + rec))
                    }
                0x9A -> kwpSend(*(intArrayOf(0x5A, 0x9A) + "VAG ECU".map { it.code }))
                else -> kwpSend(0x7F, 0x1A, 0x12)
            }
            0x21 -> {
                val t = GroupTriplets(d[1])
                if (t == null) kwpSend(0x7F, 0x21, 0x11)
                else {
                    if (PendingOnGroup2 && d[1] == 2) kwpSend(0x7F, 0x21, 0x78)
                    val padded = t + IntArray(24 - t.size).also { for (i in it.indices step 3) { it[i] = 0x25 } }
                    kwpSend(*(intArrayOf(0x61, d[1]) + padded))
                }
            }
            // ME7: sesja rozwojowa, upload, przesyłanie i procedura sumy kontrolnej
            0x10 -> if (Me7Flash != null) kwpSend(0x50, d[1]) else kwpSend(0x50, d[1])
            0x35 -> {
                val f = Me7Flash
                if (f == null) kwpSend(0x7F, 0x35, 0x11)
                else if (!Me7Unlocked) kwpSend(0x7F, 0x35, 0x33)
                else {
                    // d[0] to numer usługi, więc adres jest w d[1..3], a długość w d[5..7] (d[4] to format).
                    me7UploadAddr = ((d[1].toLong() shl 16) or (d[2].toLong() shl 8) or d[3].toLong())
                    me7UploadLeft = (d[5] shl 16) or (d[6] shl 8) or d[7]
                    Me7UploadOpen = true
                    Me7UploadRequests++
                    kwpSend(0x75)
                }
            }
            0x36 -> {
                val f = Me7Flash
                if (f == null || !Me7UploadOpen) kwpSend(0x7F, 0x36, 0x22)
                else {
                    val n = minOf(124, me7UploadLeft)
                    val off = (me7UploadAddr - Me7Base).toInt()
                    val body = IntArray(n) { f[off + it].toInt() and 0xFF }
                    me7UploadAddr += n
                    me7UploadLeft -= n
                    kwpSend(*(intArrayOf(0x76) + body))
                }
            }
            0x37 -> { Me7UploadOpen = false; Me7TransferExits++; kwpSend(0x77) }
            0x33 -> {
                // Wynik procedury sumy kontrolnej. Zatrzask otwartego uploadu wstrzymuje liczenie — tak jak w
                // sterowniku, gdzie wynik wtedy ani nie liczy się do serii, ani jej nie zeruje.
                val range = me7PendingRange
                when {
                    range == null -> kwpSend(0x7F, 0x33, 0x22)
                    Me7UploadOpen -> kwpSend(0x7F, 0x33, 0x23)
                    else -> {
                        val f = Me7Flash
                        val from = (range[0] - Me7Base).toInt()
                        val len = (range[1] - range[0] + 1).toInt()
                        val expect = if (f == null) -1 else vagsuite.flash.Me7Checksum.Crc16(f, from, len)
                        me7PendingRange = null
                        if (expect.toLong() == range[2]) {
                            Me7Matches++
                            // Trzecia zgodna suma z rzędu gasi flagę i zeruje serię.
                            if (Me7Matches >= 3) { Me7Flag = false; Me7Matches = 0 }
                            kwpSend(0x73, 0xC5, 0x00)
                        } else {
                            Me7Matches = 0
                            kwpSend(0x7F, 0x33, 0x77)
                        }
                    }
                }
            }
            // securityAccess: ziarno, a potem klucz = ziarno + kod (32 bity)
            0x27 -> {
                val me7 = Me7Flash != null
                if (d[1] % 2 == 1) {
                    val seed = if (me7) Me7Seed else Seed.toLong()
                    kwpSend(
                        0x67, d[1],
                        ((seed shr 24) and 0xFF).toInt(), ((seed shr 16) and 0xFF).toInt(),
                        ((seed shr 8) and 0xFF).toInt(), (seed and 0xFF).toInt(),
                    )
                } else {
                    val key = ((d[2].toLong() shl 24) or (d[3].toLong() shl 16) or (d[4].toLong() shl 8) or d[5].toLong())
                    if (me7) {
                        // ME7: klucz liczony tablicą i pięcioma obrotami; poprawny USTAWIA flagę.
                        val expect = vagsuite.flash.Me7Security.Key(Me7Seed)
                        if (key == expect) {
                            Me7Unlocked = true
                            Me7Flag = true
                            kwpSend(0x67, d[1], 0x34)
                        } else kwpSend(0x7F, 0x27, 0x35)
                    } else {
                        val expect = (Seed.toLong() + SecurityCode) and 0xFFFFFFFFL
                        if (key == expect) { Unlocked = true; kwpSend(0x67, d[1]) } else kwpSend(0x7F, 0x27, 0x35)
                    }
                }
            }
            // startRoutineByLocalIdentifier: rodzina adaptacji EDC16 (B8 wejście, B9 wybór/wartość, BA odczyt,
            // BB zapis). Podselektor „01 03" jest wymagany — bez niego prawdziwy sterownik odmawia.
            0x31 -> if (d.size >= 4 && (d[1] == 0xB8 || d[1] == 0xB9 || d[1] == 0xBA) && d[2] == 0x01 && d[3] == 0x02) {
                // Test wyjść: B8 wejście, BA stan bieżącego wyjścia, B9 raz włącza je, drugi raz przechodzi dalej.
                when (d[1]) {
                    0xB8 -> { OutEntered = true; OutIndex = 0; OutActivated = false; kwpSend(0x71, 0xB8) }
                    0xBA -> if (!OutEntered) kwpSend(0x7F, 0x31, 0x22) else {
                        val code = if (OutIndex < OutputIds.size) OutputIds[OutIndex] else OutputTestNames.EndCode
                        kwpSend(0x71, 0xBA, 0x01, 0x02, 0x03, 0x03, (code shr 8) and 0xFF, code and 0xFF)
                    }
                    else -> if (!OutEntered) kwpSend(0x7F, 0x31, 0x22) else {
                        if (!OutActivated) {
                            OutActivated = true
                            if (OutIndex < OutputIds.size) OutputActivations.add(OutputIds[OutIndex])
                        } else { OutActivated = false; OutIndex++ }
                        kwpSend(0x71, 0xB9)
                    }
                }
            } else when (d[1]) {
                0xB8 -> { AdaptEntered = true; kwpSend(0x71, 0xB8) }
                0xB9 -> {
                    if (!AdaptEntered) kwpSend(0x7F, 0x31, 0x22)
                    else if (d.size < 4 || d[2] != 0x01 || d[3] != 0x03) kwpSend(0x7F, 0x31, 0x12)
                    else if (d.size == 5) {                       // wybór kanału
                        val ch = d[4]
                        if (!Channels.containsKey(ch)) kwpSend(0x7F, 0x31, 0x31)
                        else if (SecurityNeededToSelect && !Unlocked) kwpSend(0x7F, 0x31, 0x33)
                        else { AdaptChannel = ch; kwpSend(0x71, 0xB9) }
                    } else if (d.size >= 6) {                     // wartość testowa
                        val v = (d[4] shl 8) or d[5]
                        if (AdaptChannel < 0) kwpSend(0x7F, 0x31, 0x22)
                        else { Tested[AdaptChannel] = v; AdaptPending = v; kwpSend(0x71, 0xB9) }
                    } else kwpSend(0x7F, 0x31, 0x12)
                }
                0xBA -> {
                    val ch = AdaptChannel
                    if (ch < 0) kwpSend(0x7F, 0x31, 0x22)
                    else {
                        val v = AdaptPending ?: Channels[ch] ?: 0
                        // 71 BA 01 03 stan 03 starszy młodszy — wartość pod indeksami 6 i 7 licząc od usługi.
                        kwpSend(0x71, 0xBA, 0x01, 0x03, 0x00, 0x03, (v shr 8) and 0xFF, v and 0xFF)
                    }
                }
                0xBB -> {
                    val ch = AdaptChannel
                    when {
                        ch < 0 -> kwpSend(0x7F, 0x31, 0x22)
                        !Unlocked && SecurityNeededToSave -> kwpSend(0x7F, 0x31, 0x33)
                        d.size < 12 -> kwpSend(0x7F, 0x31, 0x12)
                        else -> {
                            val v = (d[4] shl 8) or d[5]
                            SavedWorkshopCode6 = IntArray(6) { d[6 + it] }
                            Channels[ch] = v
                            AdaptPending = v
                            Saves++
                            kwpSend(0x71, 0xBB)
                        }
                    }
                }
                0xC5 -> {
                    me7PendingRange = longArrayOf(
                        (d[2].toLong() shl 16) or (d[3].toLong() shl 8) or d[4].toLong(),
                        (d[5].toLong() shl 16) or (d[6].toLong() shl 8) or d[7].toLong(),
                        ((d[8].toLong() shl 8) or d[9].toLong()),
                    )
                    kwpSend(0x71, 0xC5)
                }
                else -> kwpSend(0x7F, 0x31, 0x12)
            }
            0x32 -> { AdaptEntered = false; OutEntered = false; AdaptChannel = -1; AdaptPending = null; kwpSend(0x72, d[1]) }
            // readDiagnosticTroubleCodesByStatus: 58 <count> then one 3-byte record per code, padded with zeros
            0x18 -> {
                KwpFaultsRead++
                val f = simFaults
                if (f != null) {
                    val now = synchronized(f) { f.map { it.copyOf() } }
                    val out = ArrayList<Int>()
                    out.add(0x58); out.add(now.size)
                    for (e in now) { out.add((e[0] shr 8) and 0xFF); out.add(e[0] and 0xFF); out.add(e[1] and 0xFF) }
                    kwpSend(*out.toIntArray())
                }
                else if (KwpFaultsCleared) kwpSend(0x58, 0x00)
                else if (KwpDtcsWithoutCount) kwpSend(0x58, 0x02, 0x01, 0x2F, 0x12, 0x34, 0x24)
                else kwpSend(0x58, 0x02, 0x02, 0x01, 0x2F, 0x12, 0x34, 0x24)
            }
            0x14 -> {
                KwpFaultsCleared = true
                simFaults?.let { f -> synchronized(f) { f.removeAll { it[2] == 0 } } }
                kwpSend(0x54)
            }
            0x3E -> kwpSend(0x7E)
            else -> kwpSend(0x7F, d[0], 0x11)
        }
    }
}
