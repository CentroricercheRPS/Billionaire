package dev.billionaire.demo

import dev.billionaire.App
import dev.billionaire.alert
import dev.billionaire.button
import dev.billionaire.checkBox
import dev.billionaire.column
import dev.billionaire.confirm
import dev.billionaire.core.Align
import dev.billionaire.core.Insets
import dev.billionaire.core.Theme
import dev.billionaire.dialog
import dev.billionaire.image
import dev.billionaire.label
import dev.billionaire.listView
import dev.billionaire.panel
import dev.billionaire.dropdown
import dev.billionaire.widgets.choosePath
import dev.billionaire.pathField
import dev.billionaire.progressBar
import dev.billionaire.radioGroup
import dev.billionaire.render.ButtonVariant
import dev.billionaire.render.pixel.KittyBackend
import dev.billionaire.render.text.TextBackend
import dev.billionaire.row
import dev.billionaire.slider
import dev.billionaire.spacer
import dev.billionaire.statusBar
import dev.billionaire.tab
import dev.billionaire.tabs
import dev.billionaire.textArea
import dev.billionaire.textField
import dev.billionaire.widgets.Container
import dev.billionaire.widgets.RadioGroup
import dev.billionaire.widgets.Dim
import dev.billionaire.widgets.Dropdown
import dev.billionaire.widgets.Label
import dev.billionaire.widgets.LabelStyle
import dev.billionaire.widgets.ProgressBar
import dev.billionaire.widgets.StatusBar
import dev.billionaire.widgets.TabView
import dev.billionaire.widgets.TextArea
import dev.billionaire.widgets.TextField
import dev.billionaire.widgets.Widget
import dev.billionaire.widgets.cells
import dev.billionaire.widgets.fill
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--snapshot") {
        Snapshots.write(File(args.getOrNull(1) ?: "snapshots"))
        return
    }
    if (args.firstOrNull() == "--diagnose") {
        println(App("Billionaire demo").diagnose())
        return
    }
    val app = App("Billionaire demo")
    try {
        app.run { Demo(this).build() }
    } catch (e: IllegalStateException) {
        System.err.println(e.message)
        exitProcess(1)
    }
}

/** The demo UI. [animate] is false when rendering static snapshots. */
class Demo(private val app: App, private val animate: Boolean = true) {
    lateinit var tabs: TabView
    lateinit var eventLog: TextArea
    lateinit var status: StatusBar
    lateinit var name: TextField
    lateinit var progress: ProgressBar
    lateinit var language: Dropdown<String>
    private lateinit var themePicker: RadioGroup
    private val themes = Theme.builtIns()
    private lateinit var volume: Label
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun build(): Widget {
        app.shortcut("Ctrl+Q", "Quit") { app.quit() }
        app.shortcut("F1", "Help") { help() }
        app.shortcut("F2", "Theme") { toggleTheme() }
        app.shortcut("Ctrl+S", "Save") { save() }
        val root = column {
            header()
            tabs = tabs {
                controlsTab()
                editorTab()
                listTab()
                imageTab()
                onChange = {
                    val page = listOf("Controls", "Editor", "List", "Image")[it]
                    app.title = "Billionaire demo — $page" // shown in the terminal window / tab title
                    log("Tab: $page")
                }
            }
            status = statusBar {
                item("^Q", "Quit") { app.quit() }
                item("F1", "Help") { help() }
                item("F2", "Theme") { toggleTheme() }
                item("Tab", "Next")
                item("Alt+1-4", "Pages")
                message = "Ready"
            }
        }
        log("Backend: ${backendText()}")
        if (animate) startDownload()
        return root
    }

    private fun backendText(): String = if (app.isBackendReady) app.backend.description else "offscreen"

    // ------------------------------------------------------------------ layout

    private fun Container.header() {
        row(padding = Insets(0, 1, 0, 1)) {
            label("Billionaire", LabelStyle.Accent)
            label("  Kotlin terminal UI — kitty graphics, Mordant + JLine fallback", LabelStyle.Muted)
            spacer()
            label(backendText(), LabelStyle.Muted)
        }
    }

