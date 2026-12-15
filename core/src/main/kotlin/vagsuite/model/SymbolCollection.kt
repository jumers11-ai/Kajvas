package vagsuite.model

import java.util.Locale

/** C#: SymbolCollection (a sortable list of symbols). Use normal Kotlin list API (add, size, indices...). */
class SymbolCollection : ArrayList<SymbolHelper>() {
    var SortColumn: String = ""
    var SortingOrder: GenericComparer.SortOrder = GenericComparer.SortOrder.Ascending

    /** Sorts by the property named in [SortColumn] ("Flash_start_address", "Varname", "Length", ...). */
    fun Sort() {
        val key: (SymbolHelper) -> Comparable<*> = when (SortColumn) {
            "Flash_start_address" -> { s -> s.Flash_start_address }
            "Start_address" -> { s -> s.Start_address }
            "Length" -> { s -> s.Length }
            "Varname" -> { s -> s.Varname.lowercase(Locale.ROOT) }
            "Userdescription" -> { s -> s.Userdescription.lowercase(Locale.ROOT) }
            "Category" -> { s -> s.Category.lowercase(Locale.ROOT) }
            "Subcategory" -> { s -> s.Subcategory.lowercase(Locale.ROOT) }
            "CodeBlock" -> { s -> s.CodeBlock }
            "Symbol_number" -> { s -> s.Symbol_number }
            else -> { s -> s.Flash_start_address }
        }
        @Suppress("UNCHECKED_CAST")
        val cmp = Comparator<SymbolHelper> { a, b -> (key(a) as Comparable<Any>).compareTo(key(b) as Any) }
        if (SortingOrder == GenericComparer.SortOrder.Ascending) sortWith(cmp) else sortWith(cmp.reversed())
    }
}
