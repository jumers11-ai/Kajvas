package vagsuite.map

import java.math.BigDecimal
import java.math.RoundingMode

/** The "Execute" toolbar of MapViewerEx (toolStripComboBox1 items, in order). */
enum class ToolbarOp { Addition, Multiply, Divide, Fill }

/** A set of selected cells in display coordinates (what gridView1.GetSelectedCells() returns). */
class CellSelection(val cells: List<CellRef>) {
    val size: Int get() = cells.size
    val isEmpty: Boolean get() = cells.isEmpty()
    val minRow: Int get() = cells.minOf { it.row }
    val maxRow: Int get() = cells.maxOf { it.row }
    val minCol: Int get() = cells.minOf { it.col }
    val maxCol: Int get() = cells.maxOf { it.col }

    companion object {
        /** All cells of the inclusive rectangle, row by row. */
        fun rect(row0: Int, col0: Int, row1: Int, col1: Int): CellSelection {
            val r0 = minOf(row0, row1); val r1 = maxOf(row0, row1)
            val c0 = minOf(col0, col1); val c1 = maxOf(col0, col1)
            val l = ArrayList<CellRef>()
            for (r in r0..r1) for (c in c0..c1) l.add(CellRef(r, c))
            return CellSelection(l)
        }
        fun single(row: Int, col: Int) = CellSelection(listOf(CellRef(row, col)))
        /** The whole map (gridView1.SelectAll()). */
        fun all(table: MapTable): CellSelection {
            val l = ArrayList<CellRef>()
            for (r in 0 until table.rows) for (c in 0 until table.columns) if (table.hasCell(r, c)) l.add(CellRef(r, c))
            return CellSelection(l)
        }
    }
}

/** Outcome of an edit operation: [ok] false when it did nothing (and why), [changed] = cells written. */
data class OpResult(val ok: Boolean, val changed: Int, val message: String = "")

/** One cell of a copied block: column, row (display coordinates at copy time) and the raw value. */
data class ClipCell(val col: Int, val row: Int, val value: Int)

/**
 * The clipboard of the map viewer. Text format of MapViewerEx.CopySelectionToClipboard: the view type number
 * followed by `col:row:value:~` per cell. Values are RAW integers (the grid holds raw values in every view type).
 */
class CellClipboard(val viewType: ViewType, val cells: List<ClipCell>) {
    fun serialize(): String {
        val sb = StringBuilder()
        sb.append(viewType.ordinal.toString())
        for (c in cells) sb.append(c.col).append(':').append(c.row).append(':').append(c.value).append(":~")
        return sb.toString()
    }

    companion object {
        /** Null when the text is not in the clipboard format (the original ignores such text). */
        fun parse(text: String): CellClipboard? {
            if (text.isEmpty()) return null
            val vt = text.substring(0, 1).toIntOrNull() ?: return null
            if (vt < 0 || vt >= ViewType.values().size) return null
            val out = ArrayList<ClipCell>()
            for (cell in text.substring(1).split('~')) {
                val v = cell.split(':')
                if (v.size >= 3) {
                    val col = v[0].trim().toIntOrNull() ?: return null
                    val row = v[1].trim().toIntOrNull() ?: return null
                    val value = v[2].trim().toDoubleOrNull()?.let { Math.rint(it).toInt() } ?: return null
                    out.add(ClipCell(col, row, value))
                }
            }
            return CellClipboard(ViewType.values()[vt], out)
        }
    }
}

/**
 * The edit operations of MapViewerEx on a cell selection, as pure functions over a [MapTable]. Every operation
 * works on the signed RAW values of the cells (what the grid holds); the view type only decides which branch of
 * the original handler applies. Limits are those of the original: most operations clamp at 0xFFFF on top and do
 * NOT clamp below (a negative raw is written as its 16-bit two's complement, see [MapTable.writeTo]).
 * Cells that do not exist (partial last row) are skipped.
 */
object MapOps {
    private const val MAX16 = 0xFFFF

    // =====================================================================================================
    // toolbar "Execute" (toolStripButton3_Click): Addition / Multiply / Divide / Fill with a work value
    // =====================================================================================================

