package vagsuite.kline

import vagsuite.io.SerialTransport
import java.util.Locale

/**
 * Co odpowiedziało na magistrali: rodzina sterownika, protokół i jego własna identyfikacja.
 *
 * @param family rozpoznana rodzina — [EcuFamily.Edc15] obejmuje też wszystkie sterowniki mówiące KW1281.
 * @param certain czy rozpoznanie wynika z treści identyfikacji, czy tylko z tego, jakim protokołem odpowiedział.
 *   Niepewne rozpoznanie wolno pokazać użytkownikowi, ale nie wolno na nim opierać zapisu do sterownika.
 * @param ident wiersze identyfikacyjne tak, jak je podał sterownik.
 * @param protocol „KW1281" albo „KWP2000".
 * @param text pełna identyfikacja w jednym wierszu — do logu.
 */
class EcuIdentity(
    val family: EcuFamily,
    val certain: Boolean,
    val ident: List<String>,
    val protocol: String,
) {
    val text: String get() = ident.joinToString("  ")

    /** Nazwa rodziny do pokazania; gdy rozpoznanie jest niepewne, mówi to wprost. */
    val label: String
        get() = when {
            !certain -> "nierozpoznany (odpowiedział $protocol)"
            family == EcuFamily.Edc15 -> "EDC15 lub inny sterownik KW1281"
            family == EcuFamily.Edc16 -> "EDC16 lub nowszy (KWP2000)"
            else -> "Bosch ME7"
        }
}

/**
 * Rozpoznanie sterownika przed jakąkolwiek pracą na wsadzie — wyłącznie odczyt identyfikacji, nic więcej.
 *
 * Po co: ścieżki wsadu są różne dla różnych rodzin, a wysłanie kluczy logowania EDC15 do benzynowego ME7 to
 * rozmowa z kimś, kto tych kluczy nie zna. Zamiast pytać użytkownika, czym jest jego sterownik, pytamy o to
 * sterownik.
 *
 * Sonda nie otwiera żadnej sesji programującej ani nie wykonuje logowania — to są operacje, które potrafią
 * zostawić w aucie ślad. Tu idzie tylko wybudzenie, odczyt identyfikacji i zakończenie sesji.
 */
object EcuIdentify {

    /**
     * @param openPort otwarcie portu; wywoływane raz na próbę.
     * @param address adres sterownika (zwykle 01).
     * @param log wiersze postępu.
     */
    fun Probe(
        openPort: () -> SerialTransport,
        address: Int = EcuModules.EngineAddress,
        log: ((String) -> Unit)? = null,
    ): EcuIdentity {
        // Najpierw wybudzenie 5-bodowe: odpowiada na nie EDC15, ME7 i każdy inny sterownik tej generacji, a
        // EDC16 po prostu milczy — cisza jest tu informacją, nie awarią.
        try {
            return ProbeWith(openPort, address, EcuFamily.Edc15, log)
        } catch (e: Throwable) {
            log?.invoke("Wybudzenie 5-bodowe bez odpowiedzi (${e.message}); próbuję szybkiego.")
        }
        // Potem wybudzenie szybkie: tak odpowiada EDC16 i nowsze.
        return ProbeWith(openPort, address, EcuFamily.Edc16, log)
    }

    private fun ProbeWith(
        openPort: () -> SerialTransport,
        address: Int,
        family: EcuFamily,
        log: ((String) -> Unit)?,
    ): EcuIdentity {
        val link = KLineLink(openPort(), 9600, true, false)
        try {
            // Ta sama cisza przed wybudzeniem co w pozostałych sesjach: sterownik, który jeszcze nadaje,
            // rozbiłby wybudzenie 5-bodowe.
            val quiet = System.nanoTime()
            while (link.TryReadByte(300) >= 0 && (System.nanoTime() - quiet) / 1_000_000L < 6000L) { }

            val s = EcuConnect.Open(link, address, family)
            try {
                val lines = ArrayList<String>()
                for (l in s.Identify()) if (l.isNotBlank()) lines.add(l.trim())
                val id = Classify(lines, s.Protocol)
                log?.invoke("Sterownik: ${id.label} [${s.Protocol}] ${id.text}")
                return id
            } finally {
                try { s.Dispose() } catch (_: Exception) { }
            }
        } finally {
            try { link.close() } catch (_: Exception) { }
        }
    }

    /**
     * Rozpoznanie rodziny z treści identyfikacji.
     *
     * Treść jest różna u różnych producentów modułów i bywa, że rodziny w niej w ogóle nie ma — wtedy
     * rozpoznanie jest NIEPEWNE i tak zostaje opisane, zamiast zgadywać. Protokół sam w sobie nie wystarcza:
     * ME7 odpowiada KW1281 dokładnie tak samo jak EDC15.
     */
    fun Classify(ident: List<String>, protocol: String): EcuIdentity {
        val t = ident.joinToString(" ").uppercase(Locale.ROOT)
        val me7 = t.contains("ME7") || t.contains("MOTRONIC") || t.contains("ME 7")
        val edc16 = t.contains("EDC16")
        val edc15 = t.contains("EDC15") || t.contains("EDC 15")
        return when {
            // Kolejność ma znaczenie: identyfikacja ME7 bywa zarazem „MOTRONIC", a EDC16 nigdy nie jest ME7.
            edc16 -> EcuIdentity(EcuFamily.Edc16, true, ident, protocol)
            me7 -> EcuIdentity(EcuFamily.Me7, true, ident, protocol)
            edc15 -> EcuIdentity(EcuFamily.Edc15, true, ident, protocol)
            // Bez nazwy rodziny zostaje sam protokół, i tylko tyle wolno z niego wyczytać.
            protocol == "KW1281" -> EcuIdentity(EcuFamily.Edc15, false, ident, protocol)
            else -> EcuIdentity(EcuFamily.Edc16, false, ident, protocol)
        }
    }
}
