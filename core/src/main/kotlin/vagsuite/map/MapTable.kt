package vagsuite.map

import vagsuite.model.CodeBlock
import vagsuite.model.SymbolCollection
import vagsuite.model.SymbolHelper
import vagsuite.util.u8
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** C#: MapViewerEx.ViewType (numeric values are used by the clipboard format). */
enum class ViewType { Hexadecimal, Decimal, Easy, ASCII }

/** One cell of a map in DISPLAY coordinates (row 0 = top row of the table as the viewer shows it). */
data class CellRef(val row: Int, val col: Int)

/**
 * The data layer of one map as MapViewerEx / frmMain.StartTableViewer present it.
 *
 * How the original builds a map view (frmMain.cs StartTableViewer + MapViewerEx.ShowTable):
 *  - the map data is `sh.Length` BYTES at `sh.Flash_start_address`, read with Tools.readdatafromfile, which
 *    swaps every 16-bit pair: the viewer then recombines `hi*256+lo`, which is simply the UNSIGNED
 *    LITTLE-ENDIAN 16-bit word of the file. Every map is 16 bit (ShowTable(columns, true) everywhere; the
 *    8-bit branch of ShowTable is never reached by the application and is therefore not ported);
 *  - columns = `sh.Y_axis_length` (GetSymbolWidth), full rows = (Length / columns) / 2; a remaining partial row
 *    is appended (never happens for well-formed symbols);
 *  - a raw word greater than 0xF000 is shown NEGATIVE (raw - 0x10000); 0x8000..0xF000 stay positive;
 *  - displayed value = raw * sh.Correction + sh.Offset;
 *  - the VIEWER's X axis (column headers) takes its VALUES from `sh.Y_axis_address` / `Y_axis_length`
 *    (`tabdet.X_axisAddress = sh.Y_axis_address`), but its name, units, factor and offset from `sh.X_axis_descr`,
 *    `sh.XaxisUnits`, `sh.X_axis_correction`, `sh.X_axis_offset`. The VIEWER's Y axis (row headers) takes its
 *    values from `sh.X_axis_address` / `X_axis_length` and name/units/factor/offset from the `Y_*` members;
 *  - with IsUpsideDown (application default true) the LAST file row is shown at the TOP (display row 0).
 *
 * All indices of this class are DISPLAY indices unless the name says "file". Cells hold the signed raw value
 * (so the sign conversion above is already applied); [writeTo] stores the cells in the format given by [cell]
 * (EDC15 by default: `raw and 0xFFFF` as a little-endian word),
 * which is what MapViewerEx.GetDataFromGridView + Tools.savedatatobinary do.
 */