    /**
     * @param workValue the number of the toolbar's text box.
     * Hexadecimal and Decimal view: integer arithmetic with `(int)Math.Round(workValue)` (banker's rounding);
     * Easy view: the arithmetic is done on the converted value and converted back with truncation
     * (`(int)dvalue`). Addition in Hex view also clamps at 0 below. Division by a work value that rounds to 0
     * leaves the cell unchanged (the original throws inside its per-cell try/catch); a work value of exactly 0 is
     * taken as 1. ASCII view does nothing.
     */
    fun execute(table: MapTable, sel: CellSelection, op: ToolbarOp, workValue: Double, viewType: ViewType = ViewType.Easy): OpResult {
        if (sel.isEmpty) return OpResult(false, 0, "no selection")
        if (viewType == ViewType.ASCII) return OpResult(false, 0, "not available in ASCII view")
        var w = workValue
        var changed = 0
        val f = table.correction
        val o = table.offset
        for (cell in sel.cells) {
            if (!table.hasCell(cell.row, cell.col)) continue
            try {
                val raw = table.rawAt(cell.row, cell.col)
                var value: Int
                when (op) {
                    ToolbarOp.Addition -> {
                        if (viewType == ViewType.Hexadecimal) {
                            value = raw + roundInt(w)
                            if (value > MAX16) value = MAX16
                            if (value < 0) value = 0
                        } else if (viewType == ViewType.Decimal) {
                            value = raw + roundInt(w)
                            if (value > MAX16) value = MAX16
                        } else {
                            var d = raw.toDouble()
                            d *= f
                            d += o
                            d += w
                            d -= o
                            if (f != 0.0) d /= f
                            value = d.toInt()
                            if (value > MAX16) value = MAX16
                        }
                    }
                    ToolbarOp.Multiply -> {
                        if (viewType == ViewType.Hexadecimal || viewType == ViewType.Decimal) {
                            value = raw * roundInt(w)
                            if (value > MAX16) value = MAX16
                        } else {
                            var d = raw.toDouble()
                            d *= f
                            d += o
                            d *= w
                            d -= o
                            if (f != 0.0) d /= f
                            value = d.toInt()
                            if (value > MAX16) value = MAX16
                        }
                    }
                    ToolbarOp.Divide -> {
                        if (w == 0.0) w = 1.0
                        if (viewType == ViewType.Hexadecimal || viewType == ViewType.Decimal) {
                            value = raw
                            if (w != 0.0) {
                                val div = roundInt(w)
                                if (div == 0) continue          // DivideByZeroException -> cell left alone
                                value /= div
                            }
                            if (value > MAX16) value = MAX16
                        } else {
                            var d = raw.toDouble()
                            d *= f
                            d += o
                            if (w != 0.0) d /= w
                            d -= o
                            if (f != 0.0) d /= f
                            value = d.toInt()
                            if (value > MAX16) value = MAX16
                        }
                    }
                    ToolbarOp.Fill -> {
                        if (viewType == ViewType.Hexadecimal || viewType == ViewType.Decimal) {
                            var v = w
                            if (v > MAX16) v = MAX16.toDouble()
                            value = v.toInt()
                        } else {
                            var d = w
                            d -= o
                            if (f != 0.0) d /= f
                            value = d.toInt()
                            if (value > MAX16) value = MAX16
                        }
                    }
                }
                if (value != raw) changed++
                table.putRaw(cell.row, cell.col, value)
            } catch (e: ArithmeticException) {
                // the original swallows the exception per cell
            }
        }
        return OpResult(true, changed)
    }

    /** `(int)Math.Round(x)`. */
    private fun roundInt(x: Double): Int = Math.rint(x).toInt()

    // =====================================================================================================
    // keys on a multi-cell selection (gridView1_KeyDown): + - PageUp PageDown Home End
    // =====================================================================================================

    /** Keys.Add: +1, clamped at 0xFFFF. */
    fun increment(table: MapTable, sel: CellSelection): OpResult = step(table, sel, 1, clampTop = true)

