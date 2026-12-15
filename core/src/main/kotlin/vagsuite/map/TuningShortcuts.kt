package vagsuite.map

import vagsuite.model.CodeBlock
import vagsuite.model.GearboxType
import vagsuite.model.SymbolHelper

/**
 * One button of the "Tuning" ribbon page: opens the map [symbolName] of the active tuning code block.
 * (frmMain.Extras.cs AddMapButton: caption = [label], hint = map name; frmMain.cs StartTableViewer(name, codeblock).)
 *
 * @property group the ribbon group the button sits in
 * @property label the caption on the button
 * @property symbolName the name handed to StartTableViewer(name, codeblock) (prefix of the symbol's Varname)
 */
data class TuningShortcut(val group: String, val label: String, val symbolName: String) {
    /**
     * The symbol this shortcut opens in [codeBlock] (see [TuningShortcuts.resolve]); null when the file has
     * no such map. [isHidden] is only consulted to tell which hidden maps would be revealed
     * ([TuningShortcuts.resolveWithReveal]); it never changes the result.
     */
    fun resolve(symbols: List<SymbolHelper>, codeBlock: Int, isHidden: (SymbolHelper) -> Boolean = { false }): SymbolHelper? =
        TuningShortcuts.resolve(symbols, symbolName, codeBlock, isHidden)
}

/** What StartTableViewer(name, codeblock) does: the symbol to open and the hidden maps it un-hides first. */
class ShortcutResolution(val symbol: SymbolHelper?, val reveal: List<SymbolHelper>)

/** The shortcut groups of the Tuning ribbon page and the symbol lookup behind them. */
object TuningShortcuts {
    const val GroupInjection = "Injection quantity"
    const val GroupTurbo = "Turbo"
    const val GroupBip = "BIP"
    const val GroupSwitches = "Switches"

    /**
     * The buttons that exist whatever the file: Injection quantity (designer buttons, then SVRL from
     * frmMain.Extras.cs), Turbo (designer buttons, then the PID maps) and BIP, in ribbon order.
     */
    val fixed: List<TuningShortcut> = listOf(
        TuningShortcut(GroupInjection, "Driver wish", "Driver wish"),
        TuningShortcut(GroupInjection, "Torque limiter", "Torque limiter"),
        TuningShortcut(GroupInjection, "Smoke limiter", "Smoke limiter"),
        TuningShortcut(GroupInjection, "IQ by MAP limiter", "IQ by MAP"),
        TuningShortcut(GroupInjection, "IQ by MAF limiter", "IQ by MAF"),
        TuningShortcut(GroupInjection, "SOI limiter", "SOI limiter"),
        TuningShortcut(GroupInjection, "Start of injection", "Start of injection"),
        TuningShortcut(GroupInjection, "Injection duration", "Injector duration"),
        TuningShortcut(GroupInjection, "Start IQ", "Start IQ"),
        TuningShortcut(GroupInjection, "SVRL", "SVRL"),

        TuningShortcut(GroupTurbo, "Target boost", "Boost target map"),
        TuningShortcut(GroupTurbo, "Boost pressure limiter (atm)", "Boost limit map"),
        TuningShortcut(GroupTurbo, "Boost pressure guard (SVBL)", "SVBL Boost limiter"),
        TuningShortcut(GroupTurbo, "N75 duty cycle", "N75 duty cycle"),
        TuningShortcut(GroupTurbo, "EGR", "EGR"),
        TuningShortcut(GroupTurbo, "PID P amplification", "PID map - P amplification"),
        TuningShortcut(GroupTurbo, "PID I amplification", "PID map - I amplification"),
        TuningShortcut(GroupTurbo, "PID D amplification", "PID map - D amplification"),
        TuningShortcut(GroupTurbo, "PID DT1 memory factor", "PID map - DT1 memory factor"),

        TuningShortcut(GroupBip, "BIP SOI correction", "BIP SOI Correction Map"),
        TuningShortcut(GroupBip, "BIP basic line", "BIP Basic characteristic line"),
        TuningShortcut(GroupBip, "BIP temperature correction", "BIP temperature correction")
    )

