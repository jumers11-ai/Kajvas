package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*

// Port of EDC15PFileParser.cs lines 278-1210: the "finder" routines that locate single-value switches/limiters and a few
// small maps by byte-signature search. All of them are extension functions of Edc15pParser so they can call the
// parser's internal helpers (determineNumberByFlashBank, determineCodeBlockByByAddress).

/**
 * PORT: replaces C# Tools.Instance.readdatafromfileasint(filename, address, length, EDCFileType.EDC15P), which re-read the
 * file from disk. The Kotlin core has no file access, so the already loaded image [allBytes] is used instead.
 * Reads [length] little-endian 16-bit words starting at [address] (same wrap-around of the address as the original).
 */
private fun edc15pFindersReadAsInt(allBytes: ByteArray, address: Int, length: Int): IntArray {
    var addr = address
    val retval = IntArray(length)
    while (addr > allBytes.size) addr -= allBytes.size
    var pos = addr
    for (i in 0 until length) {
        var iVal = allBytes.u8(pos++)
        iVal += allBytes.u8(pos++) * 256
        retval[i] = iVal
    }
    return retval
}

internal fun Edc15pParser.findSVBLSequenceTwo(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var SVBLFound = false
    var offset = 0
    while (found) {

        val SVBLAddress = Tools.findSequence(allBytes, offset, bytesOf(0xDF, 0x7A, 0x28, 0x00, 0x00, 0x00, 0x00, 0x00, 0xDF, 0x7A), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1))
        if (SVBLAddress > 0) {
            SVBLFound = true
            val shsvbl = SymbolHelper()
            shsvbl.Category = "Detected maps"
            shsvbl.Subcategory = "Limiters"
            shsvbl.Flash_start_address = (SVBLAddress - 2).toLong()
            //shsvbl.Flash_start_address = SVBLAddress + 16;

            // if value = 0xC3 0x00 -> two more back
            val testValue = edc15pFindersReadAsInt(allBytes, shsvbl.Flash_start_address.toInt(), 1)
            if (testValue[0] == 0xC300) shsvbl.Flash_start_address -= 2

            shsvbl.Varname = "SVBL Boost limiter [" + determineNumberByFlashBank(shsvbl.Flash_start_address, newCodeBlocks) + "]"
            shsvbl.Length = 2
            shsvbl.CodeBlock = determineCodeBlockByByAddress(shsvbl.Flash_start_address, newCodeBlocks)
            newSymbols.add(shsvbl)

            //int MAPMAFSwitch = Tools.Instance.findSequence(allBytes, SVBLAddress - 0x100, new byte[8] { 0x41, 0x02, 0xFF, 0xFF, 0x00, 0x01, 0x01, 0x00 }, new byte[8] { 1, 1, 0, 0, 1, 1, 1, 1 });
            var MAPMAFSwitch = Tools.findSequence(allBytes, SVBLAddress - 0x100, bytesOf(0x41, 0x02, 0xFF, 0xFF, 0x00, 0x01, 0x01, 0x00), bytesOf(1, 1, 0, 0, 1, 1, 1, 1))
            if (MAPMAFSwitch > 0) {
                MAPMAFSwitch += 2
                val mapmafsh = SymbolHelper()
                //mapmafsh.BitMask = 0x0101;
                mapmafsh.Category = "Detected maps"
                mapmafsh.Subcategory = "Switches"
                mapmafsh.Flash_start_address = (MAPMAFSwitch).toLong()
                mapmafsh.Varname = "MAP/MAF switch (0 = MAF, 257/0x101 = MAP)" + determineNumberByFlashBank(shsvbl.Flash_start_address, newCodeBlocks)
                mapmafsh.Length = 2
                mapmafsh.CodeBlock = determineCodeBlockByByAddress(mapmafsh.Flash_start_address, newCodeBlocks)
                newSymbols.add(mapmafsh)
               //Console.WriteLine("Found MAP MAF switch @ " + MAPMAFSwitch.ToString("X8"));
            }


            offset = SVBLAddress + 1
        }
        else found = false
    }
    return SVBLFound
}

internal fun Edc15pParser.findSVBLSequenceOne(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var SVBLFound = false
    var offset = 0
    var offset2 = 0
    while (found) {
        //int SVBLAddress = Tools.Instance.findSequence(allBytes, offset, new byte[10] { 0xDF, 0x7A, 0x28, 0x00, 0x00, 0x00, 0x00, 0x00, 0xDF, 0x7A }, new byte[10] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 });
        val SVBLAddress = Tools.findSequence(allBytes, offset, bytesOf(0xD2, 0x00, 0xFC, 0x03, 0x00, 0x00, 0x00, 0x00, 0x04, 0x00, 0xFF, 0xFF, 0xFF, 0xC3, 0x00, 0x00), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 1, 1, 1))

        if (SVBLAddress > 0) {
            //Console.WriteLine("Alternative SVBL " + SVBLAddress.ToString("X8"));
            SVBLFound = true
            val shsvbl = SymbolHelper()
            shsvbl.Category = "Detected maps"
            shsvbl.Subcategory = "Limiters"
            //shsvbl.Flash_start_address = SVBLAddress - 2;
            shsvbl.Flash_start_address = (SVBLAddress + 16).toLong()

            // if value = 0xC3 0x00 -> two more back
            val testValue = edc15pFindersReadAsInt(allBytes, shsvbl.Flash_start_address.toInt(), 1)
            if (testValue[0] == 0xC300) shsvbl.Flash_start_address -= 2

            shsvbl.Varname = "SVBL Boost limiter [" + determineNumberByFlashBank(shsvbl.Flash_start_address, newCodeBlocks) + "]"
            shsvbl.Length = 2
            shsvbl.CodeBlock = determineCodeBlockByByAddress(shsvbl.Flash_start_address, newCodeBlocks)
            newSymbols.add(shsvbl)

            //int MAPMAFSwitch = Tools.Instance.findSequence(allBytes, SVBLAddress - 0x100, new byte[8] { 0x41, 0x02, 0xFF, 0xFF, 0x00, 0x01, 0x01, 0x00 }, new byte[8] { 1, 1, 0, 0, 1, 1, 1, 1 });
            var MAPMAFSwitch = Tools.findSequence(allBytes, offset2, bytesOf(0xC3, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0x02, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xC3, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xC3), bytesOf(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))
            if (MAPMAFSwitch > 0) {
                //MAPMAFSwitch += 2;
                val mapmafsh = SymbolHelper()
                //mapmafsh.BitMask = 0x0101;
                mapmafsh.Category = "Detected maps"
                mapmafsh.Subcategory = "Switches"
                mapmafsh.Flash_start_address = (MAPMAFSwitch + 83).toLong()
                mapmafsh.Varname = "MAP/MAF switch (cowBEG_BOO/cowBEG_P_L) [" + determineNumberByFlashBank(shsvbl.Flash_start_address, newCodeBlocks) + "]"
                mapmafsh.Length = 2
                mapmafsh.Z_axis_descr = "(0 = MAF, 257 = Intake Boost pressure, 1 = Intake Atm Pressure)"
                mapmafsh.CodeBlock = determineCodeBlockByByAddress(mapmafsh.Flash_start_address, newCodeBlocks)
                newSymbols.add(mapmafsh)
                //Console.WriteLine("Found MAP MAF switch @ " + MAPMAFSwitch.ToString("X8"));
                offset2 = MAPMAFSwitch + 1
            }
            else {
                MAPMAFSwitch = Tools.findSequence(allBytes, offset2, bytesOf(0x41, 0x02, 0xFF, 0xFF, 0x00, 0x01, 0x01, 0x00), bytesOf(1, 1, 0, 0, 1, 1, 1, 1))
                if (MAPMAFSwitch > 0) {
                    //MAPMAFSwitch += 2;
                    val mapmafsh = SymbolHelper()
                    //mapmafsh.BitMask = 0x0101;
                    mapmafsh.Category = "Detected maps"
                    mapmafsh.Subcategory = "Switches"
                    mapmafsh.Flash_start_address = (MAPMAFSwitch + 2).toLong()
                    mapmafsh.Varname = "MAP/MAF switch (cowBEG_BOO/cowBEG_P_L) [" + determineNumberByFlashBank(shsvbl.Flash_start_address, newCodeBlocks) + "]"
                    mapmafsh.Length = 2
                    mapmafsh.Z_axis_descr = "(0 = MAF, 257 = Intake Boost pressure, 1 = Intake Atm Pressure)"
                    mapmafsh.CodeBlock = determineCodeBlockByByAddress(mapmafsh.Flash_start_address, newCodeBlocks)
                    newSymbols.add(mapmafsh)
                    //Console.WriteLine("Found MAP MAF switch @ " + MAPMAFSwitch.ToString("X8"));
                    offset2 = MAPMAFSwitch + 1
                }
            }


            offset = SVBLAddress + 1
        }

        else found = false
    }
    return SVBLFound
}

