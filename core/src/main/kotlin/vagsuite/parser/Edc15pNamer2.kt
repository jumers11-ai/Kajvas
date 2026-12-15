package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*
import java.util.Locale

/**
 * Port of the second part of C# EDC15PFileParser.NameKnownMaps' per-symbol loop body
 * (EDC15PFileParser.cs lines 2571-3580: chain branches `sh.Length == 128` ... `sh.Length == 48`).
 * Returns true when one of this part's chain branches matched (so the next parts must be skipped).
 * `boosttagetmaploc` / `eb96CylHeadPresent` live in [ctx].
 */
internal fun Edc15pParser.nameKnownMapsPart2(
    sh: SymbolHelper, ctx: NameCtx, allBytes: ByteArray,
    newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>,
): Boolean {
    if (sh.Length == 128)
    {
        if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC1)
        {
            // check for valid axis data on temp data
            if (isValidTemperatureAxis(allBytes, sh, AxisIdent.Y_Axis))
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Limiters"
                var maflimTempCount = getMapNameCountForCodeBlock("MAF correction by temperature", sh.CodeBlock, newSymbols, false)
                maflimTempCount--
                sh.Varname = "MAF correction by temperature " + String.format(Locale.ROOT, "%02d", maflimTempCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Z_axis_descr = "Limit"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Intake air temperature" //IAT, ECT or Fuel temp?
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Correction = 0.01
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "°C"
            }

        }
        else if (sh.X_axis_ID / 256 == 0xEA && sh.Y_axis_ID / 256 == 0xC1)
        {
            // check for valid axis data on temp data
            if (isValidTemperatureAxis(allBytes, sh, AxisIdent.Y_Axis))
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Limiters"
                var maflimTempCount = getMapNameCountForCodeBlock("MAF correction by temperature", sh.CodeBlock, newSymbols, false)
                maflimTempCount--
                sh.Varname = "MAF correction by temperature " + String.format(Locale.ROOT, "%02d", maflimTempCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Z_axis_descr = "Limit"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Intake air temperature" //IAT, ECT or Fuel temp?
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Correction = 0.01
                sh.YaxisUnits = "rpm"
                sh.XaxisUnits = "°C"
            }

        }
        else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC0) // EXPERIMENTAL
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Expected fuel temperature (zmwMKBT_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "zmwMKBT_KF"
            sh.Correction = 0.1
            sh.Offset = -273.1
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.X_axis_correction = 0.01
            sh.XaxisUnits = "mg/st"
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Z_axis_descr = "Fuel temperature °C"


        }
        else if ((sh.X_axis_ID / 256 == 0xEA || sh.X_axis_ID / 256 == 0xEB) && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Boost correction by water temperature (ldwTW_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "ldwTW_KF"
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Temperature (°C)"
            sh.YaxisUnits = "°C"
            sh.X_axis_correction = 0.01
            sh.Correction = 0.01
            sh.XaxisUnits = "mg/st"
            sh.X_axis_descr = "IQ (mg/stroke)"
            sh.Z_axis_descr = "Limitation of Boost (in %)"
        }
        else if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xC1)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            var sodSwellCount = getMapNameCountForCodeBlock("Start of delivery turn swell map", sh.CodeBlock, newSymbols, false)
            sodSwellCount--
            sh.Varname = "Start of delivery turn swell map " + String.format(Locale.ROOT, "%02d", sodSwellCount) + " (fnwUMDR_KF / fnwUMRMEKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "fnwUMDR_KF / fnwUMRMEKF"
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.01;
            sh.XaxisUnits = "mbar"
            sh.X_axis_descr = "Ambient pressure (mBar)"
            sh.Z_axis_descr = "Number of engine rotations"
        }
        else if (sh.X_axis_ID / 256 == 0xC5 && sh.Y_axis_ID / 256 == 0xC0)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            //int sodSwellCount = GetMapNameCountForCodeBlock("Start of delivery turn swell map", sh.CodeBlock, newSymbols, false);
            //sodSwellCount--;
            sh.Varname = "Start of delivery ATM pressure correction map (fnwSWSN_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "fnwSWSN_KF"
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            sh.Correction = 0.0234375
            sh.XaxisUnits = "mbar"
            sh.X_axis_descr = "Ambient pressure (mBar)"
            sh.Z_axis_descr = "Crankshaft Degrees"
        }
        else if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xC1)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Engine Oil thermal load map (siwOEL_tKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "siwOEL_tKF"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "RPM"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Engine Oil Temperature (°C)"
            sh.Z_axis_descr = "Engine Oil thermal load index (counts into variable oil change interval)"
        }
        else if ((sh.X_axis_ID == 0xC1B6 && sh.Y_axis_ID == 0xC19E) || (sh.X_axis_ID == 0xC1C6 && sh.Y_axis_ID == 0xC1AE))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Radiator fan-caster correction map (kuwNLKORKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwNLKORKF"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Top of cylinder head Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Ambient Intake Temperature (°C)"
            sh.Z_axis_descr = "Correction (s)"
        }
        else if (sh.X_axis_ID == 0xC180 && sh.Y_axis_ID == 0xC16A)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            var rfcCount = getMapNameCountForCodeBlock("Radiator fan-caster correction map", sh.CodeBlock, newSymbols, false)
            rfcCount--
            if (rfcCount % 2 == 1)
            {
                sh.Varname = "Radiator fan-caster correction map (kuwNLKORKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "kuwNLKORKF"
                sh.Z_axis_descr = "Correction (s)"
            }
            if (rfcCount % 2 == 0)
            {
                sh.Varname = "Radiator fan-caster correction map 2 (kuwNLKORK2) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "kuwNLKORK2"
                sh.Z_axis_descr = "Correction (s)"
            }
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Top of cylinder head Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Ambient Intake Temperature (°C)"
        }
        else if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xE9)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Hydraulic fan speed normalization map (kuwHyLFTKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwHyLFTKF"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "RPM"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "RPM"
            sh.X_axis_descr = "Fan speed (rpm)"
            sh.Z_axis_descr = "Offset correction"
        }
        else if ((sh.X_axis_ID == 0xC19E && sh.Y_axis_ID == 0xE9E6 ) || (sh.X_axis_ID == 0xC16A && sh.Y_axis_ID == 0xE9D8) || (sh.X_axis_ID == 0xC1AE && sh.Y_axis_ID == 0xE9FC))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Radiator after-run pump time (kuwNLGRDKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwNLGRDKF"
            sh.Y_axis_correction = 0.015021
            //sh.X_axis_offset = -273.1;
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.X_axis_descr = "Top of cylinder head Temperature (°C)"
            sh.XaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            sh.Correction = 0.02
            sh.YaxisUnits = "l/h"
            sh.Y_axis_descr = "Water flow (l/h)"
            sh.Z_axis_descr = "Run time (s)"
            sh.X_axis_address = sh.Flash_start_address.toInt() - 16
            sh.Y_axis_address = sh.Flash_start_address.toInt() - 36
        }
        else if ((sh.X_axis_ID == 0xC19E && sh.Y_axis_ID == 0xC1B6) || (sh.X_axis_ID == 0xC1AE && sh.Y_axis_ID == 0xC1C6))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Radiator fan-caster correction map 2 (kuwNLKORK2) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwNLKORK2"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Top of cylinder head Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Ambient Intake Temperature (°C)"
            sh.Z_axis_descr = "Correction (s)"
        }
        else if ((sh.X_axis_ID == 0xE9D4 && sh.Y_axis_ID == 0xF94A) || (sh.X_axis_ID == 0xE9C6 && sh.Y_axis_ID == 0xF948) || (sh.X_axis_ID == 0xE9EA && sh.Y_axis_ID == 0xF94A))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Electric cooling fan basic speed map (kuwElGRDKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwElGRDKF"
            sh.Y_axis_descr = "Cooling output (W)"
            sh.YaxisUnits = "W"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "RPM"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Fan speed (rpm)"
        }
        else if ((sh.X_axis_ID == 0xE9CE && sh.Y_axis_ID == 0xF94A ) || (sh.X_axis_ID == 0xE9C0 && sh.Y_axis_ID == 0xF948) || (sh.X_axis_ID == 0xE9E4 && sh.Y_axis_ID == 0xF94A))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Hydraulic cooling fan basic speed map (kuwHyGRDKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwHyGRDKF"
            sh.Y_axis_descr = "Cooling output (W)"
            sh.YaxisUnits = "W"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "RPM"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Fan speed (rpm)"
        }
        else if ((sh.X_axis_ID == 0xE9C2 && sh.Y_axis_ID == 0xE9C0 ) || (sh.X_axis_ID == 0xE9B2 && sh.Y_axis_ID == 0xE9B0) || (sh.X_axis_ID == 0xE9D8 && sh.Y_axis_ID == 0xE9D6))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Relative cooling requirement control map (kuwSTEU_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwSTEU_KF"
            sh.Y_axis_correction = 0.1
            sh.X_axis_correction = 0.01
            sh.X_axis_descr = "Vehicle speed (km/h)"
            sh.XaxisUnits = "KMH"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.YaxisUnits = "°C"
            sh.Y_axis_descr = "Temperature difference (cooling vs. requirement) (°C)"
            sh.Z_axis_descr = "Desired cooling power (W)"
        }
        else if ((sh.X_axis_ID == 0xC1B6 && sh.Y_axis_ID == 0xC1CC) || (sh.X_axis_ID == 0xC1C6 && sh.Y_axis_ID == 0xC1DC))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Setpoint temperature difference will map 3 (kuwSOLL3KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwSOLL3KF"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Cylinder head water Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Ambient Temperature (°C)"
            sh.Z_axis_descr = "Setpoint temperature difference (°C)"
        }
        else if ((sh.X_axis_ID == 0xC134 && sh.Y_axis_ID == 0xEA00) || (sh.X_axis_ID == 0xC13C && sh.Y_axis_ID == 0xEA16))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Relative dynamic cooling requirement will map 4 (kuwSOLL4KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwSOLL4KF"
            sh.X_axis_correction = 0.1
            //sh.X_axis_offset = -273.1;
            sh.Y_axis_correction = 0.1
            //sh.Y_axis_offset = -273.1;
            sh.Y_axis_descr = "Cylinder head outlet control Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            //sh.Correction = 0.1;
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Water Temperature difference (°C)"
            sh.Z_axis_descr = "Correction (°C)"
        }
        else if ((sh.X_axis_ID == 0xC1CC && sh.Y_axis_ID == 0xE9B6) || (sh.X_axis_ID == 0xC1DC && sh.Y_axis_ID == 0xE9CC))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Load-dependend pre control cooling will map 2 (kuwSOLL2KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kuwSOLL2KF"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "water Temperature setpoint (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            sh.Correction = 0.1
            sh.Offset = -273.1
            sh.XaxisUnits = "°C"
            sh.X_axis_descr = "Temperature (°C)"
            sh.Z_axis_descr = "Load-dependent output Temperature (°C)"
        }
        else if ((sh.X_axis_ID == 0xF94A || sh.X_axis_ID == 0xF948) && sh.Y_axis_ID == 0xF944)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            var soll1Count = getMapNameCountForCodeBlock("Water temperature basic setpoint -", sh.CodeBlock, newSymbols, false)
            soll1Count--
            if (soll1Count % 2 == 1)
            {
                sh.Varname = "Water temperature basic setpoint - target will map 1 (kuwSOLL1KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "kuwSOLL1KF"
                sh.Z_axis_descr = "Load-dependent output Temperature (°C)"
            }
            if (soll1Count % 2 == 0)
            {
                sh.Varname = "Water temperature basic setpoint - cooler basic map (kuwGRD_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "kuwGRD_KF"
                sh.Z_axis_descr = "Temprature setpoint for cylinder head (°C)"
            }
            sh.YaxisUnits = "RPM"
            sh.XaxisUnits = "mg/st"
            sh.Y_axis_descr = "Engine speed (RPM)"
            sh.X_axis_descr = "Injected Quantity (mg/stroke)"
            sh.X_axis_correction = 0.01
            sh.Correction = 0.1
            sh.Offset = -273.1
        }
        else if ((sh.X_axis_ID == 0xC19C && sh.Y_axis_ID == 0xEA24) || (sh.X_axis_ID == 0xC1AC && sh.Y_axis_ID == 0xEA3A))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Cooler temperature characteristic field (kmwLTKOR_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kmwLTKOR_KF"
            sh.Y_axis_correction = 0.1
            sh.Y_axis_offset = -273.1
            sh.Y_axis_descr = "Temperature (°C)"
            sh.YaxisUnits = "°C"
            //sh.X_axis_correction = 0.01;
            sh.Correction = 0.1
            sh.Offset = -273.1
            sh.XaxisUnits = "mbar"
            sh.X_axis_descr = "Pressure (mBar)"
            sh.Z_axis_descr = "Output Temperature (°C)"
        }
        else if ((sh.X_axis_ID == 0xC270 && sh.Y_axis_ID == 0xC1B6) || (sh.X_axis_ID == 0xC234 && sh.Y_axis_ID == 0xC180) || (sh.X_axis_ID == 0xC27E && sh.Y_axis_ID == 0xC1C6))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Cooler setpoint correction map 2 (kmwKOR2_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kmwKOR2_KF"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.X_axis_descr = "Ambient Temperature (°C)"
            sh.XaxisUnits = "°C"
            sh.Y_axis_correction = 0.01
            sh.Correction = 0.1
            sh.Offset = -273.1
            sh.YaxisUnits = "KMH"
            sh.Y_axis_descr = "Vehicle speed (Km/h)"
            sh.Z_axis_descr = "Output Temperature (°C)"
        }
        else if ((sh.X_axis_ID == 0xC134 && sh.Y_axis_ID == 0xC136) || (sh.X_axis_ID == 0xC13C && sh.Y_axis_ID == 0xC13E))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Water control duty cycle map (kmwSTEU_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "kmwSTEU_KF"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.X_axis_descr = "Setpoint Temperature (°C)"
            sh.XaxisUnits = "°C"
            sh.Y_axis_correction = 0.1
            sh.YaxisUnits = "°C"
            sh.Y_axis_descr = "Control temperetare deviation (°C)"
            sh.Z_axis_descr = "Duty Cycle %"
        }
        else if ((sh.X_axis_ID == 0xF94A && sh.Y_axis_ID == 0xC036) || (sh.X_axis_ID == 0xF948 && sh.Y_axis_ID == 0xC032) || (sh.X_axis_ID == 0xF94A && sh.Y_axis_ID == 0xC03A))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Boost correction basic setpoint map (ldwTWGRDKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "ldwTWGRDKF"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "RPM"
            sh.Y_axis_correction = 0.01
            sh.YaxisUnits = "mgst"
            sh.Y_axis_descr = "Injected Quantity (mg/stroke)"
            sh.Z_axis_descr = "Boost correction (mbar)"
            sh.X_axis_address = sh.Flash_start_address.toInt() - 16
            sh.Y_axis_address = sh.Flash_start_address.toInt() - 36
        }
        else if ((sh.X_axis_ID == 0xF94A && sh.Y_axis_ID == 0xC032) || (sh.X_axis_ID == 0xF948 && sh.Y_axis_ID == 0xC02E))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Airmass backup values map (arwLMVGWKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "arwLMVGWKF"
            sh.X_axis_descr = "Boost pressure (mBar)"
            sh.XaxisUnits = "MBAR"
            sh.YaxisUnits = "RPM"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Airmass (mg/stroke)"
            sh.Correction = 0.1
        }
        else if ((sh.X_axis_ID == 0xC0FC && sh.Y_axis_ID == 0xC1B0) || (sh.X_axis_ID == 0xC102 && sh.Y_axis_ID == 0xC1C0))
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Oil level treshold map (mrwOELNiKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "mrwOELNiKF"
            sh.X_axis_descr = "Temperature (°C)"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.XaxisUnits = "°C"
            sh.YaxisUnits = "RPM"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Minimum Oil Level (mm)"
            sh.Correction = 0.25
        }
        /*else
        {
            sh.Category = "Debug detected maps";
            sh.Subcategory = "Misc";
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

        }*/

        return true
    }
    if (sh.Length == 150)  // 3L (1.2 TDi, three cylinder VW Lupo) has this
    {
        if (sh.X_axis_length == 3 && sh.Y_axis_length == 25)
        {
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
    if (sh.Length == 138)  // R3 (1.4 TDi, three cylinder) has this
    {
        if (sh.X_axis_length == 3 && sh.Y_axis_length == 23)
        {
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
    if (sh.Length == 132)  // R3 (1.4 TDi, three cylinder) has this
    {
        if (sh.X_axis_length == 3 && sh.Y_axis_length == 22)
        {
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
    if (sh.Length == 126)
    {
        if (sh.X_axis_length == 3 && sh.Y_axis_length == 21)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Limiters"
            sh.Varname = "Torque limiter [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Z_axis_descr = "Maximum IQ (mg)"
            sh.Y_axis_descr = "Atm. pressure (mbar)"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "rpm"
            sh.YaxisUnits = "mbar"
            sh.Correction = 0.01
        }
        return true
    }
    if (sh.Length == 120)
    {
        if (sh.X_axis_length == 3 && sh.Y_axis_length == 20)
        {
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
        else if (sh.X_axis_length == 6 && sh.Y_axis_length == 10)
        {
            if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xC5)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var advStartCount = getMapNameCountForCodeBlock("Injection advance at start map", sh.CodeBlock, newSymbols, false)
                advStartCount--
                sh.Varname = "Injection advance at start map " + String.format(Locale.ROOT, "%02d", advStartCount) + " [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "fnwSWSTxKR"
                sh.X_axis_descr = "Temperature (°C)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Crankshaft degrees (°)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_address = sh.Flash_start_address.toInt() - 11328 - (advStartCount * 120)
                sh.Correction = 0.0234375
                sh.Offset = -78.0
                sh.XaxisUnits = "°C"
                sh.YaxisUnits = "rpm"
            }
            else if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "CAN Desired engine speed map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwNwunVE"
                sh.X_axis_descr = "Temperature (°C)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Speed (rpm)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.XaxisUnits = "°C"
                sh.YaxisUnits = "rpm"
            }
        }
        else if (sh.X_axis_length == 10 && sh.Y_axis_length == 6)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Water temperature dependent load IQ increase [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "mrwBWT_KF"
            sh.X_axis_descr = "Temperature (°C)"
            sh.X_axis_correction = 0.1
            sh.X_axis_offset = -273.1
            sh.Z_axis_descr = "IQ (mg/stroke)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.Correction = 0.01
            sh.XaxisUnits = "°C"
            sh.YaxisUnits = "rpm"
        }
        /*else if (sh.X_axis_length == 10 && sh.Y_axis_length == 6)
        {
            sh.Category = "Detected maps";
            sh.Subcategory = "Misc";
            sh.Varname = "BIP [" + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";
            //sh.Z_axis_descr = "Maximum IQ (mg)";
            //sh.Y_axis_descr = "Atm. pressure (mbar)";
            //sh.X_axis_descr = "Engine speed (rpm)";
            //sh.Correction = 0.01;
            //sh.XaxisUnits = "rpm";
            //sh.YaxisUnits = "mbar";

        }*/
        return true
    }
    if (sh.Length == 110)
    {
        if (sh.X_axis_length == 11 && sh.Y_axis_length == 5)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Motor mount contol duty cycle (mlwTW_KF)[" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.X_axis_descr = "Injected quantity (mg/stroke)"
            sh.XaxisUnits = "mgst"
            sh.Z_axis_descr = "Duty cycle (%)"
            sh.X_axis_correction = 0.01
        }
        return true
    }
    if (sh.Length == 100)
    {
        if (sh.X_axis_length == 10 && sh.Y_axis_length == 5)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Acceleration limitation map (mrwBdn_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.YaxisUnits = "rpm"
            sh.X_axis_descr = "Water temperature (°C)"
            sh.XaxisUnits = "°C"
            sh.Y_axis_correction = 0.2384
            sh.X_axis_offset = -273.1
            sh.X_axis_correction = 0.1
            sh.Z_axis_descr = "IQ Limit (mg/stroke)"
            sh.Correction = 0.01
        }
        return true
    }
    if (sh.Length == 98)
    {
        if (sh.X_axis_length == 7 && sh.Y_axis_length == 7)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Generator load torque loss map (mrwDFMD_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "rpm"
            sh.Y_axis_descr = "Generator load (%)"
            sh.YaxisUnits = "%"
            sh.Y_axis_correction = 0.01
            //sh.Y_axis_correction = 0.2384;
            sh.Z_axis_descr = "Torque loss (nm)"
            sh.Correction = 0.1
            sh.X_axis_address = sh.Flash_start_address.toInt() - 14
            sh.Y_axis_address = sh.Flash_start_address.toInt() - 32
        }
        return true
    }
    if (sh.Length == 80)
    {
        if (sh.X_axis_length == 8 && sh.Y_axis_length == 5)
        {
            if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xE9)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var soll1Count = getMapNameCountForCodeBlock("ARD Ramp rate load change -", sh.CodeBlock, newSymbols, false)
                soll1Count--
                if (soll1Count % 2 == 1)
                {
                    sh.Varname = "ARD Ramp rate load change - positive quantity trend[" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFPRA_KF"
                    sh.Z_axis_descr = "mg/stroke per second"
                }
                if (soll1Count % 2 == 0)
                {
                    sh.Varname = "ARD Ramp rate load change - negative quantity trend[" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFNRA_KF"
                    sh.Z_axis_descr = "mg/stroke per second"
                }
                sh.YaxisUnits = "RPM"
                sh.XaxisUnits = "gear"
                sh.Y_axis_descr = "Engine speed (RPM)"
                sh.X_axis_descr = "Selected gear"
                sh.Correction = 0.15
            }
            else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Parallel control engine temperature correction map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "arwSTTWKF"
                sh.X_axis_descr = "Temperature (°C)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Correction (%)"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.XaxisUnits = "°C"
                sh.YaxisUnits = "rpm"
                sh.Correction = 0.01
            }
        }
        else if (sh.X_axis_length == 10 && sh.Y_axis_length == 4)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Parallel control engine altitude correction map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "arwSTPAKF"
            sh.X_axis_descr = "Ambient air pressure (mBar)"
            sh.Z_axis_descr = "Correction (%)"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "mbar"
            sh.YaxisUnits = "rpm"
            sh.Correction = 0.01
        }
        return true
    }
    if (sh.Length == 72)
    {
        if (sh.X_axis_length == 6 && sh.Y_axis_length == 6)
        {
            if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xF9)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Glow plugs glow control map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "gswTV4_KF"
                sh.Y_axis_descr = "Injected quantity (mg/stroke)"
                sh.Z_axis_descr = "Glow plug cycle (%)"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "mgst"
                sh.XaxisUnits = "rpm"
                sh.Correction = 0.01
                sh.Y_axis_correction = 0.01
            }
            else if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Cooling fan demand map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "kuwANF_KF"
                sh.X_axis_descr = "Intake Air Temperature (°C)"
                sh.Z_axis_descr = "Output demand (W)"
                sh.Y_axis_descr = "Air Pressure (mbar)"
                sh.XaxisUnits = "°C"
                sh.YaxisUnits = "mbar"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.X_axis_address = sh.Flash_start_address.toInt() - 12
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 28
            }
            /*else
            {
                sh.Category = "Debug detected maps";
                sh.Subcategory = "Misc";
                sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

            }*/
        }
        return true
    }
    if (sh.Length == 70)
    {
        if (sh.X_axis_length == 5 && sh.Y_axis_length == 7)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Engine Oil soot level map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Userdescription = "siwOEL_rKF"
            sh.X_axis_descr = "Injected quantity (mg/stroke)"
            sh.Z_axis_descr = "Engine oil soot load index"
            sh.Y_axis_descr = "Engine speed (rpm)"
            sh.XaxisUnits = "mgst"
            sh.YaxisUnits = "rpm"
            sh.X_axis_correction = 0.01
        }
        return true
    }
    if (sh.Length == 64)
    {
        if (sh.X_axis_length == 32 && sh.Y_axis_length == 1)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "MAF linearization [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
        }
        return true
    }

    if (sh.Length == 60)
    {
        if (sh.Y_axis_length == 6 && sh.X_axis_length == 5)
        {
            if (sh.Y_axis_ID == 0xC1A2 || sh.Y_axis_ID == 0xC16C)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "EGR temperature map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.X_axis_descr = "Temperature" //IAT, ECT or Fuel temp?
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Mass airflow correction"
            }
        }
        return true
    }
    if (sh.Length == 50)
    {
        if (sh.X_axis_length == 25 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID == 0xEBB8 || sh.X_axis_ID == 0xEBBA)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Ambient temperature sensor linearization map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mv"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Y_axis_correction = 4.888
            }
            else if (sh.X_axis_ID == 0xEBB4 || sh.X_axis_ID == 0xEBB6)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Water temperature sensor linearization map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mv"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Y_axis_correction = 4.888
            }
            else if (sh.X_axis_ID / 256 == 0xEC)
            {
                var sortCount = getMapNameCountForCodeBlock("  ", sh.CodeBlock, newSymbols, false)
                sortCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "  [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.X_axis_address = sh.Flash_start_address.toInt()
                if (sortCount % 2 == 1)
                {
                    sh.Varname = "Advanced thrust characteristic map  [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwSCHUPKL"
                    sh.Z_axis_descr = "Temperature corrected taget quantity (mg/stroke)"
                    sh.Category = "Detected maps"
                    sh.Subcategory = "Misc"
                    sh.X_axis_address = sh.Flash_start_address.toInt() - 50
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                }
            }
            /*else
            {
                sh.Category = "Debug detected maps";
                sh.Subcategory = "Misc";
                sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

            }*/
        }
        else if (sh.X_axis_length == 5 && sh.Y_axis_length == 5)
        {
            if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 10
                sh.X_axis_address = sh.Flash_start_address.toInt() - 24
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Water critical temperature basic map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "kuwWTFkrKF"
                sh.X_axis_descr = "Water temperature at cylinder head (°C)"
                sh.Z_axis_descr = "Critical temperature (°C)"
                sh.Y_axis_descr = "Filtered consumption (l/h)"
                sh.XaxisUnits = "°C"
                sh.YaxisUnits = "l/h"
                sh.X_axis_correction = 0.1
                //sh.X_axis_offset = -273.1;
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Y_axis_correction = 0.15
            }
            else if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 10
                sh.X_axis_address = sh.Flash_start_address.toInt() - 24
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var kuwNlCount = getMapNameCountForCodeBlock("Cooler run-on characteristic map -", sh.CodeBlock, newSymbols, false)
                kuwNlCount--
                if (kuwNlCount % 2 == 1)
                {
                    sh.Varname = "Cooler run-on characteristic map - Electic operated fan [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kuwNlEL_KF"
                    sh.Z_axis_descr = "Cooler output (%)"
                }
                if (kuwNlCount % 2 == 0)
                {
                    sh.Varname = "Cooler run-on characteristic map - Water operated fan [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kunNlHy_KF"
                    sh.Z_axis_descr = "Cooler output (%)"
                }
                sh.Y_axis_descr = "Water temperature at cylinder head (°C)"
                sh.X_axis_descr = "Ambient temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.XaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Correction = 0.01
            }
            else if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xE9)
            {
                sh.X_axis_address = sh.Flash_start_address.toInt() - 10
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 24
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var kuwNlCount = getMapNameCountForCodeBlock("Load impact detection speed/gear map -", sh.CodeBlock, newSymbols, false)
                kuwNlCount--
                if (kuwNlCount % 2 == 1)
                {
                    sh.Varname = "Load impact detection speed/gear map - Positive [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwDLS_pos"
                    sh.Z_axis_descr = "Injected Quantity (mg/stroke)"
                }
                if (kuwNlCount % 2 == 0)
                {
                    sh.Varname = "Load impact detection speed/gear map - Negative [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwDLS_neg"
                    sh.Z_axis_descr = "Injected Quantity (mg/stroke)"
                }
                sh.Y_axis_descr = "Selected gear"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "gear"
                sh.XaxisUnits = "rpm"
                sh.Correction = 0.01
            }
            else if ((sh.X_axis_ID == 0xC1AA || sh.X_axis_ID == 0xC174) && sh.Y_axis_ID / 256 == 0xEC)
            {
                //sh.Y_axis_address = Convert.ToInt32(sh.Flash_start_address) - 10;
                //sh.X_axis_address = Convert.ToInt32(sh.Flash_start_address) - 24;
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Altitude dependent speed correction map (mrwBATM_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwBATM_KF"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.Z_axis_descr = "Correction"
                sh.Y_axis_descr = "Atmospheric pressure (mBar)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "mbar"
                //sh.X_axis_correction = 0.1;
                //sh.X_axis_offset = -273.1;
                sh.Correction = 0.0001
            }
            else if ((sh.X_axis_ID == 0xC1B0 || sh.X_axis_ID == 0xC17A) && sh.Y_axis_ID / 256 == 0xEC)
            {
                //sh.Y_axis_address = Convert.ToInt32(sh.Flash_start_address) - 10;
                //sh.X_axis_address = Convert.ToInt32(sh.Flash_start_address) - 24;
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Oil temperature overheat protection map (mrwBOEL_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwBOEL_KF"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.Z_axis_descr = "Correction"
                sh.Y_axis_descr = "Oil temperature (°C)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Correction = 0.0001
            }
            else if (sh.X_axis_ID / 256 == 0xC2 && sh.Y_axis_ID / 256 == 0xF9)
            {
                //sh.Y_axis_address = Convert.ToInt32(sh.Flash_start_address) - 10;
                //sh.X_axis_address = Convert.ToInt32(sh.Flash_start_address) - 24;
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "CVT Transmission drag torque limitation map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwSchmxKF"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.Z_axis_descr = "Correction"
                sh.Y_axis_descr = "Speed (km/h)"
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "kmh"
                sh.Y_axis_correction = 0.01
                //sh.Y_axis_offset = -273.1;
                sh.Correction = 0.0001
            }
            /*else
            {
                sh.Category = "Debug detected maps";
                sh.Subcategory = "Misc";
                sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

            }*/
        }
        /*else
        {
            sh.Category = "Debug detected maps";
            sh.Subcategory = "Misc";
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

        }*/
        return true
    }

    if (sh.Length == 48)
    {
        if (sh.X_axis_length == 6 && sh.Y_axis_length == 4)
        {
            sh.Category = "Detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Water temperature compensation map (anwWTFkoKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            sh.Y_axis_correction = 0.1
            sh.Correction = 0.1
            sh.XaxisUnits = "rpm"
            sh.X_axis_descr = "Engine speed (rpm)"
            sh.Z_axis_descr = "Compensation (°C)"
            sh.Y_axis_descr = "Temperature (°C)"
            sh.YaxisUnits = "°C"
        }
        return true
    }
    return false
}