    /** The fixed shortcuts and the Switches group of [symbols] for [tuningCodeBlock], in ribbon order. */
    fun all(symbols: List<SymbolHelper>, tuningCodeBlock: Int): List<TuningShortcut> = fixed + switchMaps(symbols, tuningCodeBlock)

    /** Group names in ribbon order (the Switches group only when it has buttons). */
    fun groupNames(symbols: List<SymbolHelper>, tuningCodeBlock: Int): List<String> =
        all(symbols, tuningCodeBlock).map { it.group }.distinct()

    /** The shortcuts of one group. */
    fun inGroup(group: String, symbols: List<SymbolHelper>, tuningCodeBlock: Int): List<TuningShortcut> =
        all(symbols, tuningCodeBlock).filter { it.group == group }

    // ---------- switches ----------

    private val codeBlockSuffix = Regex("\\s*\\[?\\s*codeblock [^\\]]*\\]?\\s*$")

    /**
     * The map name alone: "MAP/MAF switch (cowBEG_BOO/cowBEG_P_L) [codeblock 2, manual]" gives "MAP/MAF switch"
     * (the codeblock suffix and everything from the first parenthesis are dropped).
     */
    fun switchCaption(varname: String): String {
        var name = codeBlockSuffix.replace(varname, "")
        val paren = name.indexOf('(')
        if (paren > 0) name = name.substring(0, paren)
        return name.trim()
    }

    /**
     * UpdateSwitchButtons: one button per map of the "Switches" subcategory in the tuning code block, sorted by
     * Varname (ordinal, case-insensitive); the button opens the map by its full Varname.
     */
    fun switchMaps(symbols: List<SymbolHelper>, tuningCodeBlock: Int): List<TuningShortcut> {
        val switches = ArrayList<SymbolHelper>()
        for (sh in symbols) if (sh.Subcategory == "Switches" && sh.CodeBlock == tuningCodeBlock) switches.add(sh)
        switches.sortWith { a, b -> ordinalIgnoreCaseCompare(a.Varname, b.Varname) }
        return switches.map { TuningShortcut(GroupSwitches, switchCaption(it.Varname), it.Varname) }
    }

    /** `string.Compare(a, b, StringComparison.OrdinalIgnoreCase)`: per-char upper-case comparison. */
    fun ordinalIgnoreCaseCompare(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        for (i in 0 until n) {
            val ca = Character.toUpperCase(a[i])
            val cb = Character.toUpperCase(b[i])
            if (ca != cb) return ca.compareTo(cb)
        }
        return a.length - b.length
    }

    // ---------- lookup ----------

    /**
     * frmMain.ExactMap: the first symbol of [codeblock] whose name, without its " [codeblock ...]" suffix (the text
     * from the first " [" on), trimmed, equals [name] ignoring case; null when none (the caller then takes the
     * first name starting with it).
     */
    fun exactMap(symbols: List<SymbolHelper>, name: String, codeblock: Int): SymbolHelper? {
        for (sh in symbols) {
            if (sh.CodeBlock != codeblock) continue
            var v = sh.Varname
            val i = v.indexOf(" [")
            if (i > 0) v = v.substring(0, i)
            if (v.trim().equals(name, ignoreCase = true)) return sh
        }
        return null
    }

    /** Tools.GetSymbolAddressLike: Flash_start_address of the first symbol whose Varname or Userdescription starts with [name] (0 when none). */
    fun symbolAddressLike(symbols: List<SymbolHelper>, name: String): Long {
        for (sh in symbols) if (sh.Varname.startsWith(name) || sh.Userdescription.startsWith(name)) return sh.Flash_start_address
        return 0
    }

