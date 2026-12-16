/*
 * Ścieżka wsadu Bosch ME7 po KWP2000.
 *
 * Przepisane z projektu:
 *   Nefarious Motorsports ME7 ECU Flasher
 *   Copyright (C) 2017  Nefarious Motorsports Inc
 *   https://github.com/NefMoto/NefMotoOpenSource
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version. Pełny tekst licencji: plik LICENSE w katalogu głównym.
 *
 * Zmiany wobec oryginału: przepisane z C# na Kotlin, bez maszyny stanów opartej na zdarzeniach (tu pętla
 * synchroniczna), bez warstwy interfejsu Windows. Kolejność i treść ramek protokołu zachowane — one muszą się
 * zgadzać, bo rozmawiają ze sterownikiem w aucie.
 */
package vagsuite.flash

import vagsuite.kline.KLineException
import vagsuite.kline.Kwp2000Session
import vagsuite.util.u8

/**
 * Dostęp zabezpieczający ME7 — klucz liczony z ziarna tablicą i pięcioma obrotami.
 *
 * To nie jest „ziarno plus stała" jak w EDC16: sterownik przesuwa ziarno bitowo i przy przeniesieniu miesza je
 * ze stałą z tablicy 64 pozycji. Algorytm odtworzony w NefMoto z kodu sterownika i tam zweryfikowany.
 */
object Me7Security {

    /** Ziarno, o które pyta się domyślnie — dokumentacja programowania VAG-a mówi wyłącznie o 0x01. */
    const val DefaultSeedLevel = 0x01

    /** Indeks w tablicy kluczy działający na sterownikach z lat 2000–2003. */
    const val DefaultKeyIndex = 0x3F

    /** Liczba obrotów pętli. */
    const val Loops = 5

    private val KeyTable = longArrayOf(
        0x0A221289, 0x144890A1, 0x24212491, 0x290A0285, 0x42145091, 0x504822C1, 0x0A24C4C1, 0x14252229,
        0x24250525, 0x2510A491, 0x28488863, 0x29148885, 0x422184A5, 0x49128521, 0x50844A85, 0x620CC211,
        0x124452A9, 0x18932251, 0x2424A459, 0x29149521, 0x42352621, 0x4A512289, 0x52A48911, 0x11891475,
        0x22346523, 0x4A3118D1, 0x64497111, 0x0AE34529, 0x15398989, 0x22324A67, 0x2D12B489, 0x132A4A75,
        0x19B13469, 0x25D2C453, 0x4949349B, 0x524E9259, 0x1964CA6B, 0x24F5249B, 0x28979175, 0x352A5959,
        0x3A391749, 0x51D44EA9, 0x564A4F25, 0x6AD52649, 0x76493925, 0x25DE52C9, 0x332E9333, 0x68D64997,
        0x494947FB, 0x33749ACF, 0x5AD55B5D, 0x7F272A4F, 0x35BD5B75, 0x3F5AD55D, 0x5B5B6DAD, 0x6B5DAD6B,
        0x75B57AD5, 0x5DBAD56F, 0x6DBF6AAD, 0x75775EB5, 0x5AEDFED5, 0x6B5F7DD5, 0x6F757B6B, 0x5FBD5DBD,
    )

    /**
     * Klucz dla podanego ziarna (32 bity, bajt starszy pierwszy).
     *
     * W każdym obrocie: gdy najstarszy bit jest zapalony, przesuwamy w lewo, wstawiamy 1 na najmłodszej pozycji
     * i mieszamy ze stałą z tablicy; w przeciwnym razie samo przesunięcie.
     */
    fun Key(seed: Long, keyIndex: Int = DefaultKeyIndex, loops: Int = Loops): Long {
        var key = seed and 0xFFFFFFFFL
        val constant = KeyTable[keyIndex.coerceIn(0, KeyTable.size - 1)]
        repeat(loops) {
            key = if (key >= 0x80000000L) {
                (((key shl 1) and 0xFFFFFFFFL) or 1L) xor constant
            } else {
                (key shl 1) and 0xFFFFFFFFL
            }
        }
        return key and 0xFFFFFFFFL
    }
}