    /** Keys.Subtract on a selection: -1 with NO lower clamp (16-bit maps). */
    fun decrement(table: MapTable, sel: CellSelection): OpResult = step(table, sel, -1, clampTop = false)

    /** Keys.PageUp: +0x10 in Hex view, else +10; clamped at 0xFFFF. */
    fun pageUp(table: MapTable, sel: CellSelection, viewType: ViewType = ViewType.Easy): OpResult =
        step(table, sel, if (viewType == ViewType.Hexadecimal) 0x10 else 10, clampTop = true)

    /** Keys.PageDown: -0x10 in Hex view, else -10; no lower clamp. */
    fun pageDown(table: MapTable, sel: CellSelection, viewType: ViewType = ViewType.Easy): OpResult =
        step(table, sel, if (viewType == ViewType.Hexadecimal) -0x10 else -10, clampTop = false)

    /** Keys.Home: every selected cell becomes 0xFFFF. */
    fun setMaximum(table: MapTable, sel: CellSelection): OpResult = setAll(table, sel, MAX16)

    /** Keys.End: every selected cell becomes 0. */
    fun setZero(table: MapTable, sel: CellSelection): OpResult = setAll(table, sel, 0)

    /** The in-cell text editor's '+' (MapViewerCellEdit_KeyDown): +1 clamped at 0xFFFF. */
    fun editorIncrement(table: MapTable, row: Int, col: Int): OpResult = step(table, CellSelection.single(row, col), 1, clampTop = true)

    /** The in-cell text editor's '-': -1, clamped at 0 (unlike the multi-cell key). */
    fun editorDecrement(table: MapTable, row: Int, col: Int): OpResult {
        if (!table.hasCell(row, col)) return OpResult(false, 0, "no cell")
        val raw = table.rawAt(row, col)
        var v = raw - 1
        if (v < 0) v = 0
        table.putRaw(row, col, v)
        return OpResult(true, if (v != raw) 1 else 0)
    }

    private fun step(table: MapTable, sel: CellSelection, delta: Int, clampTop: Boolean): OpResult {
        if (sel.isEmpty) return OpResult(false, 0, "no selection")
        var changed = 0
        for (cell in sel.cells) {
            if (!table.hasCell(cell.row, cell.col)) continue
            val raw = table.rawAt(cell.row, cell.col)
            var v = raw + delta
            if (clampTop && v > MAX16) v = MAX16
            if (v != raw) changed++
            table.putRaw(cell.row, cell.col, v)
        }
        return OpResult(true, changed)
    }

    private fun setAll(table: MapTable, sel: CellSelection, v: Int): OpResult {
        if (sel.isEmpty) return OpResult(false, 0, "no selection")
        var changed = 0
        for (cell in sel.cells) {
            if (!table.hasCell(cell.row, cell.col)) continue
            if (table.rawAt(cell.row, cell.col) != v) changed++
            table.putRaw(cell.row, cell.col, v)
        }
        return OpResult(true, changed)
    }

    // =====================================================================================================
    // smoothing (context menu "Smooth selection" / "Proportional Smooth selection")
    // =====================================================================================================

    private class Abort : RuntimeException()

