package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*

/**
 * Port of EDC15PFileParser.NameKnownMaps, part 4 (C# lines 4753-5975): the tail of the per-symbol
 * `if (sh.Length == N) { ... } else if ...` chain: Length 14, 12, 10, 8, 6, 4 and the final
 * `X_axis_ID == 0xDA6C && Y_axis_ID == 0xDA6A` branch.
 * Returns true when one of this part's chain branches matched (so the next parts must be skipped).
 */
internal fun Edc15pParser.nameKnownMapsPart4(
    sh: SymbolHelper, ctx: NameCtx, allBytes: ByteArray,
    newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>,
): Boolean {
    if (sh.Length == 14) {
        if (sh.X_axis_length == 7 && sh.Y_axis_length == 1) {
            if (sh.X_axis_ID == 0xC5E0 || sh.X_axis_ID == 0xC57C || sh.X_axis_ID == 0xC5FC) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Camshaft position (°)"
                sh.YaxisUnits = "°"
                sh.Y_axis_correction = 0.0234375
                sh.Z_axis_descr = "Correction (°)"
                sh.Correction = 0.0234375
                sh.Varname = "Twisted camshaft torsion correction angle map (zmwNWkoKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC19E || sh.X_axis_ID == 0xC1AE) {
                var c19eCount = getMapNameCountForCodeBlock("Water temp dependent - ", sh.CodeBlock, newSymbols, false)
                c19eCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c19eCount % 2 == 1) {
                    sh.Varname = "Water temp dependent - Maximum deviation factor b/w internal/external transmission (mrwFVHGDKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFVHGDKL"
                    sh.Z_axis_descr = "Deviation"
                    sh.Correction = 0.0001
                }
                if (c19eCount % 2 == 0) {
                    sh.Varname = "Water temp dependent -  LLR-Integrator initial value characteristic line (mrwSTINILL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwSTINILL"
                    sh.Z_axis_descr = "Value"
                    sh.Correction = 0.01
                }
            } else if (sh.X_axis_ID == 0xC16A) {
                var c19eCount = getMapNameCountForCodeBlock("Water temp dependent - ", sh.CodeBlock, newSymbols, false)
                c19eCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c19eCount % 2 == 0) {
                    sh.Varname = "Water temp dependent - Maximum deviation factor b/w internal/external transmission (mrwFVHGDKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFVHGDKL"
                    sh.Z_axis_descr = "Deviation"
                    sh.Correction = 0.0001
                }
                if (c19eCount % 2 == 1) {
                    sh.Varname = "Water temp dependent -  LLR-Integrator initial value characteristic line (mrwSTINILL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwSTINILL"
                    sh.Z_axis_descr = "Value"
                    sh.Correction = 0.01
                }
            } else if (sh.X_axis_ID == 0xC19C || sh.X_axis_ID == 0xC168) {
                var c19cCount = getMapNameCountForCodeBlock("IAT dependent - ", sh.CodeBlock, newSymbols, false)
                c19cCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c19cCount % 3 == 2) {
                    sh.Varname = "IAT dependent - Boost correction (ldwTVTLKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwTVTLKL"
                    sh.Z_axis_descr = "Correction"
                    sh.Correction = 0.0001
                }
                if (c19cCount % 3 == 1) {
                    sh.Varname = "IAT dependent - Injection correction (ldwTLUEKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwTLUEKL"
                    sh.Z_axis_descr = "Correction"
                    sh.Correction = 0.0001
                }
                if (c19cCount % 3 == 0) {
                    sh.Varname = "IAT dependent - Smoke/Boost correction (mrwTSTLKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwTSTLKL"
                    sh.Z_axis_descr = "Value"
                    sh.Correction = 0.0001
                }
            } else if (sh.X_axis_ID == 0xEA9E) {
                var ea9eCount = getMapNameCountForCodeBlock("IAT dependent - ", sh.CodeBlock, newSymbols, false)
                ea9eCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (ea9eCount % 2 == 1) {
                    sh.Varname = "IAT dependent - Boost correction (ldwTVTLKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwTVTLKL"
                    sh.Z_axis_descr = "Correction"
                    sh.Correction = 0.0001
                }
                if (ea9eCount % 2 == 0) {
                    sh.Varname = "IAT dependent - Injection correction (ldwTLUEKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwTLUEKL"
                    sh.Z_axis_descr = "Correction"
                    sh.Correction = 0.0001
                }
            } else if (sh.X_axis_ID == 0xC1AC) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Varname = "IAT dependent- Smoke/Boost correction (mrwTSTLKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "mrwTSTLKL"
                sh.Z_axis_descr = "Value"
                sh.Correction = 0.0001
            }
        }
        return true
    }
    if (sh.Length == 12) {
        if (sh.X_axis_length == 6 && sh.Y_axis_length == 1) {
            if ((sh.X_axis_ID  and  0xFFF0) == 0xECB0) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Fuel"
                sh.Varname = "Selector for injector duration [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = -0.023437
                sh.Y_axis_offset = 78.0
                sh.Correction = 0.00390625
                sh.Z_axis_descr = "Map index"
                sh.YaxisUnits = "SOI"
            } else if (sh.X_axis_ID == 0xEB8E || sh.X_axis_ID == 0xEB90) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Value"
                sh.YaxisUnits = "-"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Varname = "Digital/analog Temperature correction map (anwUTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC030 || sh.X_axis_ID == 0xC034) {
                var c030Count = getMapNameCountForCodeBlock("Altitude dependent - ", sh.CodeBlock, newSymbols, false)
                c030Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Altitude pressure (mbar)"
                sh.YaxisUnits = "mbar"
                if (c030Count % 4 == 3) {
                    sh.Varname = "Altitude dependent - SOI Pressure correction map selector (fnwSWAD_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "fnwSWAD_KL"
                    sh.Z_axis_descr = "fnwSWADxKR map"
                    sh.Correction = 0.00390625
                }
                if (c030Count % 4 == 2) {
                    sh.Varname = "Altitude dependent - Smoke turbo boost limit negative ramp (mrwTSADnKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwTSADnKL"
                    sh.Z_axis_descr = "Limit (mg/stroke/s)"
                    sh.Correction = 0.5
                }
                if (c030Count % 4 == 1) {
                    sh.Varname = "Altitude dependent - Smoke turbo boost limit positive ramp (mrwTSADpKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwTSADpKL"
                    sh.Z_axis_descr = "Limit (mg/stroke/s)"
                    sh.Correction = 0.5
                }
                if (c030Count % 4 == 0) {
                    sh.Varname = "Altitude dependent - EGR setpoint characteristic map (arwPSKORKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwPSKORKL"
                    sh.Z_axis_descr = "Air quantity (mg/stroke)"
                    sh.Correction = 0.1
                }
            } else if (sh.X_axis_ID == 0xC02C) {
                var c030Count = getMapNameCountForCodeBlock("Altitude dependent - ", sh.CodeBlock, newSymbols, false)
                c030Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Altitude pressure (mbar)"
                sh.YaxisUnits = "mbar"
                if (c030Count % 4 == 3) {
                    sh.Varname = "Altitude dependent - SOI Pressure correction map selector (fnwSWAD_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "fnwSWAD_KL"
                    sh.Z_axis_descr = "fnwSWADxKR map"
                    sh.Correction = 0.00390625
                }
                if (c030Count % 4 == 2) {
                    sh.Varname = "Altitude dependent - Smoke turbo boost limit negative ramp (mrwTSADnKL) ? [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwTSADnKL"
                    sh.Z_axis_descr = "Limit (mg/stroke/s)"
                    sh.Correction = 0.5
                }
                if (c030Count % 4 == 1) {
                    sh.Varname = "Altitude dependent - Smoke turbo boost limit positive ramp (mrwTSADpKL) ? [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwTSADpKL"
                    sh.Z_axis_descr = "Limit (mg/stroke/s)"
                    sh.Correction = 0.5
                }
                if (c030Count % 4 == 0) {
                    sh.Varname = "Altitude dependent - EGR setpoint characteristic map (arwPSKORKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwPSKORKL"
                    sh.Z_axis_descr = "Air quantity (mg/stroke)"
                    sh.Correction = 0.1
                }
            } else if (sh.X_axis_ID == 0xEC2E || sh.X_axis_ID == 0xEC2C) {
                var ece2Count = getMapNameCountForCodeBlock("Speed dependent - ", sh.CodeBlock, newSymbols, false)
                ece2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                if (ece2Count % 6 == 5) {
                    sh.Varname = "Speed dependent - Heating generator off treshold line (khwKH_ABKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "khwKH_ABKL"
                    sh.Z_axis_descr = "Generator treshold (%)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 6 == 4) {
                    sh.Varname = "Speed dependent - Heating generator on treshold line (khwKH_ZUKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "khwKH_ZUKL"
                    sh.Z_axis_descr = "Generator treshold (%)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 6 == 3) {
                    sh.Varname = "Speed dependent - Boost actuator lower limit line (ldwGRminKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwGRminKL"
                    sh.Z_axis_descr = "Actuator treshold (%)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 6 == 2) {
                    sh.Varname = "Speed dependent - Ratiometric processing memory factor HFM5 line (anwGFH51KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "anwGFH51KL"
                    sh.Z_axis_descr = "-"
                    sh.Correction = 0.000030517578
                }
                if (ece2Count % 6 == 1) {
                    sh.Varname = "Speed dependent - IQ limit in case of error (mrwBEM_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwBEM_KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 6 == 0) {
                    sh.Varname = "Speed dependent - Quantity limit treshold with active VE (mrwBMVE_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwBMVE_KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
            } else if (sh.X_axis_ID == 0xEC38) {
                var ece2Count = getMapNameCountForCodeBlock("Speed dependent - ", sh.CodeBlock, newSymbols, false)
                ece2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                if (ece2Count % 4 == 3) {
                    sh.Varname = "Speed dependent - Heating generator off treshold line (khwKH_ABKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "khwKH_ABKL"
                    sh.Z_axis_descr = "Generator treshold (%)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 4 == 2) {
                    sh.Varname = "Speed dependent - Boost actuator lower limit line (ldwGRminKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwGRminKL"
                    sh.Z_axis_descr = "Actuator treshold (%)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 4 == 1) {
                    sh.Varname = "Speed dependent - Ratiometric processing memory factor HFM5 line (anwGFH51KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "anwGFH51KL"
                    sh.Z_axis_descr = "-"
                    sh.Correction = 0.000030517578
                }
                if (ece2Count % 4 == 0) {
                    sh.Varname = "Speed dependent - IQ limit in case of error (mrwBEM_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwBEM_KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
            } else if (sh.X_axis_ID == 0xC270 || sh.X_axis_ID == 0xC27E) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Speed (km/h)"
                sh.YaxisUnits = "km/h"
                sh.Z_axis_descr = "Corrected speed (km/h)"
                sh.Correction = 0.01
                sh.Y_axis_correction = 0.01
                sh.Varname = "Cooling fan speed correction curve (kuwANKORKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC260 || sh.X_axis_ID == 0xC26E) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Capacity (%)"
                sh.YaxisUnits = "%"
                sh.Z_axis_descr = "Corrected capacity (%)"
                sh.Correction = 0.01
                sh.Y_axis_correction = 0.01
                sh.Varname = "CAN relative cooling capacity characteristic curve (kuwTV_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xE9F2 || sh.X_axis_ID == 0xEA08) {
                var e9f2Count = getMapNameCountForCodeBlock("Cooling fan - ", sh.CodeBlock, newSymbols, false)
                e9f2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Vehicle speed (km/h)"
                sh.YaxisUnits = "km/h"
                sh.Y_axis_correction = 0.01
                if (e9f2Count % 2 == 1) {
                    sh.Varname = "Cooling fan - Hydraulic minimum speed [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kuwHyminKL"
                    sh.Z_axis_descr = "Minimum speed (rpm)"
                }
                if (e9f2Count % 2 == 0) {
                    sh.Varname = "Cooling fan - Electric minimum speed [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kuwElminKL"
                    sh.Z_axis_descr = "Minimum speed (rpm)"
                }
            } else if (sh.X_axis_ID == 0xE9E2 || sh.X_axis_ID == 0xE9D4 || sh.X_axis_ID == 0xE9F8) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "refrigerant pressure (Bar)"
                sh.YaxisUnits = "Bar"
                sh.Z_axis_descr = "Cooling capacity (W)"
                sh.Y_axis_correction = 0.002
                sh.Varname = "Cooler refrigerant pressure characteristic line (kuwKVM_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC1A2 || sh.X_axis_ID == 0xC16C || sh.X_axis_ID == 0xC1B2) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Engine speed (rpm)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Varname = "Engine temperature-dependent idle start speed curve (mrwLLW_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC5BA || sh.X_axis_ID == 0xC556 || sh.X_axis_ID == 0xC5D6) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Battery Voltage (V)"
                sh.YaxisUnits = "V"
                sh.Z_axis_descr = "Maximum Amps driveable by Injector (A)"
                sh.Correction = 0.033294232649
                sh.Y_axis_correction = 0.020372434017595
                sh.Varname = "BIP Start-up max Battery voltage dependent line (zmwBPAnIKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEBE8 || sh.X_axis_ID == 0xEBEA) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Time (uS)"
                sh.YaxisUnits = "uS"
                sh.Z_axis_descr = "Imp/m"
                sh.Varname = "Kienzle tachograph route factor characteristic curve (fgwSF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xDABC || sh.X_axis_ID == 0xDAC0) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Powertrain factor"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.000030517578
                sh.YaxisUnits = "-"
                sh.Z_axis_descr = "-"
                sh.Varname = "Conversion filter characteristic map (mrwFVHFIKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC19E) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Correction = 0.01
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "CVT Engine speed factor (%)"
                sh.Varname = "CVT Water temperature characteristic curve (mrwCWTFKOR) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        return true
    }
    if (sh.Length == 10) {
        if (sh.X_axis_length == 5 && sh.Y_axis_length == 1) {
            if (sh.X_axis_ID == 0xC19C || sh.X_axis_ID == 0xC168 || sh.X_axis_ID == 0xC1AC) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air Temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Correction = 0.1
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Oil temperature substitute added value (°C)"
                sh.Varname = "Oil temperature subst. value curve (anwO_LUrKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC0F4 || sh.X_axis_ID == 0xC0E6 || sh.X_axis_ID == 0xC0FA ) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water flow rate (l/h)"
                sh.Y_axis_correction = 0.01502200489
                sh.Correction = 0.1
                sh.YaxisUnits = "l/h"
                sh.Z_axis_descr = "Oil temperature substitute added value (°C)"
                sh.Varname = "Oil temperature subst. value curve (anwO_VBtKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC5E2 || sh.X_axis_ID == 0xC57E || sh.X_axis_ID == 0xC5FE) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water Temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Correction = 0.00390625
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Dynamic advance map selected"
                sh.Varname = "Injector dynamic advance selector map (fnwSWDY_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC1A2 || sh.X_axis_ID == 0xC16C || sh.X_axis_ID == 0xC1B2) {
                var c1a2Count = getMapNameCountForCodeBlock("Engine temp dependent - ", sh.CodeBlock, newSymbols, false)
                c1a2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c1a2Count % 3 == 2) {
                    sh.Varname = "Engine temp dependent - Idle speed maximum revolutions after start count curve (mrwWTUMDKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwWTUMDKL"
                    sh.Z_axis_descr = "Revolutions"
                }
                if (c1a2Count % 3 == 1) {
                    sh.Varname = "Engine temp dependent - Starter motor disengagement engine speed characteristic map (mrwSTNB_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwSTNB_KL"
                    sh.Z_axis_descr = "Engine speed (rpm)"
                }
                if (c1a2Count % 3 == 0) {
                    sh.Varname = "Engine temp dependent - Starter motor after-time disengagement engine speed characteristic map (mrwSTNO_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwSTNO_KL"
                    sh.Z_axis_descr = "Engine speed (rpm)"
                }
            } else if (sh.X_axis_ID == 0xC1A6 || sh.X_axis_ID == 0xC170 || sh.X_axis_ID == 0xC1B6) {
                var c1a6Count = getMapNameCountForCodeBlock("Coolant setpoint - ", sh.CodeBlock, newSymbols, false)
                c1a6Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Heating requirement (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c1a6Count % 2 == 1) {
                    sh.Varname = "Coolant setpoint - No climatronic correction characteristic map (kmwKOR4_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kmwKOR4_KL"
                    sh.Z_axis_descr = "Set Temperature (°C)"
                    sh.Correction = 0.1
                    sh.Offset = -273.1
                }
                if (c1a6Count % 2 == 0) {
                    sh.Varname = "Coolant setpoint - Heating requirement maximum selection curve (kmwKOR5_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kmwKOR5_KL"
                    sh.Z_axis_descr = "Set temperature (°C)"
                    sh.Correction = 0.1
                    sh.Offset = -273.1
                }
            } else if (sh.X_axis_ID == 0xC1B0 || sh.X_axis_ID == 0xC17A || sh.X_axis_ID == 0xC1C0) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Oil temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Temperature correction (°C)"
                sh.Varname = "Coolant setpoint Oil temperature correction curve (kmwKOR3_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEC2E || sh.X_axis_ID == 0xEC2C) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.Correction = 0.01
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Injected quantity offset (mg/stroke)"
                sh.Varname = "ARD limitation offset for limiting amount (mrwABegOKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEC38) {
                var ec38Count = getMapNameCountForCodeBlock("ARD limitation", sh.CodeBlock, newSymbols, false)
                ec38Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.YaxisUnits = "rpm"
                if (ec38Count % 2 == 0) {
                    sh.Varname = "ARD limitation offset for limiting amount (mrwABegOKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwABegOKL"
                    sh.Z_axis_descr = "Injected quantity offset (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ec38Count % 2 == 1) {
                    sh.Varname = "ARD limitation unknown map (probably fake or not even ARD related) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = ""
                }
            } else if (sh.X_axis_ID == 0xE940 || sh.X_axis_ID == 0xE936 || sh.X_axis_ID == 0xE94C) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air quantity (mg/stroke Air)"
                sh.Correction = 0.01
                sh.Y_axis_correction = 0.1
                sh.YaxisUnits = "mgst"
                sh.Z_axis_descr = "Pulse duty factor (%)"
                sh.Varname = "Parallel control air quantity correction curve (arwMLTVKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC19E || sh.X_axis_ID == 0xC16A || sh.X_axis_ID == 0xC1AE) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Engine speed (rpm)"
                sh.Varname = "EGR overrun shutdown upper treshold curve (arwREGSBN) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC0FC || sh.X_axis_ID == 0xC0EE || sh.X_axis_ID == 0xC102) {
                var c0fcCount = getMapNameCountForCodeBlock("ARD Disturbance controller - ", sh.CodeBlock, newSymbols, false)
                c0fcCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "ARD Filtered speed (rpm)"
                sh.YaxisUnits = "rpm"
                if (c0fcCount % 4 == 3) {
                    sh.Varname = "ARD Disturbance controller - Load impact detected upper limit (mrwARDDoKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwARDDoKL"
                    sh.Z_axis_descr = "Amount of intervention (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (c0fcCount % 4 == 2) {
                    sh.Varname = "ARD Disturbance controller - Load impact detected lower limit (mrwARDDuKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwARDDuKL"
                    sh.Z_axis_descr = "Amount of intervention (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (c0fcCount % 4 == 1) {
                    sh.Varname = "ARD Disturbance controller - Standard operation upper limit (mrwARDSoKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwARDSoKL"
                    sh.Z_axis_descr = "Amount of intervention (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (c0fcCount % 4 == 0) {
                    sh.Varname = "ARD Disturbance controller - Standard operation lower limit (mrwARDSuKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwARDSuKL"
                    sh.Z_axis_descr = "Amount of intervention (mg/stroke)"
                    sh.Correction = 0.01
                }
            } else if (sh.X_axis_ID == 0xC042 || sh.X_axis_ID == 0xC048) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Injected quantity (mg/stroke)"
                sh.Y_axis_correction = 0.01
                sh.YaxisUnits = "mgst"
                sh.Z_axis_descr = "Multiplicative correction factor"
                sh.Correction = 0.0001
                sh.Varname = "EGR Motor temperature correction characteristic curve (arwMEKORKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        return true
    }
    if (sh.Length == 8) {
        if (sh.X_axis_length == 4 && sh.Y_axis_length == 1) {
            if (sh.X_axis_ID == 0xC030 || sh.X_axis_ID == 0xC02C || sh.X_axis_ID == 0xC034) {
                var c030Count = getMapNameCountForCodeBlock("Pressure - ", sh.CodeBlock, newSymbols, false)
                c030Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air pressure (mBar)"
                sh.YaxisUnits = "mbar"
                if (c030Count % 2 == 1) {
                    sh.Varname = "Pressure - Injection advance at start map selector (fnwSWST_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "fnwSWST_KL"
                    sh.Z_axis_descr = "Selected map"
                    sh.Correction = 0.00390625
                }
                if (c030Count % 2 == 0) {
                    sh.Varname = "Pressure - EGR Setpoint height correction (arwPAKORKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwPAKORKL"
                    sh.Z_axis_descr = "mg/stroke air"
                    sh.Correction = 0.1
                }
            } else if (sh.X_axis_ID == 0xC19C || sh.X_axis_ID == 0xC168 || sh.X_axis_ID == 0xC1AC) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Selected map"
                sh.Y_axis_offset = -273.1
                sh.Y_axis_correction = 0.1
                sh.Correction = 0.00390625
                sh.Varname = "Injection correction map (Air temperature) selector (fnwSWLT_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC1A2 || sh.X_axis_ID == 0xC16C || sh.X_axis_ID == 0xC1B2) {
                var c1a2Count = getMapNameCountForCodeBlock("Glowplug control - ", sh.CodeBlock, newSymbols, false)
                c1a2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c1a2Count % 3 == 2) {
                    sh.Varname = "Glowplug control - Indicator glow period (gswGAZ_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "gswGAZ_KL"
                    sh.Z_axis_descr = "Period (s)"
                    sh.Correction = 0.01
                }
                if (c1a2Count % 3 == 1) {
                    sh.Varname = "Glowplug control - glow period time in area 1 (gswGS_t1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "gswGS_t1KL"
                    sh.Z_axis_descr = "Period (s)"
                    sh.Correction = 0.01
                }
                if (c1a2Count % 3 == 0) {
                    sh.Varname = "Glowplug control - Afterglow period (gswGS_NGKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "gswGS_NGKL"
                    sh.Z_axis_descr = "Period (s)"
                    sh.Correction = 0.01
                }
            } else if (sh.X_axis_ID == 0xC1B6 || sh.X_axis_ID == 0xC1C6) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Ambient temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Multiplication factor"
                sh.Y_axis_offset = -273.1
                sh.Y_axis_correction = 0.1
                sh.Correction = 0.0001
                sh.Varname = "Coolant run-on time ambient temperature correction line (kuwNLF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC082 || sh.X_axis_ID == 0xC07E || sh.X_axis_ID == 0xC088) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Injected quantity (mg/stroke)"
                sh.YaxisUnits = "mgst"
                sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.01
                sh.Varname = "Smooth-running controler LRR limiting amount characteristic (mrwLRR_BGR) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEB9A || sh.X_axis_ID == 0xEB9C) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mV"
                sh.Z_axis_descr = "%"
                sh.Y_axis_correction = 4.887585532747
                sh.Correction = 0.01
                sh.Varname = "PGS linearization (not active) (anwPGS_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xF94A || sh.X_axis_ID == 0xF948) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                sh.Correction = 0.01
                sh.Varname = "ARD drivers wish limiter line (mrwFFBgrKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        } else if (sh.X_axis_length == 2 && sh.Y_axis_length == 2) {
            if (sh.X_axis_ID / 256 == 0xE9 && sh.Y_axis_ID / 256 == 0xEC) {
                var e9Count = getMapNameCountForCodeBlock("EGR aroREG_1 - ", sh.CodeBlock, newSymbols, false)
                e9Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.X_axis_descr = "Pulse duty factor (%)"
                sh.XaxisUnits = "%"
                sh.X_axis_correction = 0.01
                sh.X_axis_address = sh.Flash_start_address.toInt() - 4
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 12
                if (e9Count % 2 == 1) {
                    sh.Varname = "EGR aroREG_1 - Linearization map 2 [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG2KF"
                    sh.Z_axis_descr = "Maniputated variable (%)"
                    sh.Correction = 0.01
                }
                if (e9Count % 2 == 0) {
                    sh.Varname = "EGR aroREG_1 - Linearization map 1 [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG1KF"
                    sh.Z_axis_descr = "Manipulated variable (%)"
                    sh.Correction = 0.01
                }
            } else if ((sh.X_axis_ID / 256 == 0xC0 || sh.X_axis_ID == 0xE918) && sh.Y_axis_ID / 256 == 0xE9) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Ambient pressure (mBar)"
                sh.YaxisUnits = "mbar"
                sh.X_axis_descr = "Injection quantity (mg/stroke)"
                sh.XaxisUnits = "mgst"
                sh.X_axis_correction = 0.01
                sh.Varname = "EGR Pressure correction map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "arw2LM_KF"
                sh.Z_axis_descr = "Correction (%)"
                sh.Correction = 0.01
                sh.X_axis_address = sh.Flash_start_address.toInt() - 4
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 12
            } else if (sh.X_axis_ID / 256 == 0xEC && sh.Y_axis_ID / 256 == 0xC1) {
                var ecCount = getMapNameCountForCodeBlock("EGR Engine temp correction - ", sh.CodeBlock, newSymbols, false)
                ecCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.X_axis_descr = "Engine temperature (°C)"
                sh.XaxisUnits = "°C"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.X_axis_address = sh.Flash_start_address.toInt() - 12
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 4
                if (ecCount % 2 == 1) {
                    sh.Varname = "EGR Engine temp correction - map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arw2TW_KF"
                    sh.Z_axis_descr = "Correction factor (%)"
                    sh.Correction = 0.01
                }
                if (ecCount % 2 == 0) {
                    sh.Varname = "EGR Engine temp correction - Target-value map (VP44) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwTWVEKF"
                    sh.Z_axis_descr = "Target air quantity (mg/stroke air)"
                    sh.Correction = 0.1
                }
            } else if (sh.X_axis_ID / 256 == 0xEC && (sh.Y_axis_ID / 256 == 0xC0 || sh.Y_axis_ID == 0xE918)) {
                var ecCount = getMapNameCountForCodeBlock("EGR Basic-", sh.CodeBlock, newSymbols, false)
                ecCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.XaxisUnits = "rpm"
                sh.Y_axis_descr = "Injected quantity (mg/stroke)"
                sh.YaxisUnits = "mgst"
                sh.Y_axis_correction = 0.01
                sh.X_axis_address = sh.Flash_start_address.toInt() - 4
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 12
                if (ecCount % 2 == 1) {
                    sh.Varname = "EGR Basic-Control for actuator 2 map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arw2ST_KF"
                    sh.Z_axis_descr = "Actuator Duty cycle (%)"
                    sh.Correction = 0.01
                }
                if (ecCount % 2 == 0) {
                    sh.Varname = "EGR Basic-Setpoint map (VP44) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwTWVEKF"
                    sh.Z_axis_descr = "Target air quantity (mg/stroke air)"
                    sh.Correction = 0.1
                }
            } else if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC0) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Ambient pressure (mBar)"
                sh.YaxisUnits = "mbar"
                sh.X_axis_descr = "Ambient temperature (°C)"
                sh.XaxisUnits = "°C"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Varname = "Air mass calculation air temp/pressure correction map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Userdescription = "arwLMBKOKF"
                sh.Z_axis_descr = "Correction factor"
                sh.Correction = 0.0001
                sh.X_axis_address = sh.Flash_start_address.toInt() - 4
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 12
            } else if (sh.X_axis_ID / 256 == 0xC2 && sh.Y_axis_ID / 256 == 0xEC) {
                var c2Count = getMapNameCountForCodeBlock("Torque limiter - ", sh.CodeBlock, newSymbols, false)
                c2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.X_axis_descr = "Speed/rpm ratio (km/h per rpm)"
                sh.XaxisUnits = "km/h/rpm"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.X_axis_correction = 0.0000390625
                sh.X_axis_address = sh.Flash_start_address.toInt() - 4
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 12
                if (c2Count % 2 == 1) {
                    sh.Varname = "Torque limiter - Min map PI [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwADB2_KF"
                    sh.Z_axis_descr = "Torque limit (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (c2Count % 2 == 0) {
                    sh.Varname = "Torque limiter - Min map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwADB_KF"
                    sh.Z_axis_descr = "Torque limit (mg/stroke)"
                    sh.Correction = 0.01
                }
            }
        }
        return true
    }
    if (sh.Length == 6) {
        if (sh.X_axis_length == 3 && sh.Y_axis_length == 1) {
            if (sh.X_axis_ID == 0xC19C || sh.X_axis_ID == 0xC168 || sh.X_axis_ID == 0xC1AC) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Wait time (s)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Correction = 0.01
                sh.Varname = "Glow intermediate glowing state time line (gswGS_T1ZG) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC270 || sh.X_axis_ID == 0xC234 || sh.X_axis_ID == 0xC27E) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Vehicle speed (km/h)"
                sh.YaxisUnits = "km/h"
                sh.Z_axis_descr = "Water temperature treshold (°C)"
                sh.Y_axis_correction = 0.01
                sh.Offset = -273.1
                sh.Correction = 0.1
                sh.Varname = "AC Compressor water temperature switch-off limit line (klwWTab_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC19E || sh.X_axis_ID == 0xC16A || sh.X_axis_ID == 0xC1AE) {
                var c19eCount = getMapNameCountForCodeBlock("Limiter ", sh.CodeBlock, newSymbols, false)
                c19eCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c19eCount % 2 == 1) {
                    sh.Varname = "Limiter Smoke map selector (mrwBRA_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwBRA_KL"
                    sh.Z_axis_descr = "Selected map"
                    sh.Correction = 0.00390625
                }
                if (c19eCount % 2 == 0) {
                    sh.Varname = "Limiter Pre injection ramp-slope by water temperature (mrwVEBsLKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwVEBsLKL"
                    sh.Z_axis_descr = "limit (mg/stroke per second)"
                    sh.Correction = 0.5
                }
            }
        }
        return true
    }
    if (sh.Length == 4) {
        if (sh.X_axis_length == 2 && sh.Y_axis_length == 1) {
            if (sh.X_axis_ID == 0xEBA2 || sh.X_axis_ID == 0xEBA4 || sh.X_axis_ID == 0xE9BC) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "MAP linearization [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID / 256 == 0xC1) {
                if (isValidTemperatureAxis(allBytes, sh, AxisIdent.X_Axis)) {
                    sh.Category = "Detected maps"
                    sh.Subcategory = "Misc"
                    var lmCount = getMapNameCountForCodeBlock("Idle RPM", sh.CodeBlock, newSymbols, false)
                    sh.Varname = "Idle RPM (" + lmCount.toString() + ") [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Y_axis_descr = "Coolant temperature"
                    sh.Y_axis_correction = 0.1
                    sh.Y_axis_offset = -273.1
                    sh.Z_axis_descr = "Target engine speed"
                    sh.YaxisUnits = "°C"
                }
            } else if (sh.X_axis_ID == 0xEBC4 || sh.X_axis_ID == 0xEBC6) {
                if (isValidVoltageAxis(allBytes, sh, AxisIdent.X_Axis)) {
                    sh.Category = "Detected maps"
                    sh.Subcategory = "Misc"
                    sh.Y_axis_descr = "Voltage (mV)"
                    sh.YaxisUnits = "mv"
                    sh.Z_axis_descr = "Oil Temperature (°C)"
                    sh.Y_axis_correction = 4.887585532747
                    sh.Offset = -273.1
                    sh.Correction = 0.1
                    sh.Varname = "Oil temperature sensor linearization map (anwOTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                } else {
                    sh.Category = "Detected maps"
                    sh.Subcategory = "Misc"
                    sh.Y_axis_descr = "Voltage (mV)"
                    sh.YaxisUnits = "mv"
                    sh.Y_axis_correction = 4.887585532747
                    sh.Z_axis_descr = "Linearization (not active)"
                    sh.Varname = "Brake light switch linearization map (anwBRE_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
            } else if (sh.X_axis_ID == 0xEC2E || sh.X_axis_ID == 0xEC2C || sh.X_axis_ID == 0xEC38) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Atmospheric pressure (mBar)"
                sh.Varname = "Atmospheric pressure correction linearization map (ldwLDBdPKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEBD8) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Raw duty cycle (%)"
                sh.YaxisUnits = "%"
                sh.Y_axis_correction = 0.01
                sh.Correction = 0.002
                sh.Z_axis_descr = "Refrigerant pressure (Bar)"
                sh.Varname = "Refrigerant pressure linearization map (anwKMD_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEB9E || sh.X_axis_ID == 0xEBA0) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Voltage (mV)"
                sh.YaxisUnits = "mv"
                sh.Y_axis_correction = 4.887585532747
                sh.Z_axis_descr = "Linearization (not active)"
                sh.Varname = "Analog/digital converter linearization map (anwTAD_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEBC2) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Voltage (mV)"
                sh.YaxisUnits = "mv"
                sh.Y_axis_correction = 4.887585532747
                sh.Z_axis_descr = "Linearization (not active)"
                sh.Varname = "Brake light switch linearization map (anwBRE_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEB58 || sh.X_axis_ID == 0xEB5A) {
                var eb58Count = getMapNameCountForCodeBlock("Voltage linearization map - ", sh.CodeBlock, newSymbols, false)
                eb58Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Fixed values"
                sh.YaxisUnits = "-"
                if (eb58Count % 2 == 1) {
                    sh.Varname = "Voltage linearization map - reference (not active) (anwREF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "anwREF_KL"
                    sh.Z_axis_descr = "Linearized value"
                }
                if (eb58Count % 2 == 0) {
                    sh.Varname = "Voltage linearization map - battery (not active) (anwUBAT_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "anwUBAT_KL"
                    sh.Z_axis_descr = "Linearized value"
                }
            } else if (sh.X_axis_ID == 0xEBA6 || sh.X_axis_ID == 0xEBA8) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Voltage (mV)"
                sh.YaxisUnits = "mv"
                sh.Y_axis_correction = 4.887585532747
                sh.Z_axis_descr = "Atmospheric pressure (mBar)"
                sh.Varname = "Atmospheric pressure linearization map (anwBRE_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xEB10) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "fixed values"
                sh.Z_axis_descr = "response"
                sh.Varname = "Gate array response (edwGAR_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xF94A || sh.X_axis_ID == 0xF948) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Deactivation"
                sh.Correction = 0.0001
                sh.Varname = "Deactivation of drag torque limitation due to red thrust monitor (mrwRSch_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xE920 || sh.X_axis_ID == 0xE926) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Injection quantity (mg/stroke)"
                sh.YaxisUnits = "mgst"
                sh.Z_axis_descr = "Corrected IQ (mg/stroke)"
                sh.Correction = 0.01
                sh.Y_axis_correction = 0.01
                sh.Varname = "RME Fuel IQ correction line (arwRME_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            } else if (sh.X_axis_ID == 0xC042 || sh.X_axis_ID == 0xC048) {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Injection quantity (mg/stroke)"
                sh.YaxisUnits = "mgst"
                sh.Z_axis_descr = "Correction"
                sh.Correction = 0.0001
                sh.Y_axis_correction = 0.01
                sh.Varname = "EGR Motor temperature correction pre-injection (VP44) path line (arwVEKORKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        return true
    }
    if (sh.X_axis_ID == 0xDA6C && sh.Y_axis_ID == 0xDA6A) {
        sh.Category = "Detected maps"
        sh.X_axis_correction = 0.1
        sh.X_axis_offset = -273.1
        sh.XaxisUnits = "°C"
        sh.Subcategory = "Limiters"
        sh.Varname = "Boost correction by temperature [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
        sh.X_axis_descr = "IAT (celcius)"
        sh.Y_axis_descr = "Requested boost"
        sh.Z_axis_descr = "Boost limit (mbar)"
        sh.YaxisUnits = "mbar"
        return true
    }
    return false
}
