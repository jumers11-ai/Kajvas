package com.vagsuite.edc.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * [SerialTransport] na adapterze Bluetooth LE.
 *
 * LE nie ma portu szeregowego: są usługi i charakterystyki, więc „port" trzeba złożyć z dwóch — jednej do
 * pisania i jednej, która powiadamia o przychodzących danych. Producenci tanich adapterów używają kilku
 * zestawów identyfikatorów (moduły HM-10 i pochodne — FFE0/FFE1, Vgate — 18F0/2AF0+2AF1, bywa i Nordic UART),
 * dlatego zamiast listy znanych modeli szukamy charakterystyk po ich WŁAŚCIWOŚCIACH: powiadamianie do odbioru,
 * zapis do nadawania. Dzięki temu działa też sprzęt, którego nikt nie wpisał na żadną listę.
 *
 * Bajty przychodzą w powiadomieniach na wątku Bluetootha i trafiają do kolejki; [readByte] zdejmuje je z niej z
 * limitem czasu — stąd ten sam interfejs co przy kablu, mimo zupełnie innej natury połączenia.
 */
class BleTransport(
    context: Context,
    address: String,
    override val portName: String,
    connectTimeoutMs: Long = 15_000,
) : SerialTransport {

    override var readTimeout: Int = 2000
    override var writeTimeout: Int = 2000
    override var baudRate: Int = 0

    private val queue = LinkedBlockingQueue<Byte>()
    private val ready = CountDownLatch(1)
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var failure: String? = null
    @Volatile private var closed = false

    private companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try { g.requestMtu(185) } catch (_: SecurityException) { }
                try { g.discoverServices() } catch (_: SecurityException) { }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (ready.count > 0) failure = "Adapter rozłączył się podczas nawiązywania połączenia."
                closed = true
                ready.countDown()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            // Rozmiar pakietu to tylko optymalizacja; wykrywanie usług i tak idzie dalej.
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failure = "Nie udało się odczytać usług adaptera (kod $status)."
                ready.countDown()
                return
            }
            var notify: BluetoothGattCharacteristic? = null
            var write: BluetoothGattCharacteristic? = null
            for (service in g.services) {
                for (c in service.characteristics) {
                    val p = c.properties
                    val canNotify = (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                        (p and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                    val canWrite = (p and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                        (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    // Jedna charakterystyka pełniąca obie role (tak działa HM-10) jest najpewniejszym trafieniem.
                    if (canNotify && canWrite) { notify = c; write = c; break }
                    if (canNotify && notify == null) notify = c
                    if (canWrite && write == null) write = c
                }
                if (notify != null && write != null && notify === write) break
            }
            if (notify == null || write == null) {
                failure = "Ten adapter LE nie udostępnia pary charakterystyk do przesyłania danych."
                ready.countDown()
                return
            }
            writeChar = write
            try {
                g.setCharacteristicNotification(notify, true)
                // Bez wpisu do deskryptora powiadomień adapter nic nie przyśle — to najczęstsza przyczyna
                // „połączono, ale cisza".
                val cccd = notify.getDescriptor(CCCD)
                if (cccd != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        g.writeDescriptor(cccd)
                    }
                }
            } catch (e: SecurityException) {
                failure = "Brak uprawnienia Bluetooth podczas włączania powiadomień."
            }
            ready.countDown()
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            c: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            for (b in value) queue.add(b)
        }

        @Suppress("DEPRECATION")
        @Deprecated("Wariant sprzed Androida 13; nowszy przychodzi z wartością w parametrze.")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val value = c.value ?: return
            for (b in value) queue.add(b)
        }
    }

    init {
        BluetoothConnector.problem(context)?.let { throw java.io.IOException(it) }
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
            ?: throw java.io.IOException("Brak Bluetootha.")
        val device = try {
            manager.adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw java.io.IOException("Nieprawidłowy adres urządzenia: $address")
        }
        gatt = try {
            device.connectGatt(context, false, callback)
        } catch (e: SecurityException) {
            throw java.io.IOException("Brak uprawnienia Bluetooth.")
        }
        if (!ready.await(connectTimeoutMs, TimeUnit.MILLISECONDS)) {
            close()
            throw java.io.IOException("$portName nie odpowiedział w ciągu ${connectTimeoutMs / 1000} s.")
        }
        failure?.let { close(); throw java.io.IOException(it) }
    }

    override fun readByte(): Int {
        if (closed && queue.isEmpty()) throw java.io.IOException("$portName: połączenie zamknięte")
        val b = queue.poll(readTimeout.toLong(), TimeUnit.MILLISECONDS)
            ?: throw SerialTimeoutException("$portName: brak danych")
        return b.toInt() and 0xFF
    }

    @SuppressLint("MissingPermission")
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        val g = gatt ?: throw java.io.IOException("$portName: brak połączenia")
        val c = writeChar ?: throw java.io.IOException("$portName: brak charakterystyki do zapisu")
        // Domyślny pakiet LE mieści 20 bajtów danych; polecenia ELM są krótsze, ale dzielenie i tak musi być,
        // bo o większy pakiet tylko prosimy i nie wiadomo, czy adapter się zgodził.
        var i = offset
        val end = offset + length
        while (i < end) {
            val n = minOf(20, end - i)
            val chunk = bytes.copyOfRange(i, i + n)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                } else {
                    @Suppress("DEPRECATION")
                    c.value = chunk
                    @Suppress("DEPRECATION")
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(c)
                }
            } catch (e: SecurityException) {
                throw java.io.IOException("Brak uprawnienia Bluetooth podczas zapisu.")
            }
            i += n
            // Zapisy bez potwierdzenia wysłane jeden za drugim potrafią się pogubić na tanich modułach.
            if (i < end) try { Thread.sleep(8) } catch (_: InterruptedException) { }
        }
    }

    override fun clearReceiveBuffer() { queue.clear() }
    override fun setBreak(on: Boolean) { }
    override fun setParity(parity: Parity) { }
    override fun setDtr(on: Boolean) { }
    override fun setRts(on: Boolean) { }

    @SuppressLint("MissingPermission")
    override fun close() {
        closed = true
        val g = gatt
        gatt = null
        try { g?.disconnect() } catch (_: Exception) { }
        try { g?.close() } catch (_: Exception) { }
    }
}
