package vagsuite.flash

import vagsuite.util.hex2

// Port of kw1281/Kwp2000/{DiagnosticService,ResponseCode,Kwp2000Message,NegativeResponseException,Kwp2000Addressing}.cs

private val DiagnosticServiceNames: Map<Int, String> = linkedMapOf(
    0x10 to "startDiagnosticSession",
    0x11 to "ecuReset",
    0x13 to "readDiagnosticTroubleCodes",
    0x14 to "clearDiagnosticInformation",
    0x17 to "readStatusOfDiagnosticTroubleCodes",
    0x18 to "readDiagnosticTroubleCodesByStatus",
    0x1A to "readEcuIdentification",
    0x20 to "stopDiagnosticSession",
    0x21 to "readDataByLocalIdentifier",
    0x23 to "readMemoryByAddress",
    0x27 to "securityAccess",
    0x2C to "dynamicallyDefineLocalIdentifier",
    0x30 to "inputOutputControlByLocalIdentifier",
    0x31 to "startRoutineByLocalIdentifier",
    0x34 to "requestDownload",
    0x36 to "transferData",
    0x3B to "writeDataByLocalIdentifier",
    0x3D to "writeMemoryByAddress",
    0x3E to "testerPresent",
    0x81 to "startCommunication",
    0x82 to "stopCommunication",
    0x83 to "accessTimingParameters",
)

/**
 * KWP2000 service id. PORT: C# `enum DiagnosticService : byte` is cast from arbitrary wire bytes
 * (`(DiagnosticService)b` for 0x7F negative responses, 0x50|0x40 positive replies, ...), which a Kotlin enum class
 * cannot represent, so this is a value class around the byte (0..255) with the C# member names as constants:
 * `DiagnosticService.readMemoryByAddress`, `(byte)service` == `service.value`, `(DiagnosticService)b` ==
 * `DiagnosticService(b)`. `toString()` gives the member name, or the decimal number for an undefined value
 * (exactly like C# `Enum.ToString`).
 */
@JvmInline
value class DiagnosticService(val value: Int) {
    fun toByte(): Byte = value.toByte()

    fun toInt(): Int = value

    override fun toString(): String = DiagnosticServiceNames[value] ?: value.toString()

    companion object {
        val startDiagnosticSession = DiagnosticService(0x10)
        val ecuReset = DiagnosticService(0x11)
        val readDiagnosticTroubleCodes = DiagnosticService(0x13)
        val clearDiagnosticInformation = DiagnosticService(0x14)
        val readStatusOfDiagnosticTroubleCodes = DiagnosticService(0x17)
        val readDiagnosticTroubleCodesByStatus = DiagnosticService(0x18)
        val readEcuIdentification = DiagnosticService(0x1A)
        val stopDiagnosticSession = DiagnosticService(0x20)
        val readDataByLocalIdentifier = DiagnosticService(0x21)
        val readMemoryByAddress = DiagnosticService(0x23)
        val securityAccess = DiagnosticService(0x27)
        val dynamicallyDefineLocalIdentifier = DiagnosticService(0x2C)
        val inputOutputControlByLocalIdentifier = DiagnosticService(0x30)
        val startRoutineByLocalIdentifier = DiagnosticService(0x31)
        val requestDownload = DiagnosticService(0x34)
        val transferData = DiagnosticService(0x36)
        val writeDataByLocalIdentifier = DiagnosticService(0x3B)
        val writeMemoryByAddress = DiagnosticService(0x3D)
        val testerPresent = DiagnosticService(0x3E)
        val startCommunication = DiagnosticService(0x81)
        val stopCommunication = DiagnosticService(0x82)
        val accessTimingParameters = DiagnosticService(0x83)

        /** `(DiagnosticService)b` for a wire byte. */
        fun fromByte(b: Int): DiagnosticService = DiagnosticService(b and 0xFF)
    }
}

