package vagsuite.kline

import vagsuite.io.SerialTransport
import vagsuite.util.hex2
import java.util.Locale

/**
 * Wynik sprawdzenia, czy sterownik przyjmuje zapis do pamięci pod danym adresem.
 *
 * @param accepted sterownik potwierdził zapis (nie odmówił).
 * @param landed bajty faktycznie znalazły się pod adresem — sprawdzone odczytem kontrolnym. Przy trybie
 *   bezpiecznym pozostaje null, bo zapisana wartość jest ta sama co poprzednia i odczyt niczego nie rozstrzyga.
 * @param restored po próbie pod adresem jest z powrotem to, co było. Przy trybie bezpiecznym zawsze true, bo
 *   nic się nie zmieniło.
 * @param before zawartość przed próbą.
 * @param after zawartość po zapisie.
 * @param ecu identyfikacja sterownika.
 * @param engineRpm obroty odczytane przed próbą; 0 oznacza silnik zatrzymany.
 */
class RamProbeResult(
    val address: Int,
    val accepted: Boolean,
    val landed: Boolean?,
    val restored: Boolean,
    val before: Int,
    val after: Int,
    val ecu: String,
    val engineRpm: Double,
) {
    /** Jednozdaniowy wniosek — to, po co się to robi. */
    val verdict: String
        get() = when {
            !accepted -> "Sterownik ODMÓWIŁ zapisu pod adresem " + hex4(address) +
                ". Pod tym adresem strojenie na żywo nie przejdzie."
            landed == null -> "Sterownik PRZYJĄŁ zapis pod adresem " + hex4(address) +
                " (zapisana została ta sama wartość, więc nic się nie zmieniło)."
            landed -> "Sterownik przyjął zapis i bajt FAKTYCZNIE się zmienił — droga do pamięci działa."
            else -> "Sterownik przyjął zapis, ale odczyt kontrolny pokazuje " + hex2(after) +
                " zamiast zapisanej wartości: potwierdzenie nie oznacza tu zapisu."
        }

    private fun hex4(v: Int) = String.format(Locale.ROOT, "%04X", v and 0xFFFF)
}

/** Sterownik pracuje — próba zapisu do pamięci przy pracującym silniku jest odmawiana. */
class EngineRunningException(val rpm: Double) :
    Exception("silnik pracuje (" + String.format(Locale.ROOT, "%.0f", rpm) + " obr/min)")

/**
 * Sprawdza, czy sterownik przyjmuje zapis do pamięci (blok 0C) pod wskazanym adresem.
 *
 * To jest pytanie, od którego zaczyna się strojenie na żywo, i jedyne, na które da się odpowiedzieć bez łatki w
 * oprogramowaniu sterownika. Odpowiedzi udziela sam sterownik: potwierdzeniem albo odmową.
 *
 * Co robi i czego nie robi:
 *
 * * **Najpierw czyta** zawartość adresu — bez tego nie byłoby czym cofnąć zmiany.
 * * **Sprawdza obroty** i odmawia przy pracującym silniku. Nie jest to ostrzeżenie w interfejsie, tylko odczyt
 *   bloku pomiarowego: zapis w nieznane miejsce pamięci pracującego sterownika może zaburzyć cokolwiek.
 * * **Przywraca** poprzednią zawartość zaraz po sprawdzeniu i weryfikuje przywrócenie drugim odczytem.
 * * **Nie wie, co oznacza żaden adres.** Adres podaje użytkownik, bo to on zna swoje oprogramowanie.
 */