    /**
     * "Smooth selection": needs more than 2 selected cells and is refused in Hex view. One column / one row:
     * the inner cells get a straight line between the end cells (step = integer division of the end difference by
     * count-1, as in the original). A block: every INNER cell becomes the mean of the mean of its left/right and
     * the mean of its up/down neighbour, evaluated in place row by row (already smoothed neighbours are used),
     * rounded half away from zero. Bounds of the selection = bounding box of the selected cells.
     */
    fun smoothLinear(table: MapTable, sel: CellSelection, viewType: ViewType = ViewType.Easy): OpResult {
        if (viewType == ViewType.Hexadecimal) return OpResult(false, 0, "Smoothing cannot be done in Hex view!")
        if (sel.size <= 2) return OpResult(false, 0, "select more than 2 cells")
        val minC = sel.minCol; val maxC = sel.maxCol; val minR = sel.minRow; val maxR = sel.maxRow
        var changed = 0
        fun put(r: Int, c: Int, v: Int) {
            if (!table.hasCell(r, c)) return
            if (table.rawAt(r, c) != v) changed++
            table.putRaw(r, c, v)
        }
        fun cell(r: Int, c: Int): Int = if (table.hasCell(r, c)) table.rawAt(r, c) else throw Abort()
        try {
            if (maxC == minC) {
                val top = cell(maxR, maxC)
                val bottom = cell(minR, maxC)
                val diff = ((top - bottom) / (sel.size - 1)).toDouble()
                for (t in 1 until sel.size - 1) put(minR + t, maxC, (bottom + t * diff).toInt())
            } else if (maxR == minR) {
                val top = cell(maxR, maxC)
                val bottom = cell(maxR, minC)
                val diff = ((top - bottom) / (sel.size - 1)).toDouble()
                for (t in 1 until sel.size - 1) put(minR, minC + t, (bottom + t * diff).toInt())
            } else {
                for (tely in 1 until maxR - minR) {
                    for (telx in 1 until maxC - minC) {
                        val r = tely + minR
                        val c = telx + minC
                        val valx1 = if (c > 0) cell(r, c - 1).toDouble() else cell(r, minC).toDouble()
                        val valx2 = if (c < table.columns - 1) cell(r, c + 1).toDouble() else cell(r, c).toDouble()
                        val valy1 = if (r > 0) cell(r - 1, c).toDouble() else cell(minR, c).toDouble()
                        val valy2 = if (r < table.rows - 1) cell(r + 1, c).toDouble() else cell(r, c).toDouble()
                        val valuex = (valx2 + valx1) / 2
                        val valuey = (valy2 + valy1) / 2
                        val newvalue = ((valuex + valuey) / 2).toFloat()
                        val iv = formatF0(newvalue) ?: continue    // PORT: the original would store "NaN"/overflow text
                        put(r, c, iv)
                    }
                }
            }
        } catch (a: Abort) {
            return OpResult(false, changed, "selection touches a cell without data")
        }
        return OpResult(true, changed)
    }