    private fun TabView.controlsTab() = tab("Controls") {
        row(spacing = 1) {
            height = fill()
            panel("Form") {
                width = fill(3)
                label("Name", LabelStyle.Muted)
                name = textField(placeholder = "Your name, then Enter") {
                    onSubmit = { log("Hello, ${it.ifBlank { "stranger" }}!") }
                }
                label("Password", LabelStyle.Muted)
                textField(placeholder = "Not stored anywhere") { password = true }
                label("Document", LabelStyle.Muted)
                pathField(placeholder = "Path of a file — Browse… or Ctrl+O") {
                    onPicked = { log("Picked ${it.fileName}") }
                }
                row(spacing = 3, padding = Insets(1, 0, 0, 0)) {
                    checkBox("&Notifications", true) { log("Notifications ${if (it) "on" else "off"}") }
                }
                row(spacing = 2, padding = Insets(1, 0, 0, 0)) {
                    label("Theme", LabelStyle.Muted) { width = 9.cells }
                    themePicker = radioGroup(themes.map { it.name }, themes.indexOfFirst { it.name == app.theme.name }.coerceAtLeast(0)) {
                        setTheme(themes[it])
                    }.apply { horizontal = true }
                }
                row(spacing = 2, padding = Insets(1, 0, 0, 0)) {
                    label("Volume", LabelStyle.Muted) { width = 9.cells }
                    slider(0.6) { volume.text = "${(it * 100).roundToInt()}%" }
                    volume = label("60%") {
                        width = 4.cells
                        align = Align.End
                    }
                }
                row(spacing = 2) {
                    label("Quality", LabelStyle.Muted) { width = 9.cells }
                    radioGroup(listOf("Low", "Medium", "High"), 1) { log("Quality: ${listOf("Low", "Medium", "High")[it]}") }
                        .apply { horizontal = true }
                }
                row(spacing = 2) {
                    label("Language", LabelStyle.Muted) { width = 9.cells }
                    language = dropdown(LANGUAGES) { _, lang -> log("Language: $lang") }.apply { compact = true }
                }
                row(spacing = 2) {
                    label("Download", LabelStyle.Muted) { width = 9.cells }
                    progress = progressBar(0.42)
                }
                spacer()
                row(spacing = 1) {
                    button("&Save", ButtonVariant.Primary) { save() }
                    button("&Reset") { reset() }
                    button("&About") { about() }
                    spacer()
                    button("&Quit", ButtonVariant.Danger) { askQuit() }
                }
            }
            panel("Event log") {
                width = fill(2)
                eventLog = textArea {
                    editable = false
                    followTail = true
                    maxLines = 500
                }
            }
        }
    }

    private fun TabView.editorTab() = tab("Editor") {
        val position = Label("Ln 1, Col 1", LabelStyle.Muted)
        textArea(SAMPLE_CODE) {
            title = "Main.kt"
            lineNumbers = true
            tabInserts = true
            onCursorMove = { l, c -> position.text = "Ln ${l + 1}, Col ${c + 1}" }
        }
        row(padding = Insets(0, 1, 0, 1)) {
            label("Tab indents · Ctrl+Z/Y undo/redo · Ctrl+C/X/V clipboard · drag to select, double-click a word", LabelStyle.Muted)
            spacer()
            add(position)
        }
    }

    private fun TabView.listTab() = tab("List") {
        row(spacing = 1) {
            height = fill()
            val details = Label(describe(ELEMENTS[0])).apply { wrap = true }
            listView(ELEMENTS, render = { "${it.number.toString().padStart(2)}  ${it.symbol.padEnd(2)}  ${it.name}" }) {
                title = "Elements"
                mono = true
                width = fill(2)
                onSelect = { _, e -> details.text = describe(e) }
                onActivate = { _, e -> app.alert(e.name, describe(e)) }
            }
            panel("Details") {
                width = fill(3)
                add(details)
                spacer()
                label("Arrows / wheel to browse, type a letter to jump, Enter or double-click to open.", LabelStyle.Muted) {
                    wrap = true
                }
            }
        }
    }

    private fun TabView.imageTab() = tab("Image") {
        row(spacing = 1) {
            height = fill()
            panel("Mandelbrot") {
                image(Images.mandelbrot(640, 400))
            }
            panel("About this page") {
                width = 36.cells
                label(
                    "With the kitty backend the picture is sent to the terminal as real pixels, like every " +
                        "other widget on screen.\n\nIn text mode the same image is drawn with half-block " +
                        "characters (two pixels per cell) whose colors Mordant adapts to the terminal.",
                ) { wrap = true }
            }
        }
    }

    // ------------------------------------------------------------------ actions

    fun log(message: String) {
        if (this::eventLog.isInitialized) eventLog.appendLine("${LocalTime.now().format(clock)}  $message")
        if (this::status.isInitialized) status.message = message
    }

    private fun save() {
        log("Saved profile for '${name.text.ifBlank { "anonymous" }}'")
        status.messageStyle = LabelStyle.Success
    }

    private fun reset() {
        name.text = ""
        progress.value = 0.0
        status.messageStyle = LabelStyle.Muted
        log("Form reset")
    }

