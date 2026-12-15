package vagsuite.flash

import vagsuite.util.asciiString
import vagsuite.util.hex2
import java.util.Locale

// Port of kw1281/Blocks/*.cs (except SensorValue, which lives in SensorValue.kt).
// PORT: `List<byte>` -> MutableList<Byte>; scalar `byte`/`ushort` results are Ints (0..255 / 0..65535).

/** KWP1281 block. */
open class Block(
    /** Returns the entire raw block bytes. */
    val Bytes: MutableList<Byte>
) {
    /** Block title byte (0..255). */
    val Title: Int get() = Bytes[2].toInt() and 0xFF

    /** Returns the body of the block, excluding the length, counter, title and end bytes. */
    val Body: MutableList<Byte>
        get() {
            val n = maxOf(0, Bytes.size - 4)
            val result = ArrayList<Byte>(n)
            var i = 3
            while (i < Bytes.size && result.size < n) {
                result.add(Bytes[i])
                i++
            }
            return result
        }

    val IsAck: Boolean get() = Title == BlockTitle.ACK.value

    val IsNak: Boolean get() = Title == BlockTitle.NAK.value

    val IsAckNak: Boolean get() = IsAck || IsNak
}

class AckBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        // Dump();
    }

    @Suppress("unused")
    private fun Dump() {
        Log.WriteLine("Received ACK block")
    }
}

class NakBlock(bytes: MutableList<Byte>) : Block(bytes)

class UnknownBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    private fun Dump() {
        Log.Write("Received \$${hex2(Title)} block:")
        for (b in Bytes) {
            Log.Write(" 0x${hex2(b.toInt())}")
        }
        Log.WriteLine()
    }
}

class CustomBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        // Dump();
    }

    @Suppress("unused")
    private fun Dump() {
        Log.Write("Received Custom block:")
        for (i in 3 until Bytes.size - 1) {
            Log.Write(" ${hex2(Bytes[i].toInt())}")
        }

        Log.WriteLine()
    }
}

class AsciiDataBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        // Dump();
    }

    val MoreDataAvailable: Boolean get() = (Bytes[3].toInt() and 0xFF) > 0x7F

    override fun toString(): String {
        val sb = StringBuilder()
        for (b in Body) {
            sb.append((b.toInt() and 0x7F).toChar())
        }
        return sb.toString()
    }

    @Suppress("unused")
    private fun Dump() {
        Log.Write("Received Ascii data block: \"${toString()}\"")

        if (MoreDataAvailable) {
            Log.Write(" (More data available via ReadIdent)")
        }

        Log.WriteLine()
    }
}

class CodingWscBlock(bytes: MutableList<Byte>) : Block(bytes) {
    val SoftwareCoding: Int

    val WorkshopCode: Int

    init {
        val data = bytes.drop(4).map { it.toInt() and 0xFF }

        SoftwareCoding = (data[0] * 256 + data[1]) / 2
        var workshopCode = data[2] * 256 + data[3]

        // Workshop codes > 65535 overflow into the low bit of the software coding
        if ((data[1] and 1) == 1) {
            workshopCode += 65536
        }
        WorkshopCode = workshopCode
    }

    override fun toString(): String {
        return "Software Coding ${String.format(Locale.ROOT, "%05d", SoftwareCoding)}, " +
            "Workshop Code: ${String.format(Locale.ROOT, "%05d", WorkshopCode)}"
    }
}

class ActuatorTestResponseBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    /**
     * The raw 16-bit actuator id (the first two body bytes), or -1 if the body is
     * too short. Engine (EDC15/EDC16) actuator tests report ids in the shared VAG output-test
     * code scheme, so this lets the output-test map name them.
     */
    val Id: Int
        get() {
            val body = Body
            return if (body.size >= 2) ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF) else -1
        }

    val ActuatorName: String
        get() {
            val id = Utils.Dump(Body).trim()
            val name = _idToName[id]
            if (name != null) {
                return name
            }
            return id
        }

    private fun Dump() {
        Log.Write("Received \"Actuator Test Response\" block:")
        for (b in Body) {
            Log.Write(" ${hex2(b.toInt())}")
        }

        Log.WriteLine()
    }

    companion object {
        private val _idToName: Map<String, String> = hashMapOf(
            "02 96" to "Tachometer",
            "02 95" to "Coolant Temp Gauge",
            "02 98" to "Fuel Gauge",
            "02 97" to "Speedometer",
            "03 1E" to "Segment Test",
            "02 72" to "Glow Plug Warning",
            "02 F2" to "Coolant Temp Warning",
            "02 F3" to "Oil Pressure Warning",
            "01 F5" to "Oil Level Warning",
            "04 16" to "Brake Pad Warning",
            "04 3B" to "Low Washer Fluid Warning",
            "04 3A" to "Low Fuel Warning",
            "01 F6" to "Immobilizer Warning",
            "04 17" to "Brake Warning",
            "02 99" to "Seatbelt Warning",
            "02 9A" to "Gong",
            "03 FF" to "Chime",
            "04 AB" to "End",
        )
    }
}

class AdaptationResponseBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    val ChannelNumber: Int get() = Body[0].toInt() and 0xFF

    val ChannelValue: Int
        get() {
            val body = Body
            return ((body[1].toInt() and 0xFF) * 256 + (body[2].toInt() and 0xFF)) and 0xFFFF
        }

    private fun Dump() {
        Log.Write("Received \"Adaptation Response\" block:")
        for (b in Body) {
            Log.Write(" ${hex2(b.toInt())}")
        }

        Log.WriteLine()
    }
}

