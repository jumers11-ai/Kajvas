package vagsuite.model

class ChecksumResultDetails {
    var CalculationOk: Boolean = false
    var CalculationResult: ChecksumResult = ChecksumResult.ChecksumTypeUnknown
    var TypeResult: ChecksumType = ChecksumType.Unknown
    var NumberChecksumsTotal: Int = 0
    var NumberChecksumsOk: Int = 0
    var NumberChecksumsFail: Int = 0
}
