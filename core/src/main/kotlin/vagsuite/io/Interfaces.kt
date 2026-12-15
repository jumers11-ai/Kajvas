package vagsuite.io

/**
 * Rodzaje interfejsów diagnostycznych, które aplikacja potrafi obsłużyć, wraz z tym, co każdy z nich NAPRAWDĘ
 * potrafi. Ten podział nie jest kosmetyczny — on wynika z budowy sprzętu.
 *
 * Są dwa światy:
 *
 * 1. **Kabel przepuszczający (KKL)** — zwykła przejściówka USB↔K-line bez własnego procesora protokołu. Cały
 *    protokół prowadzi aplikacja, więc możliwe jest wszystko: KW1281 z potwierdzaniem bajt po bajcie, KWP2000,
 *    loader w RAM-ie, a przez to bloki pomiarowe VAG-a, pamięć błędów sterowników, adaptacje, tryb podstawowy
 *    oraz odczyt i zapis wsadu.
 *
 * 2. **Interpreter (ELM327 i zgodne)** — układ, który sam rozmawia z autem, a do aplikacji mówi tekstem. Nie
 *    udostępnia pojedynczych bajtów ani ich potwierdzeń, więc KW1281 jest przez niego niewykonalny — i żadne
 *    oprogramowanie tego nie obejdzie. Zostaje to, co przewiduje OBD-II (oraz usługi, które adapter potrafi
 *    wysłać surowo po KWP2000 i CAN).
 *
 * Ten sam interpreter bywa podłączany na cztery sposoby — USB, Bluetooth, Bluetooth LE i Wi-Fi — i to jest
 * różnica wyłącznie w transporcie, nie w możliwościach. Dlatego rodzaj interfejsu opisuje jedno i drugie
 * osobno: [family] mówi, co potrafi, a [transport] — jak się łączy.
 */
enum class InterfaceKind(
    val family: Family,
    val transport: Transport,
    /** Nazwa pokazywana użytkownikowi. */
    val label: String,
) {
    /** Zwykły kabel KKL (FTDI, CH340, CP210x, PL2303) przez przejściówkę OTG. */
    KklUsb(Family.RawKLine, Transport.Usb, "Kabel KKL (USB)"),

    /** ELM327 w wersji USB — ten sam interpreter, tylko po kablu. */
    Elm327Usb(Family.Interpreter, Transport.Usb, "ELM327 (USB)"),

    /** ELM327 Bluetooth klasyczny, port szeregowy po RFCOMM — najpowszechniejszy. */
    Elm327Bluetooth(Family.Interpreter, Transport.BluetoothSpp, "ELM327 (Bluetooth)"),

    /** ELM327 Bluetooth LE — tak działa większość nowszych i wszystkie „z iPhone'em". */
    Elm327Ble(Family.Interpreter, Transport.BluetoothLe, "ELM327 (Bluetooth LE)"),

    /** ELM327 Wi-Fi — adapter stawia własną sieć i słucha na gnieździe TCP. */
    Elm327WiFi(Family.Interpreter, Transport.Wifi, "ELM327 (Wi-Fi)"),
    ;

    enum class Family {
        /** Surowy K-line: pełne funkcje VAG-a. */
        RawKLine,

        /** Interpreter OBD-II: tylko to, co przewiduje OBD-II. */
        Interpreter,
    }

    enum class Transport { Usb, BluetoothSpp, BluetoothLe, Wifi }

    /** Czy przez ten interfejs da się prowadzić firmowe protokoły VAG-a (KW1281, KWP2000, loader w RAM-ie). */
    val rawKLine: Boolean get() = family == Family.RawKLine

    /** Czy to interpreter OBD-II. */
    val interpreter: Boolean get() = family == Family.Interpreter

    /** Czy przez ten interfejs wolno zapisywać wsad do sterownika. */
    val canFlash: Boolean get() = rawKLine

    companion object {
        val Default = KklUsb

        fun byName(name: String?): InterfaceKind =
            entries.firstOrNull { it.name == name } ?: Default
    }
}

/**
 * Powód, dla którego dana czynność nie przejdzie przez wybrany interfejs — albo null, gdy przejdzie.
 *
 * Jedno miejsce na tę decyzję, żeby każdy ekran odmawiał tak samo i z tego samego powodu, zamiast każdy po
 * swojemu albo, co gorsza, wcale.
 */
object InterfaceLimits {

    /** Czynności wymagające kabla przepuszczającego surowe bajty K-line. */
    fun needsRawKLine(kind: InterfaceKind, what: String): String? =
        if (kind.rawKLine) null
        else "$what wymaga kabla KKL. ${kind.label} jest interpreterem OBD-II: sam prowadzi protokół z autem i " +
            "nie udostępnia pojedynczych bajtów K-line, więc KW1281 jest przez niego niewykonalny."

    /** Czynności wymagające interpretera OBD-II. */
    fun needsInterpreter(kind: InterfaceKind, what: String): String? =
        if (kind.interpreter) null
        else "$what wymaga interfejsu OBD-II (ELM327). Wybrany jest ${kind.label}."
}