    /**
     * "Proportional Smooth selection": like [smoothLinear] but the inner values are placed in proportion to the
     * axis values. The axis arrays are read exactly as the original does: `x_axisvalues[len - min_column - q - 1]`
     * and `y_axisvalues[len - min_row - q - 1]` (the original does not account for IsUpsideDown, and for the X
     * axis uses this mirrored order although the column headers are not mirrored; kept as is). The block
     * variant rewrites ALL selected cells including the edges. Cells whose result is not finite (equal axis
     * values) are skipped. Refused in Hex view and for 2 or fewer cells.
     */
    fun smoothProportional(table: MapTable, sel: CellSelection, viewType: ViewType = ViewType.Easy): OpResult {
        if (viewType == ViewType.Hexadecimal) return OpResult(false, 0, "Smoothing cannot be done in Hex view!")
        if (sel.size <= 2) return OpResult(false, 0, "select more than 2 cells")
        val minC = sel.minCol; val maxC = sel.maxCol; val minR = sel.minRow; val maxR = sel.maxRow
        val xa = table.xAxisRaw
        val ya = table.yAxisRaw
        var changed = 0
        fun put(r: Int, c: Int, v: Int) {
            if (!table.hasCell(r, c)) return
            if (table.rawAt(r, c) != v) changed++
            table.putRaw(r, c, v)
        }
        fun cell(r: Int, c: Int): Int = if (table.hasCell(r, c)) table.rawAt(r, c) else throw Abort()
        fun xAt(i: Int): Double = if (i in xa.indices) xa[i].toDouble() else throw Abort()
        fun yAt(i: Int): Double = if (i in ya.indices) ya[i].toDouble() else throw Abort()
        fun finiteInt(d: Double): Int? = if (d.isNaN() || d.isInfinite() || Math.abs(d) > Int.MAX_VALUE.toDouble()) null else d.toInt()
        try {
            val n = sel.size
            if (maxC == minC) {
                val top = cell(maxR, maxC)
                val bottom = cell(minR, maxC)
                val diff = (top - bottom).toDouble()
                val yv = DoubleArray(n) { q -> yAt(ya.size - minR - q - 1) }
                val ydiff = yv[0] - yv[n - 1]
                for (t in 1 until n - 1) {
                    var nv = bottom + (diff * ((yv[0] - yv[t]) / ydiff))
                    nv = Math.rint(nv)
                    val iv = finiteInt(nv) ?: continue
                    put(minR + t, maxC, iv)
                }
            } else if (maxR == minR) {
                val top = cell(maxR, maxC)
                val bottom = cell(maxR, minC)
                val diff = (top - bottom).toDouble()
                val xv = DoubleArray(n) { q -> xAt(xa.size - minC - q - 1) }
                val xdiff = xv[0] - xv[n - 1]
                for (t in 1 until n - 1) {
                    var nv = bottom + (diff * ((xv[0] - xv[t]) / xdiff))
                    nv = Math.rint(nv)
                    val iv = finiteInt(nv) ?: continue
                    put(minR, minC + t, iv)
                }
            } else {
                val topLeft = cell(minR, minC)
                val topRight = cell(minR, maxC)
                val bottomLeft = cell(maxR, minC)
                val bottomRight = cell(maxR, maxC)
                val xv = DoubleArray(maxC - minC + 1) { q -> xAt(xa.size - minC - q - 1) }
                val yv = DoubleArray(maxR - minR + 1) { q -> yAt(ya.size - minR - q - 1) }
                val xdiff = xv[0] - xv[maxC - minC]
                val ydiff = yv[0] - yv[maxR - minR]
                val xvaluediff = ((topRight - topLeft) + (bottomRight - bottomLeft)) / 2
                val yvaluediff = ((topLeft - bottomLeft) + (topRight - bottomRight)) / 2
                for (tely in 0..(maxR - minR)) {
                    for (telx in 0..(maxC - minC)) {
                        val xportion = (xv[maxC - minC - telx] - xv[maxC - minC]) / xdiff
                        val yportion = (yv[tely] - yv[maxR - minR]) / ydiff
                        val newvalue = (bottomLeft + ((xvaluediff * xportion) + (yvaluediff * yportion))).toFloat()
                        val iv = formatF0(newvalue) ?: continue
                        put(minR + tely, minC + telx, iv)
                    }
                }
            }
        } catch (a: Abort) {
            return OpResult(false, changed, "axis or cell data missing for this selection")
        }
        return OpResult(true, changed)
    }

    /** `float.ToString("F0")` then `Convert.ToInt32`: nearest integer, half away from zero; null when not an int. */
    private fun formatF0(f: Float): Int? {
        if (f.isNaN() || f.isInfinite()) return null
        val bd = BigDecimal(f.toDouble()).setScale(0, RoundingMode.HALF_UP)
        if (bd > BigDecimal(Int.MAX_VALUE) || bd < BigDecimal(Int.MIN_VALUE)) return null
        return bd.toInt()
    }

    // =====================================================================================================
    // copy / paste of cell blocks
    // =====================================================================================================

    /**
     * CopySelectionToClipboard: the selection's raw values with their coordinates (row-major order, so the first
     * entry is the top-left selected cell, which the paste uses as its anchor).
     */
    fun copy(table: MapTable, sel: CellSelection, viewType: ViewType = ViewType.Easy): CellClipboard {
        val sorted = sel.cells.sortedWith(compareBy({ it.row }, { it.col }))
        val l = ArrayList<ClipCell>()
        for (c in sorted) if (table.hasCell(c.row, c.col)) l.add(ClipCell(c.col, c.row, table.rawAt(c.row, c.col)))
        return CellClipboard(viewType, l)
    }

    /** CopyMapToClipboard: select all, then copy. */
    fun copyAll(table: MapTable, viewType: ViewType = ViewType.Easy): CellClipboard = copy(table, CellSelection.all(table), viewType)

