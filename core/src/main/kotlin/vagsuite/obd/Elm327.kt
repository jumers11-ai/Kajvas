package vagsuite.obd

import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport
import java.util.Locale

/** Adapter nie odpowiedział, odpowiedział błędem albo czymś, czego nie da się zrozumieć. */
class ElmException(message: String) : Exception(message)

/** Adapter połączył się z autem, ale sterownik nie dał danych (odpowiedź „NO DATA"). */
class ElmNoDataException(message: String = "NO DATA") : Exception(message)

/**
 * Rozmowa z interfejsem ELM327 (i klonami) — warstwa znakowa, nic ponadto.
 *
 * ELM327 to NIE jest przelotka: to interpreter, który sam prowadzi protokół z autem, a do nas mówi tekstem i
 * kończy każdą odpowiedź znakiem zachęty „>". Dlatego nie da się przez niego poprowadzić KW1281 — tam każdy bajt
 * musi być potwierdzony swoim dopełnieniem w ciasnym oknie czasowym, czego interpreter nie udostępnia. Ta klasa
 * celowo nie udaje [vagsuite.kline.IKLineSession]: to inny świat i inne możliwości.
 *
 * Klasa jest czystym Kotlinem (żadnego Androida), żeby dało się ją przetestować na symulowanym adapterze —
 * klony ELM327 bywają kapryśne i to właśnie obsługa ich dziwactw wymaga testów.
 */
class Elm327(private val io: SerialTransport) {

    /** Dosłowne linie ostatniej odpowiedzi — do logu i do zrzutu przy awarii. */
    var Trace: ((String) -> Unit)? = null

    /** Wersja firmware z ATZ/ATI, np. „ELM327 v1.5". Klony często kłamią — to tylko informacja. */
    var Version: String = ""
        private set

    /** Nazwa protokołu z ATDP po nawiązaniu połączenia, np. „ISO 15765-4 (CAN 11/500)". */
    var Protocol: String = ""
        private set

    /**
     * Komunikaty, którymi adapter sygnalizuje kłopot. Rozpoznajemy je po to, żeby nie zostały wzięte za dane:
     * „41 0C 1A F8" i „UNABLE TO CONNECT" przychodzą tym samym kanałem.
     */
    private val errors = listOf(
        "UNABLE TO CONNECT", "BUS INIT", "BUS ERROR", "BUS BUSY", "CAN ERROR", "DATA ERROR",
        "FB ERROR", "STOPPED", "BUFFER FULL", "LV RESET", "ACT ALERT", "ERR",
    )

    /**
     * Wysyła polecenie i czyta odpowiedź do znaku zachęty.
     *
     * @param command bez znaku końca linii — dopisywany tutaj.
     * @param timeoutMs ile czekać na całość odpowiedzi.
     * @return linie odpowiedzi bez echa polecenia, bez pustych i bez znaku zachęty.
     */
    fun Command(command: String, timeoutMs: Int = 5000): List<String> {
        io.clearReceiveBuffer()
        val out = (command + "\r").toByteArray(Charsets.US_ASCII)
        io.write(out, 0, out.size)
        val text = ReadToPrompt(timeoutMs)
        Trace?.invoke("> $command")
        for (line in text) Trace?.invoke("< $line")
        // Echo bywa włączone (po resecie zawsze), więc pierwsza linia może być powtórzeniem polecenia.
        return text.filter { it.isNotBlank() && !it.equals(command, ignoreCase = true) }
    }

    /**
     * Czyta znaki aż do znaku zachęty „>". Adapter nie kończy odpowiedzi niczym innym, więc to jedyny pewny
     * znacznik końca; brak zachęty w zadanym czasie to [ElmException], bo oznacza, że po drugiej stronie albo nie
     * ma adaptera, albo wisi.
     */
    private fun ReadToPrompt(timeoutMs: Int): List<String> {
        val sb = StringBuilder()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        val saved = io.readTimeout
        io.readTimeout = 200
        try {
            while (System.nanoTime() < deadline) {
                val b = try { io.readByte() } catch (e: SerialTimeoutException) { continue }
                if (b < 0) continue
                val ch = b.toChar()
                if (ch == '>') return sb.toString().split('\r', '\n').map { it.trim() }
                if (ch != '\u0000') sb.append(ch)
            }
        } finally {
            io.readTimeout = saved
        }
        if (sb.isEmpty()) throw ElmException("adapter nie odpowiada (brak znaku zachęty)")
        throw ElmException("niedokończona odpowiedź adaptera: " + sb.toString().trim().replace('\r', ' '))
    }

    /** Pierwsza linia odpowiedzi, która nie jest „OK" ani pusta; null gdy takiej nie ma. */
    private fun firstPayload(lines: List<String>): String? =
        lines.firstOrNull { it.isNotBlank() && !it.equals("OK", ignoreCase = true) }

