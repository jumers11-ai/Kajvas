package vagsuite.map

import vagsuite.model.SymbolHelper
import vagsuite.util.u8
import java.math.BigDecimal

/** A category of the symbol list with its sub categories (the two grouping levels of the grid). */
class SymbolGroup(
    val category: String,
    val subgroups: List<SymbolSubGroup>
) {
    /** Number of symbols in the category (the grid's group summary "(n)"). */
    val count: Int get() = subgroups.sumOf { it.symbols.size }
    /** ExpandSymbolGroups: all groups open except "Unknown maps". */
    val expandedByDefault: Boolean get() = category != "Unknown maps"
}

class SymbolSubGroup(val subcategory: String, val symbols: List<SymbolHelper>)

/** The "hidden maps" naming rule (HiddenMaps.cs) without the registry: names are matched without the "[...]" suffix. */
object HiddenMapNames {
    private val suffix = Regex("\\s*\\[[^\\]]*\\]\\s*$")

    /** "Injector duration 03 [codeblock 2, manual]" -> "Injector duration 03". */
    fun baseName(varname: String?): String = if (varname == null) "" else suffix.replace(varname, "").trim()

    /** HiddenMaps.IsHidden for a list of hidden base names. */
    fun predicate(hiddenNames: Collection<String>): (SymbolHelper) -> Boolean = { sh ->
        hiddenNames.isNotEmpty() && hiddenNames.contains(baseName(sh.Varname))
    }
}

/** What frmSearchMaps asks (checkboxes and values of the search dialog). */
class MapSearchOptions(
    val includeSymbolNames: Boolean = true,
    val includeSymbolDescription: Boolean = false,
    val searchForNumericValues: Boolean = false,
    val numericValue: Double = 0.0,
    val searchForStringValues: Boolean = false,
    val stringValue: String = ""
)

/** Helpers of the symbol browser: grouping, sorting, filtering and searching of [SymbolHelper] lists. */
object SymbolList {

    /**
     * The grid's CustomRowFilter: hidden maps ([isHidden], see [HiddenMapNames]) are left out unless they are in
     * [revealed] (opened by a Tuning button in this session).
     */
    fun visible(symbols: List<SymbolHelper>, isHidden: (SymbolHelper) -> Boolean = { false },
                revealed: Collection<SymbolHelper> = emptyList()): List<SymbolHelper> =
        symbols.filter { !isHidden(it) || revealed.any { r -> r === it } }

    /** Symbols of one code block (null = all). */
    fun filterByCodeBlock(symbols: List<SymbolHelper>, codeBlock: Int?): List<SymbolHelper> =
        if (codeBlock == null) symbols.toList() else symbols.filter { it.CodeBlock == codeBlock }

    /** Distinct code block numbers present in the list, ascending. */
    fun codeBlocksIn(symbols: List<SymbolHelper>): List<Int> = symbols.map { it.CodeBlock }.distinct().sorted()

    /** Sorted by flash address (column "Address"), then by name for equal addresses. */
    fun sortByAddress(symbols: List<SymbolHelper>, ascending: Boolean = true): List<SymbolHelper> {
        val cmp = compareBy<SymbolHelper>({ it.Flash_start_address }, { it.Varname.lowercase() })
        return if (ascending) symbols.sortedWith(cmp) else symbols.sortedWith(cmp.reversed())
    }

    /** Sorted by name (ordinal, case-insensitive). */
    fun sortByName(symbols: List<SymbolHelper>): List<SymbolHelper> =
        symbols.sortedWith { a, b -> TuningShortcuts.ordinalIgnoreCaseCompare(a.Varname, b.Varname) }

    /**
     * The grid's default order and grouping: grouped by Category, then Subcategory, sorted ascending by
     * Category, Subcategory and Varname. (The grid sorts strings culture-aware; ordinal ignoring case is used here.)
     */
    fun group(symbols: List<SymbolHelper>, isHidden: (SymbolHelper) -> Boolean = { false },
              revealed: Collection<SymbolHelper> = emptyList()): List<SymbolGroup> {
        val list = visible(symbols, isHidden, revealed)
        val byCat = LinkedHashMap<String, MutableList<SymbolHelper>>()
        val cats = list.map { it.Category }.distinct().sortedWith { a, b -> TuningShortcuts.ordinalIgnoreCaseCompare(a, b) }
        for (c in cats) byCat[c] = ArrayList()
        for (s in list) byCat[s.Category]!!.add(s)
        val out = ArrayList<SymbolGroup>()
        for ((cat, members) in byCat) {
            val subs = members.map { it.Subcategory }.distinct().sortedWith { a, b -> TuningShortcuts.ordinalIgnoreCaseCompare(a, b) }
            val subgroups = subs.map { sub ->
                SymbolSubGroup(sub, members.filter { it.Subcategory == sub }
                    .sortedWith { a, b -> TuningShortcuts.ordinalIgnoreCaseCompare(a.Varname, b.Varname) })
            }
            out.add(SymbolGroup(cat, subgroups))
        }
        return out
    }

