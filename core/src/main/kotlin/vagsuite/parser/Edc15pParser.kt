package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*

/**
 * Port of EDC15PFileParser.cs, split over several Kotlin files that all extend this class:
 *   Edc15pParser.kt          (this file)  -- main flow, map detection (C# lines 1-255 and 5979-end)   [AGENT A]
 *   Edc15pFinders.kt                      -- FindSVBL / VCDS diag limits / SVRL / BIP / mrw (lines 256-1210)  [AGENT B]
 *   Edc15pNamer1..4.kt                    -- NameKnownMaps loop body, in 4 parts (lines 1217-5975)     [AGENTS C1..C4]
 *
 * The signatures of the `internal` members below are a CONTRACT shared with the other files.
 */
class Edc15pParser : IEdcFileParser() {

    /**
     * PORT: C# kept these three in the globals Tools.Instance.m_codeBlock5ID/6ID/7ID (written by VerifyCodeBlocks).
     * They are not read anywhere in the EDC15P parser; kept here for information.
     */
    var codeBlock5ID: Int = 0
        internal set
    var codeBlock6ID: Int = 0
        internal set
    var codeBlock7ID: Int = 0
        internal set

    // ---------------------------------------------------------------- public API

    override fun extractInfo(allBytes: ByteArray): String {
        // assume info will be @ 0x53452 12 bytes
        var retval = ""
        try {
            val partnumberAddress = Tools.findSequence(allBytes, 0, EDC_MARKER, Tools.fullMask(5))
            if (partnumberAddress > 0) {
                retval = BoschNumbers.csTrim(BoschNumbers.asciiStrict(allBytes, partnumberAddress - 8, 12))
            }
        } catch (e: Exception) {
        }
        return retval
    }

    override fun extractPartnumber(allBytes: ByteArray): String {
        // assume info will be @ 0x53446 12 bytes
        var retval = ""
        try {
            val partnumberAddress = Tools.findSequence(allBytes, 0, EDC_MARKER, Tools.fullMask(5))
            if (partnumberAddress > 0) {
                retval = BoschNumbers.csTrim(BoschNumbers.asciiStrict(allBytes, partnumberAddress - 20, 12))
            }
        } catch (e: Exception) {
        }
        return retval
    }

    override fun extractSoftwareNumber(allBytes: ByteArray): String {
        var retval = ""
        try {
            val partnumberAddress = Tools.findSequence(allBytes, 0, EDC_MARKER, Tools.fullMask(5))
            if (partnumberAddress > 0) {
                retval = BoschNumbers.csTrim(BoschNumbers.asciiStrict(allBytes, partnumberAddress + 5, 8))
                retval = retval.replace(" ", "")
            }
        } catch (e: Exception) {
        }
        return retval
    }

    override fun extractBoschPartnumber(allBytes: ByteArray): String {
        // C# returned Tools.Instance.ExtractBoschPartnumber(allBytes) immediately (the code after it was unreachable).
        return BoschNumbers.extractBoschPartnumber(allBytes)
    }

    /**
     * C#: parseFile(filename, out newCodeBlocks, out newAxisHelpers). PORT: gets the image bytes instead of reading the file;
     * the two out lists are returned in [ParseResult].
     */
    override fun parseFile(allBytes: ByteArray, filename: String): ParseResult {
        val newCodeBlocks = ArrayList<CodeBlock>()
        val newSymbols = SymbolCollection()
        val newAxisHelpers = ArrayList<AxisHelper>()
        // C# computed boschnumber / softwareNumber / a partNumberConverter here but never used them.

        verifyCodeBlocks(allBytes, newSymbols, newCodeBlocks)

        val len2SkipHolder = IntArray(1)
        var t = 0
        while (t < allBytes.size - 1) {
            len2SkipHolder[0] = 0
            if (checkMap(t, allBytes, newSymbols, newCodeBlocks, len2SkipHolder)) {
                var len2skip = len2SkipHolder[0]
                if (len2skip > 2) len2skip -= 2 // make sure we don't miss maps
                if ((len2skip % 2) > 0) len2skip -= 1
                if (len2skip < 0) len2skip = 0
                t += len2skip
            }
            t += 2
        }

        newSymbols.SortColumn = "Flash_start_address"
        newSymbols.SortingOrder = GenericComparer.SortOrder.Ascending
        newSymbols.Sort()
        nameKnownMaps(allBytes, newSymbols, newCodeBlocks)

        buildAxisIDList(newSymbols, newAxisHelpers)
        matchAxis(newSymbols, newAxisHelpers)

        removeNonSymbols(newSymbols, newCodeBlocks)
        findSVBL(allBytes, filename, newSymbols, newCodeBlocks)
        findVCDSDiagLimits(allBytes, filename, newSymbols, newCodeBlocks)
        findMiscMaps(allBytes, filename, newSymbols, newCodeBlocks)
        for (sh in newSymbols) {
            sh.Description = SymbolTranslator.translateSymbolToHelpText(sh.Varname)
        }
        // check for must have maps... if there are maps missing, report it
        return ParseResult(newSymbols, newCodeBlocks, newAxisHelpers)
    }

