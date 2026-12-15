package vagsuite.util

import vagsuite.model.*

/**
 * Port of the pure helpers of the C# `Tools` singleton. Anything that touched files, WinForms or global
 * state was dropped; callers pass the image bytes explicitly.
 */
object Tools {
    /**
     * C#: Tools.findSequence. Finds [sequence] in [fileData] starting at [offset]; a 0 in [mask] means
     * "any byte". Returns the start index or -1. (Same restart behaviour as the original.)
     */
    fun findSequence(fileData: ByteArray, offset: Int, sequence: ByteArray, mask: ByteArray): Int {
        var i = 0
        var position = offset
        while (position < fileData.size) {
            val data = fileData[position++]
            if (data == sequence[i] || mask[i].toInt() == 0) {
                i++
            } else {
                position -= i
                i = 0
            }
            if (i == sequence.size) break
        }
        return if (i == sequence.size) position - sequence.size else -1
    }

    /** All-ones mask of the given length (callers that don't need wildcards). */
    fun fullMask(n: Int): ByteArray = ByteArray(n) { 1 }
}
