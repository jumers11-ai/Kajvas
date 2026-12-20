package vagsuite.edc16

import vagsuite.map.CellFormat
import vagsuite.map.MapDefFile
import vagsuite.map.MapDefinition
import vagsuite.map.SignRule

private var checks = 0

private fun ck(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> same(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — oczekiwano <$expected>, jest <$actual>")
}

fun main() {
    // ---- kolejność bajtów: to jest sedno różnicy między EDC15 a EDC16
    run {
        val bytes = byteArrayOf(0x12, 0x34.toByte())
        same(CellFormat.Edc16Word.readRaw(bytes, 0), 0x1234, "big-endian czyta starszy bajt pierwszy")
        same(CellFormat.Edc15.readRaw(bytes, 0), 0x3412, "little-endian czyta młodszy bajt pierwszy")
        ck(
            CellFormat.Edc16Word.readRaw(bytes, 0) != CellFormat.Edc15.readRaw(bytes, 0),
            "te same bajty dają różne wartości — dlatego format musi być cechą mapy",
        )

        // zapis w obie strony
        val out = ByteArray(2)
        CellFormat.Edc16Word.write(out, 0, 0x1234)
        same(out[0].toInt() and 0xFF, 0x12, "zapis big-endian: starszy bajt pierwszy")
        same(out[1].toInt() and 0xFF, 0x34, "zapis big-endian: młodszy bajt drugi")
        CellFormat.Edc15.write(out, 0, 0x1234)
        same(out[0].toInt() and 0xFF, 0x34, "zapis little-endian: młodszy bajt pierwszy")

        // odczyt → zapis → odczyt nie zmienia wartości, w każdym formacie
        for (fmt in listOf(
            CellFormat.Edc15, CellFormat.Edc16Word, CellFormat.Edc16WordSigned,
            CellFormat.Edc16Byte, CellFormat.Edc16ByteSigned,
        )) {
            val buf = ByteArray(fmt.bytes)
            for (raw in 0..fmt.rawMax) {
                fmt.write(buf, 0, raw)
                same(fmt.readRaw(buf, 0), raw, "pełny obrót dla " + fmt.label + " przy " + raw)
                val signed = fmt.read(buf, 0)
                fmt.write(buf, 0, signed)
                same(fmt.readRaw(buf, 0), raw, "zapis wartości ze znakiem wraca na te same bajty (" + fmt.label + ")")
            }
        }
    }

    // ---- reguły znaku
    run {
        same(CellFormat.Edc16WordSigned.applySign(0x8000), -32768, "uzupełnienie do dwóch: 0x8000 jest ujemne")
        same(CellFormat.Edc15.applySign(0x8000), 0x8000, "stara reguła EDC15: 0x8000 zostaje dodatnie")
        same(CellFormat.Edc15.applySign(0xF001), 0xF001 - 0x10000, "stara reguła EDC15: ujemne dopiero powyżej 0xF000")
        same(CellFormat.Edc16Word.applySign(0xFFFF), 0xFFFF, "bez znaku: nic się nie zmienia")
        same(CellFormat.Edc16ByteSigned.applySign(0xFF), -1, "bajt ze znakiem: 0xFF to -1")
        same(CellFormat(1, false, SignRule.Unsigned).rawMax, 0xFF, "zakres komórki jednobajtowej")
        var threw = false
        try { CellFormat(3, false, SignRule.Unsigned) } catch (_: IllegalArgumentException) { threw = true }
        ck(threw, "szerokość inna niż 1 i 2 bajty jest odrzucana")
    }

    // ---- rozpoznawanie wariantów: rozmiar decyduje, bo pomyłka zabija sterownik
    run {
        same(Edc16Variant.U1.flashBytes, 1 shl 20, "EDC16U1 ma 1 MB")
        same(Edc16Variant.U31.flashBytes, 2 shl 20, "EDC16U31 ma 2 MB")
        same(Edc16Variant.U34.flashBytes, 2 shl 20, "EDC16U34 ma 2 MB")

        // napis w pliku rozstrzyga
        val u34 = ByteArray(2 shl 20)
        "EDC16U34".forEachIndexed { i, c -> u34[0x1000 + i] = c.code.toByte() }
        val d34 = Edc16Detect.detect(u34)
        same(d34.variant, Edc16Variant.U34, "napis EDC16U34 rozpoznany")
        ck(d34.certain, "rozpoznanie z napisu jest pewne")
        same(d34.sizeProblem, null, "2 MB zgadza się z U34")

        // dłuższa nazwa nie może dopasować się jako krótsza
        val u31 = ByteArray(2 shl 20)
        "EDC16U31".forEachIndexed { i, c -> u31[0x20 + i] = c.code.toByte() }
        same(Edc16Detect.detect(u31).variant, Edc16Variant.U31, "EDC16U31 nie jest czytane jako EDC16U1")

        // sam rozmiar 1 MB wskazuje U1 jednoznacznie, ale bez pewności
        val oneMb = Edc16Detect.detect(ByteArray(1 shl 20))
        same(oneMb.variant, Edc16Variant.U1, "1 MB pasuje tylko do U1")
        ck(!oneMb.certain, "rozpoznanie z samego rozmiaru nie jest pewne")

        // 2 MB bez napisu to U31 ALBO U34 — i tak musi zostać powiedziane
        val twoMb = Edc16Detect.detect(ByteArray(2 shl 20))
        same(twoMb.variant, null, "2 MB bez napisu nie wskazuje jednego wariantu")
        same(twoMb.candidates.size, 2, "2 MB pasuje do dwóch wariantów")
        ck(twoMb.label.contains("EDC16U31") && twoMb.label.contains("EDC16U34"), "opis wymienia oba: " + twoMb.label)

        // zły rozmiar musi być nazwany, a nie przemilczany
        val odd = Edc16Detect.detect(ByteArray(512 * 1024))
        ck(odd.sizeProblem != null, "512 kB nie jest żadnym wariantem EDC16")
        ck(!Edc16Detect.looksLikeEdc16(ByteArray(512 * 1024)), "plik 512 kB nie jest brany za EDC16")

        // napis U1, a plik 2 MB: sprzeczność, nie wolno jej uśrednić
        val mismatch = ByteArray(2 shl 20)
        "EDC16U1".forEachIndexed { i, c -> mismatch[0x40 + i] = c.code.toByte() }
        val dm = Edc16Detect.detect(mismatch)
        same(dm.variant, null, "sprzeczność napisu z rozmiarem nie daje wariantu")
        ck(dm.sizeProblem!!.contains("EDC16U1"), "opis sprzeczności nazywa napis: " + dm.sizeProblem)
    }

    // ---- plik definicji
    run {
        val text = """
            # komentarz pomijany
            Dawka; 1000; 4; 2; u16be; 0.01; 0; mg; 0F00; 0F20

            Krzywa; 2000; 8; 1; u8
            Zly adres; GGGG; 4; 4
            Zly format; 3000; 4; 4; u24be
            Zle wymiary; 4000; 0; 4
            Za duza; FFFFF0; 16; 16; u16be
        """.trimIndent()
        val r = MapDefFile.parse(text, imageSize = 1 shl 20)
        same(r.maps.size, 2, "wczytane tylko poprawne linie")
        same(r.problems.size, 4, "każda błędna linia zgłoszona osobno")
        ck(r.problems.all { it.startsWith("Linia ") }, "każdy problem ma numer linii")
        ck(r.problems.any { it.contains("u24be") }, "nieznany format nazwany wprost")
        ck(r.problems.any { it.contains("nie mie") }, "mapa poza plikiem odrzucona")

        val m = r.maps[0]
        same(m.name, "Dawka", "nazwa")
        same(m.address, 0x1000, "adres szesnastkowo")
        same(m.columns, 4, "kolumny")
        same(m.rows, 2, "wiersze")
        same(m.cell, CellFormat.Edc16Word, "format komórki")
        same(m.factor, 0.01, "mnożnik")
        same(m.unit, "mg", "jednostka")
        same(m.xAxisAddress, 0x0F00, "adres osi X")
        same(m.yAxisAddress, 0x0F20, "adres osi Y")
        same(m.lengthBytes, 4 * 2 * 2, "długość w bajtach")
        same(r.maps[1].cell, CellFormat.Edc16Byte, "format u8 bez dalszych pól")
        same(r.maps[1].factor, 1.0, "brak mnożnika = 1")

        // zapis i ponowne wczytanie daje to samo
        val again = MapDefFile.parse(MapDefFile.write(r.maps), imageSize = 1 shl 20)
        same(again.problems.size, 0, "własny zapis wczytuje się bez błędów")
        same(again.maps.size, 2, "tyle samo map po obrocie")
        same(again.maps[0].address, 0x1000, "adres przetrwał zapis")
        same(again.maps[0].cell, CellFormat.Edc16Word, "format przetrwał zapis")
        same(again.maps[0].factor, 0.01, "mnożnik przetrwał zapis")
    }

    // ---- mapa z definicji czyta się przez edytor i zapisuje w tej samej kolejności bajtów
    run {
        val image = ByteArray(0x2000)
        val at = 0x100
        // 2 x 3 komórki big-endian: 0x0101, 0x0202, ...
        for (i in 0 until 6) {
            image[at + 2 * i] = (i + 1).toByte()
            image[at + 2 * i + 1] = (i + 1).toByte()
        }
        val def = MapDefinition("Test", at, columns = 3, rows = 2, cell = CellFormat.Edc16Word)
        val t = def.table(image)
        same(t.columns, 3, "kolumny z definicji")
        same(t.rows, 2, "wiersze z definicji")
        same(t.cellCount, 6, "liczba komórek")
        // wiersze są odwrócone w widoku, więc ostatni wiersz pliku jest pierwszy na ekranie
        same(t.rawAt(t.displayRow(0), 0), 0x0101, "pierwsza komórka pliku")
        same(t.rawAt(t.displayRow(1), 2), 0x0606, "ostatnia komórka pliku")

        t.setRawAt(t.displayRow(0), 0, 0xABCD, validate = false)
        ck(t.writeTo(image), "zapis do obrazu")
        same(image[at].toInt() and 0xFF, 0xAB, "zapisane big-endian: starszy bajt pierwszy")
        same(image[at + 1].toInt() and 0xFF, 0xCD, "zapisane big-endian: młodszy bajt drugi")
        same(CellFormat.Edc16Word.readRaw(image, at), 0xABCD, "odczyt po zapisie zgadza się")
        same(CellFormat.Edc16Word.readRaw(image, at + 2), 0x0202, "sąsiednia komórka nietknięta")

        // komórka jednobajtowa nie rozlewa się na sąsiada
        val b = ByteArray(0x20)
        b[8] = 0x11; b[9] = 0x22
        val bdef = MapDefinition("Bajty", 8, columns = 2, rows = 1, cell = CellFormat.Edc16Byte)
        val bt = bdef.table(b)
        same(bt.cellCount, 2, "dwie komórki jednobajtowe")
        same(bt.rawAt(0, 0), 0x11, "pierwszy bajt")
        same(bt.rawAt(0, 1), 0x22, "drugi bajt")
        bt.setRawAt(0, 0, 0xFF, validate = false)
        bt.writeTo(b)
        same(b[8].toInt() and 0xFF, 0xFF, "zapisany bajt")
        same(b[9].toInt() and 0xFF, 0x22, "sąsiedni bajt nietknięty")
        ck(!bt.setRawAt(0, 0, 0x1FF, validate = true, hexEntry = true), "wpis ponad zakres bajtu odrzucony")
    }

    // ---- wyszukiwarka: znajduje kształt mapy, którego nie dostała w definicji
    run {
        val image = ByteArray(0x1000)
        // oś X: 8 rosnących słów od 0x200, oś Y: 6 rosnących słów zaraz za nią, potem 48 komórek danych
        var p = 0x200
        for (i in 0 until 8) { CellFormat.Edc16Word.write(image, p, 100 * (i + 1)); p += 2 }
        val yAt = p
        for (i in 0 until 6) { CellFormat.Edc16Word.write(image, p, 10 * (i + 1)); p += 2 }
        val dataAt = p
        for (i in 0 until 48) { CellFormat.Edc16Word.write(image, p, 0x4000 + 8 * i); p += 2 }

        val found = Edc16MapFinder.find(image, CellFormat.Edc16Word)
        val hit = found.firstOrNull { it.address == dataAt }
        ck(hit != null, "tablica znaleziona pod adresem danych")
        same(hit!!.columns, 8, "kolumny = długość pierwszej osi")
        same(hit.rows, 6, "wiersze = długość drugiej osi")
        same(hit.xAxisAddress, 0x200, "adres osi X")
        same(hit.yAxisAddress, yAt, "adres osi Y")
        same(hit.cellCount, 48, "liczba komórek")
        ck(hit.why.contains("dwie"), "propozycja mówi, na jakiej podstawie powstała: " + hit.why)

        // te same osie, ale dane to płaska wartość albo szum — wyszukiwarka ma je odrzucić
        fun withData(fill: (Int) -> Int): List<MapCandidate> {
            val img = image.copyOf()
            var q = dataAt
            for (i in 0 until 48) { CellFormat.Edc16Word.write(img, q, fill(i)); q += 2 }
            return Edc16MapFinder.find(img, CellFormat.Edc16Word).filter { it.address == dataAt }
        }
        ck(withData { 0 }.isEmpty(), "płaskie zera nie są mapą")
        ck(withData { 0xFFFF }.isEmpty(), "wypełnienie 0xFFFF nie jest mapą")
        ck(withData { if (it % 2 == 0) 0x1000 else 0x9000 }.isEmpty(), "naprzemienne skoki nie są mapą")
        ck(hit.score > 0.9, "gładka mapa ma wysoką wiarygodność: " + hit.score)

        // dwie tablice nie dzielą tych samych bajtów danych: przyjęta wygrywa, nakładająca się odpada
        val overlaps = found.filter { it.address != dataAt && it.address < dataAt + 96 && it.address + it.cellCount * 2 > dataAt }
        ck(overlaps.isEmpty(), "propozycje nie nakładają się na dane przyjętej tablicy")

        // propozycja otwiera się w edytorze
        val d = hit.toDefinition()
        ck(d.fitsIn(image.size), "propozycja mieści się w pliku")
        val t = d.table(image)
        same(t.columns, 8, "edytor dostaje te same wymiary")
        same(t.cellCount, 48, "edytor dostaje te same komórki")
        ck(d.name.contains("%X".format(dataAt)), "robocza nazwa zawiera adres")

        // na pustym pliku nie ma czego znajdować
        same(Edc16MapFinder.find(ByteArray(0x1000), CellFormat.Edc16Word).size, 0, "zera to nie oś (nie rosną)")
        // ciąg krótszy niż próg nie jest osią
        val tiny = ByteArray(0x100)
        for (i in 0 until 3) CellFormat.Edc16Word.write(tiny, 0x10 + 2 * i, i + 1)
        same(Edc16MapFinder.find(tiny, CellFormat.Edc16Word, minAxis = 6).size, 0, "trzy wartości to za mało na oś")
        // limit jest przestrzegany
        val ramp = ByteArray(0x4000)
        for (i in 0 until 0x2000) CellFormat.Edc16Word.write(ramp, 2 * i, i and 0xFFFF)
        ck(Edc16MapFinder.find(ramp, CellFormat.Edc16Word, limit = 5).size <= 5, "limit propozycji przestrzegany")
    }

    println("Edc16SelfTest OK ($checks sprawdzeń)")
}