private val ResponseCodeNames: Map<Int, String> = linkedMapOf(
    0x10 to "generalReject",
    0x11 to "serviceNotSupported",
    0x12 to "subFunctionNotSupportedInvalidFormat",
    0x13 to "incorrectMessageLengthOrInvalidFormat",
    0x21 to "busyRepeatRequest",
    0x22 to "conditionsNotCorrectOrRequestSequenceError",
    0x23 to "routineNotComplete",
    0x31 to "requestOutOfRange",
    0x33 to "securityAccessDenied",
    0x35 to "invalidKey",
    0x36 to "exceedNumberOfAttempts",
    0x37 to "requiredTimeDelayNotExpired",
    0x40 to "downloadNotAccepted",
    0x41 to "improperDownloadType",
    0x42 to "cantDownloadToSpecifiedAddress",
    0x43 to "cantDownloadNumberOfBytesRequested",
    0x50 to "uploadNotAccepted",
    0x51 to "improperUploadType",
    0x52 to "cantUploadFromSpecifiedAddress",
    0x53 to "cantUploadNumberOfBytesRequested",
    0x71 to "transferSuspended",
    0x72 to "transferAborted",
    0x74 to "illegalAddressInBlockTransfer",
    0x75 to "illegalByteCountInBlockTransfer",
    0x76 to "illegalBlockTransferType",
    0x77 to "blockTransferDataChecksumError",
    0x78 to "reqCorrectlyRcvdRspPending",
    0x79 to "incorrectByteCountDuringBlockTransfer",
    0x80 to "serviceNotSupportedInActiveDiagnosticSession",
    // Manufacturer-Specific 0x80-0xFF
)

/**
 * KWP2000 negative response code. PORT: same value-class representation as [DiagnosticService] (C# casts any byte
 * to `ResponseCode`): `(byte)ResponseCode.x` == `ResponseCode.x.value`, `(ResponseCode)b` == `ResponseCode(b)`.
 */
@JvmInline
value class ResponseCode(val value: Int) {
    fun toByte(): Byte = value.toByte()

    fun toInt(): Int = value

    override fun toString(): String = ResponseCodeNames[value] ?: value.toString()

    companion object {
        val generalReject = ResponseCode(0x10)
        val serviceNotSupported = ResponseCode(0x11)
        val subFunctionNotSupportedInvalidFormat = ResponseCode(0x12)
        val incorrectMessageLengthOrInvalidFormat = ResponseCode(0x13)
        val busyRepeatRequest = ResponseCode(0x21)
        val conditionsNotCorrectOrRequestSequenceError = ResponseCode(0x22)
        val routineNotComplete = ResponseCode(0x23)
        val requestOutOfRange = ResponseCode(0x31)
        val securityAccessDenied = ResponseCode(0x33)
        val invalidKey = ResponseCode(0x35)
        val exceedNumberOfAttempts = ResponseCode(0x36)
        val requiredTimeDelayNotExpired = ResponseCode(0x37)
        val downloadNotAccepted = ResponseCode(0x40)
        val improperDownloadType = ResponseCode(0x41)
        val cantDownloadToSpecifiedAddress = ResponseCode(0x42)
        val cantDownloadNumberOfBytesRequested = ResponseCode(0x43)
        val uploadNotAccepted = ResponseCode(0x50)
        val improperUploadType = ResponseCode(0x51)
        val cantUploadFromSpecifiedAddress = ResponseCode(0x52)
        val cantUploadNumberOfBytesRequested = ResponseCode(0x53)
        val transferSuspended = ResponseCode(0x71)
        val transferAborted = ResponseCode(0x72)
        val illegalAddressInBlockTransfer = ResponseCode(0x74)
        val illegalByteCountInBlockTransfer = ResponseCode(0x75)
        val illegalBlockTransferType = ResponseCode(0x76)
        val blockTransferDataChecksumError = ResponseCode(0x77)
        val reqCorrectlyRcvdRspPending = ResponseCode(0x78)
        val incorrectByteCountDuringBlockTransfer = ResponseCode(0x79)
        val serviceNotSupportedInActiveDiagnosticSession = ResponseCode(0x80)
        // Manufacturer-Specific 0x80-0xFF

        /** `(ResponseCode)b` for a wire byte. */
        fun fromByte(b: Int): ResponseCode = ResponseCode(b and 0xFF)
    }
}

