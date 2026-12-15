package vagsuite.parser

import vagsuite.model.SymbolCollection

/** Result of [SymbolAxesTranslator.getAxisSymbols] (the C# `out` parameters + the bool return value). */
data class AxisSymbolsResult(
    val found: Boolean,
    val xAxis: String,
    val yAxis: String,
    val xAxisDescription: String,
    val yAxisDescription: String,
    val zAxisDescription: String,
)

/** Port of SymbolAxesTranslator.cs (most of the original logic is commented out in C#; ported as is). */
object SymbolAxesTranslator {

    private fun getSymbolAxisXID(curSymbolCollection: SymbolCollection, symbolname: String): Int {
        for (sh in curSymbolCollection) {
            if (sh.Varname == symbolname || sh.Userdescription == symbolname) {
                return sh.X_axis_ID
            }
        }
        return 0
    }

    private fun getSymbolAxisYID(curSymbolCollection: SymbolCollection, symbolname: String): Int {
        for (sh in curSymbolCollection) {
            if (sh.Varname == symbolname || sh.Userdescription == symbolname) {
                return sh.Y_axis_ID
            }
        }
        return 0
    }

    fun getAxisSymbols(curSymbols: SymbolCollection, symbolname: String): AxisSymbolsResult {
        val retval = false
        val xAxis = ""
        val yAxis = ""
        val xid = getSymbolAxisXID(curSymbols, symbolname)
        val yAxisDescription = translateAxisID(xid)
        val yid = getSymbolAxisYID(curSymbols, symbolname)
        val xAxisDescription = translateAxisID(yid)
        val zAxisDescription = "z-axis"
        return AxisSymbolsResult(retval, xAxis, yAxis, xAxisDescription, yAxisDescription, zAxisDescription)
    }

    /** C#: id.ToString("X4") (the switch that would translate ids to names is commented out in the original). */
    fun translateAxisID(id: Int): String = String.format(java.util.Locale.ROOT, "%04X", id)

    fun getXaxisSymbol(symbolname: String): String = ""

    fun getYaxisSymbol(symbolname: String): String = ""
}