internal fun Edc15pParser.findVCDSIQDiag1(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var DiagFound = false
    var offset = 0
    var offset2 = 0
    while (found) {
        val DiagAddress = Tools.findSequence(allBytes, offset, bytesOf(0xFF, 0xFF, 0xFF, 0xFF, 0x01, 0x69, 0x10, 0x0F, 0x05, 0x09), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1))

        if (DiagAddress > 0) {

            DiagFound = true
            val shvcdsdiagiq1 = SymbolHelper()
            shvcdsdiagiq1.Category = "Detected maps"
            shvcdsdiagiq1.Subcategory = "Misc"
            shvcdsdiagiq1.Flash_start_address = (DiagAddress + 12).toLong()
            shvcdsdiagiq1.Varname = "VCDS Diagnostic IQ Limit 1 [" + determineNumberByFlashBank(shvcdsdiagiq1.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq1.Length = 2
            shvcdsdiagiq1.X_axis_length = 1
            shvcdsdiagiq1.Y_axis_length = 1
            shvcdsdiagiq1.Offset = -0.15234375
            shvcdsdiagiq1.Correction = 0.00390625
            shvcdsdiagiq1.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq1.XaxisUnits = "mg"
            shvcdsdiagiq1.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq1.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq2 = SymbolHelper()
            shvcdsdiagiq2.Category = "Detected maps"
            shvcdsdiagiq2.Subcategory = "Misc"
            shvcdsdiagiq2.Flash_start_address = (DiagAddress + 56).toLong()
            shvcdsdiagiq2.Varname = "VCDS Diagnostic IQ Limit 2 [" + determineNumberByFlashBank(shvcdsdiagiq2.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq2.Length = 2
            shvcdsdiagiq2.X_axis_length = 1
            shvcdsdiagiq2.Y_axis_length = 1
            shvcdsdiagiq2.Offset = -0.15234375
            shvcdsdiagiq2.Correction = 0.00390625
            shvcdsdiagiq2.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq2.XaxisUnits = "mg"
            shvcdsdiagiq2.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq2.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq3 = SymbolHelper()
            shvcdsdiagiq3.Category = "Detected maps"
            shvcdsdiagiq3.Subcategory = "Misc"
            shvcdsdiagiq3.Flash_start_address = (DiagAddress + 64).toLong()
            shvcdsdiagiq3.Varname = "VCDS Diagnostic IQ Limit 3 [" + determineNumberByFlashBank(shvcdsdiagiq3.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq3.Length = 2
            shvcdsdiagiq3.X_axis_length = 1
            shvcdsdiagiq3.Y_axis_length = 1
            shvcdsdiagiq3.Offset = -0.15234375
            shvcdsdiagiq3.Correction = 0.00390625
            shvcdsdiagiq3.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq3.XaxisUnits = "mg"
            shvcdsdiagiq3.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq3.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq4 = SymbolHelper()
            shvcdsdiagiq4.Category = "Detected maps"
            shvcdsdiagiq4.Subcategory = "Misc"
            shvcdsdiagiq4.Flash_start_address = (DiagAddress + 108).toLong()
            shvcdsdiagiq4.Varname = "VCDS Diagnostic IQ Limit 4 [" + determineNumberByFlashBank(shvcdsdiagiq4.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq4.Length = 2
            shvcdsdiagiq4.X_axis_length = 1
            shvcdsdiagiq4.Y_axis_length = 1
            shvcdsdiagiq4.Offset = -0.15234375
            shvcdsdiagiq4.Correction = 0.00390625
            shvcdsdiagiq4.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq4.XaxisUnits = "mg"
            shvcdsdiagiq4.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq4.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq5 = SymbolHelper()
            shvcdsdiagiq5.Category = "Detected maps"
            shvcdsdiagiq5.Subcategory = "Misc"
            shvcdsdiagiq5.Flash_start_address = (DiagAddress + 120).toLong()
            shvcdsdiagiq5.Varname = "VCDS Diagnostic IQ Limit 5 [" + determineNumberByFlashBank(shvcdsdiagiq5.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq5.Length = 2
            shvcdsdiagiq5.X_axis_length = 1
            shvcdsdiagiq5.Y_axis_length = 1
            shvcdsdiagiq5.Offset = -0.15234375
            shvcdsdiagiq5.Correction = 0.00390625
            shvcdsdiagiq5.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq5.XaxisUnits = "mg"
            shvcdsdiagiq5.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq5.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq6 = SymbolHelper()
            shvcdsdiagiq6.Category = "Detected maps"
            shvcdsdiagiq6.Subcategory = "Misc"
            shvcdsdiagiq6.Flash_start_address = (DiagAddress + 124).toLong()
            shvcdsdiagiq6.Varname = "VCDS Diagnostic IQ Limit 6 [" + determineNumberByFlashBank(shvcdsdiagiq6.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq6.Length = 2
            shvcdsdiagiq6.X_axis_length = 1
            shvcdsdiagiq6.Y_axis_length = 1
            shvcdsdiagiq6.Offset = -0.15234375
            shvcdsdiagiq6.Correction = 0.00390625
            shvcdsdiagiq6.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq6.XaxisUnits = "mg"
            shvcdsdiagiq6.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq6.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq7 = SymbolHelper()
            shvcdsdiagiq7.Category = "Detected maps"
            shvcdsdiagiq7.Subcategory = "Misc"
            shvcdsdiagiq7.Flash_start_address = (DiagAddress + 144).toLong()
            shvcdsdiagiq7.Varname = "VCDS Diagnostic IQ Limit 7 [" + determineNumberByFlashBank(shvcdsdiagiq7.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq7.Length = 2
            shvcdsdiagiq7.X_axis_length = 1
            shvcdsdiagiq7.Y_axis_length = 1
            shvcdsdiagiq7.Offset = -0.15234375
            shvcdsdiagiq7.Correction = 0.00390625
            shvcdsdiagiq7.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq7.XaxisUnits = "mg"
            shvcdsdiagiq7.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq7.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq8 = SymbolHelper()
            shvcdsdiagiq8.Category = "Detected maps"
            shvcdsdiagiq8.Subcategory = "Misc"
            shvcdsdiagiq8.Flash_start_address = (DiagAddress + 196).toLong()
            shvcdsdiagiq8.Varname = "VCDS Diagnostic IQ Limit 8 [" + determineNumberByFlashBank(shvcdsdiagiq8.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq8.Length = 2
            shvcdsdiagiq8.X_axis_length = 1
            shvcdsdiagiq8.Y_axis_length = 1
            shvcdsdiagiq8.Offset = -0.15234375
            shvcdsdiagiq8.Correction = 0.00390625
            shvcdsdiagiq8.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq8.XaxisUnits = "mg"
            shvcdsdiagiq8.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq8.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq9 = SymbolHelper()
            shvcdsdiagiq9.Category = "Detected maps"
            shvcdsdiagiq9.Subcategory = "Misc"
            shvcdsdiagiq9.Flash_start_address = (DiagAddress + 220).toLong()
            shvcdsdiagiq9.Varname = "VCDS Diagnostic IQ Limit 9 [" + determineNumberByFlashBank(shvcdsdiagiq9.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq9.Length = 2
            shvcdsdiagiq9.X_axis_length = 1
            shvcdsdiagiq9.Y_axis_length = 1
            shvcdsdiagiq9.Offset = -0.15234375
            shvcdsdiagiq9.Correction = 0.00390625
            shvcdsdiagiq9.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq9.XaxisUnits = "mg"
            shvcdsdiagiq9.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq9.Flash_start_address, newCodeBlocks)

            val shvcdsdiagiq10 = SymbolHelper()
            shvcdsdiagiq10.Category = "Detected maps"
            shvcdsdiagiq10.Subcategory = "Misc"
            shvcdsdiagiq10.Flash_start_address = (DiagAddress + 228).toLong()
            shvcdsdiagiq10.Varname = "VCDS Diagnostic IQ Limit 10 [" + determineNumberByFlashBank(shvcdsdiagiq10.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagiq10.Length = 2
            shvcdsdiagiq10.X_axis_length = 1
            shvcdsdiagiq10.Y_axis_length = 1
            shvcdsdiagiq10.Offset = -0.15234375
            shvcdsdiagiq10.Correction = 0.00390625
            shvcdsdiagiq10.X_axis_descr = "IQ Limit in mg/st (whole numbers only!)"
            shvcdsdiagiq10.XaxisUnits = "mg"
            shvcdsdiagiq10.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiq10.Flash_start_address, newCodeBlocks)

            val shvcdsdiagmaf1 = SymbolHelper()
            shvcdsdiagmaf1.Category = "Detected maps"
            shvcdsdiagmaf1.Subcategory = "Misc"
            shvcdsdiagmaf1.Flash_start_address = (DiagAddress + 24).toLong()
            shvcdsdiagmaf1.Varname = "VCDS Diagnostic MAF Limit 1 [" + determineNumberByFlashBank(shvcdsdiagmaf1.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagmaf1.Length = 2
            shvcdsdiagmaf1.X_axis_length = 1
            shvcdsdiagmaf1.Y_axis_length = 1
            shvcdsdiagmaf1.Offset = -1.225
            shvcdsdiagmaf1.Correction = 0.025
            shvcdsdiagmaf1.X_axis_descr = "MAF Limit in mg/h (only multiplies of 32 works, 800 MIN and 1504 MAX!)"
            shvcdsdiagmaf1.XaxisUnits = "mg/h"
            shvcdsdiagmaf1.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagmaf1.Flash_start_address, newCodeBlocks)

            val shvcdsdiagmaf2 = SymbolHelper()
            shvcdsdiagmaf2.Category = "Detected maps"
            shvcdsdiagmaf2.Subcategory = "Misc"
            shvcdsdiagmaf2.Flash_start_address = (DiagAddress + 76).toLong()
            shvcdsdiagmaf2.Varname = "VCDS Diagnostic MAF Limit 2 [" + determineNumberByFlashBank(shvcdsdiagmaf2.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagmaf2.Length = 2
            shvcdsdiagmaf2.X_axis_length = 1
            shvcdsdiagmaf2.Y_axis_length = 1
            shvcdsdiagmaf2.Offset = -1.225
            shvcdsdiagmaf2.Correction = 0.025
            shvcdsdiagmaf2.X_axis_descr = "MAF Limit in mg/h (only multiplies of 32 works, 800 MIN and 1504 MAX!)"
            shvcdsdiagmaf2.XaxisUnits = "mg/h"
            shvcdsdiagmaf2.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagmaf2.Flash_start_address, newCodeBlocks)

            val shvcdsdiagpre1 = SymbolHelper()
            shvcdsdiagpre1.Category = "Detected maps"
            shvcdsdiagpre1.Subcategory = "Misc"
            shvcdsdiagpre1.Flash_start_address = (DiagAddress + 28).toLong()
            shvcdsdiagpre1.Varname = "VCDS Diagnostic MAP Limit 1 [" + determineNumberByFlashBank(shvcdsdiagpre1.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagpre1.Length = 2
            shvcdsdiagpre1.X_axis_length = 1
            shvcdsdiagpre1.Y_axis_length = 1
            //shvcdsdiagpre1.Offset = -1.225;
            //shvcdsdiagpre1.Correction = 0.025;
            shvcdsdiagpre1.X_axis_descr = "MAP Limit in mbar (enter -238 (default), 29960 (3bar MAP sensor), 40200 (4bar MAP sensor))"
            //shvcdsdiagpre1.XaxisUnits = "mbar";
            shvcdsdiagpre1.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagpre1.Flash_start_address, newCodeBlocks)

            val shvcdsdiagpre2 = SymbolHelper()
            shvcdsdiagpre2.Category = "Detected maps"
            shvcdsdiagpre2.Subcategory = "Misc"
            shvcdsdiagpre2.Flash_start_address = (DiagAddress + 32).toLong()
            shvcdsdiagpre2.Varname = "VCDS Diagnostic MAP Limit 2 [" + determineNumberByFlashBank(shvcdsdiagpre2.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagpre2.Length = 2
            shvcdsdiagpre2.X_axis_length = 1
            shvcdsdiagpre2.Y_axis_length = 1
            //shvcdsdiagpre1.Offset = -1.225;
            //shvcdsdiagpre1.Correction = 0.025;
            shvcdsdiagpre2.X_axis_descr = "MAP Limit in mbar (enter -238 (default), 29960 (3bar MAP sensor), 40200 (4bar MAP sensor))"
            //shvcdsdiagpre1.XaxisUnits = "mbar";
            shvcdsdiagpre2.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagpre2.Flash_start_address, newCodeBlocks)

            val shvcdsdiagpre3 = SymbolHelper()
            shvcdsdiagpre3.Category = "Detected maps"
            shvcdsdiagpre3.Subcategory = "Misc"
            shvcdsdiagpre3.Flash_start_address = (DiagAddress + 72).toLong()
            shvcdsdiagpre3.Varname = "VCDS Diagnostic MAP Limit 3 [" + determineNumberByFlashBank(shvcdsdiagpre3.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagpre3.Length = 2
            shvcdsdiagpre3.X_axis_length = 1
            shvcdsdiagpre3.Y_axis_length = 1
            //shvcdsdiagpre1.Offset = -1.225;
            //shvcdsdiagpre1.Correction = 0.025;
            shvcdsdiagpre3.X_axis_descr = "MAP Limit in mbar (enter -238 (default), 29960 (3bar MAP sensor), 40200 (4bar MAP sensor))"
            //shvcdsdiagpre1.XaxisUnits = "mbar";
            shvcdsdiagpre3.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagpre3.Flash_start_address, newCodeBlocks)

            val shvcdsdiagtor1 = SymbolHelper()
            shvcdsdiagtor1.Category = "Detected maps"
            shvcdsdiagtor1.Subcategory = "Misc"
            shvcdsdiagtor1.Flash_start_address = (DiagAddress + 188).toLong()
            shvcdsdiagtor1.Varname = "VCDS Diagnostic Torque Limit [" + determineNumberByFlashBank(shvcdsdiagtor1.Flash_start_address, newCodeBlocks) + "]"
            shvcdsdiagtor1.Length = 2
            shvcdsdiagtor1.X_axis_length = 1
            shvcdsdiagtor1.Y_axis_length = 1
            shvcdsdiagtor1.Offset = -0.203125
            shvcdsdiagtor1.Correction = 0.00390625
            shvcdsdiagtor1.X_axis_descr = "Torque Limit in NM (real torque is 4,12x the value so 412NM for 100, 146 for 601,5nm, 195 for 803,4nm etc.)"
            shvcdsdiagtor1.XaxisUnits = "NM"
            shvcdsdiagtor1.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagtor1.Flash_start_address, newCodeBlocks)


            newSymbols.add(shvcdsdiagiq1)
            newSymbols.add(shvcdsdiagiq2)
            newSymbols.add(shvcdsdiagiq3)
            newSymbols.add(shvcdsdiagiq4)
            newSymbols.add(shvcdsdiagiq5)
            newSymbols.add(shvcdsdiagiq6)
            newSymbols.add(shvcdsdiagiq7)
            newSymbols.add(shvcdsdiagiq8)
            newSymbols.add(shvcdsdiagiq9)
            newSymbols.add(shvcdsdiagiq10)
            newSymbols.add(shvcdsdiagmaf1)
            newSymbols.add(shvcdsdiagmaf2)
            newSymbols.add(shvcdsdiagpre1)
            newSymbols.add(shvcdsdiagpre2)
            newSymbols.add(shvcdsdiagpre3)
            newSymbols.add(shvcdsdiagtor1)


            val VCDS16BitLimits = Tools.findSequence(allBytes, offset2, bytesOf(0xD4, 0xFE, 0x91, 0x00, 0xB6, 0xFE, 0x8C, 0x05, 0xB6, 0xFE), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1))
            if (VCDS16BitLimits > 0) {
                val shvcdsdiagtorlim = SymbolHelper()
                shvcdsdiagtorlim.Category = "Detected maps"
                shvcdsdiagtorlim.Subcategory = "Misc"
                shvcdsdiagtorlim.Flash_start_address = (VCDS16BitLimits + 42).toLong()
                shvcdsdiagtorlim.Varname = "VCDS Diagnostic Torque Display offset [" + determineNumberByFlashBank(shvcdsdiagtorlim.Flash_start_address, newCodeBlocks) + "]"
                shvcdsdiagtorlim.Length = 2
                shvcdsdiagtorlim.X_axis_length = 1
                shvcdsdiagtorlim.Y_axis_length = 1
                //shvcdsdiagtorlim.Offset = -0.203125;
                //shvcdsdiagtorlim.Correction = 0.00390625;
                shvcdsdiagtorlim.X_axis_descr = "Enter X where 255/Maximum Torque Value * 1000 = X (ie. 255/412NM*1000=619)"
                //shvcdsdiagtorlim.XaxisUnits = "NM";
                shvcdsdiagtorlim.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagtorlim.Flash_start_address, newCodeBlocks)
                //Console.WriteLine("Found torque offset " + VCDS16BitLimits.ToString("X8") + " " + VCDS16BitLimits + 168.ToString("X8"));

                val shvcdsdiagmaflim = SymbolHelper()
                shvcdsdiagmaflim.Category = "Detected maps"
                shvcdsdiagmaflim.Subcategory = "Misc"
                shvcdsdiagmaflim.Flash_start_address = (VCDS16BitLimits + 54).toLong()
                shvcdsdiagmaflim.Varname = "VCDS Diagnostic MAF Display offset [" + determineNumberByFlashBank(shvcdsdiagmaflim.Flash_start_address, newCodeBlocks) + "]"
                shvcdsdiagmaflim.Length = 2
                shvcdsdiagmaflim.X_axis_length = 1
                shvcdsdiagmaflim.Y_axis_length = 1
                //shvcdsdiagtorlim.Offset = -0.203125;
                //shvcdsdiagtorlim.Correction = 0.00390625;
                shvcdsdiagmaflim.X_axis_descr = "Enter X where 255/Maximum MAF Value * 1000 = X (ie. 255/1250mg*1000=204)"
                //shvcdsdiagtorlim.XaxisUnits = "NM";
                shvcdsdiagmaflim.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagmaflim.Flash_start_address, newCodeBlocks)

                val shvcdsdiagprelim = SymbolHelper()
                shvcdsdiagprelim.Category = "Detected maps"
                shvcdsdiagprelim.Subcategory = "Misc"
                shvcdsdiagprelim.Flash_start_address = (VCDS16BitLimits + 66).toLong()
                shvcdsdiagprelim.Varname = "VCDS Diagnostic MAP Display offset [" + determineNumberByFlashBank(shvcdsdiagprelim.Flash_start_address, newCodeBlocks) + "]"
                shvcdsdiagprelim.Length = 2
                shvcdsdiagprelim.X_axis_length = 1
                shvcdsdiagprelim.Y_axis_length = 1
                //shvcdsdiagtorlim.Offset = -0.203125;
                //shvcdsdiagtorlim.Correction = 0.00390625;
                shvcdsdiagprelim.X_axis_descr = "Enter X where 255/Maximum MAP Value * 10000 = X (ie. 255/4000Mbar*10000=638)"
                //shvcdsdiagtorlim.XaxisUnits = "NM";
                shvcdsdiagprelim.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagprelim.Flash_start_address, newCodeBlocks)

                val shvcdsdiagiqlim = SymbolHelper()
                shvcdsdiagiqlim.Category = "Detected maps"
                shvcdsdiagiqlim.Subcategory = "Misc"
                shvcdsdiagiqlim.Flash_start_address = (VCDS16BitLimits + 138).toLong()
                shvcdsdiagiqlim.Varname = "VCDS Diagnostic IQ Display offset [" + determineNumberByFlashBank(shvcdsdiagiqlim.Flash_start_address, newCodeBlocks) + "]"
                shvcdsdiagiqlim.Length = 2
                shvcdsdiagiqlim.X_axis_length = 1
                shvcdsdiagiqlim.Y_axis_length = 1
                //shvcdsdiagtorlim.Offset = -0.203125;
                //shvcdsdiagtorlim.Correction = 0.00390625;
                shvcdsdiagiqlim.X_axis_descr = "Enter X where 255/Maximum IQ Value * 100 = X (ie. 255/100mg*100=255)"
                //shvcdsdiagtorlim.XaxisUnits = "NM";
                shvcdsdiagiqlim.CodeBlock = determineCodeBlockByByAddress(shvcdsdiagiqlim.Flash_start_address, newCodeBlocks)

                newSymbols.add(shvcdsdiagtorlim)
                newSymbols.add(shvcdsdiagmaflim)
                newSymbols.add(shvcdsdiagprelim)
                newSymbols.add(shvcdsdiagiqlim)
                offset2 = VCDS16BitLimits + 1
            }


            offset = DiagAddress + 1
        }

        else found = false
    }
    return DiagFound
}

internal fun Edc15pParser.findSVRLSequence(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var SVRLFound = false
    var offset = 0
    var offset2 = 0
    while (found) {
        val SVRLAddress = Tools.findSequence(allBytes, offset, bytesOf(0x00, 0x0E, 0x24, 0x13, 0x32, 0x00, 0x70, 0x17), bytesOf(1, 1, 0, 0, 1, 1, 1, 1))

        if (SVRLAddress > 0) {
            //Console.WriteLine("Alternative SVBL " + SVBLAddress.ToString("X8"));
            SVRLFound = true
            val shsvrl = SymbolHelper()
            shsvrl.Category = "Detected maps"
            shsvrl.Subcategory = "Limiters"
            shsvrl.Flash_start_address = (SVRLAddress + 2).toLong()

            shsvrl.Varname = "SVRL (Single Value Rev Limiter ) [" + determineNumberByFlashBank(shsvrl.Flash_start_address, newCodeBlocks) + "]"
            shsvrl.Length = 2
            shsvrl.CodeBlock = determineCodeBlockByByAddress(shsvrl.Flash_start_address, newCodeBlocks)
            newSymbols.add(shsvrl)


            val LeftFootBrakeSwitch = Tools.findSequence(allBytes, offset2, bytesOf(0x27, 0x00, 0x00, 0x64, 0x00, 0x01), bytesOf(1, 1, 1, 1, 1, 0))
            if (LeftFootBrakeSwitch > 0) {
                val lfbsh = SymbolHelper()
                lfbsh.Category = "Detected maps"
                lfbsh.Subcategory = "Switches"
                lfbsh.Flash_start_address = (LeftFootBrakeSwitch + 5).toLong()
                lfbsh.Varname = "Left Foot Brake Switch (1 = ON (default), O = OFF)" + determineNumberByFlashBank(lfbsh.Flash_start_address, newCodeBlocks)
                lfbsh.Length = 2
                lfbsh.CodeBlock = determineCodeBlockByByAddress(lfbsh.Flash_start_address, newCodeBlocks)
                newSymbols.add(lfbsh)
                offset2 = LeftFootBrakeSwitch + 1
            }


            offset = SVRLAddress + 1
        }

        else found = false
    }
    return SVRLFound
}

internal fun Edc15pParser.findPIDmaps(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean { // Deprecated as Now I can find them automatically
    var found = true
    var PIDFound = false
    var offset = 0
    var pidnr = 0
    while (found) {
        val PIDAddress = Tools.findSequence(allBytes, offset, bytesOf(0x00, 0x00, 0x85, 0x00, 0x0A, 0x01, 0x8F, 0x01), bytesOf(1, 1, 1, 1, 1, 1, 1, 1))

        if (PIDAddress > 0) {
            //Console.WriteLine("Alternative SVBL " + SVBLAddress.ToString("X8"));
            PIDFound = true

            if (pidnr % 4 == 0) {

                val shpid = SymbolHelper()
                shpid.Category = "Detected maps"
                shpid.Subcategory = "Turbo"
                shpid.Flash_start_address = (PIDAddress + 32).toLong()

                shpid.Varname = "PID map [" + determineNumberByFlashBank(shpid.Flash_start_address, newCodeBlocks) + "]"
                shpid.Length = 32
                shpid.X_axis_length = 16
                shpid.Y_axis_length = 1
                shpid.X_axis_address = PIDAddress
                shpid.CodeBlock = determineCodeBlockByByAddress(shpid.Flash_start_address, newCodeBlocks)
                newSymbols.add(shpid)
                pidnr++
            }
            else if (pidnr % 4 == 1) {

                val shpid = SymbolHelper()
                shpid.Category = "Detected maps"
                shpid.Subcategory = "Turbo"
                shpid.Flash_start_address = (PIDAddress + 32).toLong()

                shpid.Varname = "PID map I [" + determineNumberByFlashBank(shpid.Flash_start_address, newCodeBlocks) + "]"
                shpid.Length = 32
                shpid.X_axis_length = 16
                shpid.Y_axis_length = 1
                shpid.X_axis_address = PIDAddress
                shpid.CodeBlock = determineCodeBlockByByAddress(shpid.Flash_start_address, newCodeBlocks)
                newSymbols.add(shpid)
                pidnr++
            }
            else if (pidnr % 4 == 2) {

                val shpid = SymbolHelper()
                shpid.Category = "Detected maps"
                shpid.Subcategory = "Turbo"
                shpid.Flash_start_address = (PIDAddress + 32).toLong()

                shpid.Varname = "PID map D [" + determineNumberByFlashBank(shpid.Flash_start_address, newCodeBlocks) + "]"
                shpid.Length = 32
                shpid.X_axis_length = 16
                shpid.Y_axis_length = 1
                shpid.X_axis_address = PIDAddress
                shpid.CodeBlock = determineCodeBlockByByAddress(shpid.Flash_start_address, newCodeBlocks)
                newSymbols.add(shpid)
                pidnr++
            }
            else if (pidnr % 4 == 3) {

                val shpid = SymbolHelper()
                shpid.Category = "Detected maps"
                shpid.Subcategory = "Turbo"
                shpid.Flash_start_address = (PIDAddress + 32).toLong()

                shpid.Varname = "PID map P [" + determineNumberByFlashBank(shpid.Flash_start_address, newCodeBlocks) + "]"
                shpid.Length = 32
                shpid.X_axis_length = 16
                shpid.Y_axis_length = 1
                shpid.X_axis_address = PIDAddress
                shpid.CodeBlock = determineCodeBlockByByAddress(shpid.Flash_start_address, newCodeBlocks)
                newSymbols.add(shpid)
                pidnr++
            }

            offset = PIDAddress + 1
        }

        else found = false
    }
    return PIDFound
}

internal fun Edc15pParser.findBIPline(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var BIPLineFound = false
    var offset = 0
    var offset2 = 0
    while (found) {
        val BIPLineAddress = Tools.findSequence(allBytes, offset, bytesOf(0x0A, 0x00, 0x58, 0x01, 0x89, 0x01, 0xBA, 0x01), bytesOf(1, 1, 1, 1, 1, 1, 1, 1))

        if (BIPLineAddress > 0) {

            BIPLineFound = true
            val shbipl = SymbolHelper()
            shbipl.Category = "Detected maps"
            shbipl.Subcategory = "Fuel"
            shbipl.Flash_start_address = (BIPLineAddress + 22).toLong()

            shbipl.Varname = "BIP Basic characteristic line [" + determineNumberByFlashBank(shbipl.Flash_start_address, newCodeBlocks) + "]"
            shbipl.Length = 20
            shbipl.X_axis_length = 10
            shbipl.Y_axis_length = 1
            shbipl.X_axis_address = BIPLineAddress + 2
            shbipl.YaxisUnits = "V"
            shbipl.Z_axis_descr = "Time in microseconds"
            shbipl.Y_axis_descr = "Battery voltage in V"
            shbipl.Y_axis_correction = 0.0203147
            shbipl.CodeBlock = determineCodeBlockByByAddress(shbipl.Flash_start_address, newCodeBlocks)

            newSymbols.add(shbipl)

            val BIPTLineAddress = Tools.findSequence(allBytes, offset2, bytesOf(0x0A, 0x00, 0x4D, 0x09, 0xE3, 0x09, 0x47, 0x0A), bytesOf(1, 1, 1, 1, 1, 1, 1, 1))
            if (BIPTLineAddress > 0) {
                val shbiptl = SymbolHelper()
                shbiptl.Category = "Detected maps"
                shbiptl.Subcategory = "Fuel"
                shbiptl.Flash_start_address = (BIPTLineAddress + 22).toLong()

                shbiptl.Varname = "BIP temperature correction [" + determineNumberByFlashBank(shbiptl.Flash_start_address, newCodeBlocks) + "]"
                shbiptl.Length = 20
                shbiptl.X_axis_length = 10
                shbiptl.Y_axis_length = 1
                shbiptl.X_axis_address = BIPTLineAddress + 2
                shbiptl.YaxisUnits = "°C"
                shbiptl.Z_axis_descr = "Crankshaft °"
                shbiptl.Y_axis_descr = "Temperature in °C"
                shbiptl.Y_axis_correction = 0.1
                shbiptl.Y_axis_offset = -273.1
                shbiptl.Correction = 0.000244
                shbiptl.CodeBlock = determineCodeBlockByByAddress(shbiptl.Flash_start_address, newCodeBlocks)

                newSymbols.add(shbiptl)

                offset2 = BIPTLineAddress + 1
            }



            offset = BIPLineAddress + 1
        }

        else found = false
    }
    return BIPLineFound
}

//Deprecated
internal fun Edc15pParser.findmrwmaps1(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var mrwKTBKFfound = false
    //bool mrwMERKFfound = false;
    var offset = 0
    var offset2 = 0
    while (found) {
        val mrwKTBKFAddress = Tools.findSequence(allBytes, offset, bytesOf(0xA6, 0x0B, 0x96, 0x0F, 0x88, 0x13, 0x44, 0xF9, 0x0A, 0x00), bytesOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1))

        if (mrwKTBKFAddress > 0) {

            mrwKTBKFfound = true
            val shmrwKTBKF = SymbolHelper()
            shmrwKTBKF.Category = "Detected maps"
            shmrwKTBKF.Subcategory = "Misc"
            shmrwKTBKF.Flash_start_address = (mrwKTBKFAddress + 30).toLong()

            shmrwKTBKF.Varname = "Injected Fuel Volume Correction at 100°C (mrwKTB_KF) [" + determineNumberByFlashBank(shmrwKTBKF.Flash_start_address, newCodeBlocks) + "]"
            shmrwKTBKF.Length = 200
            shmrwKTBKF.X_axis_length = 10
            shmrwKTBKF.Y_axis_length = 10
            shmrwKTBKF.X_axis_address = mrwKTBKFAddress + 10
            shmrwKTBKF.Y_axis_address = mrwKTBKFAddress - 14
            shmrwKTBKF.XaxisUnits = "RPM"
            shmrwKTBKF.YaxisUnits = "mg/st"
            shmrwKTBKF.Z_axis_descr = "IQ correction (mg/st)"
            shmrwKTBKF.X_axis_descr = "Engine speed (RPM)"
            shmrwKTBKF.Y_axis_descr = "Injected Quantity (mg/stroke)"
            shmrwKTBKF.Y_axis_correction = 0.01
            shmrwKTBKF.Correction = 0.01
            shmrwKTBKF.CodeBlock = determineCodeBlockByByAddress(shmrwKTBKF.Flash_start_address, newCodeBlocks)

            newSymbols.add(shmrwKTBKF)

            offset = mrwKTBKFAddress + 1
        }
        /* Deprecated
        val mrwMERKFAddress = Tools.findSequence(allBytes, offset2, bytesOf(0x2C, 0x01, 0x2C, 0x01, 0x2E, 0xEC), bytesOf(1, 1, 1, 1, 1, 1))

        if (mrwMERKFAddress > 0) {

            mrwMERKFfound = true
            val shmrwMERKF = SymbolHelper()
            shmrwMERKF.Category = "Detected maps"
            shmrwMERKF.Subcategory = "Misc"
            shmrwMERKF.Flash_start_address = (mrwMERKFAddress + 52).toLong()

            shmrwMERKF.Varname = "AG4 Transmission downshift map (mrwM_ER_KF) [" + determineNumberByFlashBank(shmrwMERKF.Flash_start_address, newCodeBlocks) + "]"
            shmrwMERKF.Length = 200
            shmrwMERKF.X_axis_length = 10
            shmrwMERKF.Y_axis_length = 10
            shmrwMERKF.X_axis_address = mrwMERKFAddress + 32
            shmrwMERKF.Y_axis_address = mrwMERKFAddress + 8
            shmrwMERKF.XaxisUnits = "RPM"
            shmrwMERKF.YaxisUnits = "mg/st"
            shmrwMERKF.Z_axis_descr = "IQ (mg/stroke)"
            shmrwMERKF.X_axis_descr = "Engine speed (RPM)"
            shmrwMERKF.Y_axis_descr = "Injected Quantity (mg/stroke)"
            shmrwMERKF.Y_axis_correction = 0.01
            shmrwMERKF.Correction = 0.01
            shmrwMERKF.CodeBlock = determineCodeBlockByByAddress(shmrwMERKF.Flash_start_address, newCodeBlocks)

            newSymbols.add(shmrwMERKF)

            val shmrwMEHKF = SymbolHelper()
            shmrwMEHKF.Category = "Detected maps"
            shmrwMEHKF.Subcategory = "Misc"
            shmrwMEHKF.Flash_start_address = (mrwMERKFAddress + 300).toLong()

            shmrwMEHKF.Varname = "AG4 Transmission upshift map (mrwM_EH_KF) [" + determineNumberByFlashBank(shmrwMEHKF.Flash_start_address, newCodeBlocks) + "]"
            shmrwMEHKF.Length = 200
            shmrwMEHKF.X_axis_length = 10
            shmrwMEHKF.Y_axis_length = 10
            shmrwMEHKF.X_axis_address = mrwMERKFAddress + 280
            shmrwMEHKF.Y_axis_address = mrwMERKFAddress + 256
            shmrwMEHKF.XaxisUnits = "RPM"
            shmrwMEHKF.YaxisUnits = "mg/st"
            shmrwMEHKF.Z_axis_descr = "IQ (mg/stroke)"
            shmrwMEHKF.X_axis_descr = "Engine speed (RPM)"
            shmrwMEHKF.Y_axis_descr = "Injected Quantity (mg/stroke)"
            shmrwMEHKF.Y_axis_correction = 0.01
            shmrwMEHKF.Correction = 0.01
            shmrwMEHKF.CodeBlock = determineCodeBlockByByAddress(shmrwMEHKF.Flash_start_address, newCodeBlocks)

            newSymbols.add(shmrwMEHKF)

            offset2 = mrwMERKFAddress + 1
        }*/

        else found = false
    }
    return mrwKTBKFfound
}

internal fun Edc15pParser.findmrwmaps2(allBytes: ByteArray, filename: String, newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>): Boolean {
    var found = true
    var fnwDZfound = false
    var mrwDZfound = false
    var mrwMERKFfound = false
    var offset = 0
    var offset2 = 0
    var offset3 = 0
    while (found) {
        val fnwDZAddress = Tools.findSequence(allBytes, offset, bytesOf(0x4A, 0xF9, 0x10, 0x00, 0x64), bytesOf(1, 1, 1, 1, 1))

        if (fnwDZAddress > 0) {

            fnwDZfound = true
            val shfnwDZ = SymbolHelper()
            shfnwDZ.Category = "Detected maps"
            shfnwDZ.Subcategory = "Misc"
            shfnwDZ.Flash_start_address = (fnwDZAddress + 4).toLong()

            shfnwDZ.Varname = "Grid table for speed input dzmNmit (fnwDZstzv) [" + determineNumberByFlashBank(shfnwDZ.Flash_start_address, newCodeBlocks) + "]"
            shfnwDZ.Length = 32
            shfnwDZ.X_axis_length = 16
            shfnwDZ.Y_axis_length = 1
            shfnwDZ.Z_axis_descr = "Engine speed (rpm)"
            shfnwDZ.X_axis_descr = "Points"
            shfnwDZ.CodeBlock = determineCodeBlockByByAddress(shfnwDZ.Flash_start_address, newCodeBlocks)

            val shfnwME = SymbolHelper()
            shfnwME.Category = "Detected maps"
            shfnwME.Subcategory = "Misc"
            shfnwME.Flash_start_address = (fnwDZAddress + 40).toLong()

            shfnwME.Varname = "Grid table for duration quantity fnoM_E (fnwMEstzv) [" + determineNumberByFlashBank(shfnwME.Flash_start_address, newCodeBlocks) + "]"
            shfnwME.Length = 28
            shfnwME.X_axis_length = 14
            shfnwME.Y_axis_length = 1
            shfnwME.Z_axis_descr = "Injected Quantity (mg/stroke)"
            shfnwME.X_axis_descr = "Points"
            shfnwME.Correction = 0.01
            shfnwME.CodeBlock = determineCodeBlockByByAddress(shfnwME.Flash_start_address, newCodeBlocks)

            val shfnwWT = SymbolHelper()
            shfnwWT.Category = "Detected maps"
            shfnwWT.Subcategory = "Misc"
            shfnwWT.Flash_start_address = (fnwDZAddress + 72).toLong()

            shfnwWT.Varname = "Grid table for water temperaure fnmWTF (fnwWTstzv) [" + determineNumberByFlashBank(shfnwWT.Flash_start_address, newCodeBlocks) + "]"
            shfnwWT.Length = 20
            shfnwWT.X_axis_length = 10
            shfnwWT.Y_axis_length = 1
            shfnwWT.Z_axis_descr = "Injected Quantity (mg/stroke)"
            shfnwWT.X_axis_descr = "Points"
            shfnwWT.Correction = 0.1
            shfnwWT.Offset = -273.1
            shfnwWT.CodeBlock = determineCodeBlockByByAddress(shfnwWT.Flash_start_address, newCodeBlocks)

            newSymbols.add(shfnwDZ)
            newSymbols.add(shfnwME)
            newSymbols.add(shfnwWT)

            offset = fnwDZAddress + 1
        }

        val mrwDZAddress = Tools.findSequence(allBytes, offset3, bytesOf(0x4A, 0xF9, 0x10, 0x00, 0x5D), bytesOf(1, 1, 1, 1, 1))

        if (mrwDZAddress > 0) {

            mrwDZfound = true
            val shmrwDZ = SymbolHelper()
            shmrwDZ.Category = "Detected maps"
            shmrwDZ.Subcategory = "Misc"
            shmrwDZ.Flash_start_address = (mrwDZAddress + 4).toLong()

            shmrwDZ.Varname = "Grid table for speed input dzmNmit (mrwDZstzv) [" + determineNumberByFlashBank(shmrwDZ.Flash_start_address, newCodeBlocks) + "]"
            shmrwDZ.Length = 32
            shmrwDZ.X_axis_length = 16
            shmrwDZ.Y_axis_length = 1
            shmrwDZ.Z_axis_descr = "Engine speed (rpm)"
            shmrwDZ.X_axis_descr = "Points"
            shmrwDZ.CodeBlock = determineCodeBlockByByAddress(shmrwDZ.Flash_start_address, newCodeBlocks)

            val shmrwLK = SymbolHelper()
            shmrwLK.Category = "Detected maps"
            shmrwLK.Subcategory = "Misc"
            shmrwLK.Flash_start_address = (mrwDZAddress + 40).toLong()

            shmrwLK.Varname = "Grid table for corrected airmass mroM_LK (mrwLKstzv) [" + determineNumberByFlashBank(shmrwLK.Flash_start_address, newCodeBlocks) + "]"
            shmrwLK.Length = 26
            shmrwLK.X_axis_length = 13
            shmrwLK.Y_axis_length = 1
            shmrwLK.Z_axis_descr = "Airmass (mg/stroke)"
            shmrwLK.X_axis_descr = "Points"
            shmrwLK.Correction = 0.1
            shmrwLK.CodeBlock = determineCodeBlockByByAddress(shmrwLK.Flash_start_address, newCodeBlocks)

            newSymbols.add(shmrwDZ)
            newSymbols.add(shmrwLK)

            offset3 = mrwDZAddress + 1
        }
        /*
        val mrwMERKFAddress = Tools.findSequence(allBytes, offset2, bytesOf(0x10, 0x27, 0x10, 0x27, 0x2C, 0xEC, 0x0A, 0x00), bytesOf(1, 1, 1, 1, 1, 1, 1, 1))

        if (mrwMERKFAddress > 0) {

            mrwMERKFfound = true
            val shmrwMERKF = SymbolHelper()
            shmrwMERKF.Category = "Detected maps"
            shmrwMERKF.Subcategory = "Misc"
            shmrwMERKF.Flash_start_address = (mrwMERKFAddress + 52).toLong()

            shmrwMERKF.Varname = "AG4 Transmission downshift map (mrwM_ER_KF) [" + determineNumberByFlashBank(shmrwMERKF.Flash_start_address, newCodeBlocks) + "]"
            shmrwMERKF.Length = 200
            shmrwMERKF.X_axis_length = 10
            shmrwMERKF.Y_axis_length = 10
            shmrwMERKF.X_axis_address = mrwMERKFAddress + 32
            shmrwMERKF.Y_axis_address = mrwMERKFAddress + 8
            shmrwMERKF.XaxisUnits = "RPM"
            shmrwMERKF.YaxisUnits = "mg/st"
            shmrwMERKF.Z_axis_descr = "IQ (mg/stroke)"
            shmrwMERKF.X_axis_descr = "Engine speed (RPM)"
            shmrwMERKF.Y_axis_descr = "Injected Quantity (mg/stroke)"
            shmrwMERKF.Y_axis_correction = 0.01
            shmrwMERKF.Correction = 0.01
            shmrwMERKF.CodeBlock = determineCodeBlockByByAddress(shmrwMERKF.Flash_start_address, newCodeBlocks)

            newSymbols.add(shmrwMERKF)

            val shmrwMEHKF = SymbolHelper()
            shmrwMEHKF.Category = "Detected maps"
            shmrwMEHKF.Subcategory = "Misc"
            shmrwMEHKF.Flash_start_address = (mrwMERKFAddress + 300).toLong()

            shmrwMEHKF.Varname = "AG4 Transmission upshift map (mrwM_EH_KF) [" + determineNumberByFlashBank(shmrwMEHKF.Flash_start_address, newCodeBlocks) + "]"
            shmrwMEHKF.Length = 200
            shmrwMEHKF.X_axis_length = 10
            shmrwMEHKF.Y_axis_length = 10
            shmrwMEHKF.X_axis_address = mrwMERKFAddress + 280
            shmrwMEHKF.Y_axis_address = mrwMERKFAddress + 256
            shmrwMEHKF.XaxisUnits = "RPM"
            shmrwMEHKF.YaxisUnits = "mg/st"
            shmrwMEHKF.Z_axis_descr = "IQ (mg/stroke)"
            shmrwMEHKF.X_axis_descr = "Engine speed (RPM)"
            shmrwMEHKF.Y_axis_descr = "Injected Quantity (mg/stroke)"
            shmrwMEHKF.Y_axis_correction = 0.01
            shmrwMEHKF.Correction = 0.01
            shmrwMEHKF.CodeBlock = determineCodeBlockByByAddress(shmrwMEHKF.Flash_start_address, newCodeBlocks)

            newSymbols.add(shmrwMEHKF)

            offset2 = mrwMERKFAddress + 1
        }*/

        else found = false
    }
    return mrwMERKFfound
}
