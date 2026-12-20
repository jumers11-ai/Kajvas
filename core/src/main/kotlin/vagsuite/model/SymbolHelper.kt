package vagsuite.model

/**
 * C#: SymbolHelper -- one map (or scalar) found in an ECU image.
 * Property names intentionally keep the C# spelling so the parser can be translated mechanically.
 * Addresses are offsets in the 512 KB flash image. Length is in BYTES (a 16x25 16-bit map has Length 800).
 */
class SymbolHelper {
    var Is1D: Boolean = false
    var Is2D: Boolean = false
    var Is3D: Boolean = false

    var XaxisUnits: String = ""
    var YaxisUnits: String = ""
    var MapSelector: MapSelector = MapSelector()
    var BitMask: Int = 0

    /** ARGB colour (C#: System.Drawing.Color), default opaque black. */
    var Color: Int = 0xFF000000.toInt()
    var Currentdata: ByteArray? = null
    var Symbol_number: Int = 0
    var Selected: Boolean = false
    var Symbol_type: Int = 0

    /**
     * Nazwa formatu komórki w pliku (vagsuite.map.CellFormat.label); pusta = format EDC15, czyli 16-bitowe
     * słowo little-endian. Mapy EDC16 ustawiają tu swój format, bo MPC5xx jest big-endian i ta sama tablica
     * odczytana odwrotnie daje bezsens, a zapisana odwrotnie psuje plik.
     */
    var CellFmt: String = ""
    var Internal_address: Int = 0
    var Flash_start_address: Long = 0
    var Symbol_number_ECU: Int = 0
    var Start_address: Long = 0
    var Length: Int = 0
    var Userdescription: String = ""
    var Varname: String = ""
    var Description: String = ""
    var Category: String = "Unknown maps"
    var Subcategory: String = "Unknown"

    var X_axis_length: Int = 1
    var Y_axis_length: Int = 1
    var X_axis_ID: Int = 0
    var Y_axis_ID: Int = 0
    var X_axis_address: Int = 0
    var Y_axis_address: Int = 0

    var XaxisAssigned: Boolean = false
    var YaxisAssigned: Boolean = false

    /** Setting the description marks the axis as assigned (same side effect as the C# setter). */
    var X_axis_descr: String = ""
        set(value) { field = value; XaxisAssigned = true }
    var Y_axis_descr: String = ""
        set(value) { field = value; YaxisAssigned = true }
    var Z_axis_descr: String = ""

    var X_axis_correction: Double = 1.0
    var X_axis_offset: Double = 0.0
    var Y_axis_correction: Double = 1.0
    var Y_axis_offset: Double = 0.0
    var Correction: Double = 1.0
    var Offset: Double = 0.0
    var CodeBlock: Int = 0

    override fun toString(): String = "$Varname @0x${Flash_start_address.toString(16)} len=$Length cb=$CodeBlock"
}
