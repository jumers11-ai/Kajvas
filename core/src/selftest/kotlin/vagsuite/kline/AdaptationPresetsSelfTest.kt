package vagsuite.kline

fun main() {
    var n = 0
    fun ck(c: Boolean, w: String) { n++; if (!c) throw IllegalStateException("FAILED: $w") }
    val r = AdaptationPresets.parse("""
        # komentarz
        preset=Komfort A; 46; 12; 3; opis; z średnikiem
        preset=Tempomat; 01; 5; 1
        preset=; 46; 1; 1
        preset=Zły; ZZ; 1; 1
        preset=Poza; 46; 300; 1
        preset=Poza2; 46; 1; 70000
        cos innego
    """.trimIndent())
    ck(r.presets.size == 2, "dwa poprawne")
    ck(r.presets[0].address == 0x46 && r.presets[0].channel == 12 && r.presets[0].value == 3, "pola")
    ck(r.presets[0].note == "opis;z średnikiem", "opis")
    ck(r.problems.size == 5, "pięć błędów: ${r.problems.size}")
    ck(AdaptationPresets.parse("").presets.isEmpty(), "pusty")
    println("AdaptationPresetsSelfTest OK ($n checks)")
}
