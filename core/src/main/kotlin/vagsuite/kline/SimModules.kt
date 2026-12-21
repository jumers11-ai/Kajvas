package vagsuite.kline

import vagsuite.io.SerialTransport
import vagsuite.obd.SimulatedElm327
import java.util.concurrent.ConcurrentHashMap

/**
 * Tryb symulacji: sterowniki, z którymi można się „połączyć" bez samochodu.
 *
 * Po co: sprawdzenie ekranów, przepływów i komunikatów bez kabla i bez auta — także tych, które na prawdziwym
 * sterowniku są ryzykowne (zapis adaptacji, kasowanie błędów, próba zapisu do pamięci).
 *
 * Czego to NIE jest: nie jest wzorcem zachowania prawdziwych sterowników. Numery części, opisy, kody błędów
 * i kanały adaptacji są wymyślone na potrzeby symulacji, a wartości pomiarowe to poprawnie zakodowane, ale
 * dowolne liczby. Że coś działa w symulacji, mówi tylko tyle, że działa obsługa po stronie aplikacji — nie to,
 * że zadziała na konkretnym sterowniku.
 *
 * Czego symulator nie obejmuje: odczytu i zapisu wsadu (EDC15 wymaga programu ładującego, ME7 prawdziwego
 * obrazu pamięci) oraz kodowania, bo tego aplikacja jeszcze nie ma.
 */
class SimModule(
    val address: Int,
    val name: String,
    val partNumber: String,
    val component: String,
    val coding: Int,
    /** Błędy na starcie: [kod, status, trwały]. Trwały wraca po skasowaniu, pozostałe znikają. */
    val faults: List<IntArray>,
    /** Kanały adaptacji i ich wartości początkowe. */
    val channels: Map<Int, Int>,
    /** Wyjścia, które moduł przechodzi w teście elementów wykonawczych (kody VAG); pusta lista = od razu koniec. */
    val outputTests: IntArray = IntArray(0),
) {
    val isEngine: Boolean get() = address == 0x01

    /** Bloki identyfikacji KW1281: numer części, opis, kodowanie jako tekst i jako bajty. */
    fun identBlocks(): List<Pair<Int, ByteArray>> = listOf(
        0xF6 to partNumber.toByteArray(Charsets.ISO_8859_1),
        0xF6 to component.toByteArray(Charsets.ISO_8859_1),
        0xF6 to String.format(java.util.Locale.ROOT, " %04d ", coding).toByteArray(Charsets.ISO_8859_1),
        0xF6 to byteArrayOf((coding shr 8).toByte(), coding.toByte(), 0x41),
    )

    /** Rekord 1A 9B w układzie EDC16: tekst części od bajtu 1, kod warsztatu (6 bajtów) od 21. */
    fun kwpIdent9B(workshopCode: IntArray): IntArray {
        val rec = IntArray(27)
        rec[0] = 0x9B
        for (i in partNumber.indices) if (1 + i < 21) rec[1 + i] = partNumber[i].code
        for (i in 0 until 6) rec[21 + i] = workshopCode[i]
        return rec
    }
}

/** Stan modułu, który przeżywa zamknięcie połączenia: ten sam sterownik po ponownym podłączeniu. */
class SimState(val module: SimModule) {
    val channels = ConcurrentHashMap<Int, Int>(module.channels)
    val faults: MutableList<IntArray> = ArrayList<IntArray>().also { l -> module.faults.forEach { l.add(it.copyOf()) } }
}

object SimModules {
    // Typy bloków pomiarowych, które aplikacja umie przeliczyć: obroty, temperatura, napięcie, prędkość, ciśnienie...
    private val types = intArrayOf(0x07, 0x05, 0x06, 0x12, 0x21, 0x04, 0x17, 0x27, 0x31)

    private fun fault(code: Int, status: Int, persistent: Boolean = false) =
        intArrayOf(code, status, if (persistent) 1 else 0)

    private val faultsByAddress: Map<Int, List<IntArray>> = mapOf(
        0x01 to listOf(fault(16486, 0x23), fault(16684, 0x91), fault(17621, 0x10, persistent = true)),
        0x03 to listOf(fault(1276, 0x24), fault(1130, 0x10, persistent = true)),
        0x08 to listOf(fault(1500, 0x28)),
        0x09 to listOf(fault(2024, 0x25), fault(1936, 0x93)),
        0x15 to listOf(fault(1558, 0x10, persistent = true)),
        0x17 to listOf(fault(1101, 0x22)),
        0x19 to listOf(fault(1300, 0x26)),
        0x46 to listOf(fault(1707, 0x21)),
        // 0x25, 0x56 i reszta: bez błędów — żeby było widać też odpowiedź „nic nie zapisano"
    )

