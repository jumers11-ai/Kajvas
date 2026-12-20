package vagsuite.session

import vagsuite.checksum.Edc15pChecksum
import vagsuite.edc16.Edc16Detect
import vagsuite.edc16.Edc16Detection
import vagsuite.map.MapDefinition
import vagsuite.model.ChecksumResult
import vagsuite.model.ChecksumResultDetails
import vagsuite.model.SymbolCollection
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

    /**
     * Rozpoznanie EDC16; null, gdy plik nie wygląda na odczyt EDC16.
     *
     * EDC16 stoi na MPC5xx, ma inny układ pliku i inne sumy kontrolne niż EDC15, więc plik rozpoznany jako
     * EDC16 nie jest parsowany parserem EDC15 — jego wynik byłby zbiorem przypadkowych adresów.
     */
    val edc16: Edc16Detection? = if (Edc16Detect.looksLikeEdc16(original)) Edc16Detect.detect(original) else null

    val isEdc16: Boolean get() = edc16 != null

    var parse: ParseResult =
        if (isEdc16) ParseResult(SymbolCollection(), ArrayList(), ArrayList())
        else parser.parseFile(image, name)
        private set

    /**
     * Czy w tym pliku wolno poprawiać sumy kontrolne.
     *
     * Dla EDC16 jest to false: zaimplementowana jest wyłącznie korekcja sum EDC15P, a uruchomiona na pliku
     * EDC16 wpisałaby wyliczone wartości pod adresy EDC15, czyli po cichu uszkodziła plik w miejscach, które
     * z sumami kontrolnymi nie mają nic wspólnego.
     */
    val supportsChecksumFix: Boolean get() = !isEdc16

    /**
     * Dokłada mapy z definicji użytkownika albo z wyszukiwarki. Zwraca liczbę dodanych map; pomija te, które nie
     * mieszczą się w pliku, oraz powtórzone adresy.
     */
    fun addMapDefinitions(defs: List<MapDefinition>): Int {
        var added = 0
        for (d in defs) {
            if (!d.fitsIn(image.size)) continue
            if (parse.symbols.any { it.Flash_start_address == d.address.toLong() && it.Varname == d.name }) continue
            parse.symbols.add(d.toSymbol())
            added++
        }
        if (added > 0) revision++
        return added
    }

    /** Usuwa wszystkie mapy dołożone z definicji (kategorie spoza parsera EDC15). */
    fun clearMapDefinitions(categories: Set<String>): Int {
        val before = parse.symbols.size
        parse.symbols.removeAll { it.Category in categories }
        val removed = before - parse.symbols.size
        if (removed > 0) revision++
        return removed
    }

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

    fun verifyChecksums(): ChecksumResultDetails =
        if (isEdc16) ChecksumResultDetails().apply { CalculationResult = ChecksumResult.ChecksumTypeUnknown }
        else Edc15pChecksum.verify(image)

    /**
     * Corrects the checksums in place (recorded as an undo step).
     *
     * @param label what the undo step is called. The caller passes it because the label is shown to the user and
     *   this layer does not know the interface's language.
     */
    fun fixChecksums(label: String = "Correct checksums"): ChecksumResultDetails {
        if (!supportsChecksumFix) return verifyChecksums()
        var result: ChecksumResultDetails? = null
        mutate(label) { result = Edc15pChecksum.correct(it) }
        return result ?: Edc15pChecksum.verify(image)
    }

    private inline fun safe(f: () -> String): String = try { f() } catch (_: Exception) { "" }
}