    /** Rzuca wyjątkiem, gdy w odpowiedzi jest komunikat błędu adaptera. */
    private fun CheckErrors(lines: List<String>, what: String) {
        for (line in lines) {
            val up = line.uppercase(Locale.ROOT)
            if (up == "NO DATA") throw ElmNoDataException()
            if (up == "?") throw ElmException("adapter nie zna polecenia ($what)")
            if (errors.any { up.contains(it) }) throw ElmException("$what: $line")
        }
    }

    /**
     * Doprowadza adapter do stanu, w którym da się z nim pracować:
     * echo wyłączone (inaczej każda odpowiedź zaczyna się od powtórzenia pytania), podziały linii wyłączone,
     * spacje wyłączone (krótsze ramki i prostsze parsowanie), nagłówki WŁĄCZONE (bez nich nie wiadomo, który
     * sterownik odpowiedział — a przy kilku sterownikach na magistrali to jedyna informacja, która je rozróżnia).
     *
     * @param protocol numer protokołu dla ATSP: 0 = wybór automatyczny.
     */
    fun Initialize(protocol: Int = 0) {
        // Po resecie adapter potrafi milczeć przez chwilę i gubić pierwsze znaki, więc reset dostaje więcej czasu,
        // a jego odpowiedź jest tylko informacją — wersją firmware.
        val reset = try { Command("ATZ", 8000) } catch (e: ElmException) { Command("ATZ", 8000) }
        Version = firstPayload(reset)?.trim() ?: ""

        Command("ATE0")                       // echo off
        Command("ATL0")                       // bez dodatkowych znaków końca linii
        Command("ATS0")                       // bez spacji w ramkach
        Command("ATH1")                       // nagłówki włączone
        val sp = Command("ATSP${protocol.coerceIn(0, 9)}")
        CheckErrors(sp, "wybór protokołu")
        if (Version.isBlank()) Version = firstPayload(Command("ATI"))?.trim() ?: ""
    }

    /** Nazwa protokołu, którym adapter faktycznie rozmawia (ATDP). Pusta, gdy adapter jeszcze nie wie. */
    fun DescribeProtocol(): String {
        val lines = try { Command("ATDP") } catch (e: Exception) { return "" }
        Protocol = firstPayload(lines)?.trim() ?: ""
        return Protocol
    }

    /** Ustawia nagłówek nadawania (ATSH) — potrzebne przy adresowaniu konkretnego sterownika. */
    fun SetHeader(header: String) {
        CheckErrors(Command("ATSH " + header.uppercase(Locale.ROOT)), "nagłówek $header")
    }

    /** Przywraca nagłówek domyślny dla wybranego protokołu. */
    fun ResetHeader() {
        Command("ATCRA")                      // bez filtra odbioru
        Command("ATAR")                       // automatyczne adresowanie odpowiedzi
    }

    /**
     * Wysyła żądanie zapisane szesnastkowo (np. „0105" albo „22F190") i zwraca ramki odpowiedzi.
     *
     * Odpowiedź przychodzi tekstem: jedna linia na ramkę, poprzedzona nagłówkiem (bo [Initialize] włącza ATH1).
     * Dłuższe odpowiedzi ISO-TP adapter rozbija na linie numerowane („0:", „1:", …), które trzeba skleić — bez
     * tego VIN albo dłuższa lista kodów przyszłyby obcięte.
     *
     * @return dla każdej odpowiedzi: pary (nagłówek, dane). Dane są już sklejone i bez numerów linii.
     */
    fun Request(hex: String, timeoutMs: Int = 5000): List<ElmFrame> {
        val clean = hex.replace(" ", "").uppercase(Locale.ROOT)
        val lines = Command(clean, timeoutMs)
        CheckErrors(lines, "żądanie $hex")
        if (lines.isEmpty()) throw ElmNoDataException("brak odpowiedzi na $hex")
        // Oczekiwany pierwszy bajt odpowiedzi — tryb z ustawionym bitem 0x40. To on pozwala jednoznacznie
        // oddzielić nagłówek od danych, zamiast zgadywać go po długości linii.
        val expect = clean.take(2).toIntOrNull(16)?.let { (it or 0x40) and 0xFF }
        return ParseFrames(lines, expect)
    }

    /** Jak [Request], ale „NO DATA" nie jest błędem, tylko pustą listą — przy sondowaniu parametrów to norma. */
    fun RequestOrEmpty(hex: String, timeoutMs: Int = 5000): List<ElmFrame> =
        try { Request(hex, timeoutMs) } catch (e: ElmNoDataException) { emptyList() }