class MapTable(
    image: ByteArray,
    val symbol: SymbolHelper,
    val symbols: SymbolCollection = SymbolCollection(),
    val isUpsideDown: Boolean = true,
    /**
     * The original resolves the dimensions and axes BY NAME (first symbol with Varname == name or
     * Userdescription == name), which for duplicate names shows the wrong symbol's axes. Default false = use
     * [symbol] itself (identical whenever names are unique).
     */
    faithfulNameLookup: Boolean = false,
    /**
     * Jak komórki leżą w pliku. Domyślnie format EDC15 (16-bitowe słowo little-endian), więc mapy EDC15 czytają
     * się dokładnie jak dotąd; EDC16 podaje tu swój format, bo MPC5xx jest big-endian.
     */
    val cell: CellFormat = CellFormat.Edc15,
    /** Format wartości na osiach; domyślnie taki sam jak komórek. */
    val axisCell: CellFormat = cell,
) {
    private val dims: SymbolHelper =
        if (faithfulNameLookup) (findByName(symbols, symbol.Varname) ?: symbol) else symbol

    // ---------- identity ----------
    val name: String get() = symbol.Varname
    /** Map_address as the viewer keeps it (not wrapped). */
    val address: Int = symbol.Flash_start_address.toInt()
    /** Map_length: BYTES. */
    val length: Int = symbol.Length

    // ---------- geometry ----------
    /** tablewidth = sh.Y_axis_length (GetSymbolWidth). */
    val columns: Int = dims.Y_axis_length
    /** number of 16-bit values. */
    val cellCount: Int
    /** display rows (full rows + an eventual partial row). 0 when [columns] <= 0 (the viewer builds an empty table). */
    val rows: Int
    /** Scalar (1 value), Curve (1 column, column table of the 2D graph) or Map (3D). */
    val kind: MapKind

    // ---------- conversion ----------
    val correction: Double = symbol.Correction
    val offset: Double = symbol.Offset

    // ---------- viewer axis meta (viewer X = columns, viewer Y = rows) ----------
    val xAxisName: String = dims.X_axis_descr
    val yAxisName: String = dims.Y_axis_descr
    val zAxisName: String = dims.Z_axis_descr
    /** MapViewerEx upper-cases the units when they are assigned. */
    val xAxisUnits: String = dims.XaxisUnits.uppercase(Locale.ROOT)
    val yAxisUnits: String = dims.YaxisUnits.uppercase(Locale.ROOT)
    val xAxisCorrection: Double = dims.X_axis_correction
    val xAxisOffset: Double = dims.X_axis_offset
    val yAxisCorrection: Double = dims.Y_axis_correction
    val yAxisOffset: Double = dims.Y_axis_offset
    /** tabdet.X_axisAddress = sh.Y_axis_address (address of the COLUMN axis values). */
    val xAxisAddress: Int = dims.Y_axis_address
    /** tabdet.Y_axisAddress = sh.X_axis_address (address of the ROW axis values). */
    val yAxisAddress: Int = dims.X_axis_address

    /**
     * Column axis values (viewer x_axisvalues): 16-bit LE words at [xAxisAddress], `Y_axis_length` of them;
     * zeros when the address is 0. Values above 0xF000 are negative (ShowTable converts them in place).
     */
    val xAxisRaw: IntArray
    /** Row axis values (viewer y_axisvalues) in FILE order, unsigned (the original does not sign-convert them). */
    val yAxisRaw: IntArray

    // ---------- cells, in FILE order ----------
    private val cells: IntArray
    private var original: IntArray

    init {
        require(columns >= 0) { "negative column count" }
        val readAddress = wrapAddress(address, image.size)
        require(length >= 0 && readAddress >= 0 && readAddress.toLong() + length <= image.size) {
            "map '${symbol.Varname}' (0x${Integer.toHexString(address)}, $length bytes) lies outside the image"
        }
        // PORT: an odd Length makes Tools.reverseEndian return an all-zero array in the original (and a write
        // would zero the region). The words are read normally here instead and only whole words are written back.
        cellCount = if (columns > 0) length / cell.bytes else 0
        cells = IntArray(cellCount)
        for (i in 0 until cellCount) cells[i] = cell.read(image, readAddress + cell.bytes * i)
        original = cells.copyOf()
        rows = if (columns > 0 && cellCount > 0) (cellCount + columns - 1) / columns else 0
        kind = when {
            cellCount <= 1 -> MapKind.Scalar
            columns == 1 -> MapKind.Curve
            else -> MapKind.Map
        }
        val xv = readAxis(image, xAxisAddress, dims.Y_axis_length, axisCell)
        for (i in xv.indices) if (xv[i] > 0xF000) xv[i] = xv[i] - 0x10000
        xAxisRaw = xv
        yAxisRaw = readAxis(image, yAxisAddress, dims.X_axis_length, axisCell)
    }

    // =====================================================================================================
    // orientation
    // =====================================================================================================

    /** File row of a display row (identity when not upside down; the partial row counts as the last file row). */
    fun fileRow(displayRow: Int): Int = if (isUpsideDown) rows - 1 - displayRow else displayRow

    /** Display row of a file row. */
    fun displayRow(fileRow: Int): Int = if (isUpsideDown) rows - 1 - fileRow else fileRow

    private fun fileIndex(row: Int, col: Int): Int = fileRow(row) * columns + col

    /** False for the empty cells of a partial last row and for out-of-range coordinates. */
    fun hasCell(row: Int, col: Int): Boolean {
        if (row < 0 || row >= rows || col < 0 || col >= columns) return false
        return fileIndex(row, col) < cellCount
    }

    // =====================================================================================================
    // cell values
    // =====================================================================================================

    /** Signed raw value of the cell (what the grid holds in Decimal/Easy view). */
    fun rawAt(row: Int, col: Int): Int {
        if (!hasCell(row, col)) throw IndexOutOfBoundsException("no cell at row $row col $col")
        return cells[fileIndex(row, col)]
    }

    /** raw * Correction + Offset (the Easy view value; exact double arithmetic). */
    fun valueAt(row: Int, col: Int): Double = rawAt(row, col) * correction + offset

    /**
     * Stores [raw]. With [validate] the entry limits of MapViewerEx.gridView1_ValidatingEditor apply
     * (decimal/easy entry: |raw| <= 78643, hex entry: raw <= 0xFFFF); a rejected entry changes nothing.
     * Values beyond 16 bit are allowed (as in the original) and wrap when written ([writeTo]).
     */
    fun setRawAt(row: Int, col: Int, raw: Int, validate: Boolean = true, hexEntry: Boolean = false): Boolean {
        if (!hasCell(row, col)) return false
        if (validate && !isEntryValid(raw, hexEntry, cell.rawMax)) return false
        cells[fileIndex(row, col)] = raw
        return true
    }

    /**
     * Easy-view entry: the typed [display] value becomes `Convert.ToInt32((value - offset) / correction)`
     * (banker's rounding), then the entry limits apply. False when invalid.
     */
    fun setValueAt(row: Int, col: Int, display: Double, validate: Boolean = true): Boolean {
        val raw = rawFromValue(display) ?: return false
        return setRawAt(row, col, raw, validate)
    }

    /** `Convert.ToInt32((display - offset) / correction)`; null where the original would throw. */
    fun rawFromValue(display: Double): Int? {
        val d = (display - offset) / correction
        if (d.isNaN() || d.isInfinite()) return null
        val r = Math.rint(d)
        if (r > Int.MAX_VALUE.toDouble() || r < Int.MIN_VALUE.toDouble()) return null
        return r.toInt()
    }

    /** Cell store without validation or bounds checks beyond existence (used by [MapOps]). */
    fun putRaw(row: Int, col: Int, raw: Int) {
        if (hasCell(row, col)) cells[fileIndex(row, col)] = raw
    }

    // =====================================================================================================
    // snapshots, undo, compare
    // =====================================================================================================

    /** Snapshot of all cells in FILE order (signed raw values), for undo or comparison with [originalRaw]. */
    fun copyOfRaw(): IntArray = cells.copyOf()

    /** Puts a snapshot taken with [copyOfRaw] back. */
    fun restoreRaw(snapshot: IntArray) {
        require(snapshot.size == cells.size) { "snapshot size mismatch" }
        System.arraycopy(snapshot, 0, cells, 0, cells.size)
    }

    /** The cells as loaded (or as of the last [commit]), FILE order; the "Map_original_content" overlay. */
    fun originalRaw(): IntArray = original.copyOf()

    /** "Undo changes" button: back to the loaded data. */
    fun revert() { System.arraycopy(original, 0, cells, 0, cells.size) }

    /** After a successful save: the current cells become the baseline. */
    fun commit() { original = cells.copyOf() }

    val isModified: Boolean get() = !cells.contentEquals(original)

    /** Cells that differ from [originalRaw]. */
    fun changedCells(): List<CellRef> {
        val out = ArrayList<CellRef>()
        for (r in 0 until rows) for (c in 0 until columns) if (hasCell(r, c) && cells[fileIndex(r, c)] != original[fileIndex(r, c)]) out.add(CellRef(r, c))
        return out
    }

    /** Largest raw value (m_MaxValueInTable; 0 when there are no cells or all are negative). */
    fun maxRaw(): Int { var m = 0; for (v in cells) if (v > m) m = v; return m }

    /** Smallest raw value (Int.MAX_VALUE for an empty table). */
    fun minRaw(): Int { var m = Int.MAX_VALUE; for (v in cells) if (v < m) m = v; return m }

    /** Largest converted value (raw * correction + offset), -Infinity when empty. */
    fun maxValue(): Double { var m = Double.NEGATIVE_INFINITY; for (v in cells) { val d = v * correction + offset; if (d > m) m = d }; return m }

    /** Smallest converted value, +Infinity when empty. */
    fun minValue(): Double { var m = Double.POSITIVE_INFINITY; for (v in cells) { val d = v * correction + offset; if (d < m) m = d }; return m }

    // =====================================================================================================
    // writing back
    // =====================================================================================================

    /** The bytes that go to the image: 2 * cellCount bytes, little-endian words of `raw and 0xFFFF`, file order. */
    fun toBytes(): ByteArray {
        val out = ByteArray(cellCount * cell.bytes)
        for (i in 0 until cellCount) cell.write(out, cell.bytes * i, cells[i])
        return out
    }

    /**
     * Tools.savedatatobinary: writes the table to [image] at `sh.Flash_start_address` (not wrapped), but only
     * when `address > 0 && address < image.size` (the original silently does nothing otherwise). Returns whether
     * data was written. PORT: the original would extend the file when the region ends beyond the end; here a
     * region that does not fit is refused (false).
     */
    fun writeTo(image: ByteArray): Boolean {
        if (!(address > 0 && address < image.size)) return false
        val data = toBytes()
        if (address.toLong() + data.size > image.size) return false
        System.arraycopy(data, 0, image, address, data.size)
        return true
    }

    /**
     * frmMain.SaveDataIncludingSyncOption with CodeBlockSyncActive: besides the map itself, every other symbol of
     * the same Length whose address has the same low 16 bits, or the same offset inside its code block as this
     * map has inside its own, receives the same data. [codeBlocks] = Tools.codeBlockList. Returns the symbols that
     * were written (excluding this map) and writes to [image].
     */
    fun writeToWithCodeBlockSync(image: ByteArray, codeBlocks: List<CodeBlock>): List<SymbolHelper> {
        val written = ArrayList<SymbolHelper>()
        writeTo(image)
        val addr = address
        val len = length
        var codeBlockOffset = -1
        for (sh in symbols) {
            if (sh.Flash_start_address == addr.toLong() && sh.Length == len) {
                if (sh.CodeBlock > 0) {
                    for (cb in codeBlocks) {
                        if (cb.CodeID == sh.CodeBlock) { codeBlockOffset = addr - cb.StartAddress; break }
                    }
                }
                break
            }
        }
        val data = toBytes()
        fun save(a: Int): Boolean {
            if (!(a > 0 && a < image.size) || a.toLong() + data.size > image.size) return false
            System.arraycopy(data, 0, image, a, data.size)
            return true
        }
        for (sh in symbols) {
            var shSaved = false
            if (sh.Length == len) {
                if (sh.Flash_start_address != addr.toLong()) {
                    if ((sh.Flash_start_address.toInt() and 0x0FFFF) == (addr and 0x0FFFF)) {
                        if (save(sh.Flash_start_address.toInt())) written.add(sh)
                        shSaved = true
                    }
                }
            }
            if (!shSaved && codeBlockOffset >= 0) {
                if (sh.Length == len && sh.Flash_start_address != addr.toLong() && sh.CodeBlock > 0) {
                    for (cb in codeBlocks) {
                        if (cb.CodeID == sh.CodeBlock) {
                            val thisOffset = sh.Flash_start_address.toInt() - cb.StartAddress
                            if (thisOffset == codeBlockOffset) { if (save(sh.Flash_start_address.toInt())) written.add(sh) }
                            break
                        }
                    }
                }
            }
        }
        return written
    }

    // =====================================================================================================
    // axes
    // =====================================================================================================

    /** Index into [yAxisRaw] of the axis value that labels display row [row] (null when the axis is shorter). */
    fun yAxisIndexForRow(row: Int): Int? {
        if (row < 0 || yAxisRaw.size <= row) return null          // CustomDrawRowIndicator: Length > RowHandle
        return if (isUpsideDown) (yAxisRaw.size - 1) - row else row
    }

    /** Raw (signed for x, unsigned for y, as the viewer holds them) axis value of a column. */
    fun xAxisRawAt(col: Int): Int? = if (col in xAxisRaw.indices) xAxisRaw[col] else null
    fun yAxisRawAtRow(row: Int): Int? = yAxisIndexForRow(row)?.let { yAxisRaw[it] }

    /**
     * Axis value as the headers and the trace show it: the factor and offset apply only when the factor isn't 1
     * (ConvertXAxisValue / LogTrace.AxisReal).
     */
    fun axisReal(raw: Int, factor: Double, offset: Double): Double = if (factor == 1.0) raw.toDouble() else raw * factor + offset

    fun xAxisValue(col: Int): Double? = xAxisRawAt(col)?.let { axisReal(it, xAxisCorrection, xAxisOffset) }
    fun yAxisValueAtRow(row: Int): Double? = yAxisRawAtRow(row)?.let { axisReal(it, yAxisCorrection, yAxisOffset) }

    /** Real-unit axis arrays in axis index order (the arrays [MapTrace] searches). */
    fun xAxisValues(): DoubleArray = DoubleArray(xAxisRaw.size) { axisReal(xAxisRaw[it], xAxisCorrection, xAxisOffset) }
    fun yAxisValues(): DoubleArray = DoubleArray(yAxisRaw.size) { axisReal(yAxisRaw[it], yAxisCorrection, yAxisOffset) }

    /**
     * Column header text (gridView1_CustomDrawColumnHeader): Hexadecimal view = X4 (X2 when no x value exceeds
     * 255), otherwise ConvertXAxisValue (raw text when the factor is 1, else float math with 2 decimals).
     * Null when the axis has no value for this column.
     */
    fun xAxisLabel(col: Int, viewType: ViewType = ViewType.Easy): String? {
        val raw = xAxisRawAt(col) ?: return null
        if (viewType == ViewType.Hexadecimal) {
            var maxx = 0
            for (v in xAxisRaw) if (v > maxx) maxx = v
            return if (maxx <= 255) String.format(Locale.ROOT, "%02X", raw) else String.format(Locale.ROOT, "%04X", raw)
        }
        return convertAxis(raw, xAxisCorrection, xAxisOffset, 2)
    }

    /**
     * Row header text (gridView1_CustomDrawRowIndicator): Hexadecimal view = X4 of `y[(len-1) - row]` (the
     * original ignores IsUpsideDown there), otherwise ConvertYAxisValue (1 decimal). Null when no value.
     */
    fun yAxisLabel(row: Int, viewType: ViewType = ViewType.Easy): String? {
        val raw = yAxisRawAtRow(row) ?: return null
        if (viewType == ViewType.Hexadecimal) return String.format(Locale.ROOT, "%04X", yAxisRaw[(yAxisRaw.size - 1) - row])
        return convertAxis(raw, yAxisCorrection, yAxisOffset, 1)
    }

    private fun convertAxis(raw: Int, factor: Double, offset: Double, decimals: Int): String {
        if (factor == 1.0) return raw.toString()
        var temp = raw.toFloat()
        temp *= factor.toFloat()
        temp += offset.toFloat()
        return fmtFixed(temp.toDouble(), decimals, temp.isNegativeOrNegZero())
    }

    // =====================================================================================================
    // cell text and colours
    // =====================================================================================================

    /**
     * What the grid shows in the cell for the view type (gridView1_CustomDrawCell + ShowTable):
     * Hexadecimal "X4" of the raw value; Decimal the raw integer; Easy the converted value (see below);
     * ASCII the character. In Easy view: when factor != 1 or offset != 0 the float value
     * `(float)raw*(float)factor + (float)offset` shows with 2 decimals ("Injector duration*", "Start of
     * injection*", "End of injection*" 1 decimal and a degree sign; "N75*" 0 decimals and a percent sign);
     * with identity conversion only "N75*" maps are formatted (0 decimals + %), others show the raw integer.
     * Null for a cell that does not exist.
     */
    fun cellText(row: Int, col: Int, viewType: ViewType = ViewType.Easy): String? {
        if (!hasCell(row, col)) return null
        val raw = rawAt(row, col)
        return when (viewType) {
            ViewType.Hexadecimal -> String.format(Locale.ROOT, "%04X", raw)
            ViewType.Decimal -> raw.toString()
            ViewType.ASCII -> if (raw in 0..0xFFFF) raw.toChar().toString() else " "
            ViewType.Easy -> {
                var disp = raw.toFloat()
                if (offset != 0.0 || correction != 1.0) {
                    disp = (raw.toFloat() * correction.toFloat()) + offset.toFloat()
                    val neg = disp.isNegativeOrNegZero()
                    when {
                        name.startsWith("Injector duration") || name.startsWith("Start of injection") || name.startsWith("End of injection") ->
                            fmtFixed(disp.toDouble(), 1, neg) + "°"
                        name.startsWith("N75") -> fmtFixed(disp.toDouble(), 0, neg) + "%"
                        else -> fmtFixed(disp.toDouble(), 2, neg)
                    }
                } else if (name.startsWith("N75")) {
                    fmtFixed(disp.toDouble(), 0, disp.isNegativeOrNegZero()) + "%"
                } else raw.toString()
            }
        }
    }

    /** Value that the heat colouring uses: converted (Easy) or raw (other views). */
    private fun heatBasis(raw: Int, viewType: ViewType): Double =
        if (viewType == ViewType.Easy) raw * correction + offset else raw.toDouble()

    /**
     * Position of the cell inside the value range of the map (MapViewerEx WinOLS-like colouring): 0 = minimum,
     * 1 = maximum; for a flat or single-valued map 1 when the value is > 0, else 0.
     */
    fun heatFraction(row: Int, col: Int, viewType: ViewType = ViewType.Easy): Double {
        val range = heatRange(viewType)
        val heat = heatBasis(rawAt(row, col), viewType)
        return if (range != null && range.second > range.first) (heat - range.first) / (range.second - range.first)
        else if (heat > 0) 1.0 else 0.0
    }

    /** (minimum, maximum) of the heat basis over all cells (FillData's now_realMinValue/now_realMaxValue); null if empty. */
    fun heatRange(viewType: ViewType = ViewType.Easy): Pair<Double, Double>? {
        if (cells.isEmpty()) return null
        var mn = Double.MAX_VALUE
        var mx = -Double.MAX_VALUE
        for (v in cells) {
            val d = heatBasis(v, viewType)
            if (d > mx) mx = d
            if (d < mn) mn = d
        }
        return Pair(mn, mx)
    }

    /** ARGB colour of a cell by [heatFraction]. */
    fun heatColorAt(row: Int, col: Int, viewType: ViewType = ViewType.Easy): Int = heatColor(heatFraction(row, col, viewType))

    companion object {
        private val heatStops = doubleArrayOf(0.0, 0.26, 0.48, 0.56, 0.75, 1.0)
        // Sampled from a reference map view: the top quarter turns from orange to full red (as MapViewerEx.heatColors).
        private val heatColors = arrayOf(
            intArrayOf(0, 50, 216),     // blue
            intArrayOf(5, 166, 0),      // green
            intArrayOf(160, 151, 0),    // olive yellow
            intArrayOf(180, 137, 0),    // amber
            intArrayOf(180, 108, 0),    // orange
            intArrayOf(225, 0, 0)       // red
        )

        /** MapViewerEx.HeatColor: blue (0) to red (1) through green, yellow and orange, as opaque ARGB. */
        fun heatColor(frac: Double): Int {
            if (frac.isNaN() || frac <= 0) return argb(heatColors[0])
            if (frac >= 1) return argb(heatColors[heatColors.size - 1])
            var i = 1
            while (frac > heatStops[i]) i++
            val t = (frac - heatStops[i - 1]) / (heatStops[i] - heatStops[i - 1])
            val a = heatColors[i - 1]
            val z = heatColors[i]
            val r = Math.rint(a[0] + (z[0] - a[0]) * t).toInt()
            val g = Math.rint(a[1] + (z[1] - a[1]) * t).toInt()
            val b = Math.rint(a[2] + (z[2] - a[2]) * t).toInt()
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun argb(c: IntArray): Int = (0xFF shl 24) or (c[0] shl 16) or (c[1] shl 8) or c[2]

        /** Entry limits of gridView1_ValidatingEditor for a 16-bit map (see [setRawAt]). */
        fun isEntryValid(raw: Int, hexEntry: Boolean = false, rawMax: Int = 0xFFFF): Boolean =
            if (hexEntry) raw <= rawMax else Math.abs(raw.toLong()) <= 78643L

        /**
         * MapViewerEx.ShowTable sign rule: a 16-bit word above 0xF000 is shown negative
         * (`0x10000 - b` negated); everything else, including 0x8000..0xF000, stays positive.
         */
        fun signed16(word: Int): Int = if (word > 0xF000) word - 0x10000 else word

        /** Tools.readdatafromfile: `while (address > file length) address -= file length`. */
        internal fun wrapAddress(address: Int, size: Int): Int {
            if (size <= 0) return address
            var a = address
            while (a > size) a -= size
            return a
        }

        internal fun readWord(image: ByteArray, at: Int): Int = image.u8(at) or (image.u8(at + 1) shl 8)

        /** Tools.readdatafromfileasint: [count] unsigned LE words at [address] (zeros when the address is 0). */
        internal fun readAxis(
            image: ByteArray,
            address: Int,
            count: Int,
            fmt: CellFormat = CellFormat.Edc15,
        ): IntArray {
            val out = IntArray(if (count > 0) count else 0)
            if (address > 0) {
                val a = wrapAddress(address, image.size)
                for (i in out.indices) {
                    val p = a + fmt.bytes * i
                    // PORT: the original throws EndOfStreamException past the end of the file; zeros here
                    out[i] = if (p >= 0 && p + fmt.bytes <= image.size) fmt.readRaw(image, p) else 0
                }
            }
            return out
        }

        /** frmMain GetSymbolWidth & co: first symbol whose Varname or Userdescription equals [name]. */
        fun findByName(symbols: List<SymbolHelper>, name: String): SymbolHelper? {
            for (sh in symbols) if (sh.Varname == name || sh.Userdescription == name) return sh
            return null
        }

        /** frmMain.StartTableViewer(): symbols with both addresses 0 are not opened. */
        fun isOpenable(sh: SymbolHelper): Boolean = sh.Flash_start_address != 0L

        /**
         * Opens [symbol] on [image] or returns null when it cannot be shown (not openable, or its bytes lie
         * outside the image).
         */
        fun open(image: ByteArray, symbol: SymbolHelper, symbols: SymbolCollection = SymbolCollection(),
                 isUpsideDown: Boolean = true, faithfulNameLookup: Boolean = false): MapTable? {
            if (!isOpenable(symbol)) return null
            return try { MapTable(image, symbol, symbols, isUpsideDown, faithfulNameLookup) } catch (e: IllegalArgumentException) { null }
        }
    }
}

enum class MapKind { Scalar, Curve, Map }

private fun Float.isNegativeOrNegZero(): Boolean = this < 0f || (this == 0f && 1f / this < 0f)

/**
 * .NET `ToString("F<n>")` with the invariant culture on the exact binary value: round half away from zero on the
 * decimal expansion; a negative value keeps its sign even when it rounds to zero ("-0.00").
 */
internal fun fmtFixed(v: Double, decimals: Int, negative: Boolean = v < 0 || (v == 0.0 && 1.0 / v < 0)): String {
    if (v.isNaN()) return "NaN"
    if (v.isInfinite()) return if (v > 0) "Infinity" else "-Infinity"
    var s = BigDecimal(v).setScale(decimals, RoundingMode.HALF_UP).toPlainString()
    if (negative && !s.startsWith("-")) s = "-$s"
    return s
}