    /**
     * frmMain.StartTableViewer(symbolname, codeblock): which symbol opens.
     *  1. If the first symbol whose Varname/Userdescription starts with [name] has an address > 0:
     *     the map named exactly [name] (ExactMap) wins; without one the first symbol of the code block whose
     *     Varname starts with [name]; failing that the first of the code block whose Userdescription starts with it.
     *  2. Otherwise only the Userdescription prefix match within the code block is tried.
     * Prefix tests are ordinal and case-sensitive (like StartsWith on plain ASCII names).
     */
    fun resolve(symbols: List<SymbolHelper>, name: String, codeBlock: Int, isHidden: (SymbolHelper) -> Boolean = { false }): SymbolHelper? =
        resolveWithReveal(symbols, name, codeBlock, isHidden).symbol

    /**
     * Like [resolve] but also returns the maps StartTableViewer reveals first: the hidden ([isHidden]) maps of the
     * code block whose Varname or Userdescription starts with [name] (only in case 1 above). The caller adds those
     * to its "revealed" set so the symbol list shows them.
     */
    fun resolveWithReveal(symbols: List<SymbolHelper>, name: String, codeBlock: Int, isHidden: (SymbolHelper) -> Boolean = { false }): ShortcutResolution {
        val reveal = ArrayList<SymbolHelper>()
        var found: SymbolHelper? = null
        if (symbolAddressLike(symbols, name) > 0) {
            for (h in symbols) {
                if (h.CodeBlock == codeBlock && (h.Varname.startsWith(name) || h.Userdescription.startsWith(name)) && isHidden(h)) reveal.add(h)
            }
            // the map named exactly so first: "Torque limiter" must not open "Torque limiter - Min map"
            val exact = exactMap(symbols, name, codeBlock)
            for (sh in symbols) {
                if (if (exact != null) sh === exact else (sh.Varname.startsWith(name) && sh.CodeBlock == codeBlock)) { found = sh; break }
            }
            if (found == null) {
                for (sh in symbols) if (sh.Userdescription.startsWith(name) && sh.CodeBlock == codeBlock) { found = sh; break }
            }
        } else {
            for (sh in symbols) if (sh.Userdescription.startsWith(name) && sh.CodeBlock == codeBlock) { found = sh; break }
        }
        return ShortcutResolution(found, reveal)
    }
}

/** TuningCodeBlock.cs without the registry: which code block the Tuning buttons open maps from. */
object TuningCodeBlocks {
    /** Distinct CodeIDs of [blocks], ascending. */
    fun ids(blocks: List<CodeBlock>?): List<Int> {
        val out = ArrayList<Int>()
        if (blocks != null) for (b in blocks) if (!out.contains(b.CodeID)) out.add(b.CodeID)
        out.sort()
        return out
    }

    /**
     * The code block to use for a file: the one chosen for it ([chosenForFile]), else the last one chosen for any
     * file ([lastChosen]), else 2, else the first one; always one that exists. (null = nothing remembered.)
     */
    fun forFile(blocks: List<CodeBlock>?, chosenForFile: Int?, lastChosen: Int?): Int {
        val ids = ids(blocks)
        if (ids.isEmpty()) return 2
        for (cb in intArrayOf(chosenForFile ?: -1, lastChosen ?: -1, 2)) if (ids.contains(cb)) return cb
        return ids[0]
    }

    /** "2 (manual)", "3 (4x4)", "N (automatic)" - the labels of the map names (DetermineNumberByFlashBank). */
    fun describe(codeBlock: Int, blocks: List<CodeBlock>?): String {
        if (blocks != null) {
            for (b in blocks) {
                if (b.CodeID == codeBlock) {
                    if (b.BlockGearboxType == GearboxType.Automatic) return "$codeBlock (automatic)"
                    if (codeBlock == 2) return "$codeBlock (manual)"
                    if (codeBlock == 3) return "$codeBlock (4x4)"
                    return codeBlock.toString()
                }
            }
        }
        return codeBlock.toString()
    }
}