/**
 * One KWP2000 (ISO 14230) frame. PORT: scalar `byte`/`byte?` members are Int/Int? (0..255); the body is a
 * `MutableList<Byte>` (C# `List<byte>`). The C# Debug.Assert consistency checks of the "parsed" constructor are
 * Debug-build-only there and are omitted (the checksum is verified by [KW2000Dialog.ReceiveMessage]).
 */
class Kwp2000Message private constructor(
    val FormatByte: Int,
    val DestAddress: Int?,
    val SrcAddress: Int?,
    val LengthByte: Int?,
    val Service: DiagnosticService,
    val Body: MutableList<Byte>
) {
    fun CalcChecksum(): Int {
        var sum = FormatByte +
            (DestAddress ?: 0) +
            (SrcAddress ?: 0) +
            (LengthByte ?: 0) +
            Service.value
        for (b in Body) {
            sum += b.toInt() and 0xFF
        }
        return sum and 0xFF
    }

    /** Message without addresses (format byte carries only the length). */
    constructor(service: DiagnosticService, body: List<Byte>) : this(
        CalcFormatByte(body.size, excludeAddresses = true),
        null,
        null,
        CalcLengthByte(body.size),
        service,
        ArrayList(body)
    )

    constructor(service: DiagnosticService, body: ByteArray) : this(service, body.asList())

    /** Message with target/source addresses. */
    constructor(destAddress: Int, srcAddress: Int, service: DiagnosticService, body: List<Byte>) : this(
        CalcFormatByte(body.size),
        destAddress and 0xFF,
        srcAddress and 0xFF,
        CalcLengthByte(body.size),
        service,
        ArrayList(body)
    )

    constructor(destAddress: Int, srcAddress: Int, service: DiagnosticService, body: ByteArray) :
        this(destAddress, srcAddress, service, body.asList())

    /** A parsed (received) message; [checksum] is only consumed by the caller (see class comment). */
    @Suppress("UNUSED_PARAMETER")
    constructor(
        formatByte: Int, destAddress: Int?, srcAddress: Int?, lengthByte: Int?,
        service: DiagnosticService,
        body: List<Byte>, checksum: Int
    ) : this(formatByte, destAddress, srcAddress, lengthByte, service, ArrayList(body))

    val HeaderBytes: List<Byte>
        get() {
            val result = ArrayList<Byte>(4)
            result.add(FormatByte.toByte())
            if (DestAddress != null) {
                result.add(DestAddress.toByte())
            }
            if (SrcAddress != null) {
                result.add(SrcAddress.toByte())
            }
            if (LengthByte != null) {
                result.add(LengthByte.toByte())
            }
            return result
        }

    override fun toString(): String {
        val sb = StringBuilder()
        for (b in HeaderBytes) {
            sb.append("${hex2(b.toInt())} ")
        }
        sb.append(hex2(Service.value))
        sb.append(Utils.Dump(Body))
        sb.append(" ${hex2(CalcChecksum())}")
        sb.append(" (${DescribeService()})")
        return sb.toString()
    }

    fun IsPositiveResponse(service: DiagnosticService): Boolean {
        return (service.value or 0x40) == Service.value
    }

    fun DescribeService(): String {
        val serviceByte = Service.value
        if (serviceByte == 0x7F) {
            return "${DiagnosticService(Body[0].toInt() and 0xFF)} NAK ${ResponseCode(Body[1].toInt() and 0xFF)}"
        }

        val bareServiceByte = serviceByte and 0x40.inv() and 0xFF

        // C# Enum.TryParse(number string) always succeeds for a byte-backed enum: member name or the number.
        val bareServiceString = DiagnosticService(bareServiceByte).toString()

        return if ((serviceByte and 0x40) == 0x40) {
            "$bareServiceString ACK"
        } else {
            bareServiceString
        }
    }

    companion object {
        private fun CalcFormatByte(bodyCount: Int, excludeAddresses: Boolean = false): Int {
            val length = bodyCount + 1
            var formatByte = if (length > 63) 0 else length
            if (!excludeAddresses) {
                formatByte = formatByte or 0x80
            }
            return formatByte and 0xFF
        }

        private fun CalcLengthByte(bodyCount: Int): Int? {
            val length = bodyCount + 1
            return if (length > 63) (length and 0xFF) else null
        }
    }
}

