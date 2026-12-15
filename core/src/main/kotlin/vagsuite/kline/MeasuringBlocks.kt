package vagsuite.kline

/**
 * One measuring block (VCDS: "measuring block group") that can be read from the engine controller.
 *
 * @param group the group number sent to the ECU (1..255).
 * @param channels the names of its values, in order, as far as the label file knows them; empty when the
 *   label file has no entry for the group, in which case the channels still read but are named "ggg.n".
 * @param fast true for the fast group of a patched ECU (a raw RAM block, decoded with the patch's variable list).
 */
data class MeasuringBlock(
    val group: Int,
    val channels: List<String>,
    val fast: Boolean = false,
) {
    /** "001 — Engine speed, Injected quantity, …", or "014" when nothing is known about the group. */
    val title: String
        get() = String.format(java.util.Locale.ROOT, "%03d", group) +
            if (channels.isEmpty()) "" else " — " + channels.joinToString(", ")

    /** How many values the group is known to return, 0 when unknown. */
    val channelCount: Int get() = channels.size
}

/**
 * The catalogue of measuring blocks the app offers, built from the channel names in live_labels.txt (a VCDS
 * label file for the 038 906 019 family) plus the fast group of a patched ECU.
 *
 * The catalogue is a convenience, not a limit: an EDC15 answers a group it knows whether or not a name for it
 * exists here, so [withManual] lets a caller add a group number by hand.
 */
object MeasuringBlocks {

    /** Groups an EDC15P answers but for which no label file carries names (VCDS shows them unnamed too). */
    private val UnnamedButReadable = listOf(14, 17, 19, 20, 21, 22, 23)

    /**
     * Builds the catalogue from a labels map as [LiveReader.LoadLabels] returns it ("001.1" -> "Engine speed").
     * Groups appear in ascending order; the fast group comes last.
     *
     * @param labels the channel names, or null when the label file is missing (then only the readable-but-unnamed
     *   groups and the fast group are offered).
     * @param fast the fast group of a patched ECU, or null when there is none.
     */
    fun catalogue(labels: Map<String, String>?, fast: FastGroup? = null): List<MeasuringBlock> {
        val byGroup = sortedMapOf<Int, MutableMap<Int, String>>()
        if (labels != null) {
            for ((key, name) in labels) {
                val dot = key.indexOf('.')
                if (dot <= 0) continue
                val g = key.substring(0, dot).trim().toIntOrNull() ?: continue
                val n = key.substring(dot + 1).trim().toIntOrNull() ?: continue
                if (g !in 1..255 || n !in 1..32) continue
                byGroup.getOrPut(g) { sortedMapOf() }[n] = name
            }
        }
        for (g in UnnamedButReadable) byGroup.getOrPut(g) { sortedMapOf() }

        val out = ArrayList<MeasuringBlock>(byGroup.size + 1)
        for ((g, channels) in byGroup) {
            // The fast group is listed separately below, with what the patch's variable list actually decodes.
            if (fast != null && fast.Has(g)) continue
            out.add(MeasuringBlock(g, channels.entries.sortedBy { it.key }.map { it.value }))
        }
        if (fast != null) {
            for (g in fast.Numbers.sorted()) {
                out.add(MeasuringBlock(g, fast.VarsOf(g).map { it.Name }, fast = true))
            }
        }
        return out
    }

    /**
     * The catalogue plus [extra] group numbers the user typed in, kept in ascending order and without
     * duplicating a group the catalogue already has.
     */
    fun withManual(catalogue: List<MeasuringBlock>, extra: Collection<Int>): List<MeasuringBlock> {
        val known = catalogue.map { it.group }.toHashSet()
        val added = extra.filter { it in 1..255 && it !in known }.distinct().sorted()
        if (added.isEmpty()) return catalogue
        return (catalogue + added.map { MeasuringBlock(it, emptyList()) }).sortedWith(
            compareBy({ it.fast }, { it.group }),
        )
    }

    /**
     * The name of one channel, for a parameter list: the label when there is one, else "ggg.n".
     * [index] counts from 1, as the label file does.
     */
    fun channelName(block: MeasuringBlock, index: Int): String =
        block.channels.getOrNull(index - 1)
            ?: String.format(java.util.Locale.ROOT, "%03d.%d", block.group, index)
}
