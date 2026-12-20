package com.vagsuite.edc.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialProber
import vagsuite.io.SerialTransport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Finds a USB serial adapter, asks for permission when needed and opens it as a [SerialTransport]. */
object UsbConnector {
    private const val ACTION_PERMISSION = "com.vagsuite.edc.USB_PERMISSION"

    /** Names of the attached USB serial adapters (for the UI). */
    fun describeDevices(context: Context): List<String> {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return UsbSerialProber.getDefaultProber().findAllDrivers(manager).map {
            val d = it.device
            "${d.productName ?: "USB serial"} (VID %04X PID %04X)".format(d.vendorId, d.productId)
        }
    }

    /**
     * Asks for permission for the first (or [deviceIndex]-th) attached adapter without opening it.
     * Returns null when permission is in place, else the reason.
     *
     * Besides the permission itself, this also satisfies Android 14+'s prerequisite for running a
     * `connectedDevice` foreground service (the app must have called `UsbManager.requestPermission`), so a caller
     * that starts the keep-alive service before it opens the port must call this first.
     *
     * Blocking while the system dialog is up: call it from a worker thread.
     */
    fun ensurePermission(context: Context, permissionTimeoutMs: Long = 30_000, deviceIndex: Int = 0): String? {
        if (vagsuite.kline.Simulation.enabled) return null
        val app = context.applicationContext
        val manager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (drivers.isEmpty()) return "Nie znaleziono przejściówki USB-serial. Podłącz kabel KKL przez przejściówkę OTG."
        val device = (drivers.getOrNull(deviceIndex) ?: drivers[0]).device
        if (requestPermission(app, manager, device, permissionTimeoutMs) || manager.hasPermission(device)) return null
        return "Nie przyznano uprawnienia USB dla kabla."
    }

    /**
     * Opens the first attached USB serial adapter. Blocks (up to [permissionTimeoutMs]) while the system permission
     * dialog is shown the first time, so call it from a worker thread.
     *
     * @throws java.io.IOException when no adapter is attached or the permission was refused.
     */
    fun open(
        context: Context,
        permissionTimeoutMs: Long = 30_000,
        deviceIndex: Int = 0,
        note: ((String) -> Unit)? = null,
    ): SerialTransport {
        if (vagsuite.kline.Simulation.enabled) return vagsuite.kline.Simulation.openKLine()
        val app = context.applicationContext
        val manager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (drivers.isEmpty()) throw java.io.IOException("Nie znaleziono przejściówki USB-serial. Podłącz kabel KKL przez przejściówkę OTG.")
        val driver = drivers.getOrNull(deviceIndex)
            ?: throw java.io.IOException("Przejściówka nr ${deviceIndex + 1} nie jest już podłączona; znaleziono ${drivers.size}.")
        val device = driver.device
        // requestPermission is called even when permission was already granted ("always allow for this device"):
        // Android counts a call to it as the prerequisite that lets this app run a connectedDevice foreground
        // service, and without that prerequisite startForeground throws and takes the process down mid-write.
        // With permission in place it returns at once.
        if (!requestPermission(app, manager, device, permissionTimeoutMs) && !manager.hasPermission(device)) {
            throw java.io.IOException("Nie przyznano uprawnienia USB dla kabla.")
        }
        val connection = manager.openDevice(device) ?: throw java.io.IOException("Nie udało się otworzyć urządzenia USB.")
        val port = driver.ports[0]
        val name = (device.productName ?: "USB serial") + " [" + driver.javaClass.simpleName + "]"
        return try {
            UsbSerialTransport(port, connection, name, note)
        } catch (e: Throwable) {
            // The transport opens the port in its constructor. If that throws, the connection would stay claimed
            // for the life of the process and every later attempt would fail at "Could not open the USB device".
            try { connection.close() } catch (_: Exception) { }
            throw e
        }
    }

    private fun requestPermission(context: Context, manager: UsbManager, device: UsbDevice, timeoutMs: Long): Boolean {
        val latch = CountDownLatch(1)
        // Written by the broadcast receiver's thread, read by this one.
        val granted = java.util.concurrent.atomic.AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (ACTION_PERMISSION == intent.action) {
                    granted.set(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    latch.countDown()
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags)
            manager.requestPermission(device, pi)
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            try { context.unregisterReceiver(receiver) } catch (_: Exception) { }
        }
        return granted.get() || manager.hasPermission(device)
    }
}