class NegativeResponseException(val Kwp2000Message: Kwp2000Message) : Exception(describe(Kwp2000Message)) {
    private companion object {
        fun describe(m: Kwp2000Message): String =
            try {
                "Negative response: ${m.DescribeService()}"
            } catch (e: Exception) {
                "Negative response"
            }
    }
}

/**
 * Maps the 5-baud wakeup address a controller answered at to the physical address it
 * expects in the ISO 14230-2 message header (the "target" byte in an 8x/Cx-format header,
 * and the "source" byte of its replies).
 *
 * For most VAG KWP2000 controllers the two are the same byte. They are NOT the same for
 * EDC16: the 5-baud wakeup goes to 0x01 but every framed request afterwards must be
 * addressed to 0x10 (ECU replies come from 0x10). A request addressed to 0x01 is silently
 * ignored by that ECU -- which shows up as the "handshake completes, first request gets
 * nothing" failure. EDC15 at the same wakeup address 0x01 keeps using 0x01, so the wakeup
 * address alone can't pick the header address.
 *
 * The discriminator used is the KWP2000 keyword the controller returned in its wakeup key
 * bytes -- a value the controller itself sends, not something inferred: EDC15 answers
 * KW 2027 (key bytes 6B 8F), EDC16 answers KW 2031 (EF 8F). Anything not listed keeps the
 * wakeup address, which is the ISO convention.
 */
object Kwp2000Addressing {
    /** (wakeup address, KWP2000 keyword) -> header/physical address. */
    private val Confirmed: Map<Pair<Int, Int>, Int> = hashMapOf(
        // EDC16: 5-baud 0x01, KW 2031, header 0x10.
        Pair(0x01, 2031) to 0x10,
        // EDC15: 5-baud 0x01, KW 2027, header 0x01 (same address).
        Pair(0x01, 2027) to 0x01,
    )

    /**
     * Header address to use for a controller that answered a 5-baud wakeup at [wakeupAddress] with KWP2000
     * keyword [keyword] (the value [IKwpCommon.WakeUp] returns).
     */
    fun HeaderAddress(wakeupAddress: Int, keyword: Int): Int {
        return Confirmed[Pair(wakeupAddress, keyword)] ?: wakeupAddress
    }

    /**
     * Unconfirmed fallbacks: the SAE J2178 physical address of the same unit (EDC16's 0x10 is
     * the J2178 engine address). An MK60 ABS/ESP (1C0 907 379) woken at 0x03 with KW 2027
     * completes the handshake and then ignores every frame addressed to 0x03; at 0x28 it answers.
     */
    private val J2178Fallback: Map<Int, Int> = hashMapOf(
        0x03 to 0x28, // brakes
    )

    /**
     * Header addresses to try, in order. A single entry when the address is confirmed or there
     * is no fallback; otherwise the wakeup address first, then the J2178 guess.
     */
    fun Candidates(wakeupAddress: Int, keyword: Int): List<Int> {
        val guess = J2178Fallback[wakeupAddress]
        if (Confirmed.containsKey(Pair(wakeupAddress, keyword)) || guess == null) {
            return listOf(HeaderAddress(wakeupAddress, keyword))
        }
        return listOf(wakeupAddress, guess)
    }
}
