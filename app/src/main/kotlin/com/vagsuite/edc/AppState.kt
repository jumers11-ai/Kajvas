package com.vagsuite.edc

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vagsuite.map.HiddenMapNames
import vagsuite.map.MapDefFile
import vagsuite.map.MapDefinition
import vagsuite.map.TuningCodeBlocks
import vagsuite.model.SymbolHelper
import vagsuite.patch.HiddenMaps
import vagsuite.session.FileSession

/** Where the UI currently is. The app is a single activity with one of these on screen. */
sealed interface Screen {
    data object Files : Screen
    data object MapList : Screen
    data class MapEditor(val symbolName: String, val address: Long) : Screen
    data object Live : Screen
    data object Ecu : Screen
    data object LogViewer : Screen
    data object Faults : Screen
    data object Adaptation : Screen
    data object Obd : Screen
    data object RamProbe : Screen
    data object OutputTest : Screen
    data object Edc16 : Screen
    data object Tools : Screen
    data class Hex(val address: Int) : Screen
}

/** A line in the activity log shown at the bottom of the ECU screen and in the live view. */
class LogLine(val text: String, val error: Boolean = false)

/** How the ECU screen's status line should be coloured (the colours themselves live in the ui package). */
enum class FlashStatus { Normal, Warn, Ok, Fail }

/**
 * A question the ECU screen puts to the user. The flash core asks its confirmations through ordinary blocking
 * callbacks on the K-line thread, so [onAnswer] is what hands the answer back to that parked thread; the screen
 * also raises its own questions this way. A purely informational warning has no [dismissLabel].
 */
class FlashPrompt(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val dismissLabel: String?,
    val destructive: Boolean,
    val onAnswer: (Boolean) -> Unit,
)

/**
 * Everything about a running (or just finished) ECU flash read/write.
 *
 * It lives here, beside the coroutine that runs the job, and NOT in the ECU screen's `remember`, because an
 * activity recreation (a configuration change the manifest cannot fully cover) rebuilds the screen while the
 * worker thread keeps flashing: a screen that kept this state in `remember` would come back showing 0 %, no
 * status, and a Stop button wired to a stop flag the running worker cannot see — during a write that reads as
 * "the app died" and invites the user to unplug a half-written ECU.
 *
 * The queues and atomics are written by the K-line thread; the `mutableStateOf` fields are its mirrors and are
 * only ever written by the screen's pump on the main thread.
 */
class FlashJob {
    /** Flipped by Stop, polled by the core through its `isStopRequested` callbacks. */
    val stopRequested = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Log lines and bare "42%" progress lines from the core, drained on the main thread. */
    val lines = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /** Questions waiting to be shown; one at a time, oldest first. */
    val prompts = java.util.concurrent.ConcurrentLinkedQueue<FlashPrompt>()

    /** The checksum-corrected image `onImageCorrected` handed back, picked up by the pump. */
    val correctedImage = java.util.concurrent.atomic.AtomicReference<ByteArray?>(null)

    /**
     * Set by the log sink (worker thread) as soon as the core reports that it has begun erasing or writing
     * sectors. Past that point a failure leaves the program flash incomplete, which the screen must say
     * plainly instead of reporting a generic failure.
     */
    @Volatile
    var pastPointOfNoReturn: Boolean = false

    /**
     * Set by the worker thread when a prompt it is waiting on has expired. The pump clears the dialog on the main
     * thread: a `prompt = null` from the K-line thread is a snapshot write that can be dropped on an apply
     * conflict, which would leave the dead dialog on screen blocking every later prompt, Stop included.
     */
    val dismissPrompt = java.util.concurrent.atomic.AtomicBoolean(false)

    // ---- main-thread mirrors, read by the composable
    var prompt: FlashPrompt? by mutableStateOf(null)
    var percent: Int by mutableStateOf(0)
    var running: Boolean by mutableStateOf(false)
    var isWrite: Boolean by mutableStateOf(false)
    var status: String by mutableStateOf("Zapłon włączony, silnik zgaszony, kabel w gnieździe OBD.")
    var statusKind: FlashStatus by mutableStateOf(FlashStatus.Normal)
    var startedAtMs: Long by mutableStateOf(0L)
    var elapsedMs: Long by mutableStateOf(0L)

    /** Set when a write failed after the erase began: the flash is incomplete until a write succeeds. */
    var writeIncomplete: Boolean by mutableStateOf(false)

    /** The name suggested for the dump in [AppState.pendingDump], and what the parser read out of it. */
    var dumpName: String by mutableStateOf("")
    var dumpBosch: String by mutableStateOf("")
    var dumpSoftware: String by mutableStateOf("")

    var correctedBytes: ByteArray? by mutableStateOf(null)
    var correctedWritten: Boolean by mutableStateOf(false)

    /** The user's own confirmation that a backup of the original image exists (the read/save gate). */
    var backupAcknowledged: Boolean by mutableStateOf(false)

    /** The ignition off / on cycle after a finished job: 0 none, 1 switch off, 2 waiting, 3 switch back on. */
    var ignitionStep: Int by mutableStateOf(0)
    var ignitionJob: String by mutableStateOf("")