    /** frmMain GetSymbolAddress / GetSymbolLength...: first symbol whose Varname or Userdescription equals [name]. */
    fun findByName(symbols: List<SymbolHelper>, name: String): SymbolHelper? = MapTable.findByName(symbols, name)

    /**
     * Find-as-you-type for the list: the query is split on white space and every word must occur
     * (case-insensitive) in the name, user description, description, category, subcategory, axis descriptions,
     * the code block number or the address in hex. Approximates the grid's find panel; an empty query returns
     * everything.
     */
    fun findByText(symbols: List<SymbolHelper>, query: String): List<SymbolHelper> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return symbols.toList()
        return symbols.filter { sh ->
            val hay = listOf(
                sh.Varname, sh.Userdescription, sh.Description, sh.Category, sh.Subcategory,
                sh.X_axis_descr, sh.Y_axis_descr, sh.Z_axis_descr, sh.CodeBlock.toString(),
                java.lang.Long.toHexString(sh.Flash_start_address)
            )
            words.all { w -> hay.any { it.contains(w, ignoreCase = true) } }
        }
    }

    /**
     * frmMain.btnSearchMaps_ItemClick (the "Search maps" tool): returns the symbols with a hit, in list order.
     *  - names / descriptions: the numeric value's text and/or the string must occur in `Varname` /
     *    `Description` (ordinal, case-sensitive; the numeric text is the plain decimal text of the value);
     *  - data (only for symbols whose address is inside [image]): with the numeric search on, the 16-bit values
     *    of the symbol are compared with the number as floats. The original loop `for (i = 0; i < len/2; i += 2)`
     *    (i is a byte offset) only inspects the FIRST HALF of the symbol data; this is kept ([faithfulDataScan]
     *    true). With false every word is inspected.
     *  - the string search in the data only applies when the string is longer than the data (an inverted test in
     *    the original), i.e. it never finds anything; kept.
     */
    fun searchMaps(symbols: List<SymbolHelper>, image: ByteArray?, options: MapSearchOptions,
                   faithfulDataScan: Boolean = true): List<SymbolHelper> {
        val out = ArrayList<SymbolHelper>()
        val numericText = numericText(options.numericValue)
        for (sh in symbols) {
            var hit = false
            if (options.includeSymbolNames) {
                if (options.searchForNumericValues && sh.Varname.contains(numericText)) hit = true
                if (options.searchForStringValues && options.stringValue != "" && sh.Varname.contains(options.stringValue)) hit = true
            }
            if (options.includeSymbolDescription) {
                if (options.searchForNumericValues && sh.Description.contains(numericText)) hit = true
                if (options.searchForStringValues && options.stringValue != "" && sh.Description.contains(options.stringValue)) hit = true
            }
            if (image != null && sh.Flash_start_address < image.size) {
                val addr = sh.Flash_start_address.toInt()
                if (sh.Length >= 0 && addr + sh.Length <= image.size) {
                    if (options.searchForNumericValues) {
                        val target = options.numericValue.toFloat()
                        val len = sh.Length
                        var i = 0
                        val limit = if (faithfulDataScan) len / 2 else len
                        while (i + 1 < len && i < limit) {
                            // the original runs on byte-swapped data: data[i]*256 + data[i+1] is the LE word of the file
                            val value = (image.u8(addr + i) or (image.u8(addr + i + 1) shl 8)).toFloat()
                            if (value == target) hit = true
                            i += 2
                        }
                    }
                    if (options.searchForStringValues) {
                        if (options.stringValue.length > sh.Length) {
                            val sb = StringBuilder(sh.Length)
                            for (k in 0 until sh.Length) { val c = image.u8(addr + k); sb.append(if (c < 128) c.toChar() else '?') }
                            if (sb.contains(options.stringValue)) hit = true
                        }
                    }
                }
            }
            if (hit) out.add(sh)
        }
        return out
    }

    /** C# `decimal.ToString()` of a whole number is "120"; fractions keep their digits without trailing zeros. */
    private fun numericText(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return v.toString()
        return BigDecimal(v.toString()).stripTrailingZeros().toPlainString()
    }
}
