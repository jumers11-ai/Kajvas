package com.vagsuite.edc

import android.content.Context
import com.vagsuite.edc.usb.UsbConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vagsuite.kline.FastGroup
import vagsuite.kline.LiveReader
import vagsuite.kline.LiveReaderListener
import vagsuite.kline.MeasuredValue
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Uruchamianie i zatrzymywanie odczytu z wybranego sterownika.
 *
 * Mieszka poza ekranem „Na żywo", bo odczyt startuje się z dwóch miejsc: z tamtego ekranu i wprost z edytora
 * mapy („Śledź teraz"). Logika jest jedna, żeby oba wejścia dawały dokładnie ten sam przebieg: te same
 * uprawnienia, ta sama usługa pierwszoplanowa, ten sam zestaw nasłuchów.
 */
object LiveSession {

    /**
     * Startuje odczyt podanych bloków pomiarowych. Nie robi nic, gdy odczyt już trwa.
     *
     * Kolejność jest istotna: najpierw uprawnienie USB (na Androidzie 14+ jego zażądanie jest warunkiem
     * uruchomienia usługi pierwszoplanowej typu „connectedDevice"), potem usługa, i dopiero wtedy wątek czytnika
     * dotyka kabla.
     *
     * @return true, jeśli start został zlecony; false, gdy lista bloków jest pusta albo odczyt już trwa.
     */
    fun start(state: AppState, context: Context, groups: List<Int>, keepAliveText: String): Boolean {
        if (state.liveReader != null) return false
        if (groups.isEmpty()) return false
        // Na kablu jest jedna sesja, a w sesji adaptacji może właśnie iść zapis do sterownika. Odmowa z
        // komunikatem, nigdy ciche przerwanie tamtej sesji.
        // Interpreter OBD-II nie poprowadzi bloków pomiarowych VAG-a — i nie da się tego obejść programowo.
        state.rawKLineProblem("Odczyt bloków pomiarowych")?.let { problem ->
            state.logLine(problem, error = true)
            return false
        }
        if (state.adaptSession != null) {
            state.logLine(
                "Trwa sesja adaptacji — najpierw ją zamknij, zanim zaczniesz odczyt na żywo.",
                error = true,
            )
            return false
        }

        LiveBus.reset()
        LiveBus.postStatus("Łączenie…")
        LiveBus.postRunning(true)

        val address = state.moduleAddress
        val engine = state.isEngineModule
        val label = moduleLabelPl(address)

        val r = LiveReader({ UsbConnector.open(context) }, groups, address, state.ecuFamily)
        // Grupa 96 w sterowniku z łatką to surowy blok RAM-u: rozkodowuje się wyłącznie tą samą listą zmiennych,
        // z której zbudowano łatkę (fastdiag_vars.txt, dołączony do aplikacji) — czyli tylko dla silnika.
        // Tryb podstawowy to blok 28, a grupa szybka to własny blok załatanego sterownika — nie da się ich
        // złożyć w jeden odczyt, więc tryb podstawowy wyłącza grupę szybką.
        r.BasicSetting = state.basicSetting
        if (state.useFastGroup && engine && !state.basicSetting) {
            try {
                r.Fast = FastGroup.Load()
            } catch (e: Exception) {
                state.liveLines.add("Nie udało się wczytać listy zmiennych grupy szybkiej: ${e.message}")
            }
        }
        // Plik etykiet to plik silnikowy (rodzina 038 906 019). W innym sterowniku ta sama grupa niesie zupełnie
        // inne wielkości, więc nazwy kanałów zostają puste — wartości i jednostki i tak są prawidłowe, bo ich
        // skalowanie przychodzi z bajtu formuły, który jest częścią protokołu, a nie pliku etykiet.
        // W trybie podstawowym nazwy też nie są pokazywane: dołączony plik etykiet opisuje zwykłe bloki
        // pomiarowe, a ta sama grupa czytana blokiem 28 może nieść inne wielkości. Podpisanie ich nazwami z
        // pomiaru byłoby zgadywaniem — wartości i jednostki i tak przychodzą ze sterownika.
        r.Labels = if (engine && !state.basicSetting) LiveReader.LoadLabels() else null
        r.TraceSink = { text -> state.liveLines.add("Zrzut K-line:\n$text") }
        r.RecordingOpener = { _ ->
            val buf = ByteArrayOutputStream()
            state.liveRecording = buf
            buf as OutputStream
        }
        r.Listener = object : LiveReaderListener {
            // Wszystkie te metody wołane są z wątku czytnika, więc wolno im dotykać wyłącznie zwykłych pól
            // LiveBus i kolejek AppState — nigdy stanu Compose.
            override fun Connected(text: String) {
                LiveBus.postStatus(
                    "Połączono ze sterownikiem $label" + if (state.basicSetting) " — TRYB PODSTAWOWY" else "",
                )
                LiveBus.postEcuIdent(text)
                state.liveLines.add("$label: $text")
            }

            override fun GroupRead(group: Int, time: Double, values: List<MeasuredValue>?, error: String?, rate: Double) {
                LiveBus.postRate(rate)
                if (error != null) {
                    state.liveLines.add("grupa $group: $error")
                    return
                }
                if (values != null) LiveBus.push(time, values)
            }

            override fun RecordingStarted(path: String) {
                LiveBus.postRecording(path)
                state.liveLines.add("Nagrywanie do $path")
            }

            override fun RecordingStopped(path: String, rows: Int) {
                LiveBus.postRecording(null, rows)
                state.liveLines.add("Nagrywanie zakończone: $rows wierszy")
            }

            override fun LinkLost(text: String) {
                LiveBus.postStatus("Utracono połączenie — ponawiam")
                state.liveLines.add(text)
            }

            override fun Ended(error: String?) {
                LiveBus.postRunning(false)
                LiveBus.postStatus(error ?: "Zatrzymano")
                if (error != null) state.liveLines.add(error)
            }
        }
        state.liveReader = r
        state.runJob("Otwieranie kabla…") {
            val problem = withContext(Dispatchers.IO) {
                val denied = UsbConnector.ensurePermission(context)
                denied ?: KeepAliveService.startAndAwait(context, keepAliveText)
            }
            if (problem != null) {
                LiveBus.postRunning(false)
                LiveBus.postStatus(problem)
                state.logLine(problem, error = true)
                state.liveReader = null
                KeepAliveService.stop(context)
            } else {
                r.Start()
            }
        }
        return true
    }

    /** Zatrzymuje odczyt i zwalnia usługę pierwszoplanową; bezpieczne, gdy czytnik już sam się zakończył. */
    fun stop(state: AppState) {
        state.stopLiveReader()
    }
}
