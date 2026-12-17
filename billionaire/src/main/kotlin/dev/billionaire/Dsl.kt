package dev.billionaire

import dev.billionaire.core.Align
import dev.billionaire.core.Insets
import dev.billionaire.core.TextUtil
import dev.billionaire.render.ButtonVariant
import dev.billionaire.widgets.Button
import dev.billionaire.widgets.CheckBox
import dev.billionaire.widgets.Column
import dev.billionaire.widgets.Container
import dev.billionaire.widgets.Dialog
import dev.billionaire.widgets.Dim
import dev.billionaire.widgets.Dropdown
import dev.billionaire.widgets.ImageView
import dev.billionaire.widgets.Label
import dev.billionaire.widgets.LabelStyle
import dev.billionaire.widgets.ListView
import dev.billionaire.widgets.Panel
import dev.billionaire.widgets.PathField
import dev.billionaire.widgets.PathMode
import dev.billionaire.widgets.ProgressBar
import dev.billionaire.widgets.RadioGroup
import dev.billionaire.widgets.Row
import dev.billionaire.widgets.Separator
import dev.billionaire.widgets.Slider
import dev.billionaire.widgets.Spacer
import dev.billionaire.widgets.StatusBar
import dev.billionaire.widgets.TabView
import dev.billionaire.widgets.TextArea
import dev.billionaire.widgets.TextField
import java.awt.image.BufferedImage
import kotlin.math.max
import kotlin.math.min

/* Kotlin DSL for building widget trees:
 *
 *   App("Demo").run {
 *       column {
 *           label("Hello", LabelStyle.Title)
 *           row(spacing = 1) {
 *               button("&OK", ButtonVariant.Primary) { quit() }
 *               button("&Cancel") { quit() }
 *           }
 *       }
 *   }
 */

/** Top-level vertical container. */
fun column(spacing: Int = 0, padding: Insets = Insets.NONE, init: Column.() -> Unit): Column =
    Column().apply {
        this.spacing = spacing
        this.padding = padding
        init()
    }

fun Container.column(spacing: Int = 0, padding: Insets = Insets.NONE, init: Column.() -> Unit): Column =
    add(dev.billionaire.column(spacing, padding, init))

fun Container.row(spacing: Int = 0, padding: Insets = Insets.NONE, init: Row.() -> Unit): Row =
    add(
        Row().apply {
            this.spacing = spacing
            this.padding = padding
            init()
        },
    )

fun Container.panel(title: String? = null, spacing: Int = 0, init: Panel.() -> Unit = {}): Panel =
    add(
        Panel(title).apply {
            this.spacing = spacing
            init()
        },
    )

fun Container.label(text: String, style: LabelStyle = LabelStyle.Normal, init: Label.() -> Unit = {}): Label =
    add(Label(text, style).apply(init))

fun Container.button(
    text: String,
    variant: ButtonVariant = ButtonVariant.Default,
    compact: Boolean = false,
    onClick: () -> Unit = {},
): Button = add(Button(text, variant, onClick).apply { this.compact = compact })

fun Container.textField(text: String = "", placeholder: String = "", init: TextField.() -> Unit = {}): TextField =
    add(TextField(text, placeholder).apply(init))

/** A dropdown (combo box) listing [items]; [onChange] gets the index and item picked. */
fun <T> Container.dropdown(
    items: List<T>,
    selected: Int = if (items.isEmpty()) -1 else 0,
    render: (T) -> String = { it.toString() },
    onChange: (Int, T) -> Unit = { _, _ -> },
): Dropdown<T> = add(Dropdown(items, selected, render, onChange))

/** A text field for a file or folder path with a "Browse…" button (Ctrl+O / F4 also open the chooser). */
fun Container.pathField(
    mode: PathMode = PathMode.File,
    text: String = "",
    placeholder: String = "",
    init: PathField.() -> Unit = {},
): PathField = add(PathField(mode, text, placeholder).apply(init))

fun Container.textArea(text: String = "", init: TextArea.() -> Unit = {}): TextArea =
    add(TextArea(text).apply(init))

fun Container.checkBox(text: String, checked: Boolean = false, onChange: (Boolean) -> Unit = {}): CheckBox =
    add(CheckBox(text, checked, onChange))

fun Container.radioGroup(options: List<String>, selected: Int = 0, onChange: (Int) -> Unit = {}): RadioGroup =
    add(RadioGroup(options, selected, onChange))

fun <T> Container.listView(
    items: List<T>,
    render: (T) -> String = { it.toString() },
    init: ListView<T>.() -> Unit = {},
): ListView<T> = add(ListView(items, render).apply(init))

fun Container.progressBar(value: Double = 0.0, init: ProgressBar.() -> Unit = {}): ProgressBar =
    add(ProgressBar(value).apply(init))

fun Container.slider(
    value: Double = 0.0,
    min: Double = 0.0,
    max: Double = 1.0,
    onChange: (Double) -> Unit = {},
): Slider = add(Slider(value, min, max, onChange = onChange))

fun Container.tabs(init: TabView.() -> Unit): TabView = add(TabView().apply(init))

/** Adds a page to the tab view; the page content is a [Column]. */
fun TabView.tab(title: String, spacing: Int = 0, padding: Insets = Insets.NONE, init: Column.() -> Unit): Column {
    val page = dev.billionaire.column(spacing, padding, init).apply { height = Dim.Fill() }
    addTab(title, page)
    return page
}

fun Container.spacer(weight: Int = 1): Spacer = add(Spacer(weight))

fun Container.separator(vertical: Boolean = false): Separator = add(Separator(vertical))

fun Container.image(image: BufferedImage?, init: ImageView.() -> Unit = {}): ImageView = add(ImageView(image).apply(init))

fun Container.statusBar(init: StatusBar.() -> Unit): StatusBar = add(StatusBar().apply(init))

/** Builds a dialog; show it with [App.showDialog]. */
fun dialog(title: String, init: Dialog.() -> Unit): Dialog = Dialog(title).apply(init)

/** Shows a message box with a single button. */
fun App.alert(title: String, message: String, button: String = "OK", onClose: () -> Unit = {}) {
    val w = dialogWidth(message)
    val d = dialog(title) {
        width = Dim.Fixed(w)
        label(message) { wrap = true }
        row {
            mainAlign = Align.End
            button(button, ButtonVariant.Primary) { this@dialog.close() }
        }
    }
    d.onClose = onClose
    showDialog(d)
}

/** Shows a yes/no question; [onResult] receives true for yes. Escape counts as no. */
fun App.confirm(title: String, message: String, yes: String = "Yes", no: String = "No", onResult: (Boolean) -> Unit) {
    var result = false
    val w = dialogWidth(message)
    val d = dialog(title) {
        width = Dim.Fixed(w)
        label(message) { wrap = true }
        row(spacing = 2) {
            mainAlign = Align.End
            button(no) { this@dialog.close() }
            button(yes, ButtonVariant.Primary) {
                result = true
                this@dialog.close()
            }
        }
    }
    d.onClose = { onResult(result) }
    showDialog(d)
}

private fun App.dialogWidth(message: String): Int {
    val longest = message.split('\n').maxOf { TextUtil.width(it) }
    val screen = if (this.isBackendReady) backend.cols else 80
    return min(max(40, longest + 8), max(20, min(72, screen - 4)))
}