/** Suma kontrolna, której oczekuje procedura sprawdzająca w sterowniku: CRC-32, obcięty do 16 bitów. */
object Me7Checksum {

    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    /** Pełny CRC-32. */
    fun Crc32(data: ByteArray, from: Int = 0, count: Int = data.size - from): Long {
        var c = 0xFFFFFFFF.toInt()
        for (i in from until from + count) c = table[(c xor data[i].toInt()) and 0xFF] xor (c ushr 8)
        return (c.inv().toLong()) and 0xFFFFFFFFL
    }

    /** Szesnaście młodszych bitów CRC-32 — tyle mieści ramka procedury. */
    fun Crc16(data: ByteArray, from: Int = 0, count: Int = data.size - from): Int =
        (Crc32(data, from, count) and 0xFFFFL).toInt()
}

/**
 * Układ pamięci flash sterownika: adres bazowy i rozmiary sektorów.
 *
 * Rozmiary biorą się z karty katalogowej kości, nie z oprogramowania — stąd wolno je tu wpisać wprost.
 * Rozróżnienie BB/BT dotyczy tego, na którym końcu kości siedzi grupa małych sektorów; zły wybór objawia się
 * dopiero przy kasowaniu, dlatego do ODCZYTU wystarczy rozmiar, a rozróżnienie ma znaczenie przy zapisie.
 */
class Me7Layout(
    val name: String,
    val baseAddress: Long,
    val sectorSizes: IntArray,
) {
    val size: Int get() = sectorSizes.sum()

    /** Zakresy sektorów jako pary (adres początkowy, długość). */
    fun Sectors(): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>(sectorSizes.size)
        var a = baseAddress
        for (s in sectorSizes) { out.add(a to s); a += s }
        return out
    }

    companion object {
        /** 512 KB, grupa małych sektorów na dole — najczęstszy układ w ME7.5. */
        val F400BB = Me7Layout(
            "29F400BB", 0x800000,
            // Grupa rozruchowa (64 KB) i siedem sektorów po 64 KB daje 512 KB.
            intArrayOf(16384, 8192, 8192, 32768) + IntArray(7) { 65536 },
        )

        /** 1 MB, grupa małych sektorów na dole — najczęstszy układ w ME7.1. */
        val F800BB = Me7Layout(
            "29F800BB", 0x800000,
            // Grupa rozruchowa (16+8+8+32 KB = 64 KB) i piętnaście sektorów po 64 KB daje równy megabajt.
            intArrayOf(16384, 8192, 8192, 32768) + IntArray(15) { 65536 },
        )

        val All = listOf(F400BB, F800BB)

        /** Układ o podanym rozmiarze, albo null. */
        fun BySize(bytes: Int): Me7Layout? = All.firstOrNull { it.size == bytes }
    }
}

/** Wynik próby odczytu wsadu. */
class Me7ReadResult(
    val data: ByteArray,
    /** Czy flaga, którą ustawia logowanie, została zgaszona sekwencją zamykającą. */
    val flagCleared: Boolean,
    val notes: List<String>,
)

/**
 * Odczyt wsadu ME7 przez KWP2000.
 *
 * **Dlaczego sekwencja zamykająca jest obowiązkowa.** W ME7 samo poprawne zalogowanie ustawia w pamięci EEPROM
 * bit, który przy kolejnym cyklu kluczyka zapisuje kod P0602 („błąd sumy kontrolnej pamięci sterownika"). Gasi go
 * dopiero TRZYKROTNE z rzędu zgodne sprawdzenie sumy kontrolnej, przy zamkniętym uploadzie. Odczyt, który
 * urwałby się po zalogowaniu, zostawiłby w aucie kod, którego ta aplikacja nie umie skasować — dlatego sekwencja
 * zamykająca idzie zawsze, także po niepowodzeniu, i dlatego jej wynik jest raportowany osobno.
 *
 * Sesja: wyłącznie rozwojowa (10 86). Sesji programującej (10 85) ta ścieżka nie otwiera — to ona kasuje
 * sektory, a do odczytu nie jest potrzebna.
 */
