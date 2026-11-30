package dev.billionaire.demo

import dev.billionaire.App
import dev.billionaire.alert
import dev.billionaire.button
import dev.billionaire.column
import dev.billionaire.core.Insets
import dev.billionaire.label
import dev.billionaire.render.ButtonVariant
import dev.billionaire.row
import dev.billionaire.textArea
import dev.billionaire.textField
import dev.billionaire.widgets.LabelStyle

/** The minimal example from the README. Run with `java -cp billionaire-demo-all.jar dev.billionaire.demo.HelloKt`. */
fun main() = App("Hello Billionaire").run {
    shortcut("Ctrl+Q", "Quit") { quit() }
    column(spacing = 1, padding = Insets.all(1)) {
        label("Hello from Kotlin!", LabelStyle.Title)
        val name = textField(placeholder = "What is your name?")
        row(spacing = 2) {
            button("&Greet", ButtonVariant.Primary) { alert("Hi", "Nice to meet you, ${name.text}!") }
            button("&Quit") { quit() }
        }
        textArea("Editable, scrollable text…") { lineNumbers = true }
    }
}
