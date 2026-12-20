package com.vagsuite.edc.net

import android.content.Context
import com.vagsuite.edc.usb.UsbConnector
import vagsuite.io.InterfaceKind
import vagsuite.io.SerialTransport
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Jedno miejsce, w którym otwiera się połączenie z interfejsem — niezależnie od tego, czym on jest.
 *
 * Dzięki temu warstwy wyżej (sesja OBD-II, sesje K-line) nie wiedzą nic o kablach, gniazdach i Bluetoothie, a
 * dołożenie kolejnego rodzaju interfejsu jest zmianą wyłącznie tutaj.
 */
object InterfaceConnector {

    /** Domyślny adres adapterów Wi-Fi — praktycznie wszystkie stawiają sieć i słuchają właśnie tu. */
    const val DefaultWifiHost = "192.168.0.10"
    const val DefaultWifiPort = 35000

    /**
     * Otwiera połączenie z interfejsem [kind].
     *
     * @param address adres urządzenia Bluetooth (dla Bluetootha i LE) albo „host:port" (dla Wi-Fi).
     * @throws java.io.IOException z komunikatem nadającym się do pokazania użytkownikowi.
     */
    fun open(context: Context, kind: InterfaceKind, address: String = "", note: ((String) -> Unit)? = null): SerialTransport =
        if (vagsuite.kline.Simulation.enabled) {
            if (kind.interpreter) vagsuite.kline.Simulation.openElm() else vagsuite.kline.Simulation.openKLine()
        } else when (kind.transport) {
            InterfaceKind.Transport.Usb -> UsbConnector.open(context, note = note)
            InterfaceKind.Transport.BluetoothSpp -> {
                require(address) { "Nie wybrano adaptera Bluetooth." }
                BluetoothConnector.openSpp(context, address)
            }
            InterfaceKind.Transport.BluetoothLe -> {
                require(address) { "Nie wybrano adaptera Bluetooth LE." }
                BleTransport(context, address, "BLE " + address)
            }
            InterfaceKind.Transport.Wifi -> openWifi(address)
        }

    private inline fun require(address: String, message: () -> String) {
        if (address.isBlank()) throw java.io.IOException(message())
    }

    /**
     * Otwiera gniazdo TCP do adaptera Wi-Fi.
     *
     * Telefon musi być w sieci adaptera. Gdy jest jednocześnie w zasięgu sieci domowej z internetem, Android
     * potrafi przełączyć ruch na nią i połączenie nie dojdzie — dlatego komunikat o niepowodzeniu mówi wprost,
     * co sprawdzić, zamiast podawać samo „connection refused".
     */
    private fun openWifi(address: String): SerialTransport {
        val host = address.substringBefore(':', DefaultWifiHost).ifBlank { DefaultWifiHost }
        val port = address.substringAfter(':', "").toIntOrNull() ?: DefaultWifiPort
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(host, port), 8000)
            socket.tcpNoDelay = true
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) { }
            throw java.io.IOException(
                "Nie udało się połączyć z $host:$port. Sprawdź, czy telefon jest połączony z siecią Wi-Fi " +
                    "adaptera (a nie z domową) i czy adapter jest wpięty w gniazdo przy włączonym zapłonie.",
            )
        }
        return StreamTransport("Wi-Fi $host:$port", socket.getInputStream(), socket.getOutputStream(), socket)
    }
}