class RamProbeSession(
    private val openPort: () -> SerialTransport,
    private val address: Int = EcuModules.EngineAddress,
) {

    /** Co zapisać podczas próby. */
    enum class Mode {
        /**
         * Zapisuje tę samą wartość, która tam już jest.
         *
         * Rozstrzyga, czy sterownik w ogóle przyjmuje blok zapisu, i NIC nie zmienia — nawet na chwilę. Nie
         * rozstrzyga, czy bajty faktycznie trafiają pod adres, bo zapisana wartość jest nieodróżnialna od
         * poprzedniej.
         */
        SameValue,

        /**
         * Zapisuje wartość z odwróconym najmłodszym bitem, sprawdza odczytem i przywraca poprzednią.
         *
         * Rozstrzyga także to, czy zapis faktycznie dochodzi — kosztem zmienionego bajtu na czas jednej wymiany.
         */
        FlipOneBit,
    }

    var Log: ((String) -> Unit)? = null
    var TraceSink: ((String) -> Unit)? = null

    private val trace = java.util.ArrayDeque<String>()

    /**
     * @param at adres 16-bitowy do sprawdzenia.
     * @throws EngineRunningException gdy silnik pracuje.
     */
    fun Probe(at: Int, mode: Mode = Mode.SameValue): RamProbeResult {
        val link = KLineLink(openPort(), 9600, true, false)
        try {
            if (TraceSink != null) link.Trace = { line -> addTrace(line) }
            val quiet = System.nanoTime()
            while (link.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) { }

            val s = KLineConnect.Open(link, address, false, false)
            if (s !is Kw1281Session) {
                try { s.Dispose() } catch (_: Exception) { }
                throw KLineException("blok zapisu pamięci jest funkcją KW1281, a ten sterownik odpowiada " + s.Protocol)
            }
            try {
                val text = ArrayList<String>()
                for (l in s.Identify()) if (l.isNotBlank()) text.add(l.trim())
                val ecu = text.joinToString("  ")
                Log?.invoke("Sterownik: $ecu")

                // Obroty z bloku 001. Odmowa przy pracującym silniku jest tu odczytem, nie ostrzeżeniem.
                val rpm = EngineRpm(s)
                Log?.invoke(String.format(Locale.ROOT, "Obroty silnika: %.0f", rpm))
                if (rpm > 100.0) throw EngineRunningException(rpm)

                val before = s.ReadRam(at, 1)
                    ?: throw KLineException(
                        "sterownik odmówił ODCZYTU pod adresem " + String.format(Locale.ROOT, "%04X", at) +
                            " — bez odczytu nie ma czym cofnąć zapisu, więc próba się nie odbyła",
                    )
                val original = before[0].toInt() and 0xFF
                Log?.invoke("Przed próbą: " + hex2(original))

                val write = when (mode) {
                    Mode.SameValue -> original
                    Mode.FlipOneBit -> original xor 0x01
                }
                val accepted = s.WriteMemory(at, byteArrayOf(write.toByte()))
                Log?.invoke(if (accepted) "Zapis przyjęty." else "Zapis ODRZUCONY przez sterownik.")

                var after = original
                var landed: Boolean? = null
                var restored = true
                if (accepted && mode == Mode.FlipOneBit) {
                    after = (s.ReadRam(at, 1)?.get(0)?.toInt() ?: original) and 0xFF
                    landed = after == write
                    Log?.invoke("Odczyt kontrolny: " + hex2(after))
                    // Przywrócenie idzie zawsze, także gdy zapis nie doszedł — koszt żaden, a pewność większa.
                    val back = s.WriteMemory(at, byteArrayOf(original.toByte()))
                    val check = (s.ReadRam(at, 1)?.get(0)?.toInt() ?: -1) and 0xFF
                    restored = back && check == original
                    Log?.invoke(
                        if (restored) "Przywrócono " + hex2(original) + "."
                        else "NIE udało się przywrócić poprzedniej wartości (pod adresem jest " + hex2(check) + ").",
                    )
                }
                return RamProbeResult(at, accepted, landed, restored, original, after, ecu, rpm)
            } finally {
                try { s.Dispose() } catch (_: Exception) { }
            }
        } catch (e: Throwable) {
            dumpTrace(e.message ?: e.toString())
            throw e
        } finally {
            try { link.close() } catch (_: Exception) { }
        }
    }

    /** Obroty z bloku 001: pierwszy kanał w jednostce /min. Brak takiego kanału to 0 — i tak to jest raportowane. */
    private fun EngineRpm(s: Kw1281Session): Double {
        val values = try { s.ReadGroup(1) } catch (e: KLineException) { return 0.0 }
        for (v in values) if (v.Unit == "/min") return v.Value
        return 0.0
    }

    private fun addTrace(line: String) {
        trace.addLast(line)
        while (trace.size > 4000) trace.removeFirst()
    }

    private fun dumpTrace(why: String) {
        val sink = TraceSink ?: return
        if (trace.isEmpty()) return
        val sb = StringBuilder()
        for (l in trace) sb.append(l).append('\n')
        sb.append("--- ").append(why).append('\n')
        try { sink(sb.toString()) } catch (_: Exception) { }
        trace.clear()
    }
}