    companion object {

        /**
         * Składa linie odpowiedzi w ramki.
         *
         * Reguły, których trzymają się adaptery: linia „nnn:" zaczyna fragment wieloliniowy, a sama liczba
         * szesnastkowa w osobnej linii przed nimi to łączna długość. Nagłówek ma 3 znaki (CAN 11-bitowy) albo 6
         * (ISO 14230 / CAN 29-bitowy), co rozpoznajemy po długości linii i obecności numeru fragmentu.
         */
        fun ParseFrames(lines: List<String>, expect: Int? = null): List<ElmFrame> {
            val out = ArrayList<ElmFrame>()
            var header = ""
            var buffer = StringBuilder()
            var multi = false

            fun flush() {
                if (buffer.isNotEmpty()) {
                    out.add(ElmFrame(header, HexToBytes(buffer.toString())))
                    buffer = StringBuilder()
                }
            }

            for (raw in lines) {
                val line = raw.replace(" ", "").uppercase(Locale.ROOT)
                if (line.isEmpty() || line == "OK") continue
                if (line.contains(':')) {
                    // Fragment odpowiedzi wieloliniowej: „0:410C1AF8" albo „7E8 0:...".
                    val idx = line.indexOf(':')
                    val before = line.substring(0, idx)
                    val data = line.substring(idx + 1)
                    val seq = before.takeLast(1)
                    if (before.length > 1) header = before.dropLast(1)
                    if (seq == "0") { flush(); multi = true }
                    buffer.append(data)
                    continue
                }
                if (multi) {
                    // Po fragmentach numerowanych zwykła linia zaczyna nową odpowiedź.
                    flush()
                    multi = false
                }
                // Odcięcie nagłówka. Bez spacji „410C1AF8” wygląda tak samo jak nagłówek 29-bitowy z jednym
                // bajtem danych, więc samą długością tego nie da się rozstrzygnąć — a pomyłka przesuwa dane o
                // trzy bajty i daje liczby, które wyglądają sensownie. Rozstrzyga oczekiwany pierwszy bajt
                // odpowiedzi: 0 znaków (ATH0), 3 (CAN 11-bitowy) albo 6 (ISO 14230 i CAN 29-bitowy).
                val headLen = PickHeader(line, expect)
                if (headLen > 0) header = line.substring(0, headLen)
                flush()
                buffer.append(line.substring(headLen))
                flush()
            }
            flush()
            return out
        }

        /**
         * Ile znaków na początku linii jest nagłówkiem.
         *
         * Gdy znamy oczekiwany bajt odpowiedzi, wybieramy tę długość, po której dane faktycznie się nim
         * zaczynają — to jest rozstrzygnięcie, a nie domysł. Gdy go nie znamy (albo nie pasuje żadna, co zdarza
         * się przy odpowiedzi odmownej 7F), zostaje reguła parzystości: dane są zawsze pełnymi bajtami.
         */
        private fun PickHeader(line: String, expect: Int?): Int {
            val options = listOf(0, 3, 6)
            if (expect != null) {
                for (h in options) {
                    if (line.length < h + 2) continue
                    if (!isHex(line.substring(0, h))) continue
                    if ((line.length - h) % 2 != 0) continue
                    if (line.substring(h, h + 2).toIntOrNull(16) == expect) return h
                }
                // Odpowiedź odmowna: 7F <tryb> <powód>, też bez zgadywania.
                for (h in options) {
                    if (line.length < h + 2) continue
                    if ((line.length - h) % 2 != 0) continue
                    if (line.substring(h, h + 2) == "7F") return h
                }
            }
            // Bez wskazówki zostaje sama parzystość: parzysta linia to same dane (ATH0), nieparzysta ma nagłówek
            // 3-znakowy. Nadmiarowych bajtów nagłówka i tak nie zgubimy — odbiorca szuka bajtu trybu w danych.
            return if (line.length % 2 == 0) 0 else if (line.length > 3) 3 else 0
        }

        private fun isHex(s: String): Boolean = s.all { it.isDigit() || it in 'A'..'F' }

        /** Zamienia tekst szesnastkowy na bajty; nieparzysty ostatni znak jest pomijany. */
        fun HexToBytes(s: String): ByteArray {
            val clean = s.filter { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }
            val n = clean.length / 2
            val b = ByteArray(n)
            for (i in 0 until n) b[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            return b
        }
    }
}

/** Jedna ramka odpowiedzi: nagłówek tak, jak go podał adapter, i same dane. */
class ElmFrame(val header: String, val data: ByteArray) {
    fun u8(i: Int): Int = data[i].toInt() and 0xFF
    val size: Int get() = data.size
    override fun toString(): String =
        header + " " + data.joinToString("") { String.format(Locale.ROOT, "%02X", it.toInt() and 0xFF) }
}
