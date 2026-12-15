package com.vagsuite.edc.net

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import vagsuite.io.SerialTransport
import java.util.UUID

/** Sparowany adapter Bluetooth, tak jak go widzi system. */
class BtDevice(val name: String, val address: String, val le: Boolean)

/**
 * Łączenie z adapterami Bluetooth — klasycznym (RFCOMM, „port szeregowy") i LE.
 *
 * Aplikacja celowo pracuje na urządzeniach SPAROWANYCH w ustawieniach systemu, zamiast wyszukiwać je sama.
 * Parowanie adaptera OBD wymaga PIN-u (zwykle 1234 albo 0000) i system robi to lepiej, a przy okazji odpada
 * uprawnienie do skanowania otoczenia, którego ta aplikacja nie potrzebuje do niczego innego.
 */
object BluetoothConnector {

    /** Standardowy identyfikator usługi „port szeregowy" — pod nim zgłaszają się wszystkie adaptery SPP. */
    val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** Uprawnienie wymagane od Androida 12 wzwyż; wcześniej wystarczały te z manifestu. */
    fun permission(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null

    fun hasPermission(context: Context): Boolean {
        val p = permission() ?: return true
        return ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    }

    private fun adapter(context: Context): BluetoothAdapter? {
        val m = context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        return m?.adapter
    }

    /** Czy w telefonie w ogóle jest Bluetooth i czy jest włączony — albo powód, dla którego nie zadziała. */
    fun problem(context: Context): String? {
        val a = adapter(context) ?: return "To urządzenie nie ma Bluetootha."
        if (!hasPermission(context)) return "Brak uprawnienia Bluetooth. Przyznaj je i spróbuj ponownie."
        return if (!a.isEnabled) "Bluetooth jest wyłączony — włącz go w ustawieniach telefonu." else null
    }

    /**
     * Sparowane urządzenia. Nie filtruje po nazwie: adaptery nazywają się „OBDII", „OBD2", „Vgate", „viecar",
     * „V-LINK" i jeszcze na kilkanaście sposobów, więc odsiewanie po nazwie ukrywałoby sprzęt, który działa.
     */
    @SuppressLint("MissingPermission")
    fun paired(context: Context): List<BtDevice> {
        if (!hasPermission(context)) return emptyList()
        val a = adapter(context) ?: return emptyList()
        return try {
            a.bondedDevices.orEmpty().map {
                BtDevice(
                    it.name ?: it.address,
                    it.address,
                    it.type == BluetoothDevice.DEVICE_TYPE_LE,
                )
            }.sortedBy { it.name.lowercase() }
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    /**
     * Otwiera połączenie RFCOMM z adapterem klasycznym.
     *
     * Najpierw sposób standardowy, a gdy zawiedzie — awaryjny przez ukrytą metodę `createRfcommSocket`. To nie
     * jest fanaberia: spora część tanich klonów nie zgłasza poprawnie usługi SPP i łączy się wyłącznie tak.
     * Kolejność jest ważna, bo sposób standardowy działa na sprzęcie poprawnym i nie wymaga obejścia.
     */
    @SuppressLint("MissingPermission")
    fun openSpp(context: Context, address: String, timeoutMs: Int = 12_000): SerialTransport {
        problem(context)?.let { throw java.io.IOException(it) }
        val a = adapter(context) ?: throw java.io.IOException("Brak Bluetootha.")
        val device = try {
            a.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw java.io.IOException("Nieprawidłowy adres urządzenia: $address")
        }
        // Wyszukiwanie w tle rozbija nawiązywanie połączenia — system sam to zaleca.
        try { a.cancelDiscovery() } catch (_: SecurityException) { }

        val name = (device.name ?: address)
        var socket: BluetoothSocket? = null
        try {
            socket = device.createRfcommSocketToServiceRecord(SPP)
            socket.connect()
        } catch (first: Exception) {
            try { socket?.close() } catch (_: Exception) { }
            socket = try {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                (m.invoke(device, 1) as BluetoothSocket).also { it.connect() }
            } catch (second: Exception) {
                throw java.io.IOException(
                    "Nie udało się połączyć z $name: ${first.message ?: first.javaClass.simpleName}. " +
                        "Sprawdź, czy adapter jest wpięty w gniazdo i sparowany, a zapłon włączony.",
                )
            }
        }
        val s = socket ?: throw java.io.IOException("Nie udało się otworzyć połączenia z $name.")
        return StreamTransport("BT $name", s.inputStream, s.outputStream, s)
    }
}
