package vagsuite.parser

import vagsuite.model.*
import vagsuite.util.*

/**
 * Part 3 of the C# EDC15PFileParser.NameKnownMaps loop body (C# lines 3581-4752): the chain branches for
 * sh.Length == 40, 36, 32, 30, 26, 24, 22, 20, then (>= 18 && <= 70) and 16.
 * The branch ORDER matters (the 18..70 branch catches lengths not matched earlier) -- do not reorder.
 * Returns true when one of this part's chain branches matched (so the next parts must be skipped).
 */
internal fun Edc15pParser.nameKnownMapsPart3(
    sh: SymbolHelper, ctx: NameCtx, allBytes: ByteArray,
    newSymbols: SymbolCollection, newCodeBlocks: MutableList<CodeBlock>,
): Boolean {
    if (sh.Length == 40)
    {
        if (sh.Y_axis_length == 4 && sh.X_axis_length == 5)
        {
            if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                //sh.Y_axis_descr = "Engine speed (rpm)";
                sh.X_axis_descr = "Air pressure (mbar)"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.YaxisUnits = "°C"
                sh.XaxisUnits = "mbar"
                sh.Z_axis_descr = "Target speed (rpm)"
                sh.Varname = "Target idle speed map (mrwWTAD_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                //sh.Y_axis_descr = "Engine speed (rpm)";
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.X_axis_descr = "Temperature (°C)"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.XaxisUnits = "°C"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Correction"
                sh.Correction = 0.0001
                sh.Varname = "Weighting torque correction map (mrwKFTkorr) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else
            {
                sh.Category = "Debug detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

            }
        }
        else if (sh.Y_axis_length == 5 && sh.X_axis_length == 4)
        {
            if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                //sh.Y_axis_descr = "Engine speed (rpm)";
                sh.X_axis_descr = "Air pressure (mbar)"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.YaxisUnits = "°C"
                sh.XaxisUnits = "mbar"
                sh.Z_axis_descr = "Correction factor"
                sh.Correction = 0.0001
                sh.Varname = "Water temp full load increase correction map (mrwBPL_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        else if (sh.X_axis_length == 20 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID / 256 == 0xF9)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                sh.Correction = 0.01
                sh.Varname = "EGR Shutdown timed treshold map (arwMEAB2KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Z_axis_descr = "Permissible time (s)"
                sh.Y_axis_offset = -273.1
                sh.Y_axis_correction = 0.1
                sh.Correction = 0.02
                sh.Varname = "Permissible heating time map (mrwWTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                var arwREGCount: Int = getMapNameCountForCodeBlock("EGR shutdown treshold -", sh.CodeBlock, newSymbols, false)
                arwREGCount--
                if (arwREGCount % 2 == 0)
                {
                    sh.Varname = "EGR shutdown treshold - lower hysteresis [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwMEAB0KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (arwREGCount % 2 == 1)
                {
                    sh.Varname = "EGR shutdown treshold - upper hysteresis [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwMEAB1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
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
    if (sh.Length == 36)
    {
        if (sh.X_axis_length == 18 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID == 0xEBB2 || sh.X_axis_ID == 0xEBB4)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mV"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Offset = -273.1
                sh.Correction = 0.1
                sh.Y_axis_correction = 4.88758
                sh.Varname = "Intake manifold temperature sensor linearization (anwSTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xEB96)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mV"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Offset = -273.1
                sh.Correction = 0.1
                sh.Y_axis_correction = 4.88758
                sh.Varname = "Cylinder head water temperature sensor linearization (anwWTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                ctx.eb96CylHeadPresent = true
            }
            else if (sh.X_axis_ID == 0xEB90)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mV"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Offset = -273.1
                sh.Correction = 0.1
                sh.Y_axis_correction = 4.88758
                sh.Varname = "Fuel temperature sensor linearization (anwKTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xEB92)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mV"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Offset = -273.1
                sh.Correction = 0.1
                sh.Y_axis_correction = 4.88758
                if (ctx.eb96CylHeadPresent == true)
                {
                    sh.Varname = "Fuel temperature sensor linearization (anwKTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
                else
                {
                    sh.Varname = "Air temperature sensor linearization (anwLTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
            }
            else if (sh.X_axis_ID == 0xEB94)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mV"
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Offset = -273.1
                sh.Correction = 0.1
                sh.Y_axis_correction = 4.88758
                if (ctx.eb96CylHeadPresent == true)
                {
                    sh.Varname = "Air temperature sensor linearization (anwLTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
                else
                {
                    sh.Varname = "Cylinder head water temperature sensor linearization (anwWTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
            }
            /*else
            {
                sh.Category = "Debug detected maps";
                sh.Subcategory = "Misc";
                sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

            }*/
        }
        else if (sh.X_axis_length == 6 && sh.Y_axis_length == 3)
        {
            if (sh.X_axis_ID / 256 == 0xC0 && sh.Y_axis_ID / 256 == 0xEA)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                //sh.Y_axis_descr = "Engine speed (rpm)";
                sh.Y_axis_descr = "Air pressure (mbar)"
                sh.X_axis_descr = "Injected quantity (mg/stroke)"
                sh.X_axis_correction = 0.01
                sh.XaxisUnits = "mgst"
                sh.YaxisUnits = "mbar"
                sh.Z_axis_descr = "Correction factor (%)"
                sh.Correction = 0.0001
                sh.Varname = "Boost pressure correction characteristic map (ldwTVPAKF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        /*else
        {
            sh.Category = "Debug detected maps";
            sh.Subcategory = "Misc";
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

        }*/
        return true
    }
    if (sh.Length == 32)
    {
        if (sh.X_axis_length == 16 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID / 256 == 0xC0)
            {
                var pidCount: Int = getMapNameCountForCodeBlock("PID map -", sh.CodeBlock, newSymbols, false)
                pidCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Turbo"
                sh.Y_axis_correction = 0.015022
                sh.YaxisUnits = "l/h"
                sh.Y_axis_descr = "Consumption (l/h)"
                sh.Z_axis_descr = "Output PID value multiplication"
                sh.Correction = 0.0001
                if (pidCount % 4 == 3)
                {
                    sh.Varname = "PID map - P amplification (ldwPRfakKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
                if (pidCount % 4 == 2)
                {
                    sh.Varname = "PID map - DT1 memory factor (ldwDR_gfKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
                if (pidCount % 4 == 1)
                {
                    sh.Varname = "PID map - D amplification (ldwDRfakKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
                if (pidCount % 4 == 0)
                {
                    sh.Varname = "PID map - I amplification (ldwIRfakKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
            }
            else if (sh.X_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.YaxisUnits = "rpm"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.Z_axis_descr = "Actuator limit (%)"
                sh.Correction = 0.01
                sh.Varname = "Boost actuator upper limit curve (ldwDRmaxKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        else if (sh.X_axis_length == 4 && sh.Y_axis_length == 4)
        {
            if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC1)
            {
                var klwTCount: Int = getMapNameCountForCodeBlock("Air compressor switch-off time map -", sh.CodeBlock, newSymbols, false)
                klwTCount--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.XaxisUnits = "°C"
                sh.X_axis_descr = "Engine temperature (°C)"
                sh.Y_axis_descr = "Air Pressure (mbar)"
                sh.YaxisUnits = "mbar"
                sh.Z_axis_descr = "Switch-off time (s)"
                sh.Correction = 0.01
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 8
                sh.X_axis_address = sh.Flash_start_address.toInt() - 20
                if (klwTCount % 2 == 0)
                {
                    sh.Varname = "Air compressor switch-off time map - min (klwTMIN_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
                if (klwTCount % 2 == 1)
                {
                    sh.Varname = "Air compressor switch-off time map - max (klwTMAX_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                }
            }
            else if (sh.X_axis_ID / 256 == 0xC0 && sh.Y_axis_ID / 256 == 0xDB)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Smoke/boost pressure compensation map (mrwKFPkorr) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_correction = 0.0001
                sh.YaxisUnits = "-"
                sh.Y_axis_descr = "Multiplicative factors"
                sh.X_axis_descr = "Boost Pressure (mbar)"
                sh.XaxisUnits = "mbar"
                sh.Z_axis_descr = "Correction"
                sh.Correction = 0.0001
                sh.X_axis_address = sh.Flash_start_address.toInt() - 8
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 20
            }
            else if (sh.X_axis_ID / 256 == 0xF9 && sh.Y_axis_ID / 256 == 0xC1)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Air conditioning torque requirement map (mrwKLMD_KF) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.XaxisUnits = "rpm"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Torque loss due to air conditioning (NM)"
                sh.Correction = 0.1
                sh.X_axis_address = sh.Flash_start_address.toInt() - 8
                sh.Y_axis_address = sh.Flash_start_address.toInt() - 20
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
    if (sh.Length == 30)
    {
        if (sh.X_axis_length == 15 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID / 256 == 0xEA)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Water heat dissipation map (kmw_ThHzKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Correction = 0.0000244141
            }
        }
        else
        {
            sh.Category = "Debug detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

        }
        return true
    }
    if (sh.Length == 26)
    {
        if (sh.X_axis_length == 13 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID / 256 == 0xE9)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "EGR Air linearization map (arwLMBLIKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "MAF sensor raw value (%)"
                sh.YaxisUnits = "%"
                sh.Y_axis_correction = 0.01
                sh.Z_axis_descr = "Air flow (kg/h)"
                sh.Correction = 0.1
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
    if (sh.Length == 24)
    {
        if (sh.X_axis_length == 12 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID / 256 == 0xEA)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Water heat map based on combustion (kmw_ThMeKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "Flow (l/h)"
                sh.YaxisUnits = "l/h"
                sh.Y_axis_correction = 0.01502200489
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Correction = 0.0000244141
            }
            else if (sh.X_axis_ID / 256 == 0xEC || sh.X_axis_ID / 256 == 0xF9)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "ASG-ECO Mode torque limiter (mrwBDB2_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                sh.Correction = 0.01
            }
        }
        else
        {
            sh.Category = "Debug detected maps"
            sh.Subcategory = "Misc"
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"

        }
        return true
    }
    if (sh.Length == 22)
    {
        if (sh.X_axis_length == 11 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Varname = "Starting torque quantity characterization (mrwANFAHKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Air flow (mg/stroke)"
                sh.Correction = 0.01
            }
        }
        /*else
        {
            sh.Category = "Debug detected maps";
            sh.Subcategory = "Misc";
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

        }*/
        return true
    }
    if (sh.Length == 20)
    {
        if (sh.Y_axis_length == 5 && sh.X_axis_length == 2)
        {
            //if (sh.Y_axis_ID == 0xC1A2)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                //sh.Y_axis_descr = "Engine speed (rpm)";
                sh.Y_axis_descr = "Air pressure"
                sh.X_axis_descr = "Temperature" //IAT, ECT or Fuel temp?
                sh.X_axis_correction = 0.1
                sh.X_axis_offset = -273.1
                sh.Z_axis_descr = "Time (sec)"
                sh.Correction = 0.01
                sh.Varname = "Pre-glow map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        if (sh.X_axis_length == 10 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID == 0xEBB6)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "mV"
                sh.YaxisUnits = "mv"
                sh.Y_axis_correction = 4.887585532747
                sh.Z_axis_descr = "Temperature (°C)"
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Varname = "Heating linearization map (anwHZA_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xC5E2 || sh.X_axis_ID == 0xC57E || sh.X_axis_ID == 0xC5FE)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Selected Map"
                sh.Correction = 0.00390625
                sh.Varname = "Selector for start of injection map (fnwSWGK_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xC19E)
            {
                var ldwRCount: Int = getMapNameCountForCodeBlock("Boost control -", sh.CodeBlock, newSymbols, false)
                ldwRCount--
                if (ldwRCount % 2 == 1)
                {
                    sh.Varname = "Boost control - maximum positive deviation (ldwRMXpRKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwRMXpRKL"
                    sh.Z_axis_descr = "Maximum deviation (mbar)"
                    //sh.Correction = 0.01;
                }
                if (ldwRCount % 2 == 0)
                {
                    sh.Varname = "Boost control - cold start shutdown water characteristic map (ldwKSTWKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwKSTWKL"
                    sh.Z_axis_descr = "Boost switch-off time (s)"
                    sh.Correction = 0.01
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
            }
            else if (sh.X_axis_ID == 0xC16A)
            {
                var ldwRCount: Int = getMapNameCountForCodeBlock("Boost control -", sh.CodeBlock, newSymbols, false)
                ldwRCount--
                if (ldwRCount % 3 == 1)
                {
                    sh.Varname = "Boost control - maximum positive deviation (ldwRMXpRKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwRMXpRKL"
                    sh.Z_axis_descr = "Maximum deviation (mbar)"
                    //sh.Correction = 0.01;
                }
                if (ldwRCount % 3 == 0)
                {
                    sh.Varname = "Boost control - cold start shutdown water characteristic map (ldwKSTWKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwKSTWKL"
                    sh.Z_axis_descr = "Boost switch-off time (s)"
                    sh.Correction = 0.01
                }
                if (ldwRCount % 3 == 2)
                {
                    sh.Varname = "Boost control -(fakemap probably)"
                    //sh.Userdescription = "ldwKSTWKL";
                    //sh.Z_axis_descr = "Boost switch-off time (s)";
                    //sh.Correction = 0.01;
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
            }
            else if (sh.X_axis_ID == 0xC19C || sh.X_axis_ID == 0xC168 || sh.X_axis_ID == 0xC1AC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Ambient temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Time to engine-off (s)"
                sh.Correction = 0.1
                sh.Varname = "Engine-off command delay time characteristic map (khwUTF_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID / 256 == 0xEA || sh.X_axis_ID == 0xE9FE)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Ambient temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Temperature treshold (°C)"
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Varname = "Cooling water heating characteristic map (khwKHTL_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xEC2E)
            {
                var ece2Count: Int = getMapNameCountForCodeBlock("   ", sh.CodeBlock, newSymbols, false)
                ece2Count--
                sh.Y_axis_descr = "Engine speed (rpm"
                sh.YaxisUnits = "rpm"
                //sh.Y_axis_correction = 0.1;
                //sh.Y_axis_offset = -273.1;
                if (ece2Count % 7 == 6)
                {
                    sh.Varname = "   Boost pressure control ON treshold line (ldwREG1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwREG1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 7 == 5)
                {
                    sh.Varname = "   Boost pressure control OFF treshold line (ldwREG0WKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwREG0WKL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 7 == 4)
                {
                    sh.Varname = "   (fakemap)"
                    //sh.Userdescription = "ldwREG0WKL";
                    //sh.Z_axis_descr = "Injected quantity (mg/stroke)";
                    //sh.Correction = 0.01;
                }
                if (ece2Count % 7 == 3)
                {
                    sh.Varname = "   (fakemap) "
                    //sh.Userdescription = "ldwREG0WKL";
                    //sh.Z_axis_descr = "Injected quantity (mg/stroke)";
                    //sh.Correction = 0.01;
                }
                if (ece2Count % 7 == 2)
                {
                    sh.Varname = "   EGR control small-quantity on characteristic line (arwREG1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                    sh.Y_axis_correction = 1.0
                    sh.Y_axis_offset = 0.0
                }
                if (ece2Count % 7 == 1)
                {
                    sh.Varname = "   EGR control small-quantity off characteristic line (arwREG0KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG0KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                    sh.Y_axis_correction = 1.0
                    sh.Y_axis_offset = 0.0
                }
                if (ece2Count % 7 == 0)
                {
                    sh.Varname = "   Boost intake manifold vacuum detection curve (mrwLDFU_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwLDFU_KL"
                    sh.Z_axis_descr = "Pressure difference (mbar)"
                    //sh.Correction = 0.01;
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
            }
            else if (sh.X_axis_ID == 0xEC38)
            {
                var ece2Count: Int = getMapNameCountForCodeBlock("   ", sh.CodeBlock, newSymbols, false)
                ece2Count--
                sh.Y_axis_descr = "Engine speed (rpm"
                sh.YaxisUnits = "rpm"
                //sh.Y_axis_correction = 0.1;
                //sh.Y_axis_offset = -273.1;
                if (ece2Count % 7 == 6)
                {
                    sh.Varname = "   Boost pressure control ON treshold line (ldwREG1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwREG1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 7 == 5)
                {
                    sh.Varname = "   Boost pressure control OFF treshold line (ldwREG0WKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwREG0WKL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 7 == 4)
                {
                    sh.Varname = "   (fakemap)"
                    //sh.Userdescription = "ldwREG0WKL";
                    //sh.Z_axis_descr = "Injected quantity (mg/stroke)";
                    //sh.Correction = 0.01;
                }
                if (ece2Count % 7 == 3)
                {
                    sh.Varname = "   (fakemap) "
                    //sh.Userdescription = "ldwREG0WKL";
                    //sh.Z_axis_descr = "Injected quantity (mg/stroke)";
                    //sh.Correction = 0.01;
                }
                if (ece2Count % 7 == 2)
                {
                    sh.Varname = "   EGR control small-quantity on characteristic line (arwREG1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                    sh.Y_axis_correction = 1.0
                    sh.Y_axis_offset = 0.0
                }
                if (ece2Count % 7 == 1)
                {
                    sh.Varname = "   EGR control small-quantity off characteristic line (arwREG0KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG0KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                    sh.Y_axis_correction = 1.0
                    sh.Y_axis_offset = 0.0
                }
                if (ece2Count % 7 == 0)
                {
                    sh.Varname = "   Boost intake manifold vacuum detection curve (mrwLDFU_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwLDFU_KL"
                    sh.Z_axis_descr = "Pressure difference (mbar)"
                    //sh.Correction = 0.01;
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
            }
            else if (sh.X_axis_ID == 0xEC2C)
            {
                var ece2Count: Int = getMapNameCountForCodeBlock("   ", sh.CodeBlock, newSymbols, false)
                ece2Count--
                sh.Y_axis_descr = "Engine speed (rpm"
                sh.YaxisUnits = "rpm"
                //sh.Y_axis_correction = 0.1;
                //sh.Y_axis_offset = -273.1;
                if (ece2Count % 7 == 5)
                {
                    sh.Varname = "   Boost pressure control ON treshold line (ldwREG1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwREG1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 7 == 4)
                {
                    sh.Varname = "   Boost pressure control OFF treshold line (ldwREG0WKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwREG0WKL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (ece2Count % 7 == 3)
                {
                    sh.Varname = "   (fakemap)"
                    //sh.Userdescription = "ldwREG0WKL";
                    //sh.Z_axis_descr = "Injected quantity (mg/stroke)";
                    //sh.Correction = 0.01;
                }
                if (ece2Count % 7 == 2)
                {
                    sh.Varname = "   (fakemap) "
                    //sh.Userdescription = "ldwREG0WKL";
                    //sh.Z_axis_descr = "Injected quantity (mg/stroke)";
                    //sh.Correction = 0.01;
                }
                if (ece2Count % 7 == 1)
                {
                    sh.Varname = "   EGR control small-quantity on characteristic line (arwREG1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                    sh.Y_axis_correction = 1.0
                    sh.Y_axis_offset = 0.0
                }
                if (ece2Count % 7 == 0)
                {
                    sh.Varname = "   EGR control small-quantity off characteristic line (arwREG0KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwREG0KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                    sh.Y_axis_descr = "Engine speed (rpm)"
                    sh.YaxisUnits = "rpm"
                    sh.Y_axis_correction = 1.0
                    sh.Y_axis_offset = 0.0
                }
                if (ece2Count % 7 == 6)
                {
                    sh.Varname = "   Boost intake manifold vacuum detection curve (mrwLDFU_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwLDFU_KL"
                    sh.Z_axis_descr = "Pressure difference (mbar)"
                    //sh.Correction = 0.01;
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
            }
            else if (sh.X_axis_ID == 0xC1A2 || sh.X_axis_ID == 0xC16C || sh.X_axis_ID == 0xC1B2)
            {
                var c1a2Count: Int = getMapNameCountForCodeBlock("Delay - ", sh.CodeBlock, newSymbols, false)
                c1a2Count--
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c1a2Count % 2 == 1)
                {
                    sh.Varname = "Delay - EGR start time after startup (anwANSTWKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "anwANSTWKL"
                    sh.Z_axis_descr = "Time (s)"
                    sh.Correction = 0.01
                }
                if (c1a2Count % 2 == 0)
                {
                    sh.Varname = "Delay - Starting IQ after startup (mrwSTMFRKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwSTMFRKL"
                    sh.Z_axis_descr = "Time (s)"
                    sh.Correction = 0.01
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
            }
            else if (sh.X_axis_ID == 0xF94A)
            {
                var f94aCount: Int = getMapNameCountForCodeBlock("Map -", sh.CodeBlock, newSymbols, false)
                f94aCount--
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                //sh.Y_axis_correction = 0.1;
                //sh.Y_axis_offset = -273.1;
                if (f94aCount % 5 == 4)
                {
                    sh.Varname = "Map - time for delayed shutdown (arwTi_abKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwTi_abKL"
                    sh.Z_axis_descr = "Time (s)"
                    sh.Correction = 0.01
                }
                if (f94aCount % 5 == 3)
                {
                    sh.Varname = "Map - Minimum IQ control upper treshold (zmwMEmi1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "zmwMEmi1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f94aCount % 5 == 2)
                {
                    sh.Varname = "Map - Minimum IQ control lower treshold (zmwMEmi0KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "zmwMEmi0KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f94aCount % 5 == 1)
                {
                    sh.Varname = "Map - Boost intake manifold vacuum state cancellation curve (mrwLDFO_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwLDFO_KL"
                    sh.Z_axis_descr = "Pressure difference (mbar)"
                    //sh.Correction = 0.01;
                }
                if (f94aCount % 5 == 0)
                {
                    sh.Varname = "Map - Boundary acceleration limited quantity curve (mrwBdnN_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwBdnN_KL"
                    sh.Z_axis_descr = "Correction factor"
                    sh.Correction = 0.0001
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
            }
            else if (sh.X_axis_ID == 0xF948)
            {
                var f94aCount: Int = getMapNameCountForCodeBlock("Map -", sh.CodeBlock, newSymbols, false)
                f94aCount--
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                //sh.Y_axis_correction = 0.1;
                //sh.Y_axis_offset = -273.1;
                if (f94aCount % 4 == 2)
                {
                    sh.Varname = "Map - Minimum IQ control upper treshold (zmwMEmi1KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "zmwMEmi1KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f94aCount % 4 == 1)
                {
                    sh.Varname = "Map - Minimum IQ control lower treshold (zmwMEmi0KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "zmwMEmi0KL"
                    sh.Z_axis_descr = "Injected quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f94aCount % 4 == 3)
                {
                    sh.Varname = "Map - Boost intake manifold vacuum state cancellation curve (mrwLDFO_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwLDFO_KL"
                    sh.Z_axis_descr = "Pressure difference (mbar)"
                    //sh.Correction = 0.01;
                }
                if (f94aCount % 4 == 0)
                {
                    sh.Varname = "Map - Boundary acceleration limited quantity curve (mrwBdnN_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwBdnN_KL"
                    sh.Z_axis_descr = "Correction factor"
                    sh.Correction = 0.0001
                }
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
            }
            else if (sh.X_axis_ID == 0xC1AE || sh.X_axis_ID == 0xC178 || sh.X_axis_ID == 0xC1BE)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Fuel Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Correction factor"
                sh.Correction = 0.00390625
                sh.Varname = "BIP - Fuel temperature correction curve (zmwBPKorKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xEC5E || sh.X_axis_ID == 0xEC5C || sh.X_axis_ID == 0xEC68)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Fuel Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                //sh.Y_axis_offset = -273.1;
                sh.Z_axis_descr = "Corrected fuel Temperature (°C)"
                sh.Correction = 0.1
                sh.Varname = "Fuel temperature correction curve (zmwMKorKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xC5BA || sh.X_axis_ID == 0xC556 || sh.X_axis_ID == 0xC5D6)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Voltage (mV)"
                sh.YaxisUnits = "mv"
                sh.Y_axis_correction = 20.372434017595
                //sh.Y_axis_offset = -273.1;
                sh.Z_axis_descr = "Time (microseconds)"
                //sh.Correction = 0.1;
                sh.Varname = "BIP - Basic voltage linearization map (zmwBPGndKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xEB98 || sh.X_axis_ID == 0xEB9A)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Voltage (mV)"
                sh.YaxisUnits = "mv"
                sh.Y_axis_correction = 4.887585532747
                //sh.Y_axis_offset = -273.1;
                sh.Z_axis_descr = "Sensor (%)"
                sh.Correction = 0.01
                sh.Varname = "RME Sensor linearization map (anwRME_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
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

    if (sh.Length >= 18 && sh.Length <= 70)
    {
        if (sh.X_axis_ID / 16 == 0xC1A && sh.Y_axis_ID / 16 == 0xEC3)
        {

            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Limiters"
                //Temp after intercooler
                sh.Y_axis_descr = "Temperature"
                sh.X_axis_descr = "Engine speed (rpm)" //IAT, ECT or Fuel temp?
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "%"
                sh.Correction = 0.01
                sh.Varname = "IQ by air intake temp[" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        else if (sh.X_axis_length == 3 && sh.Y_axis_length == 3)
        {
            if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xEC)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Air Temperature (°C)"
                sh.X_axis_descr = "Engine speed (rpm)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Correction factor"
                sh.Correction = 0.0001
                sh.XaxisUnits = "rpm"
                sh.YaxisUnits = "°C"
                sh.Varname = "Charged air overheat protection map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID / 256 == 0xC1 && sh.Y_axis_ID / 256 == 0xC2)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water Temperature (°C)"
                sh.X_axis_descr = "Vehicle speed (km/h)"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.X_axis_correction = 0.01
                sh.Z_axis_descr = "Correction factor"
                sh.Correction = 0.0001
                sh.XaxisUnits = "km/h"
                sh.YaxisUnits = "°C"
                sh.Varname = "Water overheat protection map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
        }
        /*else
        {
            sh.Category = "Debug detected maps";
            sh.Subcategory = "Misc";
            sh.Varname = "Map :" + sh.X_axis_length + " x " + sh.Y_axis_length + " IDs: X " + sh.X_axis_ID + " Y " + sh.Y_axis_ID + " Xr " + sh.X_axis_ID / 256 + " Yr " + sh.Y_axis_ID / 256 + " Len " + sh.Length + " XaM " + sh.X_axis_ID * 0xFFF0 + " YaM " + sh.Y_axis_ID * 0xFFF0 + " [ " + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";

        }*/

        /*else if (sh.X_axis_length == 16 && sh.Y_axis_length == 1 && sh.X_axis_ID / 256 == 0xC0)
        {

                    sh.Category = "Detected maps";
                    sh.Subcategory = "Turbo";
                    sh.Varname = "PID [" + DetermineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]";
        }*/

        return true
    }
    if (sh.Length == 16)
    {
        if (sh.X_axis_length == 8 && sh.Y_axis_length == 1)
        {
            if (sh.X_axis_ID == 0xC1B0 || sh.X_axis_ID == 0xC17A || sh.X_axis_ID == 0xC1C0)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Oil temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                sh.Z_axis_descr = "Correction (s)"
                sh.Correction = 0.02
                sh.Varname = "Oil temperature correction line for overrun (kuwNLOELKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID / 256 == 0xF9)
            {
                var f9Count: Int = getMapNameCountForCodeBlock("Map-", sh.CodeBlock, newSymbols, false)
                f9Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Engine speed (rpm)"
                sh.YaxisUnits = "rpm"
                if (f9Count % 8 == 7)
                {
                    sh.Varname = "Map- Cooler water temp speed correction line (kuwKOR1_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "kuwKOR1_KL"
                    sh.Z_axis_descr = "Correction factor"
                    sh.Correction = 0.0001
                }
                if (f9Count % 8 == 6)
                {
                    sh.Varname = "Map- EGR cooler bypass switch-off line (arwERGnAus) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwERGnAus"
                    sh.Z_axis_descr = "Air (mg/stroke)"
                    sh.Correction = 0.1
                }
                if (f9Count % 8 == 5)
                {
                    sh.Varname = "Map- EGR cooler bypass switch-on line (arwERGnEin) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwERGnEin"
                    sh.Z_axis_descr = "Air (mg/stroke)"
                    sh.Correction = 0.1
                }
                if (f9Count % 8 == 4)
                {
                    sh.Varname = "Map- Boost shutdown freezing time characteristic (ldwVZDZ_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "ldwVZDZ_KL"
                    sh.Z_axis_descr = "Factor"
                    sh.Correction = 0.0001
                }
                if (f9Count % 8 == 3)
                {
                    sh.Varname = "Map- ARD shaper gradient bandwidth positive trend - negative offset (mrwFPoU_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFPoU_KL"
                    sh.Z_axis_descr = "Injected Quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f9Count % 8 == 2)
                {
                    sh.Varname = "Map- ARD shaper gradient bandwidth positive trend - positive offset (mrwFPoO_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFPoO_KL"
                    sh.Z_axis_descr = "Injected Quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f9Count % 8 == 1)
                {
                    sh.Varname = "Map- ARD shaper gradient bandwidth negative trend - negative offset (mrwFNoU_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFNoU_KL"
                    sh.Z_axis_descr = "Injected Quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
                if (f9Count % 8 == 0)
                {
                    sh.Varname = "Map- ARD shaper gradient bandwidth negative trend - positive offset (mrwFNoO_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "mrwFNoO_KL"
                    sh.Z_axis_descr = "Injected Quantity (mg/stroke)"
                    sh.Correction = 0.01
                }
            }
            else if (sh.X_axis_ID == 0xE9D8 || sh.X_axis_ID == 0xE9CA || sh.X_axis_ID == 0xE9EE) 
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Speed (rpm)"
                sh.YaxisUnits = "rpm"
                sh.Z_axis_descr = "Duty cycle (%)"
                sh.Correction = 0.01
                sh.Varname = "Electric fan speed characterization curve (kuwElLFTKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xEA22 || sh.X_axis_ID == 0xEA38)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Water temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_offset = -273.1
                sh.Y_axis_correction = 0.1
                sh.Z_axis_descr = "Corrected temperature (°C)"
                sh.Correction = 0.1
                sh.Offset = -273.1
                sh.Varname = "Ambient temperature water correction line (kmwWTkorKL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xE972 || sh.X_axis_ID == 0xE968 || sh.X_axis_ID == 0xE97E)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "%"
                sh.YaxisUnits = "%"
                sh.Y_axis_correction = 0.01
                sh.Z_axis_descr = "Freeze time (s)"
                sh.Correction = 0.01
                sh.Varname = "Boost shutdown freeze time curve (ldwVZAR_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xC1B8 || sh.X_axis_ID == 0xC182 || sh.X_axis_ID == 0xC1C8)
            {
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Pedal position (%)"
                sh.YaxisUnits = "%"
                sh.Y_axis_correction = 0.01
                sh.Z_axis_descr = "Engine speed (rpm)"
                sh.Varname = "Pedal position linearization map (mrwADR_KL) [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
            }
            else if (sh.X_axis_ID == 0xC1A2 || sh.X_axis_ID == 0xC1B2)
            {
                var c1a2Count: Int = getMapNameCountForCodeBlock("EGR-", sh.CodeBlock, newSymbols, false)
                c1a2Count--
                sh.Category = "Detected maps"
                sh.Subcategory = "Misc"
                sh.Y_axis_descr = "Temperature (°C)"
                sh.YaxisUnits = "°C"
                sh.Y_axis_correction = 0.1
                sh.Y_axis_offset = -273.1
                if (c1a2Count % 2 == 0)
                {
                    sh.Varname = "EGR- Engine temperature dependend drop map [" + determineNumberByFlashBank(sh.Flash_start_address, newCodeBlocks) + "]"
                    sh.Userdescription = "arwUMDRpKL"
                    sh.Z_axis_descr = "Rotations since start"
                }
                if (c1a2Count % 2 == 1)
                {

                }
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
    return false
}
