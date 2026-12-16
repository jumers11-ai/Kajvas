package com.vagsuite.edc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stan sesji adaptacji w jednym miejscu, żeby przeżył obrót ekranu i przejście na inny ekran — sesja na kablu
 * trwa dalej, więc jej stan nie może mieszkać w `remember` ekranu.
 *
 * Wątek sesji pisze wyłącznie do pól `raw*` (zwykłe pola i atomiki), a [pump] przepisuje je do stanu Compose na
 * wątku głównym — dokładnie jak w [LiveBus] i z tego samego powodu: stanu Compose nie wolno zapisywać spoza
 * wątku głównego, a `generation++` z obcego wątku gubiłby zmiany.
 */
object AdaptBus {

    /** Brak wartości — kanały mają wartości 0..65535, więc −1 nie jest żadną z nich. */
    const val NONE = -1

    // ------------------------------------------------------------------ co pisze wątek sesji
    @Volatile private var rawRunning = false
    @Volatile private var rawStatus = ""
    @Volatile private var rawIdent = ""
    @Volatile private var rawLoggedIn = false
    @Volatile private var rawUnknownSave: String? = null
    @Volatile private var rawProtocol = ""
    private val rawChannel = AtomicInteger(NONE)
    private val rawStored = AtomicInteger(NONE)
    private val rawTested = AtomicInteger(NONE)
    private val rawGeneration = AtomicInteger(0)

    fun postRunning(v: Boolean) { rawRunning = v; rawGeneration.incrementAndGet() }
    fun postStatus(v: String) { rawStatus = v; rawGeneration.incrementAndGet() }
    fun postIdent(v: String) { rawIdent = v; rawGeneration.incrementAndGet() }
    fun postLoggedIn(v: Boolean) { rawLoggedIn = v; rawGeneration.incrementAndGet() }

    /** „KW1281" albo „KWP2000" — decyduje o tym, czym jest odblokowanie zapisu i jak się nazywa. */
    fun postProtocol(v: String) { rawProtocol = v; rawGeneration.incrementAndGet() }

    /** Wartość odczytana ze sterownika: kasuje wartość testową, bo to ona jest teraz prawdą o kanale. */
    fun postStored(channel: Int, value: Int) {
        rawChannel.set(channel)
        rawStored.set(value)
        rawTested.set(NONE)
        rawGeneration.incrementAndGet()
    }

    /** Wartość wysłana do testu: w sterowniku działa, ale nie jest zapisana. */
    fun postTested(channel: Int, value: Int) {
        rawChannel.set(channel)
        rawTested.set(value)
        rawGeneration.incrementAndGet()
    }

    /** Zapis, którego wynik nie jest znany — sesja padła między wysłaniem a odpowiedzią. */
    fun postUnknownSave(text: String?) { rawUnknownSave = text; rawGeneration.incrementAndGet() }

    fun reset() {
        rawRunning = false
        rawStatus = ""
        rawIdent = ""
        rawLoggedIn = false
        rawUnknownSave = null
        rawProtocol = ""
        rawChannel.set(NONE)
        rawStored.set(NONE)
        rawTested.set(NONE)
        rawGeneration.incrementAndGet()
        pump()
    }

    // ------------------------------------------------------------------ co czyta interfejs
    var generation: Int by mutableStateOf(0)
        private set
    var running: Boolean by mutableStateOf(false)
        private set
    var status: String by mutableStateOf("")
        private set
    var ident: String by mutableStateOf("")
        private set
    var loggedIn: Boolean by mutableStateOf(false)
        private set

    /** Kanał, którego dotyczą [stored] i [tested]. */
    var channel: Int by mutableStateOf(NONE)
        private set

    /** Wartość zapisana w sterowniku. */
    var stored: Int by mutableStateOf(NONE)
        private set

    /** Wartość testowana, [NONE] gdy żadnej nie ma. Żyje tylko do końca sesji. */
    var tested: Int by mutableStateOf(NONE)
        private set

    /** Komunikat o zapisie, którego skutek nie jest znany; wymaga ponownego odczytu kanału. */
    var unknownSave: String? by mutableStateOf(null)
        private set

    /** Protokół sesji: „KW1281" albo „KWP2000". */
    var protocol: String by mutableStateOf("")
        private set

    /** Czy sterownik rozmawia protokołem nowszej generacji (EDC16 i pokrewne). */
    val isKwp: Boolean get() = protocol == "KWP2000"

    /** Surowy stan dla pompy: czy wątek sesji jeszcze żyje. */
    val isRunningRaw: Boolean get() = rawRunning

    /** Przepisuje stan z wątku sesji do stanu Compose. Tylko wątek główny. */
    fun pump() {
        val g = rawGeneration.get()
        if (g == generation &&
            running == rawRunning &&
            status == rawStatus &&
            loggedIn == rawLoggedIn
        ) return
        generation = g
        running = rawRunning
        status = rawStatus
        ident = rawIdent
        loggedIn = rawLoggedIn
        unknownSave = rawUnknownSave
        protocol = rawProtocol
        channel = rawChannel.get()
        stored = rawStored.get()
        tested = rawTested.get()
    }
}
