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
     * The catalogue for a controller this app has no label file for: groups 1..[count], named by nothing.
     *
     * Only the engine has names here, because the shipped label file is an engine one and a group number means
     * something different in every controller — group 001 of the instruments is not engine speed. The values and
     * their units still come out right: the scaling comes from the formula byte the controller sends with each
     * value, which is part of the protocol and not of any label file. A group the controller does not know is
     * refused and reported, so the list can be probed without risk.
     */
    fun generic(count: Int = 16): List<MeasuringBlock> =
        (1..count.coerceIn(1, 255)).map { MeasuringBlock(it, emptyList()) }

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
    /**
     * Which measuring blocks carry the channels a map's axes need, so a live trace can be started for one map
     * without the user working out the group numbers.
     *
     * A block that covers BOTH axes wins, because reading one group refreshes faster than two; otherwise one
     * block per axis is returned, X first. An axis nothing matches contributes nothing, and when neither axis
     * matches the list is empty — the caller must then say so rather than reading an arbitrary group.
     *
     * Matching is the same as for the trace from a log ([vagsuite.map.LogTrace.autoChannel]), on the channel
     * names from the label file; the label file carries no units, so only the names take part.
     */
    fun blocksForAxes(
        catalogue: List<MeasuringBlock>,
        xAxisName: String?,
        xAxisUnits: String?,
        yAxisName: String?,
        yAxisUnits: String?,
    ): List<Int> {
        val forX = bestBlock(catalogue, xAxisName, xAxisUnits)
        val forY = bestBlock(catalogue, yAxisName, yAxisUnits)

        // One group that answers both axes at once: look for a block whose channels match each of them.
        for (b in catalogue) {
            if (b.channels.isEmpty()) continue
            val x = channelMatching(b, xAxisName, xAxisUnits)
            val y = channelMatching(b, yAxisName, yAxisUnits)
            if (x != null && y != null && x != y) return listOf(b.group)
        }

        val out = ArrayList<Int>(2)
        if (forX != null) out.add(forX)
        if (forY != null && forY != forX) out.add(forY)
        return out
    }

    /** The block whose channels best match one axis, or null when nothing matches. */
    private fun bestBlock(catalogue: List<MeasuringBlock>, axisName: String?, axisUnits: String?): Int? {
        for (b in catalogue) {
            if (b.channels.isEmpty()) continue
            if (channelMatching(b, axisName, axisUnits) != null) return b.group
        }
        return null
    }

    /** The name of the channel of [block] that matches the axis, or null. */
    fun channelMatching(block: MeasuringBlock, axisName: String?, axisUnits: String?): String? {
        if (block.channels.isEmpty()) return null
        val channels = block.channels.map { NamedChannel(it) }
        return vagsuite.map.LogTrace.autoChannel(channels, axisName, axisUnits)?.name
    }

    /** A channel known only by its name — the label file carries no units. */
    private class NamedChannel(override val name: String) : vagsuite.map.TraceChannel {
        override val unit: String get() = ""
        override val time: DoubleArray get() = EmptyTimes
        override fun valueAt(t: Double): Double = Double.NaN
        override fun indexAtOrBefore(t: Double): Int = -1
    }

    private val EmptyTimes = DoubleArray(0)

}