    /**
     * Calls the NameKnownMaps parts in order (see CONTRACT.md "NameKnownMaps split").
     * C# created an (unused) SymbolAxesTranslator and kept `boosttagetmaploc` / `eb96CylHeadPresent` as locals; both
     * locals live in [NameCtx] now.
     */
    override fun nameKnownMaps(allBytes: ByteArray, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>) {
        val ctx = NameCtx()
        for (sh in newSymbols) {
            @Suppress("UNUSED_VARIABLE")
            val matched = nameKnownMapsPart1(sh, ctx, allBytes, newSymbols, newCodeBlocks) ||
                nameKnownMapsPart2(sh, ctx, allBytes, newSymbols, newCodeBlocks) ||
                nameKnownMapsPart3(sh, ctx, allBytes, newSymbols, newCodeBlocks) ||
                nameKnownMapsPart4(sh, ctx, allBytes, newSymbols, newCodeBlocks)
        }
    }

    internal fun matchAxis(newSymbols: SymbolCollection, newAxisHelpers: List<AxisHelper>) {
        for (sh in newSymbols) {
            if (!sh.YaxisAssigned) {
                for (ah in newAxisHelpers) {
                    if (sh.X_axis_ID == ah.AxisID) {
                        sh.Y_axis_descr = ah.Description
                        sh.YaxisUnits = ah.Units ?: ""
                        sh.Y_axis_offset = ah.Offset
                        sh.Y_axis_correction = ah.Correction
                        break
                    }
                }
            }
            if (!sh.XaxisAssigned) {
                for (ah in newAxisHelpers) {
                    if (sh.Y_axis_ID == ah.AxisID) {
                        sh.X_axis_descr = ah.Description
                        sh.XaxisUnits = ah.Units ?: ""
                        sh.X_axis_offset = ah.Offset
                        sh.X_axis_correction = ah.Correction
                        break
                    }
                }
            }
        }
    }

    internal fun buildAxisIDList(newSymbols: SymbolCollection, newAxisHelpers: MutableList<AxisHelper>) {
        for (sh in newSymbols) {
            if (!sh.Varname.startsWith("2D") && !sh.Varname.startsWith("3D")) {
                addToAxisCollection(newAxisHelpers, sh.Y_axis_ID, sh.X_axis_descr, sh.XaxisUnits, sh.X_axis_correction, sh.X_axis_offset)
                addToAxisCollection(newAxisHelpers, sh.X_axis_ID, sh.Y_axis_descr, sh.YaxisUnits, sh.Y_axis_correction, sh.Y_axis_offset)
            }
        }
    }

    internal fun addToAxisCollection(
        newAxisHelpers: MutableList<AxisHelper>, id: Int, descr: String, units: String, correction: Double, offset: Double,
    ) {
        if (id == 0) return
        for (ah in newAxisHelpers) {
            if (ah.AxisID == id) return
        }
        val ahnew = AxisHelper()
        ahnew.AxisID = id
        ahnew.Description = descr
        ahnew.Units = units
        ahnew.Correction = correction
        ahnew.Offset = offset
        newAxisHelpers.add(ahnew)
    }

    internal fun removeNonSymbols(newSymbols: SymbolCollection, newCodeBlocks: List<CodeBlock>) {
        if (newCodeBlocks.size > 0) {
            for (sh in newSymbols) {
                if (sh.CodeBlock == 0 && (sh.Varname.startsWith("2D") || sh.Varname.startsWith("3D"))) {
                    sh.Subcategory = "Zero codeblock stuff"
                }
            }
        }
    }

    /** C#: FindSVBL (calls findSVBLSequenceOne then, if that fails, findSVBLSequenceTwo -- those live in Edc15pFinders.kt). */
    override fun findSVBL(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>) {
        if (!findSVBLSequenceOne(allBytes, filename, newSymbols, newCodeBlocks)) {
            findSVBLSequenceTwo(allBytes, filename, newSymbols, newCodeBlocks)
        }
    }

    fun findVCDSDiagLimits(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>) {
        findVCDSIQDiag1(allBytes, filename, newSymbols, newCodeBlocks)
    }

    fun findMiscMaps(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>) {
        findSVRLSequence(allBytes, filename, newSymbols, newCodeBlocks)
        //FindPIDmaps(allBytes, filename, newSymbols, newCodeBlocks);
        findBIPline(allBytes, filename, newSymbols, newCodeBlocks)
        //Findmrwmaps1(allBytes, filename, newSymbols, newCodeBlocks);
        findmrwmaps2(allBytes, filename, newSymbols, newCodeBlocks)
    }

