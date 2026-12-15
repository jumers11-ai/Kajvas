package vagsuite.flash

import vagsuite.io.SerialTimeoutException
import vagsuite.util.hex2
import vagsuite.util.hex4
import java.io.Closeable
import java.util.Locale

/**
 * Manages a dialog with a VW controller using the KW1281 protocol (port of kw1281/KW1281Dialog.cs).
 * PORT: scalar `byte` values are Ints 0..255, `ushort` addresses are Ints 0..65535, `List<byte>` is
 * MutableList<Byte>.
 */
interface IKW1281Dialog {
    fun Connect(): ControllerInfo

    fun EndCommunication()

    fun SetDisconnected()

    fun Login(code: Int, workshopCode: Int): MutableList<Block>

    fun ReadIdent(): MutableList<ControllerIdent>

    /** Corresponds to VDS-Pro function 19 */
    fun ReadEeprom(address: Int, count: Int): MutableList<Byte>?

    fun WriteEeprom(address: Int, values: List<Byte>): Boolean

    /** KWP1281 title 0x0C: ROM/EPROM/EEPROM write (used by the MC9S12H256 clusters). */
    fun WriteRomEeprom(address: Int, values: List<Byte>): Boolean

    /** Corresponds to VDS-Pro functions 21 and 22 */
    fun ReadRomEeprom(address: Int, count: Int): MutableList<Byte>?

    /** Corresponds to VDS-Pro functions 20 and 25 */
    fun ReadRam(address: Int, count: Int): MutableList<Byte>?

    fun AdaptationRead(channelNumber: Int): Boolean

    fun AdaptationTest(channelNumber: Int, channelValue: Int): Boolean

    fun AdaptationSave(channelNumber: Int, channelValue: Int, workshopCode: Int): Boolean

    fun SendBlock(blockBytes: MutableList<Byte>)

    fun ReceiveBlocks(): MutableList<Block>

    fun ReadCcmRom(seg: Int, msb: Int, lsb: Int, count: Int): MutableList<Byte>?

    /** Keep the dialog alive by sending an ACK and receiving a response. */
    fun KeepAlive()

    fun ActuatorTest(value: Int): ActuatorTestResponseBlock?

    fun ReadFaultCodes(): MutableList<FaultCode>?

    /**
     * Clear all of the controllers fault codes.
     * @return Any remaining fault codes.
     */
    fun ClearFaultCodes(controllerAddress: Int): MutableList<FaultCode>?

    /**
     * Set the controller's software coding and workshop code.
     * @return True if successful.
     */
    fun SetSoftwareCoding(controllerAddress: Int, softwareCoding: Int, workshopCode: Int): Boolean

    /**
     * PORT: the C# version is interactive (Up/Down arrow changes the group, Q or any key quits, values are drawn
     * over the console line). Here [isStopRequested] replaces "Q pressed" -- when it is null a single group read is
     * performed and the call returns -- and every reading line is also handed to [onReading]. Group changing by
     * arrow keys is not available.
     */
    fun GroupRead(
        groupNumber: Int, useBasicSetting: Boolean = false,
        isStopRequested: (() -> Boolean)? = null, onReading: ((String) -> Unit)? = null
    ): Boolean

    fun ReadSecureImmoAccess(blockBytes: MutableList<Byte>): MutableList<Byte>

    val KwpCommon: IKwpCommon

    fun ReceiveBlock(): Block
}

class KW1281Dialog(override val KwpCommon: IKwpCommon) : IKW1281Dialog {
    override fun Connect(): ControllerInfo {
        _isConnected = true

        val blocks = ReceiveBlocks()

        var moreAvailable = blocks
            .filterIsInstance<AsciiDataBlock>()
            .any { it.MoreDataAvailable }

        if (moreAvailable) {
            val newlineBlock = GetNewlineBlock()

            do {
                Log.WriteLine("Sending ReadIdent block")

                SendBlock(byteList(BlockTitle.ReadIdent.value))

                val moreBlocks = ReceiveBlocks()

                moreAvailable = moreBlocks
                    .filterIsInstance<AsciiDataBlock>()
                    .any { it.MoreDataAvailable }

                blocks.addAll(moreBlocks)
                blocks.add(newlineBlock)
            } while (moreAvailable)
        }

        return ControllerInfo(blocks.filter { !it.IsAckNak })
    }

