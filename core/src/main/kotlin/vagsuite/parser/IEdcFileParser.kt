package vagsuite.parser

import vagsuite.model.*

/** C#: IEDCFileParser. The Android port parses from a byte array instead of a file name. */
abstract class IEdcFileParser {
    abstract fun parseFile(allBytes: ByteArray, filename: String): ParseResult
    abstract fun extractBoschPartnumber(allBytes: ByteArray): String
    abstract fun extractSoftwareNumber(allBytes: ByteArray): String
    abstract fun extractPartnumber(allBytes: ByteArray): String
    abstract fun extractInfo(allBytes: ByteArray): String
    abstract fun nameKnownMaps(allBytes: ByteArray, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>)
    abstract fun findSVBL(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>)
}
