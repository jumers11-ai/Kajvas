package vagsuite.io

/**
 * Opakowanie [SerialTransport], którego [close] nic nie robi.
 *
 * Po to, żeby dwie czynności mogły po kolei skorzystać z JEDNEGO otwarcia kabla: sonda rozpoznająca sterownik
 * zamyka swoją sesję (a wraz z nią port), a zaraz po niej ma ruszyć właściwa praca na wsadzie. Dwukrotne
 * otwieranie urządzenia USB jedno po drugim potrafi się nie udać, bo poprzednie zgłoszenie bywa jeszcze
 * zajęte — a tu chodzi o ścieżkę, w której drugi start oznaczałby przerwanie w najgorszym momencie.
 *
 * Właściciel prawdziwego portu zamyka go sam, kiedy skończy.
 */
class NonClosingTransport(private val inner: SerialTransport) : SerialTransport {
    override val portName: String get() = inner.portName
    override var readTimeout: Int
        get() = inner.readTimeout
        set(v) { inner.readTimeout = v }
    override var writeTimeout: Int
        get() = inner.writeTimeout
        set(v) { inner.writeTimeout = v }
    override var baudRate: Int
        get() = inner.baudRate
        set(v) { inner.baudRate = v }

    override fun readByte(): Int = inner.readByte()
    override fun readBytes(buffer: ByteArray, count: Int) = inner.readBytes(buffer, count)
    override fun write(bytes: ByteArray, offset: Int, length: Int) = inner.write(bytes, offset, length)
    override fun setBreak(on: Boolean) = inner.setBreak(on)
    override fun clearReceiveBuffer() = inner.clearReceiveBuffer()
    override fun setParity(parity: Parity) = inner.setParity(parity)
    override fun setDtr(on: Boolean) = inner.setDtr(on)
    override fun setRts(on: Boolean) = inner.setRts(on)

    /** Celowo pusta: port należy do kogoś innego. */
    override fun close() { }
}
