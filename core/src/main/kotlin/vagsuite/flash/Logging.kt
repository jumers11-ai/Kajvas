package vagsuite.flash

import java.util.Locale

/**
 * Port of the kw1281 Logging sources (ILog, LogExtensions, QuietLog, ConsoleLog, FileLog) plus the two members of `Program` that the rest of kw1281 reaches through
 * `global using static Program;` (`Log` and `DebugLog`).
 *
 * PORT: FileLog / ConsoleLog are replaced by [CallbackLog]; QuietLog keeps its trace filter but forwards to a
 * callback instead of System.Console. The callback receives one finished line per call (no trailing newline):
 * `Write(...)` fragments are buffered until the matching `WriteLine(...)`.
 */
enum class LogDest {
    All,
    Console,
    File
}

interface ILog {
    fun Write(message: String, dest: LogDest = LogDest.All)

    fun WriteLine(dest: LogDest = LogDest.All)

    fun WriteLine(message: String, dest: LogDest = LogDest.All)

    fun Close()

    fun Dispose()
}

/**
 * C# `ConsoleLog` + `FileLog` in one: every line whose destination is not [LogDest.File] goes to [callback]
 * (the "console"); if [fileCallback] is given, every line whose destination is not [LogDest.Console] also goes
 * there, prefixed by the seconds since this log was created exactly like FileLog's `[   1.234] ` stamp, so the
 * time each step of a flash read/write takes can be read from the log.
 */
open class CallbackLog(
    private val callback: (String) -> Unit,
    private val fileCallback: ((String) -> Unit)? = null
) : ILog {
    private val _clockStart = System.nanoTime()
    private val _console = StringBuilder()
    private val _file = StringBuilder()
    private var _fileLineStart = true

    /** QuietLog hook: false drops the console copy of [message]. */
    protected open fun AcceptConsole(message: String): Boolean = true

    private fun stamp() {
        if (_fileLineStart) {
            val seconds = (System.nanoTime() - _clockStart) / 1_000_000_000.0
            _file.append(String.format(Locale.ROOT, "[%8.3f] ", seconds))
            _fileLineStart = false
        }
    }

    @Synchronized
    override fun Write(message: String, dest: LogDest) {
        if (dest != LogDest.File && AcceptConsole(message)) {
            _console.append(message)
        }
        if (dest != LogDest.Console && fileCallback != null) {
            stamp()
            _file.append(message)
        }
    }

    @Synchronized
    override fun WriteLine(dest: LogDest) {
        if (dest != LogDest.File) {
            flushConsole()
        }
        if (dest != LogDest.Console && fileCallback != null) {
            stamp()
            flushFile()
        }
    }

    @Synchronized
    override fun WriteLine(message: String, dest: LogDest) {
        if (dest != LogDest.File && AcceptConsole(message)) {
            _console.append(message)
            flushConsole()
        }
        if (dest != LogDest.Console && fileCallback != null) {
            stamp()
            _file.append(message)
            flushFile()
        }
    }

    private fun flushConsole() {
        val line = _console.toString()
        _console.setLength(0)
        callback(line)
    }

    private fun flushFile() {
        val line = _file.toString()
        _file.setLength(0)
        _fileLineStart = true
        fileCallback?.invoke(line)
    }

    @Synchronized
    override fun Close() {
        if (_console.isNotEmpty()) flushConsole()
        if (_file.isNotEmpty()) flushFile()
    }

    override fun Dispose() {
        Close()
    }
}

/**
 * Default log (no --debug): console only, no log file. Drops the file-only trace and the protocol chatter
 * (start-up banner, port opening, wake-up, block traffic, raw bytes, stack traces), which only matter when
 * debugging a link problem. Status, progress and error lines stay.
 */
class QuietLog(callback: (String) -> Unit) : CallbackLog(callback, null) {
    override fun AcceptConsole(message: String): Boolean = !IsTrace(message)

    companion object {
        private val TracePrefixes = arrayOf(
            "Version ", "Command Line:", "OSVersion:", ".NET Version:", "Culture:", "Opening ", "Setting FTDI",
            "Sending wakeup", "Retrying wakeup", "Reading sync byte", "SEND ", "Received:", "  RX:", "  TX:",
            "Sent:", "Dropped before request:", "Block:", "Blocks received:", "Partial block:", "Read timeout:",
            "Write timeout:", "KW Version:", "Done!", "Unhandled exception:", "Erasing sector at",
            // EDC15 flash read / write steps: the suite shows its own summary and a progress bar
            "Keyword Lsb", "Keyword Msb", "Protocol is KW", "Requesting security access",
            "Sending flash loader", "Loader running", "Sector-erase loader running",
            "Checking sector checksums", "Reprogramming original", "Skipped ",
            "Turbo link check: reading back", "Turbo link check passed", "Verifying written sectors",
            "Loader closed", "Reading EDC15 flash to", "Writing EDC15 flash from", "Unexpected sync byte",
            "Skipping the KW1281 handshake",
        )

        internal fun IsTrace(message: String): Boolean {
            for (p in TracePrefixes) {
                if (message.startsWith(p)) {
                    return true
                }
            }
            // "Sector 3 (0x30000-0x40000): unchanged / differs ...", "Sector 3 ...: ECU checksum ..."
            // (the "Writing N of 11 sector(s)" line sums them up)
            if (message.startsWith("Sector ")
                && (message.contains("ECU checksum") || message.contains("unchanged") || message.contains("differs"))
            ) {
                return true
            }
            // "Sending ReadIdent block", "Sending EndCommunication block", ...
            return message.startsWith("Sending ")
                && (message.endsWith(" block") || message.contains(" block ("))
        }
    }
}

/**
 * Writes a high-volume trace message to the log file only (never the console). Used by the EDC15 flash
 * read/write loops, whose per-byte/per-packet tracing would otherwise flood the screen. The message is written
 * verbatim (callers include their own newline). Nothing is written without --debug ([DebugLog]); per-byte
 * callers also skip building the message by testing [DebugLog] first.
 */
fun ILog.WriteFileOnly(message: String) {
    if (DebugLog) {
        Write(message, LogDest.File)
    }
}

/**
 * The static members of C# `Program` used by kw1281 code through `global using static Program;`.
 * PORT: the default log is a callback that drops everything; the app installs its own (e.g. a [CallbackLog]
 * feeding the UI, or a [QuietLog]) by assigning [Program.Log] / the top-level [Log].
 */
object Program {
    @Volatile
    var Log: ILog = CallbackLog({ })

    /** --debug: every trace line on screen and in the log file. */
    @Volatile
    var DebugLog: Boolean = false
}

/** `Log.WriteLine(...)` exactly as written in the C# (global using static). */
var Log: ILog
    get() = Program.Log
    set(value) {
        Program.Log = value
    }

/** `DebugLog` exactly as written in the C# (global using static). */
var DebugLog: Boolean
    get() = Program.DebugLog
    set(value) {
        Program.DebugLog = value
    }
