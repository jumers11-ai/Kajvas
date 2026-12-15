package vagsuite.obd

import java.util.Locale

/**
 * Kod usterki generycznego OBD-II, w zapisie, który widać na każdym czytniku: litera układu i cztery cyfry.
 *
 * To NIE jest pięciocyfrowy kod VAG-a znany z VCDS — to inny system numeracji, wspólny dla wszystkich marek.
 * Opisów słownych tu nie ma z tego samego powodu co przy kodach VAG-a: aplikacja nie zawiera ich źródła, a
 * zgadnięty opis usterki bywa gorszy niż jego brak.
 */
class ObdDtc(val raw: Int, val kind: Kind) {

    /** Skąd kod pochodzi — ta sama usterka bywa zgłaszana w kilku z tych list. */
    enum class Kind { Stored, Pending, Permanent }

    /** „P0101”. */
    val code: String
        get() {
            val letter = "PCBU"[(raw shr 14) and 0x3]
            val d1 = (raw shr 12) and 0x3
            return String.format(Locale.ROOT, "%c%d%03X", letter, d1, raw and 0x0FFF)
        }

    override fun toString(): String = code

    override fun equals(other: Any?): Boolean = other is ObdDtc && other.raw == raw && other.kind == kind
    override fun hashCode(): Int = raw * 31 + kind.ordinal

    companion object {

        /**
         * Rozkłada odpowiedź na tryb 03, 07 albo 0A na kody.
         *
         * Dwie postaci odpowiedzi trzeba rozróżnić, bo różnią się o jeden bajt: po CAN (ISO 15765-4) po bajcie
         * trybu idzie LICZBA kodów, a potem pary bajtów — czyli nieparzyście. Po ISO 9141-2 i ISO 14230 liczby
         * nie ma, idą same pary — czyli parzyście. Parzystość rozstrzyga to jednoznacznie: 1+2n jest zawsze
         * nieparzyste, 2n zawsze parzyste. Pomyłka tutaj przesunęłaby wszystkie kody o pół bajtu i dała numery,
         * których w aucie nie ma.
         *
         * Pary 0000 to wypełniacz („brak kodu”) i są pomijane.
         */
        fun parse(frames: List<ElmFrame>, mode: Int, kind: Kind): List<ObdDtc> {
            val out = LinkedHashSet<ObdDtc>()
            val answer = (0x40 or mode) and 0xFF
            for (f in frames) {
                // Bajtu trybu szukamy, zamiast zakładać, że jest pierwszy: niektóre adaptery po ISO 14230
                // podają jeszcze bajt długości, a nadmiarowe bajty nagłówka też mogą zostać w danych.
                val at = (0 until f.size).firstOrNull { f.u8(it) == answer } ?: continue
                var i = at + 1
                val rest = f.size - 1 - at
                if (rest % 2 == 1) i = 2                 // po CAN: pomiń bajt liczby kodów
                while (i + 1 < f.size) {
                    val raw = (f.u8(i) shl 8) or f.u8(i + 1)
                    if (raw != 0) out.add(ObdDtc(raw, kind))
                    i += 2
                }
            }
            return out.toList()
        }
    }
}