    // ---------------------------------------------------------------- helpers used by B and C1..C4

    internal fun determineNumberByFlashBank(address: Long, currBlocks: List<CodeBlock>): String {
        for (cb in currBlocks) {
            if (cb.StartAddress <= address && cb.EndAddress >= address) {
                if (cb.BlockGearboxType == GearboxType.Automatic) {
                    return "codeblock " + cb.CodeID.toString() + ", automatic"
                } else if (cb.CodeID == 2) return "codeblock " + cb.CodeID.toString() + ", manual"
                else if (cb.CodeID == 3) return "codeblock " + cb.CodeID.toString() + ", 4x4"
                return "codeblock " + cb.CodeID.toString()
            }
        }
        val bankNumber = address / 0x10000
        return "flashbank $bankNumber"
    }

    internal fun determineCodeBlockByByAddress(address: Long, currBlocks: List<CodeBlock>): Int {
        for (cb in currBlocks) {
            if (cb.StartAddress <= address && cb.EndAddress >= address) {
                return cb.CodeID
            }
        }
        return 0
    }

    internal fun mapSelectorIndexEmpty(sh: SymbolHelper): Boolean {
        var retval = true
        // C#: `sh.MapSelector != null` is always true (SymbolHelper creates one); MapIndexes may be null -> NullReferenceException there too.
        for (iTest in sh.MapSelector.MapIndexes!!) {
            if (iTest != 0) retval = false
        }
        return retval
    }

    internal fun getMaxAxisValue(allBytes: ByteArray, sh: SymbolHelper, axisIdent: AxisIdent): Int {
        var retval = 0
        if (axisIdent == AxisIdent.X_Axis) {
            //read x axis values
            var offset = sh.X_axis_address
            for (i in 0 until sh.X_axis_length) {
                val v = allBytes.u8(offset) + allBytes.u8(offset + 1) * 256
                if (v > retval) retval = v
                offset += 2
            }
        } else if (axisIdent == AxisIdent.Y_Axis) {
            //read x axis values
            var offset = sh.Y_axis_address
            for (i in 0 until sh.Y_axis_length) {
                val v = allBytes.u8(offset) + allBytes.u8(offset + 1) * 256
                if (v > retval) retval = v
                offset += 2
            }
        }
        return retval
    }

    internal fun isValidTemperatureAxis(allBytes: ByteArray, sh: SymbolHelper, axisIdent: AxisIdent): Boolean {
        var retval = true
        if (axisIdent == AxisIdent.X_Axis) {
            //read x axis values
            var offset = sh.X_axis_address
            for (i in 0 until sh.X_axis_length) {
                val v = allBytes.u8(offset) + allBytes.u8(offset + 1) * 256
                val tempVal = (v.toDouble() * 0.1) - 273.1
                if (tempVal < -80 || tempVal > 200) retval = false
                offset += 2
            }
        } else if (axisIdent == AxisIdent.Y_Axis) {
            //read x axis values
            var offset = sh.Y_axis_address
            for (i in 0 until sh.Y_axis_length) {
                val v = allBytes.u8(offset) + allBytes.u8(offset + 1) * 256
                val tempVal = (v.toDouble() * 0.1) - 273.1
                if (tempVal < -80 || tempVal > 200) retval = false
                offset += 2
            }
        }
        return retval
    }

    internal fun isValidVoltageAxis(allBytes: ByteArray, sh: SymbolHelper, axisIdent: AxisIdent): Boolean {
        var retval = true
        if (axisIdent == AxisIdent.X_Axis) {
            //read x axis values
            var offset = sh.X_axis_address
            for (i in 0 until sh.X_axis_length) {
                val v = allBytes.u8(offset) + allBytes.u8(offset + 1) * 256
                val tempVal = (v.toDouble() * 4.887585532747)
                if (tempVal < 10 || tempVal > 5500) retval = false
                offset += 2
            }
        } else if (axisIdent == AxisIdent.Y_Axis) {
            //read x axis values
            var offset = sh.Y_axis_address
            for (i in 0 until sh.Y_axis_length) {
                val v = allBytes.u8(offset) + allBytes.u8(offset + 1) * 256
                val tempVal = (v.toDouble() * 4.887585532747)
                if (tempVal < 10 || tempVal > 5500) retval = false
                offset += 2
            }
        }
        return retval
    }

    internal fun getTemperatureDurRange(index: Int): Double {
        val retval = 0.0
        return retval
    }

    //SOI is selected on coolant temperature!
    internal fun getTemperatureSOIRange(sh: MapSelector, index: Int): Double {
        var retval = index.toDouble()
        val md = sh.MapData
        if (md != null) {
            if (md.size > index) {
                retval = (md[index].toDouble() * 0.1) - 273.1
            }
        }
        return Math.rint(retval) // C#: Math.Round(retval, 0) = banker's rounding
    }

