package vagsuite.flash

import vagsuite.util.hex2
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

/**
 * Port of kw1281/Blocks/SensorValue.cs: one measuring-block value (sensor id + two raw bytes) and its
 * display text. `byte` parameters are Ints 0..255.
 */
class SensorValue(val SensorID: Int, val A: Int, val B: Int) {
    private val U16: Int get() = (A shl 8) or B

    /** A:B as a signed 16-bit value, A is the high byte. */
    private val S16: Int get() = if (U16 >= 0x8000) U16 - 0x10000 else U16

    private fun S8(value: Int): Int = if (value >= 0x80) value - 0x100 else value

    override fun toString(): String {
        // https://www.blafusel.de/obd/obd2_kw1281.html#7
        return when (SensorID) {
            1 -> "${CsDouble(0.2 * A * B)} rpm"
            2 -> "${F(A * 0.002 * B, 1)} %"
            3 -> "${F(0.002 * A * B, 1)} Deg"
            4 -> "${F(abs(B - 127) * 0.01 * A, 1)} °${if (B > 127) "ATDC" else "BTDC"}" // Degrees
            5 -> "${F(A * (B - 100) * 0.1, 1)} °C" // Degrees C
            6 -> "${F(0.001 * A * B, 1)} V"
            7 -> "${CsDouble(0.01 * A * B)} km/h"
            8 -> F(0.1 * A * B, 1)
            9 -> "${F((B - 127) * 0.02 * A, 1)} Deg"
            10 -> if (B == 0) "Cold" else "Warm"
            11 -> F(0.0001 * A * (B - 128) + 1, 1)
            12 -> "${F(0.001 * A * B, 1)} Ω" // Ohm
            13 -> "${F((B - 127) * 0.001 * A, 1)} mm"
            14 -> "${F(0.005 * A * B, 1)} bar"
            15 -> "${F(0.01 * A * B, 1)} ms"
            16 -> "${Bin8(A)} ${Bin8(B)}"
            17 -> "\"${A.toChar()}${B.toChar()}\""
            18 -> "${F(0.04 * A * B, 1)} mbar"
            19 -> "${F(A * B * 0.01, 1)} l"
            20 -> "${F(A * (B - 128) / 128.0, 1)} %"
            21 -> "${F(0.001 * A * B, 1)} V"
            22 -> "${F(0.001 * A * B, 1)} ms"
            23 -> "${F(B / 256.0 * A, 1)} %"
            24 -> "${F(0.001 * A * B, 1)} A"
            25 -> "${F((B * 1.421) + (A / 182.0), 1)} g/s"
            26 -> "${B - A} C"
            27 -> "${F(abs(B - 128) * 0.01 * A, 1)} °${if (B < 128) "ATDC" else "BTDC"}" // Degrees
            28 -> "${B - A}"
            29 -> if (B < A) "Map 1" else "Map 2"
            30 -> "${F(B / 12.0 * A, 1)} Deg k/w"
            31 -> F(B / 2560.0 * A, 1)
            32 -> "${if (B > 128) B - 256 else B}"
            33 -> "${F(if (A == 0) 100.0 * B else 100.0 * B / A, 1)} %"
            34 -> "${F((B - 128) * 0.01 * A, 1)} Deg k/w" // crank angle ("KW" = Kurbelwelle), not kW
            35 -> "${F(0.01 * A * B, 1)} l/h"
            36 -> "${A * 2560 + B * 10} km"
            // 37 => ???,
            38 -> "${F((B - 128) * 0.001 * A, 1)} Deg k/w"
            39 -> "${F(B / 256.0 * A, 1)} mg/h"
            40 -> "${F(B * 0.1 + (25.5 * A) - 400, 1)} A"
            41 -> "${B + A * 255} Ah"
            42 -> "${F(B * 0.1 + (25.5 * A) - 400, 1)} Kw"
            43 -> "${F(B * 0.1 + (25.5 * A), 1)} V"
            44 -> "${D2(A)}:${D2(B)}"
            45 -> F(0.1 * A * B / 100.0, 1)
            46 -> "${F((A * 256 + B - 32768) * 0.00275, 1)} Deg k/w"
            47 -> "${(B - 128) * A} ms"
            48 -> "${B + A * 255}"
            49 -> "${F(B / 4.0 * A * 0.1, 1)} mg/h"
            50 -> "${F(if (A == 0) (B - 128) / 0.01 else (B - 128) / (0.01 * A), 1)} mbar"
            51 -> "${F(((B - 128) / 255.0) * A, 1)} mg/h"
            52 -> "${F(B * 0.02 * A - A, 1)} Nm"
            53 -> "${F((B - 128) * 1.4222 + 0.006 * A, 1)} g/s"
            54 -> "${A * 256 + B}"
            55 -> "${F(A * B / 200.0, 1)} s"
            56 -> "${A * 256 + B} WSC"
            57 -> "${A * 256 + B + 65536} WSC"
            58 -> "${F(S8(B) * 1.023, 1)} /s"
            59 -> F((A * 256 + B) / 32768.0, 1)
            60 -> "${F((A * 256 + B) * 0.01, 1)} sec"
            // C#: (A==0 ? (B - 128) : (B - 128) / A) is an int (integer division) formatted with F1
            61 -> F((if (A == 0) (B - 128) else (B - 128) / A).toDouble(), 1)
            62 -> "${F(0.256 * A * B, 1)} S"
            63 -> "\"${A.toChar()}${B.toChar()}\"?"
            64 -> "${A + B} Ω" // Ohm
            65 -> "${F(0.01 * A * (B - 127), 1)} mm"
            66 -> "${F((A * B) / 511.12, 1)} V"
            67 -> "${F(S16 * 2.5, 1)} Deg"
            68 -> "${F(S16 * 0.1358, 1)} deg/s"
            69 -> "${F(S16 * 0.3255, 1)} bar"
            70 -> "${F(S16 * 0.192, 1)} m/s²" // squared
            // 71-181: cross-checked against the table in domnulvlad/KLineKWP1281Lib (own code).
            // S16/U16 = A:B as a signed/unsigned 16-bit value, A is the high byte.
            71 -> "${A * B} cm"
            72 -> "${F((A * 255 + B * (211 - A)) / 4080.0, 2)} V"
            73 -> "${F(A * B * 0.01, 2)} Ohm"
            74 -> "${F(0.1 * A * B, 1)} months"
            75 -> "${A * 256 + B}"
            76 -> "${A * 255 + B} kOhm"
            77 -> "${F((255 * A + B * 60) / 4080.0, 2)} V"
            78 -> "${F(S8(B) * 1.819, 1)} /s"
            79 -> "$B"
            80 -> "${F(U16 / 100.0, 2)} kOhm"
            81 -> "${F(S16 * 0.04375, 1)} Deg"
            82 -> "${F(S16 * 0.00981, 2)} m/s²"
            83 -> "${F(S16 * 0.01, 2)} bar"
            84 -> "${F(S16 * 0.0973, 2)} m/s²"
            85 -> "${F(S16 * 0.002865, 2)} deg/s"
            86 -> "${F(A * B * 0.1, 1)} A"
            87 -> "${F(A * (B - 128) * 0.1, 1)} deg/s"
            88 -> "${F(A * B * 0.01, 2)} kOhm"
            89 -> "${A * 256 + B} h"
            90 -> "${F(A * B * 0.1, 1)} kg"
            91 -> "${F(A * (B - 128) * 0.1, 1)} Deg"
            92 -> "${A * B} km"
            93 -> "${F((B - 128) * A * 0.001, 2)} Nm"
            94 -> "${F(A * (B - 128) * 0.1, 1)} Nm"
            96 -> "${F(A * B * 0.1, 1)} mbar"
            97 -> "${(B - A) * 5} °C"
            98 -> "${F(A * B * 0.1, 1)} /km"
            99 -> "$S16"
            100 -> "${F(A * B * 0.1, 1)} bar"
            101 -> "${F(A * B * 0.001, 3)} l/mm"
            102 -> "${F(A * B * 0.1, 1)} mm"
            103 -> "${F(A + B * 0.05, 2)} V"
            104 -> "${F((B - 128) * A * 0.2, 1)} ml"
            105 -> "${F((B - 128) * A * 0.01, 2)} m"
            106 -> "${F((B - 128) * A * 0.1, 1)} km/h"
            112 -> "${F((B - 128) * A * 0.001, 3)} Deg"
            113 -> F((B - 128) * A * 0.01, 2)
            114 -> "${(B - 128) * A} m"
            115 -> "$S16 W"
            116 -> "$S16 rpm"
            117 -> "${F((B - 64) * A * 0.01, 1)} °C"
            119 -> "${F(A * B * 0.01, 1)} %"
            120 -> "${F(A * B * 1.41, 1)} Deg"
            121 -> F((B * 256 + A) * 0.5, 1)
            122 -> F((B * 256 + A - 32768) * 0.01, 2)
            124 -> "${F(A * B * 0.1, 1)} mA"
            125 -> "${A - B} dB"
            126 -> F(A * B * 0.1, 1)
            127 -> "${D4(2000 + (B and 0x7F))}.${D2(((A and 7) shl 1) or (B shr 7))}.${D2(A shr 3)}"
            128 -> "${A * B} rpm"
            129 -> "${F(A * B / 256.0, 1)} %"
            130 -> "${F(A * B / 2560.0, 2)} A"
            131 -> "${F(A * B * 0.5 - 30, 1)} Deg"
            132 -> "${F(A * B * 0.5, 1)} Deg"
            133 -> "${F(A * B / 256.0, 2)} V"
            134 -> "${A * B} km/h"
            135 -> "${A * B}"
            137 -> "${F(A * B * 0.01, 2)} ms"
            138 -> "${F(A * B * 0.001, 2)} V"
            143 -> "${F((B - 128) * A * 0.01, 1)} Deg k/w"
            144 -> "${F(A * B * 0.01, 2)} l/h"
            145 -> F(A * B * 0.01, 2)
            146 -> F(1 + (B - 128) * A * 0.0001, 3)
            148 -> F((B - 128) * A * 0.25, 1)
            149 -> "${F((B - 100) * A * 0.1, 1)} °C"
            150 -> "${F((256 * B + A) / 180.0, 1)} g/s"
            151 -> "${F((B - 128) * A * 0.01, 1)} Deg k/w"
            152 -> "${F(A * B * 0.025, 1)} mg/h"
            153 -> "${F((B - 128) * A / 255.0, 1)} mg/h"
            154 -> "${A * B} Deg"
            155 -> "${F(A * B * 0.01 - 90, 1)} Deg"
            156 -> "$U16 cm"
            157 -> "$S16 cm"
            158 -> "${F(U16 * 0.01, 1)} km/h"
            159 -> "${F(((B - 127) * 256 + A) * 0.1, 1)} °C"
            162 -> "${F(A * B * 0.448, 1)} Deg"
            164 -> "${if (B > 100 && B <= 200) B - 100 else B} %"
            165 -> "${B * 256 + A - 32768} mA"
            166 -> "${F(S16 * 2.5, 1)} deg/s"
            167 -> "${F(A * B * 0.001, 3)} mOhm"
            168 -> "${F(U16 * 0.01, 2)} %"
            169 -> "${A * B + 200} mV"
            170, 171 -> "${F(A * B / 2560.0, 2)} g"
            172 -> "${A * B} mg/km"
            173 -> "${F(A * B * 0.1, 1)} mg/s"
            174 -> "${F(A * B * 0.01, 2)} km"
            175 -> "${F(A * B * 0.005, 2)} bar"
            176 -> "${F(A * B * 0.1, 1)} ppm"
            177 -> "${(A - 128) * 256 + B} Nm"
            178 -> "${F(((A - 128) * 256 + B) * 6.0 / 51, 1)} deg/s"
            179 -> "${U16 * 10}"
            180 -> "${F(A * B / 256.0, 1)} kg/h"
            181 -> "${F(A * B * 0.001, 3)} mg/s"
            107 -> "${hex2(A)} ${hex2(B)}"
            142 -> "\"${A.toChar()}${B.toChar()}\""
            161 -> "${Bin8(A)} ${Bin8(B)}"
            163 -> "${D2(A)}:${D2(B)}"
            else -> "($SensorID $A $B)"
        }
    }