    private fun GetNewlineBlock(): AsciiDataBlock {
        val bytes = ArrayList<Byte>()
        bytes.addAll(byteList(0, 0, 0))
        for (c in System.lineSeparator()) {
            bytes.add(c.code.toByte())
        }
        bytes.add(0x03)

        return AsciiDataBlock(bytes)
    }

    override fun Login(code: Int, workshopCode: Int): MutableList<Block> {
        Log.WriteLine("Sending Login block")
        SendBlock(
            byteList(
                BlockTitle.Login.value,
                (code shr 8) and 0xFF,
                code and 0xFF,
                (workshopCode shr 16) and 0xFF,
                (workshopCode shr 8) and 0xFF,
                workshopCode and 0xFF
            )
        )

        return ReceiveBlocks()
    }

    override fun ReadIdent(): MutableList<ControllerIdent> {
        val idents = ArrayList<ControllerIdent>()
        var moreAvailable: Boolean
        do {
            Log.WriteLine("Sending ReadIdent block")

            SendBlock(byteList(BlockTitle.ReadIdent.value))

            val blocks = ReceiveBlocks()
            val ident = ControllerIdent(blocks.filter { !it.IsAckNak })
            idents.add(ident)

            moreAvailable = blocks
                .filterIsInstance<AsciiDataBlock>()
                .any { it.MoreDataAvailable }
        } while (moreAvailable)

        return idents
    }

