package vagsuite.model

/** Result of parsing an ECU image (C#: parseFile + its two `out` parameters). */
class ParseResult(
    val symbols: SymbolCollection,
    val codeBlocks: MutableList<CodeBlock>,
    val axisHelpers: MutableList<AxisHelper>,
)
