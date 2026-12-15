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

    println("MeasuringBlocksSelfTest OK ($checks checks, ${cat.size} blocks, ${catFast.count { it.fast }} fast)")
}
