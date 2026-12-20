package vagsuite.obd

import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport

/**
 * Symulowany adapter ELM327 jako [SerialTransport] — zachowuje się tak, jak zachowują się prawdziwe adaptery,
 * z ich dziwactwami włącznie: echo po resecie, znak zachęty „>” na końcu każdej odpowiedzi, spacje w ramkach
 * dopóki nie padnie ATS0, nagłówki dopiero po ATH1, odpowiedzi wieloliniowe z numerami fragmentów.
 *
 * Te dziwactwa są powodem, dla którego warstwa ELM327 w ogóle ma testy: różnica między „41 0C 1A F8” a
 * „7E8 41 0C 1A F8” to różnica między prawidłowymi obrotami a liczbą wziętą z nagłówka.
 */
class SimulatedElm327 : SerialTransport {

    override val portName: String get() = "SIM-ELM327"
    override var readTimeout: Int = 1000
    override var writeTimeout: Int = 1000
    override var baudRate: Int = 38400

    // ---- jak ma się zachowywać
    /** Wersja podawana po ATZ. */
    var Version = "ELM327 v1.5"
    /** Czy w ogóle odpowiadać (symulacja braku adaptera). */
    var Answers = true
    /** Czy auto odpowiada (false = „UNABLE TO CONNECT”). */
    var CarPresent = true
    /** Protokół podawany przez ATDP. */
    var ProtocolName = "ISO 15765-4 (CAN 11/500)"
    /** Nagłówek odpowiedzi sterownika silnika. */
    var Header = "7E8"
    /** Czy odpowiadać po staremu (ISO 14230: bez liczby kodów w trybie 03). */
    var IsoNotCan = false
    /** Parametry, które „sterownik” zna: numer -> bajty danych. */
    val Pids = LinkedHashMap<Int, IntArray>()
    /** Kody zapisane, oczekujące i trwałe (surowe wartości 16-bitowe). */
    val Stored = ArrayList<Int>()
    val Pending = ArrayList<Int>()
    val Permanent = ArrayList<Int>()
    var Vin: String? = "WVWZZZ1JZXW000001"
    /** Ile razy skasowano kody. */
    var Clears = 0
    /** Polecenia, które adapter dostał — do sprawdzenia, czy inicjalizacja poszła w dobrej kolejności. */
    val Commands = ArrayList<String>()

    // ---- stan adaptera
    private var echo = true
    private var spaces = true
    private var headers = false
    private val outQueue = ArrayDeque<Byte>()
    private val inLine = StringBuilder()

    init {
        Pids[0x00] = intArrayOf(0xBE, 0x3F, 0xA8, 0x13)   // mapa obsługiwanych 01..20
        Pids[0x0C] = intArrayOf(0x1A, 0xF8)               // 1726 obr/min
        Pids[0x05] = intArrayOf(0x5A)                     // 50 °C
        Pids[0x0D] = intArrayOf(0x37)                     // 55 km/h
    }

    // ------------------------------------------------------------------ transport
    override fun readByte(): Int {
        if (outQueue.isEmpty()) throw SerialTimeoutException()
        return outQueue.removeFirst().toInt() and 0xFF
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        for (i in offset until offset + length) {
            val ch = (bytes[i].toInt() and 0xFF).toChar()
            if (ch == '\r' || ch == '\n') {
                val cmd = inLine.toString().trim()
                inLine.setLength(0)
                if (cmd.isNotEmpty()) Handle(cmd)
            } else {
                inLine.append(ch)
            }
        }
    }

    override fun setBreak(on: Boolean) { }
    override fun clearReceiveBuffer() { outQueue.clear() }
    override fun setParity(parity: Parity) { }
    override fun setDtr(on: Boolean) { }
    override fun setRts(on: Boolean) { }
    override fun close() { }

    // ------------------------------------------------------------------ adapter
    private fun say(text: String) {
        for (c in text) outQueue.addLast(c.code.toByte())
    }