/** One KWP1281 fault code: 16-bit DTC + status byte (C# `struct FaultCode`). */
data class FaultCode(val Dtc: Int, val Status: Int) {
    override fun toString(): String {
        val status1 = Status and 0x7F
        val status2 = (Status shr 7) * 10
        return "${String.format(Locale.ROOT, "%05d", Dtc)} - " +
            "${String.format(Locale.ROOT, "%02d", status1)}-${String.format(Locale.ROOT, "%02d", status2)}"
    }

    companion object {
        val None = FaultCode(0xFFFF, 0x88)
    }
}

class FaultCodesBlock(bytes: MutableList<Byte>) : Block(bytes) {
    val FaultCodes: MutableList<FaultCode> = ArrayList()

    init {
        val data = Body.map { it.toInt() and 0xFF }
        var pos = 0

        while (true) {
            val code = data.subList(pos, minOf(pos + 3, data.size))
            if (code.isEmpty()) {
                break
            }

            val dtc = code[0] * 256 + code[1]
            val status = code[2]

            val faultCode = FaultCode(dtc, status)
            if (faultCode != FaultCode.None) {
                FaultCodes.add(faultCode)
            }

            pos += 3
        }
    }
}

class GroupReadResponseBlock(bytes: MutableList<Byte>) : Block(bytes) {
    val SensorValues: MutableList<SensorValue> = ArrayList()

    init {
        val bodyBytes = Body.map { it.toInt() and 0xFF }
        var pos = 0
        while (bodyBytes.size - pos > 2) {
            SensorValues.add(SensorValue(bodyBytes[pos], bodyBytes[pos + 1], bodyBytes[pos + 2]))
            pos += 3
        }

        if (bodyBytes.size - pos > 0) {
            throw IllegalStateException(
                "GroupReadResponseBlock body (${Utils.DumpBytes(Body)}) should be a multiple of 3 bytes long."
            )
        }
    }

    override fun toString(): String {
        val sb = StringBuilder()

        for (sensorValue in SensorValues) {
            if (sb.isNotEmpty()) {
                sb.append(" | ")
            }
            sb.append(sensorValue.toString())
        }

        return sb.toString()
    }
}

class GroupReadResponseWithTextBlock(bytes: MutableList<Byte>) : Block(bytes) {
    private var _text: List<String> = ArrayList()

    private val SubBlocks: MutableList<SubBlock> = ArrayList()

    init {
        val body = Body.toByteArray()
        var pos = 0
        while (body.size - pos > 2) {
            val blockType = body[pos].toInt() and 0xFF
            val data = body[pos + 1].toInt() and 0xFF
            val subBlockBodyLength = body[pos + 2].toInt() and 0xFF
            pos += 3

            if (body.size - pos < subBlockBodyLength) {
                throw IllegalStateException(
                    "GroupReadResponseWithTextBlock body (${Utils.DumpBytes(Body)}) contains extra bytes after sub-blocks."
                )
            }

            val subBlock = SubBlock(blockType, data, body.copyOfRange(pos, pos + subBlockBodyLength))
            pos += subBlockBodyLength

            SubBlocks.add(subBlock)

            if (subBlock.BlockType == 0x8D) {
                val text = asciiString(subBlock.Body, 0, subBlock.Body.size)
                _text = text.split(0x03.toChar())
            }
        }

        if (body.size - pos > 0) {
            throw IllegalStateException(
                "GroupReadResponseWithTextBlock body (${Utils.DumpBytes(Body)}) contains extra bytes after sub-blocks."
            )
        }
    }

    fun GetText(i: Int): String {
        if (i >= 0 && i < _text.size) {
            return "\"${_text[i]}\""
        }

        return i.toString()
    }

    override fun toString(): String {
        val sb = StringBuilder()

        for (subBlock in SubBlocks) {
            sb.append(subBlock.toString())
        }

        return sb.toString()
    }

    private class SubBlock(val BlockType: Int, val Data: Int, val Body: ByteArray) {
        override fun toString(): String {
            return when (BlockType) {
                0x8D ->
                    "(\$${hex2(BlockType)} \$${hex2(Data)} " +
                        "${asciiString(Body, 0, Body.size).replace(0x03.toChar(), '|')})"

                else -> "(\$${hex2(BlockType)} \$${hex2(Data)}${Utils.Dump(Body)})"
            }
        }
    }
}

class RawDataReadResponseBlock(bytes: MutableList<Byte>) : Block(bytes) {
    override fun toString(): String {
        return "Raw Data:${Utils.DumpDecimal(Body)}"
    }
}

class ReadEepromResponseBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    private fun Dump() {
        Log.Write("Received \"Read EEPROM Response\" block:")
        for (b in Body) {
            Log.Write(" ${hex2(b.toInt())}")
        }

        Log.WriteLine()
    }
}

class ReadRomEepromResponse(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    private fun Dump() {
        Log.Write("Received \"Read ROM/EEPROM Response\" block:")
        for (b in Body) {
            Log.Write(" ${hex2(b.toInt())}")
        }

        Log.WriteLine()
    }
}

class SecurityAccessMode2Block(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    private fun Dump() {
        Log.Write("Received \"Security Access Mode 2\" block:")
        for (b in Body) {
            Log.Write(" \$${hex2(b.toInt())}")
        }

        Log.WriteLine()
    }
}

class WriteEepromResponseBlock(bytes: MutableList<Byte>) : Block(bytes) {
    init {
        Dump()
    }

    private fun Dump() {
        Log.Write("Received \"Write EEPROM Response\" block:")
        for (b in Body) {
            Log.Write(" ${hex2(b.toInt())}")
        }

        Log.WriteLine()
    }
}
