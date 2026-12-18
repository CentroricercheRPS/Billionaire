package dev.billionaire

import com.github.ajalt.mordant.rendering.AnsiLevel
import dev.billionaire.core.Event
import dev.billionaire.core.InBandResizeReply
import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.KeyStroke
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.PasteEvent
import dev.billionaire.core.Rect
import dev.billionaire.core.ResizeEvent
import dev.billionaire.core.TerminalFocusEvent
import dev.billionaire.core.TerminalReply
import dev.billionaire.core.Theme
import dev.billionaire.input.InputParser
import dev.billionaire.render.Light
import dev.billionaire.render.RenderBackend
import dev.billionaire.render.pixel.FontSet
import dev.billionaire.render.pixel.KittyBackend
import dev.billionaire.render.text.TextBackend
import dev.billionaire.terminal.Capabilities
import dev.billionaire.terminal.CapabilityProbe
import dev.billionaire.terminal.TerminalSession
import dev.billionaire.terminal.TerminalTitle
import dev.billionaire.widgets.Dialog
import dev.billionaire.widgets.MnemonicTarget
import dev.billionaire.widgets.Widget
import org.jline.utils.NonBlockingReader
import java.util.Base64
import java.util.PriorityQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

enum class BackendPreference { Auto, Kitty, Text }

/**
 * Runtime options. [fromEnvironment] reads `BILLIONAIRE_BACKEND` (auto | kitty | text), `BILLIONAIRE_COLORS`
 * (truecolor | 256 | 16 | none) and `BILLIONAIRE_MOUSE` (on | off), or the `billionaire.*` system properties.
 */
data class AppConfig(
    val backend: BackendPreference = BackendPreference.Auto,
    val colors: AnsiLevel? = null,
    val mouse: Boolean = true,
    val kittyKeyboard: Boolean = true,
    val probeTimeoutMs: Long = 1000,
    val allowDumbTerminal: Boolean = false,
) {
    companion object {
        private fun setting(prop: String, env: String) = (System.getProperty(prop) ?: System.getenv(env))?.trim()?.lowercase()

        fun fromEnvironment(): AppConfig {
            val backend = when (setting("billionaire.backend", "BILLIONAIRE_BACKEND")) {
                "kitty", "graphics", "pixel", "pixels" -> BackendPreference.Kitty
                "text", "mordant", "jline", "cells", "fallback" -> BackendPreference.Text
                else -> BackendPreference.Auto
            }
            val colors = when (setting("billionaire.colors", "BILLIONAIRE_COLORS")) {
                "truecolor", "24bit", "rgb" -> AnsiLevel.TRUECOLOR
                "256", "ansi256" -> AnsiLevel.ANSI256
                "16", "ansi16", "ansi" -> AnsiLevel.ANSI16
                "none", "0", "mono" -> AnsiLevel.NONE
                else -> null
            }
            val mouse = setting("billionaire.mouse", "BILLIONAIRE_MOUSE") !in setOf("off", "false", "0", "no")
            return AppConfig(backend = backend, colors = colors, mouse = mouse)
        }
    }
}

/** A task scheduled on the UI thread with [App.schedule] or [App.every]. */
class Timer internal constructor(internal var due: Long, internal val period: Long, internal val action: () -> Unit) {
    @Volatile var cancelled: Boolean = false
        private set

    fun cancel() {
        cancelled = true
    }
}

/** Application clipboard: kept in memory and also sent to the system clipboard with OSC 52. */
class Clipboard internal constructor(private val app: App) {
    var text: String? = null
        private set

    fun copy(s: String) {
        text = s
        app.writeRaw("\u001b]52;c;" + Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8)) + "\u0007")
    }
}

/**
 * The application: owns the terminal, picks the renderer (kitty graphics when supported, otherwise
 * Mordant + JLine text), runs the event loop and dispatches keyboard and mouse input to widgets.
 *
 * All widget code runs on the UI thread; use [post] to get back on it from other threads.
 */
