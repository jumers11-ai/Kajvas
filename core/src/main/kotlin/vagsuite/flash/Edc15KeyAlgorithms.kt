package vagsuite.flash

import vagsuite.util.u8

/**
 * Seed/key security-access algorithms shared across EDC15 tooling. Pulled out of
 * [Edc15VM] (where this exact math already lived, as its own private
 * `LVL41Auth` method, doing EEPROM-only access via `accessMode 0x41`) so
 * [Edc15FlashVM] can reuse the identical algorithm for flash access — same
 * shape, different key constant per EDC15 sub-variant (P/V/VM+). This is a pure extraction:
 * the math itself is unchanged from Edc15VM's original private method.
 */
internal object Edc15KeyAlgorithms {
    private const val M32 = 0xFFFFFFFFL

    /**
     * Computes the EDC15 security access key (level 0x41) from the 4-byte seed.
     *
     * The seed is split into two 16-bit words which are mixed over five rounds.
     * Each round shifts the low word left, then either carries the top bit of
     * the high word into bit 0 of the low word (plain round), or performs a
     * deeper mix that also folds in the two halves of the fixed auth key and
     * rebuilds the control word (mixing round).
     *
     * Borrowed from https://github.com/fjvva/ecu-tool and simplified.
     * Thanks to Javier Vazquez Vidal (https://github.com/fjvva).
     *
     * PORT: C# `uint` values are carried in a Kotlin `Long` and masked to 32 bits after every
     * operation that could leave the unsigned 32-bit range (shifts, additions).
     *
     * @param authKey Fixed auth key (C# uint); used as two 16-bit halves.
     * @param controlWord Mutable working register of the mixer (0x03800000) (C# uint).
     * @param seed The 4-byte seed received from the ECU.
     * @return The 4-byte key, packed as two big-endian 16-bit words.
     */
    internal fun ComputeLvl41Key(authKey: Long, controlWord: Long, seed: ByteArray): ByteArray {
        var controlWordV = controlWord and M32

        // Split the seed into two 16-bit words (big-endian).
        var lowWord: Long = ((seed.u8(0) shl 8) + seed.u8(1)).toLong() and M32
        var highWord: Long = ((seed.u8(2) shl 8) + seed.u8(3)).toLong() and M32

        // Split the fixed auth key into its two 16-bit halves.
        val keyHi: Long = (authKey and M32) ushr 16
        val keyLo: Long = authKey and 0xFFFFL

        for (round in 0 until 5) {
            // Capture the low word's top bit before shifting it left; it
            // selects the round variant below.
            val topBit = lowWord and 0x8000L
            lowWord = (lowWord shl 1) and M32

            if (topBit == 0L) {
                // Plain round: carry the top bit of the high word into bit 0
                // of the low word, and shift the high word left as well.
                lowWord = lowWord and 0xFFFEL
                lowWord = lowWord or ((highWord and 0x8000L) ushr 15)
                highWord = (highWord shl 1) and M32
            } else {
                // Mixing round: double the high word and rebuild the control
                // word around its low byte.
                val doubleHigh = (highWord + highWord) and M32
                lowWord = lowWord and 0xFFFEL

                // Low byte becomes (low byte of the doubled high word) | 1,
                // with the upper bytes of the old control word preserved.
                controlWordV = (((doubleHigh and 0xFFL) or 1L) + (controlWordV and 0xFFFFFF00L)) and M32
                controlWordV = (controlWordV and 0xFFFF00FFL) or doubleHigh

                // Fold the overflow bits of the doubling back in, use the top
                // bit of the result for bit 0, then overlay the low word.
                val foldedHigh = ((highWord and 0xFFFFL) + (doubleHigh and 0xFFFF0000L)) and M32
                var newLowWord = ((foldedHigh and 0xFFFF0000L) + ((foldedHigh and 0xFFFFL) ushr 15)) and M32
                newLowWord = newLowWord or lowWord

                // Mix in the two halves of the fixed auth key.
                controlWordV = controlWordV xor keyHi
                newLowWord = newLowWord xor keyLo

                highWord = controlWordV
                lowWord = newLowWord
            }
        }

        // Truncate to 16 bits and pack the key, big-endian per word.
        lowWord = lowWord and 0xFFFFL
        highWord = highWord and 0xFFFFL

        return byteArrayOf(
            (lowWord ushr 8).toByte(),   // low word, high byte
            lowWord.toByte(),            // low word, low byte
            (highWord ushr 8).toByte(),  // high word, high byte
            highWord.toByte()            // high word, low byte
        )
    }
}
