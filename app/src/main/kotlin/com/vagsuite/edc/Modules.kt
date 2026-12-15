package com.vagsuite.edc

import vagsuite.kline.EcuModules

/**
 * Polskie nazwy sterowników. Rdzeń trzyma nazwy angielskie (tak samo jak reszta jego komunikatów i testów),
 * a tłumaczenie jest tutaj — w jednym miejscu, tak jak przy grupach map.
 *
 * Numer sterownika jest zapisem szesnastkowym, dlatego klucze to wartości bajtu adresu, a nie liczby dziesiętne.
 */
private val PolishNames: Map<Int, String> = mapOf(
    0x01 to "Silnik",
    0x02 to "Skrzynia automatyczna",
    0x03 to "ABS",
    0x08 to "Klimatyzacja automatyczna",
    0x09 to "Elektryka centralna",
    0x15 to "Poduszki powietrzne",
    0x16 to "Elektronika kierownicy",
    0x17 to "Zestaw wskaźników",
    0x18 to "Ogrzewanie postojowe",
    0x19 to "Brama CAN",
    0x22 to "Napęd na cztery koła",
    0x25 to "Immobilizer",
    0x35 to "Centralny zamek",
    0x36 to "Pamięć fotela kierowcy",
    0x37 to "Nawigacja",
    0x45 to "Czujnik ruchu we wnętrzu",
    0x46 to "Moduł komfortu",
    0x47 to "System audio",
    0x55 to "Zasięg świateł",
    0x56 to "Radio",
    0x65 to "Ciśnienie w oponach",
    0x69 to "Hak holowniczy",
    0x76 to "Czujniki parkowania",
    0x77 to "Telefon",
)

/** Sama nazwa sterownika po polsku, albo pusty napis dla adresu spoza katalogu. */
fun modulePl(address: Int): String = PolishNames[address and 0xFF] ?: ""

/** „01 — silnik", a dla adresu spoza katalogu samo „2A". */
fun moduleLabelPl(address: Int): String {
    val code = EcuModules.of(address).code
    val name = modulePl(address)
    return if (name.isEmpty()) code else "$code — ${name.lowercase(java.util.Locale("pl"))}"
}
