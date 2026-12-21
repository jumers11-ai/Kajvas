package vagsuite.session

import vagsuite.map.CellFormat
import vagsuite.map.MapDefinition

private var checks = 0
private fun ck(c: Boolean, what: String) { checks++; if (!c) throw IllegalStateException("FAILED: $what") }
private fun <T> same(a: T, e: T, what: String) { checks++; if (a != e) throw IllegalStateException("FAILED: $what — oczekiwano <$e>, jest <$a>") }
private fun fails(what: String, block: () -> Unit) {
    checks++
    try { block() } catch (e: IllegalArgumentException) { return }
    throw IllegalStateException("FAILED: $what — nie rzuciło wyjątku")
}

fun main() {
    val img = ByteArray(0x4000) { (it * 7).toByte() }
    val s = FileSession("test.bin", img)
    val boost = MapDefinition("Boost", 0x1000, 4, 4, CellFormat.Edc16Word)       // 32 B
    val fuel = MapDefinition("Fuel", 0x2000, 4, 2, CellFormat.Edc16Word)         // 16 B
    val overlap = MapDefinition("Boost axis", 0x1010, 4, 1, CellFormat.Edc16Word)  // wewnątrz Boost
    same(s.addMapDefinitions(listOf(boost, fuel, overlap)), 3, "trzy definicje dołożone")

    val v = MapVariants(s)
    same(v.currentRegions().size, 2, "nakładające się obszary scalone do dwóch")
    same(v.capture("Seryjny"), 48, "zapamiętano 32 + 16 bajtów")
    ck(v.has("Seryjny") && v.names == listOf("Seryjny"), "wariant jest na liście")
    same(v.diff("Seryjny", null).size, 0, "tuż po zapisie wariant i plik są takie same")

    // zmiana map -> drugi wariant
    ck(s.mutate("strojenie") { it[0x1000] = 0x55; it[0x1001] = 0x66; it[0x2005] = 0x11 }, "plik zmieniony")
    same(v.capture("Eco"), 48, "drugi wariant")
    val d = v.diff("Seryjny", "Eco")
    same(d.map { it.name }.toSet(), setOf("Boost", "Fuel"), "różnią się dwie mapy")
    same(d.first { it.name == "Boost" }.changedBytes, 2, "Boost: dwa bajty")
    same(d.first { it.name == "Fuel" }.changedBytes, 1, "Fuel: jeden bajt")
    same(v.diff("Eco", null).size, 0, "bieżący plik == Eco")
    same(v.diff("Seryjny", null).size, 2, "bieżący plik != Seryjny")

    // przełączenie jest jednym krokiem cofania i dotyka tylko map
    s.mutate("poza mapami") { it[0x3000] = 0x7F }
    same(v.apply("Seryjny"), 3, "powrót do seryjnego zmienia trzy bajty")
    same(s.image[0x1000], img[0x1000], "mapa wróciła")
    same(s.image[0x3000], 0x7F.toByte(), "bajty poza mapami nietknięte")
    ck(s.undo() && s.image[0x1000] == 0x55.toByte(), "jedno cofnięcie wraca do stanu sprzed przełączenia")
    same(v.apply("Brak"), 0, "nieznany wariant nic nie robi")
    same(v.apply("Eco"), 0, "zastosowanie wariantu, w którym plik już jest, niczego nie zmienia")

    // zapis i odczyt
    val text = v.toText()
    val s2 = FileSession("test.bin", img)
    s2.addMapDefinitions(listOf(boost, fuel))
    val v2 = MapVariants(s2)
    same(v2.loadText(text), 2, "wczytano dwa warianty")
    ck(v2["Eco"]!!.slice(0x1000, 2)!!.contentEquals(byteArrayOf(0x55, 0x66)), "treść wariantu przeżyła zapis")
    same(v2.apply("Eco"), 3, "wczytany wariant daje się zastosować")

    // warianty obcego pliku odrzucone w całości
    val other = FileSession("inny.bin", ByteArray(0x4000) { it.toByte() })
    other.addMapDefinitions(listOf(boost))
    val vo = MapVariants(other)
    fails("inny plik") { vo.loadText(text) }
    same(vo.names.size, 0, "po odrzuceniu nic nie zostało wczytane")
    fails("uszkodzone dane") { MapVariants(s2).loadText(text.replace("region=1000;", "region=zzz;")) }
    fails("obszar poza plikiem") { MapVariants(s2).loadText(text.replace("region=2000;", "region=FFFFFF;")) }
    fails("pusta nazwa") { v.capture("  ") }

    // plik bez żadnych map: nic nie zapisujemy
    same(MapVariants(FileSession("pusty.bin", ByteArray(0x1000))).capture("x"), 0, "bez map nie ma czego zapamiętać")

    println("MapVariantsSelfTest OK ($checks sprawdzeń)")
}
