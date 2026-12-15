package vagsuite.patch

import vagsuite.model.CodeBlock
import vagsuite.model.GearboxType
import java.io.File
import java.util.Locale

/**
 * The codeblock the Tuning buttons open maps from. The active codeblock is chosen by the
 * coding (VCDS Engine > Coding), which the ECU keeps in its EEPROM, not in the flash file,
 * so it is picked by the user and remembered per file (and as the default for new files).
 *
 * PORT: the C# kept the choice in the Windows registry (`Remember` / `Read`) and showed a WinForms dialog (`Ask`).
 * Neither exists here: this object is pure logic. The caller (the Android app) stores the preferences itself
 * (key = [fileKey] per file, plus one "last chosen" value) and passes them to [forFile]; the codeblock choice
 * dialog is built by the app from [ids] / [dialogLabels].
 */
object TuningCodeBlock {

    /** C#: FileKey - the per-file preference key (full path, lower case). */
    fun fileKey(filename: String): String =
        try { File(filename).absolutePath.lowercase(Locale.ROOT) } catch (e: Exception) { filename.lowercase(Locale.ROOT) }

    /**
     * The codeblock to use for this file: the one chosen for it ([stored]), else the last one
     * chosen for any file ([last]), else codeblock 2, else the first one; always one that exists.
     * A missing preference is `null` (the C# registry read returned -1).
     */
    fun forFile(stored: Int?, last: Int?, blocks: List<CodeBlock>): Int {
        val ids = ids(blocks)
        if (ids.isEmpty()) return 2
        for (cb in listOf(stored, last, 2))
            if (cb != null && ids.contains(cb)) return cb
        return ids[0]
    }

    /** The distinct codeblock ids of [blocks], sorted ascending. */
    fun ids(blocks: List<CodeBlock>?): List<Int> {
        val ids = ArrayList<Int>()
        if (blocks != null)
            for (b in blocks)
                if (!ids.contains(b.CodeID)) ids.add(b.CodeID)
        ids.sort()
        return ids
    }

    fun describe(codeBlock: Int, blocks: List<CodeBlock>?): String {
        if (blocks != null)
            for (b in blocks)
                if (b.CodeID == codeBlock) {
                    // Same labels as the map names (EDC15PFileParser.DetermineNumberByFlashBank).
                    if (b.BlockGearboxType == GearboxType.Automatic) return "$codeBlock (automatic)"
                    if (codeBlock == 2) return "$codeBlock (manual)"
                    if (codeBlock == 3) return "$codeBlock (4x4)"
                    return codeBlock.toString()
                }
        return codeBlock.toString()
    }

    /** The entries the C# `Ask` dialog put in its combo box, in the same order as [ids]: "Codeblock " + describe(id). */
    fun dialogLabels(blocks: List<CodeBlock>?): List<String> = ids(blocks).map { "Codeblock " + describe(it, blocks) }
}
