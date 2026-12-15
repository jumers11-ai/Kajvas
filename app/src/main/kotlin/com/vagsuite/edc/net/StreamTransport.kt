package com.vagsuite.edc.net

import vagsuite.io.Parity
import vagsuite.io.SerialTimeoutException
import vagsuite.io.SerialTransport
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * [SerialTransport] na zwykłych strumieniach — obsługuje Bluetooth po RFCOMM i Wi-Fi po TCP, bo jedno i drugie
 * daje parę strumieni i niczego więcej nie potrzeba.
 *
 * Ustawienia linii (prędkość, parzystość, DTR, RTS, break) są tutaj bez znaczenia i są pustymi operacjami: po
 * drugiej stronie jest adapter, który sam trzyma fizyczną magistralę. Celowo nie rzucają wyjątkiem — warstwa
 * ELM327 ich nie używa, a gdyby kiedyś użyła, cisza jest właściwą odpowiedzią, nie awarią.
 *
 * Odczyt z gniazda Bluetooth potrafi zablokować się bez końca, dlatego czytamy przez [InputStream.available] z
 * krótkimi drzemkami: lepszy przewidywalny limit czasu niż wątek, którego nie da się odzyskać.
 */
class StreamTransport(
    override val portName: String,
    private val input: InputStream,
    private val output: OutputStream,
    private val owner: Closeable?,
) : SerialTransport {

    override var readTimeout: Int = 2000
    override var writeTimeout: Int = 2000
    override var baudRate: Int = 0

    @Volatile private var closed = false

    override fun readByte(): Int {
        val deadline = System.nanoTime() + readTimeout * 1_000_000L
        while (!closed) {
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw java.io.IOException("$portName: połączenie zamknięte")
                return b and 0xFF
            }
            if (System.nanoTime() >= deadline) throw SerialTimeoutException("$portName: brak danych")
            try { Thread.sleep(2) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); break }
        }
        throw java.io.IOException("$portName: połączenie zamknięte")
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        output.write(bytes, offset, length)
        output.flush()
    }

    override fun clearReceiveBuffer() {
        try {
            while (input.available() > 0) if (input.read() < 0) break
        } catch (_: java.io.IOException) { }
    }

    override fun setBreak(on: Boolean) { }
    override fun setParity(parity: Parity) { }
    override fun setDtr(on: Boolean) { }
    override fun setRts(on: Boolean) { }

    override fun close() {
        closed = true
        try { input.close() } catch (_: Exception) { }
        try { output.close() } catch (_: Exception) { }
        try { owner?.close() } catch (_: Exception) { }
    }
}