    private fun setTheme(theme: Theme) {
        app.theme = theme
        log("Theme: ${theme.name}")
    }

    /** F2: next built-in theme (through the picker, so it stays in sync). */
    private fun toggleTheme() {
        themePicker.selected = (themePicker.selected + 1) % themes.size
    }

    private fun askQuit() = app.confirm("Quit", "Do you really want to leave the demo?", yes = "Quit", no = "Stay") {
        if (it) app.quit() else log("Still here")
    }

    fun about() {
        val caps = app.capabilities
        val info = buildString {
            append("Renderer: ").append(backendText()).append('\n')
            append("Terminal: ").append(caps.terminalVersion ?: "unknown").append('\n')
            append("Kitty graphics: ").append(yesNo(caps.kittyGraphics))
            append("   Kitty keyboard: ").append(yesNo(caps.kittyKeyboard)).append('\n')
            append("Synchronized output: ").append(yesNo(caps.synchronizedOutput))
            append("   Pixel mouse: ").append(yesNo(caps.pixelMouse))
        }
        val d = dialog("About Billionaire") {
            width = 62.cells
            label("A rich terminal UI toolkit for Kotlin.", LabelStyle.Title)
            label(info, LabelStyle.Muted)
            row {
                mainAlign = Align.End
                button("&Close", ButtonVariant.Primary) { this@dialog.close() }
            }
        }
        app.showDialog(d)
    }

    private fun yesNo(b: Boolean) = if (b) "yes" else "no"

    private fun help() = app.alert(
        "Keyboard & mouse",
        """
        Tab / Shift+Tab   move the focus
        Alt+letter        activate the underlined control
        Alt+1..4          switch page (or click the tabs)
        F2                next theme (Midnight, Daylight, Gold)
        Ctrl+Q            quit
        Esc               close a dialog
        Mouse             click, drag, wheel, scrollbars
        """.trimIndent(),
    )

    private fun startDownload() {
        app.every(90) {
            val v = progress.value + 0.006
            if (v >= 1.0) {
                progress.value = 0.0
                log("Download completed")
            } else {
                progress.value = v
            }
        }
    }

    // ------------------------------------------------------------------ data

    data class Element(val number: Int, val symbol: String, val name: String, val mass: Double, val category: String)

    private fun describe(e: Element) =
        "${e.name} (${e.symbol})\n\nAtomic number: ${e.number}\nAtomic mass: ${e.mass}\nCategory: ${e.category}"

    companion object {
        val LANGUAGES = listOf(
            "English", "Italiano", "Deutsch", "Français", "Español", "Português",
            "Nederlands", "Polski", "Svenska", "Čeština", "Ελληνικά", "日本語",
        )

        val ELEMENTS = listOf(
            Element(1, "H", "Hydrogen", 1.008, "nonmetal"),
            Element(2, "He", "Helium", 4.0026, "noble gas"),
            Element(3, "Li", "Lithium", 6.94, "alkali metal"),
            Element(4, "Be", "Beryllium", 9.0122, "alkaline earth metal"),
            Element(5, "B", "Boron", 10.81, "metalloid"),
            Element(6, "C", "Carbon", 12.011, "nonmetal"),
            Element(7, "N", "Nitrogen", 14.007, "nonmetal"),
            Element(8, "O", "Oxygen", 15.999, "nonmetal"),
            Element(9, "F", "Fluorine", 18.998, "halogen"),
            Element(10, "Ne", "Neon", 20.180, "noble gas"),
            Element(11, "Na", "Sodium", 22.990, "alkali metal"),
            Element(12, "Mg", "Magnesium", 24.305, "alkaline earth metal"),
            Element(13, "Al", "Aluminium", 26.982, "post-transition metal"),
            Element(14, "Si", "Silicon", 28.085, "metalloid"),
            Element(15, "P", "Phosphorus", 30.974, "nonmetal"),
            Element(16, "S", "Sulfur", 32.06, "nonmetal"),
            Element(17, "Cl", "Chlorine", 35.45, "halogen"),
            Element(18, "Ar", "Argon", 39.948, "noble gas"),
            Element(19, "K", "Potassium", 39.098, "alkali metal"),
            Element(20, "Ca", "Calcium", 40.078, "alkaline earth metal"),
            Element(21, "Sc", "Scandium", 44.956, "transition metal"),
            Element(22, "Ti", "Titanium", 47.867, "transition metal"),
            Element(23, "V", "Vanadium", 50.942, "transition metal"),
            Element(24, "Cr", "Chromium", 51.996, "transition metal"),
            Element(25, "Mn", "Manganese", 54.938, "transition metal"),
            Element(26, "Fe", "Iron", 55.845, "transition metal"),
            Element(27, "Co", "Cobalt", 58.933, "transition metal"),
            Element(28, "Ni", "Nickel", 58.693, "transition metal"),
            Element(29, "Cu", "Copper", 63.546, "transition metal"),
            Element(30, "Zn", "Zinc", 65.38, "transition metal"),
            Element(31, "Ga", "Gallium", 69.723, "post-transition metal"),
            Element(32, "Ge", "Germanium", 72.630, "metalloid"),
            Element(33, "As", "Arsenic", 74.922, "metalloid"),
            Element(34, "Se", "Selenium", 78.971, "nonmetal"),
            Element(35, "Br", "Bromine", 79.904, "halogen"),
            Element(36, "Kr", "Krypton", 83.798, "noble gas"),
        )

        val SAMPLE_CODE = """
            package dev.billionaire.sample

            import dev.billionaire.*
            import dev.billionaire.render.ButtonVariant
            import dev.billionaire.widgets.LabelStyle

            fun main() = App("Hello Billionaire").run {
                shortcut("Ctrl+Q", "Quit") { quit() }
                column(spacing = 1, padding = Insets.all(1)) {
                    label("Hello from Kotlin!", LabelStyle.Title)
                    val name = textField(placeholder = "What is your name?")
                    row(spacing = 2) {
                        button("&Greet", ButtonVariant.Primary) {
                            alert("Hi", "Nice to meet you, ${'$'}{name.text}!")
                        }
                        button("&Quit") { quit() }
                    }
                    textArea("Scroll me with the mouse wheel…") {
                        lineNumbers = true
                    }
                }
            }

            // Box drawing is rendered procedurally in graphics mode:
            // ┌──────────┬──────────┐
            // │  kitty   │  text    │
            // ├──────────┼──────────┤
            // │  pixels  │  cells   │
            // └──────────┴──────────┘
            // Blocks: ▁▂▃▄▅▆▇█  ░▒▓  ▖▗▘▝
        """.trimIndent()
    }
}

