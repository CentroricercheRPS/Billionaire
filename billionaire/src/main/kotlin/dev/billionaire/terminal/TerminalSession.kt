package dev.billionaire.terminal

import org.jline.terminal.Attributes
import org.jline.terminal.Terminal
import org.jline.terminal.TerminalBuilder
import org.jline.terminal.impl.AbstractWindowsTerminal
import org.jline.utils.NonBlockingReader
import java.io.PrintWriter

/** Something escape sequences can be written to. Implemented by [TerminalSession]; tests use a buffer. */
interface TerminalOutput {
    fun write(s: CharSequence)
    fun flush()
}

/**
 * Owns the JLine terminal: raw mode, alternate screen, mouse/paste/focus reporting and restoring everything
 * on exit (also from a shutdown hook, so a crash does not leave the terminal unusable).
 */
class TerminalSession private constructor(
    val terminal: Terminal,
    /** How the terminal was opened (for diagnostics). */
    val providerNote: String,
) : TerminalOutput, AutoCloseable {
    val isWindowsConsole: Boolean = terminal is AbstractWindowsTerminal<*>
    val isDumb: Boolean = terminal.type.startsWith(Terminal.TYPE_DUMB)
    val reader: NonBlockingReader = terminal.reader()

    private val writer: PrintWriter = terminal.writer()
    private var originalAttributes: Attributes? = null
    private val resetSequences = ArrayList<String>()
    private val lock = Any()
    @Volatile private var restored = true
    private val shutdownHook = Thread({ restore() }, "billionaire-restore-terminal")

    val columns: Int get() = terminal.size.columns.takeIf { it > 0 } ?: 80
    val rows: Int get() = terminal.size.rows.takeIf { it > 0 } ?: 24

    fun env(name: String): String? = System.getenv(name)

    /** Raw mode without signal keys, so Ctrl+C / Ctrl+Z / Ctrl+S reach the application as keys. */
    fun enterRawMode() {
        synchronized(lock) {
            if (originalAttributes != null) return
            originalAttributes = terminal.enterRawMode()
            val attrs = terminal.attributes
            attrs.setLocalFlag(Attributes.LocalFlag.ISIG, false)
            attrs.setLocalFlag(Attributes.LocalFlag.IEXTEN, false)
            attrs.setInputFlag(Attributes.InputFlag.IXON, false)
            attrs.setInputFlag(Attributes.InputFlag.ICRNL, false)
            terminal.attributes = attrs
            restored = false
            runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
        }
    }

    /** Writes [enable] now and remembers [disable] to be written (in reverse order) when restoring. */
    fun enable(enable: String, disable: String) {
        synchronized(lock) {
            write(enable)
            resetSequences += disable
        }
    }

    /** Switches to the alternate screen with a hidden cursor and auto-wrap disabled. */
    fun enterAltScreen() {
        enable("\u001b[?1049h", "\u001b[?1049l") // alternate screen
        enable("\u001b[?25l", "\u001b[?25h\u001b[0 q") // hide cursor (restore its shape too)
        enable("\u001b[?7l", "\u001b[?7h") // no auto-wrap: writing the last cell must not scroll
        write("\u001b[0m\u001b[2J\u001b[H")
        flush()
    }

    /** Enables bracketed paste, focus events and (optionally) mouse reporting. */
    fun enableInputModes(mouse: Boolean, pixelMouse: Boolean) {
        enable("\u001b[?2004h", "\u001b[?2004l") // bracketed paste
        enable("\u001b[?1004h", "\u001b[?1004l") // focus in/out events
        if (mouse) {
            if (isWindowsConsole) {
                // The Windows console delivers mouse input as console records; JLine converts them to SGR reports.
                terminal.trackMouse(Terminal.MouseTracking.Any)
                resetSequences += MOUSE_OFF_VIA_JLINE
            } else {
                enable("\u001b[?1000h\u001b[?1002h\u001b[?1003h\u001b[?1006h", "\u001b[?1006l\u001b[?1003l\u001b[?1002l\u001b[?1000l")
                if (pixelMouse) enable("\u001b[?1016h", "\u001b[?1016l")
            }
        }
        flush()
    }

    override fun write(s: CharSequence) {
        writer.append(s)
    }

    override fun flush() {
        writer.flush()
        terminal.flush()
    }

    fun onResize(handler: () -> Unit) {
        terminal.handle(Terminal.Signal.WINCH) { handler() }
    }

    /** Undoes everything done by [enterRawMode]/[enable]. Safe to call more than once. */
    fun restore() {
        synchronized(lock) {
            if (restored) return
            restored = true
            runCatching {
                for (seq in resetSequences.asReversed()) {
                    if (seq == MOUSE_OFF_VIA_JLINE) terminal.trackMouse(Terminal.MouseTracking.Off) else writer.write(seq)
                }
                resetSequences.clear()
                writer.write("\u001b[0m")
                flush()
            }
            originalAttributes?.let { runCatching { terminal.attributes = it } }
            originalAttributes = null
        }
    }

    override fun close() {
        restore()
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        if (isWindowsConsole) silenceWindowsPumpInterrupt()
        runCatching { terminal.close() }
    }

    companion object {
        private const val MOUSE_OFF_VIA_JLINE = "<jline-mouse-off>"
        private const val WINDOWS_PUMP_THREAD = "WindowsStreamPump"

        /**
         * Opens the process' controlling terminal through JLine.
         *
         * The native (JNI) provider is tried first: it handles Windows consoles and POSIX ttys, and avoids
         * probing JLine's `exec` provider, whose reflection prints "illegal reflective access" warnings on
         * Java 9–16. The full provider list (e.g. `exec` for mintty/Cygwin ptys) is the fallback.
         */
        fun open(): TerminalSession {
            return try {
                // provider(…) restricts loading to one provider; providers(…) would only reorder them
                val t = TerminalBuilder.builder().name("billionaire").system(true).nativeSignals(true)
                    .provider("jni").dumb(false).build()
                TerminalSession(t, "jni")
            } catch (e: Exception) {
                val t = TerminalBuilder.builder().name("billionaire").system(true).nativeSignals(true).build()
                TerminalSession(t, "default providers (jni failed: ${e.message})")
            }
        }

        /**
         * Closing a Windows console terminal interrupts JLine's input pump thread, which may then die with an
         * uncaught InterruptedException printed on the restored screen. Swallow exactly that case.
         */
        private fun silenceWindowsPumpInterrupt() {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                if (e is InterruptedException && t.name == WINDOWS_PUMP_THREAD) return@setDefaultUncaughtExceptionHandler
                if (previous != null) {
                    previous.uncaughtException(t, e)
                } else {
                    System.err.print("Exception in thread \"${t.name}\" ")
                    e.printStackTrace()
                }
            }
        }
    }
}