    // ---- the options, here too so a recreated screen still describes the job that is running
    /**
     * Wariant EDC15 do ścieżki wsadu. Domyślnie 3 — „Auto", czyli próbowanie P, V i VM po kolei.
     *
     * Automatycznie, bo typ sterownika da się ustalić bez pytania użytkownika: najpierw odczyt identyfikacji
     * ([vagsuite.kline.EcuIdentify]), a wariant i tak dobiera się sam. Ręczny wybór zostaje w opcjach
     * zaawansowanych dla przypadków, w których trzeba go wymusić.
     */
    var variantIndex: Int by mutableStateOf(3)
    var speedIndex: Int by mutableStateOf(1)
    var deviceIndex: Int by mutableStateOf(0)
    var forceFullWrite: Boolean by mutableStateOf(false)

    /**
     * Rozpoznawanie sterownika przed pracą na wsadzie — domyślnie włączone.
     *
     * Sonda czyta wyłącznie identyfikację i nic do sterownika nie zapisuje, a chroni przed najgłupszym możliwym
     * błędem: wysłaniem kluczy logowania EDC15 do benzynowego ME7, który tych kluczy nie zna.
     */
    var identifyEcu: Boolean by mutableStateOf(true)

    /** Co odpowiedziało przy ostatnim rozpoznaniu — do pokazania na ekranie. */
    var identity: String by mutableStateOf("")

    /**
     * Wymuszenie rodziny sterownika dla ścieżki wsadu: 0 = automatycznie, 1 = EDC15, 2 = ME7.
     *
     * Automat jest domyślny, ale nie zawsze wystarcza: część wsadów ME7 w ogóle nie podaje nazwy rodziny w
     * identyfikacji, więc rozpoznanie wypada wtedy jako niepewne. Wymuszenie jest wyjściem na taką sytuację i
     * jednocześnie odpowiedzią na pytanie „gdzie to w ogóle jest".
     */
    var flashFamilyIndex: Int by mutableStateOf(0)
    var forceRecovery: Boolean by mutableStateOf(false)
    var verify: Boolean by mutableStateOf(true)
    var verboseLog: Boolean by mutableStateOf(false)
}

/**
 * The app's single source of truth. Holds the opened [FileSession], the settings the Windows app kept in the
 * registry (hidden maps, tuning code block, live groups) in SharedPreferences, and the log of the running job.
 */