/** Writes PNG snapshots of every page with both renderers (no terminal needed). */
object Snapshots {
    fun write(dir: File) {
        for (kind in listOf("kitty", "text")) {
            // pages 0-3: the tabs, 4: a dialog, 5: the light theme, 6: the file chooser,
            // 7-9: the Gold theme with the light (mouse pointer) top right, bottom left, and over a dialog,
            // 10: an open dropdown
            for (page in 0..10) {
                val theme = when (page) {
                    5 -> Theme.light()
                    in 7..9 -> Theme.gold()
                    else -> Theme.dark()
                }
                val app = App("snapshot", theme = theme)
                val backend = if (kind == "kitty") {
                    dev.billionaire.testing.Offscreen.kittyBackend(120, 36)
                } else {
                    dev.billionaire.testing.Offscreen.textBackend(120, 36)
                }
                app.useBackend(backend)
                val demo = Demo(app, animate = false)
                val root = demo.build()
                demo.tabs.selectedIndex = if (page >= 5) 0 else minOf(page, 3)
                dev.billionaire.testing.Offscreen.render(app, backend, root)
                if (page == 0 || page == 5 || page in 7..9) {
                    demo.name.requestFocus()
                    "Ada".forEach { app.dispatch(dev.billionaire.core.KeyEvent(dev.billionaire.core.Key.Character, it.code)) }
                    // the pointer is also the light source of the Gold theme
                    val (px, py) = when (page) {
                        7 -> 104.5 to 2.5
                        8 -> 3.5 to 33.0
                        9 -> 30.5 to 6.5
                        else -> 6.5 to 32.5
                    }
                    app.dispatch(dev.billionaire.core.MouseEvent(dev.billionaire.core.MouseAction.Move, dev.billionaire.core.MouseButton.None, px, py))
                }
                if (page == 4 || page == 9) demo.about()
                if (page == 6) app.choosePath("Choose a file", start = File("demo/build.gradle.kts").toPath()) {}
                if (page == 10) demo.language.open()
                dev.billionaire.testing.Offscreen.render(app, backend)
                val file = File(dir, "$kind-$page.png")
                val image = when (backend) {
                    is KittyBackend -> backend.frameBuffer!!
                    is TextBackend -> dev.billionaire.testing.Offscreen.cellsToImage(backend.buffer, app.theme)
                    else -> error("unexpected backend")
                }
                dev.billionaire.testing.Offscreen.savePng(image, file)
                println("wrote ${file.path}")
            }
        }
    }
}