    /**
     * Reads a range of bytes from the EEPROM.
     * @return The bytes or null if the bytes could not be read
     */
    override fun ReadEeprom(address: Int, count: Int): MutableList<Byte>? {
        Log.WriteLine("Sending ReadEeprom block (Address: \$${hex4(address)}, Count: \$${hex2(count)})")
        SendBlock(
            byteList(
                BlockTitle.ReadEeprom.value,
                count,
                (address shr 8) and 0xFF,
                address and 0xFF
            )
        )
        var blocks: List<Block> = ReceiveBlocks()

        if (blocks.size == 1 && blocks[0] is NakBlock) {
            // Permissions issue
            return null
        }

        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            throw IllegalStateException("ReadEeprom returned ${blocks.size} blocks instead of 1")
        }
        return blocks[0].Body
    }

    /**
     * Reads a range of bytes from the RAM.
     * @return The bytes or null if the bytes could not be read
     */
    override fun ReadRam(address: Int, count: Int): MutableList<Byte>? {
        Log.WriteLine("Sending ReadRam block (Address: \$${hex4(address)}, Count: \$${hex2(count)})")
        SendBlock(
            byteList(
                BlockTitle.ReadRam.value,
                count,
                (address shr 8) and 0xFF,
                address and 0xFF
            )
        )
        var blocks: List<Block> = ReceiveBlocks()

        if (blocks.size == 1 && blocks[0] is NakBlock) {
            // Permissions issue
            return null
        }

        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            throw IllegalStateException("ReadEeprom returned ${blocks.size} blocks instead of 1")
        }
        return blocks[0].Body
    }

    /**
     * Reads a range of bytes from the CCM ROM.
     * @param seg 0-15
     * @param msb 0-15
     * @param lsb 0-255
     * @param count 8(-12?)
     * @return The bytes or null if the bytes could not be read
     */
    override fun ReadCcmRom(seg: Int, msb: Int, lsb: Int, count: Int): MutableList<Byte>? {
        Log.WriteLine(
            "Sending ReadEeprom block (Address: \$${hex2(seg)}${hex2(msb)}${hex2(lsb)}, Count: \$${hex2(count)})"
        )
        val block = byteList(
            BlockTitle.ReadEeprom.value,
            count,
            msb,
            lsb,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            (seg shl 4) and 0xFF
        )
        Log.WriteLine("SEND ${Utils.Dump(block)}")
        SendBlock(block)
        var blocks: List<Block> = ReceiveBlocks()
        for (b in blocks) {
            Log.WriteLine("Received:${Utils.Dump(b.Bytes)}")
        }

        if (blocks.size == 1 && blocks[0] is NakBlock) {
            // Log.WriteLine($"RECV {Utils.Dump(blocks.First().Bytes)}");
            // Permissions issue
            return null
        }

        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            throw IllegalStateException("ReadEeprom returned ${blocks.size} blocks instead of 1")
        }
        return blocks[0].Body
    }

    override fun WriteEeprom(address: Int, values: List<Byte>): Boolean =
        WriteMemory(BlockTitle.WriteEeprom, address, values)

    override fun WriteRomEeprom(address: Int, values: List<Byte>): Boolean =
        WriteMemory(BlockTitle.WriteRomEeprom, address, values)

    private fun WriteMemory(title: BlockTitle, address: Int, values: List<Byte>): Boolean {
        Log.WriteLine("Sending $title block (Address: \$${hex4(address)}, Values: ${Utils.DumpBytes(values)}")

        val count = values.size and 0xFF
        val sendBody = byteList(
            title.value,
            count,
            (address shr 8) and 0xFF,
            address and 0xFF
        )
        sendBody.addAll(values)

        SendBlock(ArrayList(sendBody))
        var blocks: List<Block> = ReceiveBlocks()

        if (blocks.size == 1 && blocks[0] is NakBlock) {
            // Permissions issue
            Log.WriteLine("$title failed")
            return false
        }

        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            Log.WriteLine("$title returned ${blocks.size} blocks instead of 1")
            return false
        }

        val block = blocks[0]
        if (block !is WriteEepromResponseBlock) {
            Log.WriteLine("Expected WriteEepromResponseBlock but got ${block.javaClass.simpleName}")
            return false
        }

        if (block.Body != sendBody.drop(1).take(4)) {
            Log.WriteLine("WriteEepromResponseBlock body does not match the write block")
            return false
        }

        return true
    }

    override fun ReadRomEeprom(address: Int, count: Int): MutableList<Byte>? {
        Log.WriteLine("Sending ReadRomEeprom block (Address: \$${hex4(address)}, Count: \$${hex2(count)})")
        SendBlock(
            byteList(
                BlockTitle.ReadRomEeprom.value,
                count,
                (address shr 8) and 0xFF,
                address and 0xFF
            )
        )
        var blocks: List<Block> = ReceiveBlocks()

        if (blocks.size == 1 && blocks[0] is NakBlock) {
            // Permissions issue
            return null
        }

        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            throw IllegalStateException("ReadRomEeprom returned ${blocks.size} blocks instead of 1")
        }
        return blocks[0].Body
    }

    override fun EndCommunication() {
        if (_isConnected) {
            Log.WriteLine("Sending EndCommunication block")
            SendBlock(byteList(BlockTitle.End.value))
            _isConnected = false
        }
    }

    override fun SetDisconnected() {
        _isConnected = false
        _blockCounter = null
    }

    override fun SendBlock(blockBytes: MutableList<Byte>) {
        Thread.sleep(25) // For better support of 4D0919035AJ

        val blockLength = (blockBytes.size + 2) and 0xFF

        blockBytes.add(0, _blockCounter!!.toByte())
        _blockCounter = (_blockCounter!! + 1) and 0xFF

        blockBytes.add(0, blockLength.toByte())

        Thread.sleep(TimeInterval.R6.toLong())

        for (b in blockBytes) {
            WriteByteAndReadAck(b.toInt() and 0xFF)
            Thread.sleep(TimeInterval.R6.toLong())
        }

        KwpCommon.WriteByte(0x03) // Block end, does not get ACK'd
    }

    override fun ReceiveBlocks(): MutableList<Block> {
        val blocks = ArrayList<Block>()

        try {
            while (true) {
                val block = ReceiveBlock()
                blocks.add(block) // TODO: Maybe don't add the block if it's an Ack
                if (block is AckBlock || block is NakBlock) {
                    break
                }
                SendAckBlock()
            }
        } catch (ex: Exception) {
            Log.WriteLine("Error receiving blocks: ${ex.message}")
            if (blocks.size > 0) {
                Log.WriteLine("Blocks received:")
                for (block in blocks) {
                    Log.WriteLine("Block: ${Utils.DumpBytes(block.Bytes)}")
                }
            }
            throw ex
        }

        return blocks
    }

    private fun WriteByteAndReadAck(b: Int) {
        KwpCommon.WriteByte(b)
        KwpCommon.ReadComplement(b)
    }

    override fun ReceiveBlock(): Block {
        val blockBytes = ArrayList<Byte>()

        try {
            val blockLength = ReadAndAckByteFirst()
            blockBytes.add(blockLength.toByte())

            val blockCounter = ReadBlockCounter()
            blockBytes.add(blockCounter.toByte())

            val blockTitle = ReadAndAckByte()
            blockBytes.add(blockTitle.toByte())

            for (i in 0 until blockLength - 3) {
                val b = ReadAndAckByte()
                blockBytes.add(b.toByte())
            }

            val blockEnd = KwpCommon.ReadByte()
            blockBytes.add(blockEnd.toByte())
            if (blockEnd != 0x03) {
                throw IllegalStateException(
                    "Received block end \$${hex2(blockEnd)} but expected \$03. Block bytes: ${Utils.Dump(blockBytes)}"
                )
            }

            return when (blockTitle) {
                BlockTitle.ACK.value -> AckBlock(blockBytes)
                BlockTitle.GroupReadResponseWithText.value -> GroupReadResponseWithTextBlock(blockBytes)
                BlockTitle.ActuatorTestResponse.value -> ActuatorTestResponseBlock(blockBytes)
                BlockTitle.AsciiData.value ->
                    if (blockBytes[3].toInt() == 0x00) CodingWscBlock(blockBytes) else AsciiDataBlock(blockBytes)
                BlockTitle.Custom.value -> CustomBlock(blockBytes)
                BlockTitle.NAK.value -> NakBlock(blockBytes)
                BlockTitle.ReadEepromResponse.value -> ReadEepromResponseBlock(blockBytes)
                BlockTitle.FaultCodesResponse.value -> FaultCodesBlock(blockBytes)
                BlockTitle.ReadRomEepromResponse.value -> ReadRomEepromResponse(blockBytes)
                BlockTitle.WriteEepromResponse.value -> WriteEepromResponseBlock(blockBytes)
                BlockTitle.AdaptationResponse.value -> AdaptationResponseBlock(blockBytes)
                BlockTitle.GroupReadResponse.value -> GroupReadResponseBlock(blockBytes)
                BlockTitle.RawDataReadResponse.value -> RawDataReadResponseBlock(blockBytes)
                BlockTitle.SecurityAccessMode2.value -> SecurityAccessMode2Block(blockBytes)
                else -> UnknownBlock(blockBytes)
            }
        } catch (ex: Exception) {
            Log.WriteLine("Error receiving block: ${ex.message}")
            Log.WriteLine("Partial block: ${Utils.DumpBytes(blockBytes)}")
            if (ex is SerialTimeoutException) {
                Log.WriteLine("Read timeout: ${KwpCommon.Interface.readTimeout}")
                Log.WriteLine("Write timeout: ${KwpCommon.Interface.writeTimeout}")
            }
            throw ex
        }
    }

    private fun SendAckBlock() {
        val blockBytes = byteList(BlockTitle.ACK.value)
        SendBlock(blockBytes)
    }

    private fun ReadBlockCounter(): Int {
        val blockCounter = ReadAndAckByte()
        if (_blockCounter == null) {
            // First block
            _blockCounter = blockCounter
        } else if (blockCounter != _blockCounter) {
            throw IllegalStateException(
                "Received block counter \$${hex2(blockCounter)} but expected \$${hex2(_blockCounter!!)}"
            )
        }
        _blockCounter = (_blockCounter!! + 1) and 0xFF
        return blockCounter
    }

    private fun ReadAndAckByte(): Int {
        val b = KwpCommon.ReadByte()
        Thread.sleep(TimeInterval.R6.toLong())
        val complement = b.inv() and 0xFF
        KwpCommon.WriteByte(complement)
        return b
    }

    /** https://github.com/gmenounos/kw1281test/issues/93 */
    private fun ReadAndAckByteFirst(count: Int = 0): Int {
        if (count > 5) {
            throw IllegalStateException(
                "Cannot sync with $count repeated attempts."
            )
        }
        val b = KwpCommon.ReadByte()
        if (b == 0x55) {
            @Suppress("UNUSED_VARIABLE")
            val keywordLsb = KwpCommon.ReadByte()
            val keywordMsb = KwpCommon.ReadByte()
            val complement = keywordMsb.inv() and 0xFF
            BusyWait.Delay(25)
            KwpCommon.WriteByte(complement)
            Log.WriteLine("Warning. Sync repeated.")
            return ReadAndAckByteFirst(count)
        } else {
            Thread.sleep(TimeInterval.R6.toLong())
            val complement = b.inv() and 0xFF
            KwpCommon.WriteByte(complement)
            return b
        }
    }

    override fun KeepAlive() {
        SendAckBlock()
        val block = ReceiveBlock()
        if (block !is AckBlock) {
            throw IllegalStateException(
                "Received 0x${hex2(block.Title)} block but expected ACK"
            )
        }
    }

    override fun ActuatorTest(value: Int): ActuatorTestResponseBlock? {
        Log.WriteLine("Sending actuator test 0x${hex2(value)} block")
        SendBlock(
            byteList(
                BlockTitle.ActuatorTest.value,
                value
            )
        )

        var blocks: List<Block> = ReceiveBlocks()
        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            Log.WriteLine("ActuatorTest returned ${blocks.size} blocks instead of 1")
            return null
        }

        val block = blocks[0]
        if (block !is ActuatorTestResponseBlock) {
            Log.WriteLine("Expected ActuatorTestResponseBlock but got ${block.javaClass.simpleName}")
            return null
        }

        return block
    }

    override fun ReadFaultCodes(): MutableList<FaultCode>? {
        Log.WriteLine("Sending ReadFaultCodes block")
        SendBlock(byteList(BlockTitle.FaultCodesRead.value))

        var blocks: List<Block> = ReceiveBlocks()
        blocks = blocks.filter { !it.IsAckNak }

        val faultCodes = ArrayList<FaultCode>()
        for (block in blocks) {
            if (block !is FaultCodesBlock) {
                Log.WriteLine("Expected FaultCodesBlock but got ${block.javaClass.simpleName}")
                return null
            }

            faultCodes.addAll(block.FaultCodes)
        }

        return faultCodes
    }

    override fun ClearFaultCodes(controllerAddress: Int): MutableList<FaultCode>? {
        Log.WriteLine("Sending ClearFaultCodes block")
        SendBlock(byteList(BlockTitle.FaultCodesDelete.value))

        var blocks: List<Block> = ReceiveBlocks()
        blocks = blocks.filter { !it.IsAckNak }

        val faultCodes = ArrayList<FaultCode>()
        for (block in blocks) {
            if (block !is FaultCodesBlock) {
                Log.WriteLine("Expected FaultCodesBlock but got ${block.javaClass.simpleName}")
                return null
            }

            faultCodes.addAll(block.FaultCodes)
        }

        return faultCodes
    }

    override fun SetSoftwareCoding(controllerAddress: Int, softwareCoding: Int, workshopCode: Int): Boolean {
        // Workshop codes > 65535 overflow into the low bit of the software coding
        val bytes = byteList(
            BlockTitle.SoftwareCoding.value,
            ((softwareCoding * 2) / 256) and 0xFF,
            ((softwareCoding * 2) % 256) and 0xFF,
            ((workshopCode and 65535) / 256) and 0xFF,
            (workshopCode % 256) and 0xFF
        )

        if (workshopCode > 65535) {
            bytes[2] = (bytes[2] + 1).toByte()
        }

        Log.WriteLine("Sending SoftwareCoding block")
        SendBlock(bytes)

        val blocks = ReceiveBlocks()
        if (blocks.size == 1 && blocks[0] is NakBlock) {
            return false
        }

        val controllerInfo = ControllerInfo(blocks.filter { !it.IsAckNak })
        return controllerInfo.SoftwareCoding == softwareCoding &&
            controllerInfo.WorkshopCode == workshopCode
    }

    override fun AdaptationRead(channelNumber: Int): Boolean {
        val bytes = byteList(
            BlockTitle.AdaptationRead.value,
            channelNumber
        )

        Log.WriteLine("Sending AdaptationRead block")
        SendBlock(bytes)

        return ReceiveAdaptationBlock()
    }

    override fun AdaptationTest(channelNumber: Int, channelValue: Int): Boolean {
        val bytes = byteList(
            BlockTitle.AdaptationTest.value,
            channelNumber,
            (channelValue / 256) and 0xFF,
            (channelValue % 256) and 0xFF
        )

        Log.WriteLine("Sending AdaptationTest block")
        SendBlock(bytes)

        return ReceiveAdaptationBlock()
    }

    override fun AdaptationSave(channelNumber: Int, channelValue: Int, workshopCode: Int): Boolean {
        val bytes = byteList(
            BlockTitle.AdaptationSave.value,
            channelNumber,
            (channelValue / 256) and 0xFF,
            (channelValue % 256) and 0xFF,
            (workshopCode shr 16) and 0xFF,
            (workshopCode shr 8) and 0xFF,
            workshopCode and 0xFF
        )

        Log.WriteLine("Sending AdaptationSave block")
        SendBlock(bytes)

        return ReceiveAdaptationBlock()
    }

    private fun ReceiveAdaptationBlock(): Boolean {
        val responseBlock = ReceiveBlock()
        if (responseBlock is NakBlock) {
            Log.WriteLine("Received a NAK.")
            return false
        }

        if (responseBlock !is AdaptationResponseBlock) {
            Log.WriteLine("Expected an Adaptation response block but received a \$${hex2(responseBlock.Title)} block.")
            return false
        }

        Log.WriteLine("Adaptation value: ${responseBlock.ChannelValue}")

        return true
    }

    override fun GroupRead(
        groupNumber: Int, useBasicSetting: Boolean,
        isStopRequested: (() -> Boolean)?, onReading: ((String) -> Unit)?
    ): Boolean {
        var group = groupNumber and 0xFF
        if (group == 0) {
            return RawDataRead(useBasicSetting, isStopRequested, onReading)
        }

        if (useBasicSetting) {
            Log.WriteLine("Sending Basic Setting Read blocks...")
        } else {
            Log.WriteLine("Sending Group Read blocks...")
        }

        var textBlock: GroupReadResponseWithTextBlock? = null

        // PORT: C# printed "[Up arrow | Down arrow | Q to quit]" and polled Console.KeyAvailable/ReadKey here;
        // [isStopRequested] stands in for the Q key (null => one pass only).
        while (true) {
            if (isStopRequested?.invoke() == true) {
                break
            }

            val bytes = byteList(
                if (useBasicSetting) BlockTitle.BasicSettingRead.value else BlockTitle.GroupRead.value,
                group
            )
            SendBlock(bytes)

            val responseBlock = ReceiveBlock()
            if (responseBlock is NakBlock) {
                Overlay("Group ${String.format(Locale.ROOT, "%03d", group)}: Not Available", onReading)
            } else if (responseBlock is GroupReadResponseWithTextBlock) {
                Log.WriteLine("$responseBlock", LogDest.File)
                textBlock = responseBlock
            } else if (responseBlock is GroupReadResponseBlock) {
                Overlay("Group ${String.format(Locale.ROOT, "%03d", group)}: $responseBlock", onReading)
            } else if (responseBlock is RawDataReadResponseBlock) {
                val rawBody = responseBlock.Body
                if (textBlock != null && rawBody.size > 0) {
                    val sb = StringBuilder("Group ${String.format(Locale.ROOT, "%03d", group)}: ")
                    sb.append(textBlock.GetText(rawBody[0].toInt() and 0xFF))
                    sb.append(Utils.DumpDecimal(rawBody.drop(1)))
                    Overlay(sb.toString(), onReading)
                } else {
                    Overlay("Group ${String.format(Locale.ROOT, "%03d", group)}: $responseBlock", onReading)
                }
            } else {
                Log.WriteLine("Expected a Group Reading response block but received a \$${hex2(responseBlock.Title)} block.")
                return false
            }

            if (isStopRequested == null) {
                break
            }
        }
        Log.WriteLine(LogDest.Console)

        return true
    }

    private fun RawDataRead(
        useBasicSetting: Boolean, isStopRequested: (() -> Boolean)?, onReading: ((String) -> Unit)?
    ): Boolean {
        if (useBasicSetting) {
            Log.WriteLine("Sending Basic Setting Raw Data Read block")
        } else {
            Log.WriteLine("Sending Raw Data Read block")
        }

        // PORT: C# looped `while (!Console.KeyAvailable)`; here until [isStopRequested] (null => one pass only).
        while (isStopRequested?.invoke() != true) {
            val bytes = byteList(
                if (useBasicSetting) BlockTitle.BasicSettingRawDataRead.value else BlockTitle.RawDataRead.value
            )
            SendBlock(bytes)

            val responseBlock = ReceiveBlock()

            if (responseBlock !is RawDataReadResponseBlock) {
                Log.WriteLine("Expected a Raw Data Read response block but received a \$${hex2(responseBlock.Title)} block.")
                return false
            }

            Overlay(responseBlock.toString(), onReading)

            if (isStopRequested == null) {
                break
            }
        }
        Log.WriteLine(LogDest.Console)

        return true
    }

    override fun ReadSecureImmoAccess(blockBytes: MutableList<Byte>): MutableList<Byte> {
        blockBytes.add(0, BlockTitle.SecurityImmoAccess1.value.toByte())

        Log.WriteLine("Sending ReadSecureImmoAccess block: ${Utils.DumpBytes(blockBytes)}")

        SendBlock(blockBytes)
        var blocks: List<Block> = ReceiveBlocks()

        if (blocks.size == 1 && blocks[0] is NakBlock) {
            return ArrayList()
        }

        blocks = blocks.filter { !it.IsAckNak }
        if (blocks.size != 1) {
            throw IllegalStateException("ReadRomEeprom returned ${blocks.size} blocks instead of 1")
        }
        return blocks[0].Body
    }

    /**
     * Show a reading: the C# erased the current console line and replaced it with the message (console) and wrote
     * it to the log file. PORT: the message goes to the log as one line and to [onReading].
     */
    private fun Overlay(message: String, onReading: ((String) -> Unit)?) {
        Log.WriteLine(message)
        onReading?.invoke(message)
    }

    private object TimeInterval {
        /**
         * Time to wait in milliseconds after receiving a byte from the ECU before sending the next byte.
         * Valid range: 1-50ms (according to SAE J2818)
         */
        const val R6 = 2
    }

    private var _isConnected: Boolean = false

    private var _blockCounter: Int? = null

    private fun byteList(vararg values: Int): MutableList<Byte> {
        val list = ArrayList<Byte>(values.size)
        for (v in values) list.add(v.toByte())
        return list
    }
}