class AppState(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("vagedc", Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- the opened file
    var session: FileSession? by mutableStateOf(null)
        private set

    /** The Uri the file was opened from, so "Save" can write back to the same document. */
    var sourceUri: Uri? by mutableStateOf(null)
        private set

    /** Bumped on every change of the image so Compose redraws (FileSession.revision mirrored into state). */
    var revision: Int by mutableStateOf(0)
        private set

    var busy: String? by mutableStateOf(null)
        private set

    var toast: String? by mutableStateOf(null)

    var screen: Screen by mutableStateOf(Screen.Files)
        private set

    private val backStack = ArrayDeque<Screen>()

    fun go(target: Screen) {
        backStack.addLast(screen)
        screen = target
    }

    fun back(): Boolean {
        val prev = backStack.removeLastOrNull() ?: return false
        screen = prev
        return true
    }

    fun goRoot(target: Screen) {
        backStack.clear()
        screen = target
    }

    // ---------------------------------------------------------------- settings
    /** Names of the maps hidden from the list (C#: HiddenMaps + the registry). */
    val hiddenMaps = mutableStateListOf<String>().apply {
        addAll(HiddenMaps.load(prefs.getStringSet("hiddenMaps", null)))
    }

    fun setHidden(names: Collection<String>) {
        hiddenMaps.clear()
        hiddenMaps.addAll(names)
        prefs.edit().putStringSet("hiddenMaps", HashSet(names)).apply()
    }

    val isHidden: (SymbolHelper) -> Boolean get() = HiddenMapNames.predicate(hiddenMaps)

    /** Which code block the tuning shortcuts and the map list default to. */
    var tuningCodeBlock: Int by mutableStateOf(prefs.getInt("tuningCodeBlock", 0))
        private set

    @JvmName("applyTuningCodeBlock")
    fun setTuningCodeBlock(cb: Int) {
        tuningCodeBlock = cb
        prefs.edit().putInt("tuningCodeBlock", cb).apply()
    }

    /**
     * Który sterownik jest wybrany do diagnostyki — adres jak w [vagsuite.kline.EcuModules], domyślnie silnik.
     *
     * Jedno ustawienie dla danych na żywo i dla pamięci błędów, bo w aucie to jedna czynność: podłączam się do
     * sterownika i patrzę, co mówi. Edycja map, odczyt i zapis wsadu zostają przy silniku niezależnie od tego
     * ustawienia — tamte funkcje dotyczą wyłącznie EDC15.
     */
    var moduleAddress: Int by mutableStateOf(
        prefs.getInt("moduleAddress", vagsuite.kline.EcuModules.EngineAddress),
    )
        private set

    /** Czy wybrany jest sterownik silnika. */
    val isEngineModule: Boolean get() = moduleAddress == vagsuite.kline.EcuModules.EngineAddress

    /** Bloki pomiarowe są pamiętane osobno dla każdego sterownika: grupa 001 znaczy w każdym co innego. */
    private fun groupsKey(addr: Int) = String.format(java.util.Locale.ROOT, "liveGroups.%02X", addr and 0xFF)

    @JvmName("applyModuleAddress")
    fun setModuleAddress(addr: Int) {
        val a = addr and 0xFF
        if (a == moduleAddress) return
        moduleAddress = a
        prefs.edit().putInt("moduleAddress", a).apply()
        liveGroups = prefs.getString(groupsKey(a), "1") ?: "1"
        // Odczytane kody dotyczyły poprzedniego sterownika; pokazywanie ich pod nagłówkiem nowego byłoby
        // przekłamaniem, a to akurat ta informacja, na podstawie której ktoś kupuje część.
        faults = null
        faultsAfterClear = false
    }

    /**
     * The measuring blocks the live reader cycles through, as a comma-separated list ("1" or "1,2,11").
     * The default is group 001, which every EDC15 answers; the fast group 96 needs the fast-diag patch.
     * Pamiętane osobno dla każdego sterownika — klucz sprzed podziału jest wczytywany dla silnika, żeby wybór
     * zapisany wcześniejszą wersją aplikacji nie przepadł.
     */
    var liveGroups: String by mutableStateOf(
        prefs.getString(
            String.format(java.util.Locale.ROOT, "liveGroups.%02X", prefs.getInt("moduleAddress", 0x01) and 0xFF),
            prefs.getString("liveGroups", "1"),
        ) ?: "1",
    )
        private set

    @JvmName("applyLiveGroups")
    fun setLiveGroups(s: String) {
        liveGroups = s
        prefs.edit().putString(groupsKey(moduleAddress), s).apply()
    }

    /**
     * Czy odczyt ma iść w trybie podstawowym (blok 28), czyli aktywnym.
     *
     * Celowo nie jest zapisywane w ustawieniach: tryb, w którym sterownik rusza zaworami i zmienia dawkę, nie
     * może włączyć się sam po ponownym uruchomieniu aplikacji. Każda sesja zaczyna się od zwykłego pomiaru.
     */
    var basicSetting: Boolean by mutableStateOf(false)
        private set

    @JvmName("applyBasicSetting")
    fun setBasicSetting(v: Boolean) { basicSetting = v }

    var useFastGroup: Boolean by mutableStateOf(prefs.getBoolean("useFastGroup", true))
        private set

    @JvmName("applyUseFastGroup")
    fun setUseFastGroup(v: Boolean) {
        useFastGroup = v
        prefs.edit().putBoolean("useFastGroup", v).apply()
    }

    // ---------------------------------------------------------------- job log
    val log = mutableStateListOf<LogLine>()

    fun logLine(text: String, error: Boolean = false) {
        if (text.isEmpty()) return
        log.add(LogLine(text, error))
        while (log.size > 2000) log.removeAt(0)
    }

    fun clearLog() = log.clear()

    // ---------------------------------------------------------------- opening and saving
    fun openFile(uri: Uri, displayName: String) {
        viewModelScope.launch {
            busy = "Wczytywanie $displayName…"
            try {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw java.io.IOException("Nie udało się odczytać pliku.")
                if (bytes.size != 0x80000) {
                    toast = "Ten plik ma ${bytes.size} bajtów. Obsługiwane są tylko wsady EDC15P o rozmiarze " +
                        "512 KB (0x80000)."
                    if (bytes.size < 0x1000) { busy = null; return@launch }
                }
                val s = withContext(Dispatchers.Default) { FileSession(displayName, bytes) }
                session = s
                sourceUri = uri
                revision = s.revision
                val blocks = s.parse.codeBlocks
                setTuningCodeBlock(TuningCodeBlocks.forFile(blocks, null, tuningCodeBlock))
                toast = "$displayName: map ${s.parse.symbols.size}, bloków kodu ${blocks.size}"
                goRoot(Screen.MapList)
            } catch (e: Exception) {
                toast = "Nie udało się otworzyć: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Re-reads the maps after a patch moved or added them. */
    fun reparse() {
        val s = session ?: return
        viewModelScope.launch {
            busy = "Ponowne wyszukiwanie map…"
            try {
                withContext(Dispatchers.Default) { s.reparse() }
                revision = s.revision
            } finally {
                busy = null
            }
        }
    }

    /** Runs [block] off the main thread with the busy banner up, then refreshes [revision]. */
    fun runJob(label: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            busy = label
            try {
                block()
            } catch (e: Exception) {
                toast = e.message ?: e.toString()
                logLine(e.message ?: e.toString(), error = true)
            } finally {
                session?.let { revision = it.revision }
                busy = null
            }
        }
    }

    /** Applies an edit to the image and refreshes the UI. */
    fun mutate(label: String, block: (ByteArray) -> Unit): Boolean {
        val s = session ?: return false
        val changed = s.mutate(label, block)
        revision = s.revision
        return changed
    }

    fun undo() { session?.let { if (it.undo()) revision = it.revision } }
    fun redo() { session?.let { if (it.redo()) revision = it.revision } }

    fun writeTo(uri: Uri, bytes: ByteArray, what: String) {
        viewModelScope.launch {
            busy = "Zapisywanie — $what…"
            try {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                        ?: throw java.io.IOException("Nie udało się zapisać pliku.")
                }
                toast = "Zapisano — $what"
                // Identity, not content: the ECU screen hands its dump array straight through, so this is
                // proof that THAT read is now on storage and a write no longer risks the only copy.
                if (bytes === pendingDump) savedDump = bytes
            } catch (e: Exception) {
                toast = "Zapis się nie udał: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /**
     * Ostatnio odczytane kody błędów i identyfikacja sterownika, albo null, jeśli jeszcze nic nie czytano.
     * Trzymane tutaj, a nie w ekranie, żeby wynik przetrwał obrót telefonu i powrót z innej zakładki.
     */
    var faults: vagsuite.kline.FaultCodeResult? by mutableStateOf(null)

    /** Czy ostatnia operacja na błędach to było kasowanie (zmienia treść komunikatu o wyniku). */
    var faultsAfterClear: Boolean by mutableStateOf(false)

    /** An image read from the ECU in this session. */
    var pendingDump: ByteArray? by mutableStateOf(null)

    /**
     * What a pending "Save as" will write, held here and not in the composition: the system file picker is
     * another activity, so this one can be recreated while it is in front. If that payload were lost, the picker
     * would still create the file and the user would be left with a plausible, empty .bin that they may well
     * trust as their only ECU backup.
     */
    var pendingSave: Pair<ByteArray, String>? = null

    /**
     * The dump array [writeTo] has actually written to a file. Compared by identity, so a newer dump (a new
     * array) counts as unsaved again without any extra bookkeeping.
     */
    private var savedDump: ByteArray? by mutableStateOf(null)

    /** True once the image in [pendingDump] is on storage — the ECU screen's "do you have a backup" gate. */
    val pendingDumpSaved: Boolean get() = pendingDump != null && pendingDump === savedDump

    /**
     * Where a live recording is collected. Opened on the reader thread and read from the UI, so it is @Volatile
     * and lives here rather than in the screen (which the user leaves to look at a map mid-run).
     */
    @Volatile
    var liveRecording: java.io.ByteArrayOutputStream? = null

    /**
     * Log lines posted by the K-line reader thread. A plain queue, because `log` is Compose state and must only
     * be written on the main thread; [drainLiveLines] moves them across.
     */
    val liveLines: java.util.concurrent.ConcurrentLinkedQueue<String> = java.util.concurrent.ConcurrentLinkedQueue()

    /** Moves whatever the reader thread posted into [log]. Main thread only. */
    fun drainLiveLines() {
        var n = 0
        while (n++ < 200) {
            val line = liveLines.poll() ?: break
            // Igły polskie, bo linie dokładane przez interfejs są po polsku; angielskie zostają dla
            // komunikatów pochodzących wprost z rdzenia.
            logLine(
                line,
                error = listOf("error", "lost", "nie udało", "utracono", "błąd", "nie powiod", "brak odpowiedzi")
                    .any { line.contains(it, ignoreCase = true) },
            )
        }
        // To samo dla sesji adaptacji, plus dopisanie zmian do trwałego dziennika — jedno i drugie przychodzi
        // z wątku sesji, a stan Compose wolno ruszać tylko tutaj.
        n = 0
        while (n++ < 200) {
            val line = adaptLines.poll() ?: break
            logLine(
                line,
                error = listOf("odmów", "nie udało", "utracono", "błąd", "nieznany", "brak odpowiedzi")
                    .any { line.contains(it, ignoreCase = true) },
            )
        }
        n = 0
        while (n++ < 200) {
            val line = obdLines.poll() ?: break
            logLine(
                line,
                error = listOf("nie udało", "błąd", "ERROR", "UNABLE", "zakończone")
                    .any { line.contains(it, ignoreCase = true) },
            )
        }
        n = 0
        while (n++ < 50) {
            val change = adaptChanges.poll() ?: break
            addAdaptChange(change)
        }
    }

    /**
     * The running live reader. It lives here, not in the live screen, because leaving that screen is exactly what
     * a user does to open a map and watch the live cell move: a reader tied to the screen would die on the way
     * there. Stopped in [onCleared].
     */
    var liveReader: vagsuite.kline.LiveReader? = null

    /**
     * Stops the live reader and releases the keep-alive service with it. Safe to call when the reader has already
     * ended by itself — which is the usual case after the cable is pulled, and which otherwise leaves a dead
     * reader in place (making Start a silent no-op) and the wake lock held.
     */
    fun stopLiveReader() {
        val r = liveReader
        liveReader = null
        LiveBus.postRunning(false)
        KeepAliveService.stop(getApplication())
        if (r == null) return
        r.Stop()
        // Join off the main thread: a read can be in a timeout of up to a second.
        viewModelScope.launch {
            withContext(Dispatchers.IO) { r.Join(3000) }
        }
    }

    override fun onCleared() {
        val r = liveReader
        liveReader = null
        LiveBus.postRunning(false)
        // The service and its wake lock must not outlive the ViewModel: swiping the app away mid-run would
        // otherwise leave a six-hour partial wake lock held with no UI left to release it.
        KeepAliveService.stop(getApplication())
        // No Join here: onCleared runs on the main thread and the reader's own thread is a daemon that ends on
        // its next loop check, so blocking the UI for up to a second and a half would buy nothing.
        r?.Stop()
        // Sesja adaptacji też trzyma kabel i usługę pierwszoplanową — musi zniknąć razem z aplikacją.
        val a = adaptSession
        adaptSession = null
        AdaptBus.postRunning(false)
        a?.Stop()
        super.onCleared()
    }

    // ------------------------------------------------------------------ interfejs diagnostyczny
    /**
     * Którym interfejsem aplikacja rozmawia z autem.
     *
     * Wybór nie jest kosmetyczny: kabel KKL przepuszcza surowe bajty K-line i dzięki temu możliwe są firmowe
     * funkcje VAG-a, a ELM327 jest interpreterem i udostępnia wyłącznie OBD-II. Ekrany pytają o to [InterfaceLimits],
     * zamiast każdy decydować po swojemu.
     */
    var interfaceKind: vagsuite.io.InterfaceKind by mutableStateOf(
        vagsuite.io.InterfaceKind.byName(prefs.getString("interfaceKind", null)),
    )
        private set

    @JvmName("applyInterfaceKind")
    fun setInterfaceKind(kind: vagsuite.io.InterfaceKind) {
        if (kind == interfaceKind) return
        interfaceKind = kind
        val e = prefs.edit().putString("interfaceKind", kind.name)
        // Zapamiętany wariant ELM327 pozwala wrócić do swojego adaptera jednym dotknięciem po przełączeniu na
        // kabel KKL i z powrotem — inaczej za każdym razem trzeba by wybierać rodzaj połączenia od nowa.
        if (kind.interpreter) e.putString("lastElmKind", kind.name)
        e.apply()
    }

    /** Ostatnio używany wariant ELM327 — do czego wrócić po przełączeniu rodzaju interfejsu. */
    val lastElmKind: vagsuite.io.InterfaceKind
        get() {
            val saved = vagsuite.io.InterfaceKind.byName(prefs.getString("lastElmKind", null))
            return if (saved.interpreter) saved else vagsuite.io.InterfaceKind.Elm327Bluetooth
        }

    /** Przełącza rodzaj interfejsu: kabel KKL albo ELM327 (w ostatnio używanym wariancie połączenia). */
    fun setInterpreter(elm: Boolean) {
        setInterfaceKind(if (elm) lastElmKind else vagsuite.io.InterfaceKind.KklUsb)
    }

    /** Adres wybranego adaptera Bluetooth (osobno dla klasycznego i LE, bo to bywa inny sprzęt). */
    var btAddress: String by mutableStateOf(prefs.getString("btAddress", "") ?: "")
        private set

    @JvmName("applyBtAddress")
    fun setBtAddress(v: String) {
        btAddress = v
        prefs.edit().putString("btAddress", v).apply()
    }

    var bleAddress: String by mutableStateOf(prefs.getString("bleAddress", "") ?: "")
        private set

    @JvmName("applyBleAddress")
    fun setBleAddress(v: String) {
        bleAddress = v
        prefs.edit().putString("bleAddress", v).apply()
    }

    /** Adres adaptera Wi-Fi w postaci „host:port". */
    var wifiAddress: String by mutableStateOf(
        prefs.getString(
            "wifiAddress",
            com.vagsuite.edc.net.InterfaceConnector.DefaultWifiHost + ":" +
                com.vagsuite.edc.net.InterfaceConnector.DefaultWifiPort,
        ) ?: "",
    )
        private set

    @JvmName("applyWifiAddress")
    fun setWifiAddress(v: String) {
        wifiAddress = v
        prefs.edit().putString("wifiAddress", v).apply()
    }

    /** Adres przekazywany [com.vagsuite.edc.net.InterfaceConnector] dla bieżącego interfejsu. */
    val interfaceAddress: String
        get() = when (interfaceKind.transport) {
            vagsuite.io.InterfaceKind.Transport.BluetoothSpp -> btAddress
            vagsuite.io.InterfaceKind.Transport.BluetoothLe -> bleAddress
            vagsuite.io.InterfaceKind.Transport.Wifi -> wifiAddress
            vagsuite.io.InterfaceKind.Transport.Usb -> ""
        }

    /**
     * Powód, dla którego czynność wymagająca kabla KKL nie przejdzie przez wybrany interfejs — albo null.
     * Wywoływane przez każdy ekran, który dotyka protokołów VAG-a.
     */
    fun rawKLineProblem(what: String): String? =
        vagsuite.io.InterfaceLimits.needsRawKLine(interfaceKind, what)

    /**
     * Rodzina sterownika: EDC15 (i ME7 w diagnostyce), EDC16 albo ME7 w trybie KWP2000.
     *
     * Wybór jest świadomy, a nie zgadywany: te sterowniki odpowiadają na różne sposoby wybudzenia, a pomyłka
     * kończy się ciszą na magistrali bez wskazówki, co zmienić. Wartość zapisana wcześniejszą wersją aplikacji
     * (sam przełącznik wybudzenia szybkiego) jest wczytywana jako EDC16.
     */
    var ecuFamily: vagsuite.kline.EcuFamily by mutableStateOf(
        runCatching {
            vagsuite.kline.EcuFamily.valueOf(
                prefs.getString(
                    "ecuFamily",
                    if (prefs.getBoolean("fastInit", false)) "Edc16" else "Edc15",
                ) ?: "Edc15",
            )
        }.getOrDefault(vagsuite.kline.EcuFamily.Edc15),
    )
        private set

    @JvmName("applyEcuFamily")
    fun setEcuFamily(v: vagsuite.kline.EcuFamily) {
        if (v == ecuFamily) return
        ecuFamily = v
        prefs.edit().putString("ecuFamily", v.name).apply()
        // ME7 w trybie KWP2000 odpowiada pod innym adresem niż reszta, więc wybór rodziny podstawia adres, od
        // którego warto zacząć — ręcznie można go potem zmienić.
        setModuleAddress(vagsuite.kline.EcuConnect.DefaultEngineAddress(v))
    }

    // ------------------------------------------------------------------ opisy kodów usterek
    /**
     * Opisy kodów wczytane z pliku użytkownika — dla pięciocyfrowych kodów VAG-a i kodów producenta, których
     * norma nie definiuje. Aplikacja nie zawiera ich bazy, bo nie wolno jej powielać cudzej, a wymyślanie
     * opisów usterek byłoby gorsze niż ich brak.
     */
    var dtcLabels: vagsuite.obd.DtcLabels by mutableStateOf(vagsuite.obd.DtcLabels.Empty)
        private set

    /** Nazwa wczytanego pliku z opisami — żeby było widać, skąd one pochodzą. */
    var dtcLabelsName: String by mutableStateOf(prefs.getString("dtcLabelsName", "") ?: "")
        private set

    private fun dtcLabelsFile() = java.io.File(getApplication<Application>().filesDir, "dtc-labels.txt")

    /** Wczytuje zapisany plik z opisami przy starcie aplikacji. */
    fun loadDtcLabels() {
        val f = dtcLabelsFile()
        if (!f.exists()) return
        dtcLabels = try {
            vagsuite.obd.DtcLabels.parse(f.readText())
        } catch (e: Exception) {
            logLine("Nie udało się wczytać opisów kodów: ${e.message}", error = true)
            vagsuite.obd.DtcLabels.Empty
        }
    }

    /** Przyjmuje nowy plik z opisami: zapisuje go i wczytuje. Zwraca liczbę wczytanych opisów. */
    fun importDtcLabels(text: String, name: String): Int {
        val labels = vagsuite.obd.DtcLabels.parse(text)
        dtcLabels = labels
        dtcLabelsName = name
        try { dtcLabelsFile().writeText(text) } catch (e: Exception) {
            logLine("Opisy wczytane, ale nie udało się ich zapisać na później: ${e.message}", error = true)
        }
        prefs.edit().putString("dtcLabelsName", name).apply()
        return labels.size
    }

    fun clearDtcLabels() {
        dtcLabels = vagsuite.obd.DtcLabels.Empty
        dtcLabelsName = ""
        try { dtcLabelsFile().delete() } catch (_: Exception) { }
        prefs.edit().remove("dtcLabelsName").apply()
    }

    /**
     * Opis kodu albo null. Pierwszeństwo ma plik użytkownika: jego dane dotyczą jego auta, a wpisane w aplikację
     * opisy są z normy i ogólne.
     */
    fun describeDtc(code: String): String? =
        dtcLabels.describe(code) ?: vagsuite.obd.DtcText.generic(code)

    // ------------------------------------------------------------------ adaptacje
    /**
     * Jedna zapisana zmiana kanału adaptacyjnego. Dziennik jest trwały, bo to jedyna funkcja aplikacji, która
     * zmienia auto na stałe: gdy po tygodniu coś zacznie działać inaczej, trzeba móc sprawdzić, co i z czego
     * zostało zmienione, i mieć czym to cofnąć.
     */
    class AdaptChange(
        val time: Long,
        val address: Int,
        val channel: Int,
        val from: Int,
        val to: Int,
        /** Co sterownik zgłosił po ponownym odczycie; null, gdy odczytu kontrolnego nie było. */
        val readBack: Int?,
    ) {
        fun encode(): String = listOf(time, address, channel, from, to, readBack ?: -1).joinToString("|")

        companion object {
            fun decode(line: String): AdaptChange? {
                val p = line.split("|")
                if (p.size < 6) return null
                return try {
                    AdaptChange(
                        p[0].toLong(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(),
                        p[5].toInt().let { if (it < 0) null else it },
                    )
                } catch (e: NumberFormatException) {
                    null
                }
            }
        }
    }

    /** Dziennik zmian, najnowsze na górze. */
    var adaptJournal: List<AdaptChange> by mutableStateOf(
        (prefs.getString("adaptJournal", "") ?: "").lineSequence()
            .filter { it.isNotBlank() }.mapNotNull { AdaptChange.decode(it) }.toList(),
    )
        private set

    fun addAdaptChange(c: AdaptChange) {
        val next = (listOf(c) + adaptJournal).take(200)
        adaptJournal = next
        prefs.edit().putString("adaptJournal", next.joinToString("\n") { it.encode() }).apply()
    }

    fun clearAdaptJournal() {
        adaptJournal = emptyList()
        prefs.edit().remove("adaptJournal").apply()
    }

    /** Kod warsztatu (WSC) wysyłany przy zapisie kanału; sterownik zapisuje, kto zmieniał. */
    var workshopCode: String by mutableStateOf(prefs.getString("workshopCode", "00000") ?: "00000")
        private set

    @JvmName("applyWorkshopCode")
    fun setWorkshopCode(v: String) {
        workshopCode = v
        prefs.edit().putString("workshopCode", v).apply()
    }

    /** Ostatnio używany kod logowania; nie jest hasłem do niczego poza tym jednym sterownikiem. */
    // ===========================================================================================================
    // Warianty zestawu map
    // ===========================================================================================================

    private val appContext: Application = app
    private var variantsFor: Pair<FileSession, vagsuite.session.MapVariants>? = null

    /** Zmienia się po każdej zmianie wariantów, żeby ekran, który je pokazuje, się odświeżył. */
    var variantsRevision: Int by mutableStateOf(0)
        private set

    /**
     * Warianty otwartego pliku; null, gdy żaden plik nie jest otwarty. Są wczytywane z dysku przy pierwszym
     * użyciu po otwarciu pliku i zapisywane po każdej zmianie.
     */
    val variants: vagsuite.session.MapVariants?
        get() {
            val s = session ?: return null
            variantsFor?.let { if (it.first === s) return it.second }
            val v = vagsuite.session.MapVariants(s)
            variantsFile(v)?.let { f ->
                try { if (f.isFile) v.loadText(f.readText(Charsets.UTF_8)) } catch (e: Exception) {
                    logLine("Nie wczytałem zapisanych wariantów: ${e.message}", error = true)
                }
            }
            variantsFor = s to v
            return v
        }

    /** Plik z wariantami: nazwa pliku i skrót jego bajtów, więc dwa różne pliki o tej samej nazwie się nie mieszają. */
    private fun variantsFile(v: vagsuite.session.MapVariants): java.io.File? {
        val s = session ?: return null
        val safe = s.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        val dir = java.io.File(appContext.filesDir, "variants")
        return java.io.File(dir, safe + "." + v.origin.take(12) + ".txt")
    }

    private fun saveVariants() {
        val v = variants ?: return
        val f = variantsFile(v) ?: return
        try {
            f.parentFile?.mkdirs()
            f.writeText(v.toText(), Charsets.UTF_8)
        } catch (e: Exception) {
            logLine("Nie zapisałem wariantów: ${e.message}", error = true)
        }
        variantsRevision++
    }

    fun captureVariant(name: String): String {
        val v = variants ?: return "Najpierw otwórz wsad."
        val bytes = try { v.capture(name) } catch (e: IllegalArgumentException) { return e.message ?: "Zła nazwa." }
        if (bytes == 0) return "Edytor nie zna w tym pliku żadnej mapy — nie ma czego zapamiętać."
        saveVariants()
        return "Zapamiętano wariant „${name.trim()}” ($bytes B)."
    }

    fun applyVariant(name: String): String {
        val v = variants ?: return "Najpierw otwórz wsad."
        val changed = v.apply(name)
        variantsRevision++
        revision++
        return if (changed == 0) "Plik już jest w stanie „$name”." else "Zastosowano wariant „$name” ($changed B zmienione). Cofnij, by wrócić."
    }

    fun deleteVariant(name: String) {
        variants?.remove(name)
        saveVariants()
    }

    // ===========================================================================================================
    // Presety adaptacji
    // ===========================================================================================================

    private val presetsFile = java.io.File(app.filesDir, "adaptation-presets.txt")

    var presets: List<vagsuite.kline.AdaptationPresets.Preset> by mutableStateOf(
        try { if (presetsFile.isFile) vagsuite.kline.AdaptationPresets.parse(presetsFile.readText(Charsets.UTF_8)).presets else emptyList() }
        catch (e: Exception) { emptyList() }
    )
        private set

    var presetsMessage: String by mutableStateOf("")
        private set

    fun importPresets(text: String, fileName: String) {
        val r = vagsuite.kline.AdaptationPresets.parse(text)
        if (r.presets.isEmpty()) {
            presetsMessage = "W pliku $fileName nie ma poprawnego presetu." + (r.problems.firstOrNull()?.let { " $it" } ?: "")
            return
        }
        try { presetsFile.writeText(text, Charsets.UTF_8) } catch (e: Exception) { logLine("Nie zapisałem presetów: ${e.message}", error = true) }
        presets = r.presets
        presetsMessage = "Wczytano ${r.presets.size} presetów z pliku $fileName" +
            (if (r.problems.isNotEmpty()) ", pominięto ${r.problems.size} błędnych wierszy." else ".")
    }

    // ===========================================================================================================
    // Łatka pliku opisana przez użytkownika (np. dodatek wielu zestawów map)
    // ===========================================================================================================

    var patch: vagsuite.session.ImagePatch? by mutableStateOf(null)
        private set

    /** Komunikat o łatce: stan pliku względem niej albo wynik ostatniej operacji. */
    var patchMessage: String by mutableStateOf("")
        private set

    fun loadPatch(text: String, fileName: String) {
        try {
            patch = vagsuite.session.ImagePatch.parse(text)
            patchMessage = "Wczytano łatkę z pliku $fileName."
        } catch (e: IllegalArgumentException) {
            patch = null
            patchMessage = "Opis łatki jest błędny: ${e.message}"
        }
    }

    fun patchState(): vagsuite.session.ImagePatch.Report? {
        val s = session ?: return null
        revision                                   // odczyt klucza odświeżania
        return patch?.check(s.image)
    }

    fun applyPatch() {
        val s = session ?: return
        val p = patch ?: return
        patchMessage = try {
            val r = p.apply(s)
            reparseAfterEdit(s)
            "Łatka zastosowana (${r.changedBytes} B). SHA-256 przed: ${r.sha256Before.take(16)}…, po: ${r.sha256After.take(16)}…" +
                (if (r.checksumsFixed) ". Sumy kontrolne poprawione." else ". Uwaga: dla tego typu pliku sum kontrolnych nie poprawiam — zrób to osobnym narzędziem.") +
                " Cofnij, by wrócić."
        } catch (e: IllegalStateException) {
            "Nie zastosowano: ${e.message}"
        }
    }

    fun revertPatch() {
        val s = session ?: return
        val p = patch ?: return
        patchMessage = try {
            val r = p.revert(s)
            reparseAfterEdit(s)
            "Łatka zdjęta (${r.changedBytes} B)."
        } catch (e: IllegalStateException) {
            "Nie zdjęto: ${e.message}"
        }
    }

    private fun reparseAfterEdit(s: FileSession) {
        s.reparse()
        revision = s.revision
        variantsRevision++
    }

    // ===========================================================================================================
    // Tryb symulacji
    // ===========================================================================================================

    /**
     * Czy aplikacja rozmawia z symulatorem zamiast z kablem. Celowo NIE jest zapamiętywany między uruchomieniami:
     * po ponownym starcie ktoś, kto zapomniał o włączonej symulacji, podpiąłby się „do prawdziwego" samochodu,
     * widząc dane, które wymyślił program.
     */
    var simulation: Boolean by mutableStateOf(vagsuite.kline.Simulation.enabled)
        private set

    /** Czy symulowany silnik pracuje; przy pracującym próba zapisu do pamięci słusznie odmawia. */
    var simEngineRunning: Boolean by mutableStateOf(vagsuite.kline.Simulation.engineRunning)
        private set

    @JvmName("applySimulation")
    fun setSimulation(on: Boolean) {
        vagsuite.kline.Simulation.enabled = on
        simulation = on
    }

    @JvmName("applySimEngineRunning")
    fun setSimEngineRunning(on: Boolean) {
        vagsuite.kline.Simulation.engineRunning = on
        simEngineRunning = on
    }

    /** Przywraca symulowane moduły do stanu wyjściowego: wracają skasowane błędy, adaptacje do wartości początkowych. */
    fun resetSimulation() {
        vagsuite.kline.Simulation.reset()
    }

    // ===========================================================================================================
    // Mapy EDC16: adresy nie pochodzą z aplikacji
    // ===========================================================================================================

    /**
     * Mapy EDC16 dokładane do sesji pochodzą z pliku definicji użytkownika albo z wyszukiwarki kształtów.
     * Aplikacja nie zawiera wbudowanych adresów map EDC16, bo zależą one od wersji oprogramowania sterownika,
     * a nie od jego modelu — zmyślony adres psułby plik po cichu.
     */
    var mapDefSummary: String by mutableStateOf("")
        private set

    var mapDefProblems: List<String> by mutableStateOf(emptyList())
        private set

    var mapDefCount: Int by mutableStateOf(0)
        private set

    /** Kategorie symboli, które zostały dołożone, a nie wyliczone przez parser — tylko te wolno usuwać. */
    private val importedCategories = setOf("Mapy z definicji", "Znalezione w pliku")

    /** Wczytuje definicje z tekstu; zwraca liczbę map dodanych do sesji. */
    fun importMapDefinitions(text: String, fileName: String): Int {
        val s = session ?: return 0
        val r = MapDefFile.parse(text, s.image.size)
        val added = s.addMapDefinitions(r.maps)
        mapDefProblems = r.problems
        mapDefCount = countImported()
        mapDefSummary = r.summary + " Z pliku " + fileName + " doda\u0142em " + added + " do listy map."
        revision = s.revision
        return added
    }

    /** Dokłada mapy znalezione przez wyszukiwarkę; zwraca liczbę dodanych. */
    fun addFoundMaps(defs: List<MapDefinition>): Int {
        val s = session ?: return 0
        val added = s.addMapDefinitions(defs)
        mapDefCount = countImported()
        revision = s.revision
        return added
    }

    /** Usuwa wszystkie dołożone mapy (parsera EDC15 to nie dotyka). */
    fun clearImportedMaps(): Int {
        val s = session ?: return 0
        val removed = s.clearMapDefinitions(importedCategories)
        mapDefProblems = emptyList()
        mapDefSummary = if (removed > 0) "Usun\u0105\u0142em " + removed + " dołożonych map." else ""
        mapDefCount = countImported()
        revision = s.revision
        return removed
    }

    private fun countImported(): Int =
        session?.parse?.symbols?.count { it.Category in importedCategories } ?: 0

    var loginCode: String by mutableStateOf(prefs.getString("loginCode", "") ?: "")
        private set

    @JvmName("applyLoginCode")
    fun setLoginCode(v: String) {
        loginCode = v
        prefs.edit().putString("loginCode", v).apply()
    }

    /** Kolejka komunikatów z wątku sesji OBD-II; opróżniana w [drainLiveLines]. */
    val obdLines: java.util.concurrent.ConcurrentLinkedQueue<String> = java.util.concurrent.ConcurrentLinkedQueue()

    /** Kolejka komunikatów z wątku sesji adaptacji; opróżniana w [drainLiveLines]. */
    val adaptLines: java.util.concurrent.ConcurrentLinkedQueue<String> = java.util.concurrent.ConcurrentLinkedQueue()

    /** Kolejka zmian do dopisania do dziennika; wątek sesji nie dotyka stanu Compose. */
    val adaptChanges: java.util.concurrent.ConcurrentLinkedQueue<AdaptChange> =
        java.util.concurrent.ConcurrentLinkedQueue()

    /** Otwarta sesja adaptacji, albo null. Trzymana tu, a nie w ekranie, bo przeżywa nawigację i obrót. */
    var adaptSession: vagsuite.kline.AdaptationSession? = null

    /** Zamyka sesję adaptacji i zwalnia usługę pierwszoplanową. Bezpieczne, gdy sesja już się skończyła. */
    fun stopAdaptation() {
        val a = adaptSession
        adaptSession = null
        AdaptBus.postRunning(false)
        KeepAliveService.stop(getApplication())
        a?.Stop()
    }

    /** The state of the ECU flash job; see [FlashJob] for why it lives here and not in the screen. */
    val flash = FlashJob()

    /** Opens an image already in memory (an ECU read) as the working file. */
    fun adoptImage(bytes: ByteArray, name: String) {
        viewModelScope.launch {
            busy = "Wyszukiwanie map…"
            try {
                val s = withContext(Dispatchers.Default) { FileSession(name, bytes) }
                session = s
                sourceUri = null
                revision = s.revision
                setTuningCodeBlock(TuningCodeBlocks.forFile(s.parse.codeBlocks, null, tuningCodeBlock))
                goRoot(Screen.MapList)
            } catch (e: Exception) {
                toast = "Nie udało się odczytać wsadu: ${e.message}"
            } finally {
                busy = null
            }
        }
    }
}