    internal fun mapContainsNegativeValues(allBytes: ByteArray, sh: SymbolHelper): Boolean {
        var i = 0
        while (i < sh.Length) {
            val p = (sh.Flash_start_address + i).toInt()
            val currval = allBytes.u8(p + 1) * 256 + allBytes.u8(p)
            if (currval > 0xF000) return true
            i += 2
        }
        return false
    }

    /** PORT: the C# `debug` flag only printed to the console; it is accepted and ignored. */
    internal fun getMapNameCountForCodeBlock(varName: String, codeBlock: Int, newSymbols: SymbolCollection, debug: Boolean): Int {
        var count = 0
        for (sh in newSymbols) {
            if (sh.Varname.startsWith(varName) && sh.CodeBlock == codeBlock) {
                count++
            }
        }
        count++
        return count
    }

    // ---------------------------------------------------------------- code blocks

    internal fun checkCodeBlock(offset: Int, allBytes: ByteArray, newSymbols: SymbolCollection, newCodeBlocks: List<CodeBlock>): Int {
        var codeBlockID = 0
        try {
            val endOfTable = allBytes.u8(offset + 0x01000) + allBytes.u8(offset + 0x01001) * 256 + offset
            //sth wrong here with File 019AQ (ARL)
            val codeBlockAddress = allBytes.u8(offset + 0x01002) + allBytes.u8(offset + 0x01003) * 256 + offset
            if (endOfTable == offset + 0xC3C3) return 0
            codeBlockID = allBytes.u8(codeBlockAddress) + allBytes.u8(codeBlockAddress + 1) * 256
            //Why do we need line obove?
            //codeBlockID = Convert.ToInt32(allBytes[codeBlockAddress]);

            for (cb in newCodeBlocks) {
                if (cb.StartAddress <= codeBlockAddress && cb.EndAddress >= codeBlockAddress) {
                    cb.CodeID = codeBlockID
                    cb.AddressID = codeBlockAddress
                }
            }
        } catch (e: Exception) {
        }
        return codeBlockID
    }

    internal fun verifyCodeBlocks(allBytes: ByteArray, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>) {
        //000001=automatic,000002=manual,000003=4wd ????
        codeBlock5ID = 0
        codeBlock6ID = 0
        codeBlock7ID = 0
        var found = true
        var offset = 0
        val defaultCodeBlockLength = 0x10000
        var currentCodeBlockLength = 0
        var prevCodeBlockStart = 0
        while (found) {
            val codeBlockAddress = Tools.findSequence(
                allBytes, offset,
                bytesOf(0xC1, 0x02, 0x00, 0x68, 0x00, 0x25, 0x03, 0x00, 0x00, 0x10, 0x27), Tools.fullMask(11),
            )
            if (codeBlockAddress > 0) {
                val newcodeblock = CodeBlock()
                newcodeblock.StartAddress = codeBlockAddress - 1
                if (prevCodeBlockStart == 0) prevCodeBlockStart = newcodeblock.StartAddress
                else if (currentCodeBlockLength == 0) {
                    currentCodeBlockLength = newcodeblock.StartAddress - prevCodeBlockStart
                    if (currentCodeBlockLength > 0x10000) currentCodeBlockLength = 0x10000
                }
                // find the next occurence of the checksum
                newCodeBlocks.add(newcodeblock)
                offset = codeBlockAddress + 1
            } else found = false
        }
        for (cb in newCodeBlocks) {
            if (currentCodeBlockLength != 0) cb.EndAddress = cb.StartAddress + currentCodeBlockLength - 1
            else cb.EndAddress = cb.StartAddress + defaultCodeBlockLength - 1
        }
        for (cb in newCodeBlocks) {
            val autoSequenceIndex = Tools.findSequence(
                allBytes, cb.StartAddress, bytesOf(0x45, 0x44, 0x43, 0x20, 0x20, 0x41, 0x47), Tools.fullMask(7),
            )
            val manualSequenceIndex = Tools.findSequence(
                allBytes, cb.StartAddress, bytesOf(0x45, 0x44, 0x43, 0x20, 0x20, 0x53, 0x47), Tools.fullMask(7),
            )
            if (autoSequenceIndex < cb.EndAddress && autoSequenceIndex >= cb.StartAddress) cb.BlockGearboxType = GearboxType.Automatic
            if (manualSequenceIndex < cb.EndAddress && manualSequenceIndex >= cb.StartAddress) cb.BlockGearboxType = GearboxType.Manual
        }
        // PORT: C# tested the global Tools.Instance.m_currentfilelength (set to the length of the loaded file).
        if (allBytes.size >= 0x80000) {
            codeBlock5ID = checkCodeBlock(0x50000, allBytes, newSymbols, newCodeBlocks) //manual specific
            //File ARL 019AQ -> CodeBlock ID=5882 appered?
            codeBlock6ID = checkCodeBlock(0x60000, allBytes, newSymbols, newCodeBlocks) //automatic specific
            codeBlock7ID = checkCodeBlock(0x70000, allBytes, newSymbols, newCodeBlocks) //quattro specific
        }
    }