    companion object {
        /** C# `Convert.ToString(v, 2).PadLeft(8, '0')`. */
        private fun Bin8(v: Int): String = Integer.toBinaryString(v).padStart(8, '0')

        private fun D2(v: Int): String = String.format(Locale.ROOT, "%02d", v)

        private fun D4(v: Int): String = String.format(Locale.ROOT, "%04d", v)

        /**
         * C# `value.ToString("F<digits>")` (.NET Core 3.0+): the EXACT binary value is rounded to [digits]
         * decimals, exact ties to even (Dragon4 behaviour), and a negative value that rounds to zero keeps
         * its sign ("-0.0").
         */
        internal fun F(value: Double, digits: Int): String {
            if (value.isNaN()) return "NaN"
            if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
            val bd = BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN)
            var s = bd.toPlainString()
            val negative = value < 0.0 || (value == 0.0 && 1.0 / value < 0.0)
            if (negative && !s.startsWith("-")) s = "-$s"
            return s
        }

        /**
         * C# default `double.ToString()` (shortest round-trip digits; no ".0" for integral values; the values
         * formatted here never reach the exponent notation range).
         */
        internal fun CsDouble(value: Double): String {
            if (value.isNaN()) return "NaN"
            if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
            if (value == 0.0) return if (1.0 / value < 0.0) "-0" else "0"
            var s = BigDecimal(java.lang.Double.toString(value)).toPlainString()
            if (s.contains('.')) {
                s = s.trimEnd('0').trimEnd('.')
            }
            return s
        }
    }
}