class Me7FlashReader(
    private val s: Kwp2000Session,
    private val log: ((String) -> Unit)? = null,
) {

    /** Największa porcja jednej ramki przesyłania. */
    private val maxBlock = 124

    /**
     * Czyta cały układ [layout].
     *
     * @param isStopRequested przerwanie na żądanie — sekwencja zamykająca i tak zostanie wykonana.
     * @param onProgress ile bajtów z ilu.
     */
    fun Read(
        layout: Me7Layout,
        isStopRequested: (() -> Boolean)? = null,
        onProgress: ((Int, Int) -> Unit)? = null,
        /** Sesja i odblokowanie są już załatwione — powtórne logowanie nie jest darmowe, patrz flaga P0602. */
        alreadyOpen: Boolean = false,
    ): Me7ReadResult {
        val notes = ArrayList<String>()
        val data = ByteArray(layout.size)
        var got = 0
        var uploadOpen = false

        if (!alreadyOpen) OpenDevelopmentSession()
        val unlocked = alreadyOpen || Unlock()
        if (!unlocked) {
            // Bez dostępu zabezpieczającego upload bywa odmówiony. Flaga P0602 nie została ustawiona, bo
            // logowanie się nie powiodło — więc nie ma czego gasić i można wyjść czysto.
            throw KLineException(
                "sterownik nie przyjął klucza dostępu zabezpieczającego; wsadu nie da się odczytać, ale nic w " +
                    "nim nie zostało zmienione",
            )
        }

        try {
            RequestUpload(layout.baseAddress, layout.size)
            uploadOpen = true
            log?.invoke("Upload otwarty: ${layout.name}, ${layout.size / 1024} KB od 0x%06X".format(layout.baseAddress))

            while (got < data.size) {
                if (isStopRequested?.invoke() == true) throw KLineException("przerwano na żądanie")
                val r = s.Request(0x36)
                // 76 <bajty…>
                val n = r.size - 1
                if (n <= 0) throw KLineException("ramka przesyłania bez danych")
                val take = minOf(n, data.size - got)
                System.arraycopy(r, 1, data, got, take)
                got += take
                onProgress?.invoke(got, data.size)
            }
            s.Request(0x37)                        // RequestTransferExit — to on zdejmuje zatrzask uploadu
            uploadOpen = false
            log?.invoke("Odczyt zakończony: $got bajtów.")
        } catch (e: Throwable) {
            notes.add("Odczyt przerwany: ${e.message}")
            if (uploadOpen) {
                // Zatrzask uploadu blokuje liczenie sum kontrolnych, więc najpierw trzeba go zdjąć; bez tego
                // sekwencja zamykająca nie mogłaby zgasić flagi.
                try { s.Request(0x37) } catch (_: Throwable) { notes.add("Nie udało się zamknąć uploadu.") }
            }
            val cleared = ClearFlag(data, layout, notes)
            throw Me7ReadFailed(e.message ?: "odczyt nie powiódł się", cleared, notes)
        }

        val cleared = ClearFlag(data, layout, notes)
        return Me7ReadResult(data, cleared, notes)
    }

    /**
     * Rozpoznanie rozmiaru pamięci — zamiast pytania użytkownika, czy ma kość 512 KB czy 1 MB.
     *
     * Pyta sterownik tak, jak robi to oryginalne narzędzie: prosi o upload całego zakresu i patrzy, czy zostanie
     * przyjęty. Prośba o upload jest nieszkodliwa, ale ZOSTAWIA ZATRZASK, który wstrzymuje liczenie sum
     * kontrolnych — dlatego każda próba jest zamykana usługą 37, także ta odrzucona.
     *
     * @return rozpoznany układ; przy braku rozstrzygnięcia ten mniejszy, bo odczyt za krótki jest odwracalny, a
     *   odczyt poza zakresem kończy się odmową w połowie.
     */
    fun DetectLayout(): Me7Layout {
        for (layout in listOf(Me7Layout.F800BB, Me7Layout.F400BB)) {
            val r = s.RequestAllowNegative(
                0x35,
                ((layout.baseAddress shr 16) and 0xFF).toInt(),
                ((layout.baseAddress shr 8) and 0xFF).toInt(),
                (layout.baseAddress and 0xFF).toInt(),
                0x00,
                (layout.size shr 16) and 0xFF, (layout.size shr 8) and 0xFF, layout.size and 0xFF,
            )
            val accepted = r.isNotEmpty() && r.u8(0) == 0x75
            // Zamknięcie idzie zawsze: przyjęta prośba zostawia otwarty upload, a odrzucona i tak nic nie kosztuje.
            try { s.Request(0x37) } catch (_: Throwable) { }
            if (accepted) {
                log?.invoke("Rozpoznana pamięć: ${layout.name} (${layout.size / 1024} KB).")
                return layout
            }
            log?.invoke("${layout.name} odrzucone przez sterownik — próbuję mniejszego układu.")
        }
        log?.invoke("Rozmiaru nie udało się rozstrzygnąć; przyjmuję ${Me7Layout.F400BB.name}.")
        return Me7Layout.F400BB
    }

    /**
     * Cały odczyt bez pytania o cokolwiek: sesja, odblokowanie, rozpoznanie rozmiaru, odczyt, sekwencja zamykająca.
     */
    fun ReadAuto(
        isStopRequested: (() -> Boolean)? = null,
        onProgress: ((Int, Int) -> Unit)? = null,
    ): Me7ReadResult {
        OpenDevelopmentSession()
        if (!Unlock()) {
            throw KLineException(
                "sterownik nie przyjął klucza dostępu zabezpieczającego; wsadu nie da się odczytać, ale nic w " +
                    "nim nie zostało zmienione",
            )
        }
        val layout = DetectLayout()
        return Read(layout, isStopRequested, onProgress, alreadyOpen = true)
    }

    /** Sesja rozwojowa. Celowo nie programująca: tamta kasuje sektory i do odczytu nie jest potrzebna. */
    fun OpenDevelopmentSession() {
        s.Request(0x10, 0x86)
        log?.invoke("Otwarta sesja rozwojowa (10 86).")
    }

    /**
     * Dostęp zabezpieczający: prośba o ziarno, odpowiedź kluczem.
     *
     * Ziarno z samych zer znaczy, że sterownik jest już otwarty. Przyjęcie klucza potwierdza bajt 0x34 w
     * odpowiedzi — tak to opisuje dokumentacja programowania VAG-a.
     */
    fun Unlock(seedLevel: Int = Me7Security.DefaultSeedLevel): Boolean {
        val r = s.RequestAllowNegative(0x27, seedLevel)
        if (r.isEmpty() || r.u8(0) != 0x67) {
            log?.invoke("Sterownik odmówił podania ziarna.")
            return false
        }
        // 67 <poziom> <ziarno…>
        if (r.size < 3) return false
        if (r.size < 6) {
            val allZero = (2 until r.size).all { r.u8(it) == 0 }
            if (allZero) { log?.invoke("Sterownik jest już odblokowany."); return true }
            log?.invoke("Ziarno ma nieoczekiwaną długość (${r.size - 2} B).")
            return false
        }
        var seed = 0L
        for (i in 2 until 6) seed = (seed shl 8) or r.u8(i).toLong()
        val key = Me7Security.Key(seed)
        val answer = s.RequestAllowNegative(
            0x27, seedLevel + 1,
            ((key shr 24) and 0xFF).toInt(), ((key shr 16) and 0xFF).toInt(),
            ((key shr 8) and 0xFF).toInt(), (key and 0xFF).toInt(),
        )
        val ok = answer.size >= 3 && answer.u8(0) == 0x67 && answer.u8(2) == 0x34
        log?.invoke(if (ok) "Dostęp zabezpieczający przyznany." else "Sterownik nie przyjął klucza.")
        return ok
    }

    /** requestUpload (35): adres i długość po trzy bajty, format 00 (bez kompresji i szyfrowania). */
    fun RequestUpload(address: Long, size: Int) {
        s.Request(
            0x35,
            ((address shr 16) and 0xFF).toInt(), ((address shr 8) and 0xFF).toInt(), (address and 0xFF).toInt(),
            0x00,
            (size shr 16) and 0xFF, (size shr 8) and 0xFF, size and 0xFF,
        )
    }

    /**
     * Sprawdzenie sumy kontrolnej zakresu: 31 C5 z zakresem i oczekiwaną sumą, a potem 33 C5 po wynik.
     *
     * Odpowiedzi na 33 C5: „jeszcze liczę" (7F 33 23) — czekamy; zgodna (73 C5 00); niezgodna (7F 33 77).
     *
     * @return true, gdy sterownik potwierdził zgodność.
     */
    fun ChecksumRange(start: Long, end: Long, checksum: Int): Boolean {
        s.Request(
            0x31, 0xC5,
            ((start shr 16) and 0xFF).toInt(), ((start shr 8) and 0xFF).toInt(), (start and 0xFF).toInt(),
            ((end shr 16) and 0xFF).toInt(), ((end shr 8) and 0xFF).toInt(), (end and 0xFF).toInt(),
            (checksum shr 8) and 0xFF, checksum and 0xFF,
        )
        repeat(40) {
            val r = s.RequestAllowNegative(0x33, 0xC5)
            if (r.size >= 2 && r.u8(0) == 0x73) return true
            if (r.size >= 3 && r.u8(0) == 0x7F && r.u8(2) == 0x77) return false
            if (r.size >= 3 && r.u8(0) == 0x7F && r.u8(2) == 0x23) {
                vagsuite.kline.KLineLink.Sleep(100)
                return@repeat
            }
            return false
        }
        return false
    }

    /**
     * Sekwencja zamykająca: trzy zgodne sumy kontrolne z rzędu gaszą flagę, którą ustawiło logowanie.
     *
     * Zakresy to sektory 1, 2 i 3 układu — te same, których używa oryginalne narzędzie do gaszenia P0602.
     * Sumy liczone są z danych WŁAŚNIE odczytanych ze sterownika, więc zgadzają się z jego zawartością; gdy
     * odczyt się nie powiódł i tych danych nie ma, sekwencja nie ma czym się zgodzić i zwraca false.
     */
    fun ClearFlag(data: ByteArray, layout: Me7Layout, notes: MutableList<String>): Boolean {
        val sectors = layout.Sectors()
        if (sectors.size < 4) {
            notes.add("Układ pamięci ma mniej niż cztery sektory — nie ma na czym wykonać sekwencji zamykającej.")
            return false
        }
        var matches = 0
        for (i in 1..3) {
            val (addr, len) = sectors[i]
            val offset = (addr - layout.baseAddress).toInt()
            if (offset + len > data.size) break
            // Pusty (same zera) fragment znaczy, że tego sektora nie udało się odczytać — wtedy nie ma sensu
            // wysyłać sumy, bo z pewnością się nie zgodzi i tylko wyzerowałaby licznik zgodności.
            if ((offset until offset + len).all { data[it].toInt() == 0 }) {
                notes.add("Sektor $i nie został odczytany — sekwencja zamykająca pominięta.")
                return false
            }
            val sum = Me7Checksum.Crc16(data, offset, len)
            val ok = try {
                ChecksumRange(addr, addr + len - 1, sum)
            } catch (e: Throwable) {
                notes.add("Sprawdzenie sumy sektora $i nie doszło do skutku: ${e.message}")
                false
            }
            if (!ok) {
                notes.add("Sterownik zgłosił niezgodność sumy sektora $i.")
                return false
            }
            matches++
            log?.invoke("Suma kontrolna sektora $i zgodna ($matches z 3).")
        }
        val cleared = matches >= 3
        if (cleared) log?.invoke("Flaga ustawiona przez logowanie zgaszona.")
        else notes.add("Flagi ustawionej przez logowanie NIE udało się zgasić.")
        return cleared
    }
}

/**
 * Odczyt się nie powiódł; niesie informację, czy flagę udało się zgasić.
 *
 * To rozróżnienie jest najważniejszą rzeczą, jaką ten wyjątek przenosi: nieudany odczyt z zgaszoną flagą jest
 * tylko nieudanym odczytem, a nieudany z ustawioną zostawia w aucie kod P0602.
 */
class Me7ReadFailed(
    message: String,
    val flagCleared: Boolean,
    val notes: List<String>,
) : Exception(message)
