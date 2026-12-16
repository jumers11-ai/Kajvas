package com.vagsuite.edc

import android.content.Context
import com.vagsuite.edc.usb.UsbConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.kline.AdaptationSession

/**
 * Otwieranie i zamykanie sesji adaptacji — odpowiednik [LiveSession] dla kanałów adaptacyjnych.
 *
 * Sesja jest trzymana otwarta (wartość testowa żyje tylko w jej trakcie), więc kolejność startu jest ta sama co
 * przy odczycie na żywo: najpierw uprawnienie USB, potem usługa pierwszoplanowa, a dopiero na końcu wątek sesji
 * dotyka kabla.
 */
object AdaptationRunner {

    /**
     * Wartość, jaka była w kanale w chwili zlecenia zapisu — potrzebna do dziennika zmian („z czego na co").
     * Zapisy idą po kolei i wyłącznie z ręki użytkownika, więc jedno pole wystarczy.
     */
    @Volatile private var pendingFrom: Int = AdaptBus.NONE

    /**
     * Startuje sesję. Nie robi nic, gdy sesja już trwa.
     *
     * @return komunikat, gdy startu nie da się zlecić, albo null gdy poszedł.
     */
    fun start(state: AppState, context: Context): String? {
        state.rawKLineProblem("Adaptacje")?.let { return it }
        if (state.adaptSession != null) return "Sesja adaptacji już trwa."
        // Jeden kabel, jedna sesja: odczyt na żywo trzyma go dla siebie.
        if (state.liveReader != null) return "Trwa odczyt na żywo — najpierw go zatrzymaj."

        AdaptBus.reset()
        AdaptBus.postStatus("Łączenie…")
        AdaptBus.postRunning(true)

        val address = state.moduleAddress
        val label = moduleLabelPl(address)
        val session = AdaptationSession({ UsbConnector.open(context) }, address, state.ecuFamily)
        session.TraceSink = { text -> state.adaptLines.add("Zrzut K-line:\n$text") }

        val listener = object : AdaptationSession.Listener {
            // Wszystko poniżej biegnie na wątku sesji: wolno tu dotykać tylko pól AdaptBus i kolejek AppState.
            override fun Connected(text: String) {
                AdaptBus.postProtocol(session.Protocol)
                AdaptBus.postIdent(text)
                AdaptBus.postStatus("Połączono ze sterownikiem $label")
            }

            override fun Read(channel: Int, value: Int) {
                AdaptBus.postStored(channel, value)
                state.adaptLines.add("Kanał $channel: wartość $value")
            }

            override fun Tested(channel: Int, value: Int) {
                AdaptBus.postTested(channel, value)
                state.adaptLines.add("Kanał $channel: testowana wartość $value (niezapisana)")
            }

            override fun Saved(channel: Int, value: Int, readBack: Int?) {
                AdaptBus.postStored(channel, readBack ?: value)
                state.adaptChanges.add(
                    AppState.AdaptChange(System.currentTimeMillis(), address, channel, pendingFrom, value, readBack),
                )
                pendingFrom = AdaptBus.NONE
                state.adaptLines.add(
                    "Kanał $channel: zapisano $value" +
                        if (readBack == null) " (bez odczytu kontrolnego)"
                        else if (readBack == value) ", odczyt kontrolny potwierdza"
                        else ", ale odczyt kontrolny pokazuje $readBack",
                )
            }

            override fun SaveUnknown(channel: Int, value: Int, why: String) {
                // Zapis poszedł, odpowiedź nie wróciła. Mógł się wykonać albo nie — i tylko tak wolno to podać.
                AdaptBus.postUnknownSave(
                    "Kanał $channel: wysłano zapis wartości $value, ale sesja przerwała się przed potwierdzeniem. " +
                        "Nie wiadomo, czy wartość została zapisana — połącz się ponownie i odczytaj ten kanał.",
                )
                state.adaptChanges.add(
                    AppState.AdaptChange(System.currentTimeMillis(), address, channel, pendingFrom, value, null),
                )
                pendingFrom = AdaptBus.NONE
                state.adaptLines.add("Kanał $channel: nieznany wynik zapisu — $why")
            }

            override fun Refused(channel: Int, operation: String) {
                val what = when (operation) {
                    "read" -> "odczytu"
                    "test" -> "testu"
                    "save" -> "zapisu"
                    else -> operation
                }
                pendingFrom = AdaptBus.NONE
                state.adaptLines.add(
                    "Kanał $channel: sterownik odmówił $what" +
                        if (operation == "read") " — takiego kanału nie ma." else ".",
                )
            }

            override fun LoggedIn(accepted: Boolean, text: String) {
                AdaptBus.postLoggedIn(accepted)
                state.adaptLines.add(
                    if (accepted) "Logowanie przyjęte." else "Logowanie odrzucone — sterownik nie uznał kodu.",
                )
            }

            override fun Closed(why: String?) {
                AdaptBus.postRunning(false)
                AdaptBus.postStatus(why ?: "Rozłączono")
                if (why != null) state.adaptLines.add("Sesja adaptacji zakończona: $why")
            }

            override fun Log(line: String) {
                state.adaptLines.add(line)
            }
        }

        state.adaptSession = session
        state.runJob("Otwieranie kabla…") {
            val problem = withContext(Dispatchers.IO) {
                val denied = UsbConnector.ensurePermission(context)
                denied ?: KeepAliveService.startAndAwait(context, "Adaptacje — sterownik $label")
            }
            if (problem != null) {
                AdaptBus.postRunning(false)
                AdaptBus.postStatus(problem)
                state.logLine(problem, error = true)
                state.adaptSession = null
                KeepAliveService.stop(context)
            } else {
                session.Start(listener)
            }
        }
        return null
    }

    fun stop(state: AppState) = state.stopAdaptation()

    fun read(state: AppState, channel: Int) {
        state.adaptSession?.Read(channel)
    }

    fun test(state: AppState, channel: Int, value: Int) {
        state.adaptSession?.Test(channel, value)
    }

    /** @param from wartość, jaka jest teraz w sterowniku — trafia do dziennika zmian. */
    fun save(state: AppState, channel: Int, value: Int, from: Int, workshopCode: Int) {
        pendingFrom = from
        state.adaptSession?.Save(channel, value, workshopCode)
    }

    fun login(state: AppState, code: Int, workshopCode: Int) {
        state.adaptSession?.Login(code, workshopCode)
    }
}