    fun of(address: Int): SimModule {
        val a = address and 0xFF
        val named = EcuModules.byAddress(a)
        val name = named?.name ?: "Module %02X".format(a)
        val part = String.format(java.util.Locale.ROOT, "SIM-%02X-0001", a)                   // 11 znaków
        val comp = ("SIM " + name).take(15).padEnd(15) + " 0001"
        val coding = if (a == 0x01) 0x0102 else (a shl 4) or 0x01
        val channels = LinkedHashMap<Int, Int>()
        for (ch in 1..12) channels[ch] = 100 * ch + a
        val tests = when (a) {
            0x01 -> intArrayOf(0x0243, 0x04F1, 0x04F2, 0x0480)                         // N75, EGR, przekaźnik żarowy, wentylator
            0x17 -> intArrayOf(0x0296, 0x0295, 0x0298, 0x0297, 0x031E, 0x029A)         // wskaźniki, segmenty, gong
            else -> IntArray(0)
        }
        return SimModule(a, name, part, comp, coding, faultsByAddress[a] ?: emptyList(), channels, tests)
    }

    /**
     * Trójki grupy pomiarowej [g] (1..16). Wartości poruszają się w czasie, żeby widać było odświeżanie.
     * Grupa 1 silnika podaje obroty w pierwszej trójce; [engineStopped] zeruje je, tak jak stojący silnik.
     */
    fun triplets(m: SimModule, g: Int, engineStopped: Boolean): IntArray? {
        if (g !in 1..16) return null
        val t = System.nanoTime() / 1_000_000.0
        fun wiggle(base: Int, amp: Int, k: Int): Int =
            (base + Math.sin(t / (700.0 + 130.0 * k) + g + k) * amp).toInt().coerceIn(1, 255)
        if (m.isEngine && g == 1) {
            return intArrayOf(
                0x01, if (engineStopped) 0 else 100, wiggle(31, 3, 0),     // obroty = a*b/5 -> ok. 600-680 obr/min
                0x21, 200, wiggle(50, 8, 1),
                0x22, 100, wiggle(148, 4, 2),
                0x05, 10, wiggle(120, 2, 3),
            )
        }
        val out = IntArray(12)
        for (k in 0 until 4) {
            val type = types[(g * 4 + k) % types.size]
            out[k * 3] = type
            out[k * 3 + 1] = if (type == 0x07) 100 else 10
            out[k * 3 + 2] = wiggle(60 + 20 * k, 12, k)
        }
        return out
    }
}

/**
 * Włącznik i fabryka symulowanych kabli. Cała aplikacja otwiera kabel w dwóch miejscach, a oba pytają tutaj.
 */
object Simulation {
    @Volatile var enabled = false

    /** Czy symulowany silnik pracuje. Przy pracującym próba zapisu do pamięci słusznie odmawia. */
    @Volatile var engineRunning = true

    private val states = ConcurrentHashMap<Int, SimState>()

    fun state(address: Int): SimState = states.getOrPut(address and 0xFF) { SimState(SimModules.of(address)) }

    /** Przywraca wszystkie moduły do stanu początkowego: błędy wracają, adaptacje do wartości wyjściowych. */
    fun reset() = states.clear()

    /** Kabel KKL z sterownikiem odpowiadającym na dowolny adres. */
    fun openKLine(): SerialTransport = SimulatedKw1281Ecu().apply {
        AnyAddress = true
        Animate = true
        Patched = false                 // brak łatki fastdiag: grupa 96 i blok 30 nie istnieją
        RamAnswers = true               // blok 01 odpowiada, więc próba zapisu do pamięci ma co sprawdzać
        EngineStopped = !engineRunning
    }

    /** Adapter ELM327 z autem, które ma kilka parametrów i dwa kody błędów. */
    fun openElm(): SerialTransport = SimulatedElm327().apply {
        Stored.add(0x0101)
        Stored.add(0x0234)
    }
}