    private fun answer(body: List<String>) {
        if (echo) say(lastCommand + "\r")
        for (line in body) say(line + "\r")
        say("\r>")
    }

    private var lastCommand = ""

    private fun Handle(cmd: String) {
        lastCommand = cmd
        Commands.add(cmd.uppercase())
        if (!Answers) return                          // brak adaptera: cisza, ani znaku zachęty
        val up = cmd.uppercase().replace(" ", "")
        when {
            up == "ATZ" -> { echo = true; spaces = true; headers = false; answer(listOf(Version)) }
            up == "ATI" -> answer(listOf(Version))
            up == "ATE0" -> { answer(listOf("OK")); echo = false }
            up == "ATE1" -> { echo = true; answer(listOf("OK")) }
            up == "ATL0" || up == "ATL1" -> answer(listOf("OK"))
            up == "ATS0" -> { spaces = false; answer(listOf("OK")) }
            up == "ATS1" -> { spaces = true; answer(listOf("OK")) }
            up == "ATH0" -> { headers = false; answer(listOf("OK")) }
            up == "ATH1" -> { headers = true; answer(listOf("OK")) }
            up.startsWith("ATSP") -> answer(listOf("OK"))
            up == "ATDP" -> answer(listOf(ProtocolName))
            up.startsWith("ATSH") || up == "ATCRA" || up == "ATAR" -> answer(listOf("OK"))
            up.startsWith("AT") -> answer(listOf("OK"))
            else -> HandleObd(up)
        }
    }

    private fun HandleObd(hex: String) {
        if (!CarPresent) { answer(listOf("UNABLE TO CONNECT")); return }
        val bytes = Elm327.HexToBytes(hex)
        if (bytes.isEmpty()) { answer(listOf("?")); return }
        val mode = bytes[0].toInt() and 0xFF
        when (mode) {
            0x01 -> {
                val pid = if (bytes.size > 1) bytes[1].toInt() and 0xFF else 0
                val data = Pids[pid]
                if (data == null) answer(listOf("NO DATA"))
                else answer(listOf(frame(intArrayOf(0x41, pid) + data)))
            }
            0x03 -> answer(dtcLines(0x43, Stored))
            0x07 -> answer(dtcLines(0x47, Pending))
            0x0A -> answer(dtcLines(0x4A, Permanent))
            0x04 -> { Clears++; Stored.clear(); Pending.clear(); answer(listOf(frame(intArrayOf(0x44)))) }
            0x09 -> {
                val vin = Vin
                if (vin == null) answer(listOf("NO DATA"))
                else {
                    // VIN nie mieści się w jednej ramce CAN: adapter podaje długość i fragmenty numerowane.
                    val payload = intArrayOf(0x49, 0x02, 0x01) + vin.map { it.code }.toIntArray()
                    val lines = ArrayList<String>()
                    lines.add(head() + "014")                       // długość, jak podają adaptery
                    var i = 0
                    var seq = 0
                    while (i < payload.size) {
                        val chunk = payload.copyOfRange(i, minOf(payload.size, i + 7))
                        lines.add(head() + "$seq:" + chunk.joinToString("") { "%02X".format(it) })
                        i += 7
                        seq++
                    }
                    answer(lines)
                }
            }
            else -> answer(listOf("NO DATA"))
        }
    }

    private fun dtcLines(answerByte: Int, codes: List<Int>): List<String> {
        if (codes.isEmpty()) return listOf("NO DATA")
        val body = ArrayList<Int>()
        body.add(answerByte)
        // Po CAN idzie liczba kodów, po ISO 14230 nie — ta różnica jest w testach celowo.
        if (!IsoNotCan) body.add(codes.size)
        for (c in codes) { body.add((c shr 8) and 0xFF); body.add(c and 0xFF) }
        return listOf(frame(body.toIntArray()))
    }

    private fun head(): String = if (headers) Header + (if (spaces) " " else "") else ""

    private fun frame(bytes: IntArray): String {
        val sep = if (spaces) " " else ""
        return head() + bytes.joinToString(sep) { "%02X".format(it) }
    }
}
