package vagsuite.patch

import vagsuite.model.SymbolHelper

/**
 * Maps hidden from the symbol list, for every file. A map is identified by its name without
 * the trailing "[codeblock ...]" part, so hiding it hides it in all codeblocks and all bins.
 * Hidden maps stay loaded: the tools and the Tuning buttons still use them.
 *
 * PORT: the C# kept the list in a static field persisted in the Windows registry
 * (HKCU\Software\VAGEDCSuitePlus, value "HiddenMaps"). Here every function takes the current list and returns the new
 * one; the CALLER persists it (a null "saved value" means "first run": use [loadDefaults]). The Edit dialog (WinForms)
 * is replaced by its pure logic: [editCandidates] (rows of the checklist), [filterCandidates] (the search box) and
 * [applyEdit] (OK button).
 */
object HiddenMaps {
    private val Suffix = Regex("\\s*\\[[^\\]]*\\]\\s*$")

    /** "Injector duration 03 [codeblock 2, manual]" -> "Injector duration 03". */
    fun baseName(varname: String?): String {
        if (varname == null) return ""
        return Suffix.replace(varname, "").trim()
    }

    /** C# `StringComparer.OrdinalIgnoreCase` (compares the invariant upper-case of each UTF-16 unit). */
    val OrdinalIgnoreCase: Comparator<String> = Comparator { a, b ->
        val n = minOf(a.length, b.length)
        var res = 0
        for (i in 0 until n) {
            val x = Character.toUpperCase(a[i])
            val y = Character.toUpperCase(b[i])
            if (x != y) { res = x.code - y.code; break }
        }
        if (res != 0) res else a.length - b.length
    }

    /** Trim, drop empty and duplicate entries (order kept): the loop of C# `Load` / `LoadDefaults` / `Save`. */
    private fun cleaned(list: Iterable<String>): MutableList<String> {
        val clean = ArrayList<String>()
        for (s in list) if (s.trim() != "" && !clean.contains(s.trim())) clean.add(s.trim())
        return clean
    }

    /**
     * C# `Load()`: [saved] is the list the caller persisted last time, or null when nothing was ever saved.
     * A saved choice (even empty) wins over the shipped default; no saved value -> the defaults.
     */
    fun load(saved: Collection<String>?): MutableList<String> {
        if (saved != null) return cleaned(saved)       // a saved choice (even empty) wins over the shipped default
        return loadDefaults()                          // first run, no saved value: the maps hidden by default in this release
    }

    /**
     * The default hidden-maps list shipped as the classpath resource `/hidden_maps_default.txt`
     * (C#: hidden_maps_default.txt next to the exe). Empty when the resource is missing.
     */
    fun loadDefaults(): MutableList<String> {
        val list = ArrayList<String>()
        try {
            val stream = HiddenMaps::class.java.getResourceAsStream("/hidden_maps_default.txt")
            if (stream != null) {
                stream.use {
                    val text = it.readBytes().toString(Charsets.UTF_8).removePrefix("﻿")
                    for (line in text.split("\r\n", "\n", "\r"))
                        if (line.trim() != "" && !list.contains(line.trim())) list.add(line.trim())
                }
            }
        } catch (e: Exception) {
            System.err.println("Failed to read the default hidden maps: " + e.message)
        }
        return list
    }

    /** C# `IsHidden(sh)`: [hidden] is the current list (a Set makes lookups O(1)). */
    fun isHidden(sh: SymbolHelper?, hidden: Collection<String>): Boolean =
        sh != null && hidden.size > 0 && hidden.contains(baseName(sh.Varname))

    /**
     * C# `Save(list)`: the list that is stored and becomes the current one: trimmed, without empty / duplicate names,
     * sorted OrdinalIgnoreCase. The caller persists the returned list (even when empty: an empty saved list means
     * "hide nothing", it is not the same as "never saved").
     */
    fun save(list: Iterable<String>): MutableList<String> {
        val clean = cleaned(list)
        clean.sortWith(OrdinalIgnoreCase)
        return clean
    }

    /** C# `Hide(symbols)`: the current list plus the base names of [symbols], saved (sorted); the caller persists it. */
    fun hide(current: Collection<String>, symbols: Iterable<SymbolHelper>): MutableList<String> {
        val list = ArrayList<String>(current)
        for (sh in symbols) {
            val n = baseName(sh.Varname)
            if (n != "" && !list.contains(n)) list.add(n)
        }
        return save(list)
    }

    /**
     * Rows of the C# Edit dialog's checklist: the hidden names plus the base names of the open file's maps,
     * sorted OrdinalIgnoreCase. A row is ticked when it is in [hidden].
     */
    fun editCandidates(hidden: Collection<String>, symbols: Iterable<SymbolHelper>?): MutableList<String> {
        val all = ArrayList<String>(hidden)
        if (symbols != null)
            for (sh in symbols) {
                val n = baseName(sh.Varname)
                if (n != "" && !all.contains(n)) all.add(n)
            }
        all.sortWith(OrdinalIgnoreCase)
        return all
    }

    /** The Edit dialog's search box: rows whose name contains the text (OrdinalIgnoreCase), all rows for an empty text. */
    fun filterCandidates(all: List<String>, filterText: String): List<String> {
        val q = filterText.trim()
        return all.filter { q == "" || it.contains(q, ignoreCase = true) }
    }

    /**
     * The Edit dialog's OK button: [ticked] are the names left ticked. Returns the new list to persist, or null when it
     * equals the list before (C#: `Edit` returned false and did not save).
     */
    fun applyEdit(hidden: Collection<String>, ticked: Collection<String>): MutableList<String>? {
        val result = ArrayList<String>(ticked)
        result.sortWith(OrdinalIgnoreCase)
        val before = ArrayList<String>(hidden)
        before.sortWith(OrdinalIgnoreCase)
        if (result.joinToString("\n") == before.joinToString("\n")) return null
        return save(result)
    }
}
