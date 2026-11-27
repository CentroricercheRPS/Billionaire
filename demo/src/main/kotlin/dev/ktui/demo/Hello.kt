package dev.ktui.demo

import dev.ktui.App
import dev.ktui.alert
import dev.ktui.button
import dev.ktui.column
import dev.ktui.core.Insets
import dev.ktui.label
import dev.ktui.render.ButtonVariant
import dev.ktui.row
import dev.ktui.textArea
import dev.ktui.textField
import dev.ktui.widgets.LabelStyle

/** The minimal example from the README. Run with `java -cp ktui-demo-all.jar dev.ktui.demo.HelloKt`. */
fun main() = App("Hello ktui").run {
    shortcut("Ctrl+Q", "Esci") { quit() }
    column(spacing = 1, padding = Insets.all(1)) {
        label("Ciao da Kotlin!", LabelStyle.Title)
        val name = textField(placeholder = "Come ti chiami?")
        row(spacing = 2) {
            button("&Saluta", ButtonVariant.Primary) { alert("Ciao", "Piacere, ${name.text}!") }
            button("&Esci") { quit() }
        }
        textArea("Testo modificabile e scrollabile…") { lineNumbers = true }
    }
}
