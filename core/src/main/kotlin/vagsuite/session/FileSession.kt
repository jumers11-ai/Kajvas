package vagsuite.session

import vagsuite.checksum.Edc15pChecksum
import vagsuite.model.ChecksumResultDetails
import vagsuite.model.ParseResult
import vagsuite.parser.Edc15pParser

/** One reversible change of the image: bytes [start, start+before.size) were `before`, now `after`. */
class Patch(val label: String, val start: Int, val before: ByteArray, val after: ByteArray)

/** Text facts read from the image header (shown on the file screen). */
data class FileInfo(
    val size: Int,
    val partnumber: String,
    val softwareNumber: String,
    val boschNumber: String,
    val info: String,
)

/**
 * An opened ECU image together with its detected maps and an undo/redo history.
 * Pure Kotlin so it can be unit-tested on the JVM; the Android layer only moves bytes in and out of files.
 */
class FileSession(val name: String, original: ByteArray) {
    /** The bytes as opened (for "compare with original" and for the byte-level diff of the whole session). */
    val original: ByteArray = original.copyOf()

    /** The working image; mutate it ONLY through [mutate] so that undo works. */
    var image: ByteArray = original.copyOf()
        private set

    private val parser = Edc15pParser()
    var parse: ParseResult = parser.parseFile(image, name)
        private set

    val info: FileInfo = FileInfo(
        size = image.size,
        partnumber = safe { parser.extractPartnumber(image) },
        softwareNumber = safe { parser.extractSoftwareNumber(image) },
        boschNumber = safe { parser.extractBoschPartnumber(image) },
        info = safe { parser.extractInfo(image) },
    )

    private val undoStack = ArrayList<Patch>()
    private val redoStack = ArrayList<Patch>()

    /** Incremented on every change (edit, undo, redo, checksum fix): lets the UI know when to redraw. */
    var revision: Int = 0
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val isModified: Boolean get() = !image.contentEquals(original)
    val undoLabel: String? get() = undoStack.lastOrNull()?.label

    /**
     * Runs [block] on the working image and records the changed byte range as one undo step.
     * Returns true when something actually changed.
     */
    fun mutate(label: String, block: (ByteArray) -> Unit): Boolean {
        val before = image.copyOf()
        block(image)
        var first = -1
        var last = -1
        for (i in image.indices) {
            if (image[i] != before[i]) {
                if (first < 0) first = i
                last = i
            }
        }
        if (first < 0) return false
        undoStack.add(Patch(label, first, before.copyOfRange(first, last + 1), image.copyOfRange(first, last + 1)))
        redoStack.clear()
        revision++
        return true
    }

    fun undo(): Boolean {
        val p = undoStack.removeLastOrNull() ?: return false
        System.arraycopy(p.before, 0, image, p.start, p.before.size)
        redoStack.add(p)
        revision++
        return true
    }

    fun redo(): Boolean {
        val p = redoStack.removeLastOrNull() ?: return false
        System.arraycopy(p.after, 0, image, p.start, p.after.size)
        undoStack.add(p)
        revision++
        return true
    }

    /** Re-detects the maps after the image changed in a way that can move them (e.g. a patch was applied). */
    fun reparse() {
        parse = parser.parseFile(image, name)
        revision++
    }

    fun verifyChecksums(): ChecksumResultDetails = Edc15pChecksum.verify(image)

    /**
     * Corrects the checksums in place (recorded as an undo step).
     *
     * @param label what the undo step is called. The caller passes it because the label is shown to the user and
     *   this layer does not know the interface's language.
     */
    fun fixChecksums(label: String = "Correct checksums"): ChecksumResultDetails {
        var result: ChecksumResultDetails? = null
        mutate(label) { result = Edc15pChecksum.correct(it) }
        return result ?: Edc15pChecksum.verify(image)
    }

    private inline fun safe(f: () -> String): String = try { f() } catch (_: Exception) { "" }
}