class App(
    title: String = "Billionaire",
    theme: Theme = Theme.dark(),
    val config: AppConfig = AppConfig.fromEnvironment(),
) {
    /**
     * The terminal window (or tab) title. Set while the app runs, it updates the terminal at once; the
     * previous title is restored on exit where the terminal supports it (xterm title stack).
     */
    var title: String = title
        set(value) {
            field = value
            if (session == null) return
            if (uiThread == null || Thread.currentThread() === uiThread) writeRaw(TerminalTitle.sequence(value))
            else post { writeRaw(TerminalTitle.sequence(title)) }
        }

    var theme: Theme = theme
        set(value) {
            field = value
            requestRender()
        }

    init {
        // Java2D is only used off-screen: never start a native toolkit (e.g. a Dock icon on macOS).
        if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
    }

    lateinit var backend: RenderBackend
        private set

    val isBackendReady: Boolean get() = this::backend.isInitialized

    var capabilities: Capabilities = Capabilities()
        private set

    val clipboard = Clipboard(this)

    /** Quit when Ctrl+C is not handled by the focused widget. */
    var quitOnCtrlC: Boolean = true

    var focusedWidget: Widget? = null
        private set

    class Shortcut internal constructor(val stroke: KeyStroke, val description: String?, val action: () -> Unit)

    /** [anchor] != null marks a popup: placed at that rectangle, not modal, closed by clicking outside it. */
    private class Layer(
        val root: Widget,
        val modal: Boolean,
        val anchor: Rect? = null,
        val onClose: (() -> Unit)? = null,
    ) {
        var savedFocus: Widget? = null
        val isPopup: Boolean get() = anchor != null
    }

    private val queue = LinkedBlockingQueue<Any>()
    private val timers = PriorityQueue<Timer>(compareBy { it.due })
    private val layers = ArrayList<Layer>()
    private val shortcuts = ArrayList<Shortcut>()
    private var hovered: Widget? = null
    private var capture: Widget? = null
    @Volatile private var running = false
    private var needsLayout = true
    private var needsRender = true
    private var fullRender = true
    private var damage: Rect? = null
    private var pointerX = Double.NaN
    private var pointerY = Double.NaN
    private var frameLight: Light? = null
    private var lightTimer: Timer? = null

    /** The light for a full frame: above the mouse pointer, or at the theme's fixed position. */
    private fun currentLight(): Light? {
        val lighting = theme.lighting
        if (lighting == null && !theme.bevel) return null
        val pos = lighting?.position ?: (0.25 to -0.3)
        return if (lighting?.followPointer == true && !pointerX.isNaN()) {
            Light(pointerX, pointerY, lighting)
        } else {
            Light(pos.first * backend.cols, pos.second * backend.rows, lighting)
        }
    }

    /** Moves the light with the pointer (quantized to half cells), re-rendering at most every updateIntervalMs. */
    private fun trackPointer(e: MouseEvent) {
        val lighting = theme.lighting ?: return
        if (!lighting.followPointer) return
        val qx = Math.round(e.x * 2) / 2.0
        val qy = Math.round(e.y * 2) / 2.0
        if (qx == pointerX && qy == pointerY) return
        pointerX = qx
        pointerY = qy
        if (lightTimer == null) {
            lightTimer = schedule(lighting.updateIntervalMs) {
                lightTimer = null
                requestRender()
            }
        }
    }
    private var caretOn = true
    private var caretTimer: Timer? = null
    private var session: TerminalSession? = null
    private var parser: InputParser? = null
    private var inputThread: Thread? = null
    private var uiThread: Thread? = null
    private var lastPressTime = 0L
    private var lastPressCol = -1
    private var lastPressRow = -1
    private var clickCount = 0

    val shortcutList: List<Shortcut> get() = shortcuts

    /** Registers an application-wide shortcut (checked after the focused widget had a chance to handle the key). */
    fun shortcut(stroke: String, description: String? = null, action: () -> Unit): Shortcut =
        Shortcut(KeyStroke.parse(stroke), description, action).also { shortcuts += it }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Opens the terminal, detects its capabilities, builds the UI with [build] and runs until [quit].
     */
    fun run(build: App.() -> Widget) {
        val s = TerminalSession.open()
        if (s.isDumb && !config.allowDumbTerminal) {
            s.close()
            throw IllegalStateException(
                "Billionaire needs an interactive terminal: run the program directly in a terminal window " +
                    "(not through 'gradle run' or an IDE console).",
            )
        }
        session = s
        try {
            s.enterRawMode()
            s.enterAltScreen()
            // save the current title on the terminal's title stack, restored when the app exits
            s.enable(TerminalTitle.PUSH, TerminalTitle.POP)
            s.write(TerminalTitle.sequence(title))
            s.flush()
            val leftover = ArrayList<Event>()
            capabilities = probe(s, leftover)
            backend = createBackend(s, capabilities)
            val pixelMouse = backend.graphical && capabilities.pixelMouse
            s.enableInputModes(mouse = config.mouse, pixelMouse = pixelMouse)
            if (capabilities.kittyKeyboard && config.kittyKeyboard) s.enable("\u001b[>1u", "\u001b[<u")
            if (capabilities.inBandResize) s.enable("\u001b[?2048h", "\u001b[?2048l")
            s.flush()
            val p = InputParser { post(it) }
            if (pixelMouse) {
                val kb = backend as KittyBackend
                p.pixelMouse = true
                p.cellWidthPx = kb.cellWidth
                p.cellHeightPx = kb.cellHeight
            }
            parser = p
            setRoot(build())
            leftover.forEach { queue.put(it) }
            s.onResize { post(ResizeEvent(s.columns, s.rows)) }
            startInput(s, p)
            loop()
        } finally {
            running = false
            inputThread?.interrupt()
            runCatching { if (this::backend.isInitialized) backend.shutdown() }
            session = null
            s.close()
        }
    }

    /**
     * Opens the terminal, runs the same detection as [run] and reports what Billionaire would use, without
     * starting the UI. Handy to understand why a terminal ends up in text mode.
     */
    fun diagnose(): String {
        val s = TerminalSession.open()
        try {
            s.enterRawMode()
            val caps = if (s.isDumb) Capabilities() else probe(s, ArrayList())
            val renderer = createBackend(s, caps)
            fun env(n: String) = System.getenv(n) ?: "-"
            return buildString {
                appendLine("JLine terminal : ${s.terminal.javaClass.simpleName}, type=${s.terminal.type}, ${s.columns}x${s.rows}")
                appendLine("JLine provider : ${s.providerNote}")
                appendLine("Windows console: ${s.isWindowsConsole}")
                appendLine("Capabilities   : $caps")
                appendLine("Renderer       : ${renderer.description}")
                appendLine("Config         : $config")
                append("Environment    : TERM=${env("TERM")} TERM_PROGRAM=${env("TERM_PROGRAM")} COLORTERM=${env("COLORTERM")} ")
                append("KITTY_WINDOW_ID=${env("KITTY_WINDOW_ID")} WT_SESSION=${env("WT_SESSION")} TMUX=${env("TMUX")} MSYSTEM=${env("MSYSTEM")}")
            }
        } finally {
            s.close()
        }
    }

    private fun probe(s: TerminalSession, leftover: MutableList<Event>): Capabilities {
        val wezterm = System.getenv("TERM_PROGRAM").equals("WezTerm", ignoreCase = true)
        // Legacy Windows consoles cannot answer queries (and may print them); only probe when it can work.
        val canProbe = !s.isWindowsConsole || wezterm || config.backend == BackendPreference.Kitty
        if (!canProbe) return Capabilities()
        return CapabilityProbe.probe(s, config.probeTimeoutMs, leftover)
    }

    private fun createBackend(s: TerminalSession, caps: Capabilities): RenderBackend {
        val useKitty = when (config.backend) {
            BackendPreference.Kitty -> true
            BackendPreference.Text -> false
            BackendPreference.Auto -> caps.kittyGraphics && System.getenv("TMUX") == null
        }
        if (useKitty) {
            val cw = caps.cellWidthPx.takeIf { it > 0 } ?: 10
            val ch = caps.cellHeightPx.takeIf { it > 0 } ?: 20
            // Java2D needs working fonts (e.g. fontconfig on Linux); without them use the text renderer.
            val fontsOk = runCatching { FontSet(cw, ch, theme.uiFonts, theme.monoFonts) }.isSuccess
            if (fontsOk) return KittyBackend(s, s.columns, s.rows, cw, ch, synchronizedOutput = true)
        }
        return TextBackend(s, s.columns, s.rows, config.colors ?: detectAnsiLevel(), caps.synchronizedOutput)
    }

    private fun detectAnsiLevel(): AnsiLevel {
        if (System.getenv("NO_COLOR") != null) return AnsiLevel.NONE
        val mordant = runCatching {
            com.github.ajalt.mordant.terminal.Terminal(interactive = true).terminalInfo.ansiLevel
        }.getOrNull()
        if (mordant != null && mordant != AnsiLevel.NONE) return mordant
        val colorTerm = System.getenv("COLORTERM").orEmpty()
        return when {
            colorTerm.contains("truecolor", true) || colorTerm.contains("24bit", true) -> AnsiLevel.TRUECOLOR
            System.getenv("WT_SESSION") != null -> AnsiLevel.TRUECOLOR
            System.getenv("TERM").orEmpty().contains("256") -> AnsiLevel.ANSI256
            else -> AnsiLevel.ANSI16
        }
    }

    private fun startInput(s: TerminalSession, p: InputParser) {
        val t = Thread({
            try {
                while (!Thread.currentThread().isInterrupted) {
                    val c = s.reader.read(if (p.isPending) 40L else 200L)
                    when {
                        c >= 0 -> p.feed(c.toChar())
                        c == NonBlockingReader.READ_EXPIRED -> if (p.isPending) p.flushPending()
                        else -> {
                            post { quit() }
                            break
                        }
                    }
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                if (running) post { throw e }
            }
        }, "billionaire-input")
        t.isDaemon = true
        inputThread = t
        t.start()
    }

    /** Stops the event loop; [run] then restores the terminal and returns. */
    fun quit() {
        running = false
        queue.offer(Runnable {})
    }

    /** Runs [action] on the UI thread (safe to call from any thread). */
    fun post(action: () -> Unit) {
        queue.put(Runnable(action))
    }

    /** Queues an event as if it came from the terminal (also useful in tests). */
    fun post(event: Event) {
        queue.put(event)
    }

    /** Runs [action] once after [delayMs] milliseconds on the UI thread. */
    fun schedule(delayMs: Long, action: () -> Unit): Timer = addTimer(Timer(now() + delayMs, 0, action))

    /** Runs [action] every [periodMs] milliseconds on the UI thread until the timer is cancelled. */
    fun every(periodMs: Long, action: () -> Unit): Timer = addTimer(Timer(now() + periodMs, periodMs, action))

    private fun addTimer(t: Timer): Timer {
        if (uiThread == null || Thread.currentThread() === uiThread) timers += t else post { timers += t }
        return t
    }

    private fun now() = System.currentTimeMillis()

    /** Repaints the whole screen on the next frame. */
    fun requestRender() {
        needsRender = true
        fullRender = true
        damage = null
    }

    /**
     * Repaints only [area] (in cells) on the next frame. The whole widget tree is painted clipped to the
     * damaged area, so parents' backgrounds and overlapping dialogs stay correct.
     */
    fun requestRender(area: Rect) {
        if (area.isEmpty) return
        needsRender = true
        if (fullRender) return
        // with cast shadows a widget also affects the area around it
        val r = if (theme.lighting != null) Rect(area.x - SHADOW_MARGIN_X, area.y - SHADOW_MARGIN_Y, area.width + 2 * SHADOW_MARGIN_X, area.height + 2 * SHADOW_MARGIN_Y) else area
        damage = damage?.union(r) ?: r
    }

    fun requestLayout() {
        needsLayout = true
        requestRender()
    }

    internal fun writeRaw(s: String) {
        session?.let {
            it.write(s)
            it.flush()
        }
    }

    // ------------------------------------------------------------------ loop

    private fun loop() {
        running = true
        uiThread = Thread.currentThread()
        resetCaret()
        while (running) {
            val first = queue.poll(timeout(), TimeUnit.MILLISECONDS)
            if (first != null) {
                var current: Any? = first
                while (current != null && running) {
                    val next = queue.poll()
                    // coalesce consecutive pointer motion
                    val skip = current is MouseEvent && next is MouseEvent && current.action == next.action &&
                        (current.action == MouseAction.Move || current.action == MouseAction.Drag)
                    if (!skip) handle(current)
                    current = next
                }
            }
            runTimers()
            if (!running) break
            if (needsLayout) doLayout()
            if (needsRender) render()
        }
    }

    private fun timeout(): Long {
        if (needsLayout || needsRender) return 0
        val t = timers.peek() ?: return 1000
        return (t.due - now()).coerceIn(0, 1000)
    }

    private fun runTimers() {
        val t0 = now()
        while (true) {
            val t = timers.peek() ?: break
            if (t.due > t0) break
            timers.poll()
            if (t.cancelled) continue
            t.action()
            if (t.period > 0 && !t.cancelled) {
                t.due = max(t.due + t.period, t0 + 1)
                timers += t
            }
        }
    }

    private fun handle(item: Any) {
        when (item) {
            is Runnable -> item.run()
            is KeyEvent -> handleKey(item)
            is MouseEvent -> handleMouse(item)
            is PasteEvent -> focusedWidget?.onPaste(item.text)
            is ResizeEvent -> resize(item.cols, item.rows)
            is InBandResizeReply -> {
                backend.handleReply(item)
                resize(item.cols, item.rows)
                syncParserCellSize()
            }
            is TerminalReply -> if (backend.handleReply(item)) {
                syncParserCellSize()
                backend.invalidate()
                requestLayout()
            }
            is TerminalFocusEvent -> {}
        }
    }

    private fun syncParserCellSize() {
        val kb = backend as? KittyBackend ?: return
        parser?.let {
            it.cellWidthPx = kb.cellWidth
            it.cellHeightPx = kb.cellHeight
        }
    }

    private fun resize(cols: Int, rows: Int) {
        closePopups() // their anchors refer to the old layout
        backend.resize(cols, rows)
        backend.invalidate()
        if (backend.graphical && !capabilities.inBandResize) writeRaw("\u001b[16t") // the font size may have changed
        requestLayout()
    }

    // ------------------------------------------------------------------ layers, layout, rendering

    private fun setRoot(root: Widget) {
        layers.clear()
        root.appRef = this
        layers += Layer(root, modal = false)
        requestLayout()
    }

    /** Shows [dialog] as a modal window centered on the screen. */
    fun showDialog(dialog: Dialog) {
        val layer = Layer(dialog, modal = true)
        layer.savedFocus = focusedWidget
        dialog.appRef = this
        layers += layer
        capture = null
        doLayout()
        focus(firstFocusable(dialog))
    }

    fun closeDialog(dialog: Dialog) {
        if (closeLayer(dialog)) dialog.onClose?.invoke()
    }

    /**
     * Shows [content] floating over the UI at [anchor] (in cells, clamped to the screen), e.g. the list of a
     * dropdown. A popup is not modal for the screen but takes the keyboard focus; it closes with Esc, Tab, a
     * click outside it, a resize, or [closePopup]. [onClose] runs after it closed, whatever the reason.
     */
    fun showPopup(content: Widget, anchor: Rect, onClose: (() -> Unit)? = null) {
        val layer = Layer(content, modal = false, anchor = anchor, onClose = onClose)
        layer.savedFocus = focusedWidget
        content.appRef = this
        layers += layer
        capture = null
        doLayout()
        focus(firstFocusable(content))
    }

    fun closePopup(content: Widget) {
        val layer = layers.firstOrNull { it.root === content && it.isPopup } ?: return
        if (closeLayer(content)) layer.onClose?.invoke()
    }

    private fun closePopups() {
        layers.filter { it.isPopup }.asReversed().forEach { closePopup(it.root) }
    }

    /** True while a popup (e.g. an open dropdown) is shown. */
    val popupOpen: Boolean get() = layers.lastOrNull()?.isPopup == true

    private fun closeLayer(root: Widget): Boolean {
        val idx = layers.indexOfFirst { it.root === root }
        if (idx <= 0) return false
        val layer = layers.removeAt(idx)
        root.appRef = null
        capture = null
        hovered?.hovered = false
        hovered = null
        val old = focusedWidget
        focusedWidget = null
        old?.onFocusChanged(false)
        requestLayout()
        val restore = layer.savedFocus?.takeIf { isAttached(it) && it.canFocus }
        focus(restore ?: layers.lastOrNull()?.root?.let { firstFocusable(it) })
        return true
    }

    val dialogOpen: Boolean get() = layers.size > 1

    private fun doLayout() {
        needsLayout = false
        val screen = Rect(0, 0, backend.cols, backend.rows)
        for ((i, layer) in layers.withIndex()) {
            val anchor = layer.anchor
            if (i == 0) {
                layer.root.layout(screen)
            } else if (anchor != null) {
                val w = min(anchor.width, screen.width)
                val h = min(anchor.height, screen.height)
                layer.root.layout(Rect(anchor.x.coerceIn(0, screen.width - w), anchor.y.coerceIn(0, screen.height - h), w, h))
            } else {
                val pref = layer.root.preferredSize(max(1, screen.width - 4), max(1, screen.height - 2))
                val w = min(pref.width, screen.width - 2)
                val h = min(pref.height, screen.height - 2)
                layer.root.layout(screen.centered(w, h))
            }
        }
        val f = focusedWidget
        if (f == null || !isAttached(f) || !f.canFocus) {
            focusedWidget = null
            focus(layers.lastOrNull()?.root?.let { firstFocusable(it) })
        }
        requestRender()
    }

    private fun render() {
        val area = if (fullRender) null else damage
        needsRender = false
        fullRender = false
        damage = null
        // partial frames reuse the light of the last full frame so that shadows stay consistent
        if (area == null) frameLight = currentLight()
        val p = backend.beginFrame(theme, caretOn, area)
        p.light = frameLight
        val screen = Rect(0, 0, backend.cols, backend.rows)
        for (layer in layers) {
            val root = layer.root
            if (layer.modal) {
                p.dim(screen, 0.45)
                p.shadow(root.bounds)
            } else if (layer.isPopup) {
                p.shadow(root.bounds)
            }
            if (!root.visible || root.bounds.isEmpty) continue
            p.pushClip(root.bounds)
            if (root !is dev.billionaire.widgets.Panel) root.castShadowsOfDescendants(p)
            root.paint(p)
            p.popClip()
        }
        backend.endFrame()
    }

    /** Uses [target] for rendering without a terminal (tests, screenshots); see [renderOffscreen]. */
    fun useBackend(target: RenderBackend) {
        backend = target
        if (uiThread == null) uiThread = Thread.currentThread()
    }

    /**
     * Renders the UI into [target] without a terminal (tests, screenshots). Like the real event loop, only
     * the damaged area is repainted unless a layout or a full repaint is pending.
     */
    fun renderOffscreen(target: RenderBackend, root: Widget? = null) {
        if (!isBackendReady || backend !== target) {
            useBackend(target)
            requestLayout()
        }
        if (root != null) setRoot(root)
        runTimers()
        if (needsLayout) doLayout()
        render()
    }

    /** Processes an event synchronously (tests, scripted demos). Call [renderOffscreen] to see the result. */
    fun dispatch(event: Event) {
        handle(event)
        if (needsLayout) doLayout()
    }

    // ------------------------------------------------------------------ focus

    private fun isAttached(w: Widget): Boolean {
        var cur = w
        while (true) {
            val parent = cur.parent ?: return layers.any { it.root === cur }
            if (parent.children.none { it === cur }) return false
            cur = parent
        }
    }

    private fun firstFocusable(root: Widget): Widget? {
        var found: Widget? = null
        root.walk { if (found == null && it.canFocus) found = it }
        return found
    }

    private fun focusables(): List<Widget> {
        val root = layers.lastOrNull()?.root ?: return emptyList()
        val out = ArrayList<Widget>()
        root.walk { if (it.canFocus) out += it }
        return out
    }

    /** Moves the keyboard focus to [w] (or clears it). */
    fun focus(w: Widget?) {
        if (w != null && !w.canFocus) return
        if (focusedWidget === w) return
        val old = focusedWidget
        focusedWidget = w
        old?.onFocusChanged(false)
        w?.onFocusChanged(true)
        resetCaret()
        requestRender()
    }

    fun focusNext() = moveFocus(1)
    fun focusPrevious() = moveFocus(-1)

    private fun moveFocus(delta: Int) {
        val list = focusables()
        if (list.isEmpty()) return
        val idx = list.indexOf(focusedWidget)
        val next = if (idx < 0) (if (delta > 0) 0 else list.size - 1) else (idx + delta + list.size) % list.size
        focus(list[next])
    }

    private fun resetCaret() {
        val wasOn = caretOn
        caretOn = true
        caretTimer?.cancel()
        caretTimer = null
        val f = focusedWidget
        if (this::backend.isInitialized && backend.graphical && f?.wantsCaret == true && running) {
            caretTimer = every(530) {
                caretOn = !caretOn
                focusedWidget?.let { requestRender(it.bounds) }
            }
        }
        if (!wasOn && f != null) requestRender(f.bounds)
    }

    // ------------------------------------------------------------------ keyboard

    private fun handleKey(e: KeyEvent) {
        resetCaret()
        val top = layers.lastOrNull()
        if (top != null && top.isPopup) {
            if (e.key == Key.Escape) return closePopup(top.root)
            // Tab leaves the popup; focus then moves on from the widget that opened it
            if (e.key == Key.Tab) closePopup(top.root)
        }
        var w = focusedWidget ?: layers.lastOrNull()?.root
        while (w != null) {
            if (w.onKey(e) || w.runBinding(e)) return
            w = w.parent
        }
        for (s in shortcuts) {
            if (s.stroke.matches(e)) {
                s.action()
                return
            }
        }
        if (e.alt && !e.ctrl && e.key == Key.Character) {
            val ch = Character.toLowerCase(e.codepoint)
            val root = layers.lastOrNull()?.root
            var target: Widget? = null
            root?.walk { if (target == null && it is MnemonicTarget && it.canFocus && it.mnemonic?.code == ch) target = it }
            (target as? MnemonicTarget)?.let {
                it.activateMnemonic()
                return
            }
        }
        if (e.key == Key.Tab && !e.ctrl && !e.alt) {
            if (e.shift) focusPrevious() else focusNext()
            return
        }
        if (quitOnCtrlC && e.ctrl && !e.alt && e.key == Key.Character && e.codepoint == 'c'.code) quit()
    }

    // ------------------------------------------------------------------ mouse

    private fun handleMouse(e0: MouseEvent) {
        trackPointer(e0)
        val top = layers.lastOrNull() ?: return
        // a click outside a popup closes it (and is not passed on, like in most toolkits)
        if (top.isPopup && e0.action == MouseAction.Press && !top.root.bounds.contains(e0.x, e0.y)) {
            closePopup(top.root)
            return
        }
        val root = top.root
        var e = e0
        if (e.action == MouseAction.Press) {
            val t = now()
            clickCount = if (t - lastPressTime < 400 && e.col == lastPressCol && e.row == lastPressRow) clickCount + 1 else 1
            lastPressTime = t
            lastPressCol = e.col
            lastPressRow = e.row
            e = e.copy(clickCount = clickCount)
        }
        if (e.action == MouseAction.Move || e.action == MouseAction.Drag) updateHover(root.hitTest(e.x, e.y))
        when (e.action) {
            MouseAction.Press -> {
                val hit = root.hitTest(e.x, e.y) ?: return
                var f: Widget? = hit
                while (f != null && !f.canFocus) f = f.parent
                if (f != null) focus(f)
                capture = deliver(hit, e) ?: hit
            }
            MouseAction.Release -> {
                val c = capture
                capture = null
                if (c != null) c.onMouse(e) else root.hitTest(e.x, e.y)?.let { deliver(it, e) }
            }
            MouseAction.Drag -> capture?.onMouse(e)
            MouseAction.Move -> hovered?.onMouse(e)
            else -> root.hitTest(e.x, e.y)?.let { deliver(it, e) } // wheel: bubble until handled
        }
    }

    /** Delivers [e] to [w] and its ancestors until one handles it; returns the handler. */
    private fun deliver(w: Widget, e: MouseEvent): Widget? {
        var t: Widget? = w
        while (t != null) {
            if (t.isEnabledInTree && t.onMouse(e)) return t
            t = t.parent
        }
        return null
    }

    private fun updateHover(h: Widget?) {
        if (h === hovered) return
        hovered?.let {
            it.hovered = false
            it.onHoverChanged(false)
        }
        hovered = h
        h?.let {
            it.hovered = true
            it.onHoverChanged(true)
        }
    }

    private companion object {
        // how far around a repainted widget its shadow may reach (cells)
        const val SHADOW_MARGIN_X = 4
        const val SHADOW_MARGIN_Y = 2
    }
}
