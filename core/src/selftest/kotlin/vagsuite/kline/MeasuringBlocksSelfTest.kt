package vagsuite.kline

private var checks = 0

private fun check(cond: Boolean, what: String) {
    checks++
    if (!cond) throw IllegalStateException("FAILED: $what")
}

private fun <T> eq(actual: T, expected: T, what: String) {
    checks++
    if (actual != expected) throw IllegalStateException("FAILED: $what — expected <$expected> but was <$actual>")
}

fun main() {
    // The catalogue must come from the real label file that ships in the app, not from a fixture.
    val labels = LiveReader.LoadLabels()
    check(labels != null && labels.isNotEmpty(), "live_labels.txt loads from the classpath")

    val cat = MeasuringBlocks.catalogue(labels)
    check(cat.isNotEmpty(), "the catalogue is not empty")
    check(cat.map { it.group } == cat.map { it.group }.sorted(), "groups are in ascending order")
    check(cat.none { it.fast }, "no fast group without a FastGroup")

    // group 1 is the one every EDC15 answers; its four channels are the ones the label file names
    val g1 = cat.first { it.group == 1 }
    eq(g1.channelCount, 4, "group 1 has four channels")
    eq(g1.channels[0], "Engine speed", "group 1 channel 1")
    check(g1.title.startsWith("001 — Engine speed"), "the title reads as a block name")

    // the groups no label file names must still be offered, because the ECU answers them
    for (g in listOf(14, 17, 19, 20, 21, 22, 23)) {
        val b = cat.firstOrNull { it.group == g }
        check(b != null, "group $g is offered even though it is unnamed")
        eq(b!!.channelCount, 0, "group $g has no known channel names")
        eq(b.title, String.format("%03d", g), "group $g title is the bare number")
    }

    // a channel with no label falls back to "ggg.n"
    eq(MeasuringBlocks.channelName(cat.first { it.group == 14 }, 3), "014.3", "unnamed channel name")
    eq(MeasuringBlocks.channelName(g1, 2), "Injected quantity", "named channel name")

    // the fast group is listed from the patch's variable list, and only once
    val fast = FastGroup.Load()
    val catFast = MeasuringBlocks.catalogue(labels, fast)
    eq(catFast.count { it.fast }, fast.Numbers.size, "every fast group is listed")
    for (g in fast.Numbers) eq(catFast.count { it.group == g }, 1, "fast group $g appears once")
    check(catFast.last().fast, "the fast group comes last")
    val fastBlock = catFast.first { it.fast }
    eq(fastBlock.channelCount, fast.VarsOf(fastBlock.group).size, "the fast block lists its variables")

    // manual groups are merged without duplicating a known one
    val withManual = MeasuringBlocks.withManual(cat, listOf(1, 31, 31, 0, 300, 99))
    eq(withManual.count { it.group == 1 }, 1, "a manual group that is already known is not duplicated")
    check(withManual.any { it.group == 31 }, "an unknown manual group is added")
    check(withManual.any { it.group == 99 }, "a second unknown manual group is added")
    check(withManual.none { it.group == 0 || it.group == 300 }, "out-of-range manual groups are dropped")
    eq(MeasuringBlocks.withManual(cat, emptyList()), cat, "no extras returns the catalogue unchanged")

    // an app with no label file at all still gets the readable groups
    val bare = MeasuringBlocks.catalogue(null)
    eq(bare.size, 7, "without labels only the readable-but-unnamed groups are offered")

    // --- dobór bloków do osi mapy: to, czym działa przycisk „Śledź teraz"
    // Mapa obroty x dawka: oba kanały niesie grupa 001, więc ma wystarczyć jedna grupa.
    val both = MeasuringBlocks.blocksForAxes(cat, "Engine speed", "/min", "Injected quantity", "mg/str")
    eq(both.size, 1, "obroty x dawka mieszczą się w jednej grupie, dostałem $both")
    eq(both[0], 1, "to jest grupa 001")

    // Oś, której nic nie niesie, nie dokłada grupy; gdy nie pasuje żadna — lista jest pusta, a nie losowa.
    val none = MeasuringBlocks.blocksForAxes(cat, "Zupelnie nieznana os", "xyz", "Druga nieznana", "qqq")
    check(none.isEmpty(), "dla nieznanych osi nie zgadujemy grupy, dostałem $none")

    val onlyX = MeasuringBlocks.blocksForAxes(cat, "Engine speed", "/min", "Nieznana os", "qqq")
    eq(onlyX.size, 1, "gdy pasuje tylko jedna oś, wraca jedna grupa, dostałem $onlyX")

    // Dwie osie z różnych grup dają najwyżej dwie grupy i nigdy duplikatu.
    val two = MeasuringBlocks.blocksForAxes(cat, "Engine speed", "/min", "Coolant temp", "°C")
    check(two.size in 1..2, "najwyżej dwie grupy, dostałem $two")
    eq(two.distinct().size, two.size, "bez duplikatów")

    // channelMatching wskazuje konkretny kanał, nie tylko grupę.
    eq(
        MeasuringBlocks.channelMatching(cat.first { it.group == 1 }, "Engine speed", "/min"),
        "Engine speed",
        "kanał dopasowany do osi obrotów",
    )
    check(
        MeasuringBlocks.channelMatching(cat.first { it.group == 14 }, "Engine speed", "/min") == null,
        "grupa bez nazw kanałów nie dopasowuje niczego",
    )

    // Katalog dla sterownika, dla którego nie ma pliku etykiet: same numery grup, żadnych zmyślonych nazw.
    val generic = MeasuringBlocks.generic()
    eq(generic.size, 16, "domyślnie szesnaście grup")
    eq(generic.first().group, 1, "pierwsza grupa to 001")
    eq(generic.last().group, 16, "ostatnia to 016")
    check(generic.all { it.channels.isEmpty() }, "żadna grupa nie dostaje nazw kanałów z pliku silnika")
    check(generic.none { it.fast }, "grupa szybka nie trafia do obcego sterownika")
    eq(MeasuringBlocks.generic(4).size, 4, "liczba grup jest konfigurowalna")
    eq(MeasuringBlocks.generic(0).size, 1, "zero jest sprowadzane do jednej grupy, nie do pustej listy")
    eq(MeasuringBlocks.channelName(generic.first(), 2), "001.2", "kanał bez nazwy to numer grupy i pozycji")

    println("MeasuringBlocksSelfTest OK ($checks checks, ${cat.size} blocks, ${catFast.count { it.fast }} fast)")
}