    // ---------------------------------------------------------------- map detection

    internal fun addToSymbolCollection(newSymbols: SymbolCollection, newSymbol: SymbolHelper, newCodeBlocks: List<CodeBlock>): Boolean {
        if (newSymbol.Length >= 800) return false
        for (sh in newSymbols) {
            if (sh.Flash_start_address == newSymbol.Flash_start_address) {
                //   Console.WriteLine("Already in collection: " + sh.Flash_start_address.ToString("X8"));
                return false
            }
            // not allowed to overlap (commented out in the original)
        }
        newSymbols.add(newSymbol)
        newSymbol.CodeBlock = determineCodeBlockByByAddress(newSymbol.Flash_start_address, newCodeBlocks)
        return true
    }

    internal fun isValidLength(length: Int, id: Int): Boolean {
        val idstrip = id / 256
        if ((idstrip and 0xF0) == 0xE0) {
            //if (idstrip == 0xEB /*|| idstrip == 0xDE*/)
            if (length > 0 && length <= 32) return true
        } else {
            if (length > 0 && length < 32) return true
        }
        return false
    }

    internal fun isAxisID(id: Int): Boolean {
        val idstrip = id / 256
        if (idstrip == 0xDB) return true
        if (idstrip == 0xC0 || idstrip == 0xC1 || idstrip == 0xC2 || idstrip == 0xC4 || idstrip == 0xC5) return true
        if (idstrip == 0xE0 || idstrip == 0xE4 || idstrip == 0xE5 || idstrip == 0xE9 || idstrip == 0xEA || idstrip == 0xEB || idstrip == 0xEC) return true
        if (idstrip == 0xDA /*|| idstrip == 0xDC */ || idstrip == 0xDD || idstrip == 0xDE) return true
        if (idstrip == 0xF9 || idstrip == 0xFE) return true
        if (idstrip == 0xE8) return true
        //if (idstrip == 0xD7 || idstrip == 0xE6) return true;
        // if (idstrip == 0xD5) return true;
        return false
    }

