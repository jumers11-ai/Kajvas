package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*
import java.util.Locale

// Port of EDC15PFileParser.NameKnownMaps, part 1: C# lines 1221-2570 (standalone `Length == 700` block,
// then the `if/else if` chain on sh.Length from 570 down to 144). See CONTRACT.md "NameKnownMaps split".

/** C# `double.ToString()` (invariant): integral values without ".0", no exponent for the ranges used here. */
private fun c1DoubleToString(d: Double): String {
    if (d.isNaN()) return "NaN"
    if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
    var s = d.toString()
    if (s.contains('E') || s.contains('e')) s = java.math.BigDecimal(s).toPlainString()
    if (s.endsWith(".0")) s = s.substring(0, s.length - 2)
    return s
}

/**
 * Loop body of the C# NameKnownMaps for ONE symbol (part 1).
 * Returns true when one of this part's chain branches (sh.Length == 570 ... 144) was taken (so parts 2..4 must be skipped).
 */
internal fun Edc15pParser.nameKnownMapsPart1(
    sh: SymbolHelper, ctx: NameCtx, allBytes: ByteArray,
    newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>,
): Boolean {
    if (sh.Length == 700) // 25*14
    {
        sh.Category = "Detected maps"
        sh.Subcategory = "Misc"
        sh.Varname = "Launch control map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
        sh.Y_axis_correction = 0.156250

        sh.Correction = 0.01
        sh.X_axis_descr = "Engine speed (rpm)"

        sh.Y_axis_descr = "Approx. vehicle speed (km/h)"

        sh.Z_axis_descr = "IQ limit"
        sh.YaxisUnits = "km/h"
        sh.XaxisUnits = "rpm"
    }

    if (sh.Length == 570)
    {
        if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {

            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"
            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }
        else if (sh.X_axis_ID / 256 == 0xC4 && sh.Y_axis_ID / 256 == 0xEA)
        {

            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }
        else if (sh.X_axis_ID / 256 == 0xC4 && sh.Y_axis_ID / 256 == 0xEC)
        {

            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }
        return true
    }
    else if (sh.Length == 480)
    {
        if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {

            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            //IAT, ECT or Fuel temp?

            val tempRange = getTemperatureDurRange(injDurCount - 1)
            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Y_axis_descr = "Requested Quantity mg/stroke"
            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }
        else if (sh.X_axis_ID / 256 == 0xC4 && sh.Y_axis_ID / 256 == 0xEA)
        {

            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            //IAT, ECT or Fuel temp?

            val tempRange = getTemperatureDurRange(injDurCount - 1)
            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Y_axis_descr = "Requested Quantity mg/stroke"
            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }

        return true
    }
    else if (sh.Length == 448)
    {
        if (sh.MapSelector.NumRepeats == 10)
        {
            // SOI maps detected
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Start of injection (SOI)", sh.CodeBlock, newSymbols, false)

            //based on coolant temperature
            val tempRange = getTemperatureSOIRange(sh.MapSelector, injDurCount - 1)
            sh.Varname = "Start of injection (SOI) " + c1DoubleToString(tempRange) + " °C [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

            sh.Correction = -0.023437
            sh.Offset = 78.0

            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.X_axis_correction = 0.01 // TODODONE : Check for x or y
            sh.XaxisUnits = "mg/st"

            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Z_axis_descr = "Start position (degrees BTDC)"
        }
        else if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"

        }
        else if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xEB)
        {
            if (sh.MapSelector.NumRepeats == 6)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var hghtCorCount = getMapNameCountForCodeBlock("Injection correction map (Height)", sh.CodeBlock, newSymbols, false)
                hghtCorCount--

                sh.Varname = "Injection correction map (Height) " + String.format(Locale.ROOT, "%02d", hghtCorCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.X_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"

            }
            else if (sh.MapSelector.NumRepeats == 5)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var dynAdvCount = getMapNameCountForCodeBlock("Injection dynamic advance map", sh.CodeBlock, newSymbols, false)
                dynAdvCount--

                sh.Varname = "Injection dynamic advance map " + String.format(Locale.ROOT, "%02d", dynAdvCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.X_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.Offset = -78.0
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"

            }
            else if (sh.MapSelector.NumRepeats == 4)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var iatCorCount = getMapNameCountForCodeBlock("Injection correction map (Air Temperature)", sh.CodeBlock, newSymbols, false)
                iatCorCount--

                sh.Varname = "Injection correction map (Air Temperature) " + String.format(Locale.ROOT, "%02d", iatCorCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.X_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"

            }

        }
        return true
    }
    else if (sh.Length == 416)
    {
        val strAddrTest = hex8(sh.Flash_start_address)
        if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xDA)
        {
            // this is IQ by MAF limiter!
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            var smokeCount = getMapNameCountForCodeBlock("Smoke limiter", sh.CodeBlock, newSymbols, false)

            sh.Varname = "Smoke limiter [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            if (sh.MapSelector != null)
            {
                if (sh.MapSelector.MapIndexes != null)
                {
                    if (sh.MapSelector.MapIndexes!!.size > 1)
                    {
                        if (!mapSelectorIndexEmpty(sh))
                        {
                            val tempRange = getTemperatureSOIRange(sh.MapSelector, smokeCount - 1)
                            sh.Varname = "Smoke limiter " + c1DoubleToString(tempRange) + " °C [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                        }
                    }
                }
            }
            sh.Z_axis_descr = "Maximum IQ (mg)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.X_axis_descr = "Airflow mg/stroke"
            sh.Correction = 0.01
            sh.X_axis_correction = 0.1
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"

        }
        else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xDA)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            // if x axis = upto 3000 -> MAP limit, not MAF limit
            if (getMaxAxisValue(allBytes, sh, AxisIdent.Y_Axis) < 4000)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Limiters"
                sh.Varname = "IQ by MAP limiter [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.01
                sh.X_axis_descr = "Boost pressure"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.Z_axis_descr = "Maximum IQ (mg)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mbar"

            }
            else
            {
                var iqMAFLimCount = getMapNameCountForCodeBlock("IQ by MAF limiter", sh.CodeBlock, newSymbols, false)
                sh.Varname = "IQ by MAF limiter " + iqMAFLimCount.toString() + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

                sh.Z_axis_descr = "Maximum IQ (mg)"
                sh.Correction = 0.01
                sh.X_axis_correction = 0.1
                sh.XaxisUnits = "mg/st"
                sh.X_axis_descr = "Airflow mg/stroke"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
            }

        }
        else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xEA)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Turbo"
            sh.Varname = "N75 duty cycle [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Z_axis_descr = "Duty cycle %"
            sh.Correction = -0.01
            sh.Offset = 100.0

            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
        }

        else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID == 0xE9D4)
        {
            // x axis should start with 0!
            sh.Category = "Detected maps"
            sh.Subcategory = "Turbo"
            sh.Varname = "N75 duty cycle [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Z_axis_descr = "Duty cycle %"
            sh.Correction = -0.01
            sh.Offset = 100.0

            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
        }
        else if ((sh.X_axis_ID / 256 == 0xEC) && (sh.Y_axis_ID / 256 == 0xC0 || sh.Y_axis_ID / 256 == 0xE9))
        {
            // x axis should start with 0!
            if (allBytes.u8(sh.Y_axis_address) == 0 && allBytes.u8(sh.Y_axis_address + 1) == 0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var egrCount = getMapNameCountForCodeBlock("EGR", sh.CodeBlock, newSymbols, false)
                sh.Varname = "EGR " + String.format(Locale.ROOT, "%02d", egrCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.1
                sh.X_axis_correction = 0.01
                sh.Z_axis_descr = "Mass Air Flow (mg/stroke)"
                sh.X_axis_descr = "IQ (mg/stroke)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"
            }
        }
        else if (sh.X_axis_ID / 256 == 0xEA && sh.Y_axis_ID / 256 == 0xE9)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Start of injection (SOI)", sh.CodeBlock, newSymbols, false)
            //IAT, ECT or Fuel temp?
            val tempRange = getTemperatureSOIRange(sh.MapSelector, injDurCount - 1)
            sh.Varname = "Start of injection (SOI) " + c1DoubleToString(tempRange) + " °C [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = -0.023437
            sh.Offset = 78.0

            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.X_axis_correction = 0.01 // TODODONE : Check for x or y
            sh.XaxisUnits = "mg/st"

            sh.Z_axis_descr = "Start position (degrees BTDC)"
        }
        else if (sh.X_axis_ID / 256 == 0xEA && sh.Y_axis_ID / 256 == 0xE8)
        {
            // EGR or N75
            if (allBytes.u8(sh.X_axis_address) == 0 && allBytes.u8(sh.X_axis_address + 1) == 0)
            {
                // EGR
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var egrCount = getMapNameCountForCodeBlock("EGR", sh.CodeBlock, newSymbols, false)
                sh.Varname = "EGR " + String.format(Locale.ROOT, "%02d", egrCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.1
                sh.X_axis_correction = 0.01
                sh.Z_axis_descr = "Mass Air Flow (mg/stroke)"
                sh.X_axis_descr = "IQ (mg/stroke)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"

            }
            else
            {
                //N75
                sh.Category = "Detected maps"
                sh.Subcategory = "Turbo"
                sh.Varname = "N75 duty cycle [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Z_axis_descr = "Duty cycle %"
                sh.Correction = -0.01
                sh.Offset = 100.0

                sh.X_axis_correction = 0.01
                sh.X_axis_descr = "IQ (mg/stroke)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"

            }
        }

        return true
    }
    else if (sh.Length == 390)
    {

        if (sh.X_axis_length == 13 && sh.Y_axis_length == 15)
        {

            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }

        else if ((sh.X_axis_ID / 256 == 0xEC) && (sh.Y_axis_ID / 256 == 0xC0))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            var egrCount = getMapNameCountForCodeBlock("EGR", sh.CodeBlock, newSymbols, false)
            sh.Varname = "EGR " + String.format(Locale.ROOT, "%02d", egrCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.1
            sh.X_axis_correction = 0.01
            sh.Z_axis_descr = "Mass Air Flow (mg/stroke)"
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
        }

        return true
    }
    else if (sh.Length == 384)
    {
        if (sh.X_axis_length == 12 && sh.Y_axis_length == 16)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Inverse driver wish [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.01
            sh.X_axis_correction = 0.01
            sh.Z_axis_descr = "Throttle  position"
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"

            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
        }
        else if (sh.X_axis_length == 16 && sh.Y_axis_length == 12)
        {
            if ((sh.X_axis_ID / 256 == 0xEA) && (sh.Y_axis_ID / 256 == 0xDA))
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Limiters"
                var smokeCount = getMapNameCountForCodeBlock("Smoke limiter", sh.CodeBlock, newSymbols, false)

                sh.Varname = "Smoke limiter [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                if (sh.MapSelector != null)
                {
                    if (sh.MapSelector.MapIndexes != null)
                    {
                        if (sh.MapSelector.MapIndexes!!.size > 1)
                        {
                            if (!mapSelectorIndexEmpty(sh))
                            {
                                val tempRange = getTemperatureSOIRange(sh.MapSelector, smokeCount - 1)
                                sh.Varname = "Smoke limiter " + c1DoubleToString(tempRange) + " °C [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                            }
                        }
                    }
                }
                sh.Z_axis_descr = "Maximum IQ (mg)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Airflow mg/stroke"
                sh.Correction = 0.01
                sh.X_axis_correction = 0.1
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"
            }
            else if ((sh.X_axis_ID / 256 == 0xEC) && (sh.Y_axis_ID / 256 == 0xC0))
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var egrCount = getMapNameCountForCodeBlock("EGR", sh.CodeBlock, newSymbols, false)
                sh.Varname = "EGR " + String.format(Locale.ROOT, "%02d", egrCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.1
                sh.X_axis_correction = 0.01
                sh.Z_axis_descr = "Mass Air Flow (mg/stroke)"
                sh.X_axis_descr = "IQ (mg/stroke)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"
            }
        }
        return true
    }
    else if (sh.Length == 360)
    {

        if (sh.X_axis_length == 12 && sh.Y_axis_length == 15)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }

        return true
    }
    else if (sh.Length == 352)
    {
        if (sh.X_axis_length == 16 && sh.Y_axis_length == 11)
        {
            if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var egrCount = getMapNameCountForCodeBlock("EGR", sh.CodeBlock, newSymbols, false)
                sh.Varname = "EGR " + String.format(Locale.ROOT, "%02d", egrCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.1
                sh.X_axis_correction = 0.01
                sh.Z_axis_descr = "Mass Air Flow (mg/stroke)"
                sh.X_axis_descr = "IQ (mg/stroke)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"
            }
            else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xEA)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Turbo"
                sh.Varname = "N75 duty cycle [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Z_axis_descr = "Duty cycle %"
                sh.Correction = -0.01
                sh.Offset = 100.0
                sh.X_axis_correction = 0.01
                sh.X_axis_descr = "IQ (mg/stroke)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "mg/st"
            }
        }
        return true
    }
    else if (sh.Length == 320)
    {
        if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Turbo"
            sh.Varname = "Boost target map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Boost target (mbar)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
            ctx.boosttagetmaploc = sh.X_axis_address.toLong()
        }
        else if (sh.X_axis_ID / 256 == 0xEA && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Turbo"
            sh.Varname = "Boost target map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Boost target (mbar)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
            ctx.boosttagetmaploc = sh.X_axis_address.toLong()
        }
        else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xDA)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "IQ by MAP limiter [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.01
            sh.X_axis_descr = "Boost pressure"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Maximum IQ (mg)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mbar"
        }
        else
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "MAF airmass correction by temperature [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_descr = "Temperature (celsius)"
            sh.Y_axis_descr = "Airflow (mg/stroke)"
            sh.Z_axis_descr = "Corrected Airflow (mg/stroke)"
            sh.Y_axis_correction = 0.1
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Correction = 0.1
            sh.XaxisUnits = "°C"
            sh.YaxisUnits = "mgst"

        }

        return true
    }
    else if (sh.Length == 308)
    {
        sh.Category = "Detected maps"
        sh.Subcategory = "Limiters"

        sh.Varname = "SOI limiter (temperature) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
        sh.Correction = -0.023437
        sh.Offset = 78.0
        sh.Y_axis_descr = "Engine speed (rpm)"
        sh.X_axis_descr = "Temperature" //IAT, ECT or Fuel temp?
        sh.X_axis_correction = 0.1
        sh.X_axis_offset = -273.1
        sh.Z_axis_descr = "SOI limit (degrees)"
        sh.YaxisUnits = "rpm"
        sh.XaxisUnits = "°C"
        return true
    }
    else if (sh.Length == 286)
    {
        if (sh.X_axis_length == 0x0d && sh.Y_axis_length == 0x0b)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Driver wish [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.01
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "Throttle  position"
            sh.Z_axis_descr = "Requested IQ (mg)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "TPS %"
        }
        return true
    }
    else if (sh.Length == 280) // boost target can be 10x14 as well in Seat maps
    {
        if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Turbo"
            sh.Varname = "Boost target map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "] " + hex8(sh.Flash_start_address) + " " + hex4(sh.X_axis_ID) + " " + hex4(sh.Y_axis_ID)
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Boost target (mbar)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "mg/st"
        }
        return true
    }
    else if (sh.Length == 260) // EXPERIMENTAL
    {
        if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"

        }
        return true
    }
    else if (sh.Length == 256)
    {
        sh.Category = "Detected maps"
        sh.Subcategory = "Misc"
        sh.Varname = "Driver wish [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
        sh.Correction = 0.01
        sh.X_axis_correction = 0.01
        sh.X_axis_descr = "Throttle  position"
        sh.Z_axis_descr = "Requested IQ (mg)"
        sh.Y_axis_descr = "Engine speed (rpm)"
        sh.YaxisUnits = "rpm"
        sh.XaxisUnits = "TPS %"

        return true
    }
    else if (sh.Length == 240)
    {
        if (sh.X_axis_length == 12 && sh.Y_axis_length == 10)
        {
            if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Driver wish [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.01
                sh.X_axis_correction = 0.01
                sh.X_axis_descr = "Throttle  position"
                sh.Z_axis_descr = "Requested IQ (mg)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "TPS %"
            }
        }

        return true
    }
    else if (sh.Length == 220) // EXPERIMENTAL
    {
        if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"

        }
        else if (sh.X_axis_ID / 256 == 0xE9 && sh.Y_axis_ID / 256 == 0xE9)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Diagnostics"
            sh.Varname = "Measurement Blocks 190-199 values [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Offset = -3840.0
            sh.X_axis_descr = "Measurement block number"
            sh.Y_axis_descr = "Diagnostic Value Slot number"
            sh.Z_axis_descr = "Diagnostic Value Type (ID) (-3585 = Unused)"

        }
        return true
    }
    else if (sh.Length == 216)
    {
        if (sh.X_axis_length == 12 && sh.Y_axis_length == 9)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Driver wish [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.01
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "Throttle  position"
            sh.Z_axis_descr = "Requested IQ (mg)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "TPS %"
        }

        return true
    }
    else if (sh.Length == 200)
    {
        if (sh.X_axis_ID / 256 == 0xC0 && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Boost limit map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

            sh.Y_axis_descr = "Atmospheric pressure (mbar)"
            sh.Z_axis_descr = "Maximum boost pressure (mbar)"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mbar"
        }
        else if (sh.X_axis_ID / 256 == 0xC0 && sh.Y_axis_ID / 256 == 0xEA)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Boost limit map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

            sh.Y_axis_descr = "Atmospheric pressure (mbar)"
            sh.Z_axis_descr = "Maximum boost pressure (mbar)"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mbar"
        }
        else if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {

            if (getMaxAxisValue(allBytes, sh, AxisIdent.X_Axis) > 3500) // was 5000
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel" // was Limiters
                // was limiter
                var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
                injDurCount--

                sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.023438
                sh.Y_axis_correction = 0.01
                sh.Y_axis_descr = "IQ (mg/stroke)"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"

                sh.X_axis_descr = "Engine speed (rpm)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mg/st"

            }
            else
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
                injDurCount--

                sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.X_axis_descr = "Engine speed (rpm)"

                sh.Y_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mg/st"

            }
        }
        else if (sh.X_axis_ID / 256 == 0xC4 && sh.Y_axis_ID / 256 == 0xEA)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }
        else if (sh.X_axis_ID / 256 == 0xC4 && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"
        }
        else if ((sh.X_axis_ID / 256 == 0xEC) && (sh.Y_axis_ID / 256 == 0xC2 || sh.Y_axis_ID / 256 == 0xC1))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Limit of overboost protection (zmwVEPLSKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "VNT Actuator Duty Cycle (%)"
            sh.Y_axis_descr = "Engine speed (rpm)"

            sh.Z_axis_descr = "Pressure limit (mbar)"
            sh.XaxisUnits = "%"
            sh.YaxisUnits = "rpm"
        }
        else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Overboost debouncing limit (zmwVETSuKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 10.0
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Y_axis_descr = "Pressure of the boost overrrun (mbar)"

            sh.Z_axis_descr = "Turbo debouncing time (ms)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mbar"
        }
        else if ((sh.X_axis_ID == 0xC1AE || sh.X_axis_ID == 0xC178 || sh.X_axis_ID == 0xC1BE) && (sh.Y_axis_ID / 256 == 0xEC))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Fuel Temperature overheating protection map (mrwBKT_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Correction = 0.0001
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Y_axis_descr = "Fuel temperature (°C)"

            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "°C"
        }
        else if ((sh.X_axis_ID == 0xC1CE || sh.X_axis_ID == 0xC198 || sh.X_axis_ID == 0xC1DE) && (sh.Y_axis_ID / 256 == 0xEC))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Fuel tank inlet temp overheat protection map (mrwBTT_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Correction = 0.0001
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Y_axis_descr = "Fuel temperature (°C)"

            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "°C"
        }
        else if (sh.X_axis_ID / 256 == 0xC2 && sh.Y_axis_ID / 256 == 0xC1)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Desired speed message to transmission via CAN (mrwBCV_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.X_axis_correction = 0.0001

            sh.X_axis_descr = "none"
            sh.Y_axis_descr = "Speed (km/h)"

            sh.XaxisUnits = "-"
            sh.YaxisUnits = "KMH"
        }
        else if ((sh.X_axis_ID / 256 == 0xEC) && (sh.Y_axis_ID / 256 == 0xC0 || sh.Y_axis_ID / 256 == 0xE9))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "EGR PWM Basic Map (arwSTTVKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

            sh.X_axis_correction = 0.01
            sh.Correction = 0.01
            sh.X_axis_descr = "Injected Quantity (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"

            sh.Z_axis_descr = "EGR PWM (%)"
            sh.XaxisUnits = "mgst"
            sh.YaxisUnits = "RPM"
        }
        else if ((sh.X_axis_ID / 256 == 0xEC) && (sh.Y_axis_ID / 256 == 0xF9))
        {
            var AG4count = getMapNameCountForCodeBlock("mrw Map - ", sh.CodeBlock, newSymbols, false)
            AG4count--
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.XaxisUnits = "RPM"
            sh.YaxisUnits = "mg/st"
            sh.X_axis_descr = "Engine speed (RPM)"
            sh.Y_axis_descr = "Injected Quantity (mg/stroke)"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.01
            if (AG4count % 3 == 0)
            {
                sh.Varname = "mrw Map - AG4 Transmission downshift map (mrwM_ER_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwM_ER_KF"
                sh.Z_axis_descr = "IQ (mg/stroke)"
            }
            if (AG4count % 3 == 1)
            {
                sh.Varname = "mrw Map - AG4 Transmission upshift map (mrwM_EH_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwM_EH_KF"
                sh.Z_axis_descr = "IQ (mg/stroke)"
            }
            if (AG4count % 3 == 2)
            {
                sh.Varname = "mrw Map -  Injected Fuel Volume Correction at 100°C (mrwKTB_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwKTB_KF"
                sh.Z_axis_descr = "IQ correction (mg/st)"
            }
        }

        return true
    }
    else if (sh.Length == 198) // EXPERIMENTAL
    {
        if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
            injDurCount--

            sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.023437
            sh.X_axis_descr = "Engine speed (rpm)"

            sh.Y_axis_descr = "Requested Quantity mg/stroke"

            sh.Z_axis_descr = "Duration (crankshaft degrees)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mg/st"

        }
        return true
    }
    else if (sh.Length == 192)
    {
        if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Driver wish [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.01
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "Throttle  position"
            sh.Z_axis_descr = "Requested IQ (mg)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "TPS %"

        }
        if (sh.X_axis_ID / 256 == 0xC2 && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Torque moment driving behavior map (mrwFGFVHKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Correction = 0.01
            sh.X_axis_correction = 0.01
            sh.Y_axis_correction = 0.01
            sh.X_axis_descr = "Throttle  position"
            sh.Z_axis_descr = "Torque (nm)"
            sh.Y_axis_descr = "Vehicle speed (km/h)"
            sh.YaxisUnits = "KMH"
            sh.XaxisUnits = "TPS %"

        }

        return true
    }
    else if (sh.Length == 180)
    {
        if (sh.X_axis_length == 9 && sh.Y_axis_length == 10)
        {
            if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var sIQCount = getMapNameCountForCodeBlock("Start IQ ", sh.CodeBlock, newSymbols, false)
                sh.Varname = "Start IQ (" + sIQCount.toString() + ") [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.01
                sh.X_axis_descr = "CT (celcius)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Requested IQ (mg)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "degC"
            }
            else if (sh.X_axis_ID / 256 == 0xC0 && sh.Y_axis_ID / 256 == 0xEC)
            {
                // atm boost limit R3 file versions
                sh.Category = "Detected maps"
                sh.Subcategory = "Limiters"
                sh.Varname = "Boost limit map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

                sh.Y_axis_descr = "Atmospheric pressure (mbar)"
                sh.Z_axis_descr = "Maximum boost pressure (mbar)"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mbar"
            }
            else if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
                injDurCount--

                sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.X_axis_descr = "Engine speed (rpm)"

                sh.Y_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mg/st"
            }
            else if (sh.X_axis_ID / 256 == 0xC4 && sh.Y_axis_ID / 256 == 0xEA)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
                injDurCount--

                sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.X_axis_descr = "Engine speed (rpm)"

                sh.Y_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mg/st"
            }
        }
        else if (sh.X_axis_length == 10 && sh.Y_axis_length == 9)
        {
            if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
                injDurCount--

                sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.X_axis_descr = "Engine speed (rpm)"

                sh.Y_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mg/st"
            }
        }
        return true
    }
    else if (sh.Length == 176)
    {
        if (sh.X_axis_length == 8 && sh.Y_axis_length == 11)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Calculation of specific consuption (for CAN) (mrwKFVB_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_correction = 0.01
            sh.XaxisUnits = "mg/st"
            sh.X_axis_descr = "Requested quantity (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.Correction = 0.0002
            sh.Z_axis_descr = "IQ to Nm ratio (mg/stroke/Nm)"
        }

        return true
    }
    else if (sh.Length == 162)
    {
        if (sh.X_axis_length == 9 && sh.Y_axis_length == 9)
        {
            if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var sIQCount = getMapNameCountForCodeBlock("Start IQ ", sh.CodeBlock, newSymbols, false)
                sh.Varname = "Start IQ (" + sIQCount.toString() + ") [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Correction = 0.01
                sh.X_axis_descr = "CT (celcius)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Requested IQ (mg)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "degC"
            }
        }

        return true
    }
    else if (sh.Length == 160)
    {
        if (sh.X_axis_length == 8 && sh.Y_axis_length == 10)
        {
            if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var injDurCount = getMapNameCountForCodeBlock("Injector duration", sh.CodeBlock, newSymbols, false)
                injDurCount--
                sh.Varname = "Injector duration " + String.format(Locale.ROOT, "%02d", injDurCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.023437
                sh.X_axis_descr = "Engine speed (rpm)"

                sh.Y_axis_descr = "Requested Quantity mg/stroke"

                sh.Z_axis_descr = "Duration (crankshaft degrees)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mg/st"
            }
        }
        else if (sh.X_axis_length == 10 && sh.Y_axis_length == 8)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Fuel"
            sh.Varname = "BIP SOI Correction Map (zmwBPKorKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_correction = 0.023437
            sh.X_axis_offset = -78.0
            sh.Correction = 0.00390625
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.X_axis_descr = "Crankshaft degrees"
            sh.Z_axis_descr = "BIP calculation"

            sh.YaxisUnits = "rpm"
            sh.XaxisUnits = "°BTDC"
        }
        return true
    }
    else if (sh.Length == 144)
    {
        if (sh.X_axis_length == 9 && sh.Y_axis_length == 8)
        {
            if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                sh.Varname = "Fuel volume correction map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "zmwMKOR_KF"
                sh.Z_axis_descr = "IQ correction per 100K"
                sh.Correction = 0.002441
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_correction = 0.01
                sh.X_axis_descr = "IQ (mg/stroke)"
            }
        }
        else if (sh.X_axis_length == 8 && sh.Y_axis_length == 9)
        {
            if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                var sIQCount = getMapNameCountForCodeBlock("Start IQ ", sh.CodeBlock, newSymbols, false)
                sh.Varname = "Start IQ (" + sIQCount.toString() + ") [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.X_axis_descr = "CT (celcius)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Requested IQ (mg)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.Correction = 0.01
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "degC"
            }
        }
        else if (sh.X_axis_length == 3 && sh.Y_axis_length == 24)
        {
            // Tq Lim
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Torque limiter [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Z_axis_descr = "Maximum IQ (mg)"
            sh.Y_axis_descr = "Atm. pressure (mbar)"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Correction = 0.01
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mbar"
        }

        return true
    }


    return false
}