/**
 * Used for commands such as ActuatorTest which need to be kept alive with ACKs while waiting
 * for user input.
 */
class KW1281KeepAlive(private val _kw1281Dialog: IKW1281Dialog) : Closeable {
    @Volatile
    private var _cancel = false
    private var _keepAliveTask: Thread? = null
    private var _keepAliveFailure: Throwable? = null

    fun ActuatorTest(value: Int): ActuatorTestResponseBlock? {
        Pause()
        val result = _kw1281Dialog.ActuatorTest(value)
        Resume()
        return result
    }

    fun Dispose() {
        Pause()
    }

    override fun close() {
        Dispose()
    }

    private fun Pause() {
        _cancel = true
        val task = _keepAliveTask
        if (task != null) {
            task.join()
            // C# Task.Wait() rethrows a failure of the keep-alive loop
            val failure = _keepAliveFailure
            if (failure != null) {
                _keepAliveFailure = null
                throw failure
            }
        }
    }

    private fun Resume() {
        val t = Thread {
            try {
                KeepAlive()
            } catch (e: Throwable) {
                _keepAliveFailure = e
            }
        }
        t.isDaemon = true
        _keepAliveTask = t
        t.start()
    }

    private fun KeepAlive() {
        _cancel = false
        while (!_cancel) {
            _kw1281Dialog.KeepAlive()
            Log.Write(".", LogDest.Console)
        }
    }
}
