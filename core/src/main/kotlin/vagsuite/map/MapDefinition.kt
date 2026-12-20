package vagsuite.map

import vagsuite.model.SymbolHelper

/**
 * Definicja jednej mapy: gdzie leży w pliku, jakiego jest kształtu i jak przeliczać surowe liczby na wartości.
 *
 * Skąd to się bierze: adresy map w EDC16 zależą od konkretnej wersji oprogramowania sterownika, a nie od samego
 * modelu. Te same EDC16U34 z dwoma różnymi numerami oprogramowania mają mapy pod innymi adresami. Dlatego
 * aplikacja nie zawiera wbudowanej listy adresów — podaje je użytkownik, z pliku definicji albo po znalezieniu
 * tablicy wyszukiwarką. Zmyślone adresy byłyby gorsze niż ich brak: zapis pod zły adres psuje plik po cichu.
 *
 * @param address adres pierwszej komórki w pliku.
 * @param columns liczba kolumn (1 = krzywa).
 * @param rows liczba wierszy (1 przy krzywej).
 * @param cell format komórki w pliku.
 * @param factor mnożnik przeliczenia surowej wartości na wartość fizyczną.
 * @param offset stała dodawana po przemnożeniu.
 * @param xAxisAddress adres wartości osi poziomej; 0, gdy osi nie ma.
 * @param yAxisAddress adres wartości osi pionowej; 0, gdy osi nie ma.
 */
class MapDefinition(
    val name: String,
    val address: Int,
    val columns: Int,
    val rows: Int,
    val cell: CellFormat = CellFormat.Edc16Word,
    val factor: Double = 1.0,
    val offset: Double = 0.0,
    val unit: String = "",
    val xAxisAddress: Int = 0,
    val yAxisAddress: Int = 0,
    val axisCell: CellFormat = cell,
    val xAxisFactor: Double = 1.0,
    val xAxisOffset: Double = 0.0,
    val yAxisFactor: Double = 1.0,
    val yAxisOffset: Double = 0.0,
    val xUnit: String = "",
    val yUnit: String = "",
    val category: String = "Mapy z definicji",
) {
    val lengthBytes: Int get() = columns * rows * cell.bytes

    /** Czy mapa mieści się w pliku o takim rozmiarze. */
    fun fitsIn(size: Int): Boolean =
        address >= 0 && columns > 0 && rows > 0 && address.toLong() + lengthBytes <= size

    /**
     * Zamiana na symbol, którego używa edytor.
     *
     * Uwaga na zamianę osi: edytor odziedziczył po oryginale konwencję, w której liczba kolumn siedzi w polu
     * `Y_axis_length`, a adres wartości osi poziomej w `Y_axis_address`. Tu jest to przeliczone raz, żeby
     * reszta aplikacji mogła myśleć w kategoriach „kolumny i wiersze".
     */
    fun toSymbol(): SymbolHelper {
        val sh = SymbolHelper()
        sh.Varname = name
        sh.Userdescription = name
        sh.Flash_start_address = address.toLong()
        sh.Start_address = address.toLong()
        sh.Length = lengthBytes
        sh.Correction = factor
        sh.Offset = offset
        sh.Category = category
        sh.CellFmt = cell.label
        sh.Z_axis_descr = unit
        // konwencja edytora: kolumny w Y_*, wiersze w X_*
        sh.Y_axis_length = columns
        sh.X_axis_length = rows
        sh.Y_axis_address = xAxisAddress
        sh.X_axis_address = yAxisAddress
        sh.XaxisAssigned = xAxisAddress > 0
        sh.YaxisAssigned = yAxisAddress > 0
        sh.XaxisUnits = xUnit
        sh.YaxisUnits = yUnit
        sh.X_axis_descr = if (xUnit.isNotBlank()) xUnit else ""
        sh.Y_axis_descr = if (yUnit.isNotBlank()) yUnit else ""
        sh.X_axis_correction = xAxisFactor
        sh.X_axis_offset = xAxisOffset
        sh.Y_axis_correction = yAxisFactor
        sh.Y_axis_offset = yAxisOffset
        sh.Is3D = columns > 1 && rows > 1
        sh.Is2D = !sh.Is3D && (columns > 1 || rows > 1)
        sh.Is1D = columns == 1 && rows == 1
        return sh
    }

    /** Tablica gotowa do edycji. */
    fun table(image: ByteArray): MapTable =
        MapTable(image, toSymbol(), cell = cell, axisCell = axisCell)

    /** Linia w formacie pliku definicji (żeby dało się zapisać to, co znalazła wyszukiwarka). */
    fun toLine(): String = listOf(
        name,
        "%X".format(address),
        columns.toString(),
        rows.toString(),
        cell.label,
        trimNum(factor),
        trimNum(offset),
        unit,
        if (xAxisAddress > 0) "%X".format(xAxisAddress) else "",
        if (yAxisAddress > 0) "%X".format(yAxisAddress) else "",
    ).joinToString("; ")

    private fun trimNum(d: Double): String =
        if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
}
