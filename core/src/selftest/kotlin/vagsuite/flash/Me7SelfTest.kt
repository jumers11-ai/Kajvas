package vagsuite.flash

import vagsuite.kline.KLineConnect
import vagsuite.kline.KLineLink
import vagsuite.kline.Kwp2000Session
import vagsuite.kline.SimulatedKw1281Ecu

private var checks = 0

private fun ck(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> same(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — oczekiwano <$expected>, jest <$actual>")
}

/** Sterownik ME7 na magistrali: wsad do wydania, ziarno i odpowiedź KWP2000 pod adresem 11. */
private fun me7(size: Int): SimulatedKw1281Ecu {
    val image = ByteArray(size) { ((it * 31 + 7) and 0xFF).toByte() }
    return SimulatedKw1281Ecu().apply {
        Address = 0x11
        ExpectedKwpBaud = 9600
        WakeScript.addLast(SimulatedKw1281Ecu.Wake.KWP2031)
        Me7Flash = image
        LongIdent9B = true
    }
}

private fun session(sim: SimulatedKw1281Ecu): Pair<Kwp2000Session, KLineLink> {
    val link = KLineLink(sim, 9600, true, false)
    val s = KLineConnect.Open(link, 0x11, false, false) as Kwp2000Session
    return s to link
}

fun main() {
    // ---- suma kontrolna: te same wektory o znanym wyniku, na których sprawdzono oryginał
    same(Me7Checksum.Crc32("123456789".toByteArray()), 0xCBF43926L, "CRC-32 wektora kontrolnego")
    same(Me7Checksum.Crc32(byteArrayOf(0, 0)), 0x41D912FFL, "CRC-32 dwóch zer")
    same(Me7Checksum.Crc32("12345678".toByteArray()), 0x9AE0DAAFL, "CRC-32 ośmiu cyfr")
    same(Me7Checksum.Crc32(ByteArray(65536) { 0x5A }), 0xF489848EL, "CRC-32 sektora 64 KB")
    same(Me7Checksum.Crc16("123456789".toByteArray()), 0x3926, "do ramki idzie 16 młodszych bitów")

    // ---- klucz dostępu: przesunięcia i mieszanie ze stałą z tablicy
    run {
        // Ziarno bez najstarszego bitu: pięć obrotów to czyste przesunięcie o 5.
        same(Me7Security.Key(0x00000001L), 0x20L, "ziarno bez najstarszego bitu to samo przesunięcie")
        same(Me7Security.Key(0x01020304L), (0x01020304L shl 5) and 0xFFFFFFFFL, "przesunięcie o pięć bitów")
        // Ziarno z zapalonym najstarszym bitem musi dać coś innego niż samo przesunięcie — inaczej mieszanie
        // ze stałą z tablicy w ogóle by nie działało.
        ck(
            Me7Security.Key(0x80000000L) != ((0x80000000L shl 5) and 0xFFFFFFFFL),
            "ziarno z najstarszym bitem przechodzi przez tablicę",
        )
        same(Me7Security.Key(0L), 0L, "zero zostaje zerem")
        ck(Me7Security.Key(0xFFFFFFFFL) <= 0xFFFFFFFFL, "klucz mieści się w 32 bitach")
    }

    // ---- układy pamięci: rozmiary z karty katalogowej, nie z sufitu
    same(Me7Layout.F400BB.size, 512 * 1024, "29F400BB to 512 KB")
    same(Me7Layout.F800BB.size, 1024 * 1024, "29F800BB to 1 MB")
    same(Me7Layout.BySize(512 * 1024)?.name, "29F400BB", "układ rozpoznany po rozmiarze")
    same(Me7Layout.F400BB.Sectors()[0], 0x800000L to 16384, "pierwszy sektor: 16 KB od 0x800000")
    same(Me7Layout.F400BB.Sectors()[1], 0x804000L to 8192, "drugi: 8 KB od 0x804000")
    same(Me7Layout.F400BB.Sectors()[3], 0x808000L to 32768, "czwarty: 32 KB od 0x808000")

    // ---- pełny odczyt: dane się zgadzają, a flaga po logowaniu zostaje ZGASZONA
    run {
        val sim = me7(512 * 1024)
        val (s, link) = session(sim)
        val lines = ArrayList<String>()
        val reader = Me7FlashReader(s) { lines.add(it) }
        var lastGot = 0
        val result = reader.Read(Me7Layout.F400BB, onProgress = { got, _ -> lastGot = got })
        s.Dispose(); link.close()

        same(result.data.size, 512 * 1024, "odczytano cały układ")
        ck(result.data.contentEquals(sim.Me7Flash!!), "zawartość zgadza się bajt w bajt")
        same(lastGot, 512 * 1024, "postęp doszedł do końca")
        ck(sim.Me7Unlocked, "dostęp zabezpieczający został przyznany")
        ck(sim.Me7TransferExits >= 1, "upload został zamknięty (usługa 37)")
        ck(!sim.Me7UploadOpen, "zatrzask uploadu zdjęty")
        ck(result.flagCleared, "flaga po logowaniu zgaszona: ${result.notes}")
        ck(!sim.Me7Flag, "i sterownik faktycznie jej nie trzyma — bez tego zostałby kod P0602")
        ck(sim.ProtocolErrors.isEmpty(), "cała sesja bez błędów protokołu: ${sim.ProtocolErrors}")
    }

    // ---- sesja programująca pozostaje zablokowana: do odczytu nie jest potrzebna, a to ona kasuje sektory
    run {
        val sim = me7(512 * 1024)
        val (s, link) = session(sim)
        var blocked: String? = null
        try { s.Request(0x10, 0x85) } catch (e: Exception) { blocked = e.message }
        s.Dispose(); link.close()
        ck(blocked != null && blocked!!.contains("10 85"), "sesja programująca nadal zablokowana: $blocked")
    }

    // ---- błędny klucz: odczyt nie rusza, ale flaga NIE zostaje ustawiona, bo logowanie się nie powiodło
    run {
        val sim = me7(512 * 1024)
        val (s, link) = session(sim)
        val reader = Me7FlashReader(s)
        s.Request(0x10, 0x86)
        // Klucz liczony z innego ziarna niż to, które poda sterownik.
        val wrong = s.RequestAllowNegative(0x27, 0x02, 0xDE, 0xAD, 0xBE, 0xEF)
        s.Dispose(); link.close()
        ck(wrong.size >= 1 && wrong[0].toInt() and 0xFF == 0x7F, "zły klucz odrzucony")
        ck(!sim.Me7Unlocked, "sterownik pozostaje zamknięty")
        ck(!sim.Me7Flag, "i NIE ustawił flagi — ustawia ją dopiero poprawny klucz")
    }

    // ---- przerwany odczyt: sekwencja zamykająca i tak idzie, a jej wynik jest raportowany
    run {
        val sim = me7(512 * 1024)
        val (s, link) = session(sim)
        var stop = false
        val reader = Me7FlashReader(s)
        var failed: Me7ReadFailed? = null
        try {
            reader.Read(Me7Layout.F400BB, isStopRequested = { stop }, onProgress = { got, _ ->
                // Przerywamy po pierwszych kilku kilobajtach — czyli zanim sektory 1-3 zostaną odczytane.
                if (got > 2048) stop = true
            })
        } catch (e: Me7ReadFailed) {
            failed = e
        }
        s.Dispose(); link.close()

        ck(failed != null, "przerwany odczyt kończy się wyjątkiem niosącym stan flagi")
        ck(!sim.Me7UploadOpen, "upload został zamknięty mimo przerwania — bez tego sumy by się nie policzyły")
        ck(!failed!!.flagCleared, "flagi nie udało się zgasić, bo brakło danych — i tak to jest zgłoszone")
        ck(failed!!.notes.any { it.contains("sekwencja zamykająca") || it.contains("nie został odczytany") },
            "powód jest nazwany: ${failed!!.notes}")
        ck(sim.Me7Flag, "flaga w sterowniku ZOSTAŁA ustawiona — dokładnie dlatego trzeba o tym powiedzieć")
    }

    // ---- zatrzask uploadu wstrzymuje liczenie sum: sterownik odpowiada „jeszcze liczę", dopóki trwa upload
    run {
        val sim = me7(512 * 1024)
        val (s, link) = session(sim)
        val reader = Me7FlashReader(s)
        reader.OpenDevelopmentSession()
        ck(reader.Unlock(), "odblokowanie przed testem zatrzasku")
        reader.RequestUpload(0x804000L, 8192)
        val sum = Me7Checksum.Crc16(sim.Me7Flash!!, 0x4000, 8192)
        val okWhileOpen = reader.ChecksumRange(0x804000L, 0x804000L + 8191, sum)
        ck(!okWhileOpen, "przy otwartym uploadzie suma nie jest potwierdzana")
        same(sim.Me7Matches, 0, "i nie liczy się do serii zgodności")
        s.Request(0x37)
        val okAfterExit = reader.ChecksumRange(0x804000L, 0x804000L + 8191, sum)
        ck(okAfterExit, "po zamknięciu uploadu ta sama suma jest już potwierdzana")
        s.Dispose(); link.close()
    }

    println("Me7SelfTest OK ($checks sprawdzeń)")
}