    /**
     * "At currently selected location": the first clipboard cell lands on ([targetRow], [targetCol]) (the first
     * selected cell), the others keep their offsets to it. Cells that fall outside the table are skipped.
     */
    fun pasteAt(table: MapTable, clip: CellClipboard, targetRow: Int, targetCol: Int): OpResult {
        if (clip.cells.isEmpty()) return OpResult(false, 0, "empty clipboard")
        val first = clip.cells[0]
        var changed = 0
        for (c in clip.cells) {
            if (c.row < 0 || c.col < 0) continue
            val r = targetRow + (c.row - first.row)
            val cc = targetCol + (c.col - first.col)
            if (!table.hasCell(r, cc)) continue
            if (table.rawAt(r, cc) != c.value) changed++
            table.putRaw(r, cc, c.value)
        }
        return OpResult(true, changed)
    }

    /** "At original position": every clipboard cell goes back to the coordinates it was copied from. */
    fun pasteInOriginalPosition(table: MapTable, clip: CellClipboard): OpResult {
        if (clip.cells.isEmpty()) return OpResult(false, 0, "empty clipboard")
        var changed = 0
        for (c in clip.cells) {
            if (c.row < 0 || c.col < 0 || !table.hasCell(c.row, c.col)) continue
            if (table.rawAt(c.row, c.col) != c.value) changed++
            table.putRaw(c.row, c.col, c.value)
        }
        return OpResult(true, changed)
    }

    // =====================================================================================================
    // select cells by value (the view-type box: type values, Enter)
    // =====================================================================================================

    /**
     * SelectCellsWithValue: every cell whose converted value (raw * correction + offset, whatever the view
     * type) is within 0.009 of [value].
     */
    fun cellsWithValue(table: MapTable, value: Double): List<CellRef> {
        val out = ArrayList<CellRef>()
        for (r in 0 until table.rows) for (c in 0 until table.columns) {
            if (!table.hasCell(r, c)) continue
            val v = table.rawAt(r, c) * table.correction + table.offset
            if (Math.abs(v - value) < 0.009) out.add(CellRef(r, c))
        }
        return out
    }

    /**
     * toolStripComboBox3_KeyDown(Enter): the text is split on spaces, every part that parses as a number selects
     * the cells with that value. Decimal point is '.' (the original used the current culture).
     */
    fun cellsWithValues(table: MapTable, text: String): CellSelection {
        val seen = LinkedHashSet<CellRef>()
        for (part in text.split(' ')) {
            val d = part.toDoubleOrNull() ?: continue
            seen.addAll(cellsWithValue(table, d))
        }
        return CellSelection(seen.toList())
    }
}

/**
 * Edit session with undo. The original only knows "Undo changes" ([revertAll] = ShowTable again from the loaded
 * data); the step-wise [undo]/[redo] are an addition of this port (snapshot of the cells before each [edit]).
 */
class MapEditSession(val table: MapTable, var viewType: ViewType = ViewType.Easy) {
    private val undoStack = ArrayList<IntArray>()
    private val redoStack = ArrayList<IntArray>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Runs [op] on the table; when it changed anything the previous state can be restored with [undo]. */
    fun <T> edit(op: (MapTable) -> T): T {
        val before = table.copyOfRaw()
        val result = op(table)
        if (!table.copyOfRaw().contentEquals(before)) {
            undoStack.add(before)
            redoStack.clear()
        }
        return result
    }

    fun execute(sel: CellSelection, op: ToolbarOp, workValue: Double): OpResult = edit { MapOps.execute(it, sel, op, workValue, viewType) }
    fun smoothLinear(sel: CellSelection): OpResult = edit { MapOps.smoothLinear(it, sel, viewType) }
    fun smoothProportional(sel: CellSelection): OpResult = edit { MapOps.smoothProportional(it, sel, viewType) }
    fun pasteAt(clip: CellClipboard, row: Int, col: Int): OpResult = edit { MapOps.pasteAt(it, clip, row, col) }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.add(table.copyOfRaw())
        table.restoreRaw(undoStack.removeAt(undoStack.size - 1))
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.add(table.copyOfRaw())
        table.restoreRaw(redoStack.removeAt(redoStack.size - 1))
        return true
    }

    /** The "Undo changes" button: everything back to the loaded data (clears the history). */
    fun revertAll() {
        table.revert()
        undoStack.clear()
        redoStack.clear()
    }
}
