// The controllers that can be addressed on the K-line, by the two-digit number VAG prints on them
// ("01 - Engine", "17 - Instruments"). That number is the address byte in hex, which is why it is parsed and
// formatted as hex here and never as a decimal.
package vagsuite.kline

/**
 * One addressable controller.
 *
 * @param address the address byte sent in the 5-baud wake-up (0x01 for the engine).
 * @param name the controller's usual English name. The UI translates it; the core stays language-neutral so
 *   that its log lines and self-tests read the same everywhere.
 */
data class EcuModule(val address: Int, val name: String) {

    /** "01", "17", "46" — the two hex digits VAG prints, not a decimal number. */
    val code: String get() = String.format(java.util.Locale.ROOT, "%02X", address and 0xFF)

    /** "01 - Engine". */
    val label: String get() = "$code - $name"

    /**
     * Only the engine controller is the one this app can read, flash and whose maps it knows. Everything else is
     * diagnostics only: measuring blocks and fault memory.
     */
    val isEngine: Boolean get() = (address and 0xFF) == EcuModules.EngineAddress
}

/**
 * The catalogue of controllers offered for diagnostics.
 *
 * It is a convenience, not a limit: a car answers on the addresses its own controllers use, and an address that
 * is not here can be read all the same ([of] builds an entry for it). Equally, an address that IS here may be
 * missing from a given car, in which case the wake-up simply gets no answer — which is the honest outcome and
 * the reason nothing in the app claims a controller exists before it has answered.
 *
 * The list covers the controllers found on the K-line cars this app is aimed at (the EDC15 generation, roughly
 * 1998-2006). Later, CAN-only controllers are not reachable through a KKL cable at all.
 */
object EcuModules {

    /** The engine controller: the only one with map editing and flashing behind it. */
    const val EngineAddress = 0x01

    val Engine = EcuModule(EngineAddress, "Engine")

    /** The offered controllers, in the order VAG numbers them. */
    val All: List<EcuModule> = listOf(
        Engine,
        EcuModule(0x02, "Auto trans"),
        EcuModule(0x03, "ABS brakes"),
        EcuModule(0x08, "Auto HVAC"),
        EcuModule(0x09, "Central electrics"),
        EcuModule(0x15, "Airbags"),
        EcuModule(0x16, "Steering wheel"),
        EcuModule(0x17, "Instruments"),
        EcuModule(0x18, "Aux heat"),
        EcuModule(0x19, "CAN gateway"),
        EcuModule(0x22, "All wheel drive"),
        EcuModule(0x25, "Immobiliser"),
        EcuModule(0x35, "Central locking"),
        EcuModule(0x36, "Seat memory, driver"),
        EcuModule(0x37, "Navigation"),
        EcuModule(0x45, "Interior monitoring"),
        EcuModule(0x46, "Central convenience"),
        EcuModule(0x47, "Sound system"),
        EcuModule(0x55, "Headlight range"),
        EcuModule(0x56, "Radio"),
        EcuModule(0x65, "Tyre pressure"),
        EcuModule(0x69, "Trailer"),
        EcuModule(0x76, "Park assist"),
        EcuModule(0x77, "Telephone"),
    )

    /** The catalogue entry for [address], or null when the catalogue does not name it. */
    fun byAddress(address: Int): EcuModule? = All.firstOrNull { it.address == (address and 0xFF) }

    /** The catalogue entry for [address], or an unnamed entry when the catalogue does not have one. */
    fun of(address: Int): EcuModule = byAddress(address) ?: EcuModule(address and 0xFF, "")

    /**
     * The two-digit address the user typed ("17", "1", "0x46"), or null when it is not a usable address.
     *
     * Parsed as hex, because that is what the printed number is. 00 is not an address (it is the broadcast /
     * no-address value) and is refused.
     */
    fun parse(text: String): Int? {
        var s = text.trim().lowercase(java.util.Locale.ROOT)
        if (s.startsWith("0x")) s = s.substring(2)
        if (s.isEmpty() || s.length > 2) return null
        val n = s.toIntOrNull(16) ?: return null
        return if (n in 1..0xFF) n else null
    }

    /** "01 - Engine", or "2A" for an address the catalogue does not name. */
    fun describe(address: Int): String {
        val m = of(address)
        return if (m.name.isEmpty()) m.code else m.label
    }
}
