package com.vagsuite.edc.usb

import android.hardware.usb.UsbDeviceConnection
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport

/**
 * [SerialTransport] on top of usb-serial-for-android: a KKL cable (FTDI, CH340, CP210x, PL2303) plugged into the
 * phone through USB-OTG. 8 data bits, 1 stop bit; baud and parity are changeable.
 *
 * All calls are blocking and must run on a worker thread (never the main thread).
 */
class UsbSerialTransport(
    private val port: UsbSerialPort,
    private val connection: UsbDeviceConnection,
    override val portName: String,
    note: ((String) -> Unit)? = null,
) : SerialTransport {

    /**
     * Where this transport reports a condition it recovers from but that explains later trouble (an unsupported
     * buffer purge, a failed latency timer, a control line that no longer answers). Set by the screen that opened
     * the cable so the line reaches the log instead of being dropped.
     */
    var onNote: ((String) -> Unit)? = note

    private var purgeUnsupportedLogged = false

    companion object {
        /**
         * Stan licznika opóźnienia ostatnio otwartej przejściówki.
         *
         * Pokazywany w interfejsie, bo to on najbardziej decyduje o tempie odczytu na żywo: przy 16 ms na każdą
         * operację odczytu ta sama grupa idzie kilkakrotnie dłużej niż przy 1 ms. Bez pokazania tego użytkownik
         * widzi tylko „wolno" i nie ma jak dojść dlaczego.
         */
        @Volatile var LatencyState: String = ""
            internal set
    }

    override var readTimeout: Int = 1000
    override var writeTimeout: Int = 1000

    private var baud = 10400
    private var parity = Parity.None

    private val rx = ByteArray(4096)
    private var rxPos = 0
    private var rxLen = 0

    init {
        port.open(connection)
        applyParameters()
        // FTDI keeps received bytes in the chip until the latency timer (default 16 ms) expires, which would add 16 ms to
        // every K-line round trip. Ask for 1 ms (vendor request SET_LATENCY_TIMER = 0x09).
        if (port.getDriver() is FtdiSerialDriver) {
            try {
                val r = connection.controlTransfer(0x40, 0x09, 1, port.getPortNumber() + 1, null, 0, 1000)
                LatencyState = if (r >= 0) "1 ms (FTDI)" else "nieustawiony — przejściówka odpowiedziała błędem"
                if (r < 0) onNote?.invoke(
                    "$portName: przejściówka odrzuciła ustawienie licznika opóźnienia; każdy odczyt będzie " +
                        "kosztował jej domyślne 16 ms, czyli odczyt na żywo będzie kilkakrotnie wolniejszy.",
                )
            } catch (e: Exception) {
                // Nie jest to awaria: po prostu każda wymiana kosztuje domyślne 16 ms zamiast 1 ms.
                LatencyState = "nieustawiony (${e.message})"
                onNote?.invoke(
                    "$portName: nie udało się ustawić licznika opóźnienia FTDI (${e.message}); każdy odczyt " +
                        "będzie kosztował 16 ms zamiast 1 ms, czyli odczyt na żywo będzie kilkakrotnie wolniejszy.",
                )
            }
        } else {
            // CH340, CP210x i PL2303 nie mają licznika opóźnienia w rozumieniu FTDI; dane wysyłają na bieżąco,
            // więc nie ma czego ustawiać — ale nie ma też czym nadrobić, gdyby buforowały.
            LatencyState = "nie dotyczy (" + port.getDriver().javaClass.simpleName + ")"
        }
    }

    private fun applyParameters() {
        val p = when (parity) {
            Parity.None -> UsbSerialPort.PARITY_NONE
            Parity.Odd -> UsbSerialPort.PARITY_ODD
            Parity.Even -> UsbSerialPort.PARITY_EVEN
        }
        port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, p)
    }

    override var baudRate: Int
        get() = baud
        set(value) {
            baud = value
            applyParameters()
        }

    override fun setParity(parity: Parity) {
        this.parity = parity
        applyParameters()
    }

    override fun setDtr(on: Boolean) {
        try { port.setDTR(on) } catch (e: Exception) { onNote?.invoke("$portName: ustawienie DTR nie powiodło się: ${e.message}") }
    }

    override fun setRts(on: Boolean) {
        try { port.setRTS(on) } catch (e: Exception) { onNote?.invoke("$portName: ustawienie RTS nie powiodło się: ${e.message}") }
    }

    override fun setBreak(on: Boolean) {
        port.setBreak(on)
    }

    override fun clearReceiveBuffer() {
        rxPos = 0
        rxLen = 0
        // CH34x and CDC-ACM cables do not implement purgeHwBuffers; that is worth knowing once, because on those
        // cables only the drain below clears anything.
        try {
            port.purgeHwBuffers(false, true)
        } catch (e: UnsupportedOperationException) {
            if (!purgeUnsupportedLogged) {
                purgeUnsupportedLogged = true
                onNote?.invoke("$portName: kabel nie obsługuje sprzętowego czyszczenia bufora; opróżniam programowo.")
            }
        } catch (e: Exception) {
            onNote?.invoke("$portName: czyszczenie bufora nie powiodło się: ${e.message}")
        }
        // Drain what is already queued. Two consecutive empty reads ~8 ms apart, rather than one, because a byte
        // still in flight would otherwise survive the purge and desynchronise the next block.
        val tmp = ByteArray(256)
        var empty = 0
        var guard = 0
        while (guard++ < 24 && empty < 2) {
            val n = try { port.read(tmp, 8) } catch (_: Exception) { 0 }
            if (n <= 0) empty++ else empty = 0
        }
        rxPos = 0
        rxLen = 0
    }

    override fun readByte(): Int {
        if (rxPos < rxLen) return rx[rxPos++].toInt() and 0xFF
        // One read for the whole remaining deadline, never a series of short polls: a bulkTransfer that times out
        // discards what the controller had already staged, so slicing the wait into short reads loses bytes in the
        // middle of a frame at the 124800/250000 baud this driver negotiates (usb-serial-for-android's own FAQ warns
        // that the read timeout should not be below 200-500 ms). The core sets a per-phase readTimeout, so the
        // single read below already waits exactly as long as the protocol allows.
        val deadline = System.nanoTime() + readTimeout.toLong() * 1_000_000L
        while (true) {
            val left = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
            if (left <= 0) throw SerialTimeoutException("Przekroczony czas odczytu ($readTimeout ms) na $portName")
            val n = port.read(rx, left)
            if (n > 0) {
                rxPos = 0
                rxLen = n
                return rx[rxPos++].toInt() and 0xFF
            }
        }
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        val data = if (offset == 0 && length == bytes.size) bytes else bytes.copyOfRange(offset, offset + length)
        // UsbSerialPort.write sends the whole array (it loops over USB packets internally) or throws on timeout.
        // 0 means "wait indefinitely" in both this interface and the library, so it is passed through unchanged.
        port.write(data, if (writeTimeout < 0) 0 else writeTimeout)
    }

    override fun close() {
        try { port.setBreak(false) } catch (_: Exception) { }
        try { port.setDTR(false); port.setRTS(false) } catch (_: Exception) { }
        try { port.close() } catch (_: Exception) { }
        try { connection.close() } catch (_: Exception) { }
    }
}