    /**
     * we need to check AHEAD for selector maps
     * if these are present we may be facing a complex map structure
     * which we need to handle in a special way (selectors always have data like 00 01 00 02 00 03 00 04 etc)
     *
     * PORT: C# `out int len2Skip` is [len2SkipOut] (an IntArray(1) holder; element 0 is written, starting from 0).
     * Hot path: called for every even offset of the image, so no allocation happens unless an axis chain is found.
     */
    internal fun checkMap(
        t: Int, allBytes: ByteArray, newSymbols: SymbolCollection, newCodeBlocks: List<CodeBlock>, len2SkipOut: IntArray,
    ): Boolean {
        var mapFound = false
        var retval = false
        var dontGenMaps = false
        len2SkipOut[0] = 0
        var mapSelectors: List<MapSelector> = emptyList()
        if (t < allBytes.size - 0x100) {
            val axisCountSelectors = ArrayList<MapSelector>(0)
            if (checkAxisCount(t, allBytes, axisCountSelectors) > 3) {
                // check for selectors as well, and count them in the process
                dontGenMaps = true
                mapSelectors = axisCountSelectors
            }

            val xaxisid = allBytes.u16le(t)

            if (isAxisID(xaxisid)) {
                val xaxislen = allBytes.u16le(t + 2)
                if (isValidLength(xaxislen, xaxisid)) {
                    // maybe there is another axis
                    val yaxisid = allBytes.u16le(t + 4 + (xaxislen * 2))
                    val yaxislen = allBytes.u16le(t + 6 + (xaxislen * 2))
                    if (isAxisID(yaxisid) && isValidLength(yaxislen, yaxisid)) {
                        // 3d map

                        val zaxisid = allBytes.u16le(t + 8 + (xaxislen * 2) + (yaxislen * 2))
                        val newSymbol = SymbolHelper()
                        newSymbol.X_axis_length = xaxislen
                        newSymbol.Y_axis_length = yaxislen
                        newSymbol.X_axis_ID = xaxisid
                        newSymbol.Y_axis_ID = yaxisid
                        newSymbol.X_axis_address = t + 4
                        newSymbol.Y_axis_address = t + 8 + (xaxislen * 2)

                        newSymbol.Length = xaxislen * yaxislen * 2
                        newSymbol.Flash_start_address = (t + 8 + (xaxislen * 2) + (yaxislen * 2)).toLong()
                        if (isAxisID(zaxisid)) {
                            val zaxislen = allBytes.u16le(t + 10 + (xaxislen * 2) + (yaxislen * 2))

                            val zaxisaddress = t + 12 + (xaxislen * 2) + (yaxislen * 2)

                            if (isValidLength(zaxislen, zaxisid)) {
                                //   newSymbol.Flash_start_address += 0x10; // dan altijd 16 erbij
                                var zSkip = (4 + zaxislen * 2)
                                if (zSkip < 16) zSkip = 16 // at least 16 bytes
                                newSymbol.Flash_start_address += zSkip

                                len2SkipOut[0] += (xaxislen * 2) + (yaxislen * 2) + zaxislen * 2

                                if (!dontGenMaps) {
                                    // this has something to do with repeating several times with the same axis set

                                    // maybe there are multiple maps between the end of the map and the start of the next axis
                                    val nextMapAddress = findNextMap(
                                        allBytes, (newSymbol.Flash_start_address + newSymbol.Length).toInt(), newSymbol.Length * 10,
                                    )
                                    if (nextMapAddress > 0) {
                                        // is it divisable by the maplength

                                        if (((nextMapAddress - newSymbol.Flash_start_address) % newSymbol.Length) == 0L) {

                                            var numberOfrepeats = (nextMapAddress - newSymbol.Flash_start_address).toInt() / newSymbol.Length
                                            numberOfrepeats = zaxislen
                                            if (numberOfrepeats > 1) {
                                                val ms = MapSelector()
                                                ms.NumRepeats = numberOfrepeats
                                                ms.MapLength = newSymbol.Length
                                                ms.StartAddress = zaxisaddress
                                                ms.XAxisAddress = newSymbol.X_axis_address
                                                ms.YAxisAddress = newSymbol.Y_axis_address
                                                ms.XAxisLen = newSymbol.X_axis_length
                                                ms.YAxisLen = newSymbol.Y_axis_length
                                                val msData = IntArray(zaxislen)
                                                ms.MapData = msData
                                                var boffset = 0
                                                for (ia in 0 until zaxislen) {
                                                    val axisValue = allBytes.u8(zaxisaddress + boffset) + allBytes.u8(zaxisaddress + boffset + 1) * 256
                                                    msData[ia] = axisValue
                                                    boffset += 2
                                                }

                                                val msIndexes = IntArray(zaxislen)
                                                ms.MapIndexes = msIndexes
                                                for (ia in 0 until zaxislen) {
                                                    val axisValue = allBytes.u8(zaxisaddress + boffset) + allBytes.u8(zaxisaddress + boffset + 1) * 256
                                                    msIndexes[ia] = axisValue
                                                    boffset += 2
                                                }

                                                for (maprepeat in 0 until numberOfrepeats) {
                                                    val newGenSym = SymbolHelper()
                                                    newGenSym.X_axis_length = newSymbol.X_axis_length
                                                    newGenSym.Y_axis_length = newSymbol.Y_axis_length
                                                    newGenSym.X_axis_ID = newSymbol.X_axis_ID
                                                    newGenSym.Y_axis_ID = newSymbol.Y_axis_ID
                                                    newGenSym.X_axis_address = newSymbol.X_axis_address
                                                    newGenSym.Y_axis_address = newSymbol.Y_axis_address
                                                    newGenSym.Flash_start_address = newSymbol.Flash_start_address + maprepeat * newSymbol.Length
                                                    newGenSym.Length = newSymbol.Length
                                                    newGenSym.Varname = "3D GEN " + hex8(newGenSym.Flash_start_address) + " " + hex4(xaxisid) + " " + hex4(yaxisid)
                                                    newGenSym.MapSelector = ms
                                                    // attach a mapselector to these maps
                                                    // only add it if the map is not empty
                                                    // otherwise we will cause confusion among users
                                                    if (maprepeat > 0) {
                                                        try {
                                                            if (msIndexes[maprepeat] > 0) {
                                                                retval = addToSymbolCollection(newSymbols, newGenSym, newCodeBlocks)
                                                                if (retval) {
                                                                    mapFound = true
                                                                }
                                                            }
                                                        } catch (e: Exception) {
                                                        }
                                                    } else {
                                                        retval = addToSymbolCollection(newSymbols, newGenSym, newCodeBlocks)
                                                        if (retval) {
                                                            mapFound = true
                                                        }
                                                    }
                                                }
                                            }
                                            // the first one will be added anyway.. add the second to the last
                                        }
                                    }
                                } else {

                                    val maxisid = allBytes.u16le(t + 12 + (xaxislen * 2) + (yaxislen * 2) + zaxislen * 2)
                                    val maxislen = allBytes.u16le(t + 14 + (xaxislen * 2) + (yaxislen * 2) + zaxislen * 2)
                                    //maxislen *= 2;

                                    val maxisaddress = t + 16 + (xaxislen * 2) + (yaxislen * 2)

                                    if (isAxisID(maxisid)) {
                                        newSymbol.Flash_start_address += (maxislen * 2) + 4
                                    }
                                    // special situation, handle selectors
                                    var lastFlashAddress: Long = newSymbol.Flash_start_address
                                    for (ms in mapSelectors) {

                                        // check the memory size between the start of the map and the
                                        // start of the map selector
                                        var memsize: Long = ms.StartAddress - lastFlashAddress
                                        memsize /= 2 // in words
                                        if (ms.NumRepeats > 0) {
                                            val mapsize = Math.toIntExact(memsize) / ms.NumRepeats // C#: Convert.ToInt32(long) throws on overflow
                                            if ((xaxislen * yaxislen) == mapsize) {
                                                // first axis set
                                                for (i in 0 until ms.NumRepeats) {
                                                    val shGen2 = SymbolHelper()
                                                    shGen2.MapSelector = ms
                                                    shGen2.X_axis_length = newSymbol.X_axis_length
                                                    shGen2.Y_axis_length = newSymbol.Y_axis_length
                                                    shGen2.X_axis_ID = newSymbol.X_axis_ID
                                                    shGen2.Y_axis_ID = newSymbol.Y_axis_ID
                                                    shGen2.X_axis_address = newSymbol.X_axis_address
                                                    shGen2.Y_axis_address = newSymbol.Y_axis_address
                                                    shGen2.Length = mapsize * 2
                                                    val address: Long = lastFlashAddress
                                                    shGen2.Flash_start_address = address
                                                    shGen2.Varname = "3D " + hex8(shGen2.Flash_start_address) + " " + hex4(shGen2.X_axis_ID) + " " + hex4(shGen2.Y_axis_ID)
                                                    run {
                                                        retval = addToSymbolCollection(newSymbols, shGen2, newCodeBlocks)
                                                        if (retval) {
                                                            mapFound = true
                                                        }
                                                    }
                                                    lastFlashAddress = address + mapsize * 2
                                                }
                                                lastFlashAddress += ms.NumRepeats * 4 + 4
                                            } else if ((zaxislen * maxislen) == mapsize) {
                                                // second axis set
                                                for (i in 0 until ms.NumRepeats) {
                                                    val shGen2 = SymbolHelper()
                                                    shGen2.MapSelector = ms
                                                    shGen2.X_axis_length = maxislen
                                                    shGen2.Y_axis_length = zaxislen
                                                    shGen2.X_axis_ID = maxisid
                                                    shGen2.Y_axis_ID = zaxisid
                                                    shGen2.X_axis_address = maxisaddress
                                                    shGen2.Y_axis_address = zaxisaddress
                                                    shGen2.Length = mapsize * 2
                                                    val address: Long = lastFlashAddress
                                                    shGen2.Flash_start_address = address
                                                    shGen2.Varname = "3D " + hex8(shGen2.Flash_start_address) + " " + hex4(shGen2.X_axis_ID) + " " + hex4(shGen2.Y_axis_ID)

                                                    run {
                                                        retval = addToSymbolCollection(newSymbols, shGen2, newCodeBlocks)
                                                        if (retval) {
                                                            mapFound = true
                                                        }
                                                    }
                                                    lastFlashAddress = address + mapsize * 2
                                                }
                                                lastFlashAddress += ms.NumRepeats * 4 + 4
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        newSymbol.Varname = "3D Map Size: " + newSymbol.X_axis_length + "x" + newSymbol.Y_axis_length +
                            " Loc: " + String.format(java.util.Locale.ROOT, "%06X", newSymbol.Flash_start_address) +
                            " IDs: X " + hex4(newSymbol.X_axis_ID) + " Y " + hex4(newSymbol.Y_axis_ID) +
                            " Xr " + hex2(newSymbol.X_axis_ID / 256) + " Yr " + hex2(newSymbol.Y_axis_ID / 256) +
                            " Len: " + newSymbol.Length + " Cb: [" + determineNumberByFlashBank(newSymbol.Flash_start_address, newCodeBlocks) + "]"
                        retval = addToSymbolCollection(newSymbols, newSymbol, newCodeBlocks)
                        if (retval) {
                            mapFound = true
                        }

                    } else {
                        // (C# printed "Unknown map id ..." here for diagnostics)
                        val newSymbol = SymbolHelper()
                        newSymbol.X_axis_length = xaxislen
                        newSymbol.X_axis_ID = xaxisid
                        newSymbol.X_axis_address = t + 4
                        newSymbol.Length = xaxislen * 2
                        newSymbol.Flash_start_address = (t + 4 + (xaxislen * 2)).toLong()
                        newSymbol.Varname = "2D Map Size: " + newSymbol.X_axis_length + "x" + newSymbol.Y_axis_length +
                            " Loc: " + String.format(java.util.Locale.ROOT, "%06X", newSymbol.Flash_start_address) +
                            " IDs: X " + hex4(newSymbol.X_axis_ID) + " Y " + hex4(newSymbol.Y_axis_ID) +
                            " Xr " + hex2(newSymbol.X_axis_ID / 256) + " Yr " + hex2(newSymbol.Y_axis_ID / 256) +
                            " Len: " + newSymbol.Length + " Cb: [" + determineNumberByFlashBank(newSymbol.Flash_start_address, newCodeBlocks) + "]"
                        newSymbol.CodeBlock = determineCodeBlockByByAddress(newSymbol.Flash_start_address, newCodeBlocks)
                        retval = addToSymbolCollection(newSymbols, newSymbol, newCodeBlocks)
                        if (retval) {
                            mapFound = true
                        }
                        // 2d map
                    }
                }
            }
        }
        return mapFound
    }

    internal fun mapIsEmpty(allBytes: ByteArray, sh: SymbolHelper): Boolean {
        var i = 0
        while (i < sh.Length) {
            val p = (sh.Flash_start_address + i).toInt()
            val currval = allBytes.u8(p + 1) * 256 + allBytes.u8(p)
            if (currval != 0) return false
            i += 2
        }
        return true
    }

    internal fun findNextMap(allBytes: ByteArray, index: Int, maxBytesToSearch: Int): Int {
        val retval = 0
        var i = index
        while (i < index + maxBytesToSearch) {
            val xaxisid = allBytes.u16le(i)
            if (isAxisID(xaxisid)) {
                val xaxislen = allBytes.u16le(i + 2)
                if (isValidLength(xaxislen, xaxisid)) {
                    return i
                }
            }
            i += 2
        }
        return retval
    }

    /**
     * PORT: C# `out List<MapSelector> mapSelectors` is the list passed in as [mapSelectors] (it is only added to).
     * Returns the number of consecutive axes found at [offset].
     */
    internal fun checkAxisCount(offset: Int, allBytes: ByteArray, mapSelectors: MutableList<MapSelector>): Int {
        var axisCount = 0
        var axisFound = true
        var t = offset
        while (axisFound) {
            axisFound = false
            val axisid = allBytes.u16le(t)
            if (isAxisID(axisid)) {
                val axislen = allBytes.u16le(t + 2)
                if (axislen > 0 && axislen < 32) {
                    axisCount++
                    axisFound = true
                    t += 4 + (axislen * 2)
                }
            }
        }
        // search from offset 't' for selectors
        // maximum searchrange = 0x1000
        var bytesToSearch = 5120 + 16
        if (axisCount > 3) {
            while (bytesToSearch > 0) {
                val axisid = allBytes.u16le(t)
                if (isAxisID(axisid)) {
                    val axislen = allBytes.u16le(t + 2)
                    if (axislen <= 10) { // more is not valid for selectors
                        // read & verify data (00 00 00 01 00 02 00 03 etc)
                        var selectorValid = true
                        var prevSelector = 0 // C#: uint (values here are 0..510)
                        var i = 0
                        while (i < (axislen * 2)) {
                            val hi = allBytes.u8(t + 4 + (axislen * 2) + i)
                            val lo = allBytes.u8(t + 4 + (axislen * 2) + 1 + i)
                            val selValue = hi + lo
                            if (hi != 0) {
                                if (hi != 0x40) selectorValid = false
                                break
                            }
                            if (lo > 9) {
                                selectorValid = false
                                break
                            }
                            if (prevSelector > selValue) {
                                selectorValid = false
                                break
                            }
                            prevSelector = selValue
                            i += 2
                        }
                        if (selectorValid) {
                            // create a new selector
                            val newSel = MapSelector()
                            newSel.NumRepeats = axislen
                            newSel.StartAddress = t

                            // read the data into the mapselector
                            val data = IntArray(axislen)
                            newSel.MapData = data
                            var boffset = 0
                            for (ia in 0 until axislen) {
                                val axisValue = allBytes.u8(newSel.StartAddress + 4 + boffset) + allBytes.u8(newSel.StartAddress + 4 + boffset + 1) * 256
                                data[ia] = axisValue
                                boffset += 2
                            }
                            mapSelectors.add(newSel)
                            if (mapSelectors.size > 5) break

                            bytesToSearch = 5120 + 16
                        }
                    }
                }
                t += 2
                bytesToSearch -= 2
            }
        }
        return axisCount
    }

    private companion object {
        /** "EDC  " */
        val EDC_MARKER: ByteArray = bytesOf(0x45, 0x44, 0x43, 0x20, 0x20)
    }
}
