package vagsuite.io

import java.io.Closeable
import java.io.IOException

/** Thrown by [SerialTransport.readByte]/[SerialTransport.readBytes] when no byte arrives within the read timeout. */
class SerialTimeoutException(message: String = "Serial read timeout") : IOException(message)

enum class Parity { None, Odd, Even }

/**
 * Minimal serial-port abstraction (replaces System.IO.Ports.SerialPort / the kw1281 IInterface).
 * Android implements it on top of usb-serial-for-android (FTDI/CH340/CP210x KKL cables);
 * tests implement it with a simulated ECU.
 *
 * All methods are blocking and must only be called from one thread at a time.
 * The line settings are always 8 data bits, 1 stop bit; only baud rate and parity change.
 */
interface SerialTransport : Closeable {
    /** Human readable name of the port (shown in logs). */
    val portName: String

    /** Read timeout in milliseconds used by [readByte]/[readBytes]. */
    var readTimeout: Int

    /** Write timeout in milliseconds. */
    var writeTimeout: Int

    /** Reads one byte (0..255). Throws [SerialTimeoutException] after [readTimeout] ms without data. */
    fun readByte(): Int

    /** Reads exactly [count] bytes into [buffer] starting at index 0 (each wait bounded by [readTimeout]). */
    fun readBytes(buffer: ByteArray, count: Int) {
        for (i in 0 until count) buffer[i] = readByte().toByte()
    }

    /** Writes [length] bytes of [bytes] starting at [offset] as one operation. No echo handling. */
    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)

    fun writeByte(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    /** Holds the TX line low (true) / releases it (false) -- used for the 5-baud wake-up. */
    fun setBreak(on: Boolean)

    /** Drops everything received but not yet read. */
    fun clearReceiveBuffer()

    /** Current baud rate; assigning applies it to the port. */
    var baudRate: Int

    fun setParity(parity: Parity)
    fun setDtr(on: Boolean)
    fun setRts(on: Boolean)
}
