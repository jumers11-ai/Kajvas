package vagsuite.obd

import vagsuite.io.SerialTransport
import java.util.Locale

/** Odczyt jednego parametru: wartość albo powód, dla którego jej nie ma. */
class ObdReading(val pid: ObdPid, val value: Double?, val error: String? = null)

/**
 * Generyczne OBD-II przez interfejs typu ELM327 — dane na żywo, kody usterek i VIN.
 *
 * Zakres jest z założenia inny niż reszta aplikacji i warto wiedzieć dlaczego: ELM327 jest interpreterem, który
 * sam prowadzi protokół i udostępnia wyłącznie to, co przewiduje OBD-II. Firmowe funkcje VAG-a — bloki
 * pomiarowe KW1281, pamięć błędów sterowników, adaptacje, tryb podstawowy, odczyt i zapis wsadu — potrzebują
 * kabla przepuszczającego surowe bajty K-line i przez ten interfejs nie przejdą.
 *
 * W zamian OBD-II działa na każdym aucie z gniazdem OBD-II niezależnie od marki i rocznika, a ta sama warstwa
 * jest fundamentem pod nowsze protokoły grupy VAG (UDS po CAN), bo [Elm327.Request] wysyła dowolną usługę.
 */
class ObdSession(private val io: SerialTransport) {

    val elm = Elm327(io)

    /** Parametry zgłoszone przez sterownik jako obsługiwane; puste, dopóki nie wywołano [Probe]. */
    var Supported: List<ObdPid> = emptyList()
        private set

    /** Surowe mapy obsługiwanych parametrów — do logu i do diagnozy, gdy czegoś brakuje. */
    var SupportBitmaps: Map<Int, Long> = emptyMap()
        private set

    var Trace: ((String) -> Unit)?
        get() = elm.Trace
        set(v) { elm.Trace = v }

    /** Doprowadza adapter do pracy i ustala protokół. Zwraca opis protokołu. */
    fun Connect(): String {
        elm.Initialize()
        // Pierwsze żądanie jest tym, przy którym adapter faktycznie nawiązuje łączność z autem — dopiero po nim
        // ATDP mówi coś sensownego. 0100 nadaje się do tego najlepiej, bo odpowiada na nie każdy sterownik OBD-II.
        try { elm.RequestOrEmpty("0100", 10000) } catch (e: ElmException) { /* protokół i tak sprawdzamy niżej */ }
        return elm.DescribeProtocol()
    }

    /**
     * Pyta o mapy obsługiwanych parametrów i ustawia [Supported].
     *
     * O kolejną mapę pyta tylko wtedy, gdy poprzednia na to wskazuje (ostatni bit), więc na aucie, które zna
     * mało parametrów, idzie jedno żądanie zamiast czterech.
     */
    fun Probe(): List<ObdPid> {
        val maps = LinkedHashMap<Int, Long>()
        for (base in ObdPids.SupportBases) {
            val frames = elm.RequestOrEmpty(String.format(Locale.ROOT, "01%02X", base))
            val bits = BitmapOf(frames, base) ?: break
            maps[base] = bits
            if (bits and 1L == 0L) break          // ostatni bit: „są dalsze parametry”
        }
        SupportBitmaps = maps
        Supported = ObdPids.supported(maps)
        return Supported
    }

    /** 32 bity mapy obsługiwanych parametrów z odpowiedzi, albo null gdy jej nie ma. */
    private fun BitmapOf(frames: List<ElmFrame>, base: Int): Long? {
        for (f in frames) {
            val i = IndexOfAnswer(f, 0x01, base) ?: continue
            if (f.size < i + 4) continue
            return (f.u8(i).toLong() shl 24) or (f.u8(i + 1).toLong() shl 16) or
                (f.u8(i + 2).toLong() shl 8) or f.u8(i + 3).toLong()
        }
        return null
    }

    /**
     * Pozycja pierwszego bajtu danych w ramce będącej odpowiedzią na [mode]/[pid], albo null.
     *
     * Ramka bywa poprzedzona bajtem długości (niektóre adaptery po ISO 14230 podają go mimo ATH1), więc szukamy
     * pary „tryb+0x40, numer parametru” zamiast zakładać stałe przesunięcie. Zgadywanie przesunięcia dałoby
     * wartości przesunięte o bajt — czyli liczby wyglądające sensownie, a nieprawdziwe.
     */
    private fun IndexOfAnswer(f: ElmFrame, mode: Int, pid: Int): Int? {
        val answer = (0x40 or mode) and 0xFF
        for (i in 0 until maxOf(0, f.size - 1)) {
            if (f.u8(i) == answer && f.u8(i + 1) == (pid and 0xFF)) return i + 2
        }
        return null
    }

    /** Czyta jeden parametr. */
    fun Read(pid: ObdPid): ObdReading {
        val frames = try {
            elm.Request(pid.request, 2000)
        } catch (e: ElmNoDataException) {
            return ObdReading(pid, null, "sterownik nie podał tej wartości")
        } catch (e: ElmException) {
            return ObdReading(pid, null, e.message ?: "błąd adaptera")
        }
        for (f in frames) {
            val i = IndexOfAnswer(f, 0x01, pid.pid) ?: continue
            if (f.size < i + pid.bytes) continue
            val data = IntArray(pid.bytes) { f.u8(i + it) }
            return ObdReading(pid, pid.value(data))
        }
        return ObdReading(pid, null, "odpowiedź bez tego parametru")
    }

    /** Czyta po kolei podane parametry. */
    fun ReadAll(pids: List<ObdPid>): List<ObdReading> = pids.map { Read(it) }

    /** Kody zapisane (tryb 03), oczekujące (07) i trwałe (0A). */
    fun ReadDtcs(): List<ObdDtc> {
        val out = ArrayList<ObdDtc>()
        out.addAll(ObdDtc.parse(elm.RequestOrEmpty("03"), 0x03, ObdDtc.Kind.Stored))
        out.addAll(ObdDtc.parse(elm.RequestOrEmpty("07"), 0x07, ObdDtc.Kind.Pending))
        out.addAll(ObdDtc.parse(elm.RequestOrEmpty("0A"), 0x0A, ObdDtc.Kind.Permanent))
        return out
    }

    /**
     * Kasuje kody i gasi kontrolkę (tryb 04).
     *
     * Kasuje też gotowość testów pokładowych („monitory”), przez co auto przez jakiś czas nie przejdzie badania
     * emisji — dlatego wywoływane wyłącznie wprost, nigdy przy okazji odczytu.
     */
    fun ClearDtcs() {
        elm.Request("04", 8000)
    }

    /**
     * VIN z trybu 09, parametr 02 — albo null, gdy sterownik go nie podaje (starsze auta często nie).
     *
     * Odpowiedź to „49 02 01” i 17 znaków ASCII, zwykle w kilku ramkach, które [Elm327] już skleił.
     */
    fun ReadVin(): String? {
        val frames = elm.RequestOrEmpty("0902", 8000)
        for (f in frames) {
            val i = IndexOfAnswer(f, 0x09, 0x02) ?: continue
            // Po numerze parametru idzie jeszcze numer pozycji danych (01) — pomijamy go, gdy tam jest.
            var start = i
            if (f.size > start && f.u8(start) == 0x01) start++
            val sb = StringBuilder()
            for (j in start until f.size) {
                val c = f.u8(j)
                if (c in 0x20..0x7E) sb.append(c.toChar())
            }
            val vin = sb.toString().trim()
            if (vin.length >= 17) return vin.takeLast(17)
            if (vin.isNotEmpty()) return vin
        }
        return null
    }
}
